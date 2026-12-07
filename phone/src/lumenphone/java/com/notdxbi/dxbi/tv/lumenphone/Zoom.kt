package com.notdxbi.dxbi.tv.lumenphone

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * iOS's zoom into a title (App.swift's zoomSource, SwiftUI's matchedTransitionSource): the card a title opens from
 * notes where it is as it's tapped, and the title page pushed just after grows out of that card
 * (and, going back, shrinks into it). A page opened any other way slides in as before.
 */
object ZoomOrigin {
    private var rect: Rect? = null
    private var at = 0L

    fun note(r: Rect) { rect = r; at = SystemClock.uptimeMillis() }

    /** The card just pressed, if a page opens from it now (a press long ago, or a scroll, doesn't count) */
    fun take(): Rect? {
        val r = rect.takeIf { SystemClock.uptimeMillis() - at < 800 }
        rect = null
        return r
    }
}

/** A card a title page zooms out of: [modifier] on the card, [note] as it's tapped */
class ZoomSource {
    private var bounds: Rect? = null
    val modifier: Modifier = Modifier.onGloballyPositioned { bounds = it.boundsInRoot() }
    fun note() { bounds?.let(ZoomOrigin::note) }
}

@Composable
fun rememberZoomSource(): ZoomSource = remember { ZoomSource() }
