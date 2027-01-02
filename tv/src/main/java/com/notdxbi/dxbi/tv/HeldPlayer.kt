package com.notdxbi.dxbi.tv

import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer

/**
 * A player closed with Back, kept paused with everything it had downloaded: closed by accident, or
 * gone back to the title's page for a moment, Play or Resume on the same stream takes it back and it carries on at
 * once, from what's already here (a debrid server's start, its index and the place to start from took several seconds
 * on the Mi Box). Kept until another title is played (or half an hour, a minute on a small box, or the TV runs short of
 * memory: it can be 145 MB).
 */
object HeldPlayer {
    /** (a safety limit: it's let go before this when another title is played, or the TV runs short of memory) */
    private const val KEEP_MS = 30 * 60 * 1000L
    /** On a box with 2 GB of memory (SmallBox): long enough for a Back pressed by accident */
    private const val KEEP_SMALL_MS = 60 * 1000L
    private const val CHECK_MS = 5_000L

    /**
     * The player and the parts of it its screen had (the sound processing, the subtitle delay, subtitles left hidden after a
     * go back); [video] what it was playing (an episode's or a film's id)
     */
    class Kept(val exo: ExoPlayer, val sound: SoundMode, val delay: SubtitleDelay, val url: String, val video: String, val subtitlesHidden: Boolean = false, val key: String = "", val rate: VideoRate = VideoRate(), val watch: LineWatch = LineWatch())

    private var kept: Kept? = null
    /** Goes up as a closed player is let go with its title's page maybe still up: the page gets Play ready again */
    val gone = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val handler = Handler(Looper.getMainLooper())
    private val drop = Runnable {
        android.util.Log.i("lumen-play", "kept player let go: its time's up")
        release()
        gone.value++
    }
    private var check: Runnable? = null

    fun hold(k: Kept, context: android.content.Context) {
        release()
        val app = context.applicationContext
        // (a 4K film on a small box goes at once: its decoder and what it's downloaded, on top of the page coming back, had
        // Android closing the launcher and everything else, and Lumen stuttering, for several seconds)
        if (SmallBox.isSmall(app) && (k.exo.videoSize.width > 1920 || k.exo.videoSize.height > 1088 || SmallBox.short(app))) {
            android.util.Log.i("lumen-play", "player not kept: little memory (${k.exo.videoSize.width}x${k.exo.videoSize.height})")
            k.exo.release()
            gone.value++
            return
        }
        kept = k
        val keep = if (SmallBox.isSmall(app)) KEEP_SMALL_MS else KEEP_MS
        handler.postDelayed(drop, keep)
        // (Android 14 no longer says when it's short of memory with the app in front, so it's looked at: SmallBox.short)
        check = object : Runnable {
            override fun run() {
                if (kept == null) return
                if (SmallBox.short(app)) {
                    android.util.Log.i("lumen-play", "kept player let go: the TV's short of memory")
                    release()
                    gone.value++
                } else handler.postDelayed(this, CHECK_MS)
            }
        }.also { handler.postDelayed(it, CHECK_MS) }
        android.util.Log.i("lumen-play", "player kept for ${keep / 60_000} min or another title, ${k.exo.totalBufferedDuration / 1000} s in hand")
    }

    /**
     * The kept player, when it's playing the same episode or film ([video]), whichever address its stream came by this
     * time (a debrid link is often made again, and matching the address let it go after a trip to Home); anything else
     * lets it go
     */
    fun take(url: String, video: String, key: String = ""): Kept? {
        val k = kept ?: return null
        stopTimers()
        kept = null
        // (another stream of the same film was chosen: what's kept is the old one's, so it's let go and the new one is asked for.
        // [key] is the stream's own link part, the same when a debrid server makes its address again)
        val other = key.isNotEmpty() && k.key.isNotEmpty() && k.key != key
        if (!other && (k.url == url || (video.isNotEmpty() && k.video == video))) return k
        android.util.Log.i("lumen-play", "kept player let go: ${if (other) "another stream was chosen" else "another title"}")
        k.exo.release()
        return null
    }

    /** The TV is short of memory: what it had downloaded goes first */
    fun trim(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && kept != null) {
            android.util.Log.i("lumen-play", "kept player let go: the TV's short of memory")
            release()
        }
    }

    private fun stopTimers() {
        handler.removeCallbacks(drop)
        check?.let { handler.removeCallbacks(it) }
        check = null
    }

    fun release() {
        stopTimers()
        kept?.exo?.release()
        kept = null
    }
}

/** How far the subtitles are moved (ms), shared by the player's text renderer and its controls */
class SubtitleDelay { @Volatile var ms = 0L }
