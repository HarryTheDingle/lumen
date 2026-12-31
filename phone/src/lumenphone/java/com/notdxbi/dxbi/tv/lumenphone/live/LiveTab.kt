package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateDpAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarBorder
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.notdxbi.dxbi.tv.lumenphone.GlassCircle
import com.notdxbi.dxbi.tv.lumenphone.InlineTitle
import com.notdxbi.dxbi.tv.lumenphone.InlineTitleHeight
import com.notdxbi.dxbi.tv.lumenphone.PlayPill
import com.notdxbi.dxbi.tv.lumenphone.statusBarTop
import com.notdxbi.dxbi.tv.phone.Stremio
import java.util.Calendar
import kotlinx.coroutines.delay
import lumos.engine.LivePages
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.SportsFixture

internal enum class LivePage(val label: String) { Now("Now"), Guide("Guide"), Sports("Sports") }

/**
 * The TV tab, as the iPhone's TVView has it: Live TV from the account's providers (the gear lists them), laid out as the TV
 * app's is: one big picture, then rows to swipe. Three pages, named along the top over the picture: Now (what's on, by
 * channel), the Guide (a grid: channels down the side, the day along the top) and Sports. The magnifying glass finds
 * channels and programmes. Tapping something on now plays it.
 */
@Composable
fun LiveTab(stremio: Stremio, layout: AppLayout, bottomSpace: Dp) {
    val context = LocalContext.current
    // (Lumen 3: the app's own engine has the account and who's watching, so Live TV needs no sign-in of its own)
    val store = remember { LiveTvRuntime.store(context, stremio.engine) }
    LaunchedEffect(Unit) { store.ensureLoaded() }
    var page by rememberSaveable { mutableStateOf(LivePage.Now) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var league by remember { mutableStateOf<Pair<String, List<SportsFixture>>?>(null) }
    var picked by remember { mutableStateOf<Picked?>(null) }
    val sources by store.sources.collectAsState()
    val restored by store.restored.collectAsState()
    val ui by store.uiState.collectAsState()
    val now = rememberLazyListState()
    val sports = rememberLazyListState()
    val found = rememberLazyListState()

    // (providers: added, switched off and removed here, as on the TV)
    var providers by rememberSaveable { mutableStateOf(false) }
    if (providers) { LiveSettings(store, layout, bottomSpace, onBack = { providers = false }); return }

    group?.let { g ->
        ChannelGroup(store, g, layout, bottomSpace, onBack = { group = null }) { picked = it }
        picked?.let { ProgrammeSheet(store, it, emptyList(), onDismiss = { picked = null }) }
        return
    }
    league?.let { (name, matches) -> LeaguePage(store, name, matches, layout, bottomSpace) { league = null }; return }

    fun stopSearching() { searching = false; query = "" }
    BackHandler(enabled = searching) { stopSearching() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Dx.Background)) {
        val hero = heroHeight(layout, maxHeight)
        val below = statusBarTop() + TopBarHeight
        // (scrolled off the picture: the names along the top need something behind them)
        val list = if (page == LivePage.Now) now else sports
        val far = with(LocalDensity.current) { (hero * 0.45f).toPx() }
        val past by remember(list, far) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > far } }
        when {
            searching -> LazyColumn(Modifier.fillMaxSize(), state = found, contentPadding = PaddingValues(top = below + 10.dp, bottom = bottomSpace + 30.dp)) {
                if (query.isNotBlank()) searchResults(store, query.trim(), layout) { picked = it }
            }
            // (Sports needs no provider: replays come from the addons, fixtures from the web)
            sources.isEmpty() && restored && !ui.loading && page != LivePage.Sports -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyNote("No Live TV Yet", "Add your IPTV provider (an Xtream login, M3U link or Stalker portal) and your channels, guide and sport show here, and on your other devices too.") {
                    LiveButton("Add a Provider", onClick = { providers = true })
                }
            }
            page == LivePage.Now -> LazyColumn(Modifier.fillMaxSize(), state = now, contentPadding = PaddingValues(bottom = bottomSpace + 30.dp)) { nowPage(store, layout, hero, onGroup = { group = it }) { picked = it } }
            page == LivePage.Guide -> TvGuide(store, layout, bottomSpace, below + 4.dp) { picked = it }
            else -> SportsPage(store, layout, bottomSpace, hero, sports) { name, l -> league = name to l }
        }
        TopBar(page, { page = it }, searching, query, { query = it }, solid = searching || page == LivePage.Guide || past, below = page != LivePage.Guide || searching, layout,
            onSearch = { searching = true }, onCancel = ::stopSearching, onProviders = { providers = true })
    }
    picked?.let { ProgrammeSheet(store, it, emptyList(), onDismiss = { picked = null }) }
}

private val TopBarHeight = 52.dp

/** The page names over the picture, with search and the providers beside them; or the search field */
@Composable
private fun TopBar(
    page: LivePage, onPage: (LivePage) -> Unit, searching: Boolean, query: String, onQuery: (String) -> Unit, solid: Boolean, /** The page runs on under it */ below: Boolean,
    layout: AppLayout, onSearch: () -> Unit, onCancel: () -> Unit, onProviders: () -> Unit,
) {
    val fade by animateFloatAsState(if (solid) 1f else 0f, label = "bar")
    val focus = remember { FocusRequester() }
    Box {
        val tail = if (below) 18.dp else 0.dp
        Box(Modifier.fillMaxWidth().height(statusBarTop() + TopBarHeight + tail).background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.72f), 0.6f to Color.Black.copy(alpha = 0.5f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxWidth().height(statusBarTop() + TopBarHeight + tail).graphicsLayer { alpha = fade }.background(if (below) Brush.verticalGradient(0.7f to Color.Black, 1f to Color.Transparent) else SolidColor(Color.Black)))
        Row(
            Modifier.fillMaxWidth().padding(top = statusBarTop()).height(TopBarHeight).padding(start = if (searching) 14.dp else layout.gutter, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (searching) {
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                SearchField(query, onQuery, "Channels and programmes", Modifier.weight(1f).focusRequester(focus))
                Text("Cancel", color = Dx.Text, fontSize = 17.sp, modifier = Modifier.clip(CircleShape).clickable(onClick = onCancel).padding(horizontal = 6.dp, vertical = 10.dp))
            } else {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LivePage.entries.forEach { p ->
                        Box(Modifier.height(44.dp).clickable(remember { MutableInteractionSource() }, null) { onPage(p) }.semantics { selected = p == page }, contentAlignment = Alignment.Center) {
                            Text(p.label, style = TextStyle(color = Color.White.copy(alpha = if (p == page) 1f else 0.66f), fontSize = 22.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.Bold, shadow = Shadow(Color.Black.copy(alpha = 0.45f), blurRadius = 12f)), maxLines = 1)
                        }
                    }
                }
                GlassCircle(size = 44.dp, onClick = onSearch) { Icon(Icons.Filled.Search, "Search", tint = Color.White, modifier = Modifier.size(22.dp)) }
                GlassCircle(size = 44.dp, onClick = onProviders) { Icon(Icons.Outlined.Settings, "Live TV providers", tint = Color.White, modifier = Modifier.size(22.dp)) }
            }
        }
    }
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

/** (the guide's logo first, as everywhere else in the tab) */
internal fun logoOf(ch: CanonicalChannel): String? = tileLogoFor(ch)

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

private fun LazyListScope.nowPage(store: LiveTvStore, layout: AppLayout, hero: Dp, onGroup: (String) -> Unit, onPick: (Picked) -> Unit) {
    item(key = "now") {
        val context = LocalContext.current
        val channels by store.channels.collectAsState()
        val ui by store.uiState.collectAsState()
        val sport by store.liveSportsNow.collectAsState()
        val favs by store.favourites.collectAsState()
        val recents by store.recents.collectAsState()
        val categories by store.categories.collectAsState()
        val version by store.epgVersion.collectAsState()
        val found by store.enrichments.collectAsState()
        val nowMs = rememberMinute()
        if (channels.isEmpty()) {
            if (ui.error != null && !ui.loading && !ui.refreshing) EmptyNote("Live TV Didn't Load", ui.error!!, Modifier.padding(top = hero * 0.4f))
            else Row(Modifier.fillMaxWidth().padding(top = hero * 0.7f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                LiveSpinner(Modifier.size(20.dp)); Text("  Finding your channels…", color = Dx.Muted)
            }
            return@item
        }
        val mine = remember(favs, version, nowMs) { favs.map { it to store.nowAndNext(it, nowMs).first } }
        val seen = remember(recents, version, nowMs) { recents.take(12).map { it to store.nowAndNext(it, nowMs).first } }
        // What the big picture shows: live sport with a photo, then something with one on a channel you watch, then whatever's on
        val top: Pair<CanonicalChannel, EpgProgramme?>? = remember(sport, mine, seen) {
            val on = (seen + mine).filter { it.second != null }
            sport.firstOrNull { !it.second.iconUrl.isNullOrBlank() } ?: on.firstOrNull { !it.second?.iconUrl.isNullOrBlank() } ?: on.firstOrNull() ?: sport.firstOrNull() ?: seen.firstOrNull() ?: mine.firstOrNull()
        }
        Column {
            if (top != null) {
                val (ch, p) = top
                LaunchedEffect(p?.id) { if (p != null && !p.isLiveSport && p.iconUrl.isNullOrBlank()) store.enrichIfMissing(ch.id, p, forceArtwork = true) }
                val photo = p?.let { it.iconUrl?.takeIf { u -> u.isNotBlank() } ?: found[it.id]?.backdrop?.takeIf { u -> u.isNotBlank() } }
                val favourite = favs.any { it.id == ch.id }
                TvHero(photo?.let { TvArt.Photo(it, null, channelBrandColour(ch.name)) } ?: TvArt.Channel(ch.name, tileLogoFor(ch)),
                    if (p == null) "Last watched" else ch.name, p?.title ?: ch.name, p?.let { "On now until ${LiveTime.hm(it.endMs)}" } ?: "On now", hero, layout, live = true) {
                    PlayPill("Watch Live", modifier = Modifier.weight(1f)) { store.playLive(context, ch) }
                    GlassCircle(onClick = { store.toggleFavourite(ch.id) }) { Icon(if (favourite) Icons.Filled.Star else Icons.Outlined.StarBorder, if (favourite) "Remove from Favourites" else "Add to Favourites", tint = Color.White) }
                }
            } else TvHero(TvArt.Symbol(Icons.Filled.Tv), "Live TV", "%,d channels".format(channels.size), "Tap a group to see what's on.", hero * 0.75f, layout) {}
            @Composable
            fun cards(title: String, list: List<Pair<CanonicalChannel, EpgProgramme?>>) = Shelf(title, layout) {
                items(list, key = { it.first.id }) { (ch, p) ->
                    ChannelCard(ch, p, nowMs, if (layout.compact) 164.dp else 200.dp, onClick = { store.playLive(context, ch) }, onLong = { onPick(Picked(ch, p)) })
                }
            }
            if (mine.isNotEmpty()) cards("Favourites", mine)
            if (sport.isNotEmpty()) cards("Sport On Now", sport.distinctBy { it.first.id })
            if (seen.isNotEmpty()) cards("Recently Watched", seen)
            Column(Modifier.padding(horizontal = layout.gutter).padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Browse Channels", color = Dx.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val across = columns(layout)
                categories.filter { it.second > 0 }.chunked(across).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { (cat, count) ->
                            Column(Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(16.dp)).background(Color(LivePages.groupColour(cat.label))).clickable { onGroup(cat.name) }.padding(14.dp)) {
                                Text(cat.label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.weight(1f))
                                Text("$count channel${if (count == 1) "" else "s"}", color = Color.White.copy(alpha = 0.78f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** How many tiles go across, each at least 150 wide */
private fun columns(layout: AppLayout): Int = ((layout.contentWidth - layout.gutter * 2 + 14.dp) / 164.dp).toInt().coerceAtLeast(2)

/** Every channel in a group (Entertainment, Sports, News…), as tiles */
@Composable
private fun ChannelGroup(store: LiveTvStore, group: String, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onPick: (Picked) -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val channels by store.channels.collectAsState()
    val prefs by store.prefs.collectAsState()
    val version by store.epgVersion.collectAsState()
    val shown = remember(channels, prefs, group) { channels.filter { it.category.name == group && it.id !in prefs.hiddenChannels }.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.name })) }
    val zap = remember(shown) { shown.map { it.id } }
    val label = shown.firstOrNull()?.category?.label ?: group
    val grid = rememberLazyGridState()
    val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 4 } }
    val nowMs = rememberMinute()
    val across = columns(layout)
    val width = (layout.contentWidth - layout.gutter * 2 - 14.dp * (across - 1)) / across
    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        LazyVerticalGrid(
            GridCells.Fixed(across), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(start = layout.gutter, end = layout.gutter, top = statusBarTop() + InlineTitleHeight + 10.dp, bottom = bottomSpace + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            items(shown, key = { it.id }) { ch ->
                val now = remember(ch.id, version, nowMs) { store.nowAndNext(ch, nowMs).first }
                LaunchedEffect(ch.id, now == null) { if (now == null) store.fetchChannelEpgIfMissing(ch) }
                ChannelCard(ch, now, nowMs, width, onClick = { store.playLive(context, ch, zapChannelIds = zap) }, onLong = { onPick(Picked(ch, now)) })
            }
        }
        InlineTitle(label, scrolled)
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

// MARK: - Search

private fun dayPrefix(t: Long): String {
    val today = Calendar.getInstance()
    val d = Calendar.getInstance().apply { timeInMillis = t }
    val days = (d.get(Calendar.YEAR) * 400 + d.get(Calendar.DAY_OF_YEAR)) - (today.get(Calendar.YEAR) * 400 + today.get(Calendar.DAY_OF_YEAR))
    return when (days) { 0 -> ""; 1 -> "Tomorrow "; else -> java.text.SimpleDateFormat("EEE ", java.util.Locale.UK).format(java.util.Date(t)) }
}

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
