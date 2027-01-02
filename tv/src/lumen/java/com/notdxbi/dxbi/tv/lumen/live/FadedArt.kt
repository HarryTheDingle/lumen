package com.notdxbi.dxbi.tv.lumen.live

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import coil3.size.Dimension
import coil3.size.Size
import coil3.transform.Transformation

/**
 * A big picture behind a page with its fades already in it, painted once as it loads. Laid over it as layers they were drawn
 * again on every frame the page moved: a third of all the guide's drawing. The picture fills its space with its top kept,
 * as ContentScale.Crop does from the top
 */
internal class FadedArt(override val cacheKey: String, private val fades: (Canvas, Float, Float) -> Unit) : Transformation() {
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = (size.width as? Dimension.Pixels)?.px ?: input.width
        val h = (size.height as? Dimension.Pixels)?.px ?: input.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val k = maxOf(w / input.width.toFloat(), h / input.height.toFloat())
        val left = (w - input.width * k) / 2f
        c.drawBitmap(input, null, RectF(left, 0f, left + input.width * k, input.height * k), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        fades(c, w.toFloat(), h.toFloat())
        // (kept in the graphics memory alone, where it's drawn from, rather than there and in the app's too)
        return out.copy(Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out
    }
}

/** How much of the screen's width the guide's picture takes, from the right */
internal const val GUIDE_ART_WIDTH = 0.8f

/** The guide's: dark to the left for the words, and to the foot for the rows */
internal val GuideArt = FadedArt("guide-art-1") { c, w, h ->
    // (the stops are across the whole screen; the picture is its right [GUIDE_ART_WIDTH])
    fun x(at: Float) = (at - (1f - GUIDE_ART_WIDTH)) / GUIDE_ART_WIDTH
    c.fade(w, 0f, 0f to 1f, x(0.5f) to 0.5f, x(0.9f) to 0f, 1f to 0f)
    c.fade(0f, h, 0f to 0.35f, 0.4f to 0.35f, 1f to 1f)
}

/** Sports' billboard: clear at its left and its foot, where the sides' colours show through */
internal val SportsArt = FadedArt("sports-art-1") { c, w, h ->
    c.fade(w, 0f, 0f to 0f, 0.42f to 1f, 1f to 1f, keep = true)
    c.fade(0f, h, 0f to 1f, 0.62f to 1f, 1f to 0f, keep = true)
}

/** Black over the picture, across to [x1] or down to [y1]; or ([keep]) how much of the picture itself is kept */
private fun Canvas.fade(x1: Float, y1: Float, vararg stops: Pair<Float, Float>, keep: Boolean = false) {
    val paint = Paint(Paint.DITHER_FLAG)
    paint.shader = LinearGradient(
        0f, 0f, x1, y1,
        stops.map { Color.argb((it.second * 255).toInt(), 0, 0, 0) }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP,
    )
    if (keep) paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}
