package com.notdxbi.dxbi.tv.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.sin

/**
 * The Christmas touches as the TV and the Android phones draw them (Settings → Christmas; which are on: [Festive]).
 * They sit over the usual look and change nothing under them. (The gold mark is each app's own, with its own icon.)
 */
val FestiveGold = Color(0xFFF2C46D)

private class Flake(val x: Float, val y: Float, val r: Float, val speed: Float, val sway: Float, val phase: Float, val alpha: Float)

/**
 * A clock for the touches that move, ticking [fps] times a second (not every frame: each frame of a moving layer is a
 * full screen of painting on the Mi Box, so the snow and lights ask for as few as look smooth). Read it only while
 * drawing, so it never recomposes anything.
 */
@Composable
private fun festiveClock(fps: Int): () -> Float {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(fps) {
        // (a wait, then one frame: waiting on every frame had the screen painted at 60 a second all the same)
        val stepMs = 1000L / fps
        var last = 0L
        var t = 0f
        while (true) {
            if (android.os.SystemClock.uptimeMillis() < Festive.calmUntil) {
                // (someone's using the remote: stand still, and carry on from here afterwards)
                last = 0L
                kotlinx.coroutines.delay(100)
                continue
            }
            withFrameNanos { n ->
                if (last != 0L) t += (n - last) / 1e9f
                last = n
                time.floatValue = t
            }
            kotlinx.coroutines.delay(stepMs - 4)
        }
    }
    return { time.floatValue }
}

/** Slow snow over a page (never over a playing picture: the pages leave it out while a trailer shows) */
@Composable
fun Snowfall(modifier: Modifier = Modifier, count: Int = 36) {
    val flakes = remember(count) {
        val rnd = kotlin.random.Random(25)
        List(count) {
            Flake(
                x = rnd.nextFloat(), y = rnd.nextFloat(), r = 1.1f + rnd.nextFloat() * 2.2f,
                speed = 0.025f + rnd.nextFloat() * 0.035f, sway = 0.3f + rnd.nextFloat() * 0.6f,
                phase = rnd.nextFloat() * 6.28f, alpha = 0.35f + rnd.nextFloat() * 0.5f,
            )
        }
    }
    val clock = festiveClock(20)
    // (its own layer: each tick then re-records only the snow, not everything else on the page)
    Canvas(modifier.graphicsLayer()) {
        val t = clock()
        val w = size.width
        val h = size.height
        flakes.forEach { f ->
            val y = ((f.y + t * f.speed) % 1.08f) - 0.04f
            val x = f.x + sin(t * f.sway + f.phase) * 0.012f
            drawCircle(Color.White.copy(alpha = f.alpha), f.r * density, Offset(x * w, y * h))
        }
    }
}

private val BulbColours = listOf(Color(0xFFFFE9B0), FestiveGold, Color(0xFFE0475B), Color(0xFF4FB27A))

/**
 * Fairy lights hanging along the top of Home: a dark wire in shallow swags, a bulb every so often, twinkling slowly.
 * The wire never changes, so it's drawn once; the bulbs are their own layer, so a twinkle repaints only this strip.
 */
@Composable
fun FairyLights(modifier: Modifier = Modifier) {
    val clock = festiveClock(10)
    Box(modifier.fillMaxWidth().height(34.dp)) {
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val span = 180.dp.toPx()
            val sag = 16.dp.toPx()
            val top = 3.dp.toPx()
            val wire = Path()
            var x0 = 0f
            wire.moveTo(0f, top)
            while (x0 < size.width) {
                wire.quadraticTo(x0 + span / 2f, top + sag * 2f, x0 + span, top)
                x0 += span
            }
            drawPath(wire, Color(0xFF2A2A2A), style = Stroke(1.5.dp.toPx()))
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val span = 180.dp.toPx()
            val sag = 16.dp.toPx()
            val top = 3.dp.toPx()
            val t = clock()
            val gap = span / 5f
            val bulbW = 6.dp.toPx()
            val bulbH = 8.5.dp.toPx()
            var i = 0
            var x = gap / 2f
            while (x < size.width) {
                val u = (x % span) / span
                val y = top + sag * 4f * u * (1f - u)
                val c = BulbColours[i % BulbColours.size]
                val twinkle = 0.62f + 0.38f * ((sin(t * 1.7f + i * 1.3f) + 1f) / 2f)
                // (the glow is two flat discs: a gradient per bulb, each a different shade, is a shader apiece on the Mi Box)
                val centre = Offset(x, y + 5.dp.toPx())
                drawCircle(c.copy(alpha = 0.08f * twinkle), 11.dp.toPx(), centre)
                drawCircle(c.copy(alpha = 0.14f * twinkle), 7.dp.toPx(), centre)
                drawOval(c.copy(alpha = twinkle), topLeft = Offset(x - bulbW / 2f, y + 1.dp.toPx()), size = androidx.compose.ui.geometry.Size(bulbW, bulbH))
                x += gap
                i++
            }
        }
    }
}

/** Festive colours: a soft cranberry wash from the top right and a pine one from the lower left, over what's drawn */
fun Modifier.festiveTint(on: Boolean): Modifier = if (!on) this else drawWithContent {
    drawContent()
    // (both fade out before the bottom edge, so the wash never ends in a line where the billboard's box does)
    val h = size.height
    drawRect(Brush.radialGradient(listOf(Color(0xFFAA283C).copy(alpha = 0.30f), Color.Transparent), center = Offset(size.width * 0.84f, h * 0.10f), radius = h * 0.82f))
    drawRect(Brush.radialGradient(listOf(Color(0xFF1E6E3C).copy(alpha = 0.30f), Color.Transparent), center = Offset(size.width * 0.10f, h * 0.58f), radius = h * 0.40f))
}

/** A Santa hat on a round profile picture, tilted on its top left (drawn past the circle's edge, over what's around it) */
fun Modifier.santaHat(on: Boolean): Modifier = if (!on) this else drawWithContent {
    drawContent()
    val s = size.minDimension
    // (drawn on a 56-point picture with the circle at 28,32 radius 22, as the mock-up; scaled to this one's circle)
    fun p(x: Float, y: Float) = Offset((x - 28f) / 22f * s / 2f + size.width / 2f, (y - 32f) / 22f * s / 2f + size.height / 2f)
    val k = s / 44f
    val hat = Path().apply {
        val a = p(8f, 18f); moveTo(a.x, a.y)
        val c1 = p(26f, -2f); val e1 = p(46f, 14f); quadraticTo(c1.x, c1.y, e1.x, e1.y)
        val l = p(40f, 20f); lineTo(l.x, l.y)
        val c2 = p(26f, 12f); val e2 = p(12f, 22f); quadraticTo(c2.x, c2.y, e2.x, e2.y)
        close()
    }
    drawPath(hat, Color(0xFFC62A3A))
    val brimCentre = p(25f, 20.5f)
    rotate(-6f, brimCentre) {
        drawRoundRect(
            Color(0xFFF4F4F4), topLeft = p(6f, 17f), size = androidx.compose.ui.geometry.Size(38f * k, 7f * k),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.5f * k),
        )
    }
    drawCircle(Color(0xFFF4F4F4), 5f * k, p(48f, 12f))
}
