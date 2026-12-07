package com.notdxbi.dxbi.tv

import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView


/** What the phone app's part of the player can ask of [PlayerActivity] */
interface PlayerHost {
    val activity: PlayerActivity
    val playerView: PlayerView
    val seekFlash: TextView
    fun seek(direction: Int)
    fun shiftSubtitles(byMs: Long): Long
    fun flash(text: String, forMs: Long)
    /** Closes the player ([positionMs]/[durationMs]: where another app left it, instead of this one) */
    fun finishWith(ended: Boolean = false, next: Boolean = false, positionMs: Long? = null, durationMs: Long? = null)
}

/** The phone app's part of the player (phone/: its controls, gestures, small window, lock screen and downloads). The TV has none */
@UnstableApi
interface PlayerHooks {
    /** Where the video comes from (a download plays from the phone) */
    fun dataSource(online: DataSource.Factory): DataSource.Factory
    fun controls(exo: ExoPlayer, sound: SoundMode, zoom: PictureZoom, accent: Int, hasNext: Boolean, showClock: Boolean): Controls
    fun started(exo: ExoPlayer, controls: Controls)
    /** A subtitle's id: where it came from, for the phone's subtitle menu */
    fun subtitleId(source: String, index: Int): String
    /** The video's shape, or playing or not, changed */
    fun changed()
    /** Leaving the app (Home) */
    fun leaving()
    /** Where the video got to; true when it keeps that itself (a download), rather than the engine */
    fun keep(positionMs: Long, ended: Boolean): Boolean
    fun release()
}

/** Lumen's loading screen carried on over the player, until the video's first picture (dx.bi TV has none) */
interface LoadingCover {
    /** Still up (the player keeps the remote's keys from the controls under it) */
    val showing: Boolean
    /** True when the error overlay offers interactive recovery actions */
    val allowKeys: Boolean get() = false
    /** More to say on the screen */
    fun detail(text: String)
    /** The first picture is on: the screen fades away */
    fun ready()
    /** The stream failed before then: the screen says so, and Back goes back */
    fun failed(message: String)
    /** The stream failed before then, and the player is closing for the next best: the screen stays up for it */
    fun retrying(message: String) {}
    /** On to the next episode ([episode]: "S2, E7 · Its Name", [videoId]: its id): the loading screen comes up for it, and the app starts it as Play does */
    fun next(episode: String, videoId: String) {}
    /** Another stream of the same video is starting (one that can't be swapped in place): the screen comes up for it */
    fun switching() {}
}

/**
 * What Back opens in the player before it closes (Lumen's title page over the paused picture: Resume, Play from the
 * beginning, More like this, with the Related row beneath). Null from Phone when there's no title to show
 */
interface BackCover {
    /** Up (the player keeps the remote's keys for it, and Back goes through [back]) */
    val showing: Boolean
    /** Comes up over the picture; [positionMs]/[durationMs]: where the film is paused */
    fun show(positionMs: Long, durationMs: Long)
    /** Goes away (Resume, or Play from the beginning) */
    fun hide()
    /** Back pressed while it's up: true if it was used (the Related row closed), false: leave the player */
    fun back(): Boolean
}
