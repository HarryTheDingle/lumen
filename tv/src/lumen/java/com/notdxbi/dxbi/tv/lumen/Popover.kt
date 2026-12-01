package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Where the thing the remote is on sits in the window (a card, a button), kept as it's chosen, so the box a press opens
 * can come up beside it and grow out of it.
 */
object Anchors {
    var focused: Rect? = null
}

/**
 * A small box that pops out of what opened it (the Rate button, a held poster) instead of a full-screen dialog dimming
 * everything: it sits above [anchor] (or beside it when that's a tall card), grows out of it on a spring while the page
 * dips a little behind, and folds back into it on the way out. Without an anchor it's centred, as the old boxes were.
 * [content] gets [close], which plays that fold and then calls [onDismiss]. [onKey] sees the keys first (after the one that
 * opened the box has been let go).
 */
@Composable
fun PopoverWindow(
    anchor: Rect?,
    width: Dp,
    onDismiss: () -> Unit,
    onKey: (KeyEvent) -> Boolean = { false },
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val enter = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(Unit) { enter.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 300f)) }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                enter.animateTo(0f, spring(dampingRatio = 1f, stiffness = 340f))
                onDismiss()
            }
        }
    }
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val screenW = with(density) { config.screenWidthDp.dp.toPx() }
    val screenH = with(density) { config.screenHeightDp.dp.toPx() }
    val gap = with(density) { 12.dp.toPx() }
    val edge = with(density) { 16.dp.toPx() }

    // Where the box goes: above a button, beside a card (the right, else the left), centred with nothing to sit by
    fun place(): Pair<Float, Float> {
        val a = anchor ?: return (screenW - size.width) / 2f to (screenH - size.height) / 2f
        val tall = a.height > with(density) { 120.dp.toPx() }
        return if (tall) {
            val right = a.right + gap
            val x = if (right + size.width <= screenW - edge) right else (a.left - gap - size.width).coerceAtLeast(edge)
            x to (a.center.y - size.height / 2f).coerceIn(edge, (screenH - size.height - edge).coerceAtLeast(edge))
        } else {
            val x = (a.center.x - size.width / 2f).coerceIn(edge, (screenW - size.width - edge).coerceAtLeast(edge))
            val above = a.top - size.height - gap
            x to (if (above >= edge) above else a.bottom + gap)
        }
    }

    PageWindow(onBack = close, dim = 0f, fadeIn = false) {
        Box(
            Modifier
                .fillMaxSize()
                // (the page behind dips a little rather than going dark)
                .drawBehind { drawRect(Color.Black.copy(alpha = 0.25f * enter.value)) }
                .onPreviewKeyEvent { e ->
                    val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    // (opened with OK still held: letting go of it mustn't choose anything in the box)
                    if (ok && !armed) {
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) armed = true else return@onPreviewKeyEvent true
                    }
                    if (closing) return@onPreviewKeyEvent true
                    onKey(e)
                },
        ) {
            Column(
                Modifier
                    .width(width)
                    .onSizeChanged { size = it }
                    .offset {
                        val (x, y) = place()
                        IntOffset(x.roundToInt(), y.roundToInt())
                    }
                    .graphicsLayer {
                        val e = enter.value
                        alpha = (e * 1.6f).coerceIn(0f, 1f)
                        val s = 0.88f + 0.12f * e
                        scaleX = s
                        scaleY = s
                        translationY = (1f - e) * 6.dp.toPx()
                        // (grows out of the thing that opened it)
                        val a = anchor
                        if (a != null && size.width > 0) {
                            val (x, y) = place()
                            transformOrigin = TransformOrigin(
                                ((a.center.x - x) / size.width).coerceIn(0f, 1f),
                                ((a.center.y - y) / size.height).coerceIn(0f, 1f),
                            )
                        }
                    }
                    .background(Color(0xEB2A2A2E), RoundedCornerShape(20.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                content = { content(close) },
            )
        }
    }
}
