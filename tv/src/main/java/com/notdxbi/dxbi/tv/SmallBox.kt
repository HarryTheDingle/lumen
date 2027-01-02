package com.notdxbi.dxbi.tv

import android.app.ActivityManager
import android.content.Context

/**
 * A TV box with about 2 GB of memory (the Mi Box), where what Lumen keeps for later is kept smaller: with its swap full the
 * whole box stutters, then Android closes Lumen.
 */
object SmallBox {
    private const val SMALL = 2_300L * 1024 * 1024
    /** The most video loaded ahead (Media3's own limit is about 144 MB): 13 s of a 60 Mbps film, all 50 s of a 15 Mbps one */
    private const val VIDEO_BYTES = 96 * 1024 * 1024
    /** As much as this when the box has it free: 40 s of a 33 Mbps film, where 96 MB is 24 */
    private const val VIDEO_BYTES_MOST = 160 * 1024 * 1024
    /** And never more than this long, whatever its size: a small film needn't come in all at once */
    const val AHEAD_MS = 120_000
    /**
     * The heaviest film Play picks by itself. A 65 Mbps one (Dune, a 75 GB disc copy, 90 in its busiest scenes) played 40
     * minutes on the Mi Box without a stop or a frame dropped, 15 to 25 s of it in hand; a 100 Mbps one has 12 at most, and
     * stopped as soon as its server dipped (2027-01-02)
     */
    const val STEADY_MBPS = 70.0
    /** What's left free beside it, for the film's decoder and everything else on the box */
    private const val LEFT_FREE = 340L * 1024 * 1024
    /** The most pictures kept ready to draw (Coil's own limit is a fifth of the app's heap, 77 MB on the Mi Box) */
    const val PICTURE_BYTES = 40L * 1024 * 1024

    private var small: Boolean? = null

    private fun info(context: Context) = ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

    /** The most video loaded ahead, by what's free as the film opens */
    fun videoBytes(context: Context): Int =
        (info(context).availMem - LEFT_FREE).coerceIn(VIDEO_BYTES.toLong(), VIDEO_BYTES_MOST.toLong()).toInt()
            .also { android.util.Log.i("lumen-play", "video kept ahead: up to ${it / 1048576} MB") }

    fun isSmall(context: Context): Boolean = small ?: (info(context).totalMem in 1..SMALL).also { small = it }

    /**
     * Short of memory now. Asked, not waited for: from Android 14 an app in front is no longer told
     * (onTrimMemory's RUNNING levels). A small box counts as short with under 15% free: it's stuttering well before
     * Android's own mark.
     */
    fun short(context: Context): Boolean {
        val m = info(context)
        return m.lowMemory || (isSmall(context) && m.availMem < m.totalMem * 15 / 100)
    }
}
