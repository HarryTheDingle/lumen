package com.notdxbi.dxbi.tv.live

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import com.notdxbi.dxbi.tv.BuildConfig

/**
 * Music from another app (Spotify in the background) on this TV: Live TV plays along with it, silent or at the volume
 * chosen, rather than stopping it. TV only. Android says that something is playing, not which app it is.
 */
object OtherSound {
    /** How loud the channel is while other music plays */
    enum class Level(val label: String, val volume: Float) {
        SILENT("Silent", 0f),
        QUIET("Quiet", 0.2f),
        MEDIUM("Medium", 0.5f),
        FULL("Full", 1f),
    }

    /** What the setting says once the channel has the sound to itself */
    const val TV_ONLY = "TV only"

    private const val PREFS = "live-other-sound"
    private const val KEY_LEVEL = "level"

    /**
     * Whether another app is playing music now. Lumen's own players say they're playing a film, which is how they're told
     * apart (counting them instead went wrong: Android 14 leaves out a player that's turned right down).
     */
    fun playing(context: Context): Boolean {
        if (BuildConfig.PHONE_UI || Build.VERSION.SDK_INT < 26) return false
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return runCatching {
            audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA && it.audioAttributes.contentType != AudioAttributes.CONTENT_TYPE_MOVIE
            }
        }.getOrDefault(false)
    }

    /** Whether this app can tell (and so plays along at all) */
    val supported: Boolean get() = !BuildConfig.PHONE_UI && Build.VERSION.SDK_INT >= 26

    /** The volume last chosen, kept for this TV; silent until one is */
    fun level(context: Context): Level {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LEVEL, null)
        return Level.entries.firstOrNull { it.name == name } ?: Level.SILENT
    }

    fun setLevel(context: Context, level: Level) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LEVEL, level.name).apply()
    }
}
