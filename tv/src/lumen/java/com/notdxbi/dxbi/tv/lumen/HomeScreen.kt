package com.notdxbi.dxbi.tv.lumen

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.FilterChipDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Airing
import com.notdxbi.dxbi.tv.phone.Continue
import com.notdxbi.dxbi.tv.phone.Load
import com.notdxbi.dxbi.tv.phone.Row
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import com.notdxbi.dxbi.tv.phone.episodeLabel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.focusable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch

/** Kinds of catalog Lumen leaves out: films and TV only (no YouTube or live TV channels) */
val LEFT_OUT = setOf("channel", "tv")

/**
 * Home, the Apple TV way (as on the iPad: ios/Dxbi/UI/HomeView.swift): a tall billboard that leads with
 * what they're watching, then Continue Watching, Lumen's own rows and the addons' catalogs in the
 * viewer's order. The remote moves through it; Back from down the page comes back to the top.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(stremio: Stremio, nav: Nav, onPlay: (Title) -> Unit) {
    val onOpen: (Title) -> Unit = { nav.open(it) }
    val continueWatching by stremio.continueWatching.collectAsState()
    val suggestions by stremio.billboard.collectAsState()
    val myList by stremio.myList.collectAsState()
    val forYou by stremio.forYou.collectAsState()
    val allPicks by stremio.picks.collectAsState()
    val sequels by stremio.newFilms.collectAsState()
    val picks = remember(allPicks) { allPicks.take(4) }
    val tasteRows = LocalTaste.current?.rows.orEmpty()
    val airing by stremio.airing.collectAsState()
    val allRows by stremio.rows.collectAsState()
    val ready by stremio.ready.collectAsState()
    val account by stremio.account.collectAsState()
    val listMarks by stremio.listMarks.collectAsState()
    // a Continue Watching card held down: its menu
    var held by remember { mutableStateOf<Title?>(null) }
    // the card the remote goes to once a removed one has gone, and each card's requester
    var stayOn by remember { mutableStateOf<String?>(null) }
    val continueFocus = remember { HashMap<String, FocusRequester>() }
    // a card was just removed: the remote passes over the billboard on its way back to the row, and that must not take the
    // page up with it (the row stays where it was, centred by the remote arriving on it)
    var removing by remember { mutableStateOf(false) }
    LaunchedEffect(removing) { if (removing) { delay(2000); removing = false } }
    LaunchedEffect(continueWatching) {
        val id = stayOn ?: return@LaunchedEffect
        if (continueWatching.none { it.title.id == id }) return@LaunchedEffect
        stayOn = null
        repeat(10) {
            if (runCatching { continueFocus[id]?.requestFocus() }.isSuccess) { delay(400); removing = false; return@LaunchedEffect }
            delay(30)
        }
        removing = false
    }
    held?.let { t ->
        ActionMenu(
            t.name,
            listOf(
                Action("Play", Icons.Filled.PlayArrow) { onPlay(t) },
                Action("Go to ${if (t.type == "movie") "Film" else "Show"}", Icons.Outlined.Info) { onOpen(t) },
                Action("Remove from Continue Watching", Icons.Filled.Close) {
                    // (the remote stays in the row, on the card that takes its place, else the one before: it went up to
                    // the billboard when its card went)
                    val ids = continueWatching.map { it.title.id }
                    val at = ids.indexOf(t.id)
                    stayOn = ids.getOrNull(at + 1) ?: ids.getOrNull(at - 1)
                    removing = stayOn != null
                    stremio.removeFromContinue(t.id)
                },
            ),
            onDismiss = { held = null },
        )
    }
    var showing by remember { mutableStateOf<Title?>(null) }
    /** The billboard's trailer is showing (it plays under Home, which leaves the billboard clear for it) */
    var trailerShowing by remember { mutableStateOf(false) }
    // it plays while Home's what's on screen: no page or menu over it, nothing starting, the app showing
    val launcher = LocalLauncher.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateFlow.collectAsState()
    val trailerAllowed = nav.pages.isEmpty() && launcher?.title == null && life.isAtLeast(Lifecycle.State.RESUMED)

    val rows = remember(allRows) { allRows.filter { it.type !in LEFT_OUT } }
    val topLists = remember(rows) { rows.filter { it.key in TOP_LISTS } }
    val lead = remember(rows) { rows.filter { it.key in LEAD_LISTS } }
    val later = remember(rows) { rows.filter { it.key !in TOP_LISTS && it.key !in LEAD_LISTS } }
    val anyNumbered = remember(rows) { rows.any { it.numbered } }
    // (the posters of the rows further down, decoded quietly ahead while Home rests, so the first trip down finds them
    // ready rather than decoding a row's worth while the page moves)
    val prefetchContext = LocalContext.current
    LaunchedEffect(rows, myList, allPicks) {
        delay(2500)
        PosterPrefetch.ahead(prefetchContext, topLists.map { it.items } + myList.map { it.items } + allPicks.map { it.items } + lead.map { it.items } + later.map { it.items })
    }
    // The billboard is suggestions, films and shows taken in turn: the picks (a title from each of their rows in turn, so
    // Top Picks and each Because you watched all have a go) and then the first row's, leaving out what's in Continue
    // Watching (it's the row just under) and what's been watched; eight at most. Continue Watching only with nothing else.
    // (It used to lead with Continue Watching and show suggestions only when nothing was in progress: the same titles twice)
    val described by stremio.described.collectAsState()
    // (first, what's new for them: a show they're watching with a new episode or season out, and a film in My List that's
    // newly out, or the next in a series they've watched, by the cards' own labels, which are asked for here rather than only once their cards are drawn)
    LaunchedEffect(continueWatching, myList, sequels) {
        (continueWatching.map { it.title.id } + sequels.map { it.id } + myList.flatMap { r -> r.items.map { it.id } }).distinct().forEach { Labels.want(it) }
    }
    // (a show whose next episode for them hasn't aired yet, as Rivals with tomorrow's: "Upcoming Episode", and when, not
    // "New Episode", which only means one aired in the last week; by the server's TMDB dates for the show)
    var upcoming by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(continueWatching.map { it.title.id to it.videoId }) {
        val found = HashMap<String, String>()
        for (item in continueWatching.take(8)) {
            if (item.title.type == "movie") continue
            val parts = item.videoId?.split(":")?.takeIf { it.size >= 3 } ?: continue
            val s = parts[1].toIntOrNull() ?: continue
            val e = parts[2].toIntOrNull() ?: continue
            val next = Labels.facts(item.title.id)?.optJSONObject("next") ?: continue
            val date = next.optString("date").takeIf { it.length >= 10 } ?: continue
            val ns = next.optInt("s"); val ne = next.optInt("e")
            val notAired = runCatching { java.time.LocalDate.parse(date.take(10)).isAfter(java.time.LocalDate.now()) }.getOrDefault(false)
            // (theirs is the next one to air, or later)
            if (notAired && (s > ns || (s == ns && e >= ne))) found[item.title.id] = airDay(date.take(10))
        }
        upcoming = found
        android.util.Log.i("lumen-billboard", "upcoming: $found")
    }
    val newEpisodes = continueWatching.map { it.title }.filter { it.type != "movie" && Labels.known[it.id] in NewForShows }
        .sortedBy { it.id in upcoming }
    val newFilms = myList.flatMap { it.items }.filter { it.type == "movie" && Labels.known[it.id] == "New Movie" && !it.watched }
    val newOnes = (newEpisodes.take(3) + sequels.filter { s -> !s.watched && continueWatching.none { it.title.id == s.id } } + newFilms + newEpisodes.drop(3)).distinctBy { it.id }.take(4)
    var extras by remember { mutableStateOf<Map<String, Title>>(emptyMap()) }
    var episodeStories by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        val billboard = remember(continueWatching, described, suggestions, allPicks, newOnes) {
        val watchingIds = continueWatching.map { it.title.id }.toSet()
        val pickRows = allPicks.map { it.items }
        val pool = buildList {
            for (i in 0 until 4) pickRows.forEach { r -> r.getOrNull(i)?.let(::add) }
            addAll(suggestions)
        }.filter { it.id !in watchingIds && !it.watched && it.backdrop != null }.distinctBy { it.id }.map { stremio.filledIn(it) }
        val films = pool.filter { it.type == "movie" }
        val shows = pool.filter { it.type != "movie" }
        val mixed = buildList {
            for (i in 0 until maxOf(films.size, shows.size)) { films.getOrNull(i)?.let(::add); shows.getOrNull(i)?.let(::add) }
        }.take(8)
        val lead = newOnes.map { stremio.filledIn(it) }
        (lead + mixed.filter { m -> lead.none { it.id == m.id } }).take(10).ifEmpty { continueWatching.take(5).map { stremio.filledIn(it.title) } }
    }
        // (always something to read under the logo: what it's about, its genres and year, from TMDB where the title came without
        // them, as Continue Watching's do; for a show they're part way through, the next episode's own story)
        .map { t ->
            val e = extras[t.id]
            t.copy(
                description = episodeStories[t.id] ?: t.description ?: e?.description,
                genres = t.genres.ifEmpty { e?.genres.orEmpty() },
                year = t.year ?: e?.year,
            )
        }
        // (in the Library: what was just chosen, else what the Library's own list has: Continue Watching's titles don't carry it)
        .map { t -> t.copy(inLibrary = listMarks[t.id] ?: (t.inLibrary || myList.any { r -> r.items.any { it.id == t.id } })) }
    // the billboard's missing words, looked up once each (TMDB, kept for the session)
    LaunchedEffect(billboard.map { it.id }) {
        for (t in billboard) {
            if (!t.id.startsWith("tt")) continue
            if (t.id !in extras && (t.description.isNullOrBlank() || t.genres.isEmpty() || t.year == null)) {
                Tmdb.summary(t.id, t.type)?.let { extras = extras + (t.id to it) }
            }
        }
    }
    LaunchedEffect(continueWatching.map { it.title.id to it.videoId }) {
        val found = HashMap<String, String>()
        for (item in continueWatching.take(8)) {
            if (item.title.type == "movie") continue
            val parts = item.videoId?.split(":")?.takeIf { it.size >= 3 } ?: continue
            val season = parts[1].toIntOrNull() ?: continue
            val ep = parts[2].toIntOrNull() ?: continue
            val e = Tmdb.episodes(item.title.id, listOf(season))["$season:$ep"] ?: continue
            val story = e.optString("overview").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val name = e.optString("title").takeIf { it.isNotBlank() && it != "null" && !it.startsWith("Episode ") }
            found[item.title.id] = if (name != null) "$name: $story" else story
        }
        episodeStories = found
    }
    // (an upcoming episode can't be played yet: Play is Episodes, opening the show's page)
    val labels = playLabels(continueWatching) + upcoming.keys.associateWith { "Episodes" }
    val statuses = statusLines(continueWatching, airing) + continueWatching.filter { it.title.id in upcoming }.associate { item ->
        item.title.id to listOfNotNull(episodeLabel(item.videoId), upcoming[item.title.id]).joinToString(" · ")
    }

    val list = nav.homeList
    // Apple TV keeps the row the remote is in in the middle of the screen as it moves down the page; on the billboard
    // the page stays at the top
    val onBillboard = remember { mutableStateOf(false) }
    val homeScrolling = remember(list) { HomeScrolling(list) { onBillboard.value } }
    val scope = rememberCoroutineScope()
    val pageScroller = remember(list) { PageScroller(list, scope) }
    val top = remember { FocusRequester() }
    val context = LocalContext.current
    var lastBack by remember { mutableLongStateOf(0L) }

    // the remote starts on Play, the first time Home has something to show
    LaunchedEffect(billboard.isNotEmpty()) {
        if (billboard.isNotEmpty() && !nav.homeStarted) {
            nav.homeStarted = true
            runCatching { top.requestFocus() }
        }
    }

    // Back, as the Apple TV app's: down the page, to the top; at the top, the menu (and Back there leaves Lumen)
    BackHandler(enabled = !nav.menuOpen) {
        if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) {
            scope.launch {
                pageScroller.jumpTo(0, durationMs = Dx.Slow, onVisible = { runCatching { top.requestFocus() }.isSuccess })
            }
        } else {
            nav.menuOpen = true
        }
    }

    // the billboard's trailer to itself after a few seconds of the remote being still
    // (a derived flag: reading the scroll position itself here rebuilt the whole of Home on every frame of a scroll)
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 } }
    val still = rememberStillness(trailerShowing && atTop)
    val uiAlpha = still.alpha()
    // How much faster than the page the billboard's picture lifts away: enough that with the first row in the middle of the
    // screen its name sits well clear of the picture's edge, whatever the screen's shape (it was a fixed 0.4, which left a few
    // points, as the name also lifts 10 when the card under it is chosen). Worked out from the row's height once it's measured
    val rise = remember { androidx.compose.runtime.mutableFloatStateOf(0.4f) }
    val clear = with(androidx.compose.ui.platform.LocalDensity.current) { 34.dp.toPx() }
    LaunchedEffect(list, clear) {
        androidx.compose.runtime.snapshotFlow {
            val info = list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.index == 0 && it.key == "billboard" }
            val row = info.visibleItemsInfo.firstOrNull { it.index == 1 }
            if (first == null || row == null) null else Triple(info.viewportSize.height, row.offset - first.offset, row.size)
        }.distinctUntilChanged().collect { m ->
            val (height, start, size) = m ?: return@collect
            val rowTop = (height - size) / 2f
            val moved = start - rowTop
            if (moved > 0f) rise.floatValue = ((height - (rowTop - clear)) / moved - 1f).coerceIn(0.4f, 0.8f)
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { RowBuilder.keyed(); still.key(it) }
            // black, but for the billboard while its trailer plays under it (darkening as the page moves
            // up over it)
            .drawBehind {
                // (not under the billboard's picture, which covers the screen at the top: on the Mi Box every full screen of
                // painting is 4 or 5 ms, and the billboard's frames, drawn all the time for its moving dot, were at 30 a second)
                if (!trailerShowing) {
                    val up = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else size.height
                    val artBottom = (size.height - up * (1f + rise.floatValue)).coerceIn(0f, size.height)
                    return@drawBehind drawRect(Dx.Background, topLeft = androidx.compose.ui.geometry.Offset(0f, artBottom))
                }
                val billboardBottom = size.height * 0.84f
                val up = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else billboardBottom
                val edge = (billboardBottom - up).coerceAtLeast(0f)
                drawRect(Color.Black.copy(alpha = (up / (billboardBottom * 0.7f)).coerceIn(0f, 1f)), size = androidx.compose.ui.geometry.Size(size.width, edge))
                drawRect(Dx.Background, topLeft = androidx.compose.ui.geometry.Offset(0f, edge))
            },
    ) {
        val screen = maxHeight
        // (the GPU's shader compiling for what a chosen card draws, done as Home opens rather than mid-glide)
        ShaderWarmup()
        val geniusFeed = LocalDiscoverFeed.current
        PageColumn(
            state = list,
            prefetch = nav.homePrefetch,
            modifier = Modifier.graphicsLayer { alpha = uiAlpha },
            scroller = pageScroller,
            bringIntoViewSpec = homeScrolling,
            contentPadding = PaddingValues(bottom = pageBottomPad()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "billboard") {
                // the screen's name in the corner, over the billboard (it scrolls away with it)
                Box {
                    if (billboard.isNotEmpty()) {
                        Billboard(
                            billboard, labels, statuses, height = screen * 0.8f, focus = top, stremio = stremio, onOpen = onOpen, onPlay = { t -> if (t.id in upcoming) onOpen(t) else onPlay(t) },
                            upcoming = upcoming.keys,
                            onShowing = { showing = it },
                            inFront = { nav.pages.isEmpty() },
                            // (trailers fade in on a title's page only, not on Home)
                            trailerAllowed = false,
                            muted = nav.menuOpen || !atTop,
                            onTrailerShowing = { trailerShowing = it },
                            // back up onto its buttons: the whole billboard comes back into view, as at the start
                            // (a moment later: the focus move's own scrolling would otherwise cancel it)
                            onFocusChange = { onBillboard.value = it },
                            scroll = { if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else 1e6f },
                            artHeight = screen,
                            rise = { rise.floatValue },
                            onFocused = {
                                // back up onto the billboard: the page glides to the top, once
                                if (!removing) pageScroller.toTop()
                            },
                            // Down goes to the row just under it, never further: while that row is still loading (a skeleton,
                            // which can't be chosen) the press waits, where the focus search used to run on down the page to
                            // the first row it could land on (Genius Browse, or the very bottom)
                            canGoDown = {
                                val next = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 1 }?.key as? String
                                val row = next?.takeIf { it.startsWith("row-") }?.removePrefix("row-")?.let { k -> rows.firstOrNull { it.key == k } }
                                next != null && row?.state != Load.Loading
                            },
                        )
                    } else {
                        Spacer(Modifier.height(96.dp))
                    }
                    ScreenTag(nav)
                }
            }
            // Lumos's own lists (the sync server's) go in among Lumen's rows, as streaming apps lay Home out: Top 10 straight
            // after what you're watching, what's new and trending before Genius Browse, the services and the all-time lists
            // further down. Addon catalogs (only when the lists can't be had) keep their place at the end.
            if (continueWatching.isNotEmpty()) {
                item(key = "continue") {
                    // (wider gaps than other rows: these cards are wide, and grow by more when chosen, so they'd touch)
                    Shelf("Continue Watching", spacing = 40.dp) {
                        items(continueWatching, key = { it.title.id }) { item ->
                            // (held: Apple TV's Up Next menu, with Remove from the row)
                            PreviewContinueCard(
                                item, onClick = { onOpen(item.title) }, onLongClick = { held = item.title },
                                modifier = Modifier.focusRequester(continueFocus.getOrPut(item.title.id) { FocusRequester() }),
                                upcoming = item.title.id in upcoming,
                            )
                        }
                    }
                }
            }
            listRows(topLists, anyNumbered, onOpen)
            run {
                myList.forEachIndexed { i, row ->
                    if (row.items.isNotEmpty()) item(key = "mylist-$i") { TitleShelf(row.name, row.items, onOpen) }
                }
                // Top Picks for You (made from what this profile actually watched), else popular in what they saved
                picks.firstOrNull()?.let { row -> item(key = "picks") { TitleShelf(row.name, row.items, onOpen) } }
                // (nothing watched yet to recommend from: what they said they like, else popular in what they saved)
                if (picks.isEmpty()) {
                    val said = tasteRows.firstOrNull()
                    if (said != null) item(key = "taste-0") { TitleShelf(said.name, said.items, onOpen) }
                    else forYou?.let { row -> item(key = "foryou") { TitleShelf(row.name, row.items, onOpen) } }
                }
                if (airing.isNotEmpty()) {
                    item(key = "airing") {
                        Shelf("New Episodes This Week", spacing = 40.dp) {
                            items(airing, key = { it.id }) { a -> AiringCard(a, onClick = { onOpen(Title(id = a.id, type = "series", name = a.name, background = a.background)) }) }
                        }
                    }
                }
                listRows(lead, anyNumbered, onOpen)
                // Apple TV's Genius Browse: a row of moods, each opening a page of its own
                geniusBrowse(geniusFeed, nav)
                // Because you watched …
                picks.drop(1).forEach { row -> item(key = "because-${row.name}") { TitleShelf(row.name, row.items, onOpen) } }
                if (picks.isEmpty()) tasteRows.drop(1).forEach { row -> item(key = "taste-${row.name}") { TitleShelf(row.name, row.items, onOpen) } }
            }
            listRows(later, anyNumbered, onOpen)
            if (rows.isEmpty() && ready) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Nothing here yet", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text("Add addons to your Stremio account to fill Home.", fontSize = 15.sp, color = Dx.Muted)
                    }
                }
            }
        }
    }
}

/** Lumos's lists that sit just under Continue Watching */
private val TOP_LISTS = setOf("lumos:top10")

/** …and the ones before Genius Browse: what's new and what everyone's watching */
private val LEAD_LISTS = setOf("lumos:new", "lumos:trendingFilms", "lumos:trendingSeries")

/**
 * Home's list rows; [anyNumbered]: the lists say which are numbered (Lumos's Top 10), else the first addon row is, as
 * Netflix's Top 10 was. The skeleton row fades into the real one; a row coming or going glides the ones below into place.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.listRows(rows: List<Row>, anyNumbered: Boolean, onOpen: (Title) -> Unit) {
    rows.forEach { row ->
        if (row.state == Load.Loading || (row.state == Load.Ready && row.items.isNotEmpty())) item(key = "row-${row.key}") {
            val rank = if (anyNumbered) row.numbered else row.index == 0
            Box(Modifier.animateItem(fadeInSpec = tween(Dx.Med, easing = Dx.Ease), placementSpec = null, fadeOutSpec = tween(Dx.Fast, easing = Dx.Ease))) {
                CompositionLocalProvider(LocalRowSays provides rowSays(row.key)) { TitleShelf(row.heading, row.items, onOpen, rank = rank, loading = row.state == Load.Loading) }
            }
        }
    }
}

/** Play's words for what's in progress: "Resume", else "Play" */
private fun playLabels(watching: List<Continue>): Map<String, String> = watching.take(5).associate { item ->
    item.title.id to (if (item.progress > 0f) "Resume" else "Play")
}

/**
 * The billboard's status line, only where there's something real to say: the episode they're on
 * ("Resume S2, E6", "Up Next S2, E6"), else a new episode of a show in their library
 */
private fun statusLines(watching: List<Continue>, airing: List<Airing>): Map<String, String> {
    val out = HashMap<String, String>()
    airing.sortedBy { it.time }.forEach { a ->
        out.putIfAbsent(a.id, if (a.out) "New Episode Out Now" else "New Episode ${a.whenText}")
    }
    watching.take(5).forEach { item ->
        val ep = episodeLabel(item.videoId) ?: return@forEach
        out[item.title.id] = "${if (item.progress > 0f) "Resume" else "Up Next"} $ep"
    }
    return out
}

@Composable
private fun TitleShelf(name: String, items: List<Title>, onOpen: (Title) -> Unit, rank: Boolean = false, loading: Boolean = false) {
    val scroller = LocalPageScroller.current
    // A row that isn't ready when the remote comes to it (its titles still coming, or built while the page was gliding, which
    // costs ~100 ms on a Mi Box and was the jump) is a row of skeletons you can move onto, and the real row is built in its
    // place once the page and the remote are still
    val late = remember { loading || scroller?.isBusy == true }
    var ready by remember { mutableStateOf(!late) }
    // (a row that came late: its cards come in one after another from the left, each over its own skeleton, then it's as any row)
    var settled by remember { mutableStateOf(!late) }
    val requesters = remember { HashMap<Int, FocusRequester>() }
    // (the card the remote was on when the row came: it changes place with no delay, from the lifted skeleton to the lifted poster)
    var handoff by remember { mutableStateOf(-1) }
    val row: @Composable () -> Unit = {
        Shelf(name) {
            itemsIndexed(items.take(if (rank) 10 else 30), key = { _, t -> t.id }) { i, t ->
                val card: @Composable () -> Unit = {
                    PreviewPosterCard(
                        t, onClick = { onOpen(t) }, rank = if (rank) i + 1 else null,
                        modifier = if (late) Modifier.focusRequester(requesters.getOrPut(i) { FocusRequester() }) else Modifier,
                        // (the card the remote was on comes up already lifted, so it looks like the skeleton card loaded)
                        startLifted = late && i == handoff,
                    )
                }
                // (always the same wrapper once a row came late: a card moved to another place in the tree loses the remote,
                // which then went on to the next card, and the next)
                if (late) RevealFromSkeleton(i, i == handoff, settled, t.art, card) else card()
            }
        }
    }
    if (!late) { row(); return }

    // One stop for the remote in a row that isn't ready, in the column it came in at (so going down keeps its column), moved
    // along with Left and Right, and never taken away while the row is built: a focused skeleton removed sent the remote on to
    // the next row down, and the next, on its own. When the real row is there the remote goes to the poster in the same column.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val gutter = with(density) { Dx.Gutter.toPx() }
    val pitch = with(density) { (Dx.Poster + 18.dp).toPx() }
    val top = with(density) { 52.dp.roundToPx() }
    var col by remember { mutableStateOf(-1) }
    var stopOn by remember { mutableStateOf(true) }
    val stop = remember { FocusRequester() }
    fun columnNow() = (((FocusColumn.x - gutter - pitch / 2f) / pitch) + 0.5f).toInt().coerceIn(0, 7)
    var column by remember { mutableStateOf(columnNow()) }
    LaunchedEffect(loading) {
        if (loading || ready) return@LaunchedEffect
        RowBuilder.turn.withLock {
            // (one row at a time, and only once the remote has been still a moment: the row's cards are built in one go)
            while (scroller?.isBusy == true || RowBuilder.sinceKey() < 500) delay(60)
            val on = if (col >= 0) column else -1
            handoff = on
            ready = true
            var got = on < 0
            if (on >= 0) {
                delay(60)
                var tries = 0
                while (!got && tries++ < 14) {
                    got = runCatching { requesters.getOrPut(on) { FocusRequester() }.requestFocus() }.getOrDefault(false)
                    if (!got) delay(50)
                }
            }
            // (the stop stays if the remote couldn't be moved off it: it's never taken away while it's the remote's)
            if (got) stopOn = false
            delay(300)
        }
    }
    LaunchedEffect(ready) { if (ready) { delay(1200); settled = true } }
    Box((if (ready) Modifier else Modifier.centredWhenFocused())) {
        if (!ready) LoadingShelf(name, liftedIndex = col) else row()
        if (stopOn) Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset((gutter + column * pitch).toInt(), top) }
                .size(Dx.Poster, Dx.Poster * 1.5f)
                .focusRequester(stop)
                .onPreviewKeyEvent { e ->
                    if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val step = when (e.key) {
                        androidx.compose.ui.input.key.Key.DirectionRight -> 1
                        androidx.compose.ui.input.key.Key.DirectionLeft -> -1
                        else -> return@onPreviewKeyEvent false
                    }
                    if (col < 0) return@onPreviewKeyEvent false
                    // (along the skeleton, as it will along the row; past either end nothing moves)
                    column = (column + step).coerceIn(0, 7)
                    col = column
                    FocusColumn.x = gutter + column * pitch + pitch / 2f
                    true
                }
                .onFocusChanged { on -> if (on.isFocused) { column = columnNow(); col = column } else if (!ready) col = -1 }
                .focusable(),
        )
    }
}

/**
 * A card fading in, in place, over a skeleton of its own, after the ones to its left ([index] steps of delay, the first eight only). The card
 * the remote is on ([chosen]) doesn't wait: its skeleton is the lifted one it was already, so the box stays where it
 * is and the poster comes up in it. Once the row has [settled] only the skeleton goes: the card stays exactly where it is in the tree.
 */
@Composable
private fun RevealFromSkeleton(index: Int, chosen: Boolean, settled: Boolean, art: String?, content: @Composable () -> Unit) {
    val shown = remember { androidx.compose.animation.core.Animatable(if (settled) 1f else 0f) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        if (shown.value >= 1f) return@LaunchedEffect
        // The card is built, unseen, and the skeleton stays until its picture (and the strip's, under the chosen card) is really
        // there: one fade from the skeleton to the finished card, not a card that then loads its picture in over it
        val url = freshUrl(art)
        if (url != null) {
            var waited = 0
            val loader = coil3.SingletonImageLoader.get(context)
            while (waited < 2500 && loader.memoryCache?.keys?.any { it.key == url } != true) { delay(50); waited += 50 }
            delay(if (chosen) 250 else 80)
        }
        if (!chosen) delay(minOf(index, 8) * 70L)
        shown.animateTo(1f, tween(Dx.Med, easing = Dx.Ease))
    }
    Box {
        if (!settled) Box(
            (if (chosen) {
                Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .size(Dx.Poster, Dx.Poster * 1.5f + CAPTION_ROOM)
                    .graphicsLayer { scaleX = 1.13f; scaleY = 1.13f }
            } else {
                // (a resting poster's size, not its box's: the box has the strip's room under it, which stretched every skeleton
                // down as the row came)
                Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).size(Dx.Poster, Dx.Poster * 1.5f)
            })
                .graphicsLayer { alpha = 1f - shown.value; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha }
                // (the same glass rim as the skeleton it replaces and the poster it gives way to)
                .glassEdge(RoundedCornerShape(Dx.RCard), remember { GlassState() }, tracked = false) { if (chosen) 1f else 0f }
                .skeleton(shape = RoundedCornerShape(Dx.RCard)),
        )
        // (faded without a layer of its own: a layer is the size of the card at rest, and the lifted card is larger, so its sides were
        // cut off while it faded and came back when it finished)
        Box(Modifier.graphicsLayer { alpha = shown.value; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha; if (!chosen) { val s = 1.04f - 0.04f * shown.value; scaleX = s; scaleY = s } }) { content() }
    }
}

/**
 * The tall billboard at the top of Home: one title at a time, fading into the next by itself every few
 * seconds. Left from Play and right from + change it too (and the wait starts again). Enter on the
 * picture's words isn't possible on a remote, so the title opens from Play's neighbour: Details.
 */
@Composable
private fun Billboard(
    titles: List<Title>,
    playLabels: Map<String, String>,
    statuses: Map<String, String>,
    height: androidx.compose.ui.unit.Dp,
    focus: FocusRequester,
    stremio: Stremio,
    onOpen: (Title) -> Unit,
    onPlay: (Title) -> Unit,
    onShowing: (Title) -> Unit,
    /** Whether Home's in front: a page over it (a title opened from a link, as Lumen starts) mustn't lose its title to Play's warming */
    inFront: () -> Boolean,
    trailerAllowed: Boolean,
    muted: Boolean,
    onTrailerShowing: (Boolean) -> Unit,
    onFocused: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    /** How far the page has scrolled (px): the picture moves slower than the page, and the edge below it hardens */
    scroll: () -> Float,
    /** The picture's height: the whole screen's, so it runs on under the rows below the words (which sit [height] down) */
    artHeight: androidx.compose.ui.unit.Dp,
    /** How much faster than the page the picture lifts away */
    rise: () -> Float,
    /** Shows whose next episode for them hasn't aired: tagged Upcoming Episode */
    upcoming: Set<String> = emptySet(),
    /** The row under it is there to move down to */
    canGoDown: () -> Boolean = { true },
) {
    var index by remember { mutableIntStateOf(0) }
    val current = titles[index.coerceIn(0, titles.lastIndex)]
    // (which way the picture slides in: on from the right going forward, from the left going back)
    var direction by remember { mutableIntStateOf(1) }
    fun go(i: Int) {
        direction = if (i > index) 1 else -1
        index = (i + titles.size) % titles.size
    }
    val buttonsFocusedForWarm = remember { mutableStateOf(false) }
    LaunchedEffect(current) { onShowing(current) }
    // (the remote on its buttons: Play's work done ahead for the title showing, as a Continue Watching card does)
    val launcher = LocalLauncher.current
    LaunchedEffect(current.id, buttonsFocusedForWarm.value) { if (buttonsFocusedForWarm.value && inFront()) launcher?.warm(current, read = false, inFront) }

    // Its trailer, as on Apple TV: a few seconds after a title comes up, with sound while the remote's on
    // the billboard's buttons (quiet once it's moved down into the rows), playing to the end before the
    // next title comes up
    val actions = LocalCardActions.current
    var trailer by remember(current.id) { mutableStateOf(current.trailer) }
    var trailerOn by remember(current.id) { mutableStateOf(false) }
    var trailerShowing by remember(current.id) { mutableStateOf(false) }
    var buttonsFocused by remember { mutableStateOf(false) }
    var onPlay by remember { mutableStateOf(false) }
    var onInfo by remember { mutableStateOf(false) }
    LaunchedEffect(current.id, trailerAllowed) {
        if (!trailerAllowed) {
            trailerOn = false
            trailerShowing = false
            return@LaunchedEffect
        }
        if (trailer == null) trailer = actions?.trailer?.invoke(current)
        if (trailer == null) return@LaunchedEffect
        delay(2500)
        trailerOn = true
    }
    LaunchedEffect(trailerShowing) { onTrailerShowing(trailerShowing) }
    // turns by itself; any change starts the wait again (not while a trailer plays: its end turns it)
    // (and not while the menu's open over it: it waits where it was)
    LaunchedEffect(index, titles.size, trailerOn, muted) {
        if (trailerOn || muted) return@LaunchedEffect
        delay(BILLBOARD_TURN_MS.toLong())
        if (titles.size > 1 && !trailerOn) go(index + 1)
    }
    // The picture goes clear while its trailer plays, over 900 ms, and comes back the same way if the trailer is stopped. When the
    // title CHANGES (a trailer that ended turns the billboard) the new picture is simply there for the slide: it used to start
    // from clear and take 900 ms to come up inside a 720 ms slide, so that change looked nothing like the others
    val artAlpha = remember { androidx.compose.animation.core.Animatable(1f) }
    var artFor by remember { mutableStateOf(current.id) }
    LaunchedEffect(trailerShowing, current.id) {
        if (trailerShowing) artAlpha.animateTo(0f, tween(900, easing = Dx.Ease))
        else if (artFor != current.id) artAlpha.snapTo(1f)
        else artAlpha.animateTo(1f, tween(900, easing = Dx.Ease))
        artFor = current.id
    }
    // The pictures either side are fetched ahead, so a change slides in a real picture and not an empty box that fills in as
    // it goes (which made some changes slide and others just pop)
    val artContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(index, titles.size) {
        if (titles.size < 2) return@LaunchedEffect
        val loader = coil3.SingletonImageLoader.get(artContext)
        val dm = artContext.resources.displayMetrics
        for (step in listOf(1, -1, 2)) {
            val t = titles[((index + step) % titles.size + titles.size) % titles.size]
            billboardSize(freshUrl(t.backdrop))?.let { loader.enqueue(coil3.request.ImageRequest.Builder(artContext).data(it).size(dm.widthPixels, dm.heightPixels).build()) }
        }
    }
    // Every slide's logo looked up and fetched as soon as Home has them, at the size the billboard draws it (it was
    // fetched whole for the next slides only, which wasn't the picture the logo then asked for: it came in after its words)
    LaunchedEffect(titles) { titles.forEach { Warm.logo(artContext, it) } }
    // The first slide's words wait for its logo (at most 2.5 s: on a cold start the Mi Box takes up to 2 s to draw a
    // logo it already has on disk), and come up with it: the logo had come last, seconds in
    val firstWords = remember { androidx.compose.animation.core.Animatable(0f) }
    var logoIn by remember { mutableStateOf(false) }
    val firstId = current.id
    LaunchedEffect(Unit) { delay(2500); logoIn = true }
    LaunchedEffect(logoIn) { if (logoIn) firstWords.animateTo(1f, tween(420, easing = Dx.Ease)) }
    val firstRise = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.toPx() }

    Box(Modifier.fillMaxWidth().height(height)) {
        if (trailerOn) trailer?.let {
            Trailer(
                it,
                Modifier.fillMaxSize(),
                muted = muted || !buttonsFocused,
                loop = false,
                onPlaying = { trailerShowing = true },
                onEnded = {
                    trailerOn = false
                    trailerShowing = false
                    if (titles.size > 1) go(index + 1)
                },
            )
        }
        // The picture is the screen's whole height, running on under the rows below the words (they sit over its foot)
        val artPx = with(androidx.compose.ui.platform.LocalDensity.current) { artHeight.roundToPx() }
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = -scroll().coerceAtMost(artPx.toFloat()) * rise() }
                // (the picture's box is exactly the screen's shape, so a backdrop shows whole and not zoomed in: it moves slower than
                // the page, so its top is always above the screen, and needs no spare picture to slide into view)
                // The picture lifts away a little faster than the page does (as Apple TV's), so its bottom edge and the line along it
                // rise clear of the first row, which is left on the page below it
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = artPx, maxHeight = artPx))
                    layout(placeable.width, constraints.maxHeight) { placeable.place(0, 0) }
                },
        ) {
            // The next picture slides in sideways from the way you're going, fading up, while the last moves away more slowly
            // and fades out, as on Apple TV; its words come up only once it's settled
            androidx.compose.animation.AnimatedContent(
                targetState = current,
                // (by its id: the same title with something changed, as when it's added to the Library, isn't a new slide)
                contentKey = { it.id },
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = {
                    val sign = direction
                    (androidx.compose.animation.slideInHorizontally(tween(720, easing = BillboardEase)) { (it * 0.3f * sign).toInt() } +
                        androidx.compose.animation.fadeIn(tween(560, easing = BillboardEase))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(tween(720, easing = BillboardEase)) { (-it * 0.12f * sign).toInt() } +
                            androidx.compose.animation.fadeOut(tween(560, easing = BillboardEase)))
                },
                label = "billboard",
            ) { t ->
                // dark to the left, for the words
                Box(Modifier.fillMaxSize()) {
                    // (no grey card under the picture, as Art has: it covers the screen, so that was one more screen of
                    // painting in every frame for nothing; a TV's graphics are short of exactly that)
                    coil3.compose.AsyncImage(
                        model = billboardSize(fresh(t.backdrop)), contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = artAlpha.value },
                    )
                    // (each drawn only over the part it darkens: they were two more whole screens of painting every frame)
                    Box(Modifier.fillMaxSize().drawBehind {
                        drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.45f / 0.7f to Color.Black.copy(alpha = 0.2f), 1f to Color.Transparent, endX = size.width * 0.7f), size = androidx.compose.ui.geometry.Size(size.width * 0.7f, size.height))
                        drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 1f to Color.Transparent, endY = size.height * 0.18f), size = androidx.compose.ui.geometry.Size(size.width, size.height * 0.18f))
                    })
                }
            }
            // The picture's foot is only darkened a little, for the rows over it (Apple TV's: the rows sit on the picture);
            // as the page moves up the picture's bottom edge comes into view as a hard edge with a fine line along it,
            // dividing it from the page below
            Box(
                Modifier.matchParentSize().drawBehind {
                    val base = size.height
                    val p = (scroll() / (base * 0.6f)).coerceIn(0f, 1f)
                    val foot = base * 0.34f
                    drawRect(
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), startY = size.height - foot, endY = size.height),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - foot),
                        size = androidx.compose.ui.geometry.Size(size.width, foot),
                    )
                    if (p > 0f) {
                        drawLine(
                            Color.White.copy(alpha = 0.14f * p),
                            androidx.compose.ui.geometry.Offset(0f, size.height - 1f),
                            androidx.compose.ui.geometry.Offset(size.width, size.height - 1f),
                            strokeWidth = 2f,
                        )
                    }
                },
            )
        }
        // (the trailer's under all this: its bottom fades into the black too)
        if (trailerShowing) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Dx.Background)))
        TitleInfo(
            current,
            detailed = false,
            // (with the first row chosen, the picture's edge sits halfway between these buttons and the row's name: [rise]'s 34)
            modifier = Modifier.align(Alignment.BottomStart).padding(start = Dx.Gutter, bottom = height * 0.0625f + 20.dp)
                .graphicsLayer { alpha = firstWords.value; translationY = (1f - firstWords.value) * firstRise },
            animated = true,
            // (the logo of the slide showing: Home's list can change as it loads, and another slide's logo had let them in)
            onLogo = { if (it.id == firstId) logoIn = true },
            // (what's new for them says so over its logo, as Apple TV's "New Episode")
            tag = if (current.id in upcoming) "Upcoming Episode" else Labels.known[current.id]?.takeIf { it in NewForShows || it == "New Movie" },
            status = { statuses[it.id] },
            buttonsModifier = Modifier
                .onFocusChanged {
                    buttonsFocused = it.hasFocus
                    buttonsFocusedForWarm.value = it.hasFocus
                    onFocusChange(it.hasFocus)
                    if (it.hasFocus) onFocused()
                }
                // Left off Play and right off ⓘ turn the billboard (watched on the row, which sees the press before the
                // buttons do: on Play's own modifier, Left never arrived)
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (it.key == Key.DirectionDown) return@onPreviewKeyEvent !canGoDown()
                    if (titles.size < 2) return@onPreviewKeyEvent false
                    when {
                        it.key == Key.DirectionLeft && onPlay -> { go(index - 1); true }
                        it.key == Key.DirectionRight && onInfo -> { go(index + 1); true }
                        else -> false
                    }
                },
        ) {
            PlayButton(
                playLabels[current.id] ?: "Play",
                onClick = { onPlay(current) },
                modifier = Modifier.focusRequester(focus).onFocusChanged { onPlay = it.isFocused },
            )
            RoundButton(
                if (current.inLibrary) Icons.Filled.Check else Icons.Filled.Add,
                if (current.inLibrary) "In your Library" else "Add to Library",
                onClick = { stremio.setInList(current, !current.inLibrary) },
            )
            // the title's page (Apple TV's ⓘ)
            RoundButton(
                Icons.Outlined.Info, "Details", onClick = { onOpen(current) },
                modifier = Modifier.onFocusChanged { onInfo = it.isFocused },
            )
        }
        // which of them, in the middle at the bottom: going up with the picture as the page moves (not left behind over the
        // rows), and fading as it goes
        Box(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).graphicsLayer {
                val moved = scroll().coerceAtMost(artPx.toFloat())
                translationY = -moved * rise()
                alpha = (1f - moved / (artPx * 0.25f)).coerceIn(0f, 1f)
            },
        ) { Dots(titles.size, index, counting = !trailerOn && !muted) }
    }
}

/**
 * Apple TV's page dots: the one showing is a longer pill that fills with white as its time runs (it turns to the next
 * when full); the others small. [counting]: the time's running (not while a trailer plays, or the menu's over it).
 */
@Composable
private fun Dots(count: Int, index: Int, counting: Boolean) {
    if (count < 2) return
    val fill = remember { androidx.compose.animation.core.Animatable(0f) }
    var filling by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    LaunchedEffect(index, counting) {
        // (a new one starts empty, and so does one whose time starts again: the turn waits its whole time again then)
        if (filling != index || counting) { filling = index; fill.snapTo(0f) }
        if (counting) fill.animateTo(1f, tween(((1f - fill.value) * BILLBOARD_TURN_MS).toInt().coerceAtLeast(1), easing = androidx.compose.animation.core.LinearEasing))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val here = i == index
            val width by animateDpAsState(if (here) 30.dp else 7.dp, androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 380f), label = "dot")
            Box(Modifier.size(width, 7.dp).clip(CircleShape).background(Color.White.copy(alpha = if (here) 0.3f else 0.45f))) {
                if (here) Box(Modifier.fillMaxHeight().fillMaxWidth().graphicsLayer {
                    // (drawn as a scale from the left: nothing re-measured each frame)
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    scaleX = fill.value
                }.background(Color.White, CircleShape))
            }
        }
    }
}

/** How long each billboard title stays before the next */
private const val BILLBOARD_TURN_MS = 8000

/**
 * Home's vertical scrolling is owned exclusively by [PageScroller] (`Billboard` calls `toTop()`, every `Shelf` calls
 * `centre()` via `centredWhenFocused()`). Returning `0f` here prevents Compose's built-in BringIntoViewSpec from
 * firing a competing vertical scroll on the first frame of a row change.
 */
@OptIn(ExperimentalFoundationApi::class)
class HomeScrolling(private val list: androidx.compose.foundation.lazy.LazyListState, private val onBillboard: () -> Boolean) : BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> get() = PageGlide
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Every other list page's scrolling (Discover, genres, Search, Settings): the same as Home's, the row the remote moves to
 * sits in the middle of the screen and the page glides there in one soft move, so the whole app moves alike.
 */
@OptIn(ExperimentalFoundationApi::class)
object CentredScrolling : BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> get() = PageGlide
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        if (size <= 0f) 0f else settle(offset + size / 2f - containerSize / 2f, containerSize)
}

/**
 * Moving sideways along a row, the focused card's size changes a little as it lifts, which made the page move a few
 * pixels and come back (a bounce on every press): a move that small isn't made. A move to another row is far more.
 */
fun settle(distance: Float, containerSize: Float): Float = if (kotlin.math.abs(distance) < containerSize * 0.03f) 0f else distance


private val BillboardEase = androidx.compose.animation.core.CubicBezierEasing(0.22f, 0.0f, 0.12f, 1f)
/** "Today", "Tomorrow", the weekday within the week, else "2 Dec": when an episode airs */
private fun airDay(date: String): String = runCatching {
    val d = java.time.LocalDate.parse(date)
    val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), d)
    when {
        days <= 0L -> "Today"
        days == 1L -> "Tomorrow"
        days < 7L -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        else -> "${d.dayOfMonth} ${d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())}"
    }
}.getOrDefault(date)

/** The labels that mean a show they're watching has something new to watch */
private val NewForShows = setOf("New Episode", "New Season")

/** When rows that came late (skeletons) may be built: after the remote has been still, one at a time */
private object RowBuilder {
    val turn = kotlinx.coroutines.sync.Mutex()
    private var lastKey = 0L
    fun keyed() { lastKey = android.os.SystemClock.uptimeMillis() }
    fun sinceKey() = android.os.SystemClock.uptimeMillis() - lastKey
}
