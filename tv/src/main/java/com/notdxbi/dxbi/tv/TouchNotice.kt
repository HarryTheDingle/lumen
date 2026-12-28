package com.notdxbi.dxbi.tv

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The TV app opened on a phone or tablet (lumen-tv.apk picked from a release by mistake): its screens are worked by a
 * remote and taps do nothing, so it looks frozen. Says so, and points to the phone and tablet app. Not shown on
 * anything that says it's a TV; "Use This One Anyway" is remembered, for a box that wrongly says it has a touchscreen.
 */
object TouchNotice {
    private const val PHONE_APK = "https://github.com/HarryTheDingle/lumen/releases/latest/download/lumen-phone.apk"

    private fun marks(context: Context) = context.getSharedPreferences("lumen3", Context.MODE_PRIVATE)

    fun wanted(context: Context): Boolean {
        if (BuildConfig.PHONE_UI || marks(context).getBoolean("touchAnyway", false)) return false
        val pm = context.packageManager
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
            !pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            ui?.currentModeType != Configuration.UI_MODE_TYPE_TELEVISION
    }

    fun view(activity: Activity): View {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        fun text(s: String, size: Float, colour: Int) = TextView(activity).apply {
            text = s
            textSize = size
            setTextColor(colour)
            gravity = Gravity.CENTER
        }

        fun button(label: String, main: Boolean, click: () -> Unit) = text(label, 17f, if (main) Color.BLACK else Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            fun pill(colour: Int) = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(colour) }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), pill(if (main) Color.WHITE else 0x40FFFFFF))
                addState(intArrayOf(), pill(if (main) 0xFFE6E6E6.toInt() else Color.TRANSPARENT))
            }
            setPadding(dp(28), dp(16), dp(28), dp(16))
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }

        fun LinearLayout.put(v: View, top: Int) = addView(v, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(top) })

        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            put(text("This is Lumen for TV", 28f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, 0)
            put(text("It needs a TV remote. Phones and tablets have their own version of Lumen.", 17f, 0xFFA0A0A0.toInt()), 12)
            val get = button("Get the Tablet and Phone Version", true) {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PHONE_APK))) }
                    .onFailure { Toast.makeText(activity, "No browser here to download it with", Toast.LENGTH_LONG).show() }
            }
            put(get, 32)
            put(button("Use This One Anyway", false) {
                marks(activity).edit().putBoolean("touchAnyway", true).apply()
                activity.recreate()
            }, 12)
            get.requestFocus()
        }
    }
}
