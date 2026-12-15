package com.notdxbi.dxbi.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.net.HttpURLConnection
import java.net.URL

/**
 * OK held on the TV's own remote (an LG Magic Remote, over HDMI-CEC) arrives as taps: one straight away, then nothing for
 * ~0.43 s, then repeats a few hundred ms apart, each a separate down and up. So a held OK opened the card and then pressed
 * whatever came next. This makes OK from the TV act as OK does:
 *
 * - With the rooted LG's key stream (webos/remote/remote-keys.js, port 7172 on the TV the box's settings name in
 *   lumen_tv_voice), the box knows when OK is really pressed and let go: a tap goes through the moment it's let go, a
 *   press still down after [HOLD_MS] becomes a hold (down and a long-press repeat, then up when it's let go), and the
 *   TV's own repeats are dropped. One press, one action: only letting go and pressing again does another.
 * - Without it, from the taps' timing alone: a tap goes through once no second one has come ([WINDOW_MS] later), and a
 *   second one inside that gap makes a hold that lasts until the TV goes quiet.
 *
 * Only OK from the TV (CEC keys come from no device) is touched; the box's own remote is left alone.
 */
class CecHold(private val context: Context, private val dispatch: (KeyEvent) -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private var replaying = false

    // The TV's stream (written on the main thread)
    @Volatile private var connected = false
    private var tvPresses = 0
    private var tvDown = false
    private var tvDownAt = 0L
    private var tvUpAt = 0L

    // A press from the stream being acted on
    private var handled = 0
    private var active = false
    private var activeHeld = false
    private var waiting: KeyEvent? = null
    private var template: KeyEvent? = null
    private var heldAt = 0L

    // Timing only (no stream)
    private var first: KeyEvent? = null
    private var pending = false
    private var held = false

    private fun send(e: KeyEvent) {
        replaying = true
        try { dispatch(e) } finally { replaying = false }
    }

    private fun tapNow(f: KeyEvent) {
        val t = SystemClock.uptimeMillis()
        send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
        send(KeyEvent(t, t + 1, KeyEvent.ACTION_UP, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
    }

    private fun holdDown(f: KeyEvent) {
        heldAt = SystemClock.uptimeMillis()
        send(KeyEvent(heldAt, heldAt, KeyEvent.ACTION_DOWN, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
        send(KeyEvent(heldAt, heldAt + 1, KeyEvent.ACTION_DOWN, f.keyCode, 1, 0, f.deviceId, f.scanCode, f.flags or KeyEvent.FLAG_LONG_PRESS, f.source))
    }

    private fun holdUp(f: KeyEvent) =
        send(KeyEvent(heldAt, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags or KeyEvent.FLAG_LONG_PRESS, f.source))

    // ---- with the TV's stream

    private val holdCheck = Runnable {
        val f = template ?: return@Runnable
        if (active && tvDown && !activeHeld) { activeHeld = true; holdDown(f) }
    }

    /** No word from the TV about this press: it's let through as a tap */
    private val noWord = Runnable {
        val f = waiting ?: return@Runnable
        waiting = null
        tapNow(f)
    }

    private fun begin(f: KeyEvent) {
        handled = tvPresses
        template = f
        active = true
        activeHeld = false
        if (!tvDown) { active = false; tapNow(f); return }
        main.postDelayed(holdCheck, maxOf(0L, tvDownAt + HOLD_MS - SystemClock.uptimeMillis()))
    }

    private fun onTv(line: String) {
        val parts = line.split(' ')
        val n = parts.getOrNull(1)?.toIntOrNull() ?: return
        when (parts[0]) {
            "hello" -> { tvPresses = n; handled = n; tvDown = false }
            "down" -> {
                tvPresses = n; tvDown = true; tvDownAt = SystemClock.uptimeMillis()
                waiting?.let { w -> main.removeCallbacks(noWord); waiting = null; begin(w) }
            }
            "up" -> {
                tvDown = false
                tvUpAt = SystemClock.uptimeMillis()
                if (active && n == handled) {
                    main.removeCallbacks(holdCheck)
                    active = false
                    val f = template ?: return
                    if (activeHeld) holdUp(f) else tapNow(f)
                }
            }
        }
    }

    private fun withStream(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0) return true
        if (active || waiting != null) return true
        // a new press the TV has told of (and not long ago): act on it; otherwise it's one of the TV's repeats
        if (tvPresses > handled && SystemClock.uptimeMillis() - tvDownAt < 1500) { begin(KeyEvent(e)); return true }
        val now = SystemClock.uptimeMillis()
        if (tvDown || now - tvDownAt < REPEATS_MS || now - tvUpAt < AFTER_UP_MS) return true
        // (the TV's word may come a moment after the key: wait for it, briefly)
        waiting = KeyEvent(e)
        main.postDelayed(noWord, WORD_MS)
        return true
    }

    // ---- timing only

    private val tap = Runnable {
        val f = first ?: return@Runnable
        pending = false
        first = null
        tapNow(f)
    }

    private val release = Runnable {
        val f = first ?: return@Runnable
        held = false
        first = null
        holdUp(f)
    }

    private fun byTiming(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        when {
            held -> {
                main.removeCallbacks(release)
                main.postDelayed(release, maxOf(QUIET_MS, heldAt + MIN_HOLD_MS - SystemClock.uptimeMillis()))
            }
            pending && down -> {
                main.removeCallbacks(tap)
                pending = false
                held = true
                holdDown(first ?: e)
                main.postDelayed(release, MIN_HOLD_MS)
            }
            down -> first = KeyEvent(e)
            first != null && !pending -> {
                pending = true
                main.postDelayed(tap, WINDOW_MS)
            }
        }
        return true
    }

    /** True when the event was taken (it comes back as a tap or a hold) */
    fun handle(e: KeyEvent): Boolean {
        if (replaying || !enabled) return false
        if (e.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && e.keyCode != KeyEvent.KEYCODE_ENTER) return false
        if (e.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD) return false
        return if (connected) withStream(e) else byTiming(e)
    }

    init { listen() }

    /** Keeps a connection open to the TV's key stream (when this box is on Harry's LG) */
    private fun listen() = Thread {
        while (true) {
            val host = runCatching { Settings.Global.getString(context.contentResolver, "lumen_tv_voice") }.getOrNull()
                ?.let { runCatching { URL(it).host }.getOrNull() }
            if (host == null) { Thread.sleep(60_000); continue }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("http://$host:7172/keys").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 40_000
                }
                conn.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.startsWith("hello")) connected = true
                        main.post { onTv(line) }
                    }
                }
            } catch (_: Exception) {
            } finally {
                connected = false
                conn?.disconnect()
            }
            Thread.sleep(5000)
        }
    }.apply { isDaemon = true; name = "cec-hold" }.start()

    companion object {
        /** With the stream: how long OK is down before it's a hold (Android's own long press is 500 ms) */
        const val HOLD_MS = 450L
        /** With the stream: how long a key from the TV waits for the TV's word on it */
        const val WORD_MS = 150L
        /** With the stream: OK from the TV this soon after a press is one of its repeats */
        const val REPEATS_MS = 1200L
        /** With the stream: …or this soon after it's let go (a repeat still on its way) */
        const val AFTER_UP_MS = 400L
        /** Timing only: after a tap's up, how long a second one can take to come and still be the same hold (LG: 431–433 ms) */
        const val WINDOW_MS = 520L
        /** Timing only: a hold lasts until the TV has sent nothing for this long (its repeats come up to ~0.64 s apart) */
        const val QUIET_MS = 900L
        const val MIN_HOLD_MS = 900L
        /** Only on a TV box (set by MainActivity) */
        var enabled = false
    }
}
