package com.notdxbi.dxbi.tv.lumen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.notdxbi.dxbi.tv.BuildConfig
import com.notdxbi.dxbi.tv.phone.Title
import com.notdxbi.dxbi.tv.phone.objects
import kotlinx.coroutines.CompletableDeferred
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
import java.util.concurrent.ConcurrentHashMap

/**
 * The cast and people pages' data, straight from TMDB with the key built in (BuildConfig.TMDB_KEY). Lumen asked its
 * engine plugin for these (phone.cast, phone.person); Lumos's engine doesn't answer them, which is why the photos
 * never came and a person's page was never reached. Every call returns null (or empty) rather than throwing.
 */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private const val IMAGES = "https://image.tmdb.org/t/p"

    private suspend fun get(path: String, query: String = ""): JSONObject? = withContext(Dispatchers.IO) {
        val key = BuildConfig.TMDB_KEY.takeIf { it.isNotBlank() } ?: return@withContext null
        runCatching {
            val c = URL("$API$path?api_key=$key&language=en-US$query").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 12_000
            try { if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText()) else null } finally { c.disconnect() }
        }.getOrNull()
    }

    private const val ORIGIN_CACHE_FILE = "tmdb_origin_networks.json"
    private const val ORIGIN_HIT_TTL_MS = 14L * 86_400_000L
    private const val ORIGIN_MISS_TTL_MS = 1L * 86_400_000L
    private const val ORIGIN_MAX_ENTRIES = 500

    private val found = ConcurrentHashMap<String, Any>()
    private val gbProviders = ConcurrentHashMap<String, Any>()
    private val originNetworks = ConcurrentHashMap<String, String>()
    private val inFlightOrigins = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val MISS = Any()
    private val diskLock = Any()

    @Volatile private var cacheDir: File? = null
    @Volatile private var diskLoaded = false
    var originCacheLoaded by mutableStateOf(false)
        private set

    fun init(dir: File) {
        if (cacheDir == null) cacheDir = dir
    }

    suspend fun warmOriginCache() {
        if (!diskLoaded) withContext(Dispatchers.IO) { ensureOriginDiskLoaded() }
        if (diskLoaded && !originCacheLoaded) withContext(Dispatchers.Main.immediate) { originCacheLoaded = true }
    }

    fun imdbIdFor(title: Title): String? =
        title.imdb?.takeIf { it.startsWith("tt") } ?: title.id.takeIf { it.startsWith("tt") }

    private fun originKey(imdbId: String, type: String): String {
        val preferTv = type == "series" || type == "tv"
        return "${if (preferTv) "tv" else "movie"}:$imdbId"
    }

    fun cachedOriginNetwork(imdbId: String, type: String): String? {
        if (!imdbId.startsWith("tt")) return null
        return originNetworks[originKey(imdbId, type)]?.ifEmpty { null }
    }

    fun cachedOriginNetwork(title: Title): String? =
        imdbIdFor(title)?.let { cachedOriginNetwork(it, title.type) }

    suspend fun originNetwork(title: Title): String? =
        imdbIdFor(title)?.let { originNetwork(it, title.type) }

    private fun JSONObject.str(k: String): String? = optString(k).takeIf { it.isNotBlank() && it != "null" }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun face(path: String?) = path?.let { "$IMAGES/w342$it" }
    private fun kind(type: String) = if (type == "movie") "movie" else "tv"

    /** TMDB's own id for an IMDb one: (the kind, the id) */
    @Suppress("UNCHECKED_CAST")
    internal suspend fun find(imdb: String, typeHint: String? = null): Pair<String, Int>? {
        val preferTv = typeHint == "series" || typeHint == "tv"
        val cacheKey = if (typeHint == null) imdb else "${if (preferTv) "tv" else "movie"}:$imdb"
        found[cacheKey]?.let { return if (it === MISS) null else it as Pair<String, Int> }
        val r = get("/find/$imdb", "&external_source=imdb_id") ?: return null
        val movieHit = r.optJSONArray("movie_results").objects().firstOrNull()?.let { "movie" to it.optInt("id") }
        val tvHit = r.optJSONArray("tv_results").objects().firstOrNull()?.let { "tv" to it.optInt("id") }
        val hit = if (preferTv) (tvHit ?: movieHit) else (movieHit ?: tvHit)
        found[cacheKey] = hit ?: MISS
        if (typeHint == null) found[imdb] = hit ?: MISS
        return hit
    }

    private suspend fun gbProvidersFor(kind: String, id: Int): JSONObject? {
        val key = "$kind:$id"
        gbProviders[key]?.let { return if (it === MISS) null else it as JSONObject }
        val r = get("/$kind/$id/watch/providers") ?: return null
        val gb = r.optJSONObject("results")?.optJSONObject("GB")
        gbProviders[key] = gb ?: MISS
        return gb
    }

    /** TMDB's GB watch/providers object (`flatrate`, `free`, `ads`, ...), cached per TMDB title. */
    suspend fun watchProvidersGb(imdb: String, typeHint: String? = null): JSONObject? {
        if (!imdb.startsWith("tt") || BuildConfig.TMDB_KEY.isBlank()) return null
        val (k, id) = find(imdb, typeHint) ?: return null
        return gbProvidersFor(k, id)
    }

    /**
     * Originating streaming network or channel name (e.g. "Apple TV+", "Netflix", "BBC") for an IMDb title,
     * cached in memory and on disk when [init] has been called.
     */
    suspend fun originNetwork(imdbId: String, type: String): String? {
        if (!imdbId.startsWith("tt") || BuildConfig.TMDB_KEY.isBlank()) return null
        val cacheKey = originKey(imdbId, type)
        originNetworks[cacheKey]?.let { return it.ifEmpty { null } }
        warmOriginCache()
        originNetworks[cacheKey]?.let { return it.ifEmpty { null } }

        val fresh = CompletableDeferred<String?>()
        val existing = inFlightOrigins.putIfAbsent(cacheKey, fresh)
        if (existing != null) return existing.await()

        var value: String? = null
        try {
            val match = find(imdbId, type)
            if (match == null) {
                if (found[cacheKey] === MISS) cacheOriginNetwork(cacheKey, "")
                return null
            }

            val (k, id) = match
            val resolved = if (k == "tv") {
                val tv = get("/tv/$id", "&append_to_response=watch/providers") ?: return null
                val gb = tv.optJSONObject("watch/providers")?.optJSONObject("results")?.optJSONObject("GB")
                gbProviders["tv:$id"] = gb ?: MISS
                tv.optJSONArray("networks").objects().firstNotNullOfOrNull { it.str("name")?.let(::normalizeNetworkName) }
                    ?: firstGbProvider(gb)
            } else {
                val gb = gbProvidersFor("movie", id)
                if (gb == null && !gbProviders.containsKey("movie:$id")) return null
                firstGbProvider(gb)
            }

            val stored = resolved?.takeIf { it.isNotBlank() }.orEmpty()
            cacheOriginNetwork(cacheKey, stored)
            value = stored.ifEmpty { null }
            return value
        } finally {
            inFlightOrigins.remove(cacheKey, fresh)
            fresh.complete(value)
        }
    }

    private fun firstGbProvider(gb: JSONObject?): String? {
        if (gb == null) return null
        for (bucket in arrayOf("flatrate", "free", "ads")) {
            val items = gb.optJSONArray(bucket).objects()
            for (item in items) {
                val name = item.str("provider_name")?.let(::normalizeNetworkName)
                if (!name.isNullOrBlank()) return name
            }
        }
        return null
    }

    private fun normalizeNetworkName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("""\s+(?:Amazon|Apple TV|Roku Premium)\s+Channel$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:basic\s+)?with\s+Ads$""", RegexOption.IGNORE_CASE), "")
            .trim()
        val low = cleaned.lowercase()
        return when {
            low == "apple tv" || low == "apple tv+" || low == "apple tv plus" -> "Apple TV+"
            low == "netflix" || low.startsWith("netflix ") -> "Netflix"
            low == "amazon" || low == "prime video" || low.startsWith("amazon prime") -> "Prime Video"
            low == "disney+" || low == "disney plus" -> "Disney+"
            low == "paramount+" || low == "paramount plus" -> "Paramount+"
            low == "hbo" || low == "hbo max" -> "HBO"
            low == "max" -> "Max"
            low == "bbc" || low.startsWith("bbc ") -> "BBC"
            low == "itv" || low == "itvx" || low == "itv hub" || low.startsWith("itv") && low.length <= 5 -> "ITVX"
            low == "channel 4" || low == "all 4" || low == "e4" || low == "more4" -> "Channel 4"
            low == "channel 5" || low == "my5" -> "My5"
            low == "sky" || low.startsWith("sky ") -> "Sky"
            low == "uktv play" || low == "u" || low.startsWith("u&") -> "U"
            low == "amc" || low == "amc+" -> "AMC"
            low == "fx" || low == "fxx" -> "FX"
            low == "hulu" -> "Hulu"
            low == "peacock" || low.startsWith("peacock ") -> "Peacock"
            low == "starz" -> "Starz"
            low == "showtime" -> "Showtime"
            low == "crunchyroll" -> "Crunchyroll"
            else -> cleaned
        }
    }

    private fun ensureOriginDiskLoaded() {
        if (diskLoaded) return
        val dir = cacheDir ?: return
        synchronized(diskLock) {
            if (diskLoaded) return
            diskLoaded = true
            val file = File(dir, ORIGIN_CACHE_FILE)
            if (!file.exists()) return
            val now = System.currentTimeMillis()
            val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
            for (k in root.keys()) {
                val entry = root.optJSONObject(k) ?: continue
                val value = entry.optString("v", "")
                val at = entry.optLong("at", 0L)
                val ttl = if (value.isNotEmpty()) ORIGIN_HIT_TTL_MS else ORIGIN_MISS_TTL_MS
                if (now - at in 0 until ttl) originNetworks.putIfAbsent(k, value)
            }
        }
    }

    private suspend fun cacheOriginNetwork(key: String, value: String) {
        originNetworks[key] = value
        val dir = cacheDir ?: return
        withContext(Dispatchers.IO) {
            synchronized(diskLock) {
                runCatching {
                    val file = File(dir, ORIGIN_CACHE_FILE)
                    val now = System.currentTimeMillis()
                    val root = if (file.exists()) runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject() else JSONObject()
                    root.put(key, JSONObject().put("v", value).put("at", now))
                    if (root.length() > ORIGIN_MAX_ENTRIES) {
                        val entries = root.keys().asSequence().mapNotNull { k ->
                            root.optJSONObject(k)?.let { k to it.optLong("at", 0L) }
                        }.sortedByDescending { it.second }.take(ORIGIN_MAX_ENTRIES - 50)
                        val pruned = JSONObject()
                        entries.forEach { (k, _) -> pruned.put(k, root.optJSONObject(k)) }
                        writeFileAtomically(file, pruned.toString())
                    } else {
                        writeFileAtomically(file, root.toString())
                    }
                }
            }
        }
    }

    private fun writeFileAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private val logos = ConcurrentHashMap<String, Any>()

    /**
     * The sharpest logo TMDB has for a title (its name as drawn on the poster), at the size it was uploaded: Metahub's and the
     * catalogue's are small, and blur on a 4K screen. The English ones first, then the best liked, then the widest (a
     * vector one isn't taken: the picture loader can't draw it). null without a key, a match, or a logo
     */
    suspend fun logo(imdb: String): String? {
        logos[imdb]?.let { return if (it === MISS) null else it as String }
        if (!logosLoaded) withContext(Dispatchers.IO) { loadLogos() }
        logos[imdb]?.let { return if (it === MISS) null else it as String }
        val (k, id) = find(imdb) ?: return null
        val r = get("/$k/$id/images", "&include_image_language=en,null") ?: return null
        val best = r.optJSONArray("logos").objects()
            .filter { it.str("file_path")?.endsWith(".svg", ignoreCase = true) == false }
            .sortedWith(
                compareByDescending<JSONObject> { it.optString("iso_639_1") == "en" }
                    .thenByDescending { it.optDouble("vote_average", 0.0) }
                    .thenByDescending { it.optInt("width") },
            )
            .firstOrNull()
        val url = best?.str("file_path")?.let { "$IMAGES/original$it" }
        logos[imdb] = url ?: MISS
        saveLogo(imdb, url.orEmpty())
        return url
    }

    // Where each title's logo is, kept on disk: it was asked of TMDB again (two calls) on every start, so Home's billboard
    // and a title page waited seconds for a logo whose picture was already in the picture cache
    private const val LOGO_CACHE_FILE = "tmdb_logos.json"
    private const val LOGO_HIT_TTL_MS = 30L * 86_400_000L
    private const val LOGO_MISS_TTL_MS = 1L * 86_400_000L
    private const val LOGO_MAX_ENTRIES = 800
    @Volatile private var logosLoaded = false
    private val logoLock = Any()
    private var logoRoot: JSONObject? = null

    private fun loadLogos() {
        if (logosLoaded) return
        val dir = cacheDir ?: return
        synchronized(logoLock) {
            if (logosLoaded) return
            val root = File(dir, LOGO_CACHE_FILE).takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: JSONObject()
            val now = System.currentTimeMillis()
            for (k in root.keys().asSequence().toList()) {
                val e = root.optJSONObject(k) ?: continue
                val v = e.optString("v", "")
                val ttl = if (v.isNotEmpty()) LOGO_HIT_TTL_MS else LOGO_MISS_TTL_MS
                if (now - e.optLong("at", 0L) in 0 until ttl) logos.putIfAbsent(k, if (v.isEmpty()) MISS else v) else root.remove(k)
            }
            logoRoot = root
            logosLoaded = true
        }
    }

    private suspend fun saveLogo(imdb: String, url: String) {
        val dir = cacheDir ?: return
        withContext(Dispatchers.IO) {
            synchronized(logoLock) {
                runCatching {
                    val root = logoRoot ?: JSONObject().also { logoRoot = it }
                    root.put(imdb, JSONObject().put("v", url).put("at", System.currentTimeMillis()))
                    if (root.length() > LOGO_MAX_ENTRIES) {
                        root.keys().asSequence().toList()
                            .sortedBy { root.optJSONObject(it)?.optLong("at", 0L) ?: 0L }
                            .take(root.length() - (LOGO_MAX_ENTRIES - 100))
                            .forEach { root.remove(it) }
                    }
                    writeFileAtomically(File(dir, LOGO_CACHE_FILE), root.toString())
                }
            }
        }
    }

    /**
     * The whole Cast & Crew row as TMDB has it: [{name, role, photo, id}], the directors first, then the writers, then the cast in
     * billing order with their parts (the catalogue's own list is three or four names). null without a key or a match, or with no one
     */
    suspend fun credits(imdb: String): List<JSONObject>? {
        val (k, id) = find(imdb) ?: return null
        val c = get("/$k/$id/credits") ?: return null
        fun person(o: JSONObject, role: String) = JSONObject().put("name", o.optString("name")).put("role", role)
            .put("photo", face(o.str("profile_path")) ?: JSONObject.NULL)
            .put("id", o.optInt("id").takeIf { it > 0 }?.toString() ?: JSONObject.NULL)
        val crew = c.optJSONArray("crew").objects()
        val writing = setOf("Screenplay", "Writer", "Story", "Novel", "Author", "Creator", "Teleplay")
        val directors = crew.filter { it.optString("job") == "Director" }.map { it to "Director" }.take(3)
        val writers = crew.filter { it.optString("job") in writing }.map { it to "Writer" }.take(3)
        val cast = c.optJSONArray("cast").objects().sortedBy { it.optInt("order", 999) }.take(20).map { it to it.str("character").orEmpty() }
        val seen = HashSet<Int>()
        val out = (directors + writers + cast).filter { (o, _) -> o.str("name") != null && seen.add(o.optInt("id")) }.map { (o, role) -> person(o, role) }
        return out.ifEmpty { null }
    }

    /** The cast row: [{name, role, photo, id}], the directors first then the cast (a name TMDB doesn't list keeps no photo). null without a key or a match */
    suspend fun cast(type: String, imdb: String, names: JSONArray): List<JSONObject>? {
        val (k, id) = find(imdb) ?: return null
        val credits = get("/$k/$id/credits") ?: return null
        val actors = credits.optJSONArray("cast").objects().associateBy { it.optString("name").lowercase() }
        val crew = credits.optJSONArray("crew").objects().filter { it.optString("job") == "Director" }.associateBy { it.optString("name").lowercase() }
        return names.objects().map { n ->
            val name = n.optString("name")
            val role = n.optString("role")
            val hit = (if (role == "Director") crew[name.lowercase()] ?: actors[name.lowercase()] else actors[name.lowercase()] ?: crew[name.lowercase()])
            JSONObject().put("name", name)
                .put("role", role.ifEmpty { hit?.str("character") ?: "" })
                .put("photo", face(hit?.str("profile_path")) ?: JSONObject.NULL)
                .put("id", hit?.optInt("id")?.takeIf { it > 0 }?.toString() ?: JSONObject.NULL)
        }
    }

    private val summaries = java.util.concurrent.ConcurrentHashMap<String, Title>()

    /**
     * What a title is, from TMDB, for a billboard whose title came without it (Continue Watching's don't keep it): its
     * overview, genres and year, on a Title with just those set. null when TMDB hasn't it
     */
    suspend fun summary(imdb: String, typeHint: String? = null): Title? {
        summaries[imdb]?.let { return it }
        val (k, id) = find(imdb, typeHint) ?: return null
        val j = get("/$k/$id") ?: return null
        val date = j.str(if (k == "tv") "first_air_date" else "release_date")
        val t = Title(
            id = imdb, type = if (k == "tv") "series" else "movie", name = j.str(if (k == "tv") "name" else "title") ?: "",
            year = date?.take(4),
            genres = j.optJSONArray("genres").objects().mapNotNull { it.str("name") }.take(3),
            description = j.str("overview"),
        )
        summaries[imdb] = t
        return t
    }

    /**
     * A series' episodes as TMDB has them, for the seasons asked: "season:episode" → {title, thumbnail, overview}, for a
     * show whose addon gives only "Episode 1", "Episode 2" and the show's own picture. Empty when TMDB hasn't it
     */
    suspend fun episodes(imdb: String, seasons: Collection<Int>): Map<String, JSONObject> {
        val (k, id) = find(imdb) ?: return emptyMap()
        if (k != "tv") return emptyMap()
        val out = HashMap<String, JSONObject>()
        for (season in seasons.distinct().take(12)) {
            val j = get("/tv/$id/season/$season") ?: continue
            for (e in j.optJSONArray("episodes").objects()) {
                val n = e.optInt("episode_number").takeIf { it > 0 } ?: continue
                out["$season:$n"] = JSONObject()
                    .put("title", e.str("name") ?: JSONObject.NULL)
                    .put("thumbnail", e.str("still_path")?.let { "$IMAGES/w500$it" } ?: JSONObject.NULL)
                    .put("overview", e.str("overview") ?: JSONObject.NULL)
            }
        }
        return out
    }

    /**
     * TMDB's id for someone known only by name: the one whose known-for list has this title (when its IMDb id is
     * given), else the most popular of that name. null when there's no one of that name
     */
    suspend fun personId(name: String, imdb: String?): String? {
        val results = get("/search/person", "&query=${enc(name)}")?.optJSONArray("results").objects()
        if (results.isEmpty()) return null
        val here = imdb?.let { find(it)?.second }
        val exact = results.filter { it.optString("name").equals(name, ignoreCase = true) }.ifEmpty { results }
        val known = here?.let { t -> exact.firstOrNull { p -> p.optJSONArray("known_for").objects().any { it.optInt("id") == t } } }
        return (known ?: exact.first()).optInt("id").toString()
    }

    /**
     * Someone's page as PersonPage reads it: {name, photo, bio, department, born, died, place, age, known, films, shows},
     * the three lists being titles ({id, type, name, poster, year}) by their IMDb ids (the ones TMDB can't give one are left out).
     * By TMDB's id, else by name (the first match); null when nobody's found
     */
    suspend fun person(id: String?, name: String): JSONObject? {
        val pid = id?.takeIf { it.isNotBlank() } ?: personId(name, null) ?: return null
        val p = get("/person/$pid") ?: return null
        val credits = get("/person/$pid/combined_credits")
        val out = JSONObject()
            .put("name", p.str("name") ?: name)
            .put("photo", face(p.str("profile_path")) ?: JSONObject.NULL)
            .put("bio", p.str("biography") ?: JSONObject.NULL)
            .put("department", p.str("known_for_department") ?: JSONObject.NULL)
            .put("born", p.str("birthday") ?: JSONObject.NULL)
            .put("died", p.str("deathday") ?: JSONObject.NULL)
            .put("place", p.str("place_of_birth") ?: JSONObject.NULL)
        p.str("birthday")?.takeIf { p.str("deathday") == null }?.let { b ->
            runCatching {
                val born = java.time.LocalDate.parse(b)
                out.put("age", java.time.Period.between(born, java.time.LocalDate.now()).years)
            }
        }
        // (the most talked-about first; a person can have hundreds of credits, so only the top few get an IMDb lookup)
        val credited = credits?.let { c -> c.optJSONArray("cast").objects() + c.optJSONArray("crew").objects().filter { it.optString("job") == "Director" } }.orEmpty()
            .filter { it.str("media_type") == "movie" || it.str("media_type") == "tv" }
            .filter { it.str("poster_path") != null }
            // (what they're in, not where they turned up as themselves: talk shows, news, reality, award shows, a voice
            // cameo as "Himself": Daniel Radcliffe's Known For was The Kelly Clarkson Show and The Daily Show)
            .filter { c -> c.optJSONArray("genre_ids").let { g -> (0 until (g?.length() ?: 0)).none { g!!.optInt(it) in setOf(10767, 10763, 10764, 99) } } }
            .filter { c -> !Regex("""(?i)^(self|himself|herself|themselves|narrator|host|guest)\b""").containsMatchIn(c.optString("character")) }
            .filter { c -> c.optString("media_type") != "tv" || c.optInt("episode_count", 99) >= 3 || c.optString("job") == "Director" }
            .distinctBy { it.optString("media_type") + it.optInt("id") }
            // (what most people know them for: well voted and popular, so a long-running guest spot doesn't lead)
            .sortedByDescending { it.optDouble("popularity", 0.0) * kotlin.math.ln(2.0 + it.optInt("vote_count", 0)) }
            .take(36)
        val titles = coroutineScope {
            credited.map { c ->
                async {
                    val k = c.optString("media_type")
                    val imdb = get("/$k/${c.optInt("id")}/external_ids")?.str("imdb_id") ?: return@async null
                    val date = c.str("release_date") ?: c.str("first_air_date")
                    JSONObject().put("id", imdb).put("type", if (k == "movie") "movie" else "series")
                        .put("name", c.str("title") ?: c.str("name") ?: "")
                        .put("poster", face(c.str("poster_path")) ?: JSONObject.NULL)
                        .put("year", date?.take(4) ?: JSONObject.NULL)
                }
            }.awaitAll().filterNotNull()
        }
        fun arr(l: List<JSONObject>) = JSONArray().also { a -> l.forEach { a.put(it) } }
        return out.put("known", arr(titles.take(10)))
            // (Films and TV Shows newest first, by year of release, as on iOS; Known For stays by popularity)
            .put("films", arr(titles.filter { it.optString("type") == "movie" }.sortedByDescending { it.optString("year").takeIf { y -> y != "null" } ?: "" }))
            .put("shows", arr(titles.filter { it.optString("type") != "movie" }.sortedByDescending { it.optString("year").takeIf { y -> y != "null" } ?: "" }))
    }

    private val collections = ConcurrentHashMap<String, Pair<String, List<Title>>>()

    /**
     * The rest of a film's series as TMDB keeps it ("Harry Potter Collection"): its name and every film in it, oldest
     * first, each with its IMDb id and poster, the film asked about left out. null when it belongs to none (or no key)
     */
    suspend fun collection(imdb: String): Pair<String, List<Title>>? {
        collections[imdb]?.let { c -> return c.takeIf { it.second.size >= 2 }?.let { it.first to it.second.filter { t -> t.id != imdb } } }
        val (k, id) = find(imdb, "movie") ?: return null
        if (k != "movie") return null
        val cid = get("/movie/$id")?.optJSONObject("belongs_to_collection")?.optInt("id")?.takeIf { it > 0 }
        // (a film of no series is remembered too, so the page doesn't ask again)
        val c = cid?.let { get("/collection/$it") } ?: run { collections[imdb] = "" to emptyList(); return null }
        val parts = c.optJSONArray("parts").objects()
            .filter { it.str("release_date") != null && it.str("poster_path") != null }
            .sortedBy { it.str("release_date") }
        val titles = coroutineScope {
            parts.map { o ->
                async {
                    val tt = get("/movie/${o.optInt("id")}/external_ids")?.str("imdb_id")?.takeIf { it.startsWith("tt") } ?: return@async null
                    Title(id = tt, type = "movie", name = o.str("title") ?: return@async null, poster = face(o.str("poster_path")), year = o.str("release_date")?.take(4))
                }
            }.awaitAll().filterNotNull()
        }
        val name = (c.str("name") ?: "the series").removeSuffix(" Collection").removeSuffix(" - Collection").trim()
        val out = name to titles
        // (kept with the film itself in, so another film of the same series answers from it)
        titles.forEach { collections[it.id] = out }
        collections[imdb] = out
        return out.takeIf { titles.size >= 2 }?.let { name to titles.filter { t -> t.id != imdb } }
    }

    // ---------------------------------------------------------------------------------------------
    // Onboarding's picks

    /** TMDB's genre ids as the names Cinemeta uses (what a chosen title's genres are kept as, so "more like it" finds its catalog) */
    private val GENRE_NAMES = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime", 99 to "Documentary", 18 to "Drama",
        10751 to "Family", 14 to "Fantasy", 36 to "History", 27 to "Horror", 9648 to "Mystery", 10749 to "Romance", 878 to "Sci-Fi",
        53 to "Thriller", 10752 to "War", 37 to "Western", 10759 to "Action", 10765 to "Sci-Fi", 10768 to "War",
    )

    private val picksCache = ConcurrentHashMap<String, List<Title>>()

    /**
     * Well-known titles for "pick a few you've enjoyed": for each genre asked (TMDB's ids, films or series) the most
     * popular and the best loved of those with plenty of votes (so they're recognisable, and from every decade, not only
     * this year's), taking turns between genres, films and series so no one kind crowds the rest. Each comes with its
     * IMDb id (Lumos's ids) and TMDB's own poster; empty without a key or the network, when the caller falls back.
     * [movieGenres] and [seriesGenres] are one list per chosen genre (TMDB lets a list of ids stand for "any of these").
     */
    suspend fun picks(movieGenres: List<List<Int>>, seriesGenres: List<List<Int>>, limit: Int = 20): List<Title> {
        if (BuildConfig.TMDB_KEY.isBlank()) return emptyList()
        val cacheKey = "m$movieGenres s$seriesGenres $limit"
        picksCache[cacheKey]?.let { return it }
        class Raw(val tmdb: Int, val kind: String, val o: JSONObject)
        val lists = coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Deferred<List<Raw>>>()
            for ((kind, groups) in listOf("movie" to movieGenres, "tv" to seriesGenres)) {
                // (no genre chosen at all: one list of each kind with no filter)
                for (g in groups.ifEmpty { listOf(emptyList()) }) {
                    // (a series needs fewer votes than a film to be as well known)
                    val votes = if (kind == "movie") 3000 else 1200
                    val genre = if (g.isEmpty()) "" else "&with_genres=" + g.joinToString("|")
                    for ((sort, extra) in listOf("popularity.desc" to "&vote_count.gte=$votes", "vote_average.desc" to "&vote_count.gte=${votes * 2}&vote_average.gte=7.4")) {
                        for (page in 1..2) jobs.add(async {
                            get("/discover/$kind", "&sort_by=$sort&include_adult=false&page=$page$genre$extra")
                                ?.optJSONArray("results").objects()
                                .filter { it.str("poster_path") != null }
                                .map { Raw(it.optInt("id"), kind, it) }
                        })
                    }
                }
            }
            jobs.awaitAll()
        }
        // (turns across every list, a film then a series from each genre; the most popular and best loved of one genre alternate)
        val seen = HashSet<Int>()
        val pool = ArrayList<Raw>()
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (l in lists) if (i < l.size && seen.add(l[i].tmdb * 2 + if (l[i].kind == "movie") 0 else 1)) pool.add(l[i])
        val titles = coroutineScope {
            pool.take(limit + limit / 2).map { r ->
                async {
                    val imdb = get("/${r.kind}/${r.tmdb}/external_ids")?.str("imdb_id")?.takeIf { it.startsWith("tt") } ?: return@async null
                    val date = r.o.str("release_date") ?: r.o.str("first_air_date")
                    // (their genres, the chosen ones come first only by chance of TMDB's order: the first is what "Because you liked" looks up)
                    val genres = r.o.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).mapNotNull { GENRE_NAMES[a.optInt(it)] } }.orEmpty().distinct()
                    Title(id = imdb, type = if (r.kind == "movie") "movie" else "series", name = r.o.str("title") ?: r.o.str("name") ?: return@async null, poster = face(r.o.str("poster_path")), year = date?.take(4), genres = genres)
                }
            }.awaitAll().filterNotNull()
        }
        val out = titles.distinctBy { it.id }.take(limit)
        if (out.size >= 8) picksCache[cacheKey] = out
        return out
    }

    /** A studio search finds: TMDB's id, its name and logo, and where it's from */
    data class StudioHit(val id: Int, val name: String, val logo: String?, val country: String?)
    /** Someone a search finds: TMDB's id, their name, photo and what they're known for */
    data class PersonHit(val id: Int, val name: String, val photo: String?, val known: String?)

    private val moreCache = ConcurrentHashMap<String, Pair<List<StudioHit>, List<PersonHit>>>()

    /**
     * Search's studios and people for [query] (a few of each): studios with a logo (TMDB lists thousands of small
     * companies of every name), the name matching first; people by how well known they are. Empty without a key.
     */
    suspend fun searchMore(query: String): Pair<List<StudioHit>, List<PersonHit>> = coroutineScope {
        val q = query.trim().lowercase()
        if (q.length < 3 || BuildConfig.TMDB_KEY.isBlank()) return@coroutineScope emptyList<StudioHit>() to emptyList()
        moreCache[q]?.let { return@coroutineScope it }
        val companies = async { get("/search/company", "&query=${enc(q)}")?.optJSONArray("results").objects() }
        val people = async { get("/search/person", "&query=${enc(q)}&include_adult=false")?.optJSONArray("results").objects() }
        // (named as typed, with a logo; then the ones with the most films and series first, so A24 is the real one and
        // Warner Bros. Pictures comes before Warner Bros. Poland; those with hardly any are left out)
        val words = q.split(' ').filter { it.isNotBlank() }
        val named = companies.await()
            .filter { c -> c.str("logo_path") != null && words.all { it in c.optString("name").lowercase() } }
            .take(20)
        val sized = named.map { c ->
            async {
                val films = async { get("/discover/movie", "&with_companies=${c.optInt("id")}")?.optInt("total_results") ?: 0 }
                val series = async { get("/discover/tv", "&with_companies=${c.optInt("id")}")?.optInt("total_results") ?: 0 }
                c to films.await() + series.await()
            }
        }.awaitAll()
        val studios = sized.filter { it.second >= 5 }
            .sortedByDescending { it.second }
            .distinctBy { it.first.optString("name").lowercase() }
            .take(4)
            .map { (c, _) -> StudioHit(c.optInt("id"), c.optString("name"), c.str("logo_path")?.let { p -> "$IMAGES/w300$p" }, c.str("origin_country")) }
        val who = people.await()
            .filter { it.str("profile_path") != null && it.optDouble("popularity") >= 2.0 }
            .sortedByDescending { it.optDouble("popularity") }
            .take(4)
            .map { PersonHit(it.optInt("id"), it.optString("name"), face(it.str("profile_path")), it.str("known_for_department")) }
        (studios to who).also { if (studios.isNotEmpty() || who.isNotEmpty()) moreCache[q] = it }
    }

    private val studioCache = ConcurrentHashMap<Int, Map<String, List<Title>>>()

    /**
     * A studio's page: its most popular films, its best loved, and its series, as titles by IMDb id (each list 20 at
     * most; those TMDB can't give an IMDb id for are left out). Empty lists without a key or the network.
     */
    suspend fun studio(id: Int): Map<String, List<Title>> = coroutineScope {
        studioCache[id]?.let { return@coroutineScope it }
        suspend fun list(kind: String, extra: String): List<Title> {
            val raw = get("/discover/$kind", "&with_companies=$id&include_adult=false$extra")?.optJSONArray("results").objects()
                .filter { it.str("poster_path") != null }.take(20)
            return raw.map { o ->
                async {
                    val imdb = get("/$kind/${o.optInt("id")}/external_ids")?.str("imdb_id")?.takeIf { it.startsWith("tt") } ?: return@async null
                    val date = o.str("release_date") ?: o.str("first_air_date")
                    val genres = o.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).mapNotNull { GENRE_NAMES[a.optInt(it)] } }.orEmpty().distinct()
                    Title(id = imdb, type = if (kind == "movie") "movie" else "series", name = o.str("title") ?: o.str("name") ?: return@async null, poster = face(o.str("poster_path")), year = date?.take(4), genres = genres)
                }
            }.awaitAll().filterNotNull().distinctBy { it.id }
        }
        val popular = async { list("movie", "&sort_by=popularity.desc") }
        val best = async { list("movie", "&sort_by=vote_average.desc&vote_count.gte=500") }
        val newest = async { list("movie", "&sort_by=primary_release_date.desc&vote_count.gte=20") }
        val series = async { list("tv", "&sort_by=popularity.desc") }
        val out = linkedMapOf("Popular" to popular.await(), "Newest" to newest.await(), "Best Loved" to best.await(), "Series" to series.await())
        out.also { if (it.values.any { l -> l.isNotEmpty() }) studioCache[id] = it }
    }
}
