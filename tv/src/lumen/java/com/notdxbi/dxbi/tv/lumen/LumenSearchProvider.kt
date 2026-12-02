package com.notdxbi.dxbi.tv.lumen

import android.app.SearchManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import lumos.engine.Lumos
import lumos.iptv.FixtureStatus
import lumos.iptv.SavedSportsTeam
import lumos.iptv.SportsFixture
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Lumen's answer to another app's search (the Lumen Launcher's): a team or match typed ("tottenham") gets that team's
 * live and coming matches, from the same sync server Lumen's Sports page reads, and today's matches it plays in. The
 * launcher only saw the 8 matches on the home screen's Live Sports row before, so a team not among them found nothing.
 *
 * Android's standard search columns (SearchManager.SUGGEST_COLUMN_*), at
 * content://<package>.search/search_suggest_query/<query>, so a launcher can ask it as it asks any app's search; each
 * row's intent data is a lumen://sports/<fixtureId> link (with its team, for a team you don't follow) that opens the
 * match page. Read-only, and it says nothing more than Lumen's Sports page shows anyone holding the remote.
 */
class LumenSearchProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val q = (uri.lastPathSegment?.takeIf { it != SearchManager.SUGGEST_URI_PATH_QUERY } ?: selectionArgs?.firstOrNull()).orEmpty().trim()
        val out = MatrixCursor(COLUMNS)
        if (q.length < 2) return out
        val ctx = context ?: return out
        val rows = runCatching { runBlocking { withTimeoutOrNull(7_000L) { answer(ctx, q) } } }.getOrNull().orEmpty()
        rows.forEachIndexed { i, r -> out.addRow(arrayOf<Any?>(i, r.title, r.subtitle, r.image, r.link, r.live, r.startMs, r.kind)) }
        return out
    }

    private class Row(val title: String, val subtitle: String, val image: String?, val link: String, val live: Int, val startMs: Long, val kind: String)

    private suspend fun answer(context: Context, q: String): List<Row> {
        val core = core(context) ?: return emptyList()
        val words = q.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        fun fits(vararg names: String?) = words.all { w -> names.any { it?.lowercase(Locale.ROOT)?.contains(w) == true } }

        // The teams by that name (the server's own directory: football, F1 teams, US sports), best first
        val teams = runCatching { core.searchSportsTeams(q) }.getOrDefault(emptyList())
            .filter { fits(it.name, it.shortName) }
            .take(2)
        val now = System.currentTimeMillis()

        val found = LinkedHashMap<String, Pair<SportsFixture, SavedSportsTeam?>>()
        for (t in teams) {
            val group = schedule(core, t) ?: continue
            (group.live + group.upcoming.filter { it.startMs >= now - 3 * 3_600_000L }.sortedBy { it.startMs }.take(5))
                .forEach { f -> found.putIfAbsent(f.id, f to t) }
        }
        // Today's matches by a name typed ("chelsea palace", a league)
        fixtures(core).filter { f ->
            f.status != FixtureStatus.FINAL &&
                (fits(f.name, f.home?.name, f.away?.name, f.leagueName) || fits(f.home?.name, f.away?.name, f.home?.shortName, f.away?.shortName))
        }.forEach { f -> found.putIfAbsent(f.id, f to null) }

        return found.values
            .sortedWith(compareBy<Pair<SportsFixture, SavedSportsTeam?>> { it.first.status != FixtureStatus.LIVE }.thenBy { it.first.startMs })
            .take(10)
            .map { (f, team) ->
                val live = f.status == FixtureStatus.LIVE
                val title = listOfNotNull(f.home?.name, f.away?.name).takeIf { it.size == 2 }?.joinToString(" vs ") ?: f.name
                // (where to watch it says more than the league, when Lumen knows the channel)
                val sub = listOf(if (live) "LIVE" else whenLabel(f.startMs), f.ukChannelName?.takeIf { it.isNotBlank() } ?: f.leagueName.ifBlank { f.sport })
                    .filter { it.isNotBlank() }.joinToString(" · ")
                val link = Uri.Builder().scheme("lumen").authority("sports").appendPath(f.id).apply {
                    // (a team you don't follow: its schedule is where the match page finds it)
                    team?.let {
                        appendQueryParameter("teamId", it.teamId)
                        appendQueryParameter("teamName", it.name)
                        appendQueryParameter("sport", it.sport)
                        appendQueryParameter("league", it.league)
                        appendQueryParameter("leagueName", it.leagueName)
                    }
                }.build().toString()
                val image = team?.logoUrl ?: f.home?.logoUrl ?: f.away?.logoUrl
                Row(title, sub, image, link, if (live) 1 else 0, f.startMs, "match")
            }
    }

    companion object {
        val COLUMNS = arrayOf(
            "_id",
            SearchManager.SUGGEST_COLUMN_TEXT_1,
            SearchManager.SUGGEST_COLUMN_TEXT_2,
            SearchManager.SUGGEST_COLUMN_RESULT_CARD_IMAGE,
            SearchManager.SUGGEST_COLUMN_INTENT_DATA,
            SearchManager.SUGGEST_COLUMN_IS_LIVE,
            "lumen_start_ms",
            "lumen_kind",
        )

        private var cached: Lumos? = null
        private var cachedToken: String? = null
        private var fixturesAt = 0L
        private var fixturesCache: List<SportsFixture> = emptyList()
        private val schedules = HashMap<String, Pair<Long, lumos.iptv.TeamScheduleGroup>>()

        /** The signed-in session alone, as SportsRowJob uses it (no addons, no syncing, nothing played) */
        @Synchronized
        private fun core(context: Context): Lumos? {
            val prefs = context.getSharedPreferences("lumos", Context.MODE_PRIVATE)
            val token = prefs.getString("token", null) ?: return null
            val account = prefs.getString("account", null) ?: return null
            if (cached != null && cachedToken == token) return cached
            val core = Lumos(com.notdxbi.dxbi.tv.phone.Engine.SYNC)
            core.clock = { System.currentTimeMillis() }
            File(context.filesDir, "lumos-state.json").takeIf { it.exists() }?.let { f -> runCatching { core.restore(f.readText()) } }
            core.useSession(token, account)
            cached = core
            cachedToken = token
            return core
        }

        private suspend fun fixtures(core: Lumos): List<SportsFixture> {
            val now = System.currentTimeMillis()
            synchronized(this) { if (now - fixturesAt < 5 * 60_000L) return fixturesCache }
            val list = runCatching { core.sportsFixtures() }.getOrNull() ?: return synchronized(this) { fixturesCache }
            synchronized(this) {
                fixturesCache = list
                fixturesAt = now
            }
            return list
        }

        private suspend fun schedule(core: Lumos, team: SavedSportsTeam): lumos.iptv.TeamScheduleGroup? {
            val now = System.currentTimeMillis()
            synchronized(schedules) { schedules[team.teamId]?.takeIf { now - it.first < 10 * 60_000L }?.let { return it.second } }
            val group = runCatching { core.savedTeamsSchedule(listOf(team)) }.getOrNull()?.firstOrNull() ?: return null
            synchronized(schedules) { schedules[team.teamId] = now to group }
            return group
        }

        /** "Today · 20:00", "Tomorrow · 15:00", "Sat 6 Dec · 17:30" */
        fun whenLabel(ms: Long): String {
            val day = Calendar.getInstance().apply { timeInMillis = ms }
            val today = Calendar.getInstance()
            val time = SimpleDateFormat("HH:mm", Locale.UK).format(day.time)
            fun sameDay(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
            if (sameDay(day, today)) return "Today · $time"
            today.add(Calendar.DAY_OF_YEAR, 1)
            if (sameDay(day, today)) return "Tomorrow · $time"
            return SimpleDateFormat("EEE d MMM", Locale.UK).format(day.time) + " · " + time
        }
    }

    override fun getType(uri: Uri): String = SearchManager.SUGGEST_MIME_TYPE
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
