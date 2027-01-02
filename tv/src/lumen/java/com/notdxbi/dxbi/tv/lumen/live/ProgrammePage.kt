package com.notdxbi.dxbi.tv.lumen.live

import coil3.request.transformations
import androidx.compose.material.icons.filled.Movie
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.notdxbi.dxbi.tv.live.LiveReminders
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.lumen.Action
import com.notdxbi.dxbi.tv.lumen.ActionMenu
import com.notdxbi.dxbi.tv.lumen.Dx
import kotlinx.coroutines.delay
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.GuideChannelRow

/** "60 minutes", "1 hr 5 min" */
internal fun spanText(ms: Long): String {
    val mins = (ms / 60_000L).coerceAtLeast(1L)
    return when {
        mins < 60 -> if (mins == 1L) "1 minute" else "$mins minutes"
        mins % 60 == 0L -> "${mins / 60} hr"
        else -> "${mins / 60} hr ${mins % 60} min"
    }
}

/** "14:05 – 16:10 · Ends in 60 minutes" (or Starts in, or the day it's on) */
internal fun programmeWhen(p: EpgProgramme, nowMs: Long): String {
    val range = "${LiveTimeFormat.formatTime24h(p.startMs)} – ${LiveTimeFormat.formatTime24h(p.endMs)}"
    val rel = when {
        p.isOnAt(nowMs) -> "Ends in ${spanText(p.endMs - nowMs)}"
        p.startMs > nowMs && p.startMs - nowMs < 12 * 3_600_000L -> "Starts in ${spanText(p.startMs - nowMs)}"
        p.startMs > nowMs -> LiveTimeFormat.formatDayHeader(p.startMs)
        else -> "Finished"
    }
    return "$range · $rel"
}

/**
 * The guide's top, as Home's billboard: the programme's picture fills the top of the screen behind (see [GuideBackdrop]),
 * and over it the title, one plain line of when and where, and two lines about it. While a channel plays, that live picture
 * sits at the right.
 */
@Composable
internal fun GuideHeader(
    selection: HeroSelection,
    nowMs: Long,
    leading: (@Composable () -> Unit)?,
    onArtworkError: (String?, EpgProgramme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enrichments = when (selection) {
        is HeroSelection.Programme -> selection.enrichment
        is HeroSelection.Channel -> selection.enrichment
        else -> null
    }
    val (prog, channelName, _, _) = when (selection) {
        is HeroSelection.Programme -> Quad(selection.programme, selection.row.guideChannel.name, selection.row.logoUrl, selection.row.linkedChannel?.id ?: selection.row.guideChannel.id)
        is HeroSelection.Channel -> Quad(selection.nowProgramme, selection.channel.name, tileLogoFor(selection.channel), selection.channel.id)
        else -> Quad(null, null, null, null)
    }
    // (shorter than the picture of a playing channel, so more rows show)
    Row(modifier.fillMaxWidth().height(if (leading != null) MINI_H else 104.dp).padding(horizontal = Dx.Gutter), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        // (the playing channel's picture sits at the left, clear of the programme's artwork)
        if (leading != null) Box(Modifier.size(MINI_W, MINI_H)) { leading() }
        Box(Modifier.weight(1f)) {
        Column(Modifier.widthIn(max = 640.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (selection) {
                is HeroSelection.Empty -> {
                    Text(selection.title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(selection.subtitle, fontSize = 13.sp, color = Dx.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                else -> {
                    Text(prog?.title ?: channelName.orEmpty(), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(prog?.let { programmeWhen(it, nowMs) }, channelName).joinToString(" · "),
                        style = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.7f), fontFeatureSettings = "tnum"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val about = enrichments?.description?.takeIf { it.isNotBlank() } ?: prog?.description?.takeIf { it.isNotBlank() }
                    if (about != null) Text(about, fontSize = 13.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = 0.82f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        }
    }
}

/**
 * The picture of the programme the remote is on, across the top of the guide behind the page's name and the header: it
 * fades to black to the left and below, so the words and the rows read on black as on Home. It eases from one picture
 * to the next as the remote moves.
 */
@Composable
internal fun GuideBackdrop(
    selection: HeroSelection,
    onArtworkError: (String?, EpgProgramme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (prog, chName, _, chId) = when (selection) {
        is HeroSelection.Programme -> Quad(selection.programme, selection.row.guideChannel.name, selection.row.logoUrl, selection.row.linkedChannel?.id ?: selection.row.guideChannel.id)
        is HeroSelection.Channel -> Quad(selection.nowProgramme, selection.channel.name, tileLogoFor(selection.channel), selection.channel.id)
        else -> Quad(null, null, null, null)
    }
    val art = guideArt(selection)
    // (no picture: a soft glow in the channel's own colours instead, easing from one channel's to the next's)
    val tween = androidx.compose.animation.core.tween<Color>(Dx.Slow)
    val glowA by androidx.compose.animation.animateColorAsState(chName?.let { channelWashColour(it) } ?: Color.Transparent, tween, label = "glow-a")
    val glowB by androidx.compose.animation.animateColorAsState(chName?.let { channelBrandColour(it) } ?: Color.Transparent, tween, label = "glow-b")
    val glow by androidx.compose.animation.core.animateFloatAsState(if (art == null && chName != null) 1f else 0f, androidx.compose.animation.core.tween(Dx.Slow), label = "glow")
    Box(modifier.fillMaxWidth().height(290.dp)) {
        if (glow > 0.01f) Box(
            Modifier.fillMaxSize().drawBehind {
                // a bright core off to the right where the picture would be, the brand colour wide behind it, and a wash to the left
                drawRect(Brush.radialGradient(0f to glowB.copy(alpha = 0.55f * glow), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(size.width * 0.28f, size.height * 0.1f), radius = size.width * 0.55f))
                drawRect(Brush.radialGradient(0f to glowA.copy(alpha = 0.75f * glow), 0.5f to glowA.copy(alpha = 0.28f * glow), 1f to Color.Transparent, center = androidx.compose.ui.geometry.Offset(size.width * 0.78f, size.height * 0.2f), radius = size.width * 0.5f))
            },
        )
        if (glow > 0.01f) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.4f to Color.Black.copy(alpha = 0.35f), 1f to Dx.Background)))
        androidx.compose.animation.Crossfade(
            targetState = art, animationSpec = androidx.compose.animation.core.tween(Dx.Slow), label = "guide-art",
            modifier = Modifier.fillMaxWidth(GuideArt.WIDTH).fillMaxHeight().align(Alignment.TopEnd),
        ) { url ->
            if (url != null) {
                var failed by remember(url) { mutableStateOf(false) }
                val context = LocalContext.current
                if (!failed) AsyncImage(
                    model = remember(url) { coil3.request.ImageRequest.Builder(context).data(url).transformations(GuideArt).build() },
                    contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                    onError = { failed = true; prog?.let { onArtworkError(chId, it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** The picture behind the guide's top for what's chosen, or null (the channel's colours show instead) */
internal fun guideArt(selection: HeroSelection): String? {
    val (more, prog) = when (selection) {
        is HeroSelection.Programme -> selection.enrichment to selection.programme
        is HeroSelection.Channel -> selection.enrichment to selection.nowProgramme
        else -> null to null
    }
    return more?.backdrop?.takeIf { it.isNotBlank() } ?: prog?.iconUrl?.takeIf { it.isNotBlank() }
}

/**
 * The guide's picture with its fades into the black already in it (dark to the left for the words, and to the foot for the
 * rows), painted once as it loads. Laid over it as layers they were drawn again on every frame the guide moved, a third
 * of all the guide's drawing
 */
private object GuideArt : coil3.transform.Transformation() {
    /** How much of the screen's width it takes, from the right */
    const val WIDTH = 0.8f
    override val cacheKey = "guide-art-1"

    override suspend fun transform(input: android.graphics.Bitmap, size: coil3.size.Size): android.graphics.Bitmap {
        val w = (size.width as? coil3.size.Dimension.Pixels)?.px ?: input.width
        val h = (size.height as? coil3.size.Dimension.Pixels)?.px ?: input.height
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        // (filling the space, its top kept, as ContentScale.Crop from the top)
        val k = maxOf(w / input.width.toFloat(), h / input.height.toFloat())
        val left = (w - input.width * k) / 2f
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.DITHER_FLAG)
        c.drawColor(android.graphics.Color.BLACK)
        c.drawBitmap(input, null, android.graphics.RectF(left, 0f, left + input.width * k, input.height * k), paint)
        fun black(a: Float) = android.graphics.Color.argb((a * 255).toInt(), 0, 0, 0)
        // (the stops are across the whole screen; this is its right [WIDTH])
        fun x(at: Float) = (at - (1f - WIDTH)) / WIDTH
        paint.shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(black(1f), black(0.5f), black(0f), black(0f)), floatArrayOf(0f, x(0.5f), x(0.9f), 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(black(0.35f), black(0.35f), black(1f)), floatArrayOf(0f, 0.4f, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        // (kept in the graphics memory alone, where it's drawn from, rather than there and in the app's too)
        return out.copy(android.graphics.Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out
    }
}

private data class Quad(val a: EpgProgramme?, val b: String?, val c: String?, val d: String?)

/**
 * A programme's page (OK on one still to come, or OK held on any): its picture across the screen, the title top left,
 * then along the bottom one line of when and where, the buttons, and what else is on that channel.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ProgrammePage(
    store: LiveTvStore,
    row: GuideChannelRow,
    programme: EpgProgramme,
    zapChannelIds: List<String>,
    favourite: Boolean,
    onOpenCatchup: (CanonicalChannel) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var prog by remember(programme) { mutableStateOf(programme) }
    val enrichments by store.enrichments.collectAsState()
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000L); nowMs = System.currentTimeMillis() } }
    val linked = row.linkedChannel
    val chId = linked?.id ?: row.guideChannel.id
    LaunchedEffect(prog.id) { store.enrichIfMissing(chId, prog) }
    val more = enrichments[prog.id]
    val art = more?.backdrop?.takeIf { it.isNotBlank() } ?: prog.iconUrl?.takeIf { it.isNotBlank() }
    val about = more?.description?.takeIf { it.isNotBlank() } ?: prog.description?.takeIf { it.isNotBlank() }
    val schedule = remember(row.guideChannel.id, nowMs / 300_000L) {
        store.programmesForWindow(channel = linked, guideChannelId = row.guideChannel.id, fromMs = nowMs, toMs = nowMs + 12 * 3_600_000L)
            .filter { it.endMs > nowMs }.take(12)
    }
    // Lumen has it (a film, or an episode the guide numbers) and has a stream for it: offered as Watch in Lumen
    var inLumen by remember(prog.id) { mutableStateOf<com.notdxbi.dxbi.tv.live.LumenHandoff.Request?>(null) }
    LaunchedEffect(prog.id) {
        val ch = linked ?: return@LaunchedEffect
        if (prog.isLiveSport || Regex("news|sport|weather|live", RegexOption.IGNORE_CASE).containsMatchIn(prog.category.orEmpty())) return@LaunchedEffect
        val found = runCatching { store.findInLumen(ch, prog) }.getOrNull() ?: return@LaunchedEffect
        val imdb = found.imdbId ?: return@LaunchedEffect
        val episode = com.notdxbi.dxbi.tv.live.LumenHandoff.episodeOf(prog.subtitle, prog.title, prog.description)
        val (type, videoId) = when {
            found.mediaType == "movie" -> "movie" to null
            episode != null -> "series" to "$imdb:${episode.first}:${episode.second}"
            else -> return@LaunchedEffect
        }
        val has = kotlinx.coroutines.withTimeoutOrNull(10_000L) { runCatching { store.hasStreams(type, videoId ?: imdb) }.getOrDefault(false) } == true
        if (has) inLumen = com.notdxbi.dxbi.tv.live.LumenHandoff.Request(
            id = imdb, type = type, name = prog.title, background = found.backdrop,
            videoId = videoId, channelId = ch.id, channelName = ch.name,
        )
    }
    val rid = "prog:${row.guideChannel.id}:${prog.startMs}"
    var reminded by remember(rid) { mutableStateOf(LiveReminders.has(rid)) }
    var menu by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(prog.id) { delay(60); runCatching { first.requestFocus() } }
    BackHandler(onBack = onClose)

    val onNow = prog.isOnAt(nowMs)
    val later = prog.startMs > nowMs
    val canCatchup = !later && row.hasCatchup && linked != null

    // (opened by holding OK: that same press is still down, and its repeats and release mustn't press the first button;
    // the page answers OK once it's been let go and pressed again)
    var armed by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
            val select = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
            if (!select || armed) return@onPreviewKeyEvent false
            when {
                e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 -> { armed = true; false }
                e.type == KeyEventType.KeyUp -> { armed = true; true }
                else -> true
            }
        },
    ) {
        if (art != null) {
            AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF22252C), Color.Black))))
            ChannelTile(logoUrl = row.logoUrl, name = row.guideChannel.name, width = 300.dp, height = 168.dp, corner = 18.dp,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 80.dp))
        }
        // the picture darkens towards the bottom and the left, where the words are
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.38f to Color.Transparent, 0.7f to Color.Black.copy(alpha = 0.78f), 1f to Color.Black.copy(alpha = 0.95f))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.55f), 0.55f to Color.Transparent)))

        Text(
            prog.title, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Dx.Gutter, top = Dx.Gutter, end = 300.dp),
        )

        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 12.dp)) {
            Column(Modifier.padding(horizontal = Dx.Gutter).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    listOfNotNull(programmeWhen(prog, nowMs), row.guideChannel.name, prog.subtitle?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Dx.Muted, fontFeatureSettings = "tnum"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (about != null) Text(about, fontSize = 13.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.padding(horizontal = Dx.Gutter).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val watch: () -> Unit = { onClose(); store.playGuideRow(context, row, zapChannelIds = zapChannelIds) }
                // the film pages' own buttons: the first white, the rest round, opening out with their name when chosen
                when {
                    later -> {
                        com.notdxbi.dxbi.tv.lumen.PlayButton(if (reminded) "Reminder set" else "Remind me", {
                            LiveReminders.toggle(context, LiveReminders.Reminder(id = rid, title = prog.title, startMs = prog.startMs, channelId = linked?.id, channelName = row.guideChannel.name))
                            reminded = LiveReminders.has(rid)
                        }, Modifier.focusRequester(first), icon = if (reminded) Icons.Filled.Check else Icons.Filled.Notifications)
                        if (row.isPlayable) com.notdxbi.dxbi.tv.lumen.RoundButton(Icons.Filled.PlayArrow, "Watch channel", watch, expands = true)
                    }
                    onNow -> {
                        com.notdxbi.dxbi.tv.lumen.PlayButton("Watch channel", watch, Modifier.focusRequester(first))
                        if (canCatchup) com.notdxbi.dxbi.tv.lumen.RoundButton(Icons.Filled.Replay, "Watch from start", { onClose(); store.playCatchup(context, linked!!, prog, zapChannelIds = zapChannelIds) }, expands = true)
                    }
                    else -> {
                        if (canCatchup) com.notdxbi.dxbi.tv.lumen.PlayButton("Watch", { onClose(); store.playCatchup(context, linked!!, prog, zapChannelIds = zapChannelIds) }, Modifier.focusRequester(first))
                        if (row.isPlayable) {
                            if (canCatchup) com.notdxbi.dxbi.tv.lumen.RoundButton(Icons.Filled.PlayArrow, "Watch channel", watch, expands = true)
                            else com.notdxbi.dxbi.tv.lumen.PlayButton("Watch channel", watch, Modifier.focusRequester(first))
                        }
                    }
                }
                inLumen?.let { req ->
                    com.notdxbi.dxbi.tv.lumen.RoundButton(Icons.Filled.Movie, "Watch in Lumen", {
                        onClose()
                        // (from the start, in Lumen's picture; when it ends Lumen offers this channel again)
                        com.notdxbi.dxbi.tv.live.LumenHandoff.startMsOnce = 0L
                        com.notdxbi.dxbi.tv.live.LumenHandoff.returnTo = req.channelId to req.channelName
                        com.notdxbi.dxbi.tv.live.LumenHandoff.pending.value = req
                        // (the channel playing in the corner stops: Lumen's film takes over the screen and the sound)
                        com.notdxbi.dxbi.tv.live.LiveMiniPlayer.stop(store)
                    }, expands = true)
                }
                com.notdxbi.dxbi.tv.lumen.RoundButton(Icons.Filled.MoreHoriz, "More", { menu = true },
                    if (later || onNow || canCatchup || row.isPlayable) Modifier else Modifier.focusRequester(first), expands = true)
                Spacer(Modifier.weight(1f))
                ChannelTile(logoUrl = row.logoUrl, name = row.guideChannel.name, width = 86.dp, height = 48.dp, corner = 8.dp)
            }
            if (schedule.size > 1) {
                Spacer(Modifier.height(20.dp))
                Text("On ${row.guideChannel.name}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Dx.Gutter))
                // (room above and below for a card to lift into, so its rim isn't cut off)
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.notdxbi.dxbi.tv.lumen.rememberRowScrolling(gutter = Dx.Gutter)) {
                LazyRow(contentPadding = PaddingValues(horizontal = Dx.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    items(schedule, key = { it.id }) { p ->
                        ScheduleCard(p, enrichments[p.id]?.backdrop ?: p.iconUrl, row, here = p.id == prog.id, nowMs = nowMs) { prog = p }
                    }
                }
                }
            }
        }
    }

    if (menu) {
        val actions = buildList {
            if (linked != null) add(Action(if (favourite) "Remove from favourites" else "Add to favourites") { store.toggleFavourite(linked.id) })
            if (row.hasCatchup && linked != null) add(Action("Earlier programmes (catch-up)") { onClose(); onOpenCatchup(linked) })
        }
        if (actions.isEmpty()) menu = false
        else ActionMenu(heading = prog.title, actions = actions, onDismiss = { menu = false })
    }
}

@Composable
private fun ScheduleCard(p: EpgProgramme, art: String?, row: GuideChannelRow, here: Boolean, nowMs: Long, onClick: () -> Unit) {
    // Lumen's own card (as the films on Home): it lifts when chosen, with the glass rim
    Column(Modifier.width(196.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        com.notdxbi.dxbi.tv.lumen.FocusCard(onClick = onClick, modifier = Modifier.width(196.dp).height(110.dp), corner = 10.dp) {
            Box(Modifier.fillMaxSize().background(Color(0xFF1C1C1F))) {
                var failed by remember(art) { mutableStateOf(false) }
                if (!art.isNullOrBlank() && !failed) {
                    AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = true }, modifier = Modifier.fillMaxSize())
                } else {
                    ChannelTile(logoUrl = row.logoUrl, name = row.guideChannel.name, width = 196.dp, height = 110.dp, corner = 0.dp)
                }
                Text(
                    when { here -> "Showing"; p.isOnAt(nowMs) -> "On now"; else -> LiveTimeFormat.formatTime24h(p.startMs) },
                    style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White, fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(8.dp).background(Color.Black.copy(alpha = 0.65f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Text(p.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (here) Color.White else Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
