package com.notdxbi.dxbi.tv.lumen

import com.notdxbi.dxbi.tv.phone.FestiveGold
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateContentSize
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.border
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Title
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Lumen's screens, in the menu down the left as on Apple TV */
enum class Tab(val label: String, val icon: ImageVector) {
    Search("Search", Icons.Filled.Search),
    Home("Home", Icons.Filled.Home),
    Discover("Discover", Icons.Filled.Explore),
    LiveTV("Live TV", Icons.Filled.LiveTv),
    Calendar("Calendar", Icons.Filled.CalendarMonth),
    Settings("Settings", Icons.Filled.Settings),
}

/** A page over the tabs */
sealed interface Page {
    /** [videoId]: an episode to play (Play goes to it rather than the next one); from a channel's "Watch in Lumen" */
    data class Details(val title: Title, val play: Boolean = false, val videoId: String? = null) : Page
    /** Someone from a cast: TMDB's id for them, their name and photo (shown while it loads) */
    data class Person(val id: String, val name: String, val photo: String?) : Page
    /** Who's watching? and the accounts */
    data object Profiles : Page
    /** Settings' own pages */
    data object Networks : Page
    /** Settings → Home → Rate Movies & Series */
    data object Rate : Page
    /** A genre's own page (Discover's Genres row), and Christmas at Home */
    data class Genre(val name: String) : Page
    data object Christmas : Page
    /** Genius Browse's page for a mood, and the AI search's results: both an endless "More like" chain */
    data class Genius(val mood: String) : Page
    data class Chain(val name: String, val titles: List<Title>) : Page
    /** A studio's page (Search's studios): its films and series, from TMDB */
    data class Studio(val id: Int, val name: String, val logo: String?) : Page
    /** A franchise's page (Discover's Franchises row) */
    data class Franchise(val id: String, val name: String) : Page
}

/**
 * Where the app is: the tab, and the pages open over it. Each page is a window of its own, so the remote
 * stays in it, and Back returns to exactly where it was underneath.
 */
@Stable
class Nav {
    var tab by mutableStateOf(Tab.Home)
    val pages = mutableStateListOf<Page>()
    /** What Search looks for (a name chosen on a title's page) */
    var query by mutableStateOf("")
    /** The screen's name in the corner, to come back to after switching */
    val tabFocus = FocusRequester()
    /** The menu down the left is open */
    var menuOpen by mutableStateOf(false)
    /** How far the menu is open (0 to 1, with its animation): Lumen's screen frosts behind it by this much */
    var menuFrost by mutableStateOf(0f)
    /** The screen's name pill's size (px): the menu grows out of it */
    var tagSize by mutableStateOf(androidx.compose.ui.unit.IntSize.Zero)
    /** When it last closed (the remote lands back on the corner then, which mustn't open it again) */
    var menuClosedAt = 0L
    /** When the remote last moved up or left */
    var movedAt = 0L
    /** Home's place, kept while another tab is showing */
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val homePrefetch = PagePrefetchStrategy()
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val homeList = LazyListState(prefetchStrategy = homePrefetch)
    /** Home has had its first look (the remote starts on the billboard's Play just the once) */
    var homeStarted = false
    /** Live TV's page (Find a channel, Guide, Sports), chosen under Live TV in the menu */
    var liveSection by mutableStateOf(com.notdxbi.dxbi.tv.lumen.live.LiveSection.TV_GUIDE)
    /** A match a link asked for (the home screen's Live Sports row): Sports opens its page once the fixtures have it */
    var sportsFixtureId by mutableStateOf<String?>(null)
    /** The linked match's team, when it isn't one you follow */
    var sportsLinkTeam: lumos.iptv.SavedSportsTeam? = null

    fun open(title: Title, play: Boolean = false) {
        pages += Page.Details(title, play)
    }

    fun push(page: Page) {
        pages += page
    }

    /** The top page is fading out (it goes once that's done, see [finishBack]) */
    var leaving by mutableStateOf(false)

    /** Back: the top page fades away first; Back again while it does just takes it off at once */
    fun back() {
        if (pages.isEmpty()) return
        if (leaving) finishBack() else leaving = true
    }

    fun finishBack() {
        leaving = false
        if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
        // (opened by a link from the home screen: Back off its page goes back there, as Apple TV's Top Shelf does)
        if (pages.isEmpty() && fromOutside) {
            fromOutside = false
            leaveApp?.invoke()
        }
    }

    /** What's on screen came from a link (the home screen, its search): Back from it leaves for where it came from */
    var fromOutside by mutableStateOf(false)
    /** Puts Lumen behind whatever opened it (set by the screens, which have the activity) */
    var leaveApp: (() -> Unit)? = null

    /** Search for a name, from anywhere */
    fun search(text: String) {
        pages.clear()
        leaving = false
        query = text
        tab = Tab.Search
    }
}

/** True for a page with another over it (it stops its trailer, and opens its title again once it's on top) */
val LocalCovered = compositionLocalOf { false }

/** True for the page under the top one while the top one fades out on Back: it comes back up as the other goes, not after */
val LocalUncovering = compositionLocalOf { false }

/** True for the top page while it fades out on Back */
val LocalLeaving = compositionLocalOf { false }

/** A growing page's "my picture is in": set by the page, and the window waits for it (a little) before it opens */
val LocalPageReady = compositionLocalOf<androidx.compose.runtime.MutableState<Boolean>?> { null }

/** The app's Nav, for a page's window to open the menu from (hold Back) */
val LocalNav = androidx.compose.runtime.staticCompositionLocalOf<Nav?> { null }

/**
 * Back held down opens the menu, from anywhere (a page's window too): the press that's let go then does nothing more.
 * A quick press is Back as ever.
 */
@Composable
fun Modifier.holdBackForMenu(): Modifier {
    val nav = LocalNav.current ?: return this
    var held by remember { mutableStateOf(false) }
    return this.onPreviewKeyEvent { e ->
        if (e.key != androidx.compose.ui.input.key.Key.Back) return@onPreviewKeyEvent false
        when (e.type) {
            androidx.compose.ui.input.key.KeyEventType.KeyDown -> {
                val n = e.nativeKeyEvent
                if (n.repeatCount > 0 || n.isLongPress) {
                    if (!held) { held = true; if (!nav.menuOpen) nav.menuOpen = true }
                    true
                } else false
            }
            androidx.compose.ui.input.key.KeyEventType.KeyUp -> if (held) { held = false; true } else false
            else -> false
        }
    }
}

/**
 * The page's own window, filling the screen, fading in and out. [home]: where the remote goes when it
 * has nowhere in the page (as it's back from the player, which leaves it nowhere)
 */
@Composable
fun PageWindow(
    onBack: () -> Unit,
    dim: Float = 0f,
    home: FocusRequester? = null,
    windowAnimation: Boolean = false,
    fadeIn: Boolean = true,
    /** Black behind everything in the window (fading in with the page): nothing of the page under it shows through, even where the page is clear for a trailer playing behind it */
    solid: Boolean = false,
    /** The clock in the top right corner (the menu has the time in it already) */
    clock: Boolean = true,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                if (dim > 0f) {
                    it.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    it.setDimAmount(dim)
                } else {
                    it.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                }
                // (a page fades in with its window; the menu animates its own panel, so the window itself stays still)
                it.setWindowAnimations(if (windowAnimation) android.R.style.Animation_Toast else 0)
            }
        }
        var hasFocus by remember { mutableStateOf(false) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val life by lifecycle.currentStateFlow.collectAsState()
        val resumed = life.isAtLeast(Lifecycle.State.RESUMED)
        LaunchedEffect(resumed) {
            if (!resumed || home == null) return@LaunchedEffect
            delay(250)
            if (!hasFocus) runCatching { home.requestFocus() }
        }
        // the page comes up once it's had a moment to get its pictures, fading in (smooth rather than quick: nothing
        // is seen arriving); Back plays it the other way. Only alpha, scale and a clip move (no re-layout)
        // (a page opened from a card grows out of that card and Back returns to it; the spot is taken once, by this page)
        // (taken either way, so it isn't left for the next page; used only while growing out of cards is on: every page,
        // a title, a genre, a franchise, now just fades in, which the Mi Box does smoothly)
        val origin = remember { CardOrigin.take().takeIf { fadeIn && PAGES_GROW } }
        // A title (a solid page) opened from its card GROWS out of it, as the mock-up (mockups/motion.html, 3): its picture,
        // never faded, is shown through a rounded window that opens from the card's own box to the whole screen on
        // spring(1.0, 200), Home staying there round it and dimming a little as it goes; Back shrinks it into the same
        // slot. (It used to scale up from 90% while the window faded in over black: a dark flash, and no growing to be seen.)
        // (turned off: opening the window round the picture was too much for the Mi Box; a title fades in, as every page does,
        // once its picture is in)
        val grows = PAGES_GROW && origin != null && solid
        val cardCorner = with(androidx.compose.ui.platform.LocalDensity.current) { Dx.RCard.toPx() } * 1.13f
        val rise = remember { androidx.compose.animation.core.Animatable(if (fadeIn) 0f else 1f) }
        // (a growing page is only faded for its first and last moments, so the poster gives way to the picture as it starts;
        // a page with nowhere to grow from still fades as it did; one from a card that isn't a title fades over its first 25%)
        val shown = { r: Float -> if (grows) (r / 0.12f).coerceIn(0f, 1f) else if (origin != null && !solid) (r / 0.25f).coerceIn(0f, 1f) else r }
        val leaving = fadeIn && LocalLeaving.current
        // (a page with another over it recedes a little, as Apple TV's does)
        val covered = fadeIn && LocalCovered.current
        // (the page above is fading out on Back: this one comes back up with it, over the same time, not once it has gone, which was a
        // dim page, a pause, then a slow brightening)
        val uncovering = covered && LocalUncovering.current
        val recede by androidx.compose.animation.core.animateFloatAsState(if (covered && !uncovering) 1f else 0f, tween(if (uncovering) Dx.Med else Dx.Slow, easing = Dx.Ease), label = "recede")
        val ready = remember { mutableStateOf(!solid) }
        LaunchedEffect(Unit) {
            if (fadeIn) {
                if (!grows && solid) {
                    // (a title: fades in once its picture is in, or a third of a second at most, so it never fades up out of black)
                    kotlinx.coroutines.withTimeoutOrNull(350) { androidx.compose.runtime.snapshotFlow { ready.value }.first { it } }
                    androidx.compose.runtime.withFrameNanos { }
                    rise.animateTo(1f, tween(Dx.Slow, easing = Dx.Ease))
                } else if (grows) {
                    // (once its picture is in, or a third of a second at most: the window then opens on the picture, not black,
                    // and after the page's first heavy frames, which made the start of the growing jump)
                    kotlinx.coroutines.withTimeoutOrNull(350) { androidx.compose.runtime.snapshotFlow { ready.value }.first { it } }
                    androidx.compose.runtime.withFrameNanos { }
                    rise.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 200f, visibilityThreshold = 0.001f))
                } else {
                    delay(100)
                    rise.animateTo(1f, tween(Dx.Slow, easing = Dx.Ease))
                }
            }
        }
        LaunchedEffect(leaving) {
            // (a little longer than it came in, easing right out, so it's gone before the window is: it was taken away
            // after a fixed 300 ms while the fade, started a frame or two late, still had a sliver to go, a pop at the end)
            if (leaving) rise.animateTo(0f, tween(Dx.Med, easing = androidx.compose.animation.core.CubicBezierEasing(0.4f, 0f, 0.2f, 1f)))
        }
        // The whole window fades as one: the page, the black under it (a page that's solid) and a trailer playing behind, together,
        // over whatever is under the window. (The black faded on its own as well, and the page over it, so in the middle of a fade
        // there was more black than either screen, and then the black went all at once: a dip into black, then a pop.)
        if (window != null && fadeIn) {
            SideEffect { window.decorView.alpha = shown(rise.value) * (1f - 0.45f * recede) }
            LaunchedEffect(window) {
                androidx.compose.runtime.snapshotFlow { shown(rise.value) * (1f - 0.45f * recede) }.collect { window.decorView.alpha = it.coerceIn(0f, 1f) }
            }
        }
        if (solid && window != null) {
            // (a hair short of fully opaque, and the window said to be translucent: a window that is fully opaque makes the system stop
            // drawing what's under it, and on Back there was then nothing under the fading page but black until the page had gone)
            // (growing: the black is only inside the opening window, with Home dimmed a little round it)
            val backing = remember { RevealBacking(origin.takeIf { grows }, cardCorner) }
            SideEffect {
                window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
                window.setBackgroundDrawable(backing)
            }
            if (grows) LaunchedEffect(backing) {
                androidx.compose.runtime.snapshotFlow { rise.value }.collect { backing.t = it; backing.invalidateSelf() }
            }
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val r = rise.value
                if (grows && origin != null && size.width > 0f) {
                    // the picture grows a touch as the window opens (from 92%, around the card), so it's the poster coming forward
                    val s = (0.92f + 0.08f * r) * (1f - 0.03f * recede)
                    scaleX = s
                    scaleY = s
                    val px = origin.center.x
                    val py = origin.center.y
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(px / size.width, py / size.height)
                    if (r < 0.999f) {
                        // (the window on the screen, from the card's box to the whole screen, put into this scaled layer's own space)
                        val win = revealRect(origin, size.width, size.height, r)
                        val cr = cardCorner * (1f - (r * 1.5f).coerceAtMost(1f)) / s
                        val local = androidx.compose.ui.geometry.Rect((win.left - px) / s + px, (win.top - py) / s + py, (win.right - px) / s + px, (win.bottom - py) / s + py)
                        shape = RevealShape(local, cr)
                        clip = true
                    } else clip = false
                } else {
                    // in: 1.03 down to 1; out (Back): 1 up to 1.03; under another page: 1 down to 0.97
                    val fromCard = origin != null && !solid
                    val sc = (if (fromCard) 0.9f + 0.1f * r else 1.03f - 0.03f * r) * (1f - 0.03f * recede)
                    scaleX = sc
                    scaleY = sc
                    if (fromCard && origin != null && size.width > 0f) transformOrigin = androidx.compose.ui.graphics.TransformOrigin(origin.center.x / size.width, origin.center.y / size.height)
                }
            }.onFocusChanged { hasFocus = it.hasFocus }.holdBackForMenu()) { CompositionLocalProvider(LocalPageReady provides ready) { content() } }
        // (the clock stays still over the page as it fades in and out: it's the one under it, in the same place)
        if (clock) Box(Modifier.fillMaxSize()) { LumenClock(Modifier.align(Alignment.TopEnd)) }
    }
}

/** A title growing out of its poster (mockups/motion.html, 3): off, as it was too heavy for the Mi Box; the plain fade instead */
private const val PAGES_GROW = false

/** Where a growing page's window is, on the screen, at [r] (0: the card's box, 1: the whole screen) */
private fun revealRect(from: androidx.compose.ui.geometry.Rect, w: Float, h: Float, r: Float) = androidx.compose.ui.geometry.Rect(
    from.left * (1f - r), from.top * (1f - r), from.right + (w - from.right) * r, from.bottom + (h - from.bottom) * r,
)

/** A growing page's window: a rounded box anywhere in the layer, not its whole bounds */
private class RevealShape(val box: androidx.compose.ui.geometry.Rect, val corner: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(box, androidx.compose.ui.geometry.CornerRadius(corner, corner)))
}

/**
 * The black a solid page's window has under it (so a trailer playing between the two shows, and nothing of the screen
 * underneath). Growing out of a card ([from]), it's only inside the opening window, with the screen round it dimmed by up to
 * 45% as it opens, so the rest recedes as the mock-up does; open, it's the whole window, as it always was.
 */
private class RevealBacking(val from: androidx.compose.ui.geometry.Rect?, val corner: Float) : android.graphics.drawable.Drawable() {
    var t = if (from == null) 1f else 0f
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        val f = from
        paint.alpha = 253
        if (f == null || t >= 0.999f) { canvas.drawRect(b, paint); return }
        paint.alpha = (255 * 0.45f * t.coerceIn(0f, 1f)).toInt()
        canvas.drawRect(b, paint)
        val r = revealRect(f, b.width().toFloat(), b.height().toFloat(), t)
        val c = corner * (1f - (t * 1.5f).coerceAtMost(1f))
        paint.alpha = 253
        canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, c, c, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * The time, in a small capsule in the top right corner: on every screen of Lumen, the twin of the screen's name on the
 * left. The players show theirs in the same place with their controls (and none while just the picture shows).
 */
@Composable
fun LumenClock(modifier: Modifier = Modifier) {
    // (a page that fades its words away, a title's over its trailer, takes the clock with them)
    val modifier = modifier.graphicsLayer { alpha = ClockFade.alpha }
    var now by remember { mutableStateOf(com.notdxbi.dxbi.tv.phone.Dates.formatTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = com.notdxbi.dxbi.tv.phone.Dates.formatTime()
            delay(60_000L - System.currentTimeMillis() % 60_000L + 30L)
        }
    }
    Box(
        modifier
            .padding(top = 22.dp, end = Dx.Gutter - 8.dp)
            .background(PILL_GLASS, RoundedCornerShape(50))
            .border(1.dp, com.notdxbi.dxbi.tv.lumen.live.GlassRim, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            now, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/** How visible the clock is: a title's page fades it with its words (1 everywhere else) */
object ClockFade { var alpha by mutableStateOf(1f) }

/** The screen's name and the clock: the player buttons' glass (light, see-through), on black pages and pictures alike */
internal val PILL_GLASS = Color.White.copy(alpha = 0.14f)

/** Asks for the remote's focus once the window's up (a moment after it opens) */
@Composable
fun FocusOnOpen(requester: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) {
        delay(80)
        runCatching { requester.requestFocus() }
    }
}

/**
 * The screen's name in a small capsule in the top corner, as Apple TV has it (no logo, no tab bar): the
 * remote moving up onto it opens the menu down the left
 */
@Composable
fun ScreenTag(nav: Nav) {
    // (gone the moment the menu starts to grow out of it: the menu is where it goes, not something behind it)
    Box(
        Modifier.padding(start = Dx.Gutter - 8.dp, top = 22.dp)
            .onGloballyPositioned { nav.tagSize = it.size }
            .graphicsLayer { alpha = if (nav.menuOpen) (1f - nav.menuFrost * 4f).coerceIn(0f, 1f) else 1f },
    ) {
        val shape = RoundedCornerShape(50)
        Surface(
            onClick = { nav.menuOpen = true },
            modifier = Modifier
                .border(1.dp, com.notdxbi.dxbi.tv.lumen.live.GlassRim, shape)
                .focusRequester(nav.tabFocus)
                // (only when the remote moved it there: not the app's first focus, nor coming back from the menu)
                .onFocusChanged {
                    val now = System.currentTimeMillis()
                    if (it.isFocused && now - nav.movedAt < 400 && now - nav.menuClosedAt > 600) nav.menuOpen = true
                },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                // the same glass as the player's buttons: a light see-through fill with a fine rim
                containerColor = PILL_GLASS,
                contentColor = Color.White,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
            ),
            scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
        ) {
            Row(Modifier.padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).background(Color.White.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(nav.tab.icon, contentDescription = null, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(nav.tab.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * Apple TV's menu: a pane of frosted glass down the left with who's signed in and the time, then
 * Search, Home, Discover and Settings. Back or right closes it.
 */
@Composable
fun SideMenu(nav: Nav, email: String?, viewer: com.notdxbi.dxbi.tv.phone.Viewer?) {
    val chosen = remember { FocusRequester() }
    // The menu grows out of the corner name it opened from, with the dimming fading up behind it, and eases back in
    // (the window itself doesn't animate: a fade of the whole window was all it had, and it looked like a pop)
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    // (a spring: it grows quickly and settles softly, and eases back into the pill on the way out)
    val t by animateFloatAsState(
        if (shown) 1f else 0f,
        if (shown) androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 230f)
        else androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 420f),
        label = "menu",
    )
    LaunchedEffect(Unit) { androidx.compose.runtime.snapshotFlow { t }.collect { nav.menuFrost = it.coerceIn(0f, 1f) } }
    DisposableEffect(Unit) { onDispose { nav.menuFrost = 0f } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun close() {
        if (!shown) return
        shown = false
        scope.launch {
            delay(260)
            nav.menuClosedAt = System.currentTimeMillis()
            nav.menuOpen = false
        }
    }
    // Back with the menu open leaves Lumen, as the Apple TV app does (Back on a page's top is what opened it), once asked
    val activity = androidx.compose.ui.platform.LocalContext.current.let { c ->
        var x: android.content.Context? = c
        while (x is android.content.ContextWrapper && x !is android.app.Activity) x = x.baseContext
        x as? android.app.Activity
    }
    // (Back once more, within a few seconds, to leave: a first Back here says so, rather than leaving at once)
    val context = androidx.compose.ui.platform.LocalContext.current
    var backAt by remember { mutableStateOf(0L) }
    PageWindow(onBack = {
        val now = System.currentTimeMillis()
        if (activity == null) close()
        else if (now - backAt < 2500) activity.finish()
        else {
            backAt = now
            android.widget.Toast.makeText(context, "Press Back again to leave ${com.notdxbi.dxbi.tv.BuildConfig.APP_NAME}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }, windowAnimation = false, fadeIn = false, clock = false) {
        FocusOnOpen(chosen)
        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight) { close(); true } else false
                },
        ) {
            // the dimming behind fades up with it
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = t }
                    .background(
                        // (frosted: Lumen's screen behind is blurred, so the dimming can be lighter and the panel see-through)
                        if (FROST_OK) Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.42f), 0.6f to Color.Black.copy(alpha = 0.12f))
                        else Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.65f), 0.45f to Color.Transparent),
                    ),
            )
            // the menu is the pill growing: it starts as the pill (its size, its round ends, in the same place) and opens
            // down and across into the panel, its words fading in once there's room for them
            val density = androidx.compose.ui.platform.LocalDensity.current
            val pill = nav.tagSize.takeIf { it.width > 0 } ?: with(density) { androidx.compose.ui.unit.IntSize(108.dp.roundToPx(), 32.dp.roundToPx()) }
            val panelR = with(density) { Dx.RPanel.toPx() }
            val rimW = with(density) { 1.dp.toPx() }
            val fill = if (FROST_OK) Dx.Raised2.copy(alpha = 0.55f) else Dx.Raised2.copy(alpha = 0.94f)
            fun grow(size: androidx.compose.ui.geometry.Size): androidx.compose.ui.geometry.RoundRect {
                val k = t
                val w = (pill.width + (size.width - pill.width) * k).coerceIn(pill.width.toFloat(), size.width * 1.03f)
                val h = (pill.height + (size.height - pill.height) * k).coerceIn(pill.height.toFloat(), size.height * 1.03f)
                val r = pill.height / 2f + (panelR - pill.height / 2f) * k.coerceIn(0f, 1f)
                return androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, androidx.compose.ui.geometry.CornerRadius(r))
            }
            Box(
                Modifier
                    .padding(start = Dx.Gutter - 8.dp, top = 22.dp)
                    .width(230.dp)
                    .graphicsLayer {
                        clip = true
                        val rr = grow(size)
                        shape = object : androidx.compose.ui.graphics.Shape {
                            override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
                                androidx.compose.ui.graphics.Outline.Rounded(rr)
                        }
                    }
                    .drawWithContent {
                        val rr = grow(size)
                        drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(rr.width, rr.height), cornerRadius = rr.topLeftCornerRadius)
                        drawContent()
                        drawRoundRect(
                            com.notdxbi.dxbi.tv.lumen.live.GlassRim, size = androidx.compose.ui.geometry.Size(rr.width, rr.height),
                            cornerRadius = rr.topLeftCornerRadius, style = androidx.compose.ui.graphics.drawscope.Stroke(rimW),
                        )
                    },
            ) {
            val menuGlide = rememberGlide()
            androidx.compose.runtime.CompositionLocalProvider(LocalGlide provides menuGlide) {
            Column(
                Modifier
                    .graphicsLayer { alpha = ((t - 0.3f) / 0.45f).coerceIn(0f, 1f) }
                    .glideGroup(menuGlide, dampingRatio = 0.9f, stiffness = 420f)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // who's watching: OK opens the profiles
                var meFocused by remember { mutableStateOf(false) }
                Surface(
                    onClick = { close(); nav.push(Page.Profiles) },
                    modifier = Modifier.glideChild(Dx.FocusRow).onFocusChanged { meFocused = it.isFocused || it.hasFocus },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, contentColor = Color.White, focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
                    scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
                ) { run {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (viewer != null) ProfileAvatar(viewer.name, viewer.colour, 28.dp) else Avatar(email, 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(viewer?.name ?: email?.substringBefore('@') ?: "Guest", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).glideInk())
                    Text(
                        com.notdxbi.dxbi.tv.phone.Dates.formatTime(),
                        style = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.6f), fontFeatureSettings = "tnum"),
                        modifier = Modifier.glideInk(),
                    )
                }
                } }
                Spacer(Modifier.height(8.dp))
                val festivePage = com.notdxbi.dxbi.tv.phone.Festive.touches.collectAsState().value.page
                // Live TV only once a TV provider is set up (Settings → Live TV → Add a TV provider); kept while it's open
                // (a sports link from outside can land there)
                val liveSources = com.notdxbi.dxbi.tv.live.LiveTvRuntime.currentStore()?.sources?.collectAsState()?.value.orEmpty()
                val hasLive = liveSources.any { it.enabled } || nav.tab == Tab.LiveTV
                Tab.entries.filter { it != Tab.LiveTV || hasLive }.forEach { t ->
                    val on = nav.tab == t
                    val shape = RoundedCornerShape(50)
                    var rowFocused by remember { mutableStateOf(false) }
                    Surface(
                        onClick = {
                            // (opened over a page, by holding Back: the pages go too, so the screen chosen is what shows)
                            nav.pages.clear()
                            nav.leaving = false
                            nav.tab = t
                            close()
                        },
                        modifier = Modifier.fillMaxWidth().glideChild(Dx.FocusRow).onFocusChanged { rowFocused = it.isFocused || it.hasFocus }.then(if (on && t != Tab.LiveTV) Modifier.focusRequester(chosen) else Modifier),
                        shape = ClickableSurfaceDefaults.shape(shape),
                        colors = ClickableSurfaceDefaults.colors(
                            // (Live TV's own pages are listed under it, and one of them is the grey: Live TV itself isn't, or two would be)
                            containerColor = if (on && t != Tab.LiveTV) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                            contentColor = Color.White,
                            focusedContainerColor = Color.Transparent,
                            focusedContentColor = Color.White,
                        ),
                        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
                    ) { run {
                        // (the chosen name eases a few points right as the pill comes under it, as the mock-up)
                        // (read only while drawing: easing it here doesn't re-lay-out the menu every frame, which slowed it on the box)
                        val shift = androidx.compose.animation.core.animateFloatAsState(if (rowFocused) 4f else 0f, androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 300f), label = "menu-shift")
                        Row(Modifier.glideInk().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(t.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(t.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.graphicsLayer { translationX = shift.value * 1.dp.toPx() })
                        }
                    } }
                    // Christmas (Settings → Christmas → Christmas page): Christmas at Home, just under Home, with a gold star
                    if (t == Tab.Home && festivePage) ChristmasMenuItem {
                        nav.pages.clear()
                        nav.leaving = false
                        nav.tab = Tab.Home
                        nav.push(Page.Christmas)
                        close()
                    }
                    // In Live TV, its pages open out underneath it: one menu for all of Lumen
                    if (t == Tab.LiveTV && nav.tab == Tab.LiveTV) LiveSubItems(nav, chosen) {
                        nav.pages.clear()
                        nav.leaving = false
                        close()
                    }
                }
            }
            }
            }
        }
    }
}

/** The menu's Christmas row: Christmas at Home, its star in gold (white when the remote is on it, like the others' icons) */
@Composable
private fun ChristmasMenuItem(onClick: () -> Unit) {
    var rowFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().glideChild(Dx.FocusRow).onFocusChanged { rowFocused = it.isFocused || it.hasFocus },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, contentColor = Color.White, focusedContainerColor = Color.Transparent, focusedContentColor = Color.White),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
    ) { run {
        val shift = androidx.compose.animation.core.animateFloatAsState(if (rowFocused) 4f else 0f, androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 300f), label = "menu-shift")
        Row(Modifier.glideInk().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(18.dp), tint = if (rowFocused) androidx.tv.material3.LocalContentColor.current else FestiveGold)
            Spacer(Modifier.width(12.dp))
            Text("Christmas", fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.graphicsLayer { translationX = shift.value * 1.dp.toPx() })
        }
    } }
}

@Composable
private fun LiveSubItems(nav: Nav, chosen: FocusRequester, onPicked: () -> Unit) {
    val items = listOf(
        Triple(com.notdxbi.dxbi.tv.lumen.live.LiveSection.SEARCH, "Find a channel", Icons.Filled.Search),
        Triple(com.notdxbi.dxbi.tv.lumen.live.LiveSection.TV_GUIDE, "Guide", Icons.Filled.ViewList),
        Triple(com.notdxbi.dxbi.tv.lumen.live.LiveSection.SPORTS, "Sports", Icons.Filled.EmojiEvents),
    )
    Box(Modifier.fillMaxWidth().padding(start = 22.dp, top = 2.dp, bottom = 4.dp)) {
        // a thin line down the side shows these belong to Live TV
        Column(
            Modifier
                .drawBehind {
                    val y0 = 10.dp.toPx(); val y1 = size.height - 10.dp.toPx()
                    drawLine(Color.White.copy(alpha = 0.18f), androidx.compose.ui.geometry.Offset(0f, y0), androidx.compose.ui.geometry.Offset(0f, y1), strokeWidth = 1.dp.toPx())
                }
                .padding(start = 8.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            items.forEach { (section, label, icon) ->
                val on = nav.liveSection == section
                // (part of the side menu's glide: the white slides down into them from Live TV and back)
                val g = glides()
                Surface(
                    onClick = { nav.liveSection = section; onPicked() },
                    modifier = Modifier.fillMaxWidth().glideChild(Dx.FocusRow).then(if (on) Modifier.focusRequester(chosen) else Modifier),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (on) Color.White.copy(alpha = 0.14f) else Color.Transparent,
                        contentColor = Color.White.copy(alpha = if (on) 1f else 0.75f),
                        focusedContainerColor = if (g) (if (on) Color.White.copy(alpha = 0.14f) else Color.Transparent) else Color.White,
                        focusedContentColor = if (g) Color.White else Color.Black,
                    ),
                    scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
                ) {
                    Row(Modifier.glideInk().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * A word to choose, as Apple TV's season names: plain text, a soft capsule behind the one that's chosen,
 * white when the remote's on it. [tint]: the chosen one's capsule in a colour (a streaming service's)
 */
@Composable
fun Pill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    leading: (@Composable () -> Unit)? = null,
    /** Just the icon until the remote's on it or it's chosen (a long row of them fits across the screen) */
    compact: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.glideChild(Dx.FocusButton).onFocusChanged { focused = it.isFocused || it.hasFocus },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) (tint?.copy(alpha = 0.45f) ?: Color.White.copy(alpha = 0.18f)) else Color.Transparent,
            contentColor = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
            // (in a glide group the white moves behind and darkens the words where it's under them)
            focusedContainerColor = if (LocalGlide.current != null) Color.Transparent else Color.White,
            focusedContentColor = if (LocalGlide.current != null) Color.White else Color.Black,
        ),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
    ) { run {
        Row(
            Modifier.padding(start = if (leading != null) 8.dp else 16.dp, end = if (compact && !focused && !selected && leading != null) 8.dp else 16.dp, top = 7.dp, bottom = 7.dp)
                .animateContentSize(androidx.compose.animation.core.tween(Dx.Fast, easing = Dx.Ease)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading?.invoke()
            if (!compact || focused || selected || leading == null) Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.glideInk())
        }
    } }
}

/** One thing a menu can do */
data class Action(val label: String, val icon: ImageVector? = null, val run: () -> Unit)

/** A long-press or … menu: a small box that pops out of what was held (or the button), its things to do in a column */
@Composable
fun ActionMenu(heading: String, actions: List<Action>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val anchor = remember { Anchors.focused }
    PopoverWindow(anchor = anchor, width = 300.dp, onDismiss = onDismiss) { dismiss ->
        FocusOnOpen(first)
        GlideScope { group ->
        Column(group, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(heading, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp, bottom = 6.dp))
            actions.forEachIndexed { i, a ->
                val shape = RoundedCornerShape(Dx.RCard)
                Surface(
                    onClick = {
                        dismiss()
                        a.run()
                    },
                    modifier = Modifier.fillMaxWidth().glideChild(Dx.FocusRow, corner = with(androidx.compose.ui.platform.LocalDensity.current) { Dx.RCard.toPx() }).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    shape = ClickableSurfaceDefaults.shape(shape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        focusedContainerColor = Color.Transparent,
                        focusedContentColor = Color.White,
                    ),
                    scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
                ) {
                    Row(Modifier.glideInk().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        a.icon?.let {
                            Icon(it, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(a.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        }
    }
}

/**
 * While a trailer plays behind a screen, as on Apple TV: after a few seconds of the remote being still,
 * the screen's words and buttons fade away to leave just the video, and the next press only brings
 * them back (it doesn't do anything else).
 */
@Stable
class Stillness {
    var faded by mutableStateOf(false)
        internal set
    internal var presses by mutableIntStateOf(0)
    private var swallowUp = false

    /** For the screen's onPreviewKeyEvent: true when the press only brought the screen back */
    fun key(e: KeyEvent): Boolean {
        if (e.type == KeyEventType.KeyDown) {
            presses++
            if (faded) {
                faded = false
                swallowUp = true
                return true
            }
            return false
        }
        if (e.type == KeyEventType.KeyUp && swallowUp) {
            swallowUp = false
            return true
        }
        return false
    }
}

/** A screen's [Stillness], fading after [afterMs] of no presses while [active] (a trailer's showing) */
@Composable
fun rememberStillness(active: Boolean, afterMs: Long = 5000): Stillness {
    val still = remember { Stillness() }
    // (the presses are watched here, not read while composing: that rebuilt the whole screen on every press)
    LaunchedEffect(active) {
        if (!active) {
            still.faded = false
            return@LaunchedEffect
        }
        androidx.compose.runtime.snapshotFlow { still.presses }.collectLatest {
            delay(afterMs)
            still.faded = true
        }
    }
    return still
}

/** How visible a screen's words and buttons are: they fade slowly away, and come straight back */
@Composable
fun Stillness.alpha(): Float {
    val a by animateFloatAsState(if (faded) 0f else 1f, tween(if (faded) 1200 else Dx.Fast, easing = Dx.Ease), label = "stillness")
    return a
}

/** The menu frosts Lumen's screen behind it where the TV can blur (Android 12 and later) */
internal val FROST_OK = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
