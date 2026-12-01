package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.abs

/**
 * A group of buttons or rows where the highlight is ONE white shape that glides to whichever the remote is on (a spring, a
 * touch of stretch from its speed as it goes). The buttons keep their glass the whole time; the white moves behind them
 * ([glideGroup]), and each label is dark exactly where the white is under it, like a mask ([glideInk]): as the shape slides
 * off one button and onto the next, the dark name is wiped out of the one and into the other with it. Each child reports
 * where it is when it's chosen ([glideChild]). Its numbers are the mock-up's (mockups/buttons.html): buttons
 * spring(0.85, 380), the side menu spring(0.9, 420).
 */
@Stable
class GlideState {
    /** The chosen child's place, in the group's own coordinates, as the child is drawn (scaled up) */
    var rect by mutableStateOf<Rect?>(null)
    /** Its corners (px); a full pill when it's as tall as it is round */
    var corner by mutableStateOf(-1f)
    /** How many children the remote is on (one, or none) */
    var holding by mutableIntStateOf(0)
    /** Counts each time the remote lands on a child: the shape glides to it, then just keeps up with it growing */
    var moves by mutableIntStateOf(0)
    internal var group: LayoutCoordinates? = null

    // The glide is a 0→1 spring from where the shape was to where the chosen child is NOW, read live each frame (not a spring
    // on the rectangle, which lagged behind the title page's buttons as they open out, the name hanging off its end)
    internal val progress = Animatable(1f)
    internal val alpha = Animatable(0f)
    private var shown: Rect? = null
    private var from = Rect.Zero
    private var drawnMove = 0
    internal var started = 0
    internal val placed get() = shown != null
    /** How fast it must go for its 8% stretch (px/s), set from the screen's density */
    internal var stretchAt = 0f

    internal class Shape(val rect: Rect, val corner: Float, val alpha: Float)

    /**
     * The whole stretch this glide covers, from where it set off to where it's going (a little wider, for its stretch and
     * overshoot), read WITHOUT following the spring: a label outside it needn't be redrawn every frame of the glide, so on the
     * box's slow chip only the one or two names the white actually passes over are.
     */
    internal fun sweep(): Rect? {
        val to = rect ?: return null
        val f = if (moves != drawnMove) (shown ?: to) else from
        val r = Rect(minOf(f.left, to.left), minOf(f.top, to.top), maxOf(f.right, to.right), maxOf(f.bottom, to.bottom))
        val pad = maxOf(r.width, r.height) * 0.1f
        return r.inflate(pad)
    }

    /**
     * Where the white shape is this frame, in the group's coordinates. The group (drawing the shape) and every label (drawing
     * its dark half) ask in the same frame and get the same answer, so the mask sits exactly on the shape's edge.
     */
    internal fun shape(): Shape? {
        val to = rect ?: return null
        // (the frame the remote moves is drawn before the spring restarts: it starts from where the shape was then, rather
        // than jumping to the new button for a frame and gliding from there, which looked like a pop, not a glide)
        if (moves != drawnMove) {
            from = shown ?: to
            drawnMove = moves
        }
        // (read every time, even on the frame it's not used: whoever's drawing is then redrawn each step of the glide, or a
        // label drawn on that first frame kept its old half-dark look after the shape had moved on)
        val live = progress.value
        val p = if (started != moves) 0f else live
        val r = if (p >= 1f) to else Rect(
            from.left + (to.left - from.left) * p, from.top + (to.top - from.top) * p,
            from.right + (to.right - from.right) * p, from.bottom + (to.bottom - from.bottom) * p,
        )
        shown = r
        val a = alpha.value
        if (a <= 0.01f) return null
        // (a touch of stretch along the way it's going, from its speed: up to 8%, as the mock-up)
        val pv = progress.velocity
        val sx = if (stretchAt > 0f) 1f + minOf(0.08f, abs(pv * (to.center.x - from.center.x)) / stretchAt) else 1f
        val sy = if (stretchAt > 0f) 1f + minOf(0.08f, abs(pv * (to.center.y - from.center.y)) / stretchAt) else 1f
        val w = r.width * sx
        val h = r.height * sy
        val c = if (corner >= 0f) corner else minOf(w, h) / 2f
        return Shape(Rect(r.center.x - w / 2f, r.center.y - h / 2f, r.center.x + w / 2f, r.center.y + h / 2f), c, a)
    }
}

val LocalGlide = compositionLocalOf<GlideState?> { null }

/** The glide's colour: the soft white the chosen button has always been */
val GlideFill = Color(0xFFE8E8E8)

@Composable
fun rememberGlide() = remember { GlideState() }

/**
 * Draws the white shape behind this group's children and keeps it moving: [dampingRatio]/[stiffness] are its glide from one
 * child to the next. Once there it's the child's own size, so a button opening out (its name sliding in) carries it along.
 */
@Composable
fun Modifier.glideGroup(state: GlideState, dampingRatio: Float = 0.85f, stiffness: Float = 380f): Modifier {
    LaunchedEffect(state.moves) {
        if (state.rect == null) return@LaunchedEffect
        val move = state.moves
        if (!state.placed || state.alpha.value < 0.05f) {
            // (first time in, or back after leaving: it appears where the remote is rather than flying in from the last place)
            state.progress.snapTo(1f)
            state.started = move
            return@LaunchedEffect
        }
        state.progress.snapTo(0f)
        state.started = move
        state.progress.animateTo(1f, spring(dampingRatio = dampingRatio, stiffness = stiffness))
    }
    LaunchedEffect(state.holding > 0) {
        // (focus passes from one child to the next in one go, so this only changes when the remote comes in or leaves)
        if (state.holding > 0) state.alpha.animateTo(1f, tween(100)) else state.alpha.animateTo(0f, tween(140))
    }
    return this
        .onGloballyPositioned { state.group = it }
        .drawBehind {
            state.stretchAt = 12000f * density
            val s = state.shape() ?: return@drawBehind
            drawRoundRect(
                GlideFill.copy(alpha = s.alpha),
                topLeft = s.rect.topLeft,
                size = Size(s.rect.width, s.rect.height),
                cornerRadius = CornerRadius(s.corner, s.corner),
            )
        }
}

/**
 * Marks a child of a [glideGroup]: when it has the remote it tells the group where it is, and the group's shape goes there.
 * [scale] is how much the child grows when chosen (the shape grows with it); [corner] its corner radius in px (null: a full pill).
 */
@Composable
fun Modifier.glideChild(scale: Float = 1.06f, corner: Float? = null): Modifier {
    val g = LocalGlide.current ?: return this
    // (plain fields, not state: they change on every layout and nothing redraws from them)
    val box = remember { object { var focused = false; var coords: LayoutCoordinates? = null } }
    fun report() {
        val c = box.coords ?: return
        val group = g.group ?: return
        if (!c.isAttached || !group.isAttached) return
        // (in the group's own space, so the page growing in or sliding up moves the shape with everything else, not twice)
        val at = group.localPositionOf(c, Offset.Zero)
        val w = c.size.width.toFloat()
        val h = c.size.height.toFloat()
        val dx = w * (scale - 1f) / 2f
        val dy = h * (scale - 1f) / 2f
        g.rect = Rect(at.x - dx, at.y - dy, at.x + w + dx, at.y + h + dy)
        g.corner = if (corner == null) -1f else corner * scale
    }
    return this
        .onGloballyPositioned { box.coords = it; if (box.focused) report() }
        .onFocusChanged {
            val on = it.isFocused || it.hasFocus
            if (on != box.focused) {
                box.focused = on
                g.holding += if (on) 1 else -1
                if (on) { g.moves++; report() }
            }
        }
}

/**
 * On a label (its icon and words) inside a glide child: drawn as usual (light, on the glass), then again in black clipped to
 * the white shape, so the name is dark exactly where the white is under it and light everywhere else, moving with it.
 * Put it on the words and icons only (a picture, as a profile's face, would go black too). Outside a glide group it does nothing.
 */
@Composable
fun Modifier.glideInk(): Modifier {
    val g = LocalGlide.current ?: return this
    val me = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val path = remember { Path() }
    val ink = remember { Paint() }
    return this
        .onGloballyPositioned { me[0] = it }
        .drawWithContent {
            drawContent()
            val mine = me[0] ?: return@drawWithContent
            val group = g.group ?: return@drawWithContent
            if (!mine.isAttached || !group.isAttached) return@drawWithContent
            // (nowhere near where the white is going: drawn once, not every frame of the glide)
            val sweep = g.sweep() ?: return@drawWithContent
            if (!sweep.overlaps(group.localBoundingBoxOf(mine, clipBounds = false))) return@drawWithContent
            val s = g.shape() ?: return@drawWithContent
            // (the shape, from the group's space into this label's, scales and all: the chosen button is drawn bigger)
            val tl = mine.localPositionOf(group, s.rect.topLeft)
            val br = mine.localPositionOf(group, s.rect.bottomRight)
            val local = Rect(tl, br)
            if (!local.overlaps(Rect(Offset.Zero, size))) return@drawWithContent
            val c = s.corner * (local.height / s.rect.height.coerceAtLeast(1f))
            path.reset()
            path.addRoundRect(RoundRect(local, CornerRadius(c, c)))
            ink.colorFilter = ColorFilter.tint(Color.Black.copy(alpha = s.alpha), BlendMode.SrcIn)
            clipPath(path) {
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(Offset.Zero, size), ink)
                    this@drawWithContent.drawContent()
                    canvas.restore()
                }
            }
        }
}

/**
 * Gives [content] a glide of its own: put the modifier it's handed on the row or column holding the buttons (after any
 * background, so the white is drawn over that and under the buttons). The side menu uses spring(0.9, 420), as the mock-up.
 */
@Composable
fun GlideScope(dampingRatio: Float = 0.85f, stiffness: Float = 380f, content: @Composable (group: Modifier) -> Unit) {
    val g = rememberGlide()
    androidx.compose.runtime.CompositionLocalProvider(LocalGlide provides g) {
        content(Modifier.glideGroup(g, dampingRatio, stiffness))
    }
}

/** Whether this button is in a glide group: if so it keeps its resting look when chosen and the white moves behind it */
@Composable
fun glides() = LocalGlide.current != null
