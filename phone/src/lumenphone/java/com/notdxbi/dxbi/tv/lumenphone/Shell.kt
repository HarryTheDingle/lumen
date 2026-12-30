package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.filled.Tv
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.style.TextOverflow
import com.notdxbi.dxbi.tv.phone.Title
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.Stremio
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/** The tabs, as the iOS app has them (App.swift's AppTab): Home, Discover, TV, Library, and Search last. Profile opens from Home's picture. */
enum class Tab(val label: String, val on: ImageVector, val off: ImageVector, val iconSize: Dp = 26.dp, val iconNudge: Dp = 0.dp) {
    // (Material's house sits small and high in its box, with room under it: drawn larger and lower, so it's the size of
    // the others and as close to its name, as iOS's house.fill)
    Home("Home", Icons.Filled.Home, Icons.Outlined.Home, iconSize = 30.dp, iconNudge = 2.dp),
    Discover("Discover", Icons.Filled.GridView, Icons.Outlined.GridView),
    Live("TV", Icons.Filled.Tv, Icons.Outlined.Tv),
    Library("Library", Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary),
    Search("Search", Icons.Filled.Search, Icons.Outlined.Search),
}

/** How tall the floating tab bar is, and the gap under it: screens leave this much room above the gesture bar */
private val BarHeight = 64.dp
private val BarGap = 10.dp

/**
 * The app once they're in: the tabs and the pages on them. On a phone (and the Fold folded) the tabs are a bar
 * along the bottom; with room (the Fold opened out, a tablet, a wide window) they go down the side, as the iPad's
 * sidebar does. Which one is chosen by [AppLayout], never by what device it is. Every tab keeps its own stack of
 * pages (a title, a cast member, Profile), so tabs and their scroll positions survive pushes, tab switches and folding.
 */
@Composable
fun Shell(stremio: Stremio, layout: AppLayout) {
    val scope = rememberCoroutineScope()
    val nav = remember { AppNav(scope) }
    val launcher = remember { Launcher(stremio, scope) }
    val actions = remember { TitleActions(stremio, nav, launcher) }
    val haze = remember { HazeState() }
    val bottomBar = layout.compact

    CompositionLocalProvider(LocalTitleActions provides actions, LocalLauncher provides launcher) {
        Box(Modifier.fillMaxSize().background(Dx.Background)) {
            Row(Modifier.fillMaxSize()) {
                if (!bottomBar) SideRail(nav.tab) { nav.select(it) }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // (the screens draw under the status bar and the bar, and leave room for them where they need it)
                    val gesture = navigationBarHeight()
                    // (the bar stays on pushed pages too, as the iOS tab bar does on a title)
                    val barShown = bottomBar
                    val bottomSpace = gesture + if (barShown) BarHeight + BarGap else 0.dp
                    Box(Modifier.fillMaxSize().haze(haze)) {
                        NavStack(
                            nav,
                            root = { tab ->
                                // (Discover, Library and Search are the placeholders until their screens are merged in: they take
                                // [onOpen], and anything they open pushes a title page here)
                                when (tab) {
                                    Tab.Home -> HomeScreen(stremio, layout, bottomSpace, onProfile = { nav.push(Page.Profile) }, onMood = { nav.push(Page.Genius(it.name)) }, onOpen = { nav.open(it) })
                                    Tab.Discover -> DiscoverScreen(stremio, layout, bottomSpace, onOpen = { nav.open(it) })
                                    Tab.Library -> LibraryScreen(stremio, layout, bottomSpace, onCalendar = { nav.push(Page.Calendar) }, onOpen = { nav.open(it) })
                                    Tab.Live -> com.notdxbi.dxbi.tv.lumenphone.live.LiveTab(stremio, layout, bottomSpace)
                                    Tab.Search -> SearchScreen(stremio, layout, bottomSpace, onOpen = { nav.open(it) }, onPerson = { nav.push(Page.Person(it.id.toString(), it.name, it.photo)) })
                                }
                            },
                            page = { entry, active ->
                                when (val p = entry.page) {
                                    is Page.TitleOf -> TitlePage(
                                        stremio, layout, p, active, bottomSpace, onBack = { nav.pop() }, onOpen = { nav.open(it) },
                                        onPerson = { id, name, photo -> nav.push(Page.Person(id, name, photo)) },
                                        onSearch = { name -> stremio.search(name); nav.select(Tab.Search) },
                                        onDownloads = { nav.push(Page.Downloads) },
                                    )
                                    is Page.Person -> PersonPage(stremio, layout, p, bottomSpace, onOpen = { nav.open(it) }, onBack = { nav.pop() })
                                    is Page.Genius -> GeniusPage(stremio, p.mood, layout, bottomSpace, onBack = { nav.pop() }, onOpen = { nav.open(it) })
                                    Page.Downloads -> DownloadsPage(layout, bottomSpace, onBack = { nav.pop() })
                                    Page.Calendar -> CalendarPage(stremio, layout, bottomSpace, onBack = { nav.pop() }, onOpen = { nav.open(it) })
                                    Page.Profile -> Box(Modifier.fillMaxSize()) {
                                        ProfileScreen(stremio, layout, bottomSpace)
                                    }
                                }
                            },
                        )
                    }
                    if (barShown) TabBar(nav.tab, haze, Modifier.align(Alignment.BottomCenter)) { nav.select(it) }
                }
            }
            // TorBox uncached download ready banner, shown until played or dismissed
            TorBoxReadyBanner(stremio, launcher, bottomBar)
            // Play's loading screen, over everything until the player is up
            LoadingScreen(launcher)
            com.notdxbi.dxbi.tv.lumenphone.live.LiveOverlays(stremio, launcher)
            MobileDataAsk(stremio, launcher)
        }
    }
}

@Composable
private fun TorBoxReadyBanner(stremio: Stremio, launcher: Launcher, bottomBar: Boolean) {
    val downloads by stremio.torBoxDownloads.collectAsState()
    val ready = downloads.firstOrNull { it.ready } ?: return

    fun dismiss() = stremio.dismissTorBoxDownload(ready.torrentId)
    fun playReady() {
        dismiss()
        if (ready.id.isBlank()) return
        val type = ready.type.ifBlank { "movie" }
        val item = Title(id = ready.id, type = type, name = ready.title.ifBlank { ready.id })
        stremio.open(type, ready.id, ready.videoId, again = true)
        launcher.play(item, ready.videoId)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .padding(bottom = if (bottomBar) BarHeight + BarGap else 0.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF21C1C1E))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "TorBox download finished",
                color = Dx.Good,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${ready.title.ifBlank { "Download" }} is ready to watch",
                color = Dx.Text,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Play",
                    color = Dx.OnSelected,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Dx.Selected)
                        .clickable { playReady() }
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                )
                Text(
                    "Dismiss",
                    color = Dx.Text,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { dismiss() }
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** The height of the gesture or button bar at the bottom (screens' last rows clear it) */
@Composable
private fun navigationBarHeight(): Dp =
    with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

/**
 * The tab bar, as iOS 26's: a glass pill floating over the screen (what's under it blurred and a little brighter, a
 * fine light edge, a brighter line along its top where the light catches it), every tab's icon and name white, and a
 * darker pill behind the chosen one.
 */
@Composable
private fun TabBar(current: Tab, haze: HazeState, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val pill = RoundedCornerShape(percent = 50)
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, bottom = BarGap),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .shadow(18.dp, pill, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(pill)
                .hazeChild(haze, style = HazeStyle(backgroundColor = Dx.Background, tints = listOf(HazeTint(Color.Black.copy(alpha = 0.28f)), HazeTint(Color.White.copy(alpha = 0.06f))), blurRadius = 22.dp, noiseFactor = 0f))
                // the light on the glass: brighter along the top edge, fainter round the rest
                .background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.10f), 0.35f to Color.Transparent))
                .border(0.75.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.18f))), pill)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tab.entries.forEach { t ->
                val on = t == current
                val behind by animateColorAsState(if (on) Color.Black.copy(alpha = 0.42f) else Color.Transparent, label = "tab")
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pill)
                        .background(behind)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // (iOS 26's tab bar: the symbol a touch larger than Material's 24, its name just under it)
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.BottomCenter) {
                        Icon(t.on, contentDescription = t.label, tint = Color.White, modifier = Modifier.requiredSize(t.iconSize).offset(y = t.iconNudge))
                    }
                    Text(t.label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.offset(y = (-3).dp))
                }
            }
        }
    }
}

/** The sidebar for the opened Fold and wider windows: the tabs down the left, kept clear of the cut-out, bars and gestures */
@Composable
private fun SideRail(current: Tab, onSelect: (Tab) -> Unit) {
    Column(
        Modifier
            .fillMaxHeight()
            .width(SideRailWidth)
            .background(Dx.Background)
            .border(width = 0.5.dp, color = Dx.Line, shape = RectangleShape)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Tab.entries.forEach { t ->
            val on = t == current
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(t) }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(if (on) t.on else t.off, contentDescription = t.label, tint = if (on) Dx.Selected else Dx.Muted, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(3.dp))
                Text(t.label, color = if (on) Dx.Text else Dx.Muted, style = MaterialTheme.typography.labelMedium, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}
