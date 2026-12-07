package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

private val TomatoRed = Color(0.98f, 0.2f, 0.04f)
private val LeafGreen = Color(0f, 0.57f, 0.18f)
private val SplatGreen = Color(0.06f, 0.64f, 0.29f)

/**
 * A score's own mark, drawn (no emoji), as the iPhone's ScoreMark and Lumen TV have them: Rotten Tomatoes' tomato (a
 * green splat under 60%), the audience's popcorn, IMDb's yellow badge, Metacritic's coloured square
 */
@Composable
fun ScoreMark(source: String, value: String, size: Dp = 15.dp) {
    val pct = value.filter { it.isDigit() || it == '.' }.toDoubleOrNull()
    when (source) {
        "tomatoes" -> Canvas(Modifier.size(size)) {
            val s = this.size.width
            if (pct != null && pct < 60) {
                drawCircle(SplatGreen, s * 0.36f, center)
                for (i in 0 until 7) {
                    val a = i * 2 * Math.PI / 7 + 0.17
                    drawCircle(SplatGreen, s * 0.11f, Offset(center.x + (cos(a) * s * 0.4).toFloat(), center.y + (sin(a) * s * 0.4).toFloat()))
                }
            } else {
                drawCircle(TomatoRed, s * 0.44f, Offset(center.x, s * 0.56f))
                for (i in -1..1) drawOval(LeafGreen, Offset(center.x + i * s * 0.18f - s * 0.09f, 0f), Size(s * 0.18f, s * 0.2f))
            }
        }
        "popcorn" -> Canvas(Modifier.size(size)) {
            val s = this.size.width
            for (i in -1..1) drawCircle(Color(1f, 0.91f, 0.66f), s * 0.16f, Offset(center.x + i * s * 0.24f, s * 0.3f))
            val left = center.x - s * 0.31f
            drawRect(TomatoRed, Offset(left, s * 0.4f), Size(s * 0.62f, s * 0.6f))
            for (i in 0..1) drawRect(Color.White, Offset(left + s * 0.18f + i * s * 0.18f, s * 0.4f), Size(s * 0.08f, s * 0.6f))
        }
        "imdb" -> Box(Modifier.height(size).background(Color(0.96f, 0.77f, 0.09f), RoundedCornerShape(3.dp)).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
            Text("IMDb", color = Color.Black, fontSize = (size.value * 0.62f).sp, lineHeight = (size.value * 0.7f).sp, fontWeight = FontWeight.Black)
        }
        "metacritic" -> {
            val c = when { pct == null -> Color.Gray; pct >= 61 -> Color(0f, 0.81f, 0.48f); pct >= 40 -> Color(1f, 0.74f, 0.25f); else -> Color(1f, 0.41f, 0.45f) }
            Box(Modifier.size(size).background(c, RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
                Text("M", color = Color.Black, fontSize = (size.value * 0.62f).sp, lineHeight = (size.value * 0.7f).sp, fontWeight = FontWeight.Black)
            }
        }
        else -> Text(source.take(4), color = Color.White.copy(alpha = 0.8f), fontSize = (size.value * 0.7f).sp, fontWeight = FontWeight.Bold)
    }
}

/** "126 min" → "2 hr 6 min", as Apple TV says it (anything else as it was) */
fun runtimeText(runtime: String?): String? {
    runtime ?: return null
    val m = Regex("^\\s*(\\d+)\\s*min").find(runtime)?.groupValues?.get(1)?.toIntOrNull() ?: return runtime
    if (m < 60) return "$m min"
    return if (m % 60 == 0) "${m / 60} hr" else "${m / 60} hr ${m % 60} min"
}
