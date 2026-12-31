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
    const val VIDEO_BYTES = 96 * 1024 * 1024
    /** The most pictures kept ready to draw (Coil's own limit is a fifth of the app's heap, 77 MB on the Mi Box) */
    const val PICTURE_BYTES = 40L * 1024 * 1024

    private var small: Boolean? = null

    private fun info(context: Context) = ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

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
