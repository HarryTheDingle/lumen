package lumos.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.GuideChannelRow
import lumos.iptv.GuideStreamLinker
import lumos.iptv.IptvCodec
import lumos.iptv.IptvProfilePrefs
import lumos.iptv.IptvRepository
import lumos.iptv.IptvSource
import lumos.iptv.ProviderForm
import lumos.iptv.iptvJson
import lumos.iptv.SavedSportsTeam
import lumos.iptv.SportsFixture
import lumos.iptv.SportsStreamResolver
import lumos.iptv.StreamRanker
import lumos.iptv.StreamSource

/**
 * Live TV for the iPhone and iPad: what the TV's LiveTvStore does, in the engine, answering in JSON (as [Phone] does) so
 * Swift never handles the IPTV classes. The profile's synced providers are loaded into an [IptvRepository] with the UK
 * guide from the sync server; then the guide, the channel lists, search, a channel's streams (best first, as the TV ranks
 * them), favourites and recents, and Sports (fixtures, the profile's teams, which channels show a match).
 *
 * Heavy work (a provider's whole playlist, the guide) runs on [Dispatchers.Default]: Swift calls in on the main thread.
 * Times are the phone's clock, in milliseconds, passed in.
 */
class PhoneLive(private val lumos: Lumos) {
    private val lock = Mutex()
    private var repo: IptvRepository = lumos.newIptvRepository()
    private var sources: List<IptvSource> = emptyList()
    private var prefs = IptvProfilePrefs()
    private var visible: List<CanonicalChannel> = emptyList()
    private var guideRows: List<GuideChannelRow> = emptyList()
    private var sportsRows: List<GuideChannelRow> = emptyList()
    private var loadedFor: String? = null
    private var loadedAt = 0L
    private var guideAt = 0L
    private var bandwidth: Long? = null

    /** A phone or iPad screen: 1080p at most (4K wastes the line and the battery) */
    private val maxHeight = 1080

    /** Whether this profile has a provider switched on (Live TV shows only then, as on the TV) */
    fun hasSources(): Boolean = readSources().any { it.enabled }

    private fun readSources(): List<IptvSource> = lumos.iptvSourcesJson()?.let(IptvCodec::decodeSources).orEmpty()
    private fun readPrefs(): IptvProfilePrefs = lumos.iptvPrefsJson()?.let(IptvCodec::decodePrefs) ?: IptvProfilePrefs()

    /**
     * Loads the providers' channels and the UK guide (again after 30 minutes, or when the profile or its providers
     * changed, or [force]). Answers `{channels, sources, error?}`.
     */
    suspend fun load(nowMs: Long, force: Boolean): String = lock.withLock {
        runCatching { lumos.syncNow() }
        val nextSources = readSources()
        prefs = readPrefs()
        val key = lumos.viewer + "|" + nextSources.filter { it.enabled }.joinToString(",") { it.id + it.priority }
        val fresh = !force && key == loadedFor && nowMs - loadedAt < 30 * 60_000L && visible.isNotEmpty()
        var error: String? = null
        if (!fresh) {
            sources = nextSources
            bandwidth = runCatching { lumos.estimatedBandwidthBps() }.getOrNull()?.takeIf { it > 0 }
            val staging = lumos.newIptvRepository()
            val needGuide = force || guideAt == 0L || nowMs - guideAt > 3 * 3_600_000L
            val oldGuide = repo.epg.exportGuideChannels()
            val oldBuiltIn = repo.epg.exportBuiltInProgrammes()
            val result = coroutineScope {
                val loading = async { withContext(Dispatchers.Default) { staging.loadSources(nextSources, prefs, nowMs, maxHeight, bandwidth) } }
                val guide = async {
                    if (needGuide && lumos.signedIn) runCatching { lumos.ukEpg(nowMs - 6 * 3_600_000L, nowMs + 48 * 3_600_000L) }.getOrNull() else null
                }
                val ukJson = guide.await()
                val took = !ukJson.isNullOrBlank() && withContext(Dispatchers.Default) { runCatching { staging.loadUkEpgJson(ukJson!!) }.getOrDefault(0) } > 0
                if (took) { guideAt = nowMs; days.clear() } else {
                    if (oldGuide.isNotEmpty()) staging.epg.putGuideChannels(oldGuide)
                    if (oldBuiltIn.isNotEmpty()) staging.epg.putBuiltInUkEpg(oldBuiltIn)
                }
                loading.await()
            }
            repo = staging
            loadedFor = key
            loadedAt = nowMs
            if (result.channels.isEmpty()) error = result.reports.firstOrNull { !it.success }?.error
            derive(result.channels, nowMs)
        } else {
            derive(repo.currentChannels(), nowMs)
        }
        buildJsonObject {
            put("channels", visible.size)
            put("sources", sources.count { it.enabled })
            put("guide", guideRows.size)
            error?.let { put("error", it) }
        }.toString()
    }

    /** The guide beyond what [load] fetches (six hours back, two days on), a day at a time as the Guide's asked for it */
    private val days = mutableSetOf<Long>()
    private var fetched: Pair<Long, List<EpgProgramme>>? = null

    /** Fetches the guide from [fromMs] to [toMs] when it isn't here yet. True when there's a new day: [addDay] puts it in */
    suspend fun fetchDay(fromMs: Long, toMs: Long): Boolean {
        val here = fromMs >= guideAt - 6 * 3_600_000L && toMs <= guideAt + 48 * 3_600_000L
        if (here || fromMs in days || !lumos.signedIn) return false
        val json = runCatching { lumos.ukEpg(fromMs, toMs) }.getOrNull() ?: return false
        val list = withContext(Dispatchers.Default) {
            val aside = lumos.newIptvRepository()
            runCatching { aside.loadUkEpgJson(json) }
            aside.epg.exportBuiltInProgrammes()
        }
        if (list.isEmpty()) return false
        fetched = fromMs to list
        return true
    }

    /** Puts what [fetchDay] found in the guide (called where the guide is read, so the two never overlap) */
    fun addDay() {
        val (from, list) = fetched ?: return
        fetched = null
        repo.epg.putBuiltInUkEpg(list)
        days += from
    }

    private suspend fun derive(all: List<CanonicalChannel>, nowMs: Long) = withContext(Dispatchers.Default) {
        visible = all.filterNot { it.id in prefs.hiddenChannels }
        val guides = repo.epg.guideChannels()
        val priorities = sources.associate { it.id to it.priority }
        guideRows = GuideStreamLinker.mainGuide(guides, visible, repo.health, prefs, priorities, nowMs, maxHeight, bandwidth)
        sportsRows = GuideStreamLinker.sportsLive(guides, visible, repo.health, prefs, priorities, nowMs, maxHeight, bandwidth)
    }

    // ---- Providers: added, switched off and removed on the phone (the account's, synced: the TV's QR page fills the same list) ----

    /** This account's providers: [{id, name, type, enabled, detail}] (no passwords) */
    fun sources(): String = JsonArray(readSources().map { s ->
        buildJsonObject {
            put("id", s.id); put("name", s.name); put("type", ProviderForm.type(s)); put("enabled", s.enabled)
            put("detail", ProviderForm.describe(s))
        }
    }).toString()

    /** The fields a pasted login message gives, as JSON (only those it has) */
    fun readPaste(text: String): String = JsonObject(ProviderForm.read(text).mapValues { JsonPrimitive(it.value) }).toString()

    /** Whether the form ([fieldsJson]) has what its type needs */
    fun formReady(fieldsJson: String): Boolean = ProviderForm.ready(fields(fieldsJson))

    /**
     * Adds a provider from the form ([fieldsJson]: type, name, server, username, password, playlist, guide, portal, mac,
     * connections); the same login again replaces it. Synced first and after, so one added elsewhere isn't lost. Null when
     * it's added, else what's wrong
     */
    suspend fun addSource(fieldsJson: String, nowMs: Long): String? {
        runCatching { lumos.syncNow() }
        val list = readSources()
        val made = when (val r = ProviderForm.build(fields(fieldsJson))) {
            is ProviderForm.Result.Problem -> return r.message
            is ProviderForm.Result.Made -> r.source
        }
        val same = list.indexOfFirst { ProviderForm.same(it, made) }
        val next = if (same >= 0) list.toMutableList().also { l ->
            l[same] = ProviderForm.build(fields(fieldsJson), list[same].id).let { (it as ProviderForm.Result.Made).source }
        } else list + made
        writeSources(next, nowMs)
        return null
    }

    /** A provider switched on or off (off: its channels go, it stays in the list) */
    suspend fun setSourceEnabled(id: String, on: Boolean, nowMs: Long) {
        runCatching { lumos.syncNow() }
        writeSources(readSources().map { if (it.id == id) ProviderForm.withEnabled(it, on) else it }, nowMs)
    }

    /** A provider removed from the account (every device loses it) */
    suspend fun removeSource(id: String, nowMs: Long) {
        runCatching { lumos.syncNow() }
        writeSources(readSources().filterNot { it.id == id }, nowMs)
    }

    private suspend fun writeSources(list: List<IptvSource>, nowMs: Long) {
        lumos.setIptvSourcesJson(IptvCodec.encodeSources(list), nowMs)
        // (the channels are loaded again next time Live TV asks)
        loadedFor = null
        runCatching { lumos.syncNow() }
    }

    private fun fields(json: String): Map<String, String> =
        runCatching { iptvJson.parseToJsonElement(json) as? JsonObject }.getOrNull().orEmpty()
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    // ---- What the screens show ----

    private fun programme(p: EpgProgramme?): JsonElement =
        if (p == null) JsonPrimitive(null as String?) else IptvCodec.json.encodeToJsonElement(p)

    private fun channel(c: CanonicalChannel, nowMs: Long?): JsonObject = buildJsonObject {
        put("id", c.id)
        put("name", c.name)
        c.number?.let { put("number", it) }
        put("category", c.category.label)
        c.logoUrl?.let { put("logo", it) }
        put("catchupDays", if (c.hasCatchup) c.maxCatchupDays else 0)
        put("favourite", c.id in prefs.favourites)
        if (nowMs != null) {
            val (now, next) = repo.epg.nowAndNext(c, nowMs)
            put("now", programme(now))
            put("next", programme(next))
        }
    }

    private fun row(r: GuideChannelRow, fromMs: Long, toMs: Long, nowMs: Long): JsonObject = buildJsonObject {
        put("id", r.guideChannel.id)
        put("name", r.guideChannel.name)
        r.guideChannel.number?.let { put("number", it) }
        r.logoUrl?.let { put("logo", it) }
        r.linkedChannel?.let { put("channelId", it.id); put("favourite", it.id in prefs.favourites) }
        put("playable", r.isPlayable)
        r.qualityBadge?.let { put("quality", it) }
        put("catchup", r.hasCatchup)
        put("catchupDays", if (r.hasCatchup) r.linkedChannel?.maxCatchupDays ?: 0 else 0)
        val list = repo.epg.programmesInWindow(r.guideChannel.id, fromMs, toMs).ifEmpty {
            r.linkedChannel?.let { repo.epg.programmesInWindow(it, fromMs, toMs) }.orEmpty()
        }
        put("programmes", JsonArray(list.map(::programme)))
    }

    /** The guide (or Sports' channels, [sports]): each channel with its programmes between [fromMs] and [toMs] */
    fun guide(nowMs: Long, fromMs: Long, toMs: Long, sports: Boolean): String =
        JsonArray((if (sports) sportsRows else guideRows).map { row(it, fromMs, toMs, nowMs) }).toString()

    /** The TV tab's top: favourites, recently watched, sport on now, and the channel groups with their counts */
    fun overview(nowMs: Long): String {
        val byId = visible.associateBy { it.id }
        return buildJsonObject {
            put("favourites", JsonArray(prefs.favourites.mapNotNull { byId[it] }.map { channel(it, nowMs) }))
            put("recents", JsonArray(prefs.recentChannels.mapNotNull { byId[it] }.take(12).map { channel(it, nowMs) }))
            put("sportNow", JsonArray(repo.epg.liveSportsNow(visible, nowMs).take(20).map { (c, p) ->
                buildJsonObject { put("channel", channel(c, null)); put("programme", programme(p)) }
            }))
            put("groups", JsonArray(visible.groupingBy { it.category }.eachCount().entries.sortedBy { it.key.order }.map { (k, n) ->
                buildJsonObject { put("name", k.label); put("count", n) }
            }))
        }.toString()
    }

    /** Every channel in a group (its label, as [overview] gives it), with what's on now and next */
    fun channels(group: String, nowMs: Long): String =
        JsonArray(visible.filter { it.category.label == group }.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.name })).map { channel(it, nowMs) }).toString()

    /** A channel's programmes between [fromMs] and [toMs] (its own page) */
    fun programmes(channelId: String, fromMs: Long, toMs: Long): String {
        val c = visible.firstOrNull { it.id == channelId } ?: return "[]"
        return JsonArray(repo.epg.programmesInWindow(c, fromMs, toMs).map(::programme)).toString()
    }

    fun channelInfo(channelId: String, nowMs: Long): String? = visible.firstOrNull { it.id == channelId }?.let { channel(it, nowMs).toString() }

    /** Channels by name, and programmes on now, coming up, and to catch up on */
    fun search(query: String, nowMs: Long): String {
        val r = repo.epg.search(query, visible, nowMs)
        fun pairs(list: List<Pair<CanonicalChannel, EpgProgramme>>) = JsonArray(list.take(30).map { (c, p) ->
            buildJsonObject { put("channel", channel(c, null)); put("programme", programme(p)) }
        })
        return buildJsonObject {
            put("channels", JsonArray(r.channels.take(40).map { channel(it, nowMs) }))
            put("onNow", pairs(r.onNow))
            put("upcoming", pairs(r.upcoming))
            put("catchup", pairs(r.catchup))
        }.toString()
    }

    // ---- Playing ----

    private fun ranked(c: CanonicalChannel, nowMs: Long): List<StreamSource> = StreamRanker.rank(
        streams = c.streams,
        category = c.category,
        isEventChannel = c.isEventChannel,
        health = repo.health,
        preferredStreamId = prefs.preferredStreamByChannel[c.id],
        sourcePriorities = sources.associate { it.id to it.priority },
        nowMs = nowMs,
        maxHeight = maxHeight,
        bandwidthBps = bandwidth,
    )

    /**
     * The [attempt]th best stream of a channel, ready to play: `{url, headers, streamId, sourceId, total, quality}`. With
     * [startMs]/[endMs], that programme from the provider's catch-up. First (attempt 0, live) it checks the provider isn't
     * already in use by someone else (a one-connection line would knock them off): then `{conflict}` instead, unless
     * [anyway]. Null: no stream.
     */
    suspend fun play(channelId: String, attempt: Int, nowMs: Long, startMs: Long, endMs: Long, anyway: Boolean): String? {
        val c = visible.firstOrNull { it.id == channelId } ?: return null
        val list = ranked(c, nowMs).let { all -> if (startMs > 0) all.filter { it.catchup != null } else all }
        val stream = list.getOrNull(attempt) ?: return null
        if (attempt == 0 && startMs == 0L && !anyway) {
            conflict(stream)?.let { return buildJsonObject { put("conflict", it) }.toString() }
        }
        val resolved = if (startMs > 0) repo.resolveCatchupStream(stream, startMs, endMs, nowMs) ?: return null
        else repo.resolveLiveStream(stream)
        return buildJsonObject {
            put("url", resolved.url)
            put("headers", buildJsonObject { resolved.headers.forEach { (k, v) -> put(k, v) } })
            put("streamId", stream.id)
            put("sourceId", stream.sourceId)
            put("source", stream.sourceName)
            put("quality", stream.quality.badge)
            put("total", list.size)
            put("name", c.name)
            c.logoUrl?.let { put("logo", it) }
        }.toString()
    }

    /** Someone else watching on [stream]'s provider: who and what, in words (null: it's free) */
    private suspend fun conflict(stream: StreamSource): String? {
        val source = sources.firstOrNull { it.id == stream.sourceId } ?: return null
        return withTimeoutOrNull(4_000) {
            coroutineScope {
                val others = async {
                    if (!lumos.signedIn) emptyList() else runCatching {
                        lumos.iptvPresence("check", stream.sourceId)?.let(IptvCodec::decodePresenceOthers)
                    }.getOrNull().orEmpty()
                }
                val line = async { runCatching { repo.checkXtreamConnectionConflict(source, ownSourceActiveRecently = false) }.getOrNull() }
                val other = others.await().firstOrNull()
                val full = line.await()
                when {
                    other != null -> buildString {
                        append("${other.deviceName} is watching")
                        other.channelName?.takeIf { it.isNotBlank() }?.let { append(" $it") }
                        append(" on ${source.name}.")
                    }
                    full != null -> full.reason
                    else -> null
                }
            }
        }
    }

    /** How a stream went: the next ranking puts working ones first, and rests failing ones */
    fun played(streamId: String, ok: Boolean, nowMs: Long, startMs: Long) {
        if (ok) repo.health.recordSuccess(streamId, nowMs, startMs.takeIf { it > 0 }) else repo.health.recordFailure(streamId, nowMs)
    }

    /** Tells the other devices this one is watching (start, heartbeat) or has stopped (stop) */
    suspend fun presence(action: String, sourceId: String, channelName: String?) {
        if (!lumos.signedIn || sourceId.isBlank()) return
        runCatching { lumos.iptvPresence(action, sourceId, channelName) }
    }

    // ---- The profile's choices (synced) ----

    private fun savePrefs(next: IptvProfilePrefs, nowMs: Long) {
        prefs = next
        lumos.setIptvPrefsJson(IptvCodec.encodePrefs(next), nowMs)
    }

    /** Adds or takes away a favourite channel; answers whether it's one now */
    fun toggleFavourite(channelId: String, nowMs: Long): Boolean {
        val on = channelId !in prefs.favourites
        savePrefs(prefs.copy(favourites = if (on) prefs.favourites + channelId else prefs.favourites - channelId), nowMs)
        return on
    }

    fun recordRecent(channelId: String, nowMs: Long) {
        savePrefs(prefs.copy(recentChannels = (listOf(channelId) + prefs.recentChannels.filter { it != channelId }).take(20)), nowMs)
    }

    // ---- Sports ----

    private fun fixture(f: SportsFixture, nowMs: Long): JsonObject {
        val base = IptvCodec.json.encodeToJsonElement(f) as JsonObject
        val watch = if (visible.isEmpty()) emptyList() else SportsStreamResolver.resolve(
            f, visible, repo.health, prefs, sources.associate { it.id to it.priority }, nowMs, maxHeight, bandwidth,
        )
        return JsonObject(base + mapOf(
            "page" to JsonPrimitive(LivePages.sportOf(f)),
            "channels" to buildJsonArray {
                watch.distinctBy { it.channel.id }.take(4).forEach { w ->
                    add(buildJsonObject { put("id", w.channel.id); put("name", w.channel.name); w.channel.logoUrl?.let { put("logo", it) } })
                }
            },
        ))
    }

    /** Today's (or [date]'s, yyyyMMdd) fixtures, live first, each with the channels here that show it */
    suspend fun fixtures(sport: String?, date: String?, nowMs: Long): String {
        val list = runCatching { lumos.sportsFixtures(sport, date) }.getOrDefault(emptyList())
        return withContext(Dispatchers.Default) { JsonArray(list.map { fixture(it, nowMs) }).toString() }
    }

    /** The profile's teams, each with its live, last and next matches */
    suspend fun myTeams(nowMs: Long): String {
        val teams = readPrefs().favouriteTeams
        if (teams.isEmpty()) return "[]"
        val groups = runCatching { lumos.savedTeamsSchedule(teams) }.getOrDefault(emptyList())
        return withContext(Dispatchers.Default) {
            JsonArray(groups.map { g ->
                buildJsonObject {
                    put("team", IptvCodec.json.encodeToJsonElement(g.team))
                    put("live", JsonArray(g.live.map { fixture(it, nowMs) }))
                    put("past", JsonArray(g.past.takeLast(5).map { IptvCodec.json.encodeToJsonElement(it) }))
                    put("upcoming", JsonArray(g.upcoming.take(5).map { fixture(it, nowMs) }))
                }
            }).toString()
        }
    }

    suspend fun searchTeams(query: String): String =
        JsonArray(runCatching { lumos.searchSportsTeams(query) }.getOrDefault(emptyList()).map { IptvCodec.json.encodeToJsonElement(it) }).toString()

    /** Follows or stops following a team ([teamJson] as [searchTeams] or [myTeams] gives it); answers whether it's followed now */
    fun toggleTeam(teamJson: String, nowMs: Long): Boolean {
        val team = runCatching { IptvCodec.json.decodeFromString(SavedSportsTeam.serializer(), teamJson) }.getOrNull() ?: return false
        val current = readPrefs()
        val on = current.favouriteTeams.none { it.teamId == team.teamId && it.league == team.league }
        val next = if (on) current.favouriteTeams + team else current.favouriteTeams.filterNot { it.teamId == team.teamId && it.league == team.league }
        savePrefs(current.copy(favouriteTeams = next), nowMs)
        return on
    }

    fun hideScores(): Boolean = readPrefs().hideSportsScores

    /** Raw Sports JSON from the sync server ("/iptv/sports/<kind>", a league's table, a match) */
    suspend fun sportsJson(path: String): String = runCatching { lumos.sportsJson(path) }.getOrDefault("{}")
}
