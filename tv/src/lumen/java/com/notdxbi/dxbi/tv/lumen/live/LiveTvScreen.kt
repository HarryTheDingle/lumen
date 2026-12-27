package com.notdxbi.dxbi.tv.lumen.live

import com.notdxbi.dxbi.tv.phone.festiveTint
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewList
import kotlinx.coroutines.flow.first
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.R
import com.notdxbi.dxbi.tv.live.LiveMiniPlayer
import com.notdxbi.dxbi.tv.live.LiveTvRuntime
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.live.QrSetupPairing
import com.notdxbi.dxbi.tv.lumen.Dx
import com.notdxbi.dxbi.tv.lumen.Nav
import com.notdxbi.dxbi.tv.lumen.Tab
import com.notdxbi.dxbi.tv.lumen.Pill
import com.notdxbi.dxbi.tv.phone.Engine
import kotlinx.coroutines.delay
import lumos.iptv.CanonicalChannel

/**
 * Live TV: the guide (with its header and the channel playing in the corner), Find a channel and Sports, chosen under
 * Live TV in Lumen's menu.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LiveTvScreen(engine: Engine, nav: Nav) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val store = remember { LiveTvRuntime.store(context, engine) }

    LaunchedEffect(Unit) {
        store.ensureLoaded()
    }
    // (first open: the loading screen until the providers and guide have answered; "no channels" only after that)
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withTimeoutOrNull(30_000L) {
            delay(1_200L)
            androidx.compose.runtime.snapshotFlow { store.uiState.value }.first { !it.loading && !it.refreshing }
        }
        settled = true
    }

    val uiState by store.uiState.collectAsState()
    val channels by store.channels.collectAsState()
    val mainGuideRows by store.mainGuideRows.collectAsState()
    val prefs by store.prefs.collectAsState()
    val sources by store.sources.collectAsState()
    val restored by store.restored.collectAsState()
    val pairing by store.setupPairing.collectAsState()
    val enrichments by store.enrichments.collectAsState()
    val epgVersion by store.epgVersion.collectAsState()
    val miniSession by LiveMiniPlayer.session.collectAsState()
    val miniPlayerActive = miniSession != null

    // the page is chosen under Live TV in Lumen's own menu (one menu for everything)
    val activeSection = nav.liveSection.let { if (it == LiveSection.SETTINGS || it == LiveSection.FAVOURITES) LiveSection.TV_GUIDE else it }
    var railOpen by remember { mutableStateOf(false) }
    var catchupChannel by remember { mutableStateOf<CanonicalChannel?>(null) }
    var programmePage by remember { mutableStateOf<ProgrammeTarget?>(null) }
    var pageClosedAt by remember { mutableLongStateOf(0L) }
    var heroSelection by remember {
        mutableStateOf<HeroSelection>(
            HeroSelection.Empty("Live TV", "Loading UK TV guide and channels…"),
        )
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(catchupChannel) {
        catchupChannel?.let { store.fetchChannelArchiveEpg(it) }
    }

    // Stop kept mini-player when leaving Tab.LiveTV or backgrounding without launching fullscreen
    DisposableEffect(Unit) {
        LiveMiniPlayer.hosts++
        onDispose {
            LiveMiniPlayer.hosts = (LiveMiniPlayer.hosts - 1).coerceAtLeast(0)
            if (!LiveMiniPlayer.openingFullscreen) {
                LiveMiniPlayer.stop(store)
            }
        }
    }
    var resumedAt by remember { mutableLongStateOf(0L) }
    val miniRequester = remember { FocusRequester() }
    var miniFocused by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!LiveMiniPlayer.openingFullscreen) {
                        LiveMiniPlayer.stop(store)
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    LiveMiniPlayer.openingFullscreen = false
                    resumedAt = android.os.SystemClock.uptimeMillis()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val railRequesters = remember { LiveSection.entries.associateWith { FocusRequester() } }
    val contentRequester = remember { FocusRequester() }
    val favSet = remember(prefs.favourites) { prefs.favourites.toHashSet() }

    val closeRail: () -> Unit = {
        railOpen = false
        runCatching { contentRequester.requestFocus() }
    }

    // Back first goes to the small screen of what's playing (OK there: back to full screen), then opens Lumen's menu,
    // opened out at Live TV's pages (and not on the Back that just closed the player)
    BackHandler(enabled = !nav.menuOpen && catchupChannel == null && pairing == null && programmePage == null) {
        if (android.os.SystemClock.uptimeMillis() - resumedAt < 700) return@BackHandler
        if (miniSession != null && !miniFocused && runCatching { miniRequester.requestFocus() }.isSuccess) return@BackHandler
        nav.menuOpen = true
    }
    BackHandler(enabled = pairing != null && catchupChannel == null) {
        store.stopQrSetup()
    }
    BackHandler(enabled = catchupChannel != null) {
        catchupChannel = null
    }

    LaunchedEffect(activeSection) {
        delay(120)
        if (!railOpen) {
            runCatching { contentRequester.requestFocus() }
        }
    }

    val resolvedHero = remember(heroSelection, enrichments) {
        when (val sel = heroSelection) {
            is HeroSelection.Programme -> {
                val enriched = sel.programme?.id?.let { enrichments[it] }
                if (enriched != null) sel.copy(enrichment = enriched) else sel
            }
            is HeroSelection.Channel -> {
                val enriched = sel.nowProgramme?.id?.let { enrichments[it] }
                if (enriched != null) sel.copy(enrichment = enriched) else sel
            }
            else -> sel
        }
    }

    // The guide always has its header; the other pages get the same one (the small screen top left, the programme's
    // words and picture beside it) while something is playing, so Back from a match lands on the same layout
    val showHero = activeSection == LiveSection.TV_GUIDE
    // (only the guide has the small screen: leaving it for sports, search or favourites stops the picture)
    LaunchedEffect(activeSection, miniSession != null) {
        if (activeSection != LiveSection.TV_GUIDE && miniSession != null && !LiveMiniPlayer.openingFullscreen) LiveMiniPlayer.stop(store)
    }
    val playingNow = remember(miniSession?.channel?.id, nowMs / 60_000L) {
        miniSession?.let { s ->
            store.programmesInWindow(s.channel, nowMs, nowMs + 1).firstOrNull()
        }
    }
    val headerHero = if (activeSection == LiveSection.TV_GUIDE) resolvedHero
    else miniSession?.let { HeroSelection.Channel(it.channel, playingNow, null, playingNow?.id?.let { id -> enrichments[id] }) } ?: resolvedHero

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Dx.Background),
    ) {
        // a soft wash of the highlighted channel's colour behind the guide's top (one gradient, its colour easing across
        // as the remote moves: next to nothing for the TV to draw)
        if (activeSection == LiveSection.TV_GUIDE) {
            val washName = when (val sel = headerHero) {
                is HeroSelection.Programme -> sel.row.guideChannel.name
                is HeroSelection.Channel -> sel.channel.name
                else -> null
            }
            val wash by androidx.compose.animation.animateColorAsState(
                washName?.let { channelWashColour(it) } ?: Color.Transparent,
                androidx.compose.animation.core.tween(Dx.Slow, easing = Dx.Ease),
                label = "wash",
            )
            Box(
                Modifier.fillMaxWidth().height(300.dp).drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            0f to wash.copy(alpha = wash.alpha * 0.5f),
                            0.55f to wash.copy(alpha = wash.alpha * 0.16f),
                            1f to Color.Transparent,
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.18f, 0f),
                            radius = minOf(size.width * 0.75f, size.height * 1.1f),
                        ),
                    )
                },
            )
        }
        if (activeSection == LiveSection.TV_GUIDE && showHero) {
            GuideBackdrop(selection = headerHero, onArtworkError = { chId, prog -> store.enrichIfMissing(chId, prog, forceArtwork = true) })
        }
        // Christmas: festive colours at the top of the guide, under its header (and under the mini player)
        if (activeSection == LiveSection.TV_GUIDE && com.notdxbi.dxbi.tv.phone.Festive.touches.collectAsState().value.colours) {
            Box(Modifier.fillMaxWidth().height(320.dp).festiveTint(true))
        }
        Column(modifier = Modifier.fillMaxSize()) {
            // the page's name top left (the clock is top right, as on all of Lumen's screens): its own strip, so nothing
            // below runs under either
            // (the Sports page carries its own tag in its list, so the tag scrolls away with the page and nothing cuts off under it)
            if (activeSection != LiveSection.SPORTS) LivePageTag(activeSection, nav)
            if (showHero) {
                GuideHeader(
                    selection = headerHero,
                    nowMs = nowMs,
                    leading = miniSession?.let { session -> {
                        CornerMiniPlayerCard(
                            session = session,
                            store = store,
                            onResumeFullscreen = {
                                val catchup = session.catchupProgramme
                                if (catchup != null) {
                                    store.playCatchup(context = context, channel = session.channel, programme = catchup, zapChannelIds = session.zapChannelIds, skipConflictCheck = true)
                                } else {
                                    store.playLive(context = context, channel = session.channel, streamId = session.activeStream?.id, zapChannelIds = session.zapChannelIds, skipConflictCheck = true)
                                }
                            },
                            onStop = { LiveMiniPlayer.stop(store) },
                            focusRequester = miniRequester,
                            onFocusedChange = { miniFocused = it },
                        )
                    } },
                    onArtworkError = { chId, prog ->
                        store.enrichIfMissing(chId, prog, forceArtwork = true)
                    },
                )
                Spacer(Modifier.height(8.dp))
            }

            uiState.error?.let { err ->
                Text(
                    text = err,
                    fontSize = 12.sp,
                    color = Dx.Danger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF231317))
                        .padding(horizontal = Dx.Gutter, vertical = 6.dp),
                )
            }

            // (Home's page glide for every page here: the guide has its own, softer, for its short rows)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.notdxbi.dxbi.tv.lumen.CentredScrolling) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeSection) {
                    LiveSection.TV_GUIDE -> {
                        if (mainGuideRows.isEmpty() && (!settled || uiState.loading || !restored)) {
                            LiveLoading(message = "Finding your channels…")
                        } else if (restored && sources.isEmpty() && channels.isEmpty() && mainGuideRows.isEmpty() && !uiState.loading) {
                            EmptyLiveTvSetup(
                                pairing = pairing,
                                contentFocusRequester = contentRequester,
                                onStartPairing = { store.startQrSetup() },
                                onStopPairing = { store.stopQrSetup() },
                            )
                        } else {
                            LiveEpgGrid(
                                rows = mainGuideRows,
                                store = store,
                                favourites = favSet,
                                epgVersion = epgVersion,
                                isSportsMode = false,
                                contentFocusRequester = contentRequester,
                                onMoveToRail = { nav.menuOpen = true },
                                onFocusSlot = { row, prog ->
                                    heroSelection = HeroSelection.Programme(row = row, programme = prog)
                                },
                                onOpenCatchup = { ch -> catchupChannel = ch },
                                playingChannelId = miniSession?.channel?.id,
                                returnedKey = resumedAt,
                                onOpenProgramme = { row, prog, zap -> programmePage = ProgrammeTarget(row, prog, zap) },
                                restoreFocusKey = pageClosedAt,
                                // (every channel the provider has: Find a channel lists them by group)
                                onSeeMore = { nav.liveSection = LiveSection.SEARCH },
                            )
                        }
                    }

                    LiveSection.SPORTS -> {
                        SportsHomeView(
                            store = store,
                            hideSportsScores = prefs.hideSportsScores,
                            contentFocusRequester = contentRequester,
                            onMoveToRail = { nav.menuOpen = true },
                            nav = nav,
                        )
                    }

                    LiveSection.FAVOURITES -> Unit

                    LiveSection.SEARCH -> {
                        LiveSearchView(
                            store = store,
                            hideSportsScores = prefs.hideSportsScores,
                            nowMs = nowMs,
                            miniPlayerActive = miniPlayerActive,
                            contentFocusRequester = contentRequester,
                            onMoveToRail = { nav.menuOpen = true },
                            onOpenCatchup = { ch -> catchupChannel = ch },
                            onOpenSport = { sport ->
                                context.getSharedPreferences("lumen_sports", android.content.Context.MODE_PRIVATE).edit().putString("start", sport).apply()
                                nav.liveSection = LiveSection.SPORTS
                            },
                        )
                    }

                    LiveSection.SETTINGS -> {
                        LiveSettingsView(
                            store = store,
                            miniPlayerActive = miniPlayerActive,
                            contentFocusRequester = contentRequester,
                            onMoveToRail = { nav.menuOpen = true },
                        )
                    }
                }
            }
            }
        }

        programmePage?.let { t ->
            ProgrammePage(
                store = store,
                row = t.row,
                programme = t.programme,
                zapChannelIds = t.zap,
                favourite = t.row.linkedChannel?.id in favSet,
                onOpenCatchup = { ch -> catchupChannel = ch },
                onClose = { programmePage = null; pageClosedAt = android.os.SystemClock.uptimeMillis() },
            )
        }

        catchupChannel?.let { selected ->
            val catchupProgrammes = remember(selected.id, epgVersion) {
                store.catchupFor(selected, System.currentTimeMillis())
            }
            CatchupModal(
                channel = selected,
                programmes = catchupProgrammes,
                onPlayProgramme = { prog ->
                    catchupChannel = null
                    store.playCatchup(context, selected, prog)
                },
                onClose = { catchupChannel = null },
            )
        }

        val activePairing = pairing
        if (activePairing != null && (sources.isNotEmpty() || channels.isNotEmpty() || mainGuideRows.isNotEmpty())) {
            QrPairingModal(
                pairing = activePairing,
                onClose = { store.stopQrSetup() },
            )
        }
    }
}

@Composable
private fun CornerMiniPlayerCard(
    session: LiveMiniPlayer.Session,
    store: LiveTvStore,
    onResumeFullscreen: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocusedChange: (Boolean) -> Unit = {},
) {
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    val isBuffering by session.engine.isBuffering.collectAsState()

    DisposableEffect(session.engine) {
        onDispose {
            playerViewRef?.let { pv -> session.engine.detachPlayerView(pv) }
        }
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        GlassTile(
            onClick = onResumeFullscreen,
            onLongClick = onStop,
            modifier = Modifier
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { onFocusedChange(it.isFocused || it.hasFocus) }
                .width(MINI_W)
                .height(MINI_H),
            shape = RoundedCornerShape(Dx.RCard),
            fillColor = Color.Black,
            focusedFillColor = Color.Black,
            borderColor = LivePalette.GlassBorder,
            focusedScale = Dx.FocusRow,
        ) { focused, _ ->
            Box(Modifier.fillMaxSize()) {
                // (made again each time the full-screen player hands the picture back: this screen can sit unchanged behind
                // it, and the full screen takes the picture off the old view, which was then left black)
                key(session.handOver) {
                    AndroidView(
                        factory = { ctx ->
                            (LayoutInflater.from(ctx).inflate(R.layout.live_mini_player_view, null, false) as PlayerView).also { pv ->
                                playerViewRef = pv
                                session.engine.attachPlayerView(pv, AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
                            }
                        },
                        update = { pv ->
                            playerViewRef = pv
                            session.engine.attachPlayerView(pv, AspectRatioFrameLayout.RESIZE_MODE_ZOOM)
                        },
                        onRelease = { pv ->
                            session.engine.detachPlayerView(pv)
                            if (playerViewRef === pv) playerViewRef = null
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Subtle bottom scrim for channel label and OK hint
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.85f),
                            ),
                        ),
                )

                if (isBuffering) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Buffering…",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = session.channel.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

    }
}

@Composable
private fun EmptyLiveTvSetup(
    pairing: QrSetupPairing?,
    contentFocusRequester: FocusRequester,
    onStartPairing: () -> Unit,
    onStopPairing: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (pairing != null) {
            QrSetupCard(pairing = pairing, onClose = onStopPairing)
        } else {
            Column(
                modifier = Modifier.width(520.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("No Live TV yet", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Scan the code with your phone to add your Xtream, M3U or Stalker provider.",
                    fontSize = 14.sp,
                    color = Dx.Muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Pill(
                    text = "Add a provider with your phone",
                    selected = true,
                    modifier = Modifier.focusRequester(contentFocusRequester),
                    onClick = onStartPairing,
                )
            }
        }
    }
}


/** A programme whose page is open, from the guide */
private data class ProgrammeTarget(val row: lumos.iptv.GuideChannelRow, val programme: lumos.iptv.EpgProgramme, val zap: List<String>)

/** The Live TV page's name in a small capsule top left, as Lumen's other screens have (it isn't chosen with the remote) */
@Composable
internal fun LivePageTag(section: LiveSection, nav: Nav, compact: Boolean = false) {
    val (label, icon) = when (section) {
        LiveSection.SEARCH -> "Find a channel" to androidx.compose.material.icons.Icons.Filled.Search
        LiveSection.SPORTS -> "Sports" to androidx.compose.material.icons.Icons.Filled.EmojiEvents
        LiveSection.SETTINGS -> "Live TV settings" to androidx.compose.material.icons.Icons.Filled.Settings
        else -> "Guide" to androidx.compose.material.icons.Icons.Filled.ViewList
    }
    Box((if (compact) Modifier else Modifier.fillMaxWidth()).height(66.dp)) {
        Row(
            Modifier.padding(start = Dx.Gutter - 8.dp, top = 22.dp)
                // (the menu grows out of this pill: it fades as the menu covers it)
                .onGloballyPositioned { nav.tagSize = it.size }
                .graphicsLayer { alpha = if (nav.menuOpen) (1f - nav.menuFrost * 4f).coerceIn(0f, 1f) else 1f }
                .background(com.notdxbi.dxbi.tv.lumen.PILL_GLASS, RoundedCornerShape(50))
                .border(1.dp, GlassRim, RoundedCornerShape(50))
                .padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(22.dp).background(Color.White.copy(alpha = 0.22f), androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                androidx.tv.material3.Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
    }
}
