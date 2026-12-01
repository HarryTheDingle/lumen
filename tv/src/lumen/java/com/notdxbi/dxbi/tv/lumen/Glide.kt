package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/**
 * A group of buttons or rows where the highlight is ONE white pill that glides to whichever the remote is on (a spring, a
 * touch of stretch as it goes), instead of each one filling white by itself: the eye follows one thing, not two swapping.
 * The group draws the pill behind its children ([glideGroup]); each child reports where it is when it's chosen
 * ([glideChild]) and keeps a see-through face, so the pill shows through under its dark label.
 */
@Stable
class GlideState {
    /** The chosen child's place, in the group's own coordinates, as the child is drawn (scaled up) */
    var rect by mutableStateOf<Rect?>(null)
    /** Its corners (px); a full pill when it's as tall as it is round */
    var corner by mutableStateOf(-1f)
    /** How many children the remote is on (one, or none; two for a frame as it moves) */
    var holding by mutableIntStateOf(0)
    /** Counts each time the remote lands on a child: the pill glides softly then, and just follows the child's own growing otherwise */
    var moves by mutableIntStateOf(0)
    internal var origin = Offset.Zero
}

val LocalGlide = compositionLocalOf<GlideState?> { null }

/** The glide's pill colour: the soft white the chosen button has always been */
val GlideFill = Color(0xFFE8E8E8)

@Composable
fun rememberGlide() = remember { GlideState() }

/** Draws the pill behind this group's children and keeps it moving */
@Composable
fun Modifier.glideGroup(state: GlideState): Modifier {
    val box = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val alpha = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    var seenMoves by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.rect) {
        val r = state.rect ?: return@LaunchedEffect
        val switching = state.moves != seenMoves
        seenMoves = state.moves
        if (!placed) {
            // (first time in: it appears where the remote is, rather than flying in from nowhere)
            box.snapTo(r)
            placed = true
        } else if (alpha.value < 0.05f) {
            box.snapTo(r)
        } else if (switching) {
            box.animateTo(r, spring(dampingRatio = 0.85f, stiffness = 380f, visibilityThreshold = Rect(0.5f, 0.5f, 0.5f, 0.5f)))
        } else {
            // (the chosen button growing, its name opening out beside the icon: the pill keeps up with it, not a beat behind)
            box.animateTo(r, spring(dampingRatio = 1f, stiffness = 1400f, visibilityThreshold = Rect(0.5f, 0.5f, 0.5f, 0.5f)))
        }
    }
    // (a beat before it fades when nothing is chosen, so the remote passing from one button to the next never blinks it out)
    LaunchedEffect(state.holding > 0) {
        if (state.holding > 0) alpha.animateTo(1f, tween(120)) else { kotlinx.coroutines.delay(110); alpha.animateTo(0f, tween(150)) }
    }
    return this
        .onGloballyPositioned { state.origin = it.positionInWindow() }
        .drawBehind {
            val a = alpha.value
            if (a > 0.01f && placed) {
                val r = box.value
                val c = if (state.corner >= 0f) state.corner else minOf(r.width, r.height) / 2f
                drawRoundRect(GlideFill.copy(alpha = a), topLeft = Offset(r.left, r.top), size = Size(r.width, r.height), cornerRadius = CornerRadius(c, c))
            }
        }
}

/**
 * Marks a child of a [glideGroup]: when it has the remote it tells the group where it is, and the group's pill goes there.
 * [scale] is how much the child grows when chosen (the pill grows with it); [corner] its corner radius in px (null: a full pill).
 */
@Composable
fun Modifier.glideChild(scale: Float = 1.06f, corner: Float? = null): Modifier {
    val g = LocalGlide.current ?: return this
    var focused by remember { mutableStateOf(false) }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun report() {
        val c = coords ?: return
        if (!c.isAttached) return
        val at = c.positionInWindow() - g.origin
        val w = c.size.width.toFloat()
        val h = c.size.height.toFloat()
        val dx = w * (scale - 1f) / 2f
        val dy = h * (scale - 1f) / 2f
        g.rect = Rect(at.x - dx, at.y - dy, at.x + w + dx, at.y + h + dy)
        g.corner = if (corner == null) -1f else corner * scale
    }
    return this
        .onGloballyPositioned { coords = it; if (focused) report() }
        .onFocusChanged {
            val on = it.isFocused || it.hasFocus
            if (on != focused) {
                focused = on
                g.holding += if (on) 1 else -1
                if (on) { g.moves++; report() }
            }
        }
}
