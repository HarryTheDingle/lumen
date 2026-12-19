package lumos.engine

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Search's studios and people, and a studio's page, from TMDB with the app's own key: one engine for every app, so
 * the TV, the phones and iOS find the same. Every call answers JSON (empty lists without a key or the network).
 */
internal class Studios(private val http: HttpClient) {
    private val lock = Mutex()
    private val moreKept = HashMap<String, String>()
    private val studioKept = HashMap<Int, String>()

    private suspend fun get(key: String, path: String, query: String = ""): JsonObject? = runCatching {
        val r = http.get("$API$path?api_key=$key&language=en-US$query")
        if (!r.status.isSuccess()) null else json.parseToJsonElement(r.bodyAsText()).obj()
    }.getOrNull()

    private fun JsonObject.list(k: String) = this[k].arr().mapNotNull { it.obj() }

    /**
     * {studios: [{id, name, logo}], people: [{id, name, photo, known}]} for [query]: studios named as typed with a logo,
     * the ones with the most films and series first (so A24 is the real one, Warner Bros. Pictures before Warner Bros.
     * Poland), hardly-used ones left out; people by how well known they are. Four of each at most.
     */
    suspend fun search(query: String, key: String): String = coroutineScope {
        val q = query.trim().lowercase()
        if (q.length < 3 || key.isBlank()) return@coroutineScope EMPTY
        lock.withLock { moreKept[q] }?.let { return@coroutineScope it }
        val companies = async { get(key, "/search/company", "&query=${q.encodeURLParameter()}")?.list("results").orEmpty() }
        val people = async { get(key, "/search/person", "&query=${q.encodeURLParameter()}&include_adult=false")?.list("results").orEmpty() }
        val words = q.split(' ').filter { it.isNotBlank() }
        val named = companies.await().filter { c -> c.str("logo_path") != null && words.all { it in c.str("name").orEmpty().lowercase() } }.take(20)
        val sized = named.map { c ->
            async {
                val id = c.int("id") ?: 0
                val films = async { get(key, "/discover/movie", "&with_companies=$id")?.int("total_results") ?: 0 }
                val series = async { get(key, "/discover/tv", "&with_companies=$id")?.int("total_results") ?: 0 }
                c to films.await() + series.await()
            }
        }.awaitAll()
        val studios = sized.filter { it.second >= 5 }.sortedByDescending { it.second }.distinctBy { it.first.str("name").orEmpty().lowercase() }.take(4).map { it.first }
        val who = people.await().filter { it.str("profile_path") != null && (it.double("popularity") ?: 0.0) >= 2.0 }
            .sortedByDescending { it.double("popularity") ?: 0.0 }.take(4)
        val out = buildJsonObject {
            putJsonArray("studios") {
                for (c in studios) add(buildJsonObject { put("id", c.int("id")); put("name", c.str("name")); put("logo", "$IMAGES/w300${c.str("logo_path")}") })
            }
            putJsonArray("people") {
                for (p in who) add(buildJsonObject {
                    put("id", p.int("id")); put("name", p.str("name")); put("photo", "$IMAGES/w342${p.str("profile_path")}")
                    // (what they're known for, as a chip says it: Actor, Director, Writing...)
                    put("known", when (val d = p.str("known_for_department")) { null, "Acting" -> "Actor"; "Directing" -> "Director"; else -> d })
                })
            }
        }.toString()
        if (studios.isNotEmpty() || who.isNotEmpty()) lock.withLock { moreKept[q] = out }
        out
    }

    /**
     * A studio's page: {rows: [{name, items: [{id, type, name, poster, year, genres}]}]}: its popular films, newest, best
     * loved and its series (20 each at most), by IMDb id (those TMDB has none for are left out); empty rows left out
     */
    suspend fun studio(id: Int, key: String): String = coroutineScope {
        if (key.isBlank()) return@coroutineScope """{"rows":[]}"""
        lock.withLock { studioKept[id] }?.let { return@coroutineScope it }
        suspend fun list(kind: String, extra: String): List<JsonObject> {
            val raw = get(key, "/discover/$kind", "&with_companies=$id&include_adult=false$extra")?.list("results").orEmpty()
                .filter { it.str("poster_path") != null }.take(20)
            return raw.map { o ->
                async {
                    val imdb = get(key, "/$kind/${o.int("id")}/external_ids")?.str("imdb_id")?.takeIf { it.startsWith("tt") } ?: return@async null
                    val name = o.str("title") ?: o.str("name") ?: return@async null
                    val date = o.str("release_date") ?: o.str("first_air_date")
                    buildJsonObject {
                        put("id", imdb); put("type", if (kind == "movie") "movie" else "series"); put("name", name)
                        put("poster", "$IMAGES/w342${o.str("poster_path")}"); date?.take(4)?.let { put("year", it) }
                        putJsonArray("genres") { o["genre_ids"].arr().mapNotNull { g -> (g as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()?.let(GENRES::get) }.distinct().forEach { add(it) } }
                    }
                }
            }.awaitAll().filterNotNull().distinctBy { it.str("id") }
        }
        val popular = async { list("movie", "&sort_by=popularity.desc") }
        val newest = async { list("movie", "&sort_by=primary_release_date.desc&vote_count.gte=20") }
        val best = async { list("movie", "&sort_by=vote_average.desc&vote_count.gte=500") }
        val series = async { list("tv", "&sort_by=popularity.desc") }
        val rows = listOf("Popular" to popular.await(), "Newest" to newest.await(), "Best Loved" to best.await(), "Series" to series.await()).filter { it.second.isNotEmpty() }
        val out = buildJsonObject {
            putJsonArray("rows") { for ((name, items) in rows) add(buildJsonObject { put("name", name); putJsonArray("items") { items.forEach { add(it) } } }) }
        }.toString()
        if (rows.isNotEmpty()) lock.withLock { studioKept[id] = out }
        out
    }

    private companion object {
        const val API = "https://api.themoviedb.org/3"
        const val IMAGES = "https://image.tmdb.org/t/p"
        const val EMPTY = """{"studios":[],"people":[]}"""
        val GENRES = mapOf(
            28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime", 99 to "Documentary", 18 to "Drama",
            10751 to "Family", 14 to "Fantasy", 36 to "History", 27 to "Horror", 9648 to "Mystery", 10749 to "Romance", 878 to "Sci-Fi",
            53 to "Thriller", 10752 to "War", 37 to "Western", 10759 to "Action", 10765 to "Sci-Fi", 10768 to "War",
        )
    }
}
