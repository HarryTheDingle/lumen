package com.notdxbi.dxbi.tv

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** What the player needs from its controls: the remote's ([PlayerControls]) or a phone's ([PhoneControls]) */
interface Controls {
    val visible: Boolean
    val panelOpen: Boolean
    fun show()
    fun hide()
    /** Pressing anything keeps them up a while longer */
    fun poke()
    fun release()
    /** Closes an open menu (true if one was open) */
    fun closePanel(): Boolean
    /** The remote inside an open menu (true if it took the key) */
    fun panelKey(code: Int): Boolean
    fun fit(widthDp: Int, upright: Boolean)
}

/**
 * dx.bi's player controls: the same layout as on a computer (back at the top, then the times and
 * seek bar, playback on the left, the title in the middle, options on the right), worked by remote.
 */
@OptIn(UnstableApi::class)
class PlayerControls(
    private val activity: PlayerActivity,
    private val playerView: PlayerView,
    private val exo: ExoPlayer,
    private val sound: SoundMode,
    private val zoom: PictureZoom,
    private val subtitleDelay: (Long) -> Long,
    accent: Int,
    private val clock: View?,
    hasNext: Boolean,
    private val seek: (Int) -> Unit,
    private val leave: (Boolean) -> Unit,
) : Controls {
    init {
        // (Lumen on a TV: Live TV's glass buttons, opening out to their names, in place of the square ones)
        if (GlassPill.wanted(activity)) GlassPill.swapAll(
            activity.findViewById(R.id.controls),
            listOf(R.id.ctl_back, R.id.ctl_play, R.id.ctl_rewind, R.id.ctl_forward, R.id.ctl_next, R.id.ctl_streams, R.id.ctl_stats, R.id.ctl_picture, R.id.ctl_speed, R.id.ctl_more, R.id.ctl_subtitles, R.id.ctl_audio),
        )
    }

    private val root: View = activity.findViewById(R.id.controls)
    private val panel: View = activity.findViewById(R.id.panel)
    private val panelTitle: TextView = activity.findViewById(R.id.panel_title)
    private val panelRows: LinearLayout = activity.findViewById(R.id.panel_rows)
    private val line: SeekLine = activity.findViewById(R.id.seek_line)
    private val play: View = activity.findViewById(R.id.ctl_play)
    private val timeNow: TextView = activity.findViewById(R.id.time_now)
    private val timeLeft: TextView = activity.findViewById(R.id.time_left)
    private val handler = Handler(Looper.getMainLooper())
    private var opener: View? = null
    private var lastFocus: View = play
    private var stats: TextView? = null

    private val hide = Runnable { if (!panelOpen) hide() }
    private val tick = object : Runnable {
        override fun run() {
            paint()
            handler.postDelayed(this, 500)
        }
    }

    private val buttons = listOf(R.id.ctl_play, R.id.ctl_rewind, R.id.ctl_forward, R.id.ctl_next, R.id.ctl_streams, R.id.ctl_stats, R.id.ctl_picture, R.id.ctl_speed, R.id.ctl_more, R.id.ctl_subtitles, R.id.ctl_audio)
        .map { activity.findViewById<View>(it) }

    override val visible get() = root.visibility == View.VISIBLE
    override val panelOpen get() = panel.visibility == View.VISIBLE

    init {
        line.accent = accent
        click(R.id.ctl_back) { leave(false) }
        click(R.id.ctl_play) { exo.playWhenReady = !exo.playWhenReady; paint() }
        click(R.id.ctl_rewind) { seek(-1); paint() }
        click(R.id.ctl_forward) { seek(+1); paint() }
        click(R.id.ctl_next) { leave(true) }
        activity.findViewById<View>(R.id.ctl_next).visibility = if (hasNext) View.VISIBLE else View.GONE
        click(R.id.ctl_streams) { showStreams(it) }
        click(R.id.ctl_stats) { showStats(it) }
        click(R.id.ctl_picture) { showPicture(it) }
        click(R.id.ctl_speed) { showSpeed(it) }
        click(R.id.ctl_subtitles) { showTracks(it, C.TRACK_TYPE_TEXT, "Subtitles") }
        click(R.id.ctl_audio) { showTracks(it, C.TRACK_TYPE_AUDIO, "Audio") }
        // Lumen: fewer buttons. No speed; Streams, Stats and Picture open out from More, Subtitles and Audio stay
        if (GlassPill.wanted(activity)) {
            // (the TV: every button out at once, no More to open; no speed)
            activity.findViewById<View>(R.id.ctl_speed).visibility = View.GONE
            activity.findViewById<View>(R.id.ctl_more).visibility = View.GONE
            listOf(R.id.ctl_streams, R.id.ctl_stats, R.id.ctl_picture).forEach { activity.findViewById<View>(it).visibility = View.VISIBLE }
            // (the name and episode go above the seek bar, at the left as Apple TV has them: the buttons along the bottom
            // have the whole width, and one opening out never runs into them)
            val titles = activity.findViewById<LinearLayout>(R.id.controls_title)
            (titles.parent as? ViewGroup)?.removeView(titles)
            titles.gravity = Gravity.START
            titles.findViewById<TextView>(R.id.title).apply { maxWidth = dp(900); setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f) }
            titles.findViewById<TextView>(R.id.subtitle).apply { maxWidth = dp(900); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f) }
            activity.findViewById<LinearLayout>(R.id.controls_bottom).addView(titles, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        } else if (Phone.ownsKeys()) {
            val tucked = listOf(R.id.ctl_streams, R.id.ctl_stats, R.id.ctl_picture).map { activity.findViewById<View>(it) }
            activity.findViewById<View>(R.id.ctl_speed).visibility = View.GONE
            tucked.forEach { it.visibility = View.GONE }
            activity.findViewById<View>(R.id.ctl_more).visibility = View.VISIBLE
            click(R.id.ctl_more) {
                val open = tucked.first().visibility != View.VISIBLE
                tucked.forEach { v -> v.visibility = if (open) View.VISIBLE else View.GONE }
                // (the name and episode in the middle step aside while they're out: the three buttons ran over them)
                activity.findViewById<View>(R.id.controls_title).animate().alpha(if (open) 0f else 1f).setDuration(200L).start()
                chainFocus()
                // (open: on to the first of them, to the left)
                if (open) tucked.first().requestFocus()
            }
        }
        // Phones: a tap shows or hides them, and the bar can be touched
        playerView.setOnClickListener { if (visible) hide() else show() }
        root.setOnClickListener { hide() }
        line.setOnTouchListener { view, event ->
            val duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return@setOnTouchListener false
            exo.seekTo((duration * (event.x / view.width).coerceIn(0f, 1f)).toLong())
            paint()
            poke()
            true
        }
        line.setOnKeyListener { _, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { seek(-1); paint(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seek(+1); paint(); true }
                else -> false
            }
        }
    }

    /** Upright on a phone: the title moves above the buttons, and they share the width */
    override fun fit(widthDp: Int, upright: Boolean) {
        val shown = buttons.count { it.visibility != View.GONE }
        val size = dp(minOf(52, (widthDp - 16) / shown - 2))
        for (button in buttons) {
            if (button is GlassPill) continue
            button.layoutParams = (button.layoutParams as ViewGroup.MarginLayoutParams).apply { width = size; height = size; marginEnd = dp(if (upright) 2 else 4) }
            button.setPadding(size / 4, size / 4, size / 4, size / 4)
        }
        val row = activity.findViewById<ViewGroup>(R.id.controls_row)
        val titles = activity.findViewById<View>(R.id.controls_title)
        row.setPadding(0, if (upright) dp(46) else 0, 0, 0)
        if (titles.layoutParams is android.widget.FrameLayout.LayoutParams) titles.layoutParams = (titles.layoutParams as android.widget.FrameLayout.LayoutParams).apply { gravity = if (upright) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER; topMargin = if (upright) dp(-44) else 0 }
        val side = dp(if (upright) 12 else 56)
        // (the seek bar gets the room when it's narrow)
        for (id in listOf(R.id.time_now, R.id.time_left)) activity.findViewById<TextView>(id).minWidth = dp(if (upright) 44 else 72)
        activity.findViewById<View>(R.id.controls_bottom).setPadding(side, 0, side, dp(26))
        panel.layoutParams = (panel.layoutParams as android.widget.FrameLayout.LayoutParams).apply { width = minOf(dp(340), dp(widthDp - 24)); marginEnd = if (upright) dp(12) else dp(56); bottomMargin = dp(if (upright) 170 else 104) }
    }

    private fun click(id: Int, action: (View) -> Unit) {
        activity.findViewById<View>(id).apply {
            setOnClickListener { action(it) }
            if (this is GlassPill) onFocus = { has -> if (has) lastFocus = this }
            else setOnFocusChangeListener { view, has -> if (has) lastFocus = view }
        }
    }

    /**
     * The buttons along the bottom in order, each told its neighbours: Right from the last of the left-hand ones goes
     * across to the first on the right (the remote went up onto the seek bar, and started scrubbing), and the ends stay put
     */
    private fun chainFocus() {
        val order = listOf(R.id.ctl_play, R.id.ctl_rewind, R.id.ctl_forward, R.id.ctl_next, R.id.ctl_streams, R.id.ctl_stats, R.id.ctl_picture, R.id.ctl_speed, R.id.ctl_more, R.id.ctl_subtitles, R.id.ctl_audio)
            .map { activity.findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }
        order.forEachIndexed { i, v ->
            v.nextFocusLeftId = (order.getOrNull(i - 1) ?: v).id
            v.nextFocusRightId = (order.getOrNull(i + 1) ?: v).id
            v.nextFocusUpId = R.id.seek_line
            v.nextFocusDownId = v.id
        }
    }

    override fun show() {
        chainFocus()
        if (!visible) {
            root.visibility = View.VISIBLE
            if (clock != null) clock.visibility = View.VISIBLE
            // Subtitles sit above the controls while they're up
            playerView.subtitleView?.translationY = -dp(if (activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) 0 else 110).toFloat()
            handler.post(tick)
            (if (lastFocus.isShown) lastFocus else play).requestFocus()
        }
        poke()
    }

    /** Pressing anything keeps them up a while longer */
    override fun poke() {
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, HIDE_AFTER_MS)
    }

    override fun hide() {
        closePanel()
        root.visibility = View.GONE
        clock?.visibility = View.GONE
        playerView.subtitleView?.translationY = 0f
        handler.removeCallbacks(tick)
        handler.removeCallbacks(hide)
        playerView.requestFocus()
    }

    override fun release() = handler.removeCallbacksAndMessages(null)

    fun paint() {
        val icon = if (exo.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play
        when (val p = play) {
            is GlassPill -> { p.setIcon(icon); p.setLabel(if (exo.playWhenReady) "Pause" else "Play") }
            is ImageButton -> p.setImageResource(icon)
        }
        val duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        // (only when they've changed: each setting of them lays the controls out again)
        say(timeNow, time(exo.currentPosition))
        say(timeLeft, if (duration > 0) "-" + time(duration - exo.currentPosition) else "--:--")
        line.played = if (duration > 0) exo.currentPosition.toFloat() / duration else 0f
        line.loaded = if (duration > 0) exo.bufferedPosition.toFloat() / duration else 0f
        stats?.let { say(it, statsText()) }
    }

    private fun say(view: TextView, text: String) { if (view.text.toString() != text) view.text = text }

    private fun time(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000).toInt()
        val h = total / 3600
        val m = total / 60 % 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** The remote stays inside an open menu: up and down move through it, sideways does nothing */
    override fun panelKey(code: Int): Boolean {
        if (!panelOpen) return false
        val rows = (0 until panelRows.childCount).map { panelRows.getChildAt(it) }.filter { it.isFocusable }
        val at = rows.indexOf(panelRows.findFocus())
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> rows.getOrNull(at - 1)?.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> rows.getOrNull(at + 1)?.requestFocus()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (rows.getOrNull(at)?.tag == LIP_SYNC) {
                    LipSync.shift(activity, if (code == KeyEvent.KEYCODE_DPAD_LEFT) -LipSync.STEP_MS else +LipSync.STEP_MS)
                    lipSyncText?.invoke()
                    poke()
                }
            }
            else -> return false
        }
        return true
    }

    override fun closePanel(): Boolean {
        if (!panelOpen) return false
        panel.visibility = View.GONE
        streamsFor++
        stats = null
        panelRows.removeAllViews()
        opener?.requestFocus()
        poke()
        return true
    }

    private fun openPanel(from: View, title: String, wide: Boolean = false) {
        streamsFor++
        // (the streams' names and facts need more room than a menu's choices)
        val widthDp = activity.resources.configuration.screenWidthDp
        panel.layoutParams = (panel.layoutParams as android.widget.FrameLayout.LayoutParams).apply { width = minOf(dp(if (wide) 520 else 340), dp(widthDp - 24)) }
        opener = from
        panelTitle.text = title
        panelRows.removeAllViews()
        panel.visibility = View.VISIBLE
    }

    private fun heading(text: String) = TextView(activity).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(Color.argb(153, 255, 255, 255))
        setPadding(dp(12), dp(12), dp(12), dp(4))
        panelRows.addView(this)
    }

    private fun row(text: String, on: Boolean, keepOpen: Boolean = false, action: () -> Unit): TextView = TextView(activity).apply {
        this.text = if (on) "✓  $text" else text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(42)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        setBackgroundResource(R.drawable.panel_row)
        setTextColor(if (on) Color.WHITE else Color.argb(204, 255, 255, 255))
        isFocusable = true
        setOnFocusChangeListener { view, has ->
            (view as TextView).setTextColor(if (has) Color.BLACK else if (on) Color.WHITE else Color.argb(204, 255, 255, 255))
        }
        setOnClickListener { action(); if (!keepOpen) closePanel() }
        panelRows.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        tag = if (on) "on" else null
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private fun focusFirst() {
        val rows = (0 until panelRows.childCount).map { panelRows.getChildAt(it) }.filter { it.isFocusable }
        (rows.firstOrNull { it.tag == "on" } ?: rows.firstOrNull())?.requestFocus()
    }

    /** The streams being listed: changes when the panel closes or opens again, so a late answer is dropped */
    private var streamsFor = 0

    /** Lumen: the other streams of what's playing; choosing one plays it from here */
    private fun showStreams(from: View) {
        openPanel(from, "Streams", wide = true)
        val mine = streamsFor
        val waiting = TextView(activity).apply {
            text = "Finding streams…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.argb(204, 255, 255, 255))
            setPadding(dp(12), dp(8), dp(12), dp(10))
            isFocusable = true
        }
        panelRows.addView(waiting)
        waiting.requestFocus()
        activity.loadStreams { list ->
            if (mine != streamsFor || !panelOpen) return@loadStreams
            panelRows.removeAllViews()
            if (list.isNullOrEmpty()) {
                panelRows.addView(TextView(activity).apply {
                    text = if (list == null) "Couldn't get the streams just now" else "No other streams"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(Color.argb(204, 255, 255, 255))
                    setPadding(dp(12), dp(8), dp(12), dp(10))
                    isFocusable = true
                }.also { it.requestFocus() })
                return@loadStreams
            }
            for (alt in list) streamRow(alt)
            // (on the playing one, else the first)
            val rows = (0 until panelRows.childCount).map { panelRows.getChildAt(it) }.filter { it.isFocusable }
            (rows.firstOrNull { it.tag == "on" } ?: rows.firstOrNull())?.requestFocus()
        }
    }

    private fun streamRow(alt: StreamAlt) {
        TextView(activity).apply {
            val facts = (if (alt.playing) listOf("Playing") else emptyList()) + alt.facts.takeIf { it.isNotEmpty() }.let { listOfNotNull(it) }
            val second = facts.joinToString(" · ")
            text = android.text.SpannableStringBuilder(alt.title).apply {
                if (second.isNotEmpty()) {
                    append("\n")
                    val from = length
                    append(second)
                    setSpan(android.text.style.RelativeSizeSpan(0.8f), from, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(42)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackgroundResource(R.drawable.panel_row)
            setTextColor(if (alt.playing) Color.WHITE else Color.argb(204, 255, 255, 255))
            isFocusable = true
            setOnFocusChangeListener { view, has ->
                (view as TextView).setTextColor(if (has) Color.BLACK else if (alt.playing) Color.WHITE else Color.argb(204, 255, 255, 255))
            }
            setOnClickListener {
                closePanel()
                activity.switchStream(alt)
            }
            panelRows.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            tag = if (alt.playing) "on" else null
        }
    }

    private fun showSpeed(from: View) {
        openPanel(from, "Playback speed")
        for (speed in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) {
            row(if (speed == 1f) "Normal" else "${speed}x", exo.playbackParameters.speed == speed) { exo.setPlaybackSpeed(speed) }
        }
        focusFirst()
    }

    private fun showPicture(from: View) {
        openPanel(from, "Picture & sound")
        heading("Picture")
        val modes = listOf(
            "Fit" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
            "Crop" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            "Stretch" to AspectRatioFrameLayout.RESIZE_MODE_FILL,
        )
        for ((name, mode) in modes) row(name, playerView.resizeMode == mode) { playerView.resizeMode = mode }
        heading("Zoom")
        val zooms = listOfNotNull("off" to "Off", ("auto" to "Remove black bars").takeIf { zoom.canMeasure }, "1.1" to "110%", "1.25" to "125%", "1.33" to "133%")
        for ((value, name) in zooms) row(name, zoom.mode == value) { zoom.set(value) }
        heading("Sound")
        for (mode in SoundMode.MODES) row(mode.label, sound.mode === mode) { sound.mode = mode }
        // (for a TV or sound system whose sound runs behind or ahead of the picture: kept for this TV, both players)
        lipSyncRow()
        focusFirst()
    }

    /**
     * Lip sync as Live TV has it: one row, Left brings the sound sooner, Right makes it later, OK puts it back in time; it
     * says where it is, and the arrows show while the remote is on it
     */
    private fun lipSyncRow() {
        lateinit var line: TextView
        fun text(focused: Boolean) {
            val label = LipSync.label(LipSync.ms)
            line.text = android.text.SpannableStringBuilder("Lip sync\n").apply {
                val from = length
                append(if (focused) "◀ sooner   $label   later ▶" else label)
                setSpan(android.text.style.RelativeSizeSpan(0.8f), from, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        line = row("Lip sync", false, keepOpen = true) { LipSync.set(activity, 0L); text(true) }
        line.tag = LIP_SYNC
        val colour = line.onFocusChangeListener
        line.setOnFocusChangeListener { v, has -> colour?.onFocusChange(v, has); text(has) }
        text(false)
        lipSyncText = { text(line.isFocused) }
    }

    /** Repaints the lip sync row after Left or Right */
    private var lipSyncText: (() -> Unit)? = null

    private fun englishOrUnsaid(code: String?): Boolean {
        if (code.isNullOrEmpty()) return true
        val three = runCatching { java.util.Locale(code.substringBefore('-').substringBefore('_')).isO3Language }.getOrDefault(code).lowercase()
        return three == "eng" || three == "und"
    }

    private fun showTracks(from: View, type: Int, title: String) {
        openPanel(from, title)
        val groups = exo.currentTracks.groups.filter { it.type == type }
        // (subtitles left chosen but hidden after a go back count as off)
        val hidden = type == C.TRACK_TYPE_TEXT && activity.subtitlesHidden
        val anySelected = groups.any { it.isSelected } && !hidden
        if (type == C.TRACK_TYPE_TEXT && anySelected) {
            heading("Timing")
            val shown = { ms: Long -> panelTitle.text = if (ms == 0L) "Subtitles" else "Subtitles · %+.2f s".format(ms / 1000f) }
            shown(subtitleDelay(0))
            row("Show 0.25 s earlier", false, keepOpen = true) { shown(subtitleDelay(-250)) }
            row("Show 0.25 s later", false, keepOpen = true) { shown(subtitleDelay(+250)) }
        }
        if (type == C.TRACK_TYPE_TEXT) {
            if (anySelected) heading("Track")
            row("Off", !anySelected) {
                // (hidden already: left as it is, nothing to stop the film for)
                if (!hidden) exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type).setTrackTypeDisabled(type, true).build()
            }
        }
        var number = 0
        for (group in groups) for (i in 0 until group.length) {
            val supported = group.isTrackSupported(i)
            // (a sound track that can't play stays listed, so it's clear why there's no sound)
            if (!supported && type != C.TRACK_TYPE_AUDIO) continue
            val format = group.getTrackFormat(i)
            // (Lumen: English subtitles only, and a file's own tracks that don't say)
            if (type == C.TRACK_TYPE_TEXT && com.notdxbi.dxbi.tv.Phone.ownsKeys() && !englishOrUnsaid(format.language)) continue
            // (no foreign dubs for a film made in English: only its own sound, and commentaries; the one playing stays listed)
            if (type == C.TRACK_TYPE_AUDIO && activity.filmLanguage == "English" && !group.isTrackSelected(i) && (isDub(format) || !englishOrUnsaid(format.language))) continue
            number++
            val name = format.label ?: format.language?.let { java.util.Locale.forLanguageTag(it).displayLanguage }?.takeIf { it.isNotEmpty() } ?: "Track $number"
            val channels = if (type == C.TRACK_TYPE_AUDIO && format.channelCount > 0) " · ${channelName(format.channelCount)}" else ""
            val kind = if (type == C.TRACK_TYPE_AUDIO) audioKind(format.sampleMimeType) else ""
            if (!supported) {
                row("$name$channels$kind · can't play here", false) {}
                continue
            }
            row(name + channels + kind, group.isTrackSelected(i) && !hidden) {
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                    .build()
                if (type == C.TRACK_TYPE_TEXT) activity.subtitlesChosen()
            }
        }
        if (number == 0 && type == C.TRACK_TYPE_AUDIO) row("No other audio", false) {}
        focusFirst()
    }

    private fun audioKind(mime: String?) = when (mime) {
        MimeTypes.AUDIO_AC3 -> " · Dolby Digital"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> " · Dolby Digital+"
        MimeTypes.AUDIO_TRUEHD -> " · TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> " · DTS"
        else -> ""
    }

    private fun channelName(count: Int) = when (count) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count channels"
    }

    private fun showStats(from: View) {
        openPanel(from, "Stream stats")
        val text = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.35f)
            setPadding(dp(12), 0, dp(12), dp(10))
            fontFeatureSettings = "tnum"
            isFocusable = true
        }
        panelRows.addView(text)
        stats = text
        text.requestFocus()
        paint()
    }

    private fun statsText(): String {
        val video = exo.videoFormat
        val audio = exo.audioFormat
        fun codec(mime: String?) = mime?.substringAfter('/')?.removePrefix("x-")?.uppercase() ?: "—"
        val lines = mutableListOf<String>()
        lines += "Picture  " + (if (video != null) "${video.width} × ${video.height}" else "—")
        lines += "Video  " + codec(video?.sampleMimeType) + hdrName(exo, video) + (video?.frameRate?.takeIf { it > 0 }?.let { " · %.0f fps".format(it) } ?: "")
        lines += "Audio  " + codec(audio?.sampleMimeType) + (audio?.channelCount?.takeIf { it > 0 }?.let { " · " + channelName(it) } ?: "")
        (video?.bitrate?.takeIf { it > 0 })?.let { lines += "Bitrate  %.1f Mbps".format(it / 1_000_000f) }
        lines += "Buffered  %.0f s".format(exo.totalBufferedDuration / 1000f)
        return lines.joinToString("\n")
    }

    private companion object {
        const val HIDE_AFTER_MS = 6000L
        private const val LIP_SYNC = "lipsync"
    }
}
