package lumos.engine

import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Lumen's phone API (what dxbi-engine.js and the plugin answered Lumen's iOS screens with), answered by the
 * Lumos engine instead: the same JSON shapes, so Lumen's Models.swift (and later the TV's Models.kt) read
 * them unchanged. Everything here answers JSON text.
 */
class Phone(private val lumos: Lumos) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()

    // ---- Home ----

    private var lists: List<JsonObject> = emptyList()
    private var listsAt = 0L

    /** The sync server's Home lists, asked again every 10 minutes (they're remade every 15); the last ones when it can't answer */
    private suspend fun homeLists(): List<JsonObject> {
        val now = lumos.clock()
        if (lists.isNotEmpty() && now - listsAt < 10 * 60_000) return lists
        if (!lumos.signedIn) return lists
        withTimeoutOrNull(8000) { runCatching { lumos.sync.lists() }.getOrNull() }?.takeIf { it.isNotEmpty() }?.let { lists = it; listsAt = now }
        return lists
    }

    /**
     * Home's rows: Lumos's own lists, as the sync server makes them (in its order, "lumos:<id>" keys, the first numbered),
     * so Home no longer depends on what catalogs the addons have. Only when there are none (signed out, or the server
     * can't be reached the first time), the addons' catalogs, as Stremio's board had them.
     */
    @Throws(Exception::class)
    suspend fun board(): String {
        val own = homeLists()
        if (own.isNotEmpty()) return buildJsonObject {
            putJsonArray("catalogs") {
                own.forEachIndexed { i, l ->
                    add(buildJsonObject {
                        put("index", i)
                        put("key", "lumos:${l.str("id")}")
                        put("name", l.str("name") ?: "")
                        put("type", "")
                        put("addon", "Lumen")
                        put("numbered", l.bool("numbered") == true)
                        l.str("service")?.let { put("service", it) }
                        put("future", l.bool("future") == true)
                        put("state", "Ready")
                        putJsonArray("items") {
                            l["items"].arr().mapNotNull { it.obj() }.forEach { t ->
                                val id = t.str("id") ?: return@forEach
                                add(buildJsonObject {
                                    put("id", id); put("type", t.str("type") ?: "movie"); put("name", t.str("name") ?: "")
                                    t.str("poster")?.let { put("poster", it) }; t.str("background")?.let { put("background", it) }; t.str("logo")?.let { put("logo", it) }
                                    t.str("year")?.let { put("year", it) }; t.str("description")?.let { put("description", it) }
                                    put("genres", JsonArray(t.strings("genres").map(::JsonPrimitive)))
                                    put("inLibrary", lumos.inMyList(id))
                                    put("watched", id in lumos.watchedIds())
                                })
                            }
                        }
                    })
                }
            }
        }.toString()
        val rows = lumos.engine.homeCatalogs()
        val answers: List<List<MetaPreview>?> = coroutineScope {
            rows.map { (a, c) -> async { withTimeoutOrNull(Engine.CATALOG_MS) { runCatching { a.catalog(c.type, c.id) }.getOrNull() } } }.awaitAll()
        }
        val names = rows.map { (a, _) -> a.name() }
        // (rows keyed as Lumen keyed them, addon id/type/catalog, so the Home order and hiding synced from Lumen apply)
        val ids = rows.map { (a, _) -> runCatching { a.manifest().id }.getOrDefault(a.base) }
        return buildJsonObject {
            putJsonArray("catalogs") {
                rows.forEachIndexed { i, (a, c) ->
                    val items = answers[i]
                    add(buildJsonObject {
                        put("index", i)
                        put("key", "${ids[i]}/${c.type}/${c.id}")
                        put("name", c.name)
                        put("type", c.type)
                        put("addon", names[i])
                        put("discover", "#/discover/${enc(a.base + "/manifest.json")}/${c.type}/${enc(c.id)}")
                        put("state", if (items == null) "Err" else "Ready")
                        putJsonArray("items") { items.orEmpty().take(30).forEach { add(title(it)) } }
                    })
                }
            }
        }.toString()
    }

    /** Continue Watching (Stremio's continue_watching_preview): this profile's resume points, latest first */
    fun continueWatching(): String = buildJsonObject {
        putJsonArray("items") {
            for (r in lumos.continueWatching()) add(buildJsonObject {
                put("id", r.id); put("type", r.type); put("name", r.name); r.poster?.let { put("poster", it) }
                put("progress", r.fraction * 100); put("videoId", r.video); put("notifications", 0)
            })
        }
    }.toString()

    /** Search: every catalog that searches, as rows */
    @Throws(Exception::class)
    suspend fun search(query: String): String {
        val found = mutableListOf<JsonObject>()
        var i = 0
        for ((a, m) in lumos.engine.manifests()) for (c in m.catalogs) if ("search" in c.extras) {
            val items = withTimeoutOrNull(Engine.CATALOG_MS) { runCatching { a.catalog(c.type, c.id, mapOf("search" to query)) }.getOrNull() }
            found += buildJsonObject {
                put("index", i++); put("key", "${a.base}|${c.type}|${c.id}|search"); put("name", c.name); put("type", c.type)
                put("addon", m.name); put("state", if (items == null) "Err" else "Ready")
                putJsonArray("items") { items.orEmpty().forEach { add(title(it)) } }
            }
        }
        return buildJsonObject { put("catalogs", JsonArray(found)) }.toString()
    }

    private val studios by lazy { Studios(lumos.http) }

    /** Search's studios and people for [query] (see [Studios.search]), with the app's TMDB key: the same in every app */
    @Throws(Exception::class)
    suspend fun searchMore(query: String, tmdbKey: String): String = studios.search(query, tmdbKey)

    /** A studio's page rows (see [Studios.studio]) */
    @Throws(Exception::class)
    suspend fun studio(id: Int, tmdbKey: String): String = studios.studio(id, tmdbKey)

    // ---- A title (Stremio's meta_details) ----

    private var openMeta: Meta? = null
    private var openType = ""
    private var openId = ""

    /** The title's details, with where it was left (resume) and the episode Play starts (next) */
    @Throws(Exception::class)
    suspend fun open(type: String, id: String): String {
        prepare(type, id)
        if (openMeta == null) openMeta = cachedMeta(type, id)
        return details()
    }

    /**
     * Makes [id] the open title before its details have come (the last one's streams go with it, or its list was offered
     * for this one), so its streams can be asked for at once: they don't need the details
     */
    fun prepare(type: String, id: String) {
        if (openId == id) return
        clearStreams()
        openMeta = null
        openType = type
        openId = id
    }

    // ---- Kept a little while: a title opened again (or warmed by Home: Launcher.warm) opens with its streams there ----

    private val metas = HashMap<String, Pair<Long, Meta?>>()
    private val warmed = LinkedHashMap<String, Pair<Long, List<Stream>>>()

    private fun rememberWarmed(videoId: String, streams: List<Stream>) {
        warmed.remove(videoId)
        // (an empty answer is a miss, not a result: kept, it would be served as "no streams" for minutes)
        if (streams.isEmpty()) return
        warmed[videoId] = lumos.clock() to streams
        while (warmed.size > WARM_CAP) warmed.keys.firstOrNull()?.let(warmed::remove)
    }

    /** A title's details fetched ahead into the ten-minute keep (a card the remote rests on), leaving the open title as it is */
    suspend fun warmMeta(type: String, id: String) {
        runCatching { cachedMeta(type, id) }
    }

    /** A title's details, kept ten minutes (opened again, or warmed ahead) */
    private suspend fun cachedMeta(type: String, id: String): Meta? {
        val now = lumos.clock()
        lock.withLock { metas[id]?.takeIf { now - it.first < 10 * 60_000 && it.second != null }?.let { return it.second } }
        val m = lumos.engine.meta(type, id)
        lock.withLock { metas[id] = now to m; if (metas.size > 60) metas.keys.take(20).forEach(metas::remove) }
        return m
    }

    private fun episodes(meta: Meta): List<Video> =
        meta.videos.filter { (it.season ?: 0) > 0 }.sortedWith(compareBy({ it.season }, { it.episode }))

    private fun nextUnwatched(meta: Meta, watched: Set<String>): String? {
        val eps = episodes(meta)
        val last = eps.indexOfLast { it.id in watched }
        return (if (last >= 0) eps.getOrNull(last + 1) else null)?.id ?: eps.firstOrNull()?.id
    }

    /**
     * The episode Play would start, without the show's details when it can: the one part-way through or up next, else
     * (given the details) the one after the last watched, else the first. A film: itself
     */
    fun guessVideo(type: String, id: String, meta: Meta? = null): String? {
        if (type != "series") return id
        lumos.continueWatching().firstOrNull { it.id == id }?.video?.takeIf { it.startsWith("$id:") }?.let { return it }
        val watched = lumos.watchedIds()
        // (nothing of it watched yet: its first episode, before the details have said so)
        if (meta == null && watched.none { it.startsWith("$id:") }) return "$id:1:1"
        return meta?.let { nextUnwatched(it, watched) }
    }


    /** The open title's details now (streams as they've answered so far) */
    fun details(): String {
        val meta = openMeta
        val resume = lumos.resumeOf(openId)
        val watched = lumos.watchedIds()
        return buildJsonObject {
            put("state", if (meta == null) "Err" else "Ready")
            putJsonObject("selected") {
                putJsonObject("metaPath") { put("id", openId) }
                streamsVideo?.let { v -> putJsonObject("streamPath") { put("id", v) } }
            }
            if (meta != null) put("meta", buildJsonObject {
                titleFields(meta.preview)
                meta.runtime?.let { put("runtime", it) }
                // (the language it was made in: the player hides other languages' dubbed sound for an English one)
                meta.language?.let { put("language", it) }
                put("cast", JsonArray(meta.cast.map(::JsonPrimitive)))
                put("directors", JsonArray(meta.director.map(::JsonPrimitive)))
                meta.trailers.firstOrNull()?.let { put("trailer", it) }
                put("inLibrary", lumos.inMyList(openId))
                put("watched", openId in watched)
                putJsonArray("videos") {
                    for (v in meta.videos) add(buildJsonObject {
                        put("id", v.id); put("title", v.title ?: ""); put("season", v.season); put("episode", v.episode)
                        v.thumbnail?.let { put("thumbnail", it) }; v.released?.let { put("released", it) }; v.overview?.let { put("overview", it) }
                        put("watched", v.id in watched)
                        put("progress", if (resume?.video == v.id) JsonPrimitive(resume.fraction * 100) else JsonNull)
                        put("upcoming", false)
                    })
                }
            })
            resume?.let { r -> putJsonObject("resume") { put("videoId", r.video); put("timeOffset", r.position * 1000); put("duration", r.duration * 1000) } }
            nextVideo(meta, resume, watched)?.let { put("next", it) }
            putJsonArray("streams") {
                for ((name, state) in addonStates) add(buildJsonObject { put("addon", name); put("state", state); putJsonArray("items") {} })
            }
        }.toString()
    }

    /**
     * An episode and every one before it watched: earlier ones of its season, and all of earlier seasons (specials, season
     * 0, left alone). Its show's details are the open title's when they have it, else fetched (a phone's title pages stack,
     * so the one marked isn't always the last opened). The show's place moves on past them. False when its details
     * couldn't be had
     */
    suspend fun markWatchedUpTo(videoId: String, now: Long): Boolean {
        val showId = showOf(videoId) ?: return false
        val meta = openMeta?.takeIf { m -> m.videos.any { it.id == videoId } }
            ?: runCatching { cachedMeta("series", showId) }.getOrNull()
            ?: return false
        val at = meta.videos.firstOrNull { it.id == videoId } ?: return false
        val season = at.season ?: return false
        val episode = at.episode ?: return false
        if (season <= 0) return false
        val ids = episodes(meta).filter { v ->
            val s = v.season ?: return@filter false
            val e = v.episode ?: return@filter false
            s < season || (s == season && e <= episode)
        }.map { it.id }
        lumos.setWatchedAll(ids, true, now)
        moveOn(showId, meta, ids.toSet(), now)
        return true
    }

    /**
     * One episode (or a film) not watched after all, part-way through or finished: its mark goes, and it starts from the
     * beginning. The show stays on it (Up Next), so Play starts here, when its place was on this episode or had only moved
     * on to the one after. Its very first episode: the show leaves Continue Watching, as if never started
     */
    fun markUnwatched(videoId: String, now: Long) {
        val meta = openMeta?.takeIf { m -> openType == "series" && m.videos.any { it.id == videoId } }
        val place = if (meta == null) null else lumos.continueWatching().firstOrNull { it.id == openId }
        lumos.setWatched(videoId, false, now)
        if (meta == null || place == null) return
        val all = episodes(meta).map { it.id }
        val at = all.indexOf(videoId)
        if (at < 0) return
        val here = place.video == videoId || (place.position <= 0 && place.video == all.getOrNull(at + 1))
        if (!here) return
        if (at == 0) lumos.forget(openId, now)
        else lumos.setUpNext(openId, videoId, meta.preview.name, meta.preview.poster, now)
    }

    /** A series episode's show id ("tt1:2:5" → "tt1", "kitsu:12:1:3" → "kitsu:12"), null for anything else */
    private fun showOf(videoId: String): String? {
        val parts = videoId.split(':')
        if (parts.size < 3 || parts.takeLast(2).any { it.toIntOrNull() == null }) return null
        return parts.dropLast(2).joinToString(":")
    }

    /**
     * The open show's place moves on when its episode is finished or marked watched: to the next episode not watched yet
     * ("Up Next", as Lumen and Stremio keep it), or out of Continue Watching when there's none. Nothing when the place is
     * on another episode
     */
    fun moveOn(videos: Set<String>, now: Long) {
        val meta = openMeta ?: return
        if (openType != "series") return
        moveOn(openId, meta, videos, now)
    }

    private fun moveOn(showId: String, meta: Meta, videos: Set<String>, now: Long) {
        val place = lumos.placeVideo(showId) ?: return
        if (place !in videos) return
        val watched = lumos.watchedIds()
        val next = episodes(meta).dropWhile { it.id != place }.drop(1).firstOrNull { it.id !in watched && it.id !in videos }
        if (next == null) lumos.forget(showId, now)
        else lumos.setUpNext(showId, next.id, meta.preview.name, meta.preview.poster, now)
    }

    private val caughtUp = HashMap<String, Long>()

    /**
     * Shows watched as far as they went that have more out since (a new season, mostly) go back in Continue Watching, on
     * the next episode. A show leaves it once there's nothing more to watch, and nothing brought it back. One taken out by
     * hand (✕) stays out: what came next was already there to watch. So does one whose new season is old news. A show
     * marked watched as a whole counts as watched up to what was out that day. Asked at most twice a day, for the
     * [CAUGHT_UP_MOST] shows watched last, a few at a time. The ones already in the row with an episode just out come to the
     * front of it ([Lumos.lookForEpisodesOut]). True when any came back or moved
     */
    @Throws(Exception::class)
    suspend fun backWithNewEpisodes(now: Long): Boolean {
        val viewer = lumos.viewer
        val moved = lumos.lookForEpisodesOut(now)
        if (lumos.viewer != viewer || now - (caughtUp[viewer] ?: 0L) < 12 * 3_600_000L) return moved
        caughtUp[viewer] = now
        val marks = lumos.watchedAt()
        val going = lumos.continueWatching().map { it.id }.toSet()
        val shows = marks.entries.mapNotNull { (id, at) -> showOf(id)?.let { it to at } }.groupBy({ it.first }, { it.second })
            .mapValues { (id, ats) -> maxOf(ats.max(), lumos.placeAt(id) ?: 0L) }
            .filter { (id, at) -> id !in going && id !in marks && at > 0 }
            .entries.sortedByDescending { it.value }.take(CAUGHT_UP_MOST).map { it.key to it.value } + wholeShowsWithMore(marks, going, now)
        var any = moved
        for (some in shows.chunked(3)) {
            val metas = coroutineScope { some.map { (id, _) -> async { withTimeoutOrNull(10_000) { runCatching { lumos.engine.meta("series", id) }.getOrNull() } } }.awaitAll() }
            // (someone else's turn to watch meanwhile: these were the last one's shows)
            if (lumos.viewer != viewer) return any
            some.forEachIndexed { i, (id, left) ->
                val meta = metas[i] ?: return@forEachIndexed
                val eps = episodes(meta)
                val whole = marks[id]
                val last = eps.indexOfLast { e -> e.id in marks || (whole != null && Dates.millis(e.released)?.let { it <= whole } == true) }
                val next = (if (last >= 0) eps.getOrNull(last + 1) else null) ?: return@forEachIndexed
                val out = Dates.millis(next.released) ?: return@forEachIndexed
                // (started again while this was asked: that's where they are)
                if (out <= left || out !in (now - NEW_LATELY_MS)..now || lumos.continueWatching().any { it.id == id }) return@forEachIndexed
                lumos.setUpNext(id, next.id, meta.preview.name, meta.preview.poster, now)
                any = true
            }
        }
        return any
    }

    /**
     * Shows marked watched as a whole that have had an episode since, and when they were last seen to. The marks don't say
     * which are films, so the addon is asked about them all at once: only shows come back
     */
    private suspend fun wholeShowsWithMore(marks: Map<String, Long>, going: Set<String>, now: Long): List<Pair<String, Long>> {
        val episodesAt = marks.entries.mapNotNull { (id, at) -> showOf(id)?.let { it to at } }.groupBy({ it.first }, { it.second })
        val whole = marks.filterKeys { it.startsWith("tt") && ':' !in it && it !in going }
            .mapValues { (id, at) -> maxOf(at, episodesAt[id]?.max() ?: 0L, lumos.placeAt(id) ?: 0L) }
        if (whole.isEmpty()) return emptyList()
        val latest = lumos.engine.latestEpisodes(whole.entries.sortedByDescending { it.value }.take(WHOLE_MOST).map { it.key })
        return whole.entries.filter { (id, at) -> latest[id].orEmpty().any { it > at && it in (now - NEW_LATELY_MS)..now } }.map { it.key to it.value }
    }

    /** The episode Play starts: the one left part-way, else the one after the last watched, else the first */
    private fun nextVideo(meta: Meta?, resume: Resume?, watched: Set<String>): String? {
        meta ?: return null
        if (openType != "series") return openId
        if (resume != null && resume.video.startsWith("$openId:")) return resume.video
        // (a show moved on to its next episode, here or in Lumen/Stremio: that one)
        lumos.continueWatching().firstOrNull { it.id == openId }?.video?.takeIf { it.startsWith("$openId:") }?.let { return it }
        return nextUnwatched(meta, watched)
    }

    // ---- Streams for one video, as they come ----

    /** Goes up each time the open video's streams change (an addon answered, all have): the page is rebuilt only then */
    var streamsChanged = 0
        private set

    /** Reactive hook fired whenever [streamsChanged] increments */
    var onStreamsChanged: (() -> Unit)? = null

    private fun touchStreams() {
        streamsChanged++
        onStreamsChanged?.invoke()
    }

    private var streamsVideo: String? = null
    private var streamsJob: Job? = null
    private var found = listOf<Stream>()
    private var addonStates = listOf<Pair<String, String>>()
    private var settled = false

    /** The speed the pick fits streams to (0: not matched) and this network's own quality cap (0: none) */
    private var fitSpeed = 0.0
    private var networkCap = 0

    /** How long each addon took for the last video asked, in words (for the app's log: names only, never links) */
    var timings = listOf<String>()
        private set

    private fun clearStreams() {
        streamsJob?.cancel()
        streamsJob = null
        streamsVideo = null
        found = emptyList()
        shown = emptyList()
        playing = null
        addonStates = emptyList()
        settled = false
    }

    /** Starts asking every addon for [videoId]'s streams (a film's is its own id); answers come in over time */
    /** [again]: ask every addon afresh even for the video already open (Look Again, on a title with nothing to play) */
    fun loadStreams(type: String, videoId: String, again: Boolean = false) {
        if (!again && streamsVideo == videoId && streamsJob != null) return
        streamsJob?.cancel()
        streamsVideo = videoId
        found = emptyList()
        settled = false
        val addons = lumos.engine.addons
        // (fetched ahead while the remote rested on it: there at once)
        val ready = if (again) null else warmed[videoId]?.takeIf { lumos.clock() - it.first < WARM_MS && it.second.isNotEmpty() }?.second
        if (ready != null) {
            found = ready
            addonStates = addons.map { it.base to "Ready" }
            settled = true
            timings = listOf("fetched ahead: ${ready.size}")
            if (lumos.matchSpeed) scope.launch { fitSpeed = runCatching { lumos.speed.get() }.getOrDefault(0.0); networkCap = runCatching { lumos.speed.cap() }.getOrDefault(0) }
            streamsJob = Job().also { it.complete() }
            touchStreams()
            return
        }
        addonStates = addons.map { it.base to "Loading" }
        // (the connection's speed, read while the addons answer: never waited for when there's a reading from before)
        if (lumos.matchSpeed) scope.launch { fitSpeed = runCatching { lumos.speed.get() }.getOrDefault(0.0); networkCap = runCatching { lumos.speed.cap() }.getOrDefault(0) }
        else fitSpeed = 0.0
                val began = kotlin.time.TimeSource.Monotonic.markNow()
        timings = emptyList()
        streamsJob = scope.launch {
            val jobs = addons.mapIndexed { i, a ->
                launch {
                    val m = withTimeoutOrNull(Engine.MANIFEST_MS) { runCatching { a.manifest() }.getOrNull() }
                    val list = if (m != null && m.answers("stream", type, videoId)) {
                        // (an addon that's asleep can miss the first call and answer the next in a second: one more go)
                        withTimeoutOrNull(Engine.STREAMS_FIRST_MS) { runCatching { a.streams(type, videoId) }.getOrNull() }
                            ?: withTimeoutOrNull(Engine.STREAMS_MS - Engine.STREAMS_FIRST_MS) { runCatching { a.streams(type, videoId) }.getOrNull() }
                    } else emptyList()
                    lock.withLock {
                        if (streamsVideo != videoId) return@withLock
                        found = found + list.orEmpty()
                        addonStates = addonStates.toMutableList().also { it[i] = (m?.name ?: a.base) to if (list == null) "Err" else "Ready" }
                        timings = timings + "${m?.name ?: "addon ${i + 1}"}: ${list?.size ?: "no answer"}${if (list.isNullOrEmpty() && a.lastStatus !in 0..299) " (HTTP ${a.lastStatus})" else ""} in ${began.elapsedNow().inWholeMilliseconds} ms"
                        touchStreams()
                    }
                }
            }
            jobs.forEach { it.join() }
            lock.withLock {
                if (streamsVideo == videoId) {
                    settled = true
                    // (kept, so the page opened again soon has them at once)
                    rememberWarmed(videoId, found)
                    touchStreams()
                }
            }
        }
    }

    /** Lumen's stream list for the video being loaded (StreamChoices), with Just press Play's pick */
    fun streams(): String {
        val video = streamsVideo
        // (a version chosen in Versions: only that version's streams, so choosing one by hand can't land on another cut)
        val version = chosenVersion()
        val list = inVersion(described(), version)
        // (the list as shown: the indexes Play, the player's Streams button and the checks before Play name are into this one)
        shown = list
        val choice = pick(list)
        lastPick = choice?.index ?: -1
        val head = buildJsonObject {
            put("justPlay", lumos.justPressPlay)
            put("settled", settled)
            video?.let { put("videoId", it) }
            put("pick", choice?.index ?: -1)
            put("how", choice?.how ?: "best")
            put("speed", round1(fitSpeed))
            version?.let { put("version", it.ifEmpty { AS_RELEASED }) }
            if (misnamed) put("misnamed", openMeta?.preview?.name.orEmpty())
            choice?.lowered?.let { (from, to, why) -> putJsonObject("lowered") { put("from", from); put("to", to); put("why", why) } }
        }.toString()
        // (the items written once for each list, and the whole answer handed back as the same string while nothing's
        // changed: each item's link carries its addon's whole address, so the answer can be half a megabyte, and Play's
        // warm-up asking again and again filled a Sony's memory with copies until it crashed)
        val items = itemsMemo?.takeIf { it.first === list }?.second
            ?: buildJsonArray { list.forEach { (s, d) -> add(option(s, d)) } }.toString().also { itemsMemo = list to it }
        streamsMemo?.let { (h, i, answer) -> if (h == head && i === items) return answer }
        val answer = head.dropLast(1) + (if (head.length > 2) "," else "") + "\"items\":" + items + "}"
        streamsMemo = Triple(head, items, answer)
        return answer
    }
    private var itemsMemo: Pair<List<Pair<Stream, Described>>, String>? = null

    /** The version chosen by hand for what's open ("" as released), when its streams come in more than one; else null */
    private fun chosenVersion(): String? {
        if (!lumos.versionChosen(openId)) return null
        return if (described().map { it.second.edition }.distinct().size < 2) null else lumos.versionFor(openId).orEmpty()
    }

    /** [list] kept to [version]'s streams (the same list each time, so [streams]'s answer is still handed back unmade) */
    private fun inVersion(list: List<Pair<Stream, Described>>, version: String?): List<Pair<Stream, Described>> {
        if (version == null) return list
        versionMemo?.let { (l, v, kept) -> if (l === list && v == version) return kept }
        val kept = list.filter { it.second.edition.orEmpty() == version }.ifEmpty { list }
        versionMemo = Triple(list, version, kept)
        return kept
    }
    private var versionMemo: Triple<List<Pair<Stream, Described>>, String, List<Pair<Stream, Described>>>? = null
    private var streamsMemo: Triple<String, String, String>? = null

    /** The stream at [index] of [streams], ready for the player: its link (TorBox's for a torrent), headers and label */
    @Throws(Exception::class)
    suspend fun source(index: Int, own: Boolean = false): String? {
        val (s, d) = shown.getOrNull(index) ?: return null
        val video = streamsVideo ?: return null
        val parts = video.split(":")
        // (tt…:season:episode; kitsu:id:episode has no season)
        val episode = if (parts.size >= 3) parts.last().toIntOrNull() else null
        val season = if (parts.size >= 3 && !video.startsWith("kitsu:")) parts[parts.size - 2].toIntOrNull() else null
        val url = s.url ?: lumos.engine.torBox?.resolve(s, season, episode) ?: return null
        // (one chosen from the list, not Lumos's own pick: remembered for this title; Lumen's way. [own]: a stream an app
        // put in its place (the lighter one offered, one the device can decode), which isn't the person's choice)
        if (!own && index != lastPick) {
            undo = openId to lumos.rememberedChoice(openId)
            lumos.rememberChoice(openId, memory(s, d))
        }
        playing = s
        return buildJsonObject {
            put("url", url)
            putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }
            put("label", label(d))
            put("play", playLink(s))
        }.toString()
    }

    /** Ranked by the unified stream formula: ready, resolution, IMAX, DV/HDR, source, bitrate; then seeds, then size. Upscales and samples left out */
    internal fun described(): List<Pair<Stream, Described>> {
        // (the same streams, title and settings as last time: the same list. Play's warm-up asks every 300 ms while the
        // remote rests on a title, and remaking it each time (every stream described, then sorted) kept a Mi Box's four
        // cores busy for seconds while the page tried to move)
        val key = DescribedKey(found, streamsVideo, openMeta, lumos.preferImax)
        describedMemo?.let { (k, v) -> if (k == key) return v }
        return describe().also { describedMemo = key to it }
    }

    /** What [described]'s list depends on ([found] and [openMeta] by identity: each is replaced, never changed in place) */
    private class DescribedKey(val found: List<Stream>, val video: String?, val meta: Meta?, val imax: Boolean) {
        override fun equals(other: Any?) = other is DescribedKey && other.found === found && other.video == video && other.meta === meta && other.imax == imax
        override fun hashCode() = found.size * 31 + (video?.hashCode() ?: 0)
    }
    private var describedMemo: Pair<DescribedKey, List<Pair<Stream, Described>>>? = null
    /** Cinemeta's name for the open title matched none of its id-found streams (see [Matching.byName]): told in the streams' head, for the log */
    private var misnamed = false

    private fun describe(): List<Pair<Stream, Described>> {
        val video = streamsVideo
        val year = openMeta?.preview?.releaseInfo?.let { Regex("""\d{4}""").find(it)?.value?.toIntOrNull() }
        val name = openMeta?.preview?.name
        val epTitle = openMeta?.videos?.firstOrNull { it.id == video }?.title
        // (every addon's must be named as this title (see Matching.byName), and an episode's titled as this one: another
        // show of the same name has the same numbers; Easynews, and StremThru Torz too, have listed Dark Matter 2015's)
        val (named, wrongName) = Matching.byName(found.filter { video != null && Matching.fits(it, video, year) }, name, year)
        misnamed = wrongName
        val all = named
            .filter { Matching.episodeTitled(it, epTitle) }
            .let { list ->
                val marks = list.map { Describe.mark(it.name.orEmpty(), it.title.orEmpty(), it.bingeGroup) }
                // (addons that say which of theirs are ready: one of theirs that only names the service isn't)
                val marking = list.indices.filter { marks[it] == Mark.Ready }.mapTo(HashSet()) { list[it].source }
                list.mapIndexed { i, s ->
                    val mark = if (marks[i] == Mark.Service && s.source in marking) Mark.NotReady else marks[i]
                    s to Describe.stream(listOfNotNull(s.source, s.name).joinToString("\n"), s.text, mark)
                }
            }
        // (never cinema recordings; low-res rips only when nothing in HD is there, as for an old show that was only on DVD)
        val keep = all.filter { (_, d) -> !d.sample && d.source != "CAM" }.let { l -> l.filter { !it.second.upscaled }.ifEmpty { l } }
            // (no foreign dubs, Harry's call: an English-language title's are never listed; one made in another language
            // keeps its own language's, and English, but not a third language's dub. Its language not known: English
            // ones only, while there are any)
            .let { l -> Describe.keepLanguage(l, openMeta?.language) }
            // (not cached: left out while anything here is ready to play, and marked NOT CACHED when nothing is)
            .let { l -> if (l.any { ready(it.first, it.second) }) l.filter { !it.second.pending } else l }
            .let { l -> if (l.any { it.second.res >= 720 }) l.filter { it.second.res == 0 || it.second.res >= 720 } else l }
        return ranked(keep)
    }

    /** [list] best first: each ranked once, then sorted (ranking inside the comparison ranked each stream dozens of times) */
    private fun ranked(list: List<Pair<Stream, Described>>): List<Pair<Stream, Described>> =
        list.map { p -> Ranked(p, rank(p.first, p.second), size(p.first, p.second)) }
            .sortedWith(compareByDescending<Ranked> { it.rank }.thenByDescending { it.pair.second.seeds }.thenByDescending { it.size })
            .map { it.pair }

    private class Ranked(val pair: Pair<Stream, Described>, val rank: Double, val size: Double)

    internal fun ready(s: Stream, d: Described) = !d.pending && (s.url != null || d.instant || s.cached == true)

    internal fun extractInfoHash(s: Stream): String? {
        s.infoHash?.trim()?.takeIf { it.isNotBlank() }?.let { return it.lowercase() }
        val url = s.url ?: return null
        return INFO_HASH.find(url)?.groupValues?.get(1)?.lowercase()
    }

    private data class QueuedDownload(
        val torrentId: Int,
        val hash: String,
        val title: String,
        val videoId: String?,
        val type: String,
        val id: String,
        val season: Int?,
        val episode: Int?,
        val progress: Double = 0.0,
        val state: String = "downloading",
        val ready: Boolean = false,
    )

    private var downloads = listOf<QueuedDownload>()

    @Throws(Exception::class)
    suspend fun queueDownload(index: Int, title: String = ""): String {
        val (s, _) = shown.getOrNull(index) ?: return buildJsonObject {
            put("status", "error")
            put("limit", MAX_DOWNLOAD_SLOTS)
            put("message", "Stream not found")
        }.toString()
        val hash = extractInfoHash(s) ?: return buildJsonObject {
            put("status", "error")
            put("limit", MAX_DOWNLOAD_SLOTS)
            put("message", "No torrent hash available")
        }.toString()
        val torBox = lumos.engine.torBox ?: return buildJsonObject {
            put("status", "error")
            put("limit", MAX_DOWNLOAD_SLOTS)
            put("message", "TorBox is not configured")
        }.toString()

        val video = streamsVideo
        val parts = video?.split(":").orEmpty()
        val episode = if (parts.size >= 3) parts.last().toIntOrNull() else null
        val season = if (parts.size >= 3 && video?.startsWith("kitsu:") != true) parts[parts.size - 2].toIntOrNull() else null

        return when (val result = torBox.queueUncached(hash, maxSlots = MAX_DOWNLOAD_SLOTS)) {
            is TorBox.QueueResult.Queued -> {
                val jobTitle = title.ifBlank { openMeta?.preview?.name ?: result.name }
                lock.withLock {
                    downloads = downloads.filterNot { it.torrentId == result.torrentId } + QueuedDownload(
                        torrentId = result.torrentId,
                        hash = hash,
                        title = jobTitle,
                        videoId = video,
                        type = openType,
                        id = openId,
                        season = season,
                        episode = episode,
                    )
                }
                buildJsonObject {
                    put("status", "queued")
                    put("torrentId", result.torrentId)
                    put("limit", MAX_DOWNLOAD_SLOTS)
                }.toString()
            }
            is TorBox.QueueResult.AlreadyCached -> {
                val jobTitle = title.ifBlank { openMeta?.preview?.name ?: result.name }
                lock.withLock {
                    downloads = downloads.filterNot { it.torrentId == result.torrentId } + QueuedDownload(
                        torrentId = result.torrentId,
                        hash = hash,
                        title = jobTitle,
                        videoId = video,
                        type = openType,
                        id = openId,
                        season = season,
                        episode = episode,
                        progress = 1.0,
                        state = "cached",
                        ready = true,
                    )
                }
                buildJsonObject {
                    put("status", "already_cached")
                    put("torrentId", result.torrentId)
                    put("limit", MAX_DOWNLOAD_SLOTS)
                }.toString()
            }
            is TorBox.QueueResult.SlotsFull -> buildJsonObject {
                put("status", "slots_full")
                put("active", result.active)
                put("limit", result.limit)
                put("message", "All ${result.limit} download slots are in use")
            }.toString()
            is TorBox.QueueResult.Failed -> buildJsonObject {
                put("status", "error")
                put("limit", MAX_DOWNLOAD_SLOTS)
                put("message", result.reason)
            }.toString()
        }
    }

    @Throws(Exception::class)
    suspend fun pollDownloads(): String {
        val torBox = lumos.engine.torBox ?: return """{"items":[]}"""
        val current = lock.withLock { downloads }
        if (current.isEmpty()) return """{"items":[]}"""

        val updates = mutableMapOf<Int, TorBox.DownloadStatus>()
        for (job in current) {
            if (!job.ready) {
                runCatching { torBox.downloadStatus(job.torrentId) }.getOrNull()?.let { updates[job.torrentId] = it }
            }
        }

        val snapshot = lock.withLock {
            if (updates.isNotEmpty()) {
                downloads = downloads.map { job ->
                    val st = updates[job.torrentId]
                    if (st != null) job.copy(
                        progress = if (st.ready) 1.0 else st.progress,
                        state = st.state,
                        ready = st.ready,
                    ) else job
                }
            }
            downloads
        }

        return buildJsonObject {
            putJsonArray("items") {
                for (job in snapshot) {
                    add(buildJsonObject {
                        put("torrentId", job.torrentId)
                        put("hash", job.hash)
                        put("title", job.title)
                        put("type", job.type)
                        put("id", job.id)
                        job.videoId?.let { put("videoId", it) }
                        put("progress", job.progress)
                        put("state", job.state)
                        put("ready", job.ready)
                    })
                }
            }
        }.toString()
    }

    fun dismissDownload(torrentId: Int) {
        downloads = downloads.filterNot { it.torrentId == torrentId }
    }

    fun hasActiveDownloads(): Boolean = downloads.isNotEmpty()

    /** The title and what was remembered for it before the last choice by hand */
    private var undo: Pair<String, String?>? = null

    /** The stream chosen wouldn't play and the player's gone back to [index]: the choice is taken back */
    fun back(index: Int) {
        undo?.let { (id, was) -> if (was == null) lumos.forgetChoice(id) else lumos.rememberChoice(id, was) }
        undo = null
        shown.getOrNull(index)?.let { playing = it.first }
    }

    /** "!source|res|group"; without the "!" it was saved before 2026-12-22, when Lumen's own switches were kept too */
    private fun memory(s: Stream, d: Described) = "!" + listOf(s.source, d.res.toString(), s.bingeGroup ?: "").joinToString("|")

    /** The index Just press Play picked in the list last shown */
    private var lastPick = -1

    /**
     * Whether any stream addon has a stream for this video (the id for a film, the episode's for a series): true as soon as
     * one answers with something, false once all have answered with nothing or the time's up. Nothing is opened or kept.
     */
    suspend fun hasStreams(type: String, videoId: String): Boolean {
        warmed[videoId]?.takeIf { lumos.clock() - it.first < WARM_MS && it.second.isNotEmpty() }?.let { return true }
        val addons = lumos.engine.addons
        val found = kotlinx.coroutines.CompletableDeferred<Boolean>()
        return coroutineScope {
            val jobs = addons.map { a ->
                launch {
                    val m = withTimeoutOrNull(Engine.MANIFEST_MS) { runCatching { a.manifest() }.getOrNull() }
                    if (m != null && m.answers("stream", type, videoId)) {
                        val list = withTimeoutOrNull(Engine.STREAMS_MS) { runCatching { a.streams(type, videoId) }.getOrNull() }
                        if (!list.isNullOrEmpty()) found.complete(true)
                    }
                }
            }
            launch { jobs.forEach { it.join() }; found.complete(false) }
            val result = found.await()
            coroutineContext[Job]?.children?.forEach { it.cancel() }
            result
        }
    }

    /** How many of the main addons' streams must fail before a search-based addon's is picked while theirs are left */
    private val LAST_RESORT_AFTER = 3

    private companion object {
        val HOURS = Regex("""(\d+)\s*h""")
        val STATED_HM = Regex("""\b([1-9])\s?h(?:rs?|ours?)?\s?([0-5]?\d)\s?m(?:in(?:s|utes)?)?\b""", RegexOption.IGNORE_CASE)
        val STATED_CLOCK = Regex("""⏱\uFE0F?\s*([1-9]):([0-5]\d)(?::[0-5]\d)?""")
        val STATED_MIN = Regex("""\b(\d{2,3})\s?(?:min|mins|minutes)\b""", RegexOption.IGNORE_CASE)
        val MINS = Regex("""(\d+)\s*m""")
        val DIGITS = Regex("""\d+""")
        val INFO_HASH = Regex("""(?i)(?:^|[^0-9a-f])([0-9a-f]{40})(?:[^0-9a-f]|$)""")
        const val WARM_MS = 5 * 60_000L
        const val SUBTITLES_MS = 30 * 60_000L
        const val WARM_CAP = 24
        /** How many finished shows are asked about for new episodes */
        private const val CAUGHT_UP_MOST = 30
        private const val WHOLE_MOST = 300
        /** A new episode or season from the last four months */
        private const val NEW_LATELY_MS = 120 * 86_400_000L
        const val QUIET_MS = 2 * 60_000L
        const val MAX_DOWNLOAD_SLOTS = 3
    }

    internal data class Pick(val index: Int, val how: String, val lowered: Triple<Int, Int, String>?)

    /** Seeds stream state directly for unit tests without going over HTTP */
    internal fun seedStreams(
        videoId: String,
        streams: List<Stream>,
        type: String = "movie",
        id: String = videoId.substringBefore(':'),
        settled: Boolean = true,
        speed: Double = 0.0,
        netCap: Int = 0,
        meta: Meta? = null,
    ) {
        prepare(type, id)
        openMeta = meta
        streamsVideo = videoId
        found = streams
        this.settled = settled
        fitSpeed = speed
        networkCap = netCap
    }

    /**
     * Just press Play (Lumen's streamChoice.choose): the stream chosen for this title before (kept even when the speed says
     * it's heavy: chosen by hand), else of the ready ones those that fit the connection (at most 75% of its speed, or the
     * lightest when none does), under the quality cap (the setting's and this network's), the best by Lumen's ranking
     */
    internal fun pick(list: List<Pair<Stream, Described>>): Pick? {
        val candidates = list.withIndex().filter { (_, p) ->
            !p.second.pending && !p.second.sample && p.second.source != "CAM" && ready(p.first, p.second) && key(p.first) !in rejected
        }.let { l -> l.filter { !silent(it.value.first) }.ifEmpty { l } }
        if (candidates.isEmpty()) return null
        // Search-based addons (Easynews) are a last resort: picked only once every addon has answered and none of the
        // others' plays, or after several of theirs turned out not to (Easynews has played another show's episode)
        val main = candidates.filter { !Matching.searchBased(it.value.first.source) }
        val failed = list.count { (s, _) -> !Matching.searchBased(s.source) && key(s) in rejected }
        val usableAll = when {
            main.isNotEmpty() && failed < LAST_RESORT_AFTER -> main
            main.isNotEmpty() -> candidates
            settled || failed >= LAST_RESORT_AFTER -> candidates
            else -> return null
        }
        // (Dolby Vision only, on an iPhone or iPad: left out while there's anything else, unless chosen by hand)
        val hand = lumos.rememberedChoice(openId)?.startsWith("!") == true
        val playable = if (!lumos.avoidDolbyVisionOnly || hand) usableAll else usableAll.filter { !it.value.second.dvOnly }.ifEmpty { usableAll }
        // (the version chosen on the page, else the film as released; any there is when that's not among them)
        val wanted = lumos.versionFor(openId)
        val usable = playable.filter { it.value.second.edition == wanted }.ifEmpty { playable }
        val memory = lumos.rememberedChoice(openId)
        val remembered = memory?.let { m ->
            val (source, res, group) = (m.removePrefix("!").split("|", limit = 3) + listOf("", "", "")).take(3)
            usable.firstOrNull { group.isNotEmpty() && it.value.first.bingeGroup == group }
                ?: usable.firstOrNull { it.value.first.source == source && it.value.second.res.toString() == res }
        }
        val rate = { x: IndexedValue<Pair<Stream, Described>> -> mbps(x.value.first, x.value.second) }
        // (what this device plays for hours without stopping: Lumos.steadyMbps)
        val steady = { x: IndexedValue<Pair<Stream, Described>> -> lumos.steadyMbps <= 0 || rate(x) <= lumos.steadyMbps }
        if (remembered != null && (memory.startsWith("!") || (steady(remembered) && (remembered.value.second.res >= 2160 || fitSpeed <= 0)))) return Pick(remembered.index, "same", null)
        // (the one chosen by hand is gone: "Show me the list" leaves it to them)
        if (memory != null && remembered == null && lumos.fallbackAsk) return null
        // (a size that can't be this video's own, a whole season's as one episode's: only when there's nothing else)
        val trusted = usable.filter { !unlikely(it.value.first, it.value.second) }.ifEmpty { usable }
        var fit = trusted
        if (fitSpeed > 0) {
            // (a 4K file's busy scenes run well above its average: it needs a fifth more room to play through them)
            val peak = { x: IndexedValue<Pair<Stream, Described>> -> if (x.value.second.res >= 2160) Speed.PEAK_4K else 1.0 }
            val fits = trusted.filter { rate(it) * peak(it) <= fitSpeed * Speed.HEADROOM }
            val lightest = trusted.minOf(rate)
            fit = fits.ifEmpty { trusted.filter { rate(it) == lightest } }
        }
        if (lumos.steadyMbps > 0) fit = fit.filter(steady).ifEmpty { val lightest = fit.minOf(rate); fit.filter { rate(it) == lightest } }
        // (the preferred addon's, when it has any that suit)
        val want = lumos.preferredAddon.trim().lowercase()
        if (want.isNotEmpty()) fit.filter { it.value.first.source.lowercase().contains(want) }.takeIf { it.isNotEmpty() }?.let { fit = it }
                val limit = listOf(lumos.qualityCap, networkCap).filter { it > 0 }.minOrNull() ?: Int.MAX_VALUE
        val allowed = fit.filter { it.value.second.res <= limit }
        val lowest = fit.minOf { it.value.second.res }
        val pool = allowed.ifEmpty { fit.filter { it.value.second.res == lowest } }
        val first = best(pool, 1).first()
        // (not over the IMAX version they asked to have first)
        val chosen = if (!lumos.dolbyVisionFirst || first.value.second.dv || (lumos.preferImax && first.value.second.imax)) first else
            best(pool.filter { it.value.second.let { d -> d.dv && !d.lesser && d.res == first.value.second.res && d.edition == first.value.second.edition } }, 1).firstOrNull() ?: first
        val top = best(trusted, 1).first()
        // (an old memory below 4K, maybe never chosen by hand: kept only when there's no 4K the connection easily plays)
        if (remembered != null && steady(remembered) && !(chosen.value.second.res >= 2160 && rate(chosen) * Speed.PEAK_4K <= fitSpeed * Speed.HEADROOM))
            return Pick(remembered.index, "same", null)
        val lowered = if (chosen.value.second.res < top.value.second.res)
            Triple(top.value.second.res, chosen.value.second.res, if (limit < top.value.second.res) "cap" else "speed") else null
        return Pick(chosen.index, "best", lowered)
    }

    /**
     * The stream as a Stremio player address (#/player/<stream>/<addon>/<addon>/<type>/<id>/<video>), as Lumen's player and
     * stream list read it: which title, episode and stream is playing
     */
    private fun playLink(s: Stream): String {
        val key = (s.url ?: "${s.infoHash}:${s.fileIdx ?: -1}").encodeURLParameter()
        return "#/player/$key/lumos/lumos/$openType/${openId.encodeURLParameter()}/${(streamsVideo ?: openId).encodeURLParameter()}"
    }

    /** Lumen's label (quickPlay.label): "4K · Dolby Vision · Blu-ray" */
    private fun label(d: Described) = listOfNotNull(
        qualityName(d.res),
        "IMAX".takeIf { d.imax },
        if (d.dv) "Dolby Vision" else if (d.hdr) "HDR" else null,
        mapOf("Remux" to "Disc quality", "BluRay" to "Blu-ray", "WEB" to "Web", "HDTV" to "TV broadcast", "CAM" to "Cinema recording", "Other" to "Video")[d.source],
        d.edition,
    ).joinToString(" · ")
    /** What a version's streams come in: "4K Dolby Vision, 1080p · Atmos · 12 streams · 18–62 GB" */
    private fun comesIn(ds: List<Described>): String {
        val pictures = ds.filter { it.res > 0 }.groupBy { it.res }.entries.sortedByDescending { it.key }.map { (r, g) ->
            qualityName(r) + when { g.any { it.dv } -> " Dolby Vision"; g.any { it.hdr } -> " HDR"; else -> "" }
        }
        val sizes = ds.map { it.size / 1e9 }.filter { it > 0.05 }
        fun gb(x: Double) = if (x >= 10) x.toInt().toString() else (kotlin.math.round(x * 10) / 10).toString()
        return listOfNotNull(
            pictures.joinToString(", "),
            "IMAX".takeIf { ds.any { it.imax } },
            "Atmos".takeIf { ds.any { it.atmos } },
            if (ds.size == 1) "1 stream" else "${ds.size} streams",
            sizes.takeIf { it.isNotEmpty() }?.let { if (it.min() == it.max()) "${gb(it.min())} GB" else "${gb(it.min())}–${gb(it.max())} GB" },
        ).joinToString(" · ")
    }

    private fun qualityName(r: Int) = when (r) { 2160 -> "4K"; 1440 -> "1440p"; 1080 -> "1080p"; 720 -> "720p"; 0 -> "Unknown"; else -> "SD" }

    private fun option(s: Stream, d: Described) = buildJsonObject {
        put("play", playLink(s))
        put("addon", s.source)
        put("filename", s.filename ?: s.title?.lineSequence()?.firstOrNull() ?: "")
        put("label", label(d))
        put("torrent", s.url == null && s.infoHash != null)
        put("provider", d.provider); put("site", d.site); put("codec", d.codec)
        put("instant", ready(s, d)); put("pending", d.pending); put("lesser", d.lesser)
        put("res", d.res); put("hdr", d.hdr); put("dv", d.dv); put("imax", d.imax); put("atmos", d.atmos)
        put("hdr10plus", d.hdr10plus); put("openMatte", d.openMatte); put("threeD", d.threeD)
        put("size", (s.size?.toDouble() ?: d.size)); put("seeds", d.seeds); put("source", d.source)
        put("langs", JsonArray(d.langs.map(::JsonPrimitive))); put("mbps", round1(mbps(s, d))); put("claimed", 0)
        d.edition?.let { put("edition", it) }
    }


    // ---- In the player: other streams of what's playing ----

    /** [streams] as last shown, and the one playing (set by [source]) */
    private var shown = listOf<Pair<Stream, Described>>()
    private var playing: Stream? = null
    /** Streams that turned out not to be videos (an addon's error page or clip): never picked again by themselves */
    private val rejected = mutableSetOf<String>()
    /** Streams whose server didn't answer the check before playing, and when: passed over for a couple of minutes, while there's another */
    private val quiet = mutableMapOf<String, Long>()
    private fun silent(s: Stream) = quiet[key(s)]?.let { lumos.clock() - it < QUIET_MS } == true

    private fun key(s: Stream) = s.url ?: "${s.infoHash}:${s.fileIdx}"
    private fun same(a: Stream, b: Stream) = if (b.url != null) a.url == b.url else a.infoHash == b.infoHash && a.fileIdx == b.fileIdx

    /** The open title's length in minutes, from its runtime ("2h 15min", "136 min"), 0 if unknown */
    private val minutes: Int get() {
        val r = openMeta?.runtime ?: return 0
        minutesMemo?.let { (text, n) -> if (text == r) return n }
        val h = HOURS.find(r)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val m = MINS.find(r)?.groupValues?.get(1)?.toIntOrNull() ?: if (h == 0) DIGITS.find(r)?.value?.toIntOrNull() ?: 0 else 0
        return (h * 60 + m).also { minutesMemo = r to it }
    }
    /** How long a version runs, when its streams' names say ("2h 58m", "178 min", "⏱ 2:58:00"): the most often said */
    private fun statedMinutes(streams: List<Stream>): Int? = streams.mapNotNull { st ->
        val text = listOfNotNull(st.name, st.title, st.filename).joinToString(" ")
        STATED_HM.find(text)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
            ?: STATED_CLOCK.find(text)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
            ?: STATED_MIN.find(text)?.groupValues?.get(1)?.toInt()
    }.filter { it in 40..600 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private fun hoursAndMinutes(m: Int) = if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"

    /** (worked out once a title: the ranking asks for it for every stream) */
    private var minutesMemo: Pair<String, Int>? = null

    private fun size(s: Stream, d: Described) = s.size?.toDouble() ?: d.size

    /** The bitrate a stream needs: its size over the title's length, else a guess from its quality (streamChoice.mbps) */
    private fun mbps(s: Stream, d: Described): Double {
        val min = minutes
        val bytes = size(s, d)
        if (bytes > 0 && min > 0) return bytes * 8 / (min * 60) / 1e6
        return mapOf(2160 to 20.0, 1440 to 12.0, 1080 to 8.0, 720 to 4.0, 480 to 2.0)[d.res] ?: 8.0
    }

    /**
     * The size listed can't be this video's: it would need a bitrate no release of its kind has (New Girl's 22 minutes at
     * 60 Mbps, "1080p Web": a season's size on one episode). The limits are well over the heaviest real ones
     */
    internal fun unlikely(s: Stream, d: Described): Boolean {
        if (size(s, d) <= 0 || minutes <= 0) return false
        val most = when (d.source) {
            "Remux" -> when (d.res) { 2160 -> 160; 1440, 1080 -> 60; else -> 40 }
            "BluRay" -> when (d.res) { 2160 -> 140; 1440, 1080 -> 60; else -> 40 }
            else -> when (d.res) { 2160 -> 100; 1440, 1080 -> 35; 720 -> 20; 480 -> 12; else -> 100 }
        }
        return mbps(s, d) > most
    }

    /** Unified ranking: ready, resolution, IMAX preference, DV/HDR, source, bitrate, demoting lesser (3D/HFR/upscaled) */
    internal fun rank(s: Stream, d: Described): Double {
        val range = if (d.dv) 3 else if (d.hdr) 2 else 0
        val rate = if (size(s, d) > 0 && minutes > 0 && !unlikely(s, d)) minOf(10.0, mbps(s, d) / 10) else 0.0
        val source = mapOf("Remux" to 6, "BluRay" to 4, "WEB" to 2, "HDTV" to 1, "CAM" to -10)[d.source] ?: 0
        val imax = if (d.imax && lumos.preferImax) 20 else 0
        // (another version (Extended, Encore...) only where the film as released isn't there at the same quality)
        val edition = if (d.edition != null) 7 else 0
        return (if (ready(s, d)) 1e5 else 0.0) + d.res * 10 + range + source + rate + imax - edition - (if (d.lesser || (d.dvOnly && lumos.avoidDolbyVisionOnly)) 15000 else 0)
    }

    private fun best(list: List<IndexedValue<Pair<Stream, Described>>>, n: Int): List<IndexedValue<Pair<Stream, Described>>> {
        val order = ranked(list.map { it.value }).withIndex().associate { (i, p) -> p to i }
        return list.sortedBy { order[it.value] ?: Int.MAX_VALUE }.take(n)
    }

    /** What can stand in for the stream playing: not it, not a sample, a cinema recording or a debrid download not ready */
    private fun pool(): List<IndexedValue<Pair<Stream, Described>>> {
        val now = playing ?: return emptyList()
        return shown.withIndex().filter { (_, p) -> !same(p.first, now) && !p.second.sample && p.second.source != "CAM" && !p.second.pending && ready(p.first, p.second) }
    }

    private fun shownOption(x: IndexedValue<Pair<Stream, Described>>) = buildJsonObject {
        option(x.value.first, x.value.second).forEach { (k, v) -> put(k, v) }
        put("index", x.index)
    }

    /** The player's Streams button: other streams of what's playing, grouped by what they change ([nowMbps]: the playing file's bitrate, 0 if unknown) */
    fun alternatives(nowMbps: Double): String {
        val now = playing?.let { p -> shown.firstOrNull { same(it.first, p) } }
        val groups = buildJsonArray {
            if (now != null) {
                val pool = pool()
                val d = now.second
                val current = if (nowMbps > 0) nowMbps else mbps(now.first, d)
                fun group(title: String, list: List<IndexedValue<Pair<Stream, Described>>>) {
                    if (list.isNotEmpty()) add(buildJsonObject { put("title", title); putJsonArray("options") { list.forEach { add(shownOption(it)) } } })
                }
                val lower = pool.map { it.value.second.res }.filter { it in 1 until d.res }.distinct().sortedDescending()
                    .flatMap { r -> best(pool.filter { it.value.second.res == r }, 1) }
                group("Lower resolution", lower.take(3))
                group("Lighter at ${qualityName(d.res)}", best(pool.filter { it.value.second.res == d.res && mbps(it.value.first, it.value.second) <= current * 0.8 }, 3))
                group(if (d.hdr) "Not HDR" else "HDR", best(pool.filter { if (d.hdr) !it.value.second.hdr && it.value.second.res >= minOf(d.res, 1080) else it.value.second.hdr && it.value.second.res >= d.res }, 2))
                group("All streams", best(pool, 25))
            }
        }
        return buildJsonObject { put("groups", groups) }.toString()
    }

    /** It's buffering: up to three lighter streams that fit the speed the player's getting ([mbps]) */
    fun lighter(mbps: Double, nowMbps: Double): String {
        // (what the player really got while buffering: the next pick fits it)
        if (mbps > 0) scope.launch { lumos.speed.add(mbps, "stall") }
        val now = playing?.let { p -> shown.firstOrNull { same(it.first, p) } } ?: return "[]"
        val current = if (nowMbps > 0) nowMbps else mbps(now.first, now.second)
        val cap = minOf(current * 0.8, if (mbps > 0) mbps * 0.75 else Double.MAX_VALUE)
        val list = best(pool().filter { mbps(it.value.first, it.value.second) <= cap }, 3)
        return buildJsonArray { list.forEach { add(shownOption(it)) } }.toString()
    }

    /**
     * The seek bar's previews: the lightest web stream of [videoId] (720p, else 1080p, else what there is) of the same
     * version as the one playing (an Extended cut's pictures aren't where the released film's are), and lighter than it.
     * None lighter of that version: {"none": true}, and the seek bar shows the time alone
     */
    fun previewSource(videoId: String): String? {
        if (videoId != streamsVideo) return null
        val now = playing?.let { p -> shown.firstOrNull { same(it.first, p) } }
        val web = shown.filter { (s, d) -> s.url?.startsWith("http") == true && !d.sample && !d.pending && d.source != "CAM" && d.res >= 480 }
            .filter { (s, d) -> now == null || (d.edition == now.second.edition && d.res < now.second.res && !same(s, now.first)) }
        if (now != null && web.isEmpty()) return buildJsonObject { put("none", true) }.toString()
        val pick = listOf(720, 1080, 480, 1440, 2160).map { r -> web.filter { it.second.res == r } }.firstOrNull { it.isNotEmpty() } ?: return null
        val (s, d) = pick.minBy { size(it.first, it.second).takeIf { v -> v > 0 } ?: Double.MAX_VALUE }
        return buildJsonObject {
            put("url", s.url!!); putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }; put("label", label(d))
        }.toString()
    }

    /**
     * The versions of the open title its streams come in, when there's more than one: [{edition (null: as released), label
     * (the best quality it comes in), streams}], the one chosen marked "chosen"; [] when there's only the one
     */
    fun versions(): String {
        val list = described()
        val groups = list.groupBy { it.second.edition }
        if (groups.size < 2) return "[]"
        val chosen = lumos.versionFor(openId)
        val order = groups.keys.sortedWith(compareBy<String?> { it != null }.thenBy { it })
        return buildJsonArray {
            for (e in order) {
                val streams = groups.getValue(e)
                val (_, d) = streams.first()
                add(buildJsonObject {
                    e?.let { put("edition", it) }
                    put("label", listOfNotNull(qualityName(d.res), if (d.dv) "Dolby Vision" else if (d.hdr) "HDR" else null, "IMAX".takeIf { d.imax }).joinToString(" · "))
                    put("streams", streams.size)
                    put("chosen", e == chosen)
                    // (the info button: what this version is, and what it comes in)
                    put("name", e ?: AS_RELEASED)
                    put("about", Editions.about(e))
                    put("comesIn", comesIn(streams.map { it.second }))
                    // (as released: the title's own running time; another cut: only where its streams say how long it is)
                    put("runtime", (if (e == null) minutes.takeIf { it > 0 } else statedMinutes(streams.map { it.first }))?.let(::hoursAndMinutes) ?: "Not listed")
                })
            }
        }.toString()
    }

    /** The version Play plays for the open title (null: as released); a stream chosen by hand before is forgotten */
    fun chooseVersion(edition: String?) {
        lumos.chooseVersion(openId, edition)
        lumos.forgetChoice(openId)
        touchStreams()
    }

    /** A web stream's address, headers and listed size, to look at before it's played (null for a torrent) */
    fun probe(index: Int): String? {
        val (s, d) = shown.getOrNull(index) ?: return null
        val url = s.url?.takeIf { it.startsWith("http") } ?: return null
        return buildJsonObject { put("url", url); putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }; put("size", size(s, d)); put("about", about(s, d)) }.toString()
    }

    /** A stream in a line for the log: its addon, server (never its whole address, which can carry a key), cached mark, size and label */
    private fun about(s: Stream, d: Described): String = listOfNotNull(
        s.source,
        s.url?.substringAfter("://", "")?.substringBefore('/')?.substringAfterLast('@')?.takeIf { it.isNotEmpty() },
        if (d.instant) "cached" else if (d.pending) "NOT cached" else "no cached mark",
        qualityName(d.res) + " " + d.source,
        "${round1(size(s, d) / 1e9)} GB, ${round1(mbps(s, d))} Mbps" + if (unlikely(s, d)) " (unlikely size)" else "",
        s.name?.replace(Regex("""\s+"""), " ")?.take(80)?.let { "\"$it\"" },
    ).joinToString(" · ")

    /** Its server didn't answer in time: passed over for now, not for good (it may only be slow, or the connection is) */
    fun noAnswer(index: Int): Boolean {
        val (s, _) = shown.getOrNull(index) ?: return false
        quiet[key(s)] = lumos.clock()
        return true
    }

    /** A stream that turned out not to be a video: Just press Play passes it over from now on */
    fun reject(index: Int): Boolean {
        val (s, _) = shown.getOrNull(index) ?: return false
        rejected += key(s)
        return true
    }

    /** An addon's own name, from its manifest (by its link) */
    @Throws(Exception::class)
    suspend fun addonName(url: String): String? {
        val base = Addon(url, lumos.http).base
        return lumos.engine.addons.firstOrNull { it.base == base }?.let { runCatching { it.manifest().name }.getOrNull() }
    }

    /** The stream addons' names (Settings → Preferred addon), Cinemeta left out */
    @Throws(Exception::class)
    suspend fun addonNames(): List<String> = lumos.engine.addons.mapNotNull { a ->
        runCatching { a.manifest() }.getOrNull()?.takeIf { m -> m.resources.containsKey("stream") }?.name
    }.distinct()

    // ---- Speed per network (Settings → Networks) ----

    /** As the app starts: a speed test a little later, so the first Play has a speed to go on */
    fun warmSpeed() { if (lumos.matchSpeed) lumos.speed.warm() }

    /** What the player got filling its buffer on this network */
    fun networkSample(mbps: Double) { if (mbps > 0) scope.launch { lumos.speed.add(mbps, "fill") } }

    @Throws(Exception::class)
    suspend fun networks(): String = lumos.speed.list()

    /** [cap]: 0, 2160, 1080 or 720 (-1: unchanged); [name] null: unchanged */
    fun setNetwork(id: String, name: String?, cap: Int, relearn: Boolean) = lumos.speed.set(id, name, cap.takeIf { it >= 0 }, relearn)

    fun forgetNetwork(id: String) = lumos.speed.forget(id)

    // ---- What the player needs besides the stream ----

    private val skips = Skips(lumos.http)

    /** Skip Intro, Recap and the credits' start for a video (JSON: [{type, start, end}]) */
    @Throws(Exception::class)
    suspend fun skipSegments(type: String, metaId: String, videoId: String): String = buildJsonArray {
        skips.of(type, metaId, videoId).forEach { k -> add(buildJsonObject { put("type", k.type); put("start", k.start); put("end", k.end?.let(::JsonPrimitive) ?: JsonNull) }) }
    }.toString()

    /** The subtitle addons asked for [videoId]'s while its page is up, so Play finds them there (they're kept half an hour) */
    fun subtitlesAhead(type: String, videoId: String) {
        scope.launch { addonSubtitles(type, videoId) }
    }

    /** What the subtitle addons have for a video: one asking shared by the page and Play. None found, or an addon missing, isn't kept */
    private suspend fun addonSubtitles(type: String, videoId: String): Deferred<List<Subtitle>> = subtitleLock.withLock {
        val addons = lumos.engine.addons
        val asked = addons.joinToString("|") { it.base } + " " + videoId
        subtitlesKept[asked]?.takeIf { lumos.clock() - it.first < SUBTITLES_MS }?.let { return@withLock it.second }
        if (subtitlesKept.size > 20) subtitlesKept.clear()
        val asking = scope.async {
            var missing = false
            val all = withTimeoutOrNull(10_000) {
                addons.map { a ->
                    async {
                        val m = withTimeoutOrNull(Engine.MANIFEST_MS) { runCatching { a.manifest() }.getOrNull() }
                        if (m == null) missing = true
                        if (m != null && m.answers("subtitles", type, videoId)) runCatching { a.subtitles(type, videoId) }.getOrElse { missing = true; emptyList() } else emptyList()
                    }
                }.awaitAll().flatten()
            }.orEmpty()
            if (all.isEmpty() || missing) subtitleLock.withLock { subtitlesKept.remove(asked) }
            all
        }
        subtitlesKept[asked] = lumos.clock() to asking
        asking
    }
    private val subtitleLock = Mutex()
    private val subtitlesKept = mutableMapOf<String, Pair<Long, Deferred<List<Subtitle>>>>()

    /**
     * Subtitles for the player (pickSubtitles): the playing stream's own, then the subtitle addons' (2 s at most), up to
     * three per language with [language] and English first; the first in [language] is marked to start with the video
     */
    @Throws(Exception::class)
    suspend fun subtitles(type: String, videoId: String, language: String): String {
        val own = playing?.subtitles.orEmpty().map { it to "stream" }
        val fromAddons = withTimeoutOrNull(2000) { addonSubtitles(type, videoId).await() }.orEmpty().map { it to "addon" }
        fun rank(lang: String) = if (language.isNotEmpty() && Languages.same(lang, language)) 0 else if (Languages.same(lang, "eng")) 1 else 2
        val sorted = (own + fromAddons).sortedWith(compareBy({ rank(it.first.lang) }, { if (it.second == "stream") 0 else 1 }))
        val count = mutableMapOf<String, Int>()
        var started = false
        return buildJsonArray {
            var n = 0
            for ((sub, source) in sorted) {
                val c = (count[sub.lang] ?: 0) + 1
                count[sub.lang] = c
                if (c > 3) continue
                add(buildJsonObject {
                    put("url", sub.url); put("lang", sub.lang); put("source", source)
                    put("label", Languages.name(sub.lang) + if (c > 1) " $c" else "")
                    if (language.isNotEmpty() && !started && Languages.same(sub.lang, language)) { put("start", true); started = true }
                })
                if (++n >= 45) break
            }
        }.toString()
    }

    private fun round1(x: Double) = kotlin.math.round(x * 10) / 10

    /** This profile's My List (Lumen's Library), latest added first */
    fun myList(): String = buildJsonObject {
        putJsonArray("items") {
            lumos.myListEntries().forEach { (id, e) ->
                add(buildJsonObject {
                    put("id", id); put("type", e.str("type") ?: "movie"); put("name", e.str("name") ?: "")
                    e.str("poster")?.let { put("poster", it) }; put("inLibrary", true); put("watched", id in lumos.watchedIds())
                })
            }
        }
    }.toString()

    // ---- Profiles ----

    fun viewers(): String = buildJsonObject {
        putJsonArray("list") {
            lumos.profiles().forEach { p -> add(buildJsonObject { put("id", p.id); put("name", p.name); p.colour?.let { put("colour", it) }; put("kids", p.kids) }) }
        }
        put("current", lumos.viewer)
    }.toString()

    // ----

    private fun title(m: MetaPreview) = buildJsonObject { titleFields(m) }

    private fun JsonObjectBuilder.titleFields(m: MetaPreview) {
        put("id", m.id); put("type", m.type); put("name", m.name)
        m.poster?.let { put("poster", it) }; m.background?.let { put("background", it) }; m.logo?.let { put("logo", it) }
        m.releaseInfo?.let { put("year", it) }; m.imdbRating?.let { put("imdb", it) }
        m.description?.let { put("description", it) }
        put("genres", JsonArray(m.genres.map(::JsonPrimitive)))
        put("inLibrary", lumos.inMyList(m.id))
        put("watched", m.id in lumos.watchedIds())
    }

    private fun enc(s: String) = s.encodeURLParameter()
}

private suspend fun Addon.name(): String = runCatching { manifest().name }.getOrDefault(base)
