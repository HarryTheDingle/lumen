package com.notdxbi.dxbi.tv.lumenphone

import com.notdxbi.dxbi.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * What the iPhone's Extras.swift answers besides the engine, ported so the phone's screens get the same: the cast with
 * photos, related titles, the billboard's descriptions, an anime's seasons, the shows airing this week, Christmas at Home
 * and Discover's catalog browser. From TMDB (Lumen's key), Cinemeta, Kitsu and Wikipedia; each answer is kept a day.
 * The engine hands these calls here (Engine.extras); the screens never call this directly, except Discover and Christmas.
 */
object PhoneExtras {
    private const val CINEMETA = "https://v3-cinemeta.strem.io"
    private const val DAY = 86_400_000L

    // ---- Fetching and keeping ----

    private fun read(address: String, headers: Map<String, String>, timeoutMs: Int): Pair<Int, String?> = try {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        val code = c.responseCode
        code to (if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else null)
    } catch (e: Exception) { -1 to null }

    /** A JSON answer (object or array), or null when it failed */
    suspend fun get(address: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 10_000): Any? = withContext(Dispatchers.IO) {
        val body = read(address, headers, timeoutMs).second ?: return@withContext null
        runCatching { if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body) }.getOrNull()
    }

    private val key get() = BuildConfig.TMDB_KEY
    val hasTmdb get() = key.isNotBlank()

    /** A TMDB v3 request with Lumen's key (a v4 token goes as a bearer); null when it fails or there's no key */
    suspend fun tmdb(path: String): JSONObject? {
        if (!hasTmdb) return null
        val bearer = key.startsWith("eyJ")
        val address = "https://api.themoviedb.org/3$path" + if (bearer) "" else "${if ('?' in path) "&" else "?"}api_key=$key"
        return get(address, if (bearer) mapOf("Authorization" to "Bearer $key") else emptyMap()) as? JSONObject
    }

    /** Answers kept a day (in memory and on disk); a kept null is an answer too */
    private object Kept {
        private var file: File? = null
        private var data = JSONObject()
        private var loaded = false

        fun init(dir: File) { if (file == null) file = File(dir, "lumen-extras.json") }

        @Synchronized private fun load() {
            if (loaded) return
            loaded = true
            data = runCatching { JSONObject(file!!.readText()) }.getOrDefault(JSONObject())
        }

        /** Pair(true, value) when kept and fresh, Pair(false, null) when not */
        @Synchronized fun read(key: String, forMs: Long = DAY): Pair<Boolean, Any?> {
            load()
            val e = data.optJSONObject(key) ?: return false to null
            if (System.currentTimeMillis() - e.optLong("at") >= forMs) return false to null
            return true to e.opt("v").takeIf { it != JSONObject.NULL }
        }

        @Synchronized fun write(key: String, value: Any?) {
            load()
            data.put(key, JSONObject().put("at", System.currentTimeMillis()).put("v", value ?: JSONObject.NULL))
            val now = System.currentTimeMillis()
            data.keys().asSequence().toList().forEach { k -> if (now - (data.optJSONObject(k)?.optLong("at") ?: 0) > 3 * DAY) data.remove(k) }
            runCatching { file?.writeText(data.toString()) }
        }
    }

    fun init(cacheDir: File) = Kept.init(cacheDir)

    /** The engine's calls this answers (Engine.extras) */
    suspend fun answer(method: String, args: JSONArray): Any? = when (method) {
        "phone.cast" -> cast(args.optString(0), args.optString(1), args.optJSONArray(2) ?: JSONArray())
        "phone.related" -> related(args.optString(0), args.optString(1), args.optJSONArray(2).strings())
        "phone.describe" -> describe(args.optJSONArray(0) ?: JSONArray())
        "phone.animeSeasons" -> animeSeasons(args.optString(0))
        "phone.airing" -> airing(args.optJSONArray(0).objs())
        "phone.christmas" -> christmas()
        else -> null
    }

    // ---- People ----

    private fun kind(type: String) = if (type == "movie") "movie" else "tv"
    private fun isImdb(id: String) = Regex("tt\\d+").matches(id)

    suspend fun tmdbId(type: String, imdb: String): Int? {
        if (!isImdb(imdb)) return null
        return tmdb("/find/$imdb?external_source=imdb_id")?.optJSONArray("${kind(type)}_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
    }

    /** The cast with their photos: TMDB's, and Wikipedia's for anyone TMDB has none of. [names]: the title's cast, when TMDB has nothing */
    suspend fun cast(type: String, imdb: String, names: JSONArray): JSONArray = coroutineScope {
        var list = castFromTmdb(type, imdb) ?: emptyList()
        if (list.isEmpty()) list = (0 until names.length()).map { i ->
            val n = names.opt(i)
            if (n is JSONObject) JSONObject().put("name", n.optString("name")).put("role", n.optString("role"))
            else JSONObject().put("name", n.toString()).put("role", "")
        }
        val missing = list.indices.filter { list[it].text("photo") == null }.take(16)
        missing.map { i -> async { i to wikipediaPhoto(list[i].optString("name")) } }.awaitAll()
            .forEach { (i, p) -> if (p != null) list[i].put("photo", p) }
        JSONArray(list.map {
            JSONObject().put("name", it.optString("name")).put("role", it.optString("role"))
                .put("photo", it.opt("photo") ?: JSONObject.NULL).put("id", it.opt("id") ?: JSONObject.NULL)
        })
    }

    private suspend fun castFromTmdb(type: String, imdb: String): List<JSONObject>? {
        if (!hasTmdb || !isImdb(imdb)) return null
        val key = "cast2:$type:$imdb"
        Kept.read(key).let { (has, v) -> if (has) return (v as? JSONArray).objs() }
        val id = tmdbId(type, imdb) ?: return null
        val credits = tmdb(if (kind(type) == "tv") "/tv/$id/aggregate_credits" else "/movie/$id/credits") ?: return null
        fun photo(p: Any?): Any = (p as? String)?.let { "https://image.tmdb.org/t/p/w185$it" } ?: JSONObject.NULL
        val seen = mutableSetOf<Int>()
        val directors = credits.optJSONArray("crew").objs()
            .filter { c -> c.optString("job") == "Director" || c.optJSONArray("jobs").objs().any { it.optString("job") == "Director" } }
            .mapNotNull { c ->
                val pid = c.optInt("id")
                if (!seen.add(pid)) null else JSONObject().put("id", pid).put("name", c.optString("name")).put("role", "Director").put("photo", photo(c.opt("profile_path")))
            }.take(2)
        val actors = credits.optJSONArray("cast").objs().take(20).map { c ->
            JSONObject().put("id", c.opt("id") ?: JSONObject.NULL).put("name", c.optString("name"))
                .put("role", c.text("character") ?: c.optJSONArray("roles").objs().firstOrNull()?.optString("character") ?: "")
                .put("photo", photo(c.opt("profile_path")))
        }
        val result = directors + actors
        Kept.write(key, JSONArray(result))
        return result
    }

    /** A person's picture from Wikipedia: only from a page about someone in film or TV (a name can belong to anyone) */
    suspend fun wikipediaPhoto(name: String): String? {
        val key = "person:$name"
        Kept.read(key, 3 * DAY).let { (has, v) -> if (has) return v as? String }
        val page = URLEncoder.encode(name.replace(' ', '_'), "UTF-8").replace("+", "%20")
        val (status, body) = withContext(Dispatchers.IO) { read("https://en.wikipedia.org/api/rest_v1/page/summary/$page?redirect=true", emptyMap(), 8_000) }
        // (busy or refusing, not "no such page": asked again another time)
        if (status != 200 && status != 404) return null
        var photo: String? = null
        val j = body?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (j != null && j.optString("type") == "standard" &&
            Regex("\\b(actor|actress|director|filmmaker|comedian|screenwriter|producer|presenter|voice|television|film)\\b", RegexOption.IGNORE_CASE).containsMatchIn(j.optString("description"))
        ) {
            photo = j.optJSONObject("thumbnail")?.text("source")?.takeIf { it.startsWith("https:") }
        }
        Kept.write(key, photo)
        return photo
    }

    /** The IMDb ids of TMDB works ({kind, tmdb}), 12 at a time */
    private suspend fun imdbIds(works: List<JSONObject>) = coroutineScope {
        works.chunked(12).forEach { slice ->
            slice.map { w ->
                async {
                    val tt = tmdb("/${w.optString("kind")}/${w.optInt("tmdb")}/external_ids")?.optString("imdb_id").orEmpty()
                    w.put("id", if (isImdb(tt)) tt else JSONObject.NULL)
                }
            }.awaitAll()
        }
    }

    private fun out(list: List<JSONObject>): JSONArray = JSONArray(list.mapNotNull { w ->
        val id = w.text("id") ?: return@mapNotNull null
        JSONObject().put("id", id).put("type", if (w.optString("kind") == "movie") "movie" else "series").put("name", w.optString("name"))
            .put("year", w.optString("date").take(4)).put("poster", w.opt("poster") ?: JSONObject.NULL)
    })

    private fun work(kind: String, o: JSONObject) = JSONObject().put("kind", kind).put("tmdb", o.optInt("id"))
        .put("name", o.text("title") ?: o.optString("name")).put("date", o.text("release_date") ?: o.optString("first_air_date"))
        .put("poster", "https://image.tmdb.org/t/p/w342${o.optString("poster_path")}")

    // ---- Titles ----

    /** A title's page: titles like it, TMDB's recommendations, else popular ones in its genres */
    suspend fun related(type: String, id: String, genres: List<String>): JSONArray {
        if (!isImdb(id) || (type != "movie" && type != "series")) return JSONArray()
        val key = "related1:$type:$id"
        Kept.read(key).let { (has, v) -> if (has) return v as? JSONArray ?: JSONArray() }
        val items = mutableListOf<JSONObject>()
        val tid = tmdbId(type, id)
        val recs = tid?.let { tmdb("/${kind(type)}/$it/recommendations?language=en-US") }
        if (recs != null) {
            val works = recs.optJSONArray("results").objs().filter { it.text("poster_path") != null }.take(20).map { work(kind(type), it) }
            imdbIds(works)
            items += out(works).objs()
        }
        if (items.isEmpty()) for (g in genres.take(2)) {
            val q = URLEncoder.encode(g, "UTF-8").replace("+", "%20")
            val metas = (get("$CINEMETA/catalog/$type/top/genre=$q.json") as? JSONObject)?.optJSONArray("metas").objs()
            for (m in metas.take(20)) {
                if (m.optString("id") == id || items.any { it.optString("id") == m.optString("id") }) continue
                items += JSONObject().put("id", m.optString("id")).put("type", type).put("name", m.optString("name")).put("poster", m.opt("poster") ?: JSONObject.NULL)
            }
        }
        val result = JSONArray(items.filter { it.optString("id") != id }.take(20))
        if (result.length() > 0) Kept.write(key, result)
        return result
    }

    /** Cinemeta's details for a title (description, genres, year, runtime, logo, background, videos) */
    suspend fun meta(type: String, id: String): JSONObject? {
        val key = "meta1:$type:$id"
        Kept.read(key, 6 * 3_600_000L).let { (has, v) -> if (has) return v as? JSONObject }
        val m = (get("$CINEMETA/meta/$type/$id.json") as? JSONObject)?.optJSONObject("meta") ?: return null
        Kept.write(key, m)
        return m
    }

    /** What Continue Watching doesn't keep for the billboard: each title's story, genres, year and length, for [[type, id]] */
    suspend fun describe(list: JSONArray): JSONObject = coroutineScope {
        val pairs = (0 until list.length()).mapNotNull { list.optJSONArray(it) }
            .mapNotNull { p -> if (p.length() >= 2 && isImdb(p.optString(1))) p.optString(0) to p.optString(1) else null }.take(24)
        val out = JSONObject()
        pairs.map { (t, i) -> async { i to meta(t, i) } }.awaitAll().forEach { (i, m) ->
            if (m == null) return@forEach
            out.put(i, JSONObject()
                .put("description", m.opt("description") ?: JSONObject.NULL)
                .put("genres", JSONArray(m.optJSONArray("genres").strings().take(3)))
                .put("year", m.text("releaseInfo") ?: JSONObject.NULL)
                .put("runtime", m.opt("runtime") ?: JSONObject.NULL)
                .put("logo", m.opt("logo") ?: JSONObject.NULL)
                .put("background", m.opt("background") ?: JSONObject.NULL))
        }
        out
    }

    /** An anime's other seasons (the Kitsu addon keeps each season as a show of its own), in order; [] for one */
    suspend fun animeSeasons(id: String): JSONArray {
        val me = Regex("kitsu:(\\d+)").matchEntire(id)?.groupValues?.get(1) ?: return JSONArray()
        fun mark(list: JSONArray) = JSONArray(list.objs().map { JSONObject(it.toString()).put("current", it.optString("id") == "kitsu:$me") })
        Kept.read("kseasons:$me", 3 * DAY).let { (has, v) -> if (has) return mark(v as? JSONArray ?: JSONArray()) }
        val h = mapOf("Accept" to "application/vnd.api+json")
        val found = LinkedHashMap<String, JSONObject>()
        val queue = ArrayDeque(listOf(me))
        var failed = false
        while (queue.isNotEmpty() && found.size < 16) {
            val at = queue.removeFirst()
            if (found.containsKey(at)) continue
            val (entryA, relA) = coroutineScope {
                val e = async { get("https://kitsu.io/api/edge/anime/$at", h) as? JSONObject }
                val r = async { get("https://kitsu.io/api/edge/anime/$at/media-relationships?filter[role]=sequel,prequel&include=destination&page[limit]=20", h) as? JSONObject }
                e.await() to r.await()
            }
            val entry = entryA?.optJSONObject("data")
            if (entry == null) { failed = true; continue }
            found[at] = entry
            val dest = relA?.optJSONArray("included").objs().filter { it.optString("type") == "anime" }.associateBy { it.optString("id") }
            for (d in relA?.optJSONArray("data").objs()) {
                val to = d.optJSONObject("relationships")?.optJSONObject("destination")?.optJSONObject("data")?.optString("id").orEmpty()
                val x = dest[to]
                if (x != null && x.optJSONObject("attributes")?.optString("subtype") == "TV" && !found.containsKey(to)) queue.addLast(to)
            }
        }
        val list = found.values.sortedBy { it.optJSONObject("attributes")?.optString("startDate").orEmpty() }
        if (list.size < 2) {
            if (!failed) Kept.write("kseasons:$me", JSONArray())
            return JSONArray()
        }
        val base = list[0].optJSONObject("attributes")?.optString("canonicalTitle").orEmpty()
        val out = JSONArray(list.mapIndexed { i, x ->
            val a = x.optJSONObject("attributes") ?: JSONObject()
            val name = a.optString("canonicalTitle")
            val rest = if (name.startsWith(base)) name.drop(base.length).replace(Regex("^[\\s:\\-–]+"), "").trim() else name
            val label = if (i == 0 || rest.isEmpty()) "Season 1" else if (rest.all { it.isDigit() }) "Season $rest" else rest
            JSONObject().put("id", "kitsu:${x.optString("id")}").put("type", "series").put("name", name).put("label", label)
                .put("poster", a.optJSONObject("posterImage")?.let { it.text("medium") ?: it.text("small") } ?: JSONObject.NULL)
                .put("background", a.optJSONObject("coverImage")?.let { it.text("large") ?: it.text("original") } ?: JSONObject.NULL)
                .put("year", a.optString("startDate").take(4)).put("episodes", a.optInt("episodeCount"))
        })
        out.objs().forEach { Kept.write("kseasons:${it.optString("id").drop(6)}", out) }
        return mark(out)
    }

    // ---- Airing soon ----

    private fun date(s: String): Long? = listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'").firstNotNullOfOrNull { f ->
        runCatching { SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(s)?.time }.getOrNull()
    }

    /** Airing this week: each show's next episode (or the one just out), soonest first. [shows]: My List's and Continue Watching's */
    suspend fun airing(shows: List<JSONObject>): JSONArray = coroutineScope {
        val now = System.currentTimeMillis()
        val from = now - 2 * DAY
        val to = now + 7 * DAY
        val found = shows.take(40).filter { it.optString("type") == "series" && isImdb(it.optString("id")) }.distinctBy { it.optString("id") }.map { s ->
            async {
                val m = meta("series", s.optString("id")) ?: return@async null
                val eps = m.optJSONArray("videos").objs().mapNotNull { v ->
                    val d = date(v.optString("released")) ?: return@mapNotNull null
                    if (v.optInt("season") > 0 && d in from..to) v to d else null
                }.sortedBy { it.second }
                // (the one just out, else the next to come)
                val first = eps.lastOrNull { it.second <= now } ?: eps.firstOrNull() ?: return@async null
                val v = JSONObject(first.first.toString()).put("_name", m.optString("name")).put("_background", m.opt("background") ?: JSONObject.NULL).put("_id", s.optString("id"))
                Triple(v, first.second, eps.count { it.second > first.second })
            }
        }.awaitAll().filterNotNull()
        val dayName = SimpleDateFormat("EEEE", Locale.UK)
        fun dayOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 400 + it.get(Calendar.DAY_OF_YEAR) }
        val today = dayOf(now)
        JSONArray(found.sortedBy { it.second }.take(12).map { (v, d, more) ->
            val isOut = d <= now
            val diff = dayOf(d) - today
            val whenText = when (diff) { 0 -> "Today"; -1 -> "Yesterday"; 1 -> "Tomorrow"; else -> dayName.format(d) }
            val hours = ((d - now) / 3_600_000L).toInt()
            val countdown = if (isOut) "Out now" else if (hours < 24) "In ${maxOf(hours, 1)} hour${if (hours == 1) "" else "s"}" else "In ${hours / 24} day${if (hours / 24 == 1) "" else "s"}"
            val title = if (Regex("^episode\\s*\\d+$", RegexOption.IGNORE_CASE).matches(v.optString("name"))) "" else v.optString("name")
            JSONObject().put("id", v.optString("_id")).put("name", v.optString("_name")).put("background", v.opt("_background") ?: JSONObject.NULL)
                .put("still", if (isOut) v.opt("thumbnail") ?: JSONObject.NULL else JSONObject.NULL)
                .put("season", v.optInt("season")).put("episode", v.optInt("episode")).put("title", title).put("more", more)
                .put("time", d).put("when", whenText).put("countdown", countdown).put("out", isOut)
        })
    }

    // ---- Christmas ----

    /** Christmas at Home: films and specials from TMDB's Christmas keyword, as rows. daysToChristmas, inSeason */
    suspend fun christmas(): JSONObject {
        val now = Calendar.getInstance()
        val month = now.get(Calendar.MONTH) + 1
        val day = now.get(Calendar.DAY_OF_MONTH)
        val y = if (month == 1 && day <= 6) now.get(Calendar.YEAR) - 1 else now.get(Calendar.YEAR)
        var xmas = Calendar.getInstance().apply { clear(); set(y, Calendar.DECEMBER, 25) }.timeInMillis
        if (xmas + DAY <= now.timeInMillis) xmas = Calendar.getInstance().apply { clear(); set(y + 1, Calendar.DECEMBER, 25) }.timeInMillis
        val days = maxOf(0, Math.ceil((xmas - now.timeInMillis) / DAY.toDouble()).toInt())
        val inSeason = (month == 11 && day >= 15) || month == 12 || (month == 1 && day <= 6)
        var rows = JSONArray()
        val (has, kept) = Kept.read("christmas1")
        if (has && kept is JSONArray) rows = kept
        else if (hasTmdb) {
            // (TMDB's "christmas" keyword: the most loved, the family ones, and the newest)
            val asks = listOf(
                Triple("Christmas Classics", "movie", "/discover/movie?with_keywords=207317&sort_by=vote_count.desc&language=en-US"),
                Triple("Family Christmas", "movie", "/discover/movie?with_keywords=207317&with_genres=10751&sort_by=popularity.desc&language=en-US"),
                Triple("New for Christmas", "movie", "/discover/movie?with_keywords=207317&sort_by=primary_release_date.desc&vote_count.gte=20&language=en-US"),
                Triple("Christmas Specials", "series", "/discover/tv?with_keywords=207317&sort_by=popularity.desc&language=en-US"),
            )
            for ((name, type, path) in asks) {
                val r = tmdb(path) ?: continue
                val works = r.optJSONArray("results").objs().filter { it.text("poster_path") != null }.take(20).map { work(if (type == "movie") "movie" else "tv", it) }
                imdbIds(works)
                val items = out(works)
                if (items.length() > 0) rows.put(JSONObject().put("id", "christmas:${rows.length()}").put("name", name).put("items", items))
            }
            if (rows.length() > 0) Kept.write("christmas1", rows)
        }
        return JSONObject().put("daysToChristmas", days).put("inSeason", inSeason).put("rows", rows)
    }

    // ---- Discover (the catalog browser) ----

    suspend fun manifest(url: String): JSONObject? {
        val key = "manifest1:$url"
        Kept.read(key, 6 * 3_600_000L).let { (has, v) -> if (has) return v as? JSONObject }
        val m = get(url) as? JSONObject ?: return null
        Kept.write(key, m)
        return m
    }

    private class Catalog(val base: String, val addon: String, val type: String, val id: String, val name: String, val genres: List<String>)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /**
     * A catalog with filters, as Stremio's CatalogWithFilters answered: types, catalogs, genres and a page of items.
     * [request]: {base, path: {type, id, extra: [[k, v]]}}; [addons]: the addons' addresses
     */
    suspend fun discover(request: JSONObject, addons: List<String>, skip: Int, previous: JSONArray): JSONObject = coroutineScope {
        val urls = addons.map { if (it.endsWith("manifest.json")) it else it.trimEnd('/') + "/manifest.json" }
        val manifests = urls.map { u -> async { u to manifest(u) } }.awaitAll().mapNotNull { (u, m) -> m?.let { u to it } }
        val path = request.optJSONObject("path") ?: JSONObject()
        val base = request.optString("base")
        val type = path.optString("type")
        val id = path.optString("id")
        val extra = path.optJSONArray("extra")
        val genre = (0 until (extra?.length() ?: 0)).mapNotNull { extra!!.optJSONArray(it) }.firstOrNull { it.optString(0) == "genre" }?.optString(1)
        // (catalogs a person can browse: not search-only ones)
        val catalogs = mutableListOf<Catalog>()
        for ((url, m) in manifests) for (c in m.optJSONArray("catalogs").objs()) {
            val required = c.optJSONArray("extra").objs().filter { it.optBoolean("isRequired") }.map { it.optString("name") } + c.optJSONArray("extraRequired").strings()
            if (required.any { it != "genre" }) continue
            val genres = c.optJSONArray("extra").objs().firstOrNull { it.optString("name") == "genre" }?.optJSONArray("options").strings().ifEmpty { c.optJSONArray("genres").strings() }
            catalogs += Catalog(url, m.optString("name"), c.optString("type"), c.optString("id"), c.text("name") ?: c.optString("id"), genres)
        }
        fun link(c: Catalog, g: String?) = "#/discover/${enc(c.base)}/${c.type}/${enc(c.id)}" + (g?.let { "?genre=${enc(it)}" } ?: "")
        val current = catalogs.firstOrNull { it.base == base && it.type == type && it.id == id }
        val types = catalogs.map { it.type }.distinct()
        val answer = JSONObject()
            .put("request", request)
            .put("types", JSONArray(types.map { t -> JSONObject().put("type", t).put("selected", t == type).put("link", catalogs.firstOrNull { it.type == t }?.let { link(it, null) } ?: JSONObject.NULL) }))
            .put("catalogs", JSONArray(catalogs.filter { it.type == type }.map { c -> JSONObject().put("name", c.name).put("addon", c.addon).put("selected", c.base == base && c.id == id).put("link", link(c, null)) }))
            .put("genres", JSONArray(current?.genres ?: emptyList<String>()))
        if (current == null) return@coroutineScope answer.put("state", "Err").put("items", JSONArray())
        val parts = listOfNotNull(genre?.let { "genre=${enc(it)}" }, if (skip > 0) "skip=$skip" else null)
        val root = current.base.replace("/manifest.json", "")
        val address = "$root/catalog/${current.type}/${enc(current.id)}" + (if (parts.isEmpty()) "" else "/" + parts.joinToString("&")) + ".json"
        val page = get(address, timeoutMs = 15_000) as? JSONObject
            ?: return@coroutineScope answer.put("state", if (previous.length() == 0) "Err" else "Ready").put("items", previous)
        val metas = page.optJSONArray("metas").objs().map { m ->
            JSONObject().put("id", m.optString("id")).put("type", m.text("type") ?: current.type).put("name", m.optString("name"))
                .put("poster", m.opt("poster") ?: JSONObject.NULL).put("year", m.opt("releaseInfo")?.toString() ?: JSONObject.NULL)
                .put("genres", JSONArray(m.optJSONArray("genres").strings())).put("description", m.opt("description") ?: JSONObject.NULL)
                .put("background", m.opt("background") ?: JSONObject.NULL)
        }
        val items = JSONArray(previous.objs() + metas)
        answer.put("state", "Ready").put("items", items).put("nextPage", metas.size >= 20).put("skip", skip + metas.size)
    }
}

private fun JSONArray?.objs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }
private fun JSONObject.text(key: String): String? = optString(key).takeIf { has(key) && !isNull(key) && it.isNotBlank() }
