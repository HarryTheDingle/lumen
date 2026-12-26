package com.notdxbi.dxbi.tv

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.notdxbi.dxbi.tv.phone.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A phone or tablet tells Harry by itself when it freezes (the TV asks, with its remote: ProblemReport). A frozen screen
 * can't be asked anything, so nothing here is: what was found is kept in a file until the sync server has it, with the
 * log, secrets out ([LogKeeper.report]). Read with sync/logs.mjs. Three things are looked for:
 * - the screen's thread not answering for [STALL_MS] while the app is showing (sent at once, from another thread);
 * - at the next start, Android saying the last run stopped responding or crashed;
 * - at the next start, the last run left on Who's watching? with nobody chosen (stuck without the thread being busy).
 */
object FreezeReports {
    private const val TAG = "lumen-freeze"
    private const val STALL_MS = 6_000L
    private const val MAX = 120_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sending = Mutex()
    @Volatile private var showing = false
    private var started = false

    private fun prefs(context: Context) = context.getSharedPreferences("freeze", Context.MODE_PRIVATE)
    private fun pending(context: Context) = File(context.filesDir, "freeze.txt")

    fun start(activity: MainActivity, engine: Engine) {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { showing = true }
            override fun onStop(owner: LifecycleOwner) { showing = false }
        })
        if (started) return
        started = true
        val app = activity.applicationContext
        // (read before the screens are up: they mark Who's watching? afresh)
        val leftPicking = prefs(app).getBoolean("picking", false)
        prefs(app).edit().remove("picking").apply()
        scope.launch {
            runCatching { lastExit(app) }
            if (leftPicking) keep(app, "The last run was closed on Who's watching? with nobody chosen")
            send(app, engine)
        }
        watch(app, engine)
    }

    /** Who's watching? is up with nobody chosen yet */
    fun picking(context: Context, on: Boolean) = prefs(context).edit().putBoolean("picking", on).apply()

    @Synchronized
    private fun keep(context: Context, found: String) {
        Log.w(TAG, found.lineSequence().first())
        runCatching {
            val f = pending(context)
            val all = (if (f.exists()) f.readText() else "") + found + "\n\n"
            f.writeText(all.takeLast(MAX))
        }
    }

    /** What Android kept about the last time the app stopped, when it froze or crashed */
    private fun lastExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            LogKeeper.crashed(context)?.let { keep(context, "The last run crashed at $it"); LogKeeper.forgetCrash(context) }
            return
        }
        val seen = prefs(context).getLong("exit", 0L)
        val exit = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(context.packageName, 0, 10)
            .firstOrNull { it.processName == context.packageName && it.timestamp > seen && it.reason in BAD } ?: return
        prefs(context).edit().putLong("exit", exit.timestamp).apply()
        val what = if (exit.reason == ApplicationExitInfo.REASON_ANR) "stopped responding" else "crashed"
        // (a hang's trace lists every thread: the screen's own, "main", is near the top; a native crash's is binary)
        val trace = if (exit.reason == ApplicationExitInfo.REASON_ANR) {
            runCatching { exit.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                ?.let { t -> t.substring(t.indexOf("\"main\"").coerceAtLeast(0)).take(40_000) }
        } else null
        keep(context, "The last run $what (${java.util.Date(exit.timestamp)}): ${exit.description}\n${trace.orEmpty()}")
    }

    private val BAD = setOf(ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE)

    private fun watch(context: Context, engine: Engine) = thread(name = "lumen-freeze", isDaemon = true) {
        val main = Handler(Looper.getMainLooper())
        while (true) {
            Thread.sleep(2_000)
            if (!showing) continue
            val answered = CountDownLatch(1)
            val asked = SystemClock.uptimeMillis()
            main.post { answered.countDown() }
            if (answered.await(STALL_MS, TimeUnit.MILLISECONDS) || !showing) continue
            val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" }
            keep(context, "The screen stopped answering for ${STALL_MS / 1000} seconds; its thread was:\n$stack")
            // (now, while it's frozen: they may never get as far as another start)
            scope.launch { send(context, engine) }
            // (one report a freeze, however long it lasts)
            answered.await()
            Log.w(TAG, "the screen answered again after ${SystemClock.uptimeMillis() - asked} ms")
        }
    }

    /** What's been found, to the sync server: once signed in, a few tries, and kept for the next start if none gets there */
    private suspend fun send(context: Context, engine: Engine) = sending.withLock {
        val f = pending(context)
        if (!f.exists()) return@withLock
        engine.signedIn.first { it }
        repeat(3) { attempt ->
            val found = f.readText()
            val sent = runCatching {
                engine.sendReport(context, found.lineSequence().first().take(400), crash = true, extra = found)
            }
            sent.onSuccess { Log.i(TAG, "report $it sent"); f.delete(); return@withLock }
            Log.w(TAG, "report not sent: ${sent.exceptionOrNull()?.javaClass?.simpleName}")
            delay(20_000L * (attempt + 1))
        }
    }
}
