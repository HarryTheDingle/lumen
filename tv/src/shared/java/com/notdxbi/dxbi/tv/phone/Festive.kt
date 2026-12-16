package com.notdxbi.dxbi.tv.phone

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import lumos.engine.ChristmasLook
import java.util.Calendar

/**
 * Which of the Christmas touches are on today (the TV and phones): Settings' Christmas page, read through the engine's
 * rules ([ChristmasLook]: Automatic is 1 December to 6 January). Made again whenever a setting is saved, so the
 * screens change as soon as a switch does.
 */
object Festive {
    data class Touches(
        val snow: Boolean = false,
        val lights: Boolean = false,
        val colours: Boolean = false,
        val marks: Boolean = false,
        val page: Boolean = false,
        val countdown: Boolean = false,
        val hats: Boolean = false,
    ) {
        val any get() = snow || lights || colours || marks || page || countdown || hats
    }

    /**
     * The moving touches (snow, twinkling lights) stand still while someone's using the remote and for a moment after:
     * each of their ticks is a full-screen repaint, which the Mi Box can't do on top of scrolling. Nothing is lost: they
     * pick up where they were.
     */
    @Volatile var calmUntil = 0L
    fun noteInput() { calmUntil = android.os.SystemClock.uptimeMillis() + 1200L }

    private val state = MutableStateFlow(Touches())
    val touches: StateFlow<Touches> get() = state

    /** Today's month (1 to 12) and day */
    fun today(): Pair<Int, Int> = Calendar.getInstance().let { it.get(Calendar.MONTH) + 1 to it.get(Calendar.DAY_OF_MONTH) }

    fun refresh(prefs: SharedPreferences) {
        val (m, d) = today()
        val mode = LumosSettings.text(prefs, ChristmasLook.MODE)
        fun on(key: String) = ChristmasLook.touchOn(mode, LumosSettings.on(prefs, key), m, d)
        state.value = Touches(
            snow = on(ChristmasLook.SNOW),
            lights = on(ChristmasLook.LIGHTS),
            colours = on(ChristmasLook.COLOURS),
            marks = on(ChristmasLook.MARKS),
            page = on(ChristmasLook.PAGE),
            // (the countdown runs 1 to 25 December only, whatever the look's setting)
            countdown = on(ChristmasLook.COUNTDOWN) && ChristmasLook.adventDay(m, d) != null,
            hats = on(ChristmasLook.HATS),
        )
    }
}
