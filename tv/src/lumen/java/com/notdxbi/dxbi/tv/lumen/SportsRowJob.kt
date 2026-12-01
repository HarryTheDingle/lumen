package com.notdxbi.dxbi.tv.lumen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import lumos.engine.Lumos
import lumos.iptv.IptvCodec
import java.io.File

/**
 * The home screen's Live Sports row, kept fresh while Lumen isn't open (it was only rewritten while Lumen ran, so a
 * launcher showed matches long over as LIVE, and missed new ones). Every half hour or so, with a network: the signed-in
 * session alone (no addons, no syncing, no speed test, nothing played), today's fixtures and your teams' schedules from
 * the sync server, and the row rewritten the way Lumen itself does it.
 */
class SportsRowJob : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            runCatching { withTimeoutOrNull(60_000L) { refresh(applicationContext) } }
                .onFailure { android.util.Log.w("lumen-sports-row", "refresh failed: ${it.javaClass.simpleName}") }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 0x5A0127
        private const val EVERY_MS = 30 * 60_000L

        /** Asked once each start of Lumen; an existing schedule is left as it is */
        fun schedule(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (jobs.getPendingJob(JOB_ID) != null) return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, SportsRowJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .build()
            runCatching { jobs.schedule(info) }
        }

        internal suspend fun refresh(context: Context) {
            // (Lumen open: its own Live TV store keeps the row as fresh as it needs)
            if (com.notdxbi.dxbi.tv.live.LiveTvRuntime.currentStore() != null) return
            val prefs = context.getSharedPreferences("lumos", Context.MODE_PRIVATE)
            val token = prefs.getString("token", null) ?: return
            val account = prefs.getString("account", null) ?: return
            val core = Lumos(com.notdxbi.dxbi.tv.phone.Engine.SYNC)
            core.clock = { System.currentTimeMillis() }
            File(context.filesDir, "lumos-state.json").takeIf { it.exists() }?.let { f -> runCatching { core.restore(f.readText()) } }
            core.useSession(token, account)
            val teams = core.iptvPrefsJson()?.let { runCatching { IptvCodec.decodePrefs(it) }.getOrNull() }?.favouriteTeams.orEmpty()
            val fixtures = runCatching { core.sportsFixtures() }.getOrDefault(emptyList())
            val schedules = if (teams.isEmpty()) emptyList() else runCatching { core.savedTeamsSchedule(teams) }.getOrDefault(emptyList())
            val combined = (fixtures + schedules.flatMap { it.live + it.upcoming }).distinctBy { it.id }
            // (nothing came back, offline or signed out on the server: the row is left as it was rather than emptied)
            if (combined.isEmpty()) return
            WatchNextSync.syncSports(context, combined, teams.mapTo(HashSet()) { it.teamId }) { names ->
                val json = org.json.JSONObject(core.sportsArt(names.filter { it.isNotBlank() }.distinct().sorted()))
                val all = json.optJSONObject("teams") ?: return@syncSports emptyMap()
                all.keys().asSequence().mapNotNull { k -> all.optJSONObject(k)?.let { k to it } }.toMap()
            }
            android.util.Log.i("lumen-sports-row", "row refreshed: ${combined.size} fixtures, ${teams.size} teams")
        }
    }
}
