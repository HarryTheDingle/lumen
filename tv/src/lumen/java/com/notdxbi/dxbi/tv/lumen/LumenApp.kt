package com.notdxbi.dxbi.tv.lumen

import kotlinx.coroutines.asCoroutineDispatcher
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Border
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import coil3.compose.AsyncImage
import coil3.request.crossfade
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Engine
import com.notdxbi.dxbi.tv.lumen.live.LiveTvScreen
import com.notdxbi.dxbi.tv.phone.Load
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lumen on a TV: its own screens over Stremio's page, which keeps doing Stremio's work underneath
 * ([Engine]), as in the iPad app. Worked by remote: every screen is native, the page is never shown.
 */
@Composable
fun LumenApp(engine: Engine) {
    val context = LocalContext.current
    // pictures come up with a soft fade as they arrive, not a pop
    // (with an app's own name as its user agent: Wikimedia turns away OkHttp's default one, and every cast photo from
    // Wikipedia came back refused, leaving only initials)
    remember {
        Tmdb.init(context.applicationContext.cacheDir)
        CheckedArt.start(context.applicationContext, engine.core.sync)
        Labels.start(engine.core.sync, context.applicationContext.cacheDir)
    }
    LaunchedEffect(Unit) { Tmdb.warmOriginCache() }
    coil3.compose.setSingletonImageLoaderFactory { ctx ->
        val client = okhttp3.OkHttpClient.Builder()
            .addNetworkInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", "Lumen/1.0 (Android TV)").build()) }
            .build()
        coil3.ImageLoader.Builder(ctx)
            .crossfade(450)
            // (fewer pictures kept on a box with little memory: SmallBox)
            .apply {
                if (com.notdxbi.dxbi.tv.SmallBox.isSmall(ctx)) {
                    memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(com.notdxbi.dxbi.tv.SmallBox.PICTURE_BYTES).build() }
                }
            }
            // (posters decoded on two low-priority threads: decoding a row's worth at once on the normal ones took the cores
            // the page needed to move, the hitch on the first trip down Home)
            .decoderCoroutineContext(ImageThreads.dispatcher)
            // (metahub's pictures swapped for checked TMDB ones as they load: CheckedArt.kt)
            .components {
                add(CheckedArt.Swap)
                add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { client }))
            }
            .build()
    }
    // (Stremio's state is read and turned into screens' data off the main thread, so moving never waits for it)
    val scope = rememberCoroutineScope { Dispatchers.Default }
    val stremio = remember { Stremio(context.applicationContext, engine, scope) }
    Warm.stremio = stremio
    LumenTheme {
        val account by stremio.account.collectAsState()
        val ready by stremio.ready.collectAsState()
        val viewers by stremio.viewers.collectAsState()
        val chosen by stremio.profileChosen.collectAsState()
        val pendingDeepLink by com.notdxbi.dxbi.tv.Phone.pendingTitle.collectAsState()
        val pendingSportsLink by com.notdxbi.dxbi.tv.Phone.pendingSports.collectAsState()
        val pendingSearchLink by com.notdxbi.dxbi.tv.Phone.pendingSearch.collectAsState()
        val hasDeepLink = pendingDeepLink != null || pendingSportsLink != null || pendingSearchLink != null
        val needsAddons by engine.needsAddons.collectAsState()
        val settingUpStreams by engine.settingUpStreams.collectAsState()
        val bringing by engine.bringing.collectAsState()
        LaunchedEffect(hasDeepLink) {
            if (hasDeepLink && !chosen) stremio.profileChosen.value = true
        }
        val a = account
        when {
            a == null && !ready -> Starting()
            // (Lumen's own sign-in: a page on their phone, or typed here)
            a != null && !a.signedIn -> LumosSignIn(stremio)
            bringing -> LumosAddons(stremio)
            needsAddons || settingUpStreams -> StreamsSetup(stremio)
            viewers.size > 1 && !chosen && !hasDeepLink -> ProfilePicker(stremio) { stremio.profileChosen.value = true }
            else -> {
                Screens(stremio, scope)
                // (once in, after a crash: offer to send Harry what happened)
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(2500)
                    (context as? android.app.Activity)?.let { ProblemReport.offerAfterCrash(it, engine) }
                }
            }
        }
    }
}

@Composable
private fun Screens(stremio: Stremio, scope: CoroutineScope) {
    val context = LocalContext.current
    val watching by stremio.continueWatching.collectAsState()
    val watchSig = remember(watching) { WatchNextSync.signature(watching) }
    LaunchedEffect(watchSig) {
        withContext(Dispatchers.IO) { WatchNextSync.sync(context.applicationContext, watching) }
    }
    val liveStore = remember { com.notdxbi.dxbi.tv.live.LiveTvRuntime.store(context.applicationContext, stremio.engine) }
    LaunchedEffect(Unit) {
        delay(3_500)
        if (stremio.engine.core.signedIn && liveStore.sportsFixtures.value.isEmpty()) {
            liveStore.loadSportsFixtures()
        }
        // (the saved channels and guide read back from disk now, off the main thread, not when Live TV is first opened:
        // that took a second and more on a Mi Box, behind "Finding your channels…")
        if (stremio.engine.core.signedIn) liveStore.ensureLoaded()
    }
    val account by stremio.account.collectAsState()
    val nav = remember { Nav() }
    val feed = remember { DiscoverFeed(context.cacheDir) }
    SideEffect { com.notdxbi.dxbi.tv.Phone.stremio = stremio; com.notdxbi.dxbi.tv.Phone.feed = feed }
    // what this profile said it likes (Taste.kt): read for whoever's watching, and asked once when they have nothing watched
    val taste = remember { TasteState(context.applicationContext, feed, stremio) }
    val viewerNow by stremio.viewer.collectAsState()
    val noHistory by stremio.noHistory.collectAsState()
    LaunchedEffect(viewerNow?.id) { taste.load(null, viewerNow?.id) }
    LaunchedEffect(noHistory, taste.loadedFor, taste.current) {
        if (noHistory && taste.current == null && taste.loadedFor != null) taste.tuning = true
    }

    // Back on Discover, Search, the Calendar or Settings: the menu, as the Apple TV app's (Home's own Back goes to its top first)
    // (Discover's and the Calendar's own Back takes them to their top first, as Home's does)
    BackHandler(enabled = nav.tab != Tab.Home && !nav.menuOpen) { nav.menuOpen = true }
    // Opened on Search or Sports by a link from the home screen: Back there goes back to it (the menu is the user's own way in)
    val activity = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    }
    SideEffect { nav.leaveApp = { activity?.moveTaskToBack(true) } }
    LaunchedEffect(nav.menuOpen) { if (nav.menuOpen) nav.fromOutside = false }
    BackHandler(enabled = nav.fromOutside && nav.pages.isEmpty() && !nav.menuOpen) {
        nav.fromOutside = false
        activity?.moveTaskToBack(true)
    }
    // a new screen: the remote starts on its name in the corner
    var lastTab by remember { mutableStateOf(nav.tab) }
    LaunchedEffect(nav.tab) {
        if (nav.tab == lastTab) return@LaunchedEffect
        lastTab = nav.tab
        delay(60)
        runCatching { nav.tabFocus.requestFocus() }
    }

    // Play, everywhere: the loading screen, then the player
    val launcher = remember { Launcher(stremio, scope) }
    // a player whose stream failed while loading: the loading screen up again behind it, for the next best
    val retrying by LoadingHandoff.retries.collectAsState()
    LaunchedEffect(retrying) { if (retrying != null) launcher.retry() }
    val play: (Title) -> Unit = { title -> launcher.play(title, watching.firstOrNull { it.title.id == title.id }?.videoId) }
    // what a preview card's menu and caption do
    // (the genre and mood tiles' pictures, decoded in the background now rather than on the main thread as rows come)
    LaunchedEffect(Unit) { Pictures.warm(context, GENRES.map { genreDrawable(it.name) } + MOODS.map { moodDrawable(it.name) }.filter { it != 0 }) }
    val watchedState = stremio.watchedIds.collectAsState()
    val turnedDownState = stremio.turnedDown.collectAsState()
    val cardActions = remember {
        CardActions(
            play = { play(it) },
            setInList = { title, add ->
                stremio.setInList(title, add)
                Toast.makeText(context, if (add) "Added to your Library" else "Removed from your Library", Toast.LENGTH_SHORT).show()
            },
            // (what's in My List already, then what's been added or taken out here)
            listMarks = combine(stremio.myList, stremio.listMarks) { rows, marks -> rows.flatMap { it.items }.associate { it.id to true } + marks }
                .stateIn(scope, SharingStarted.Eagerly, stremio.listMarks.value),
            trailer = { t -> feed.trailer(t.type, t.id) },
            watched = stremio.watchedIds,
            genres = { t -> stremio.genres(t.type, t.id) },
            turnedDown = stremio.turnedDown,
            setWatched = { t, on ->
                stremio.setWatched(t, on)
                Toast.makeText(context, if (on) "Marked as watched" else "Marked as unwatched", Toast.LENGTH_SHORT).show()
            },
            notInterested = { t ->
                stremio.notInterested(t)
                Toast.makeText(context, "${t.name} won't be suggested again", Toast.LENGTH_SHORT).show()
            },
            watchedState = watchedState,
            turnedDownState = turnedDownState,
        )
    }

    CompositionLocalProvider(LocalCardActions provides cardActions, LocalLauncher provides launcher, LocalTaste provides taste, LocalDiscoverFeed provides feed) {
    // (noted, so the corner opens the menu only when the remote moves onto it)
    CompositionLocalProvider(LocalNav provides nav) {
    Box(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && (it.key == Key.DirectionUp || it.key == Key.DirectionLeft)) nav.movedAt = System.currentTimeMillis()
        false
    }.holdBackForMenu().graphicsLayer {
        // frosted glass behind the menu: the screen blurs as it opens (read here, at draw time, so nothing recomposes)
        val f = nav.menuFrost
        val r = (28.dp.toPx() * f)
        renderEffect = if (FROST_OK && r > 0.5f) androidx.compose.ui.graphics.BlurEffect(r, r, androidx.compose.ui.graphics.TileMode.Clamp) else null
    }) {
    // a new screen's content comes up a moment after the menu closes, as Apple TV's pages do
    key(nav.tab) {
        val rise = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(Unit) {
            delay(150)
            rise.animateTo(1f, tween(Dx.Med, easing = Dx.Ease))
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = rise.value }) {
        when (nav.tab) {
            Tab.Home -> HomeScreen(
                stremio,
                nav,
                onPlay = { play(it) },
            )
            Tab.LiveTV -> LiveTvScreen(stremio.engine, nav)
            Tab.Discover -> DiscoverScreen(stremio, nav, feed)
            Tab.Search -> SearchScreen(stremio, nav)
            Tab.Calendar -> CalendarScreen(stremio, nav, feed)
            Tab.Settings -> SettingsScreen(stremio, nav)
        }
        }
    }
    // the time, top right, on every screen (the players have their own, with their controls)
    LumenClock(Modifier.align(Alignment.TopEnd))
    }

    // Apple TV's menu down the left
    val viewer by stremio.viewer.collectAsState()
    if (nav.menuOpen) SideMenu(nav, account?.email, viewer)
    // a programme or match reminder that's due shows over everything in Lumen
    com.notdxbi.dxbi.tv.lumen.live.ReminderCard(stremio.engine)
    // a channel's film or episode, to watch in Lumen: open it and play (the live player has let the channel go)
    val handoff by com.notdxbi.dxbi.tv.live.LumenHandoff.pending.collectAsState()
    LaunchedEffect(handoff) {
        val r = handoff ?: return@LaunchedEffect
        com.notdxbi.dxbi.tv.live.LumenHandoff.pending.value = null
        nav.pages.clear()
        nav.pages += Page.Details(com.notdxbi.dxbi.tv.phone.Title(id = r.id, type = r.type, name = r.name, background = r.background), play = true, videoId = r.videoId)
    }
    val pendingTitle by com.notdxbi.dxbi.tv.Phone.pendingTitle.collectAsState()
    LaunchedEffect(pendingTitle) {
        val pending = pendingTitle ?: return@LaunchedEffect
        com.notdxbi.dxbi.tv.Phone.pendingTitle.value = null
        val play = com.notdxbi.dxbi.tv.Phone.pendingTitlePlay
        val linkedVideo = com.notdxbi.dxbi.tv.Phone.pendingVideoId
        com.notdxbi.dxbi.tv.Phone.pendingTitlePlay = false
        com.notdxbi.dxbi.tv.Phone.pendingVideoId = null
        val kept = watching.firstOrNull { it.title.id == pending.id }
        val matched = kept?.title ?: pending
        // (a link starts afresh: the title alone, not on top of pages left from before, so Back goes straight home)
        nav.pages.clear()
        nav.leaving = false
        nav.menuOpen = false
        nav.pages += Page.Details(matched, play = play, videoId = if (play) linkedVideo ?: kept?.videoId else null)
        nav.fromOutside = true
    }
    val pendingSports by com.notdxbi.dxbi.tv.Phone.pendingSports.collectAsState()
    LaunchedEffect(pendingSports) {
        val fixtureId = pendingSports ?: return@LaunchedEffect
        nav.sportsFixtureId = fixtureId.takeIf { it.isNotBlank() }
        nav.sportsLinkTeam = com.notdxbi.dxbi.tv.Phone.pendingSportsTeam
        com.notdxbi.dxbi.tv.Phone.pendingSportsTeam = null
        com.notdxbi.dxbi.tv.Phone.pendingSports.value = null
        nav.pages.clear()
        nav.leaving = false
        nav.menuOpen = false
        nav.liveSection = com.notdxbi.dxbi.tv.lumen.live.LiveSection.SPORTS
        nav.tab = Tab.LiveTV
        nav.fromOutside = true
    }
    val pendingSearch by com.notdxbi.dxbi.tv.Phone.pendingSearch.collectAsState()
    LaunchedEffect(pendingSearch) {
        val query = pendingSearch ?: return@LaunchedEffect
        com.notdxbi.dxbi.tv.Phone.pendingSearch.value = null
        nav.menuOpen = false
        nav.search(query)
        nav.fromOutside = true
    }
    // (lumen://listen: to Search unless it's already in front; the Search screen does the listening)
    val pendingListen by com.notdxbi.dxbi.tv.Phone.pendingListen.collectAsState()
    LaunchedEffect(pendingListen) {
        if (!pendingListen) return@LaunchedEffect
        nav.menuOpen = false
        if (nav.tab != Tab.Search || nav.pages.isNotEmpty()) nav.search(nav.query)
    }
    com.notdxbi.dxbi.tv.lumen.live.BackToChannelCard(stremio.engine)

    // Back: the top page fades out, then goes (the effect restarts if Back is pressed again, which finishes it at once)
    LaunchedEffect(nav.leaving) {
        if (nav.leaving) {
            // (after the page's fade has run its course: PageWindow fades it over Dx.Med, a little over for the last frames)
            delay(Dx.Med + 60L)
            nav.finishBack()
        }
    }

    // the pages over the tab, each in its own window
    nav.pages.forEachIndexed { i, page ->
        key(page, i) {
            CompositionLocalProvider(
                LocalCovered provides (i < nav.pages.lastIndex),
                LocalLeaving provides (nav.leaving && i == nav.pages.lastIndex),
                LocalUncovering provides (nav.leaving && i == nav.pages.lastIndex - 1),
            ) {
                when (page) {
                    is Page.Details -> TitlePage(stremio, nav, page.title, page.play, page.videoId)
                    is Page.Person -> PersonPage(stremio, nav, page)
                    Page.Networks -> PageWindow(onBack = { nav.back() }) { NetworksScreen(stremio) }
                    Page.Rate -> RatePage(stremio, nav)
                    is Page.Genre -> GenrePage(nav, feed, page.name)
                    is Page.Genius -> GeniusPage(nav, feed, stremio, page.mood)
                    is Page.Chain -> ChainPage(nav, stremio, page.name, page.titles)
                    is Page.Franchise -> FranchisePage(stremio, nav, page.id, page.name)
                    is Page.Studio -> StudioPage(stremio, nav, page)
                    Page.Profiles -> PageWindow(onBack = { nav.back() }) { ProfilePicker(stremio) { nav.back() } }
                }
            }
        }
    }

    // first time on a profile with nothing watched (or Settings → Tune Suggestions)
    if (taste.tuning) {
        TasteSetup(taste, viewerNow?.name) { done -> taste.finish(done) }
    }

    // TorBox uncached download ready banner, shown over everything until played or dismissed
    TorBoxReadyBanner(stremio, launcher)

    // over everything while a title's starting
    if (launcher.title != null) LoadingScreen(launcher)
    }
    }
}

@Composable
private fun TorBoxReadyBanner(stremio: Stremio, launcher: Launcher) {
    val downloads by stremio.torBoxDownloads.collectAsState()
    val ready = downloads.firstOrNull { it.ready } ?: return
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(ready.torrentId) {
        delay(80)
        runCatching { playFocus.requestFocus() }
    }

    fun dismiss() = stremio.dismissTorBoxDownload(ready.torrentId)
    fun playReady() {
        dismiss()
        if (ready.id.isBlank()) return
        val type = ready.type.ifBlank { "movie" }
        val item = Title(id = ready.id, type = type, name = ready.title.ifBlank { ready.id })
        stremio.open(type, ready.id, ready.videoId, again = true)
        launcher.play(item, ready.videoId)
    }

    PageWindow(onBack = { dismiss() }, fadeIn = true, clock = false) {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = Dx.Gutter, bottom = Dx.Gutter)
                    .width(380.dp)
                    .background(Dx.Raised.copy(alpha = 0.96f), RoundedCornerShape(Dx.RPanel))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(Dx.RPanel))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "TorBox download finished",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF4ADE80),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    "${ready.title.ifBlank { "Download" }} is ready to watch",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill(
                        text = "Play",
                        selected = true,
                        onClick = { playReady() },
                        modifier = Modifier.focusRequester(playFocus),
                    )
                    Pill(
                        text = "Dismiss",
                        selected = false,
                        onClick = { dismiss() },
                    )
                }
            }
        }
    }
}

@Composable
private fun Starting() {
    Box(Modifier.fillMaxSize().background(Dx.Background), contentAlignment = Alignment.Center) {
        Logo(130.dp)
    }
}

/**
 * A text box worked by remote: choosing it (OK) opens the TV's keyboard, and Done or Back closes it
 * again. (A text field that's simply moved onto would open the keyboard at once, and keep the arrows.)
 */
@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(Dx.RCard),
    /** Set true to open the keyboard without OK being pressed (Search, as it opens) */
    open: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    /** The keyboard's Done (or Search) goes on down to what's below, as Search's results, with the keyboard put away */
    downWhenDone: Boolean = false,
) {
    var editing by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(open) { if (open) editing = true }
    val box = remember { FocusRequester() }
    val input = remember { FocusRequester() }
    val password = type == KeyboardType.Password
    // (the box the remote goes back to isn't there until typing has finished: focus is asked of it once it's drawn, not at
    // once, which found nothing and dropped the remote on the screen's name in the corner. [then]: a move to make after, as
    // Down out of the box with the keyboard away goes on to the results)
    var refocus by remember { mutableStateOf<androidx.compose.ui.focus.FocusDirection?>(null) }
    // (counted, not a flag set back: setting it back restarted the effect below, which stopped before it had moved)
    var refocusAsked by remember { mutableStateOf(0) }
    var boxFocused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    fun done(then: androidx.compose.ui.focus.FocusDirection? = null) {
        keyboard?.hide()
        editing = false
        refocus = then
        refocusAsked++
    }
    LaunchedEffect(refocusAsked) {
        if (refocusAsked == 0) return@LaunchedEffect
        // (a few frames at most for the box to be drawn and take it)
        for (i in 0 until 20) {
            androidx.compose.runtime.withFrameNanos { }
            if (editing) return@LaunchedEffect
            if (boxFocused) break
            runCatching { box.requestFocus() }
        }
        delay(60)
        refocus?.let { focusManager.moveFocus(it) }
        refocus = null
    }
    LaunchedEffect(editing) { if (editing) runCatching { input.requestFocus() } }
    // The keyboard closed by its own Back (which the box never sees): out of typing too, so the remote moves on again
    // (soon: the text box has lost the remote by then, and a press in the meantime started from nowhere, the corner)
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val keyboardUp = WindowInsets.isImeVisible
    var keyboardSeen by remember { mutableStateOf(false) }
    // (not while the voice typing the remote's mic starts has the keyboard away or the window: the box has to stay for what it types)
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(editing, keyboardUp, windowFocused) {
        if (!editing) { keyboardSeen = false; return@LaunchedEffect }
        if (keyboardUp) keyboardSeen = true
        else if (keyboardSeen && windowFocused) { delay(400); done() }
    }

    if (editing) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 18.sp),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done(if (downWhenDone) androidx.compose.ui.focus.FocusDirection.Down else null) }),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = modifier
                .fillMaxWidth()
                .focusRequester(input)
                .onPreviewKeyEvent {
                    when {
                        it.type == KeyEventType.KeyUp && it.key == Key.Back -> { done(); true }
                        // (up or down with the keyboard away: out of the box, so the next press moves on)
                        it.type == KeyEventType.KeyDown && (it.key == Key.DirectionUp || it.key == Key.DirectionDown) -> {
                            done(if (it.key == Key.DirectionDown) androidx.compose.ui.focus.FocusDirection.Down else androidx.compose.ui.focus.FocusDirection.Up)
                            true
                        }
                        else -> false
                    }
                }
                .background(Color.White.copy(alpha = 0.16f), shape)
                .border(1.5.dp, Color.White.copy(alpha = 0.6f), shape)
                .padding(horizontal = if (leading != null) 22.dp else 16.dp, vertical = 14.dp),
        )
    } else {
        Surface(
            // (the box goes while typing without saying it lost the remote: left as focused, it never asked for it back)
            onClick = { boxFocused = false; editing = true },
            modifier = modifier.fillMaxWidth().focusRequester(box).onFocusChanged { boxFocused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.08f),
                contentColor = Color.White,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
            ),
            
            scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
        ) {
            val shown = if (password) "•".repeat(value.length) else value
            androidx.compose.foundation.layout.Row(
                Modifier.padding(horizontal = if (leading != null) 22.dp else 16.dp, vertical = 14.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                leading?.invoke()
                Text(
                    shown.ifEmpty { label },
                    fontSize = 18.sp,
                    color = if (value.isEmpty()) androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.5f) else Color.Unspecified,
                )
            }
        }
    }
}

/** Two background-priority threads for decoding pictures: the screen's own work always goes first */
object ImageThreads {
    val dispatcher: kotlinx.coroutines.CoroutineDispatcher by lazy {
        val count = java.util.concurrent.atomic.AtomicInteger()
        java.util.concurrent.Executors.newFixedThreadPool(2) { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "lumen-images-${count.incrementAndGet()}")
        }.asCoroutineDispatcher()
    }
}
