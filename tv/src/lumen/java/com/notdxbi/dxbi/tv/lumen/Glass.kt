package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/**
 * A card's glass edge: a fine white rim, bright at the top and fading down, with a brighter spot where one light above
 * the middle of the screen catches it. Each card works out where it is against that light, so the spot slides round the
 * rim as rows and the page move (cards on the left catch it top right, on the right top left). The chosen card's rim is
 * brighter, and its spot leans the way the remote moved, settling back softly.
 *
 * Everything that moves is read while drawing, so scrolling only redraws the rim: nothing is laid out or built again.
 */
class GlassState {
    /** The card's middle and the screen's size, in px (plain fields so scrolling never invalidates unfocused cards) */
    var centre: Offset = Offset.Unspecified
    var screen: Size = Size.Zero
    val drift = Animatable(Offset.Zero, Offset.VectorConverter)

    /** Chosen: lean the spot the way the remote came from the last chosen card, then settle back */
    suspend fun arrived() {
        val from = lastChosen
        val here = centre
        if (here.isSpecified) lastChosen = here
        if (from == null || !here.isSpecified) return
        val d = here - from
        val len = d.getDistance()
        if (len < 1f) return
        drift.animateTo(d / len * 0.55f, spring(dampingRatio = 1f, stiffness = 400f))
        // (settling back took over a second at stiffness 40, so every move kept the screen drawing to 1.3 s when the
        // cards had stopped at 0.4 s: the Mi Box never rested between presses. Stopped once it's a fiftieth of the lean)
        drift.animateTo(Offset.Zero, spring(dampingRatio = 1f, stiffness = 160f, visibilityThreshold = Offset(0.01f, 0.01f)))
    }

    companion object {
        /** Where the last chosen card was: which way the remote moved */
        private var lastChosen: Offset? = null
    }
}

private fun white(a: Float) = Color.White.copy(alpha = a.coerceIn(0f, 1f))

/** [focus]: how far the card has lifted (0 resting, 1 chosen), read while drawing */
fun Modifier.glassEdge(shape: Shape, state: GlassState, tracked: Boolean = true, focus: () -> Float): Modifier = this
    // (where it is, for the light's spot: only the chosen card needs it. Every card asking on every frame of a scroll
    // was a few milliseconds of the Mi Box's main thread)
    .then(if (!tracked) Modifier else Modifier.onGloballyPositioned { c ->
        val p = c.positionInRoot()
        state.centre = Offset(p.x + c.size.width / 2f, p.y + c.size.height / 2f)
        if (state.screen == Size.Zero) state.screen = c.findRootCoordinates().size.toSize()
    })
    .drawWithCache {
        // (a poster's card with its foot cut off (FootCutShape): the rim goes round what shows, worked out again only when
        // the cut has moved)
        val cutting = shape as? FootCutShape
        var outline = (cutting?.now() ?: shape).createOutline(size, layoutDirection, this)
        var outlineFor = cutting?.now()
        val w = 1.dp.toPx()
        val rim = Stroke(w)
        val spotRim = Stroke(w * 1.5f)
        val restRimBrush = Brush.verticalGradient(
            0f to white(0.22f),
            0.45f to white(0.07f),
            1f to white(0.03f),
            endY = size.height,
        )
        onDrawWithContent {
            drawContent()
            if (cutting != null) {
                val now = cutting.now()
                if (now != outlineFor) { outlineFor = now; outline = now.createOutline(size, layoutDirection, this) }
            }
            val f = focus().coerceIn(0f, 1f)
            if (f <= 0f) {
                // (at rest, just the rim: every shape drawn is drawn again for every card on every frame of a scroll, and
                // the Mi Box's drawing thread was spending its time on them; the sheen, all but invisible at rest, comes
                // with the lift)
                drawOutline(outline, restRimBrush, style = rim)
                return@onDrawWithContent
            }
            // the rim: lighter at the top, almost gone at the foot
            drawOutline(
                outline,
                Brush.verticalGradient(
                    0f to white(0.22f + 0.18f * f),
                    0.45f to white(0.07f + 0.08f * f),
                    1f to white(0.03f + 0.04f * f),
                    endY = size.height,
                ),
                style = rim,
            )
            // a faint sheen just inside the top, as on a pane of glass
            clipRect(bottom = size.height * 0.2f) {
                drawOutline(
                    outline,
                    // (scaled by the lift, so it fades right out: the resting card has none, and it vanished at 5% before)
                    Brush.verticalGradient(0f to white((0.05f + 0.04f * f) * f), 0.2f to Color.Transparent, endY = size.height),
                )
            }
            // where the light catches it
            val screen = state.screen
            val c = state.centre
            if (screen.width > 0f && c.isSpecified) {
                val light = Offset(screen.width / 2f, -screen.height * 0.35f)
                var d = light - c
                d /= d.getDistance().coerceAtLeast(1f)
                d += state.drift.value
                d /= d.getDistance().coerceAtLeast(0.001f)
                val spot = Offset(size.width / 2f * (1f + d.x), size.height / 2f * (1f + d.y))
                drawOutline(
                    outline,
                    // (its brightness goes with the lift all the way to nothing: it stopped at 45% and then went out in one
                    // step when the card came to rest, which read as the fade dropping to a fifth and cutting off)
                    Brush.radialGradient(listOf(white((0.45f + 0.35f * f) * f), Color.Transparent), center = spot, radius = size.width * 0.7f),
                    style = spotRim,
                )
            }
        }
    }

/**
 * Draws, once and all but invisibly, what a card draws when it's chosen (the glass rim with its sheen and spot, the strip's
 * blur and fade) so the GPU compiles those shaders as Home opens. Left to the first press into a row, each took 20-40 ms of
 * the glide on a Mi Box.
 */
@Composable
fun ShaderWarmup() {
    val state = remember { GlassState().also { it.screen = Size(1920f, 1080f); it.centre = Offset(60f, 60f) } }
    val shape = RoundedCornerShape(Dx.RCard)
    val canBlur = android.os.Build.VERSION.SDK_INT >= 31
    Box(Modifier.size(60.dp, 90.dp).graphicsLayer { alpha = 0.02f }) {
        Box(
            Modifier.fillMaxSize()
                .glassEdge(shape, state, tracked = false) { 1f }
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color.Gray, Color.DarkGray))),
        )
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black), blendMode = BlendMode.DstIn)
                }
                .then(if (canBlur) Modifier.blur(14.dp, BlurredEdgeTreatment.Rectangle) else Modifier)
                .background(Brush.verticalGradient(listOf(Color.DarkGray, Color.Black))),
        )
    }
}
