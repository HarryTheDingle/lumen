package com.notdxbi.dxbi.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Lumos TV: Lumen TV's own screens (Phone.attach puts them up), worked by the Lumos engine. Lumen TV's MainActivity
 * hosted Stremio's web page under them; Lumos has none, so this is only the screens' window. Streams play in
 * [PlayerActivity], which tells the engine where it got to (PlaybackBus).
 */
class MainActivity : AppCompatActivity() {

    private var lastBack = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // (the app's own log, kept for a problem report)
        LogKeeper.start(this)
        leaveLumen2Behind()
        // (the TV app on a phone or tablet: said, rather than screens that taps don't work)
        if (TouchNotice.wanted(this)) {
            setContentView(TouchNotice.view(this))
            return
        }
        if (BuildConfig.IMMERSIVE) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        LowSpace.relieve(this)

        val root = FrameLayout(this)
        root.setBackgroundColor(getColor(R.color.background))
        setContentView(root)
        Phone.attach(this, root) {}
        // (no accessibility tree built every frame when nothing reads it: a remote-button app had it on, on the Mi Box)
        QuietAccessibility.watch(root)
        // (a newer Lumos offered once a little after starting, when there is one)
        root.postDelayed({ if (!isFinishing) Updates.checkApp(this) }, 8000)

        // (the player's reports go to the engine whether or not this screen is still there: Android can close it while
        // a film plays on a TV short of memory, and its own listener went with it, so nothing watched was kept, not
        // even where it was closed)
        PlaybackBus.listener = AppPlayback
        // (a player closed while there was nowhere for it to go: where it got to, kept now)
        AppPlayback.onClosed()

        // (Lumen's screens handle Back first, with their own handlers; on Home, Back twice leaves)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val now = System.currentTimeMillis()
                if (now - lastBack < 2500) finish()
                else {
                    lastBack = now
                    Toast.makeText(this@MainActivity, "Press Back again to leave ${BuildConfig.APP_NAME}", Toast.LENGTH_SHORT).show()
                }
            }
        })

        handleDeepLink(intent)
        // (the home screen's Live Sports row, kept fresh while Lumen is closed)
        com.notdxbi.dxbi.tv.lumen.SportsRowJob.schedule(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "lumen") return
        val segments = data.pathSegments
        when (data.host) {
            "title" -> {
                val type = segments.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return
                val id = segments.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return
                val name = data.getQueryParameter("name")?.takeIf { it.isNotBlank() } ?: id
                val poster = data.getQueryParameter("poster")?.takeIf { it.isNotBlank() }
                val backdrop = data.getQueryParameter("backdrop")?.takeIf { it.isNotBlank() }
                // (a home screen's Play / Resume asks for play=1; its Watch Next row says which episode)
                Phone.pendingTitlePlay = data.getQueryParameter("play").let { it == "1" || it == "true" }
                Phone.pendingVideoId = data.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
                Phone.pendingTitle.value = com.notdxbi.dxbi.tv.phone.Title(
                    id = id,
                    type = type,
                    name = name,
                    poster = poster,
                    background = backdrop,
                )
            }
            "sports" -> {
                Phone.pendingSportsTeam = data.getQueryParameter("teamId")?.takeIf { it.isNotBlank() }?.let { id ->
                    lumos.iptv.SavedSportsTeam(
                        teamId = id,
                        sport = data.getQueryParameter("sport").orEmpty(),
                        league = data.getQueryParameter("league").orEmpty(),
                        leagueName = data.getQueryParameter("leagueName").orEmpty(),
                        name = data.getQueryParameter("teamName").orEmpty().ifBlank { id },
                    )
                }
                Phone.pendingSports.value = segments.firstOrNull()?.takeIf { it.isNotBlank() }.orEmpty()
            }
            "search" -> {
                val q = data.getQueryParameter("q")?.trim().orEmpty()
                Phone.pendingSearch.value = q
            }
            // (the TV remote's mic button, on a box whose TV listens for it: Search listens, or Ask AI when it's open)
            "listen" -> Phone.pendingListen.value = true
        }
    }

    /**
     * Once, the first time it starts: what Lumen 2 left behind when this installed over it. Its hidden Stremio page's
     * storage (often hundreds of MB, on TVs short of room), its caches, and its cached screens (another account's rows
     * and profiles, from Stremio). Nothing of this app's own is lost: it has nothing yet on the first start
     */
    private fun leaveLumen2Behind() {
        val marks = getSharedPreferences("lumen3", MODE_PRIVATE)
        if (marks.getBoolean("moved", false)) return
        runCatching {
            java.io.File(applicationInfo.dataDir, "app_webview").deleteRecursively()
            cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            getSharedPreferences("phone-cache", MODE_PRIVATE).edit().clear().commit()
        }
        marks.edit().putBoolean("moved", true).apply()
    }

    override fun onResume() {
        super.onResume()
        com.notdxbi.dxbi.tv.live.LumenHandoff.let { h ->
            if (h.playerOpened) {
                h.playerOpened = false
                h.backOffer.value = h.returnTo
                h.returnTo = null
            }
        }
        window.decorView.postDelayed({ getSharedPreferences("phone-cache", MODE_PRIVATE).edit().remove("x.playerUntil").apply() }, 4000)
        hideSystemBars()
        Updates.onResume(this)
    }

    // (OK held on the TV's own remote comes over HDMI as taps: made a hold again, see CecHold)
    private val cecHold by lazy { CecHold(applicationContext) { super.dispatchKeyEvent(it) } }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        CecHold.enabled = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        if (cecHold.handle(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return true
        return super.dispatchKeyEvent(event)
    }

    /** A stream for the player (from the engine) */
    fun play(json: String) {
        // (from a channel's "Watch in Lumen": start where it was asked, and offer the channel back when it closes)
        val handoff = com.notdxbi.dxbi.tv.live.LumenHandoff
        val json = handoff.startMsOnce?.let { at ->
            handoff.startMsOnce = null
            runCatching { org.json.JSONObject(json).put("startMs", at).toString() }.getOrDefault(json)
        } ?: json
        if (handoff.returnTo != null) handoff.playerOpened = true
        PlaybackBus.started(json)
        // (the TV may close this screen while the player has it: coming back mustn't ask who's watching again)
        getSharedPreferences("phone-cache", MODE_PRIVATE).edit().putLong("x.playerUntil", System.currentTimeMillis() + 12 * 3600_000L).apply()
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_STREAM, json))
    }

    /** Whether there's a screen to show yet (what the intro waits for): Lumen's screens are up at once */
    fun pageReady(answer: (Boolean) -> Unit) = answer(true)

    /** (Lumen TV ran scripts in its page; there's no page) */
    fun js(code: String) {}

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            if (BuildConfig.PHONE_UI) {
                // A phone keeps its clock and battery showing, as the iPhone app does: white over the page, which draws under them
                show(WindowInsetsCompat.Type.systemBars())
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                return@apply
            }
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        HeldPlayer.trim(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) HeadStart.clear()
    }

    /** The player's reports, to the engine (Phone): for the whole app, not this screen (see onCreate) */
    object AppPlayback : PlaybackBus.Listener {
        override fun onProgress(positionMs: Long, durationMs: Long, paused: Boolean) {
            // (a past race keeps its place in Sports, not in Continue Watching)
            if (!com.notdxbi.dxbi.tv.live.RaceReplays.progress(positionMs, durationMs, paused)) Phone.progress(positionMs, durationMs, paused)
        }
        override fun onClosed() {
            val close = PlaybackBus.takePendingClose()?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: return
            val error = if (close.isNull("error")) null else close.optString("error")
            if (com.notdxbi.dxbi.tv.live.RaceReplays.closed(close.optString("videoId"), close.optLong("timeMs"), close.optLong("durationMs"), error)) return
            Phone.closed(close.optLong("timeMs"), close.optLong("durationMs"))
        }
    }
}
