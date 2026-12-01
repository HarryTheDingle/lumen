package com.notdxbi.dxbi.tv.lumen

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns
import androidx.annotation.RequiresApi
import com.notdxbi.dxbi.tv.live.LiveTvRuntime
import com.notdxbi.dxbi.tv.lumen.live.SportFilter
import com.notdxbi.dxbi.tv.lumen.live.matchesSport
import com.notdxbi.dxbi.tv.phone.Continue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import lumos.iptv.FixtureStatus
import lumos.iptv.SportsFixture
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class WatchNextKind(val code: Int) {
    CONTINUE(0),
    NEXT(1),
    NEW(2),
}

data class WatchNextEntry(
    val providerId: String,
    val title: String,
    val mediaType: Int,
    val kind: WatchNextKind,
    val season: Int?,
    val episode: Int?,
    val durationMs: Long,
    val positionMs: Long,
    val posterUri: String?,
    val intentUri: String,
    val engagementMs: Long,
    val author: String? = null,
    val shortDescription: String? = null,
    val isLive: Boolean = false,
    /** A match's kick-off and its likely end (UTC ms): the home screen works out live / finished from these itself, as
     * this row is only rewritten while Lumen is open */
    val startMs: Long = 0L,
    val endMs: Long = 0L,
)

object WatchNextSync {
    private const val MAX_ITEMS = 12
    private const val MAX_SPORTS_ITEMS = 8
    private const val MIN_RUNTIME_MS = 10 * 60_000L
    private const val CHANNEL_PROVIDER_ID = "lumen_continue_watching"
    private const val CHANNEL_DISPLAY_NAME = "Continue Watching"
    private const val CHANNEL_APP_LINK = "lumen://home"
    private const val SPORTS_CHANNEL_PROVIDER_ID = "lumen_live_sports"
    private const val SPORTS_CHANNEL_DISPLAY_NAME = "Live Sports"
    private const val SPORTS_CHANNEL_APP_LINK = "lumen://sports"
    private const val SPORTS_ART_TTL_MS = 6L * 3_600_000L

    private val SPORTSDB_LEAGUES = mapOf(
        "eng.1" to "4328", "eng.2" to "4329", "eng.3" to "4396", "uefa.champions" to "4480", "uefa.europa" to "4481",
        "eng.fa" to "4482", "eng.league_cup" to "4570", "sco.1" to "4330", "f1" to "4370",
        "irl" to "4373", "nascar-premier" to "4393", "ufc" to "4443", "atp" to "4464", "wta" to "4517", "pga" to "4425",
    )

    private val HOURS_MINUTES = Regex("""(\d+)\s*h(?:ours?|rs?)?(?:\s*(\d+)\s*m(?:in(?:utes?)?)?)?""", RegexOption.IGNORE_CASE)
    private val MINUTES = Regex("""(\d+)\s*m(?:in(?:utes?)?)?\b""", RegexOption.IGNORE_CASE)
    private val syncLock = Any()
    private val sportsArtCache = ConcurrentHashMap<String, Pair<Long, String>>()

    fun signature(items: List<Continue>): String = items
        .asSequence()
        .filter { it.title.id.isNotBlank() && it.title.name.isNotBlank() }
        .take(MAX_ITEMS)
        .joinToString("\n") { c ->
            val t = c.title
            listOf(t.id, t.type, t.name, c.progress, c.videoId.orEmpty(), c.newEpisodes, t.runtime.orEmpty(), t.poster.orEmpty(), t.background.orEmpty()).joinToString("|")
        }

    suspend fun sync(context: Context, items: List<Continue>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val app = context.applicationContext
        Tmdb.init(app.cacheDir)
        val entries = toEntries(items, System.currentTimeMillis())
        val authors = resolveOriginNetworks(items, entries.size)
        val enriched = entries.mapIndexed { idx, entry ->
            entry.copy(author = authors.getOrNull(idx))
        }
        synchronized(syncLock) {
            syncOreo(app, enriched)
        }
    }

    suspend fun syncSports(
        context: Context,
        fixtures: List<SportsFixture>,
        favouriteTeamIds: Set<String> = emptySet(),
        /** Teams' pictures by name, for when Lumen's live store isn't there (SportsRowJob, in the background) */
        artFetch: (suspend (List<String>) -> Map<String, org.json.JSONObject>)? = null,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val app = context.applicationContext
        val store = LiveTvRuntime.currentStore()
        val teamIds = favouriteTeamIds.ifEmpty {
            store?.prefs?.value?.favouriteTeams?.mapTo(HashSet()) { it.teamId }.orEmpty()
        }
        val extraTeamFixtures = store?.teamSchedules?.value?.flatMap { it.live + it.upcoming }.orEmpty()
        val combined = (fixtures + extraTeamFixtures).distinctBy { it.id }

        val sportPrefs = app.getSharedPreferences("lumen_sports", Context.MODE_PRIVATE)
        val favSportNames = sportPrefs.getStringSet("favourites", null)
            ?: setOf(SportFilter.FOOTBALL.name, SportFilter.F1.name)
        val favFilters = favSportNames.mapNotNull { name ->
            SportFilter.entries.firstOrNull { it.name == name && it != SportFilter.ALL }
        }

        val now = System.currentTimeMillis()
        val selected = selectFavouriteFixtures(combined, teamIds, favFilters, now)
        val storeArt: (suspend (List<String>) -> Map<String, org.json.JSONObject>)? = store?.let { st -> { names -> st.sportsArt(names) } }
        val fanartByKey = resolveSportsFanart(storeArt ?: artFetch, selected, teamIds)
        val entries = selected.mapIndexed { idx, f ->
            val favSide = listOfNotNull(f.home, f.away).firstOrNull { it.id in teamIds }
            val tsdbLeague = SPORTSDB_LEAGUES[f.league]?.let { "league:$it" }
            val art = listOfNotNull(
                favSide?.name?.let { fanartByKey[it] },
                f.home?.name?.let { fanartByKey[it] },
                f.away?.name?.let { fanartByKey[it] },
                tsdbLeague?.let { fanartByKey[it] },
                f.home?.logoUrl?.takeIf { it.isNotBlank() },
                f.away?.logoUrl?.takeIf { it.isNotBlank() },
            ).firstOrNull()
            toSportsEntry(f, art, now, idx)
        }

        synchronized(syncLock) {
            val resolver = app.contentResolver
            syncPreviewChannel(
                context = app,
                resolver = resolver,
                channelProviderId = SPORTS_CHANNEL_PROVIDER_ID,
                channelDisplayName = SPORTS_CHANNEL_DISPLAY_NAME,
                channelAppLink = SPORTS_CHANNEL_APP_LINK,
                entries = entries,
            )
        }
    }

    private suspend fun resolveOriginNetworks(items: List<Continue>, count: Int): List<String?> {
        if (count == 0) return emptyList()
        val targets = items.asSequence()
            .filter { it.title.id.isNotBlank() && it.title.name.isNotBlank() }
            .take(count)
            .toList()
        return withTimeoutOrNull(8_000L) {
            coroutineScope {
                targets.map { item ->
                    async {
                        val t = item.title
                        val imdb = t.imdb?.takeIf { it.startsWith("tt") } ?: t.id
                        Tmdb.originNetwork(imdb, t.type)
                    }
                }.awaitAll()
            }
        } ?: List(targets.size) { null }
    }

    private suspend fun resolveSportsFanart(
        artFetch: (suspend (List<String>) -> Map<String, org.json.JSONObject>)?,
        fixtures: List<SportsFixture>,
        favTeamIds: Set<String>,
    ): Map<String, String> {
        if (fixtures.isEmpty()) return emptyMap()
        val keys = LinkedHashSet<String>()
        for (f in fixtures) {
            val favSide = listOfNotNull(f.home, f.away).firstOrNull { it.id in favTeamIds }
            favSide?.name?.takeIf { it.isNotBlank() }?.let { keys += it }
            f.home?.name?.takeIf { it.isNotBlank() }?.let { keys += it }
            f.away?.name?.takeIf { it.isNotBlank() }?.let { keys += it }
            SPORTSDB_LEAGUES[f.league]?.let { keys += "league:$it" }
        }
        val now = System.currentTimeMillis()
        val out = HashMap<String, String>()
        val missing = ArrayList<String>()
        for (k in keys) {
            val cached = sportsArtCache[k]
            if (cached != null && now - cached.first < SPORTS_ART_TTL_MS) {
                if (cached.second.isNotEmpty()) out[k] = cached.second
            } else {
                missing += k
            }
        }
        if (artFetch != null && missing.isNotEmpty()) {
            val fetched = withTimeoutOrNull(5_000L) {
                runCatching { artFetch(missing.take(12)) }.getOrNull()
            }.orEmpty()
            for (k in missing.take(12)) {
                val url = fetched[k]?.optJSONArray("fanart")
                    ?.let { arr -> if (arr.length() > 0) arr.optString(0).takeIf { it.isNotBlank() } else null }
                    .orEmpty()
                sportsArtCache[k] = now to url
                if (url.isNotEmpty()) out[k] = url
            }
        }
        return out
    }

    internal fun selectFavouriteFixtures(
        fixtures: List<SportsFixture>,
        favTeamIds: Set<String>,
        favFilters: List<SportFilter>,
        nowMs: Long,
    ): List<SportsFixture> {
        fun isFavTeam(f: SportsFixture) = f.home?.id in favTeamIds || f.away?.id in favTeamIds
        fun isFavSport(f: SportsFixture) = favFilters.any { matchesSport(f, it) }
        return fixtures
            .asSequence()
            .filter { f ->
                f.id.isNotBlank() &&
                    (f.status == FixtureStatus.LIVE || (f.status == FixtureStatus.UPCOMING && f.startMs >= nowMs - 3 * 3_600_000L)) &&
                    (isFavTeam(f) || isFavSport(f))
            }
            .sortedWith(
                compareBy<SportsFixture> { it.status != FixtureStatus.LIVE }
                    .thenBy { !isFavTeam(it) }
                    .thenBy { it.startMs },
            )
            .take(MAX_SPORTS_ITEMS)
            .toList()
    }

    internal fun toSportsEntry(f: SportsFixture, artUri: String?, nowMs: Long, index: Int): WatchNextEntry {
        val intentUri = if (f.id.isNotBlank()) "lumen://sports/${Uri.encode(f.id)}" else SPORTS_CHANNEL_APP_LINK
        val league = f.leagueName.takeIf { it.isNotBlank() } ?: f.sport.takeIf { it.isNotBlank() }
        val desc = if (f.status == FixtureStatus.LIVE) "LIVE" else formatKickOff(f.startMs, nowMs)
        return WatchNextEntry(
            providerId = "sport:${f.id}",
            title = formatSportTitle(f),
            mediaType = TvContract.PreviewPrograms.TYPE_EVENT,
            kind = WatchNextKind.NEW,
            season = null,
            episode = null,
            durationMs = 0L,
            positionMs = 0L,
            posterUri = artUri,
            intentUri = intentUri,
            engagementMs = nowMs - index * 1000L,
            author = league,
            shortDescription = desc,
            isLive = f.status == FixtureStatus.LIVE,
            startMs = f.startMs,
            endMs = f.startMs + likelyLengthMs(f),
        )
    }

    /** How long a match usually runs, kick-off to final whistle with a little over (for the home screen's live / finished) */
    internal fun likelyLengthMs(f: SportsFixture): Long {
        val s = (f.sport + " " + f.league).lowercase(Locale.ROOT)
        val hours = when {
            "cricket" in s -> 8.0
            "golf" in s || "tennis" in s -> 6.0
            "f1" in s || "formula" in s || "motor" in s || "nfl" in s || "american" in s -> 3.5
            "baseball" in s || "mlb" in s -> 3.5
            "rugby" in s || "hockey" in s || "nhl" in s || "basketball" in s || "nba" in s -> 2.75
            else -> 2.25
        }
        return (hours * 3_600_000L).toLong()
    }

    internal fun formatSportTitle(f: SportsFixture): String {
        val h = f.home?.takeIf { it.name.isNotBlank() }
        val a = f.away?.takeIf { it.name.isNotBlank() }
        return if (h != null && a != null) "${h.shortName ?: h.name} vs ${a.shortName ?: a.name}"
        else f.shortName?.takeIf { it.isNotBlank() } ?: f.name.ifBlank { f.leagueName }
    }

    internal fun formatKickOff(startMs: Long, nowMs: Long): String {
        val time = SimpleDateFormat("HH:mm", Locale.UK).format(Date(startMs))
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calStart = Calendar.getInstance().apply { timeInMillis = startMs }
        val sameDay = calNow.get(Calendar.YEAR) == calStart.get(Calendar.YEAR) &&
            calNow.get(Calendar.DAY_OF_YEAR) == calStart.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return "Today $time"
        val diffDays = (startMs - nowMs).coerceAtLeast(0L) / 86_400_000L
        val dayPattern = if (diffDays < 6L) "EEE" else "EEE d MMM"
        val day = SimpleDateFormat(dayPattern, Locale.UK).format(Date(startMs))
        return "$day $time"
    }

    internal fun toEntries(items: List<Continue>, now: Long): List<WatchNextEntry> {
        var index = 0
        val out = ArrayList<WatchNextEntry>(MAX_ITEMS)
        for (item in items) {
            if (out.size >= MAX_ITEMS) break
            val t = item.title
            if (t.id.isBlank() || t.name.isBlank()) continue
            val isSeries = t.type == "series"
            val mediaType = if (isSeries) 3 else 0
            val kind = when {
                item.progress > 0f && item.progress < 0.95f -> WatchNextKind.CONTINUE
                item.newEpisodes > 0 -> WatchNextKind.NEW
                else -> WatchNextKind.NEXT
            }
            val se = if (isSeries) parseSeasonEpisode(item.videoId) else null
            val parsedMs = parseRuntimeMs(t.runtime)
            val durationMs: Long
            val positionMs: Long
            if (parsedMs >= MIN_RUNTIME_MS) {
                durationMs = parsedMs
                positionMs = if (kind == WatchNextKind.CONTINUE) (parsedMs * item.progress).toLong().coerceIn(1L, parsedMs - 1L) else 0L
            } else {
                durationMs = 1000L
                positionMs = if (kind == WatchNextKind.CONTINUE) (item.progress * 1000f).toLong().coerceIn(1L, 949L) else 0L
            }
            val uriBuilder = Uri.Builder()
                .scheme("lumen")
                .authority("title")
                .appendPath(t.type.ifBlank { "movie" })
                .appendPath(t.id)
                .appendQueryParameter("name", t.name)
            item.videoId?.takeIf { it.isNotBlank() }?.let { uriBuilder.appendQueryParameter("videoId", it) }
            t.poster?.takeIf { it.isNotBlank() }?.let { uriBuilder.appendQueryParameter("poster", it) }
            t.backdrop?.takeIf { it.isNotBlank() }?.let { uriBuilder.appendQueryParameter("backdrop", it) }
            out += WatchNextEntry(
                providerId = t.id,
                title = t.name,
                mediaType = mediaType,
                kind = kind,
                season = se?.first,
                episode = se?.second,
                durationMs = durationMs,
                positionMs = positionMs,
                posterUri = t.backdrop ?: t.art,
                intentUri = uriBuilder.build().toString(),
                engagementMs = now - index * 1000L,
            )
            index++
        }
        return out
    }

    internal fun parseRuntimeMs(runtime: String?): Long {
        val raw = runtime?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        HOURS_MINUTES.find(raw)?.let { m ->
            val hours = m.groupValues[1].toLongOrNull() ?: 0L
            val mins = m.groupValues[2].toLongOrNull() ?: 0L
            return (hours * 60L + mins) * 60_000L
        }
        MINUTES.find(raw)?.let { m ->
            val mins = m.groupValues[1].toLongOrNull() ?: 0L
            return mins * 60_000L
        }
        return raw.toLongOrNull()?.let { it * 60_000L } ?: 0L
    }

    private fun parseSeasonEpisode(videoId: String?): Pair<Int, Int>? {
        val parts = videoId?.split(':') ?: return null
        if (parts.size < 3) return null
        val season = parts[parts.size - 2].toIntOrNull() ?: return null
        val episode = parts[parts.size - 1].toIntOrNull() ?: return null
        return season to episode
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun syncOreo(context: Context, entries: List<WatchNextEntry>) {
        val resolver = context.contentResolver
        syncWatchNext(resolver, entries)
        syncPreviewChannel(
            context = context,
            resolver = resolver,
            channelProviderId = CHANNEL_PROVIDER_ID,
            channelDisplayName = CHANNEL_DISPLAY_NAME,
            channelAppLink = CHANNEL_APP_LINK,
            entries = entries,
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun syncWatchNext(resolver: ContentResolver, entries: List<WatchNextEntry>) {
        runCatching {
            val uri = TvContract.WatchNextPrograms.CONTENT_URI
            val existing = queryRows(resolver, uri, TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID)
            reconcile(resolver, uri, existing, entries) { _, entry ->
                entry.toProgramValues().apply {
                    put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, entry.kind.code)
                    put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, entry.engagementMs)
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun syncPreviewChannel(
        context: Context,
        resolver: ContentResolver,
        channelProviderId: String,
        channelDisplayName: String,
        channelAppLink: String,
        entries: List<WatchNextEntry>,
    ) {
        runCatching {
            val existingChannelId = findChannelId(resolver, channelProviderId)
            val channelId = existingChannelId ?: run {
                if (entries.isEmpty()) return@runCatching
                val chValues = ContentValues().apply {
                    put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
                    put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, channelProviderId)
                    put(TvContract.Channels.COLUMN_DISPLAY_NAME, channelDisplayName)
                    put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, channelAppLink)
                }
                val inserted = resolver.insert(TvContract.Channels.CONTENT_URI, chValues) ?: return@runCatching
                val id = ContentUris.parseId(inserted).takeIf { it > 0L } ?: return@runCatching
                runCatching { TvContract.requestChannelBrowsable(context, id) }
                id
            }

            val programsUri = TvContract.PreviewPrograms.CONTENT_URI
            val existing = queryRows(resolver, programsUri, TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, channelId)
            reconcile(resolver, programsUri, existing, entries) { idx, entry ->
                entry.toProgramValues().apply {
                    put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channelId)
                    put(TvContract.PreviewPrograms.COLUMN_WEIGHT, entries.size - idx)
                    // (always written: a match that was live and isn't now has to lose its LIVE)
                    put(TvContract.PreviewPrograms.COLUMN_LIVE, if (entry.isLive) 1 else 0)
                    if (entry.startMs > 0L) {
                        put(TvContract.PreviewPrograms.COLUMN_START_TIME_UTC_MILLIS, entry.startMs)
                        put(TvContract.PreviewPrograms.COLUMN_END_TIME_UTC_MILLIS, entry.endMs)
                    }
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun findChannelId(resolver: ContentResolver, providerId: String): Long? {
        val projection = arrayOf(BaseColumns._ID, TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID)
        resolver.query(TvContract.Channels.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(BaseColumns._ID)
            val provIdx = cursor.getColumnIndex(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID)
            if (idIdx < 0 || provIdx < 0) return null
            while (cursor.moveToNext()) {
                if (cursor.getString(provIdx) == providerId) return cursor.getLong(idIdx)
            }
        }
        return null
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun queryRows(resolver: ContentResolver, uri: Uri, providerCol: String, channelId: Long? = null): Map<String, Long> {
        val found = LinkedHashMap<String, Long>()
        val projection = if (channelId != null) {
            arrayOf(BaseColumns._ID, providerCol, TvContract.PreviewPrograms.COLUMN_CHANNEL_ID)
        } else {
            arrayOf(BaseColumns._ID, providerCol)
        }
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(BaseColumns._ID)
            val provIdx = cursor.getColumnIndex(providerCol)
            val chIdx = if (channelId != null) cursor.getColumnIndex(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID) else -1
            if (idIdx < 0 || provIdx < 0 || (channelId != null && chIdx < 0)) return found
            while (cursor.moveToNext()) {
                if (channelId != null && cursor.getLong(chIdx) != channelId) continue
                val id = cursor.getLong(idIdx)
                val provId = cursor.getString(provIdx)
                if (provId.isNullOrBlank() || found.containsKey(provId)) {
                    runCatching { resolver.delete(ContentUris.withAppendedId(uri, id), null, null) }
                } else {
                    found[provId] = id
                }
            }
        }
        return found
    }

    private fun reconcile(
        resolver: ContentResolver,
        baseUri: Uri,
        existing: Map<String, Long>,
        entries: List<WatchNextEntry>,
        buildValues: (Int, WatchNextEntry) -> ContentValues,
    ) {
        val seen = HashSet<String>(entries.size)
        for ((index, entry) in entries.withIndex()) {
            seen += entry.providerId
            val values = buildValues(index, entry)
            val rowId = existing[entry.providerId]
            if (rowId != null) {
                runCatching { resolver.update(ContentUris.withAppendedId(baseUri, rowId), values, null, null) }
            } else {
                runCatching { resolver.insert(baseUri, values) }
            }
        }
        for ((provId, rowId) in existing) {
            if (provId !in seen) {
                runCatching { resolver.delete(ContentUris.withAppendedId(baseUri, rowId), null, null) }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun WatchNextEntry.toProgramValues(): ContentValues = ContentValues().apply {
        put(TvContract.WatchNextPrograms.COLUMN_TYPE, mediaType)
        put(TvContract.WatchNextPrograms.COLUMN_TITLE, title)
        put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, providerId)
        put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, intentUri)
        if (durationMs > 0L) {
            put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, durationMs)
            put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, positionMs)
        }
        put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.WatchNextPrograms.ASPECT_RATIO_16_9)
        if (!author.isNullOrBlank()) put(TvContract.WatchNextPrograms.COLUMN_AUTHOR, author)
        if (!shortDescription.isNullOrBlank()) put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, shortDescription)
        if (posterUri != null) {
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, posterUri)
            put(TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI, posterUri)
        }
        if (season != null) put(TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, season.toString())
        if (episode != null) put(TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, episode.toString())
    }
}
