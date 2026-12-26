package com.notdxbi.dxbi.tv

import android.content.Context
import android.content.Intent
import android.widget.FrameLayout
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.media3.common.util.UnstableApi
import com.notdxbi.dxbi.tv.lumenphone.LoadingHandoff
import com.notdxbi.dxbi.tv.lumenphone.PhoneExtras
import com.notdxbi.dxbi.tv.lumenphone.LumenPhoneApp
import com.notdxbi.dxbi.tv.lumenphone.LumenPhoneTheme
import com.notdxbi.dxbi.tv.lumenphone.PlayerLoading
import com.notdxbi.dxbi.tv.phone.Engine
import com.notdxbi.dxbi.tv.phone.StreamOption
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lumen 3 for phones and the Pixel Fold, joined to the shared code under it (tv/src/main, tv/src/shared): Lumen 2's phone
 * screens (LumenPhoneApp) over Lumen 3's engine, which answers what Stremio's page used to, and where a stream goes when
 * it's played. The player is the shared one with the phone's part added (PhonePlayer: touch controls, gestures, small
 * window, lock screen); Chromecast, downloads and other-app playing are Lumen 2's own. (The TV's twin is
 * tv/src/lumen/java/.../Phone.kt; the iPhone's is ios/Lumen/Engine/Page.swift.)
 */
object Phone {

    // What a link (lumen://…) asked for, for the screens to open (MainActivity sets them)
    val pendingTitle = MutableStateFlow<Title?>(null)
    val pendingSports = MutableStateFlow<String?>(null)
    @Volatile var pendingSportsTeam: lumos.iptv.SavedSportsTeam? = null
    val pendingSearch = MutableStateFlow<String?>(null)
    /** lumen://listen is for a TV box whose TV listens for it (see TvMic); a phone has its own microphone */
    val pendingListen = MutableStateFlow(false)
    @Volatile var pendingTitlePlay = false
    @Volatile var pendingVideoId: String? = null

    /**
     * Where the next stream goes (the screens choose before asking the engine to play): Lumen's player, another app,
     * a Chromecast, or a download. Back to [Target.Player] once used.
     */
    enum class Target { Player, External, Cast, Download }

    @Volatile
    var nextTarget = Target.Player

    /** Where [Stremio.play] sends a stream: [target] when it's chosen, else a connected Chromecast or the other app they play in */
    fun route(context: Context, option: StreamOption, target: Target, otherApp: Boolean) {
        nextTarget = when {
            target != Target.Player -> target
            !option.torrent && Cast.connected(context) -> Target.Cast
            otherApp -> Target.External
            else -> target
        }
    }

    /** One engine for the app's whole life (Android can remake the screen while a film plays) */
    private var engine: Engine? = null
    private var external: ActivityResultLauncher<Intent>? = null

    fun attach(activity: MainActivity, root: FrameLayout, @Suppress("UNUSED_PARAMETER") js: (String) -> Unit) {
        // Another app playing a stream (VLC, mpv, MX Player…): it says where it got to when it closes
        com.notdxbi.dxbi.tv.lumenphone.PhoneAppContext.set(activity)
        external = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { ExternalPlayer.finished(it.data) }
        val engine = engineFor(activity)
        engine.watchScreen(activity)
        FreezeReports.start(activity, engine)
        engine.onPlay = { json -> if (!play(activity, json)) activity.play(json) }
        val screens = ComposeView(activity).apply { setContent { LumenPhoneApp(engine) } }
        activity.window.setBackgroundDrawable(null)
        root.addView(screens, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** The app's one engine (made here if the screens haven't made it yet) */
    fun engineFor(context: Context): Engine = engine ?: synchronized(this) {
        engine ?: Engine(context.applicationContext).also { e ->
            // (cast, related titles, descriptions, anime seasons, airing and Christmas: as the iPhone's Extras.swift answers them)
            PhoneExtras.init(context.applicationContext.cacheDir)
            com.notdxbi.dxbi.tv.lumen.Tmdb.init(context.applicationContext.cacheDir)
            e.extras = PhoneExtras::answer
            engine = e
        }
    }

    /** A phone is worked by touch: the player's own keys stay its own */
    fun ownsKeys() = false

    fun progress(positionMs: Long, durationMs: Long, paused: Boolean = false) { engine?.progress(positionMs, durationMs, paused) }

    fun closed(positionMs: Long, durationMs: Long) { engine?.closed(positionMs, durationMs) }

    /** A stream from the engine, when it isn't for the player: true when it's been dealt with */
    private fun play(activity: MainActivity, json: String): Boolean {
        val target = nextTarget.also { nextTarget = Target.Player }
        when (target) {
            Target.Player -> return false
            Target.External -> external?.let { ExternalPlayer.open(activity, json, it) } ?: return false
            Target.Cast -> Cast.play(activity, json)
            Target.Download -> {
                Downloads.add(activity, json)
                // nothing plays: the screens go back to where they were
                PlaybackBus.closed(0, 0, ended = false, error = null)
            }
        }
        return true
    }

    /** The picture's real width, as the player first showed it: the engine notes a stream that plays lower than its name said */
    fun realPicture(width: Int) {
        val engine = engine ?: return
        CoroutineScope(Dispatchers.Main).launch {
            runCatching { engine.call("dx", JSONObject().put("method", "phone.realPicture").put("args", JSONArray().put(width))) }
        }
    }

    /** The player's Streams list (as the TV's): {items: every stream, all: the ones worth listing}. Null when there's no answer */
    fun playerStreams(type: String, id: String, videoId: String, done: (JSONObject?) -> Unit) {
        val engine = engine ?: return done(null)
        CoroutineScope(Dispatchers.Main).launch {
            suspend fun dx(method: String, vararg args: Any?): Any? = try {
                engine.call("dx", JSONObject().put("method", method).put("args", JSONArray(args.toList())), 8_000)
            } catch (e: Exception) { null }
            fun path(resource: String, kind: String, key: String) =
                JSONObject().put("resource", resource).put("type", kind).put("id", key).put("extra", JSONArray())
            var found: JSONObject? = null
            var opened = false
            val began = System.currentTimeMillis()
            while (System.currentTimeMillis() - began < 14_000) {
                val c = dx("phone.streams") as? JSONObject
                if (c != null && c.optString("videoId") == videoId) {
                    if ((c.optJSONArray("items")?.length() ?: 0) > 0 && (c.optBoolean("settled") || System.currentTimeMillis() - began > 4_000)) { found = c; break }
                } else if (!opened) {
                    opened = true
                    val args = JSONObject().put("metaPath", path("meta", type, id)).put("streamPath", path("stream", type, videoId)).put("guessStream", false)
                    try { engine.call("load", JSONObject().put("field", "meta_details").put("model", "MetaDetails").put("args", args), 8_000) } catch (_: Exception) {}
                }
                delay(500)
            }
            val c = found ?: return@launch done(null)
            val groups = (dx("phone.alternatives", 0) as? JSONObject)?.optJSONArray("groups")
            var all = JSONArray()
            if (groups != null) for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                if (g.optString("title") == "All streams") all = g.optJSONArray("options") ?: all
            }
            done(JSONObject().put("items", c.optJSONArray("items")).put("all", all))
        }
    }

    /** A call from the player, for its answer (null when there isn't one) */
    fun pageCall(method: String, args: JSONArray, done: (Any?) -> Unit) {
        val engine = engine ?: return done(null)
        CoroutineScope(Dispatchers.Main).launch {
            done(try { engine.call("dx", JSONObject().put("method", method).put("args", args), 8_000) } catch (e: Exception) { null })
        }
    }

    /** A stream that can't be swapped in at once: once the player has closed, the engine plays it */
    fun playOther(index: Int, own: Boolean = false) {
        val engine = engine ?: return
        CoroutineScope(Dispatchers.Main).launch {
            delay(1300)
            val link = try {
                engine.call("dx", JSONObject().put("method", "phone.play").put("args", JSONArray().put(index).put(false).put(own)), 8_000) as? String
            } catch (e: Exception) { null } ?: return@launch
            try { engine.call("play", JSONObject().put("link", link), 8_000) } catch (_: Exception) {}
        }
    }

    @UnstableApi
    fun player(host: PlayerHost, stream: JSONObject): PlayerHooks? = PhonePlayer(host, stream)

    /** The loading screen carried on over the player (null when it wasn't started from one) */
    fun loading(activity: PlayerActivity, root: FrameLayout): LoadingCover? {
        val info = LoadingHandoff.take() ?: return null
        val view = ComposeView(activity)
        val cover = PlayerLoading(info, onClose = { activity.onBackPressedDispatcher.onBackPressed() }) { root.removeView(view) }
        view.setContent { LumenPhoneTheme { cover.Content() } }
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return cover
    }

    /** The TV's Back overlay over the paused picture: on a phone, Back leaves the player (as Lumen 2's phone app did) */
    @Suppress("UNUSED_PARAMETER")
    fun backCover(activity: PlayerActivity, root: FrameLayout, onResume: () -> Unit, onStart: () -> Unit, onOpen: (Title) -> Unit): BackCover? = null

    fun open(title: Title) { pendingTitle.value = title }

    fun install(activity: MainActivity, apk: File) = PhoneSupport.install(activity, apk)
}
