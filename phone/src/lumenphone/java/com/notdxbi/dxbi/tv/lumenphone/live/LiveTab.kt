package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.notdxbi.dxbi.tv.live.LiveTvRuntime
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Dx
import com.notdxbi.dxbi.tv.lumenphone.InlineTitle
import com.notdxbi.dxbi.tv.lumenphone.InlineTitleHeight
import com.notdxbi.dxbi.tv.lumenphone.statusBarTop
import com.notdxbi.dxbi.tv.phone.Stremio
import kotlinx.coroutines.delay
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.GuideChannelRow
import java.util.Calendar

internal enum class LivePage(val label: String) { Now("Now"), Guide("Guide"), Sports("Sports") }

/**
 * The TV tab, as the iPhone's TVView has it: Live TV from the profile's providers (added on the TV). Three parts, picked
 * at the top: Now (sport on now, favourites, recently watched, every channel by group), the Guide (a time chosen along the
 * top, each channel's programme then) and Sports. A search under the title finds channels and programmes.
 */
@Composable
fun LiveTab(stremio: Stremio, layout: AppLayout, bottomSpace: Dp) {
    val context = LocalContext.current
    // (Lumen 3: the app's own engine has the account and who's watching, so Live TV needs no sign-in of its own)
    val store = remember { LiveTvRuntime.store(context, stremio.engine) }
    LaunchedEffect(Unit) { store.ensureLoaded() }
    var page by rememberSaveable { mutableStateOf(LivePage.Now) }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    val sources by store.sources.collectAsState()
    val ui by store.uiState.collectAsState()
    val list = rememberLazyListState()
    val collapsed by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 } }

    // (providers: added, switched off and removed here, as on the TV)
    var providers by rememberSaveable { mutableStateOf(false) }
    if (providers) { LiveSettings(store, layout, bottomSpace, onBack = { providers = false }); return }

    group?.let { g ->
        ChannelGroup(store, g, layout, bottomSpace, onBack = { group = null }) { picked = it }
        picked?.let { ProgrammeSheet(store, it, emptyList(), onDismiss = { picked = null }) }
        return
    }

    val header: LazyListScope.() -> Unit = {
        item(key = "title") {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(statusBarTop() + InlineTitleHeight))
                Row(Modifier.fillMaxWidth().padding(start = layout.gutter, end = layout.gutter - 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("TV", color = Dx.Text, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable { providers = true }.padding(8.dp)) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Settings, "Live TV providers", tint = Dx.Text)
                    }
                }
                SearchField(query, { query = it }, "Channels and programmes", Modifier.padding(start = layout.gutter, end = layout.gutter, top = 10.dp))
            }
        }
        item(key = "parts") {
            Box(Modifier.fillMaxWidth().padding(horizontal = layout.gutter, vertical = 14.dp), contentAlignment = Alignment.Center) {
                Segmented(LivePage.entries.map { it.label }, page.ordinal) { page = LivePage.entries[it] }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        val searching = query.isNotBlank()
        if (page == LivePage.Sports && !searching && sources.isNotEmpty()) {
            SportsPage(store, layout, bottomSpace, list, header)
        } else LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomSpace + 30.dp)) {
            header()
            when {
                searching -> searchResults(store, query.trim(), layout) { picked = it }
                sources.isEmpty() && !ui.loading -> item(key = "none") {
                    EmptyNote("No Live TV Yet", "Add your IPTV provider (an Xtream login, M3U link or Stalker portal) and your channels, guide and sport show here, and on your other devices too.") {
                        LiveButton("Add a Provider", onClick = { providers = true })
                    }
                }
                page == LivePage.Now -> nowPage(store, layout, onGroup = { group = it }) { picked = it }
                else -> guidePage(store, layout) { picked = it }
            }
        }
        InlineTitle(if (collapsed) "TV" else "", list)
    }
    picked?.let { ProgrammeSheet(store, it, emptyList(), onDismiss = { picked = null }) }
}

// MARK: - Pieces

@Composable
internal fun rememberMinute(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    return now
}

/** iOS's segmented control: a grey thumb sliding along a dark capsule */
@Composable
internal fun Segmented(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    BoxWithConstraints(
        modifier.widthIn(max = 480.dp).fillMaxWidth().height(32.dp).clip(CircleShape).background(Color(0xFF1C1C1E)).padding(2.dp),
    ) {
        val w = maxWidth / labels.size
        val x by animateDpAsState(w * selected, spring(dampingRatio = 0.82f, stiffness = 520f), label = "thumb")
        Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(CircleShape).background(Color(0xFF5B5B60)))
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, label ->
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null) { onPick(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = Dx.Text, fontSize = 15.sp, fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** iOS's search field: a grey capsule with a magnifier, and a clear button once typed in */
@Composable
internal fun SearchField(text: String, onChange: (String) -> Unit, prompt: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(19.dp)).background(Color(0xFF1C1C1E)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Filled.Search, null, tint = Dx.Muted, modifier = Modifier.size(19.dp))
        BasicTextField(
            value = text, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.weight(1f),
            decorationBox = { inner -> Box { if (text.isEmpty()) Text(prompt, color = Dx.Muted, fontSize = 17.sp, maxLines = 1); inner() } },
        )
        if (text.isNotEmpty()) Icon(Icons.Filled.Cancel, "Clear", tint = Dx.Muted, modifier = Modifier.size(18.dp).clickable { onChange("") })
    }
}

/** A channel's logo on a dark tile (the logos are often white marks, made for dark) */
@Composable
internal fun ChannelLogo(url: String?, name: String, width: Dp = 64.dp, height: Dp = 40.dp) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(Modifier.size(width, height).clip(RoundedCornerShape(8.dp)).background(Color(0xFF292929)), contentAlignment = Alignment.Center) {
        if (!url.isNullOrBlank() && !failed) {
            AsyncImage(url, name, contentScale = ContentScale.Fit, onError = { failed = true }, modifier = Modifier.fillMaxSize().padding(6.dp))
        } else {
            Text(name, color = Dx.Text, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(4.dp))
        }
    }
}

internal fun logoOf(ch: CanonicalChannel): String? = ch.logoUrl?.takeIf { it.isNotBlank() } ?: tileLogoFor(ch)

/** How far through a programme it is: a thin white line */
@Composable
internal fun LiveProgress(value: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape).background(Color.White))
    }
}

private fun EpgProgramme.progress(now: Long) = ((now - startMs).toFloat() / (endMs - startMs).coerceAtLeast(1L))
private fun EpgProgramme.isOn(now: Long) = startMs <= now && endMs > now
private fun EpgProgramme.times() = LiveTime.range(startMs, endMs)

/** A channel as a card: its logo, what's on and how far through */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelCard(ch: CanonicalChannel, now: EpgProgramme?, nowMs: Long, width: Dp, onClick: () -> Unit, onLong: () -> Unit) {
    Column(
        Modifier.width(width).height(width * 0.62f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1C1C))
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(12.dp),
    ) {
        ChannelLogo(logoOf(ch), ch.name, 84.dp, 48.dp)
        Spacer(Modifier.weight(1f))
        Text(now?.title ?: ch.name, color = Dx.Text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (now != null) {
            LiveProgress(now.progress(nowMs), Modifier.padding(top = 6.dp))
            Text("${((now.endMs - nowMs) / 60_000L).coerceAtLeast(0)} min left", color = Dx.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** A channel in a list: logo, what's on now (with how far through) and what's next */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelLine(store: LiveTvStore, ch: CanonicalChannel, nowMs: Long, favourite: Boolean, layout: AppLayout, onClick: () -> Unit, onLong: () -> Unit) {
    val (cur, next) = remember(ch.id, nowMs / 60_000) { store.nowAndNext(ch, nowMs) }
    LaunchedEffect(ch.id, cur == null) { if (cur == null) store.fetchChannelEpgIfMissing(ch) }
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = layout.gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ChannelLogo(logoOf(ch), ch.name)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(cur?.title ?: ch.name, color = Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (cur != null) LiveProgress(cur.progress(nowMs), Modifier.widthIn(max = 140.dp))
            Text(next?.let { "Then ${LiveTime.hm(it.startMs)} ${it.title}" } ?: ch.name, color = Dx.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (favourite) Icon(Icons.Filled.Star, null, tint = Dx.Muted, modifier = Modifier.size(14.dp))
    }
}

// MARK: - Now

private fun LazyListScope.nowPage(store: LiveTvStore, layout: AppLayout, onGroup: (String) -> Unit, onPick: (Picked) -> Unit) {
    item(key = "now") {
        val context = LocalContext.current
        val channels by store.channels.collectAsState()
        val ui by store.uiState.collectAsState()
        val sport by store.liveSportsNow.collectAsState()
        val favs by store.favourites.collectAsState()
        val recents by store.recents.collectAsState()
        val categories by store.categories.collectAsState()
        val nowMs = rememberMinute()
        when {
            channels.isEmpty() && (ui.loading || ui.refreshing) -> Row(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                LiveSpinner(Modifier.size(20.dp)); Text("  Finding your channels…", color = Dx.Muted)
            }
            channels.isEmpty() && ui.error != null -> EmptyNote("Live TV Didn't Load", ui.error!!)
            else -> Column {
                @Composable
                fun cards(title: String, list: List<Pair<CanonicalChannel, EpgProgramme?>>, width: Dp) {
                    Column(Modifier.padding(bottom = 28.dp)) {
                        Text(title, color = Dx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = layout.gutter).padding(bottom = 10.dp))
                        LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(list, key = { it.first.id }) { (ch, p) ->
                                ChannelCard(ch, p, nowMs, width, onClick = { store.playLive(context, ch) }, onLong = { onPick(Picked(ch, p)) })
                            }
                        }
                    }
                }
                if (sport.isNotEmpty()) cards("Sport On Now", sport, 240.dp)
                if (favs.isNotEmpty()) cards("Favourites", favs.map { it to store.nowAndNext(it, nowMs).first }, 200.dp)
                if (recents.isNotEmpty()) cards("Recently Watched", recents.take(12).map { it to store.nowAndNext(it, nowMs).first }, 200.dp)
                Column(Modifier.padding(horizontal = layout.gutter)) {
                    Text("All Channels", color = Dx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
                    categories.filter { it.second > 0 }.forEach { (cat, count) ->
                        Row(Modifier.fillMaxWidth().clickable { onGroup(cat.name) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(cat.label, color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("$count", color = Dx.Muted, fontSize = 17.sp)
                            Icon(Icons.Filled.ChevronRight, null, tint = Dx.Faint, modifier = Modifier.padding(start = 4.dp).size(18.dp))
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.16f)))
                    }
                }
            }
        }
    }
}

/** Every channel in a group (Entertainment, Sports, News…) */
@Composable
private fun ChannelGroup(store: LiveTvStore, group: String, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onPick: (Picked) -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val channels by store.channels.collectAsState()
    val prefs by store.prefs.collectAsState()
    val shown = remember(channels, prefs, group) { channels.filter { it.category.name == group && it.id !in prefs.hiddenChannels } }
    val zap = remember(shown) { shown.map { it.id } }
    val label = shown.firstOrNull()?.category?.label ?: group
    val list = rememberLazyListState()
    val nowMs = rememberMinute()
    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = statusBarTop() + InlineTitleHeight + 4.dp, bottom = bottomSpace + 24.dp)) {
            items(shown, key = { it.id }) { ch ->
                ChannelLine(store, ch, nowMs, ch.id in prefs.favourites, layout,
                    onClick = { store.playLive(context, ch, zapChannelIds = zap) },
                    onLong = { onPick(Picked(ch, store.nowAndNext(ch, nowMs).first)) })
            }
        }
        InlineTitle(label, list)
        BackButton(onBack)
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) {
    Box(Modifier.padding(top = statusBarTop(), start = 8.dp).height(InlineTitleHeight), contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Dx.Text, modifier = Modifier.size(20.dp))
        }
    }
}

// MARK: - Guide

private fun halfHours(now: Long): List<Long> {
    val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val m = c.get(Calendar.MINUTE)
    c.set(Calendar.MINUTE, if (m < 30) 30 else 0)
    if (m >= 30) c.add(Calendar.HOUR_OF_DAY, 1)
    return (0 until 48).map { c.timeInMillis + it * 1_800_000L }
}

private fun dayPrefix(t: Long): String {
    val today = Calendar.getInstance()
    val d = Calendar.getInstance().apply { timeInMillis = t }
    val days = (d.get(Calendar.YEAR) * 400 + d.get(Calendar.DAY_OF_YEAR)) - (today.get(Calendar.YEAR) * 400 + today.get(Calendar.DAY_OF_YEAR))
    return when (days) { 0 -> ""; 1 -> "Tomorrow "; else -> java.text.SimpleDateFormat("EEE ", java.util.Locale.UK).format(java.util.Date(t)) }
}

@Composable
private fun TimeChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(if (on) Color.White else Color(0xFF292929)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(text, color = if (on) Color.Black else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

private fun LazyListScope.guidePage(store: LiveTvStore, layout: AppLayout, onPick: (Picked) -> Unit) {
    item(key = "guide") {
        val context = LocalContext.current
        val rows by store.mainGuideRows.collectAsState()
        val prefs by store.prefs.collectAsState()
        val channels by store.channels.collectAsState()
        val version by store.epgVersion.collectAsState()
        val ui by store.uiState.collectAsState()
        val nowMs = rememberMinute()
        var at by rememberSaveable { mutableStateOf<Long?>(null) }
        val whenMs = at ?: nowMs
        val times = remember(nowMs / 1_800_000L) { halfHours(nowMs) }
        val visible = remember(rows, prefs, channels) {
            val playable = rows.filter { it.isPlayable && it.linkedChannel != null && it.linkedChannel!!.id !in prefs.hiddenChannels }
            playable.ifEmpty { if (channels.isEmpty()) emptyList() else rows.filter { it.linkedChannel?.id !in prefs.hiddenChannels } }
        }
        val zap = remember(visible) { visible.mapNotNull { it.linkedChannel?.id } }
        Column {
            LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                item { TimeChip("Now", at == null) { at = null } }
                items(times) { t -> TimeChip(dayPrefix(t) + LiveTime.hm(t), at == t) { at = t } }
            }
            if (visible.isEmpty()) {
                if (ui.loading || ui.refreshing) Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { LiveSpinner() }
                else EmptyNote("No Guide", "The TV guide didn't load. Try again in a moment.")
            }
            visible.forEach { row -> GuideLine(store, row, whenMs, nowMs, version, layout, zap, onPick) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideLine(store: LiveTvStore, row: GuideChannelRow, whenMs: Long, nowMs: Long, version: Long, layout: AppLayout, zap: List<String>, onPick: (Picked) -> Unit) {
    val context = LocalContext.current
    val ch = row.linkedChannel
    val progs = remember(row, version, whenMs / 60_000) {
        store.programmesForWindow(ch, row.guideChannel.id, whenMs - 6 * 3_600_000L, whenMs + 10 * 3_600_000L).sortedBy { it.startMs }
    }
    LaunchedEffect(ch?.id, progs.isEmpty()) { if (ch != null && progs.isEmpty()) store.fetchChannelEpgIfMissing(ch) }
    val p = progs.firstOrNull { it.startMs <= whenMs && it.endMs > whenMs }
    val next = p?.let { cur -> progs.firstOrNull { it.startMs >= cur.endMs } }
    val onNow = p?.isOn(nowMs) == true
    val wide = !layout.compact
    val festiveMarks = com.notdxbi.dxbi.tv.phone.Festive.touches.collectAsState().value.marks
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(
                onClick = { if (onNow && ch != null) store.playGuideRow(context, row, zap) else if (ch != null) onPick(Picked(ch, p)) },
                onLongClick = { if (ch != null) onPick(Picked(ch, p)) },
            )
            .padding(horizontal = layout.gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ChannelLogo(row.logoUrl, row.guideChannel.name)
        Column(Modifier.then(if (wide) Modifier.width(320.dp) else Modifier.weight(1f)), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // Christmas: a gold mark on a Christmas programme
                if (festiveMarks && lumos.engine.ChristmasLook.looksFestive(p?.title)) Icon(Icons.Filled.AcUnit, null, tint = com.notdxbi.dxbi.tv.phone.FestiveGold, modifier = Modifier.size(14.dp))
                Text(p?.title ?: "No information", color = if (p == null) Dx.Muted else Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (p != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.times(), color = Dx.Muted, fontSize = 12.sp)
                if (onNow) LiveProgress(p.progress(nowMs), Modifier.width(60.dp))
            }
            if (next != null && !wide) Text("Then ${next.title}", color = Dx.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // A tablet's width: what's on after, side by side, like a TV guide
        if (wide && next != null && ch != null) {
            Later(next) { onPick(Picked(ch, next)) }
            progs.firstOrNull { it.startMs >= next.endMs }?.let { then -> Later(then) { onPick(Picked(ch, then)) } }
        }
        if (wide) Spacer(Modifier.weight(1f))
        if (ch == null) Text("Not on your providers", color = Dx.Faint, fontSize = 11.sp)
        else if (onNow) Icon(Icons.Filled.PlayCircle, "Watch", tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(30.dp))
    }
    Box(Modifier.padding(start = layout.gutter + 78.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.14f)))
}

@Composable
private fun Later(p: EpgProgramme, onClick: () -> Unit) {
    Row(Modifier.width(220.dp).clickable(onClick = onClick)) {
        Box(Modifier.width(1.dp).height(36.dp).background(Color.White.copy(alpha = 0.12f)))
        Column(Modifier.padding(start = 12.dp)) {
            Text(p.title, color = Dx.Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.times(), color = Dx.Faint, fontSize = 12.sp)
        }
    }
}

// MARK: - Search

private fun LazyListScope.searchResults(store: LiveTvStore, query: String, layout: AppLayout, onPick: (Picked) -> Unit) {
    item(key = "search") {
        val context = LocalContext.current
        val prefs by store.prefs.collectAsState()
        val nowMs = rememberMinute()
        var results by remember { mutableStateOf<lumos.iptv.LiveSearchResults?>(null) }
        LaunchedEffect(query) { delay(250); results = store.search(query) }
        val r = results ?: return@item
        Column {
            if (r.channels.isEmpty() && r.onNow.isEmpty() && r.upcoming.isEmpty()) EmptyNote("No Results for “$query”", "Check the spelling or try a new search.")
            if (r.channels.isNotEmpty()) {
                Text("Channels", color = Dx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = layout.gutter).padding(bottom = 4.dp))
                r.channels.take(30).forEach { ch ->
                    ChannelLine(store, ch, nowMs, ch.id in prefs.favourites, layout, onClick = { store.playLive(context, ch) }, onLong = { onPick(Picked(ch, store.nowAndNext(ch, nowMs).first)) })
                }
            }
            @Composable
            fun programmes(title: String, list: List<Pair<CanonicalChannel, EpgProgramme>>) {
                Text(title, color = Dx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = layout.gutter).padding(top = 18.dp, bottom = 4.dp))
                list.take(25).forEach { (c, p) ->
                    val on = p.isOn(nowMs)
                    Row(
                        Modifier.fillMaxWidth().clickable { if (on) store.playLive(context, c) else onPick(Picked(c, p)) }.padding(horizontal = layout.gutter, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ChannelLogo(logoOf(c), c.name)
                        Column(Modifier.weight(1f)) {
                            Text(p.title, color = Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text((if (on) "Now" else dayPrefix(p.startMs) + LiveTime.hm(p.startMs)) + " · ${c.name}", color = Dx.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (r.onNow.isNotEmpty()) programmes("On Now", r.onNow)
            if (r.upcoming.isNotEmpty()) programmes("Coming Up", r.upcoming)
        }
    }
}
