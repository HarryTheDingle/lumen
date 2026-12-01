package com.notdxbi.dxbi.tv

import android.animation.LayoutTransition
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A player button as Live TV's: a round icon on glass that turns white and opens out into a pill with its name beside the
 * icon while the remote is on it ("Subtitles", "Audio"), the buttons beside it moving along to make room, and back to a
 * circle when the remote moves on.
 */
class GlassPill(context: Context, icon: Drawable?, label: String) : LinearLayout(context) {
    private val image = ImageView(context)
    private val name = TextView(context)
    private val glass = GlassBg(resources.displayMetrics.density)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        contentDescription = label
        minimumWidth = dp(40)
        setPadding(dp(10), 0, dp(10), 0)
        background = glass
        image.setImageDrawable(icon?.mutate())
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        addView(image, LayoutParams(dp(20), dp(20)))
        name.text = label
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        name.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        name.maxLines = 1
        name.visibility = View.GONE
        addView(name, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8); marginEnd = dp(4) })
        // (the name eases in as the pill widens, and the buttons beside it slide along)
        layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING); setDuration(220L) }
        paint(false)
        setOnFocusChangeListener { _, has -> paint(has); onFocus?.invoke(has) }
    }

    /** Also told when the remote arrives or leaves (the controls use it to remember where it was) */
    var onFocus: ((Boolean) -> Unit)? = null

    fun setIcon(res: Int) = image.setImageResource(res).also { paint(isFocused) }

    /** Its name (Play or Pause, as what OK would do) */
    fun setLabel(text: String) { if (name.text != text) { name.text = text; contentDescription = text } }

    private fun paint(focused: Boolean) {
        glass.focused = focused
        val ink = if (focused) Color.BLACK else Color.WHITE
        image.setColorFilter(ink)
        name.setTextColor(ink)
        name.visibility = if (focused) View.VISIBLE else View.GONE
        animate().scaleX(if (focused) 1.04f else 1f).scaleY(if (focused) 1.04f else 1f)
            .setInterpolator(PathInterpolator(0.25f, 0.1f, 0.25f, 1f)).setDuration(220L).start()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** The Live TV look on the TV's Lumen player (a phone or tablet keeps its own) */
        fun wanted(context: Context): Boolean = BuildConfig.APP_NAME == "Lumen" &&
            (context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION

        /** Swaps the layout's square buttons [ids] for glass pills, in their places, keeping ids, names and what's shown */
        fun swapAll(root: View, ids: List<Int>) {
            for (id in ids) {
                val old = root.findViewById<View>(id) as? ImageButton ?: continue
                val parent = old.parent as? ViewGroup ?: continue
                val at = parent.indexOfChild(old)
                val pill = GlassPill(old.context, old.drawable, old.contentDescription?.toString().orEmpty())
                pill.id = id
                pill.visibility = old.visibility
                val h = (40 * old.resources.displayMetrics.density).toInt()
                val gap = (10 * old.resources.displayMetrics.density).toInt()
                val lp: ViewGroup.LayoutParams = when (val o = old.layoutParams) {
                    is FrameLayout.LayoutParams -> FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply {
                        gravity = o.gravity; leftMargin = o.leftMargin; topMargin = o.topMargin; marginStart = o.marginStart
                    }
                    else -> LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h).apply { marginEnd = gap }
                }
                parent.removeViewAt(at)
                parent.addView(pill, at, lp)
                // (the chosen one swells a little past its row: the rows round it mustn't cut its edges off)
                var up: ViewGroup? = parent
                while (up != null && up.id != R.id.controls) {
                    up.clipChildren = false
                    up.clipToPadding = false
                    up = up.parent as? ViewGroup
                }
                // (the rows slide their buttons along as one opens out)
                if (parent is LinearLayout && parent.layoutTransition == null) {
                    parent.layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING); setDuration(220L) }
                }
            }
        }
    }
}

/**
 * Lumen's glass for a button over the picture, as Live TV's (see GlassRim in LiveGuideModels): a faint white fill with a
 * fine rim that's brightest at the top edge and fades down (a flat outline looked solid all round), soft white and no rim
 * while the remote's on it. A full pill (a circle when it's as wide as it is tall).
 */
class GlassBg(private val density: Float, focusedNow: Boolean = false) : Drawable() {
    var focused = focusedNow
        set(value) { if (field != value) { field = value; invalidateSelf() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val box = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        rim.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), Color.argb(56, 255, 255, 255), Color.argb(13, 255, 255, 255), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = minOf(b.width(), b.height()) / 2f
        fill.color = if (focused) Color.rgb(0xE8, 0xE8, 0xE8) else Color.argb(31, 255, 255, 255)
        box.set(b)
        canvas.drawRoundRect(box, r, r, fill)
        if (!focused) {
            val half = rim.strokeWidth / 2f
            box.inset(half, half)
            canvas.drawRoundRect(box, r - half, r - half, rim)
        }
    }

    override fun setAlpha(alpha: Int) { fill.alpha = alpha; rim.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        /** The same glass for a view that takes the remote by Android's own focus (Skip intro) */
        fun states(density: Float): StateListDrawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GlassBg(density, true))
            addState(intArrayOf(), GlassBg(density, false))
        }
    }
}
