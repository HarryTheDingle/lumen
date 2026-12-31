package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Dx
import com.notdxbi.dxbi.tv.lumenphone.statusBarTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lumos.iptv.EpgProgramme
import lumos.iptv.GuideChannelRow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val HALF_HOUR = 1_800_000L
private const val DAY = 86_400_000L
private val RowHeight = 70.dp

/** Whether the provider still has a programme that has started, to play from its beginning */
internal fun GuideChannelRow.keeps(p: EpgProgramme, now: Long): Boolean {
    val ch = linkedChannel ?: return false
    return hasCatchup && p.startMs < now && p.startMs > now - ch.maxCatchupDays.coerceAtLeast(1) * DAY
}

/**
 * Where the day is on screen: how far along it's been swiped, and how wide a minute is (pinched wider to read the names, as
 * a video editor's timeline is). Read only as the rows are laid out, so a swipe moves them without drawing them again.
 */
private class Timeline(minute: Float) {
    val x = mutableFloatStateOf(0f)
    /** Pixels */
    val minute = mutableFloatStateOf(minute)
    var length = 0f
    val view = mutableIntStateOf(0)
    fun clamp(v: Float) = v.coerceIn(0f, (length * minute.floatValue - view.intValue).coerceAtLeast(0f))
}

/** The guide: channels down the side, the day along the top. What's on now plays with a tap, and so does what's been, where it's kept */
@Composable
internal fun TvGuide(store: LiveTvStore, layout: AppLayout, bottomSpace: Dp, top: Dp, onPick: (Picked) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val all by store.mainGuideRows.collectAsState()
    val prefs by store.prefs.collectAsState()
    val channels by store.channels.collectAsState()
    val version by store.epgVersion.collectAsState()
    val ui by store.uiState.collectAsState()
    val nowMs = rememberMinute()
    /** Days from today */
    var day by rememberSaveable { mutableIntStateOf(0) }

    val rows = remember(all, prefs, channels) {
        val shown = all.filter { it.linkedChannel?.id !in prefs.hiddenChannels }
        shown.filter { it.isPlayable && it.linkedChannel != null }.ifEmpty { if (channels.isEmpty()) emptyList() else shown }
    }
    val zap = remember(rows) { rows.mapNotNull { it.linkedChannel?.id } }
    // (how far back there's anything to catch up on: what the providers keep, a week at most)
    val back = remember(rows) { rows.maxOfOrNull { if (it.hasCatchup) it.linkedChannel?.maxCatchupDays ?: 0 else 0 }?.coerceIn(0, 7) ?: 0 }

    // (a day runs from six in the morning to six the next; today's goes back at least five hours)
    val window = remember(day, nowMs / HALF_HOUR) {
        fun six(d: Int) = LocalDate.now().plusDays(d.toLong()).atTime(6, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        (if (day == 0) minOf(six(0), (nowMs - 11 * HALF_HOUR) / HALF_HOUR * HALF_HOUR) else six(day)) to six(day + 1)
    }
    val (from, to) = window

    val kept = remember { context.getSharedPreferences("lumen_tv", android.content.Context.MODE_PRIVATE) }
    val px = density.density
    val widths = 2.5f * px..16f * px
    val line = remember { Timeline((kept.getFloat("guide.minute", 4f) * px).coerceIn(widths)) }
    line.length = (to - from) / 60_000f

    var shown by remember { mutableStateOf<Pair<Long, Map<String, List<EpgProgramme>>>?>(null) }
    LaunchedEffect(from, to, rows, version) {
        suspend fun read() = withContext(Dispatchers.Default) {
            rows.associate { r -> r.guideChannel.id to store.programmesForWindow(r.linkedChannel, r.guideChannel.id, from, to).sortedBy { it.startMs } }
        }
        if (rows.isEmpty()) return@LaunchedEffect
        if (day == 0) read().let { had -> if (had.values.any { it.isNotEmpty() }) shown = from to had }
        store.loadGuideDay(from, to)
        shown = from to read()
    }
    val programmes = shown?.takeIf { it.first == from }?.second

    // (today opens at now, with the day so far to its left; another day where its programmes begin: a quarter of the channels', not one odd early one)
    fun opening(): Float {
        val at = if (day == 0) System.currentTimeMillis() / HALF_HOUR * HALF_HOUR else programmes?.values?.mapNotNull { it.firstOrNull()?.startMs }?.sorted()?.let { it.getOrNull(it.size / 4) }?.let { maxOf(it / HALF_HOUR * HALF_HOUR, from) } ?: from
        return (at - from) / 60_000f * line.minute.floatValue
    }
    var opened by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(day, programmes != null, line.view.intValue > 0) {
        if (programmes != null && line.view.intValue > 0 && opened != day) { line.x.floatValue = line.clamp(opening()); opened = day }
    }

    val labels = if (layout.compact) 88.dp else 128.dp
    val labelsPx = with(density) { labels.toPx() }

    Column(Modifier.fillMaxSize().background(Dx.Background).padding(top = top)) {
        Days(day, back, layout) { d ->
            if (d != day) { shown = null; opened = null; day = d }
            else scope.launch { androidx.compose.animation.core.animate(line.x.floatValue, line.clamp(opening())) { v, _ -> line.x.floatValue = v } }
        }
        if (programmes == null || rows.isEmpty()) {
            if (rows.isEmpty() && !ui.loading && !ui.refreshing) EmptyNote("No Guide", "The TV guide didn't load. Try again in a moment.")
            else Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) { LiveSpinner() }
            return@Column
        }
        val swipe = rememberScrollableState { d -> val was = line.x.floatValue; line.x.floatValue = line.clamp(was - d); was - line.x.floatValue }
        Column(
            Modifier.fillMaxSize()
                .onSizeChanged { line.view.intValue = (it.width - labelsPx).toInt(); line.x.floatValue = line.clamp(line.x.floatValue) }
                // Two fingers apart widen the day, together squeeze it; the time between them stays where it is
                .pointerInput(widths, labelsPx) {
                    awaitEachGesture {
                        var stretched = false
                        do {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.count { it.pressed } > 1) {
                                val at = (e.calculateCentroid(useCurrent = true).x - labelsPx).coerceAtLeast(0f)
                                val was = line.minute.floatValue
                                val wide = (was * e.calculateZoom()).coerceIn(widths)
                                if (wide != was) {
                                    val time = (line.x.floatValue + at) / was
                                    line.minute.floatValue = wide
                                    line.x.floatValue = line.clamp(time * wide - at)
                                    stretched = true
                                    if (wide == widths.start || wide == widths.endInclusive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                e.changes.forEach { it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                        if (stretched) kept.edit().putFloat("guide.minute", line.minute.floatValue / px).apply()
                    }
                }
                .scrollable(swipe, Orientation.Horizontal)
                .drawWithContent {
                    drawContent()
                    val at = labelsPx + (nowMs - from) / 60_000f * line.minute.floatValue - line.x.floatValue
                    if (day == 0 && at >= labelsPx) drawRoundRect(LiveRed, Offset(at - 1.dp.toPx(), 26.dp.toPx()), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
                },
        ) {
            Row(Modifier.fillMaxWidth().height(30.dp)) {
                Spacer(Modifier.width(labels))
                Along(line, from, remember(from, to) { (from until to step HALF_HOUR).map { it to it + HALF_HOUR } }, Modifier.fillMaxSize()) { i ->
                    Text(LiveTime.hm(from + i * HALF_HOUR), color = Dx.Muted, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 2.dp, top = 5.dp))
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomSpace + 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(rows, key = { it.guideChannel.id }) { row ->
                    val list = programmes[row.guideChannel.id].orEmpty()
                    Row(Modifier.fillMaxWidth().height(RowHeight)) {
                        // (the logo alone, as the TV's guide has it)
                        ChannelMark(
                            row.logoUrl, row.guideChannel.name,
                            Modifier.width(labels).fillMaxHeight().clickable(enabled = row.linkedChannel != null) { store.playGuideRow(context, row, zap) }
                                .padding(start = if (layout.compact) 14.dp else layout.gutter, end = 12.dp).padding(vertical = 9.dp),
                        )
                        Along(line, from, remember(list) { list.map { it.startMs to it.endMs } }, Modifier.fillMaxSize()) { i ->
                            Programme(row, list[i], nowMs, line, from, onTap = { p, replay ->
                                val ch = row.linkedChannel
                                when {
                                    ch != null && replay -> store.playCatchup(context, ch, p, zap)
                                    ch != null && p.isOnAt(nowMs) -> store.playGuideRow(context, row, zap)
                                    ch != null -> onPick(Picked(ch, p))
                                }
                            }, onHold = { p -> row.linkedChannel?.let { onPick(Picked(it, p)) } })
                        }
                    }
                }
            }
        }
    }
}

/** The days: back as far as there's catch-up, and five on. Today's again goes back to now */
@Composable
private fun Days(day: Int, back: Int, layout: AppLayout, onPick: (Int) -> Unit) {
    val list = rememberLazyListState()
    var first by remember { mutableStateOf(true) }
    val peek = with(LocalDensity.current) { 74.dp.roundToPx() }
    // (a peek of yesterday beside Today: there's a way back)
    LaunchedEffect(day, back) { if (first) list.scrollToItem(day + back, if (back > 0) -peek else 0) else list.animateScrollToItem(day + back, -peek); if (back > 0) first = false }
    LazyRow(state = list, contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
        items((-back..5).toList(), key = { it }) { d ->
            val on = d == day
            Box(
                Modifier.height(44.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.12f)).clickable { onPick(d) }.semantics { selected = on }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (d) { 0 -> "Today"; 1 -> "Tomorrow"; -1 -> "Yesterday"; else -> LocalDate.now().plusDays(d.toLong()).format(DateTimeFormatter.ofPattern("EEEE", Locale.UK)) },
                    color = if (on) Color.Black else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }
    }
}

/** Things laid out by their times ([spans]), only those in sight. One running in from the left keeps its left edge on screen */
@Composable
private fun Along(line: Timeline, from: Long, spans: List<Pair<Long, Long>>, modifier: Modifier, item: @Composable (Int) -> Unit) {
    // (which are in sight, a little either side; asked again as the day moves, drawn again only when the answer changes)
    val near by remember(line, from, spans) {
        derivedStateOf {
            val m = line.minute.floatValue
            val a = from + ((line.x.floatValue - line.view.intValue * 0.25f) / m * 60_000f).toLong()
            val b = from + ((line.x.floatValue + line.view.intValue * 1.25f) / m * 60_000f).toLong()
            val start = spans.indexOfFirst { it.second > a }
            if (start < 0) IntRange.EMPTY else start..spans.indexOfLast { it.first < b }
        }
    }
    // (held as it's drawn, so the measuring below always matches what's there)
    val range = near
    Layout(content = { for (i in range) key(spans[i].first) { Box(propagateMinConstraints = true) { item(i) } } }, modifier = modifier.clipToBounds()) { things, c ->
        val m = line.minute.floatValue; val x = line.x.floatValue
        val placed = things.mapIndexed { n, thing ->
            val s = spans[range.first + n]
            val a = (s.first - from) / 60_000f * m - x
            val b = (s.second - from) / 60_000f * m - x
            thing.measure(Constraints.fixed((b - a).roundToInt().coerceAtLeast(1), c.maxHeight)) to a.roundToInt()
        }
        layout(c.maxWidth, c.maxHeight) { placed.forEach { (p, a) -> p.place(a, 0) } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Programme(row: GuideChannelRow, p: EpgProgramme, nowMs: Long, line: Timeline, from: Long, onTap: (EpgProgramme, Boolean) -> Unit, onHold: (EpgProgramme) -> Unit) {
    val on = p.isOnAt(nowMs)
    val gone = p.endMs <= nowMs
    val replay = gone && row.keeps(p, nowMs)
    Box(
        Modifier.fillMaxSize().padding(end = 3.dp).clip(RoundedCornerShape(12.dp)).background(Color(if (on) 0xFF3B3B3B else 0xFF1B1B1B))
            .combinedClickable(onClickLabel = if (replay) "Play from the start" else null, onLongClick = { onHold(p) }) { onTap(p, replay) }
            .semantics(mergeDescendants = true) { contentDescription = "${p.title}, ${row.guideChannel.name}, ${LiveTime.range(p.startMs, p.endMs)}" },
    ) {
        // (a long programme's name stays in sight as the day is swiped along; no room for words in a five-minute slot)
        Layout(content = {
            Column(Modifier.alpha(if (gone && !replay) 0.4f else 1f)) {
                Text(p.title, color = Dx.Text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (replay) Icon(Icons.Filled.Replay, null, tint = Dx.Muted, modifier = Modifier.size(13.dp))
                    Text(LiveTime.hm(p.startMs), color = Dx.Muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, softWrap = false)
                }
            }
        }, modifier = Modifier.fillMaxSize()) { things, c ->
            val pad = 12.dp.roundToPx()
            val cut = (line.x.floatValue - (p.startMs - from) / 60_000f * line.minute.floatValue).roundToInt().coerceAtLeast(0)
            val room = c.maxWidth - pad * 2
            val left = cut.coerceAtMost((room - 52.dp.roundToPx()).coerceAtLeast(0))
            if (c.maxWidth < 58.dp.roundToPx()) layout(c.maxWidth, c.maxHeight) {}
            else {
                val words = things.first().measure(Constraints(maxWidth = (room - left).coerceAtLeast(0), maxHeight = c.maxHeight))
                layout(c.maxWidth, c.maxHeight) { words.place(pad + left, (c.maxHeight - words.height) / 2) }
            }
        }
    }
}
