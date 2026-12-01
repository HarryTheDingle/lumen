package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import kotlin.math.abs

/**
 * A group of buttons or rows where the highlight is ONE white pill that glides to whichever the remote is on (a spring, a
 * touch of stretch from its speed as it goes), instead of each one filling white by itself: the eye follows one thing, not
 * two swapping. The group draws the pill behind its children ([glideGroup]); each child reports where it is when it's
 * chosen ([glideChild]) and keeps a see-through face, its label turning dark just behind the pill ([GlideInk]).
 * Its numbers are the mock-up's (mockups/buttons.html): buttons spring(0.85, 380), the side menu spring(0.9, 420).
 */
@Stable
class GlideState {
    /** The chosen child's place, in the group's own coordinates, as the child is drawn (scaled up) */
    var rect by mutableStateOf<Rect?>(null)
    /** Its corners (px); a full pill when it's as tall as it is round */
    var corner by mutableStateOf(-1f)
    /** How many children the remote is on (one, or none) */
    var holding by mutableIntStateOf(0)
    /** Counts each time the remote lands on a child: the pill glides to it, then just keeps up with it growing */
    var moves by mutableIntStateOf(0)
    internal var group: LayoutCoordinates? = null
}

/** Where a group's pill is drawn and where its glide began: plain fields, written while drawing */
private class GlideTrack {
    var shown: Rect? = null
    var from = Rect.Zero
    var drawnMove = 0
    var started = 0
}

val LocalGlide = compositionLocalOf<GlideState?> { null }

/** The glide's pill colour: the soft white the chosen button has always been */
val GlideFill = Color(0xFFE8E8E8)

@Composable
fun rememberGlide() = remember { GlideState() }

/**
 * Draws the pill behind this group's children and keeps it moving: [dampingRatio]/[stiffness] are its glide from one child
 * to the next. Once there it follows the child tightly, so a button opening out (its name sliding in) carries the pill with it.
 */
@Composable
fun Modifier.glideGroup(state: GlideState, dampingRatio: Float = 0.85f, stiffness: Float = 380f): Modifier {
    // The glide is a 0→1 spring from where the pill was to where the chosen child is NOW, read live each frame, not a spring
    // on the rectangle: the title page's buttons open out as they're chosen (and the one before closes, pushing them along),
    // and a pill springing at a moving target lagged a quarter second behind, the name hanging off its end. This way it lands
    // exactly on the button however it's growing, and from then on is the button's own size.
    val progress = remember { Animatable(1f) }
    val alpha = remember { Animatable(0f) }
    val t = remember { GlideTrack() }
    LaunchedEffect(state.moves) {
        if (state.rect == null) return@LaunchedEffect
        val move = state.moves
        if (t.shown == null || alpha.value < 0.05f) {
            // (first time in, or back after leaving: it appears where the remote is rather than flying in from the last place)
            progress.snapTo(1f)
            t.started = move
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        t.started = move
        progress.animateTo(1f, spring(dampingRatio = dampingRatio, stiffness = stiffness))
    }
    LaunchedEffect(state.holding > 0) {
        // (focus passes from one child to the next in one go, so this only changes when the remote comes in or leaves)
        if (state.holding > 0) alpha.animateTo(1f, tween(100)) else alpha.animateTo(0f, tween(140))
    }
    return this
        .onGloballyPositioned { state.group = it }
        .drawBehind {
            val to = state.rect ?: return@drawBehind
            // (the frame the remote moves is drawn before the spring above restarts: it starts from where the pill was here,
            // rather than jumping to the new button for a frame and gliding from there, which looked like a pop, not a glide)
            if (state.moves != t.drawnMove) {
                t.from = t.shown ?: to
                t.drawnMove = state.moves
            }
            val from = t.from
            val p = if (t.started != state.moves) 0f else progress.value
            val r = if (p >= 1f) to else Rect(
                from.left + (to.left - from.left) * p, from.top + (to.top - from.top) * p,
                from.right + (to.right - from.right) * p, from.bottom + (to.bottom - from.bottom) * p,
            )
            t.shown = r
            val a = alpha.value
            if (a <= 0.01f) return@drawBehind
            // (a touch of stretch along the way it's going, from its speed: up to 8%, as the mock-up)
            val k = 12000f * density
            val pv = progress.velocity
            val sx = 1f + minOf(0.08f, abs(pv * (to.center.x - from.center.x)) / k)
            val sy = 1f + minOf(0.08f, abs(pv * (to.center.y - from.center.y)) / k)
            val w = r.width * sx
            val h = r.height * sy
            val c = if (state.corner >= 0f) state.corner else minOf(w, h) / 2f
            drawRoundRect(
                GlideFill.copy(alpha = a),
                topLeft = Offset(r.center.x - w / 2f, r.center.y - h / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(c, c),
            )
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
        val group = g.group ?: return
        if (!c.isAttached || !group.isAttached) return
        // (in the group's own space, so the page growing in or sliding up moves the pill with everything else, not twice)
        val at = group.localPositionOf(c, Offset.Zero)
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

/**
 * A glide child's label: dark on the pill, [rest] off it. It turns dark 60 ms after the remote lands (as the pill arrives under
 * it) and light again at once as the pill leaves, over 160 ms, as the mock-up, never dark over the dark page with no pill there.
 * Outside a glide group it's left to the button's own colours.
 */
@Composable
fun GlideInk(focused: Boolean, rest: Color, content: @Composable () -> Unit) {
    if (LocalGlide.current == null) return content()
    val ink by animateColorAsState(
        if (focused) Color.Black else rest,
        tween(160, delayMillis = if (focused) 60 else 0, easing = Dx.Ease),
        label = "glide-ink",
    )
    CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides ink, content = content)
}
