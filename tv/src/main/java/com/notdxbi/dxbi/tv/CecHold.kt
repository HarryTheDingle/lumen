package com.notdxbi.dxbi.tv

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * OK held on the TV's own remote (an LG Magic Remote, over HDMI-CEC) arrives as taps: one straight away, then nothing for
 * ~0.43 s, then a short burst ~0.18 s apart. Each is a separate down and up, so held OK opened the card and then pressed
 * whatever came next. This turns that back into what a held OK is: a tap is let through once no second one comes (about
 * half a second later), and a second one inside that gap makes it a hold: down, a long-press repeat, and up once the
 * burst is over. Only OK from the TV (CEC keys come from no device) is touched; the Mi Box's own remote is left alone.
 */
class CecHold(private val dispatch: (KeyEvent) -> Boolean) {
    private val handler = Handler(Looper.getMainLooper())
    private var first: KeyEvent? = null
    private var pending = false
    private var held = false
    private var heldAt = 0L
    private var replaying = false

    private val tap = Runnable {
        val f = first ?: return@Runnable
        pending = false
        first = null
        val t = SystemClock.uptimeMillis()
        send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
        send(KeyEvent(t, t + 1, KeyEvent.ACTION_UP, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
    }

    private val release = Runnable {
        val f = first ?: return@Runnable
        held = false
        first = null
        send(KeyEvent(heldAt, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags or KeyEvent.FLAG_LONG_PRESS, f.source))
    }

    private fun send(e: KeyEvent) {
        replaying = true
        try { dispatch(e) } finally { replaying = false }
    }

    /** True when the event was taken (it comes back later, as a tap or a hold) */
    fun handle(e: KeyEvent): Boolean {
        if (replaying || !enabled) return false
        if (e.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && e.keyCode != KeyEvent.KEYCODE_ENTER) return false
        if (e.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        when {
            held -> {
                // (the rest of the burst: the hold lasts until it's over, and at least long enough for a view's long click)
                handler.removeCallbacks(release)
                handler.postDelayed(release, maxOf(QUIET_MS, heldAt + MIN_HOLD_MS - SystemClock.uptimeMillis()))
            }
            pending && down -> {
                handler.removeCallbacks(tap)
                pending = false
                held = true
                val f = first ?: e
                heldAt = SystemClock.uptimeMillis()
                send(KeyEvent(heldAt, heldAt, KeyEvent.ACTION_DOWN, f.keyCode, 0, 0, f.deviceId, f.scanCode, f.flags, f.source))
                send(KeyEvent(heldAt, heldAt + 1, KeyEvent.ACTION_DOWN, f.keyCode, 1, 0, f.deviceId, f.scanCode, f.flags or KeyEvent.FLAG_LONG_PRESS, f.source))
                handler.postDelayed(release, MIN_HOLD_MS)
            }
            down -> { first = KeyEvent(e) }
            first != null && !pending -> {
                pending = true
                handler.postDelayed(tap, WINDOW_MS)
            }
        }
        return true
    }

    companion object {
        /** After a tap's up, how long a second one can take to come and still be the same hold (LG's gap: 431–433 ms) */
        const val WINDOW_MS = 520L
        const val QUIET_MS = 350L
        const val MIN_HOLD_MS = 900L
        /** Only on a TV box (set by MainActivity) */
        var enabled = false
    }
}
