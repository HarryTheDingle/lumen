package com.notdxbi.dxbi.tv

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import org.json.JSONObject

/**
 * The native player: plays the stream Stremio picked (MKV, HEVC, HDR and surround sound included,
 * as far as the TV's hardware can), with the addons' subtitles. Reports its position back so the
 * watch progress is kept.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var playerView: PlayerView
    private lateinit var controls: Controls
    private lateinit var zoom: PictureZoom
    /** The phone app's part of the player (its touch controls, gestures, small window, lock screen, downloads); none on the TV */
    private var extras: PlayerHooks? = null
    // (both go with the player when it's kept after Back: HeldPlayer)
    private var sound = SoundMode()
    private var subtitleDelay = SubtitleDelay()
    private val subtitleDelayMs get() = subtitleDelay.ms
    /** The screen's own listeners on the player, taken off it when it's kept */
    private val exoAnalytics = mutableListOf<androidx.media3.exoplayer.analytics.AnalyticsListener>()
    private val exoListeners = mutableListOf<Player.Listener>()
    /** This player was kept from before (Back, then Play again on the same stream) */
    private var reused = false
    private val refreshSubtitles = Runnable { player?.let { it.seekTo(it.currentPosition) } }
    // Up next: what's after this episode, how long the card counts down (0: never), the card's state
    private var nextTitle = ""
    private var nextId = ""
    private var nextArt = ""
    private var upNextSeconds = 0
    private var upNextLeft = 0
    private var upNextDismissed = false
    private lateinit var upNextCard: View
    private val upNextCount = object : Runnable {
        override fun run() {
            val exo = player ?: return
            if (upNextCard.visibility != View.VISIBLE) return
            if (exo.isPlaying) upNextLeft--
            findViewById<TextView>(R.id.up_next_count).text = upNextLeft.coerceAtLeast(0).toString()
            if (upNextLeft <= 0) finishWith(next = true) else handler.postDelayed(this, 1000)
        }
    }

    // (on the app's context, and the sound and delay its own: the player can outlive this screen, see HeldPlayer)
    private class Renderers(context: android.content.Context, private val sound: SoundMode, private val delay: SubtitleDelay) : DefaultRenderersFactory(context) {
        override fun buildTextRenderers(context: android.content.Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {
            val own = ArrayList<Renderer>()
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, own)
            own.mapTo(out) { DelayedText(it) { delay.ms * 1000 } }
        }

        override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
            LipSync.load(context)
            // HDMI passthrough is on by default for known-good devices (Google TV Streamer, Sony, Mi Box) and off
            // by default on new/unknown devices, with a per-device override in Settings → Player.
            val builder = if (passthroughEnabled(context)) {
                DefaultAudioSink.Builder(context)
            } else {
                @Suppress("DEPRECATION")
                DefaultAudioSink.Builder().setAudioCapabilities(androidx.media3.exoplayer.audio.AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
            }
            return builder
                .setEnableFloatOutput(false) // (Dialogue boost works on 16-bit sound)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(sound))
                .build()
                .let { LipSyncSink(it) }
        }
    }

    private val phone get() = (getSystemService(UI_MODE_SERVICE) as android.app.UiModeManager).currentModeType != Configuration.UI_MODE_TYPE_TELEVISION &&
        !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    /**
     * Lumen's player: white controls, the loading screen carried on, each show's sound and subtitles remembered,
     * a stream that is only a short error clip passed over. Lumen TV and Lumen for phones both; dx.bi's apps keep theirs.
     */
    private val lumenLook get() = Phone.ownsKeys() || BuildConfig.APP_NAME == "Lumen"
    private lateinit var clock: TextView
    private var showClock = true
    private lateinit var seekFlash: TextView
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var pictureReported = false
    private var lastError: String? = null
    /** The subtitles to start with have been chosen (the file's own, when it has them in the language) */
    private var subtitlesChosen = false
    // Lumen: its seeking (pause, choose, OK), and each show's sound and subtitles remembered
    private var scrubber: Scrubber? = null
    private var tracks: TrackMemory? = null
    private var audioChecked = false
    /** The language the title was made in ("English", "Korean"; null: not known): an English one's other-language dubs aren't offered */
    var filmLanguage: String? = null
        private set

    /**
     * The track to start on when the one chosen is a commentary (or isn't English while the file has English): the English
     * track that isn't a commentary, the file's own default first, then the most channels. Null when the one playing is fine.
     */
    private fun plainAudio(tracks: Tracks): Pair<Tracks.Group, Int>? {
        val all = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        fun english(f: androidx.media3.common.Format) = f.language?.let { l -> runCatching { java.util.Locale(l.substringBefore('-')).isO3Language }.getOrDefault(l).lowercase() } == "eng"
        val playing = all.firstOrNull { (g, i) -> g.isTrackSelected(i) } ?: return null
        val pf = playing.first.getTrackFormat(playing.second)
        // (a track named as a dub (Avatar: Fire and Ash started on "DUB", in Russian, its language not said) isn't the film's own sound
        // while there's another that is: the English, else one that isn't a dub)
        val own = all.filter { (g, i) -> g.getTrackFormat(i).let { !isDub(it) && !isCommentary(it) && (english(it) || it.language == null || it.language == "und") } }
        if (isDub(pf) && own.isNotEmpty()) {
            return own.maxWithOrNull(compareBy({ (g, i) -> if (english(g.getTrackFormat(i))) 1 else 0 }, { (g, i) -> g.getTrackFormat(i).selectionFlags and C.SELECTION_FLAG_DEFAULT }, { (g, i) -> g.getTrackFormat(i).channelCount }))
        }
        val fine = !isCommentary(pf) && (english(pf) || pf.language == null || pf.language == "und" || all.none { (g, i) -> english(g.getTrackFormat(i)) && !isCommentary(g.getTrackFormat(i)) })
        if (fine) return null
        return all.filter { (g, i) -> g.getTrackFormat(i).let { english(it) && !isCommentary(it) } }
            .maxWithOrNull(compareBy({ (g, i) -> g.getTrackFormat(i).selectionFlags and C.SELECTION_FLAG_DEFAULT }, { (g, i) -> g.getTrackFormat(i).channelCount }))
            ?: all.filter { (g, i) -> !isCommentary(g.getTrackFormat(i)) }.firstOrNull()?.takeIf { playing.first.getTrackFormat(playing.second).let(::isCommentary) }
    }
    /** How fast the stream came, as the player measured it while loading (bits a second) */
    private var measuredBps = 0L
    /** Each load's speed (Mbit/s) while it played: a high one goes to the network's memory as it closes, as on iOS */
    private val speedReadings = ArrayList<Double>()
    // How it went once playing, for the log and the network's memory: stalls (buffering not after a seek), dropped frames
    private var playingFrom = 0L
    private var stalls = 0
    private var stallStarted = 0L
    private var stallsReported = 0
    private var lastSeekAt = 0L
    private var dropped = 0
    /** The TV's display mode was looked at for this video's frame rate (once a stream) */
    private var rateMatched = false
    /** The frame rate the file itself says (an MKV's, which ExoPlayer leaves out), and the meter for one that doesn't say */
    private var videoRate = VideoRate()
    private var rateMeter: RateMeter? = null
    private var clipChecked = false
    // Lumen's Streams list: the sources a swap changes headers on, the subtitles to keep, which stream plays, and
    // where a stream chosen from the list goes back to if it won't play
    private var onlineSource: OkHttpDataSource.Factory? = null
    private var subtitleItems: List<MediaItem.SubtitleConfiguration> = emptyList()
    private var currentUrl = ""
    /** What this player is playing, for HeldPlayer; and subtitles it had hidden when it was kept */
    private var heldVideo = ""
    private var heldHidden = false
    private var playKey = ""
    private var playIndex = -1
    private var videoRoute: List<String> = emptyList()
    private class Return(val url: String, val headers: Map<String, String>, val key: String, val index: Int)
    private var returnTo: Return? = null
    private var currentHeaders: Map<String, String> = emptyMap()
    private var switchingAway = false
    private var lastText: List<String?> = emptyList()

    private val reportProgress = object : Runnable {
        override fun run() {
            report()
            handler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }
    private val hideFlash = Runnable { seekFlash.visibility = View.GONE }

    // Skip intro / recap / credits: the episode's times (seconds; end -1 = to the end), whether dx.bi
    // skips by itself ("intro": intros and recaps, "all": credits too), and which were skipped already
    private class Segment(val type: String, val start: Double, val end: Double)
    private var segments: List<Segment> = emptyList()
    private var autoSkip = "off"
    private val autoSkipped = mutableSetOf<Segment>()
    // skipped, put away with Back, or let run out its time: never offered again (a seek that landed a little short of the
    // end, or going back into it, brought the button back after the intro)
    private val handled = mutableSetOf<Segment>()
    private var showing: Segment? = null
    private var showingSince = 0L
    private lateinit var skipButton: TextView
    /** The connection slowed: a lighter stream offered (see [offerLighter]) */
    private lateinit var lighterButton: TextView
    private var lighterAlt: StreamAlt? = null
    /** When each real stall ended lately, and when a lighter stream was last offered */
    private val recentStalls = ArrayList<Long>()
    private var lighterOfferedAt = 0L
    private val hideLighterSoon = Runnable { hideLighter() }
    private val updateClock = object : Runnable {
        override fun run() {
            val exo = player
            if (exo != null) {
                val format = android.text.format.DateFormat.getTimeFormat(this@PlayerActivity)
                val left = if (exo.duration > 0) ((exo.duration - exo.currentPosition) / exo.playbackParameters.speed).toLong() else 0L
                val now = System.currentTimeMillis()
                clock.text = format.format(now) + if (left > 0) " · Ends at ${format.format(now + left)}" else ""
            }
            handler.postDelayed(this, 1000)
        }
    }
    /** How fast the film's really coming in, and a fresh connection when it slows (LineWatch) */
    private var watch = LineWatch()
    /** What its tracks say they need, bits a second (0: they don't say) */
    @Volatile private var tracksBps = 0L
    private val watchLine = object : Runnable {
        override fun run() {
            player?.let { tracksBps = it.videoFormat?.bitrate?.takeIf { b -> b > 0 }?.let { b -> b + (it.audioFormat?.bitrate ?: 0).coerceAtLeast(0).toLong() } ?: 0L }
            player?.let { if (it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_BUFFERING) watch.tick(it.totalBufferedDuration, it.duration, it.playbackState == Player.STATE_BUFFERING) }
            handler.postDelayed(this, 1000)
        }
    }
    private val checkSkip = object : Runnable {
        override fun run() {
            updateSkip()
            updateUpNext()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A phone plays sideways (either way round), as the iPhone's player does; a tablet or an opened Fold turns
        // freely, as the iPad's; TVs stay landscape
        if (phone) requestedOrientation =
            if (resources.configuration.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        // (Lumen for phones keeps the screen on only while a video plays: its player view says so, see PhonePlayer)
        if (!(lumenLook && !Phone.ownsKeys())) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.player_view)
        clock = findViewById(R.id.clock)
        seekFlash = findViewById(R.id.seek_flash)
        skipButton = findViewById(R.id.skip_button)
        skipButton.background = GlassBg.states(resources.displayMetrics.density)
        skipButton.setOnClickListener { doSkip() }
        lighterButton = findViewById(R.id.lighter_button)
        lighterButton.background = GlassBg.states(resources.displayMetrics.density)
        lighterButton.setOnClickListener { takeLighter() }

        val stream = JSONObject(intent.getStringExtra(EXTRA_STREAM) ?: "{}")
        filmLanguage = stream.optString("language").ifEmpty { null }
        extras = Phone.player(host, stream)
        segments = stream.optJSONArray("skips")?.let { list ->
            (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                val type = o.optString("type")
                if (type !in setOf("intro", "recap", "credits")) return@mapNotNull null
                Segment(type, o.optDouble("start", 0.0), if (o.isNull("end")) -1.0 else o.optDouble("end", -1.0))
            }
        } ?: emptyList()
        autoSkip = stream.optString("autoSkip", "off")
        showClock = stream.optBoolean("clock", true)
        findViewById<TextView>(R.id.title).text = stream.optString("title")
        findViewById<TextView>(R.id.subtitle).apply {
            text = stream.optString("subtitle")
            visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

        stream.optJSONObject("subtitleStyle")?.let { styleSubtitles(it) }

        val url = stream.optString("url")
        currentUrl = url
        // (the player's address says which stream, and which video of which title)
        val route = stream.optString("hash").substringBefore("?").split("/")
        playKey = StreamAlt.keyOf(stream.optString("hash"))
        if (route.size > 7 && route[1] == "player") videoRoute = listOf(route[5], route[6], route[7]).map { runCatching { Uri.decode(it) }.getOrDefault(it) }
        if (lumenLook) currentHeaders = stream.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { k -> h.optString(k) } } ?: emptyMap()
        if (url.isEmpty()) {
            finishWith(error = "no stream address")
            return
        }

        // Addons can ask for headers on their links (Stremio's proxyHeaders)
        val headers = mutableMapOf<String, String>()
        stream.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
        // (what was read ahead on the title's page is used from here on; whatever's still being read stops)
        HeadStart.stop()
        val http = PlayerHttp.client
        // (an addon's own User-Agent replaces ours: Media3 would send both)
        val ownAgent = headers.keys.any { it.equals("User-Agent", ignoreCase = true) }
        // A player kept after Back on this same stream: taken back, with all it had downloaded (HeldPlayer)
        val held = if (lumenLook) HeldPlayer.take(url, stream.optString("videoId"), playKey) else HeldPlayer.release().let { null }
        held?.let { watch = it.watch }
        val online = OkHttpDataSource.Factory(watch.calls(http))
            .setUserAgent(if (ownAgent) null else "dxbi-tv/${BuildConfigVersion.name(this)}")
            .setDefaultRequestProperties(headers)
        onlineSource = online

        // The TV's own decoders first, falling back to software ones when a format isn't supported
        if (held != null) {
            sound = held.sound
            subtitleDelay = held.delay
            videoRate = held.rate
            reused = true
            // (its address from before: what it's playing)
            currentUrl = held.url
            heldHidden = held.subtitlesHidden
        }
        heldVideo = stream.optString("videoId")
        val renderers = Renderers(applicationContext, sound, subtitleDelay)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        // After running dry it carries on once 15 seconds are in hand (5 when the connection is clearly
        // quicker than the stream needs: more than 3 times its bitrate); starting out stays quick
        val bandwidth = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(this)
        // (the picture comes once 1.5 s of it is in hand, not Media3's 2.5: a 4K remux over Wi-Fi took a second more to
        // show its first picture for nothing, the line filling far faster than it plays; the rest are Media3's own)
        val allocator = androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
        // (less loaded ahead on a box with little memory: SmallBox)
        val target = if (SmallBox.isSmall(this)) SmallBox.videoBytes(this) else androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES
        val full = if (target > 0) target else androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE + androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE
        val loadControl = object : androidx.media3.exoplayer.DefaultLoadControl(
            allocator,
            // (on a small box its memory is the limit, not Media3's 50 seconds: a 19 Mbps film fits 65 of them)
            if (SmallBox.isSmall(this)) SmallBox.AHEAD_MS else DEFAULT_MIN_BUFFER_MS, if (SmallBox.isSmall(this)) SmallBox.AHEAD_MS else DEFAULT_MAX_BUFFER_MS, 1500, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            target, DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS, DEFAULT_BACK_BUFFER_DURATION_MS, DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME,
        ) {
            // (this one, with its Parameters: Media3 1.5 no longer asks the older one, so the 15 seconds never were)
            override fun shouldStartPlayback(parameters: androidx.media3.exoplayer.LoadControl.Parameters): Boolean {
                if (!super.shouldStartPlayback(parameters)) return false
                if (!parameters.rebuffering) return true
                // (full: nothing more is loaded, so 15 seconds of a very big film would never come)
                if (allocator.totalBytesAllocated >= full) return true
                // (the whole file's own bitrate: an MKV doesn't say its video's, and its sound's alone made every line look
                // quick, so it set off with 5 seconds in hand and ran dry again 3 seconds later)
                val fast = if (watch.needMbps > 0) watch.mbps() > watch.needMbps * 3 else {
                    // (its tracks' own, kept by watchLine: this is the player's thread, which may not ask the player)
                    val need = tracksBps
                    need > 0 && bandwidth.bitrateEstimate > need * 3
                }
                return fast || parameters.bufferedDurationUs >= 15_000_000L * parameters.playbackSpeed
            }
        }
        val exo = held?.exo ?: ExoPlayer.Builder(applicationContext, renderers)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidth)
            .setMediaSourceFactory(DefaultMediaSourceFactory(watch.over(online).let { extras?.dataSource(it) ?: it }.let { HeadStart.over(it) }, RateExtractors(videoRate)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SEEK_STEP_MS)
            .setSeekForwardIncrementMs(SEEK_STEP_MS)
            .build()
        player = exo
        playerView.player = exo
        val lumen = lumenLook
        // (the remote's own parts: seeking by its keys, subtitles that always start off and in English only)
        val remote = Phone.ownsKeys()
        // (Lumen: white, as Apple TV's player)
        val accent = if (lumen) Color.WHITE else try { Color.parseColor(stream.optString("accent")) } catch (_: Exception) { Color.parseColor("#E50914") }
        zoom = PictureZoom(playerView)
        val next = stream.optJSONObject("next")
        nextTitle = next?.optString("title").orEmpty()
        nextId = next?.optString("id").orEmpty()
        nextArt = next?.optString("thumbnail").orEmpty()
        // (Lumen for phones has no Up next card, as the iPad's: its Next button is how the next episode starts)
        upNextSeconds = if (next == null || (lumenLook && !Phone.ownsKeys())) 0 else stream.optString("upNext", "10").toIntOrNull() ?: 0
        upNextCard = findViewById(R.id.up_next)
        controls = extras?.controls(exo, sound, zoom, accent, next != null, showClock)
            ?: PlayerControls(this, playerView, exo, sound, zoom, ::shiftSubtitles, accent, clock.takeIf { showClock }, next != null, ::seek) { go -> finishWith(next = go) }
        extras?.started(exo, controls)
        if (heldHidden) setSubtitlesHidden(true)
        if (lumen) {
            // the spinner in white, and the title's picture behind it until the video's first picture
            playerView.findViewById<android.widget.ProgressBar>(androidx.media3.ui.R.id.exo_buffering)
                ?.indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            val root = findViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0) as? android.widget.FrameLayout
            // (the loading screen carried on, when it started this; else the title's picture and a spinner)
            loading = root?.let { Phone.loading(this, it) }
            if (loading == null) cover(stream.optString("background"))
            // (over the app's own loading screen, at once: the same screen carries on, nothing slides)
            else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
            // seeking with pictures from the lightest stream of this video (the page's previewSource)
            val preview = stream.optJSONObject("preview")
            val previewUrl = preview?.optString("url")?.takeIf { it.startsWith("http") }
            val previewHeaders = mutableMapOf<String, String>()
            preview?.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> previewHeaders[k] = h.optString(k) } }
            // (no lighter stream of the version playing: the time alone, no pictures, rather than another cut's)
            val noPictures = preview?.optBoolean("none") == true
            android.util.Log.i("dxbi-player", "seek pictures from ${if (noPictures) "nowhere (no lighter stream of this version)" else if (previewUrl != null) "the lightest stream" else "the stream playing"}")
            // (a phone's seek bar shows its pictures itself, from the same lightest stream: see PhonePlayer)
            if (remote) scrubber = Scrubber(this, exo, findViewById(R.id.seek_line), previewUrl ?: url, if (previewUrl != null) previewHeaders else headers, wentBack = { from, to -> replaySubtitles(from, to) }, picturesWanted = !noPictures, ownUrl = if (previewUrl != null) url else null, ownHeaders = headers) { controls }
            tracks = TrackMemory(this, exo, stream.optString("videoId").substringBefore(':'))
        }
        // how fast the stream comes, for the network's memory
        exo.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            init { exoAnalytics += this }
            override fun onBandwidthEstimate(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
                if (totalBytesLoaded > 4_000_000) measuredBps = bitrateEstimate
                if (totalLoadTimeMs >= 250 && totalBytesLoaded >= 1_000_000 && speedReadings.size < 400)
                    speedReadings += totalBytesLoaded * 8.0 / totalLoadTimeMs / 1000.0
            }
            override fun onVideoInputFormatChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                matchFrameRate(format)
            }
            override fun onPositionDiscontinuity(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    lastSeekAt = android.os.SystemClock.elapsedRealtime()
                    watch.restart()
                }
            }
            // Once playing: each stall and its length, and frames the TV couldn't show in time (adb logcat -s lumen-play)
            override fun onPlaybackStateChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, state: Int) {
                if (playingFrom == 0L) return
                val now = android.os.SystemClock.elapsedRealtime()
                // (what came in while it waited, for a film: Media3's estimate is no more than the film's own rate once the
                // buffer's been full, and as a stall's reading it held every pick down for three days)
                val line = if (watch.needMbps > 0) watch.mbps() else bandwidth.bitrateEstimate / 1e6
                if (state == Player.STATE_BUFFERING && stallStarted == 0L) {
                    stallStarted = now
                    val afterSeek = now - lastSeekAt < 4000
                    if (!afterSeek) {
                        stalls++
                        // (Resume chooses again, rather than going straight back to one that stops)
                        PlayedLinks.forget(this@PlayerActivity, heldVideo)
                    }
                    android.util.Log.i("lumen-play", "${if (afterSeek) "loading after a seek" else "STALL $stalls"} at ${exo.currentPosition / 1000} s, ${exo.totalBufferedDuration} ms in hand, line %.1f Mbps, stream %.1f Mbps".format(line, streamMbps(exo)))
                } else if (state == Player.STATE_READY && stallStarted > 0L) {
                    val took = now - stallStarted
                    val afterSeek = stallStarted - lastSeekAt < 4000
                    stallStarted = 0L
                    android.util.Log.i("lumen-play", "${if (afterSeek) "seek" else "stall"} over after $took ms, line %.1f Mbps".format(line))
                    // (a real stall, not a blink: what the line really gave goes to the network's memory, so the next pick fits it)
                    // (not when it was that film's server, holding each connection back: picks were held down for three days)
                    if (!afterSeek && took >= 1500 && stallsReported < 3 && line > 0 && !watch.several) {
                        stallsReported++
                        Phone.pageCall("phone.lighter", org.json.JSONArray().put(line).put(streamMbps(exo))) {}
                    }
                    // (two real stalls in three minutes, or one long one: the connection's slowed, a lighter stream is offered)
                    if (!afterSeek && took >= 1500) {
                        recentStalls += now
                        recentStalls.removeAll { now - it > 180_000 }
                        if (recentStalls.size >= 2 || took >= 6000) offerLighter(line, streamMbps(exo))
                    }
                }
            }
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                dropped += droppedFrames
                if (playingFrom > 0L) android.util.Log.i("lumen-play", "dropped $droppedFrames frames in $elapsedMs ms at ${exo.currentPosition / 1000} s ($dropped in all)")
            }
            override fun onRenderedFirstFrame(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                if (playingFrom == 0L) playingFrom = android.os.SystemClock.elapsedRealtime()
            }
        })
        // (a kept player carries on: it's playing already, and its video's format came before)
        if (reused) { playingFrom = android.os.SystemClock.elapsedRealtime(); exo.videoFormat?.let(::matchFrameRate) }
        fitControls()
        findViewById<View>(R.id.up_next_play).setOnClickListener { finishWith(next = true) }
        findViewById<View>(R.id.up_next_cancel).setOnClickListener {
            upNextDismissed = true
            hideUpNext()
        }

        // Subtitles start in Stremio's subtitle language (Settings → Player) when dx.bi's "Subtitles when
        // a video starts" is on: the page sends that language, and marks the subtitle file to start
        // with. Off (dx.bi's default, like Netflix): pick one from the subtitles button.
        // Files with several audio tracks (dual-audio releases) start in Stremio's audio language
        // (Settings → Player), when they have it
        val audioLanguage = stream.optString("audioLanguage").ifEmpty { null }
        // (Lumen: subtitles always start off, even a track the file marks to show; English only, in the
        // subtitles menu)
        // (Lumen for phones starts them as the iPad does: in the language the page sends, unless this show was last
        // watched with them off)
        // (Lumos: Settings → Subtitles when a video starts → On, in English starts them on a TV too)
        val startOff = (remote && !stream.optBoolean("subtitlesOn")) || tracks?.subtitlesOff == true
        val subtitleLanguage = if (startOff) null else stream.optString("subtitleLanguage").ifEmpty { null }
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, startOff)
            .setPreferredTextLanguage(subtitleLanguage)
            .setSelectUndeterminedTextLanguage(false)
            .apply { if (audioLanguage != null) setPreferredAudioLanguage(audioLanguage) }
            .build()

        val subtitles = mutableListOf<MediaItem.SubtitleConfiguration>()
        val sideloaded = mutableSetOf<String>()
        stream.optJSONArray("subtitles")?.let { list ->
            for (i in 0 until list.length()) {
                val s = list.optJSONObject(i) ?: continue
                val subUrl = s.optString("url").takeIf { it.isNotEmpty() } ?: continue
                if (remote && !isEnglish(s.optString("lang"))) continue
                val id = extras?.subtitleId(s.optString("source", "addon"), i) ?: "sub-${s.optString("source", "addon")}-$i"
                sideloaded += id
                subtitles += MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                    .setId(id)
                    .setMimeType(subtitleMime(subUrl))
                    .setLanguage(s.optString("lang").ifEmpty { null })
                    .setLabel(s.optString("label").ifEmpty { s.optString("lang") })
                    .setSelectionFlags(if (s.optBoolean("start") && !remote && tracks?.subtitlesOff != true) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            }
        }

        subtitleItems = subtitles
        // (each step to the first picture in the log, timed from here: adb logcat -s lumen-play)
        val openedAt = android.os.SystemClock.elapsedRealtime()
        var firstShown = false
        fun step(what: String) { if (!firstShown) android.util.Log.i("lumen-play", "player +${android.os.SystemClock.elapsedRealtime() - openedAt} ms $what") }
        step("open, from ${stream.optLong("startMs", 0L) / 1000} s")
        exo.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            init { exoAnalytics += this }
            override fun onLoadCompleted(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, load: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData) {
                step("read ${load.dataSpec.position / 1_000_000} MB +${load.bytesLoaded / 1000} kB in ${load.loadDurationMs} ms (type ${data.dataType})")
            }
            override fun onLoadCanceled(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, load: androidx.media3.exoplayer.source.LoadEventInfo, data: androidx.media3.exoplayer.source.MediaLoadData) {
                step("read cancelled at ${load.dataSpec.position / 1_000_000} MB after ${load.bytesLoaded / 1000} kB, ${load.loadDurationMs} ms")
            }
            override fun onVideoDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                step("video decoder $decoderName ($initializationDurationMs ms)")
            }
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                step("audio decoder $decoderName ($initializationDurationMs ms)")
            }
            override fun onPlaybackStateChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, state: Int) {
                step("state ${when (state) { Player.STATE_BUFFERING -> "buffering"; Player.STATE_READY -> "ready"; Player.STATE_ENDED -> "ended"; else -> "idle" }}, ${exo.totalBufferedDuration} ms in hand")
            }
            override fun onRenderedFirstFrame(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                step("FIRST PICTURE")
                firstShown = true
            }
        })
        if (!reused) exo.setMediaItem(mediaItem(url), stream.optLong("startMs", 0L).coerceAtLeast(0L))
        exo.addListener(object : Player.Listener {
            init { exoListeners += this }
            override fun onPlaybackStateChanged(state: Int) {
                // (Lumen: a video of a few seconds, for a film or an episode, is an addon's error clip (ElfHosted's
                // "Couldn't fetch this release"): passed over like a stream that won't play, not counted as watched)
                if ((state == Player.STATE_READY || state == Player.STATE_ENDED) && lumenLook && !clipChecked && returnTo == null) {
                    val length = exo.duration
                    if (length != C.TIME_UNSET) {
                        clipChecked = true
                        if (length in 1..30_000L && stream.optLong("startMs", 0L) == 0L) {
                            lastError = "It's only ${length / 1000} seconds long: an error clip"
                            android.util.Log.w("dxbi-player", "stream is a short clip: $lastError file=${Uri.parse(currentUrl).lastPathSegment}")
                            if (loading?.showing == true) loading?.retrying(lastError.orEmpty())
                            finishWith(error = lastError)
                            return
                        }
                    }
                }
                if (state == Player.STATE_ENDED) finishWith(ended = true, next = upNextSeconds > 0 && !upNextDismissed)
            }

            // A subtitle switched on mid-line only shows from its next line: a seek to where we are
            // brings the current one up straight away
            override fun onRenderedFirstFrame() {
                // (the phone: the picture's real width, for a stream that plays lower than its name says)
                player?.videoSize?.width?.takeIf { it > 0 && !pictureReported }?.let { pictureReported = true; Phone.realPicture(it) }
                uncover()
                loading?.ready()
                returnTo = null
                // (what was read ahead has done its job: its memory back, on a box with little)
                if (SmallBox.isSmall(this@PlayerActivity)) HeadStart.clear()
            }

            override fun onTracksChanged(tracks: Tracks) {
                this@PlayerActivity.tracks?.changed(tracks)
                // (whatever the file started on, a commentary or a description track isn't the film: its English sound is)
                val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (!audioChecked && audioGroups.isNotEmpty()) {
                    audioChecked = true
                    val audioDesc = audioGroups.flatMap { g -> (0 until g.length).map { i -> g.getTrackFormat(i).let { f -> "${f.language ?: "?"}/${f.sampleMimeType ?: "?"}/${f.channelCount}ch${if (!g.isTrackSupported(i)) " UNSUPPORTED" else ""}${if (g.isTrackSelected(i)) " *" else ""}" } } }
                    android.util.Log.i("lumen-play", "audio: ${audioDesc.joinToString(", ")}")
                    if (audioGroups.none { g -> (0 until g.length).any { g.isTrackSupported(it) } }) {
                        returnTo?.let { back ->
                            returnTo = null
                            putStream(back.url, back.headers, back.key, back.index, exo.currentPosition, null)
                            flashText("That stream has no playable audio")
                            if (back.index >= 0) Phone.pageCall("phone.back", org.json.JSONArray().put(back.index)) {}
                            return
                        }
                        lastError = "No playable audio"
                        loading?.retrying(lastError.orEmpty())
                        finishWith(error = lastError)
                        return
                    }
                    plainAudio(tracks)?.let { (group, i) ->
                        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                    }
                }
                if (!subtitlesChosen && subtitleLanguage != null) subtitlesChosen = preferOwnSubtitles(tracks, subtitleLanguage, sideloaded)
                showForced(tracks)
                // (what subtitles the file and the addons offer, once: adb logcat -s lumen-play)
                val textList = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { i -> g.getTrackFormat(i).let { f -> "${f.language}/${f.label}${if (isForced(f)) " FORCED" else ""}${if (g.isTrackSelected(i)) " *" else ""}" } } }
                if (textList.isNotEmpty() && textList != loggedText) { loggedText = textList; android.util.Log.i("lumen-play", "subtitles: ${textList.joinToString(", ")}") }
                val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { i -> g.getTrackFormat(i).id } }
                if (text.isNotEmpty() && text != lastText) exo.seekTo(exo.currentPosition)
                lastText = text
            }

            override fun onPlayerError(error: PlaybackException) {
                // (a stream chosen from the Streams list that won't play: back to the one that was, where it was)
                returnTo?.let { back ->
                    returnTo = null
                    android.util.Log.w("dxbi-player", "chosen stream failed: ${describe(error)} (${error.errorCodeName}) file=${Uri.parse(currentUrl).lastPathSegment}")
                    putStream(back.url, back.headers, back.key, back.index, exo.currentPosition, null)
                    flashText("That stream didn't play")
                    if (back.index >= 0) Phone.pageCall("phone.back", org.json.JSONArray().put(back.index)) {}
                    return
                }
                lastError = describe(error)
                // (before its first picture: closed quietly, and the page tries the next best stream with
                // the loading screen still up, so a stream that won't play is passed over, not shown failing)
                if (loading?.showing == true) {
                    android.util.Log.w("dxbi-player", "stream failed while loading: $lastError (${error.errorCodeName}) file=${Uri.parse(currentUrl).lastPathSegment}")
                    loading?.retrying(lastError.orEmpty())
                    finishWith(error = lastError)
                    return
                }
                // (in the TV's log, to tell what went wrong with which file: its name, not its address)
                android.util.Log.w("dxbi-player", "stream failed: $lastError (${error.errorCodeName}: ${error.cause?.message}) file=${Uri.parse(currentUrl).lastPathSegment}")
                finishWith(error = lastError)
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { extras?.changed() }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                extras?.changed()
                // (a video with no picture to wait for: playing is ready enough)
                if (isPlaying) handler.postDelayed({ loading?.ready() }, 2500)
            }
        })
        if (reused) {
            // (where it is now is the latest place: the page's can be older, as after a scrub back to the very start, which
            // isn't recorded. Only Start from the Beginning moves it)
            if (stream.optLong("startMs", 0L) <= 0L && exo.currentPosition > 5_000) exo.seekTo(0)
            step("taken back from before, ${exo.totalBufferedDuration / 1000} s in hand")
            // (its picture's already there: the cover goes as soon as the screen shows it)
            handler.postDelayed({ uncover(); loading?.ready() }, 400)
        } else exo.prepare()
        exo.playWhenReady = true
        // (no picture in 40 seconds: as good as failed, so the page moves on to the next best)
        handler.postDelayed({
            if (loading?.showing == true && !isFinishing) {
                lastError = "It didn't start"
                android.util.Log.w("dxbi-player", "stream didn't start in 40s file=${Uri.parse(currentUrl).lastPathSegment}")
                loading?.retrying(lastError.orEmpty())
                finishWith(error = lastError)
            }
        }, 40_000)
        handler.postDelayed(reportProgress, PROGRESS_INTERVAL_MS)
        if (showClock) handler.post(updateClock)
        handler.postDelayed(checkSkip, 500)
        handler.postDelayed(watchLine, 1000)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // Back leaves the player straight away, like Netflix (the position is kept). In Lumen, Back
            // with the controls showing puts them away first, as on Apple TV
            override fun handleOnBackPressed() {
                if (loading?.showing == true) {
                    finishWith(error = lastError)
                    return
                }
                if (scrubber?.active == true) {
                    scrubber?.cancel()
                    return
                }
                // (Skip is up: Back puts it away (and the controls, if they're up too), rather than leaving the film)
                showing?.let { if (backCover?.showing != true && !controls.panelOpen) {
                    handled += it
                    showing = null
                    skipButton.visibility = View.GONE
                    if (controls.visible) controls.hide()
                    playerView.requestFocus()
                    return
                } }
                // (the slower-connection offer is up: Back puts it away)
                if (lighterButton.visibility == View.VISIBLE) {
                    hideLighter()
                    return
                }
                // (Back's overlay is up: the Related row closes first, then Back leaves)
                backCover?.takeIf { it.showing }?.let { if (it.back()) return else { finishWith(keep = true); return } }
                if (controls.closePanel()) return
                if (Phone.ownsKeys() && controls.visible) {
                    controls.hide()
                    return
                }
                if (openBackCover()) return
                finishWith(keep = true)
            }
        })
    }

    /**
     * With the controls hidden, the remote works like Netflix's: left/right skip 10 seconds, OK
     * pauses or plays. With the controls showing, the arrows move between them as usual.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // (Back's overlay has the remote)
        if (backCover?.showing == true) return super.dispatchKeyEvent(event)
        val exo = player ?: return super.dispatchKeyEvent(event)
        // (the loading screen's up: only Back works, to stop and go back)
        if (loading?.showing == true) {
            if (loading?.allowKeys == true || event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                return super.dispatchKeyEvent(event)
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { exo.playWhenReady = !exo.playWhenReady; controls.show(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { exo.play(); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { exo.pause(); controls.show(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek(+1); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seek(-1); return true }
            }
            // Lumen: left/right choose where to go (paused), OK goes there, up/down let it be
            val scrub = scrubber
            if (scrub != null && !controls.panelOpen && upNextCard.visibility != View.VISIBLE) {
                val onBar = findViewById<View>(R.id.seek_line).isFocused
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (scrub.active || !controls.visible || onBar) {
                        scrub.step(if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) +1 else -1, event.repeatCount)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (scrub.active) {
                        scrub.commit()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (scrub.active) scrub.cancel()
                }
            }
            // OK takes the lighter stream while it's offered (and Skip and the controls aren't up)
            if (lighterButton.visibility == View.VISIBLE && showing == null && !controls.visible && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                takeLighter()
                return true
            }
            // OK presses Skip while it's up (and the controls aren't)
            if (showing != null && !controls.visible && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                doSkip()
                return true
            }
            if (controls.panelKey(event.keyCode)) return true
            if (controls.visible) controls.poke()
            // The up next card's buttons take the remote
            if (upNextCard.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)
            if (!controls.visible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { seek(-1); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seek(+1); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        exo.playWhenReady = !exo.playWhenReady
                        controls.show()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { controls.show(); return true }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Lumen's overlay over the paused picture, once Back's been pressed (made the first time, from the title the loading screen handed over) */
    private var backCover: BackCover? = null

    /** Back: pauses and puts the title's page over the picture. False when there's nothing to show (then Back leaves, as it did) */
    private fun openBackCover(): Boolean {
        val exo = player ?: return false
        if (!lumenLook || !Phone.ownsKeys() || returnTo != null || loading?.showing == true || upNextCard.visibility == View.VISIBLE) return false
        if (exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) return false
        val root = findViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0) as? android.widget.FrameLayout ?: return false
        val cover = backCover ?: Phone.backCover(
            this, root,
            onResume = { backCover?.hide(); player?.play() },
            onStart = { backCover?.hide(); player?.let { it.seekTo(0); it.play() } },
            onOpen = { t -> Phone.open(t); finishWith(keep = true) },
        )?.also { backCover = it } ?: return false
        exo.pause()
        controls.hide()
        val duration = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        cover.show(exo.currentPosition, duration)
        return true
    }

    private fun mediaItem(url: String) = MediaItem.Builder()
        .setUri(Uri.parse(url))
        .setSubtitleConfigurations(subtitleItems)
        // (what the phone's lock screen and headphones' controls show)
        .apply {
            if (extras != null) setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(findViewById<TextView>(R.id.title).text)
                    .setSubtitle(findViewById<TextView>(R.id.subtitle).text)
                    .build(),
            )
        }
        .build()

    private fun flashText(text: String) {
        seekFlash.text = text
        seekFlash.visibility = View.VISIBLE
        handler.removeCallbacks(hideFlash)
        handler.postDelayed(hideFlash, 2500)
    }

    /** Lumen's Streams list: this video's streams (null: the page didn't give them), the playing one first */
    fun loadStreams(done: (List<StreamAlt>?) -> Unit) {
        val (type, id, videoId) = videoRoute.takeIf { it.size == 3 } ?: return done(null)
        Phone.playerStreams(type, id, videoId) { page ->
            val list = page?.let { StreamAlt.list(it, playKey) }
            list?.firstOrNull { it.playing }?.let { playIndex = it.index }
            done(list)
        }
    }

    /**
     * Lumen's Streams list: plays [alt] from where this one is. A web stream is swapped in the player at once (the
     * page's phone.source notes it as the one playing); a torrent, or any that can't be, closes this player and
     * the page opens it, with the loading screen up as when a stream is retried
     */
    fun switchStream(alt: StreamAlt, own: Boolean = false) {
        if (alt.playing || closed) return
        controls.hide()
        Phone.pageCall("phone.source", org.json.JSONArray().put(alt.index).put(own)) { answer ->
            if (closed) return@pageCall
            val source = answer as? JSONObject
            val url = source?.optString("url").orEmpty()
            if (url.isEmpty()) {
                loading?.switching()
                switchingAway = true
                Phone.playOther(alt.index, own)
                finishWith()
                return@pageCall
            }
            val headers = source?.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { k -> h.optString(k) } } ?: emptyMap()
            val exo = player ?: return@pageCall
            returnTo = Return(currentUrl, currentHeaders, playKey, playIndex)
            putStream(url, headers, alt.key, alt.index, exo.currentPosition, source?.optString("label"))
            tracks?.again()
        }
    }

    /** [url] in the player, from [positionMs] (its sound and subtitle choices carried over by the track memory) */
    private fun putStream(url: String, headers: Map<String, String>, key: String, index: Int, positionMs: Long, label: String?) {
        val exo = player ?: return
        onlineSource?.apply {
            // (an addon's own User-Agent replaces ours, as at the start)
            setUserAgent(if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) null else "dxbi-tv/${BuildConfigVersion.name(this@PlayerActivity)}")
            setDefaultRequestProperties(headers)
        }
        currentUrl = url
        currentHeaders = headers
        // (Resume isn't to go back to the one this takes over from)
        PlayedLinks.forget(this, heldVideo)
        // (the new file's own first sound may be a dub: it's checked again, as at the start, so the film's own plays)
        audioChecked = false
        // (and its frame rate may be another)
        rateMatched = false
        videoRate.fps = 0f
        watch.restart()
        stopMeter()
        playKey = key
        playIndex = index
        exo.setMediaItem(mediaItem(url), positionMs)
        exo.prepare()
        exo.playWhenReady = true
        if (!label.isNullOrEmpty()) flashText("Playing $label")
    }

    /**
     * The connection's slowed (TV only): the best stream of this video that needs well under what's coming in (or under
     * the one playing, when the line's speed isn't known) is offered in a pill, as Skip is. OK plays it from here; Back,
     * or 15 seconds, puts it away. Offered once in ten minutes at most.
     */
    private fun offerLighter(lineMbps: Double, playingMbps: Double) {
        // (a past race has no list of other streams: the engine's is the last film's)
        if (!Phone.ownsKeys() || closed || lighterButton.visibility == View.VISIBLE || heldVideo.startsWith(com.notdxbi.dxbi.tv.live.RaceReplays.ID)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lighterOfferedAt > 0 && now - lighterOfferedAt < 600_000) return
        lighterOfferedAt = now
        loadStreams { list ->
            if (closed || list == null) return@loadStreams
            val current = list.firstOrNull { it.playing }?.mbps?.takeIf { it > 0 } ?: playingMbps
            if (current <= 0) return@loadStreams
            val under = if (lineMbps > 0) minOf(lineMbps * 0.8, current * 0.8) else current * 0.6
            val pick = list.filter { !it.playing && (!it.torrent || it.instant) && it.mbps > 0 && it.mbps <= under }.maxByOrNull { it.mbps }
            android.util.Log.i("lumen-play", "connection slowed: line %.1f Mbps, playing %.1f Mbps, offering ${pick?.title ?: "nothing lighter"}".format(lineMbps, current))
            pick ?: return@loadStreams
            lighterAlt = pick
            lighterButton.text = "Connection slowed · Play ${pick.label.ifEmpty { "a lighter stream" }} (%.0f Mbps)".format(pick.mbps)
            lighterButton.visibility = View.VISIBLE
            if (!controls.visible && showing == null && backCover?.showing != true) lighterButton.requestFocus()
            handler.removeCallbacks(hideLighterSoon)
            handler.postDelayed(hideLighterSoon, 15_000)
        }
    }

    private fun takeLighter() {
        val alt = lighterAlt ?: return
        hideLighter()
        recentStalls.clear()
        // (offered by Lumen: not remembered as a choice for the title)
        switchStream(alt, own = true)
    }

    private fun hideLighter() {
        handler.removeCallbacks(hideLighterSoon)
        lighterAlt = null
        if (lighterButton.isFocused) playerView.requestFocus()
        lighterButton.visibility = View.GONE
    }

    private fun segmentEnd(s: Segment, durationMs: Long): Long =
        if (s.end < 0) durationMs else (s.end * 1000).toLong()

    private fun updateSkip() {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it != C.TIME_UNSET } ?: return
        val now = exo.currentPosition
        // (not the last second of a part: pressing then would skip nothing)
        // (the up next card takes over from Skip credits)
        // (it stays up for 10 seconds, then goes, as on Apple TV: it was there for the whole intro, and OK couldn't pause under it)
        showing?.let { if (it !in handled && android.os.SystemClock.elapsedRealtime() - showingSince > SKIP_SHOWN_MS) handled += it }
        val seg = segments.firstOrNull { it !in handled && now >= (it.start * 1000).toLong() && now < segmentEnd(it, duration) - 1000 && !(it.type == "credits" && upNextSeconds > 0) }
        val auto = seg != null && (autoSkip == "all" || (autoSkip == "intro" && seg.type != "credits"))
        if (seg != null && auto && seg !in autoSkipped) {
            autoSkipped += seg
            doSkip(seg)
            return
        }
        if (seg == showing) return
        showing = seg
        if (seg == null) {
            skipButton.visibility = View.GONE
            return
        }
        skipButton.text = when (seg.type) {
            "intro" -> "Skip intro"
            "recap" -> "Skip recap"
            else -> "Skip credits"
        }
        showingSince = android.os.SystemClock.elapsedRealtime()
        skipButton.visibility = View.VISIBLE
        if (!controls.visible && backCover?.showing != true) skipButton.requestFocus()
    }

    private fun updateUpNext() {
        val exo = player ?: return
        if (upNextSeconds <= 0 || exo.duration == C.TIME_UNSET || exo.duration < 120_000) return
        val duration = exo.duration
        val credits = segments.firstOrNull { it.type == "credits" }?.let { (it.start * 1000).toLong() }?.takeIf { it > duration / 2 && it < duration }
        val at = credits ?: (duration - 30_000)
        if (exo.currentPosition < at - 2000) {
            upNextDismissed = false
            hideUpNext()
        } else if (exo.currentPosition >= at && !upNextDismissed && upNextCard.visibility != View.VISIBLE) {
            showUpNext()
        }
    }

    private fun showUpNext() {
        if (controls.visible) controls.hide()
        upNextLeft = upNextSeconds
        findViewById<TextView>(R.id.up_next_title).text = nextTitle
        findViewById<TextView>(R.id.up_next_count).text = upNextLeft.toString()
        upNextCard.visibility = View.VISIBLE
        findViewById<View>(R.id.up_next_play).requestFocus()
        handler.postDelayed(upNextCount, 1000)
        if (nextArt.startsWith("https://")) kotlin.concurrent.thread(name = "dxbi-up-next-art") {
            val art = try { java.net.URL(nextArt).openStream().use { BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
            if (art != null) runOnUiThread { findViewById<ImageView>(R.id.up_next_art).setImageBitmap(art) }
        }
    }

    private fun hideUpNext() {
        if (upNextCard.visibility != View.VISIBLE) return
        upNextCard.visibility = View.GONE
        handler.removeCallbacks(upNextCount)
        playerView.requestFocus()
    }

    private var coverView: View? = null
    /** Lumen: its loading screen carried on over the video (null: none, as in dx.bi TV) */
    private var loading: LoadingCover? = null

    /**
     * Lumen: the title's picture, darkened, with the white spinner over it, until the video's first picture
     * (carrying on from the loading screen, instead of black)
     */
    private fun cover(art: String) {
        val root = findViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0) as? android.widget.FrameLayout ?: return
        val frame = android.widget.FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val image = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            alpha = 0f
        }
        frame.addView(image, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(View(this).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)) }, android.widget.FrameLayout.LayoutParams(-1, -1))
        val size = (44 * resources.displayMetrics.density).toInt()
        frame.addView(android.widget.ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }, android.widget.FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
        // (over the picture, under the controls)
        root.addView(frame, 1, android.widget.FrameLayout.LayoutParams(-1, -1))
        coverView = frame
        if (art.startsWith("http")) Thread {
            val bitmap = try { java.net.URL(art).openStream().use { BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
            if (bitmap != null) runOnUiThread { image.setImageBitmap(bitmap); image.animate().alpha(1f).setDuration(300).start() }
        }.start()
    }

    private fun uncover() {
        val view = coverView ?: return
        coverView = null
        view.animate().alpha(0f).setDuration(400).withEndAction { (view.parent as? android.view.ViewGroup)?.removeView(view) }.start()
    }

    /** Moves the subtitles by [byMs] and returns where they are now */
    private fun shiftSubtitles(byMs: Long): Long {
        if (byMs != 0L) {
            subtitleDelay.ms += byMs
            // lines already passed only come back from a seek; once, after the last press
            handler.removeCallbacks(refreshSubtitles)
            handler.postDelayed(refreshSubtitles, 600)
        }
        return subtitleDelayMs
    }

    private fun fitControls() {
        val config = resources.configuration
        controls.fit(config.screenWidthDp, config.orientation == Configuration.ORIENTATION_PORTRAIT)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::controls.isInitialized) fitControls()
    }

    private fun doSkip(seg: Segment? = showing) {
        val exo = player ?: return
        val s = seg ?: return
        val duration = exo.duration.takeIf { it != C.TIME_UNSET } ?: return
        val target = segmentEnd(s, duration).coerceAtMost(duration)
        // (every one of its kind that reaches the place skipped to is done with too: two entries for one intro showed Skip again)
        segments.filter { it.type == s.type && (it.start * 1000).toLong() <= target }.let { handled += it }
        handled += s
        // (the nearest keyframe, not the exact frame: a big film's exact seek decodes from the keyframe before it, which is the pause)
        exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        exo.seekTo(target)
        exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
        showing = null
        skipButton.visibility = View.GONE
        playerView.requestFocus()
    }

    private fun seek(direction: Int) {
        val exo = player ?: return
        val from = exo.currentPosition
        if (direction > 0) exo.seekForward() else exo.seekBack()
        if (direction < 0) replaySubtitles(from, exo.currentPosition)
        seekFlash.text = if (direction > 0) "+10 s   ${clock(exo.currentPosition)}" else "−10 s   ${clock(exo.currentPosition)}"
        seekFlash.visibility = View.VISIBLE
        handler.removeCallbacks(hideFlash)
        handler.postDelayed(hideFlash, 900)
    }

    private fun report() {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        if (extras?.keep(exo.currentPosition, ended = false) != true) PlaybackBus.listener?.onProgress(exo.currentPosition, duration, !exo.isPlaying)
    }

    /** What the stream playing needs (Mbit/s), from its tracks; 0 when they don't say */
    private fun streamMbps(exo: ExoPlayer): Double =
        watch.needMbps.takeIf { it > 0 } ?: (((exo.videoFormat?.bitrate ?: -1).coerceAtLeast(0) + (exo.audioFormat?.bitrate ?: -1).coerceAtLeast(0)) / 1e6)

    /**
     * Matches the TV to the video's frame rate (Match Frame Rate, on unless turned off): most films and series are 24 frames
     * a second, which a 60 Hz screen can only show unevenly, a small judder on slow pans. The screen goes dark for a moment
     * as it changes; Lumen's loading screen is still up then. Back to the TV's own mode when the player closes.
     */
    private fun matchFrameRate(format: androidx.media3.common.Format) {
        if (rateMatched || phone) return
        rateMatched = true
        val video = "video ${format.width}x${format.height}"
        if (!matchFrameRateEnabled(this)) { android.util.Log.i("lumen-play", "$video (Match Frame Rate off)"); return }
        val fps = format.frameRate.takeIf { it > 0f } ?: videoRate.fps
        // (one it doesn't say, or a wrong one no TV has: worked out from the frames as they play)
        if (fps > 0f && toFrameRate(fps, video)) return
        val exo = player ?: return
        stopMeter()
        rateMeter = RateMeter { measured ->
            handler.post {
                if (closed || rateMeter == null) return@post
                stopMeter()
                toFrameRate(measured, "$video, measured")
            }
        }.also { exo.setVideoFrameMetadataListener(it) }
        android.util.Log.i("lumen-play", "$video: ${if (fps > 0f) "says %.3f fps".format(fps) else "doesn't say its frame rate"}, measuring it")
    }

    private fun stopMeter() {
        rateMeter?.let { player?.clearVideoFrameMetadataListener(it) }
        rateMeter = null
    }

    /** Changes the TV to the mode for [fps]; false when it has none */
    private fun toFrameRate(fps: Float, video: String): Boolean {
        val display = (if (android.os.Build.VERSION.SDK_INT >= 30) display else null) ?: @Suppress("DEPRECATION") windowManager.defaultDisplay
        val current = display.mode
        val modes = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        // (how far a refresh rate is from a whole number of the video's frames: 0 for 23.976 at 23.976, 0.001 for it at 24 Hz)
        fun off(rate: Float): Double { val k = Math.round(rate / fps).coerceAtLeast(1); return Math.abs(rate - k * fps) / (k * fps).toDouble() }
        val desc = "$video %.3f fps, screen ${current.physicalWidth}x${current.physicalHeight} %.3f Hz".format(fps, current.refreshRate)
        if (off(current.refreshRate) < 0.0005) { android.util.Log.i("lumen-play", "$desc: already matches"); return true }
        // (the closest match; of equals the higher rate, 50 Hz rather than 25 for 25 fps)
        val best = modes.filter { off(it.refreshRate) < 0.002 }.minWithOrNull(compareBy({ Math.round(off(it.refreshRate) * 10_000) }, { -it.refreshRate }))
        if (best == null) {
            android.util.Log.i("lumen-play", "$desc: no mode for it (the TV has ${display.supportedModes.joinToString { "${it.physicalWidth}x${it.physicalHeight}@%.3f".format(it.refreshRate) }})")
            return false
        }
        android.util.Log.i("lumen-play", "$desc: to %.3f Hz".format(best.refreshRate))
        window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
        return true
    }

    /** Closes the player and says how it went ([positionMs]/[durationMs]: where another app left it, instead of this one) */
    private fun finishWith(ended: Boolean = false, error: String? = null, next: Boolean = false, positionMs: Long? = null, durationMs: Long? = null, keep: Boolean = false) {
        if (closed) return
        closed = true
        handler.removeCallbacksAndMessages(null)
        stopMeter()
        if (::controls.isInitialized) controls.release()
        val exo = player
        val duration = durationMs?.takeIf { it > 0 } ?: exo?.duration?.takeIf { it != C.TIME_UNSET } ?: 0L
        val position = if (ended) duration else positionMs ?: exo?.currentPosition ?: 0L
        scrubber?.release()
        // (on to the next episode: Lumen's loading screen comes up for it first, behind this player)
        val toNext = next && nextTitle.isNotEmpty() && nextId.isNotEmpty() && loading != null
        if (toNext) loading?.next(nextTitle, nextId)
        // (Lumen starts the next episode itself, as Play does: the page just goes back, as for any close)
        if (extras?.keep(position, ended) != true) PlaybackBus.closed(position, duration, ended, error, next && !toNext, measuredBps / 1_000_000.0)
        // How it went, and what this network really gave: a high reading (the 75th of 100), from enough of them
        val high = speedReadings.sorted().let { if (it.size >= 10) it[it.size * 3 / 4] else 0.0 }
        if (playingFrom > 0L) android.util.Log.i("lumen-play", "played ${(android.os.SystemClock.elapsedRealtime() - playingFrom) / 1000} s: $stalls stalls, $dropped frames dropped, line %.1f Mbps (${speedReadings.size} readings)".format(high))
        if (high > 0) Phone.pageCall("phone.networkSample", org.json.JSONArray().put(high)) {}
        // Back (not the end, not a failure): the player's kept a few minutes, paused, with what it's downloaded, for Play
        // or Resume on the same stream to carry straight on (HeldPlayer)
        val exoNow = player
        if (keep && exoNow != null && lumenLook && error == null && !ended && !next && returnTo == null &&
            loading?.showing != true && exoNow.playbackState != Player.STATE_IDLE) {
            exoAnalytics.forEach { exoNow.removeAnalyticsListener(it) }
            exoListeners.forEach { exoNow.removeListener(it) }
            exoNow.pause()
            playerView.player = null
            HeldPlayer.hold(HeldPlayer.Kept(exoNow, sound, subtitleDelay, currentUrl, heldVideo, subtitlesHidden, playKey, videoRate, watch), this)
            player = null
        }
        // (the picture is on a surface of its own that doesn't move with the window as it closes: left showing, a strip of
        // the last frame showed past the black as the player went. It goes first, so only black is left to close)
        playerView.videoSurfaceView?.visibility = View.INVISIBLE
        finish()
        // (failed while loading: the app's loading screen is already behind it, so no slide)
        if ((error != null && loading?.showing == true) || toNext || switchingAway) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onPause() {
        super.onPause()
        // (on a phone, leaving for the small window carries on playing)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N || !isInPictureInPictureMode) player?.pause()
        report()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        extras?.leaving()
    }

    /** The phone app's small window (the TV never opens one): just the picture in it */
    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        if (inPip) {
            if (::controls.isInitialized) controls.hide()
            skipButton.visibility = View.GONE
            seekFlash.visibility = View.GONE
            if (::upNextCard.isInitialized) upNextCard.visibility = View.GONE
        } else if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.CREATED) {
            // the small window was closed (not opened back up): the video's over
            finishWith()
        }
    }

    /** What the phone app's part of the player can ask of it */
    private val host = object : PlayerHost {
        override val activity get() = this@PlayerActivity
        override val playerView get() = this@PlayerActivity.playerView
        override val seekFlash get() = this@PlayerActivity.seekFlash
        override fun seek(direction: Int) = this@PlayerActivity.seek(direction)
        override fun shiftSubtitles(byMs: Long) = this@PlayerActivity.shiftSubtitles(byMs)
        override fun finishWith(ended: Boolean, next: Boolean, positionMs: Long?, durationMs: Long?) =
            this@PlayerActivity.finishWith(ended = ended, next = next, positionMs = positionMs, durationMs = durationMs)

        override fun flash(text: String, forMs: Long) {
            handler.removeCallbacks(hideFlash)
            if (text.isEmpty()) { seekFlash.visibility = View.GONE; return }
            seekFlash.text = text
            seekFlash.visibility = View.VISIBLE
            handler.postDelayed(hideFlash, forMs)
        }
    }

    override fun onDestroy() {
        if (!closed) finishWith()
        handler.removeCallbacksAndMessages(null)
        if (::controls.isInitialized) controls.release()
        if (::zoom.isInitialized) zoom.release()
        extras?.release()
        player?.release()
        player = null
        super.onDestroy()
    }

    /**
     * Stremio's subtitle settings (size, colours, outline, position) instead of the player's white
     * text on black boxes. Colours come as #RRGGBB or #RRGGBBAA.
     */
    private fun styleSubtitles(style: JSONObject) {
        val view = playerView.subtitleView ?: return
        fun color(key: String, fallback: Int): Int {
            val hex = style.optString(key).removePrefix("#")
            val v = hex.toLongOrNull(16) ?: return fallback
            return when (hex.length) {
                6 -> (0xFF000000 or v).toInt()
                8 -> ((v and 0xFF) shl 24 or (v ushr 8)).toInt()
                else -> fallback
            }
        }
        val opacity = (style.optDouble("opacity", 100.0) / 100).coerceIn(0.0, 1.0)
        val text = color("text", Color.WHITE).let { Color.argb((Color.alpha(it) * opacity).toInt(), Color.red(it), Color.green(it), Color.blue(it)) }
        val outline = color("outline", Color.BLACK)
        val typeface = if (style.optBoolean("bold")) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        view.setStyle(CaptionStyleCompat(
            text,
            color("background", Color.TRANSPARENT),
            Color.TRANSPARENT,
            if (Color.alpha(outline) > 0) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE,
            outline,
            typeface,
        ))
        // the file's own colours and sizes would win over these otherwise
        view.setApplyEmbeddedStyles(false)
        view.setApplyEmbeddedFontSizes(false)
        val size = style.optDouble("size", 100.0).coerceIn(50.0, 300.0) / 100
        view.setFractionalTextSize((SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size).toFloat())
        // Stremio's offset is how far up from the bottom of the picture the lines sit
        val offset = style.optDouble("offset", 5.0).coerceIn(0.0, 40.0) / 100
        view.setBottomPaddingFraction(0f)
        view.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
            val pad = ((bottom - top) * offset).toInt()
            if (v.paddingBottom != pad) v.post { v.setPadding(0, 0, 0, pad) }
        }
    }

    private fun subtitleMime(url: String): String {
        val path = Uri.parse(url).lastPathSegment?.lowercase() ?: ""
        return when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            path.endsWith(".ttml") || path.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    /**
     * Subtitles start in the file's own track when it has one in [language]: made for this release, it's
     * in sync, where a subtitle addon's (found by searching the title) is often for another release and
     * drifts. Forced (signs-only) tracks don't count. True once the tracks were there to choose from.
     */
    private fun preferOwnSubtitles(tracks: Tracks, language: String, sideloaded: Set<String>): Boolean {
        val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (groups.isEmpty()) return false
        val want = iso3(language)
        val own = groups.firstNotNullOfOrNull { g ->
            (0 until g.length).firstOrNull { i ->
                val f = g.getTrackFormat(i)
                g.isTrackSupported(i) && f.id !in sideloaded && f.language?.let(::iso3) == want && f.selectionFlags and C.SELECTION_FLAG_FORCED == 0
            }?.let { g to it }
        } ?: return true
        val exo = player ?: return true
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(own.first.mediaTrackGroup, own.second))
            .build()
        return true
    }

    /**
     * Forced subtitles (just the lines not in the film's language: Tenzing's Nepali, say) whenever the full subtitles are
     * off, as Apple TV and Netflix show them: the file's English forced track, or a subtitle file named "forced". Subtitles chosen in full have every line already, so nothing changes then.
     */
    private fun showForced(tracks: Tracks) {
        val exo = player ?: return
        if (replayUntil >= 0) return
        val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (texts.isEmpty()) return
        val selected = texts.flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { g.getTrackFormat(it) } }
        if (selected.isNotEmpty()) return
        // (English only: they're for an English-speaking viewer, the lines in another language translated. Matching the
        // sound's language put up a release's Portuguese or Russian forced track, read when the tracks first came in and
        // the file's own first sound (a dub) was still the one playing, before it was moved to the English)
        val forced = texts.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) && isForced(g.getTrackFormat(it)) }.map { g to it } }
        val pick = forced.firstOrNull { (g, i) -> englishForced(g.getTrackFormat(i)) } ?: return
        val f = pick.first.getTrackFormat(pick.second)
        if (forcedPicked == f.id) return // (put up once: Off chosen afterwards in the menu leaves them off)
        forcedPicked = f.id
        android.util.Log.i("lumen-play", "forced subtitles: ${f.label ?: f.language} (${f.id})")
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
            .build()
    }
    private var forcedPicked: String? = null
    private var loggedText: List<String> = emptyList()

    // Gone back a little (Left then OK, or rewind): English subtitles over the bit gone back over, in case a line was
    // missed, then back to how they were once it's past where it was (as Apple TV does). Not when subtitles are on
    // already, nor for a long way back (more than a minute isn't to catch a line).
    private var replayUntil = -1L
    private var replayBefore: androidx.media3.common.TrackSelectionParameters? = null
    private var replaySet: androidx.media3.common.TrackSelectionParameters? = null

    private fun replaySubtitles(fromMs: Long, toMs: Long) {
        val exo = player ?: return
        if (fromMs - toMs > 60_000 || fromMs <= toMs) return
        if (replayUntil >= 0) {
            replayUntil = maxOf(replayUntil, fromMs)
            return
        }
        // (still chosen from the last time, only hidden: shown again, no track changed, so nothing stops)
        if (subtitlesHidden) {
            tracks?.holding = true
            setSubtitlesHidden(false)
            replayBefore = null
            replaySet = exo.trackSelectionParameters
            replayUntil = fromMs
            handler.removeCallbacks(replayWatch)
            handler.postDelayed(replayWatch, 500)
            return
        }
        val texts = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val showing = texts.flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { g.getTrackFormat(it) } }
        if (showing.any { !isForced(it) }) return
        // the file's own English track first (made for this release, so in time), else an English subtitle file
        val own = subtitleItems.mapNotNull { it.id }.toSet()
        val english = texts.flatMap { g -> (0 until g.length).filter { i -> g.isTrackSupported(i) && !isForced(g.getTrackFormat(i)) && isEnglish(g.getTrackFormat(i).language) }.map { g to it } }
        val pick = english.firstOrNull { (g, i) -> g.getTrackFormat(i).id !in own && g.getTrackFormat(i).language != null }
            ?: english.firstOrNull { (g, i) -> g.getTrackFormat(i).id !in own }
            ?: english.firstOrNull()
            ?: return
        tracks?.holding = true
        replayBefore = exo.trackSelectionParameters
        val set = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
            .build()
        replaySet = set
        replayUntil = fromMs
        android.util.Log.i("lumen-play", "subtitles over the ${(fromMs - toMs) / 1000} s gone back: ${pick.first.getTrackFormat(pick.second).label ?: "English"}")
        exo.trackSelectionParameters = set
        handler.removeCallbacks(replayWatch)
        handler.postDelayed(replayWatch, 500)
    }

    private val replayWatch = object : Runnable {
        override fun run() {
            val exo = player ?: return
            if (replayUntil < 0) return
            when {
                // (subtitles chosen in the menu meanwhile: theirs, left as they are)
                exo.trackSelectionParameters != replaySet -> endReplay(restore = false)
                // (gone forward past it, or caught up: back as it was, a moment after the line it went back for)
                exo.currentPosition >= replayUntil + 1500 -> endReplay(restore = true)
                else -> handler.postDelayed(this, 400)
            }
        }
    }

    private fun endReplay(restore: Boolean) {
        val exo = player
        val before = replayBefore
        replayUntil = -1
        replayBefore = null
        replaySet = null
        if (restore && exo != null) {
            // (back past where it was: the subtitles go from the screen but stay chosen. Turning the track off again made
            // the player rebuild its streams, and the film stopped for a second; hidden, the next go back shows them at once.
            // Forced ones that were up before are put back as they were)
            if (forcedPicked != null && before != null) exo.trackSelectionParameters = before
            else { setSubtitlesHidden(true); return }
        }
        // (the tracks settle a moment after; then what's chosen is remembered again)
        handler.postDelayed({ tracks?.holding = false }, 1500)
    }

    /**
     * Subtitles chosen but not shown: left after the bit gone back over (see [endReplay]). They count as off: the menu says
     * Off, and they aren't remembered for the show
     */
    var subtitlesHidden = false
        private set

    private fun setSubtitlesHidden(hidden: Boolean) {
        subtitlesHidden = hidden
        playerView.subtitleView?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        if (hidden) tracks?.holding = true
    }

    /** The subtitles menu chose something (a track, or Off): what's chosen shows, and is remembered again */
    fun subtitlesChosen() {
        if (!subtitlesHidden) return
        setSubtitlesHidden(false)
        handler.postDelayed({ tracks?.holding = false }, 1500)
    }

    /** English, or no language given (a file's own track without one is most often English) */
    /**
     * A forced track that's English: said to be, or saying nothing of its language and not named for another (a release's
     * untagged "Russian Forced" track showed Russian over the film's signs)
     */
    private fun englishForced(f: androidx.media3.common.Format): Boolean {
        val lang = f.language
        if (!lang.isNullOrEmpty() && iso3(lang) != "und") return iso3(lang) == "eng"
        val label = f.label?.lowercase() ?: return true
        if ("english" in label) return true
        return java.util.Locale.getAvailableLocales().none { l -> l.language != "en" && l.getDisplayLanguage(java.util.Locale.ENGLISH).lowercase().let { it.length > 3 && it in label } }
    }

    private fun isEnglish(code: String?): Boolean = code.isNullOrEmpty() || iso3(code).let { it == "eng" || it == "und" }

    /** "en", "eng", "en-GB": the same three letters */
    private fun iso3(code: String): String = runCatching { java.util.Locale(code.substringBefore('-').substringBefore('_')).isO3Language }.getOrDefault(code).lowercase()

    private fun describe(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "the server refused it"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "the connection failed"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
            // (sound the TV can't decode goes to the bundled FFmpeg decoder, so this is almost always the picture)
            "this TV can't decode its picture (try another release)"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "its file format isn't supported"
        else -> error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        const val EXTRA_STREAM = "stream"
        private const val PROGRESS_INTERVAL_MS = 5000L
        private const val SKIP_SHOWN_MS = 10_000L
        private const val SEEK_STEP_MS = 10_000L
        private const val DEVICE_PREFS = "lumen_device"
        private const val KEY_PASSTHROUGH = "hdmi_passthrough"
        private const val KEY_MATCH_RATE = "match_frame_rate"

        fun matchFrameRateEnabled(context: android.content.Context): Boolean =
            context.getSharedPreferences(DEVICE_PREFS, android.content.Context.MODE_PRIVATE).getBoolean(KEY_MATCH_RATE, true)

        fun setMatchFrameRate(context: android.content.Context, enabled: Boolean) {
            context.getSharedPreferences(DEVICE_PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean(KEY_MATCH_RATE, enabled).apply()
        }

        fun defaultPassthrough(): Boolean {
            val mfg = android.os.Build.MANUFACTURER
            val model = android.os.Build.MODEL
            return mfg.equals("Sony", ignoreCase = true) ||
                mfg.equals("Xiaomi", ignoreCase = true) ||
                (mfg.equals("Google", ignoreCase = true) && model.contains("Google TV Streamer", ignoreCase = true)) ||
                model.contains("Mi Box", ignoreCase = true) ||
                model.contains("MIBOX", ignoreCase = true)
        }

        fun passthroughEnabled(context: android.content.Context): Boolean {
            val prefs = context.getSharedPreferences(DEVICE_PREFS, android.content.Context.MODE_PRIVATE)
            return if (prefs.contains(KEY_PASSTHROUGH)) prefs.getBoolean(KEY_PASSTHROUGH, defaultPassthrough()) else defaultPassthrough()
        }

        fun setPassthroughEnabled(context: android.content.Context, enabled: Boolean) {
            context.getSharedPreferences(DEVICE_PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PASSTHROUGH, enabled).apply()
        }
    }
}
