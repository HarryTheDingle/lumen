@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.notdxbi.dxbi.tv.lumen

import com.notdxbi.dxbi.tv.phone.Snowfall
import com.notdxbi.dxbi.tv.phone.FestiveGold
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.roundToInt
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.crossfade
import com.notdxbi.dxbi.tv.phone.AnimeSeason
import com.notdxbi.dxbi.tv.phone.Dates
import com.notdxbi.dxbi.tv.phone.Details
import com.notdxbi.dxbi.tv.phone.Load
import com.notdxbi.dxbi.tv.phone.Reviews
import com.notdxbi.dxbi.tv.phone.StreamChoices
import com.notdxbi.dxbi.tv.phone.StreamOption
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import com.notdxbi.dxbi.tv.phone.Video
import com.notdxbi.dxbi.tv.phone.episodeLabel
import com.notdxbi.dxbi.tv.phone.text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * A film or show, the Apple TV way (as on the iPad: ios/Dxbi/UI/TitleView.swift): its art fills the
 * screen, darkened under the logo, the facts and Play low on the left, who's in it on the right; its
 * trailer fades in over the art after a moment. Down from Play: the seasons and episodes, related
 * titles, the cast and About, with the art fading as the page moves up over it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TitlePage(stremio: Stremio, nav: Nav, ref: Title, autoPlay: Boolean, playVideoId: String? = null) {
    val context = LocalContext.current
    val covered = LocalCovered.current
    val live by stremio.details.collectAsState()
    // (what this page last showed: another title's page over it changes what Stremio has open)
    var kept by remember { mutableStateOf<Details?>(null) }
    val mine = live?.takeIf { it.metaId == ref.id }
    LaunchedEffect(mine) { if (mine != null) kept = mine }
    val d = mine ?: kept
    val title = d?.title ?: ref
    val ready = mine?.state == Load.Ready
    // The page's words come in from the top down once what the page needs is there, its details and its logo's picture (or
    // after 1.4 s whatever): the logo first, then the info, then the buttons, in even steps, never a gap in the middle
    var logoIn by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(ready, logoIn) { if (ready && logoIn) revealed = true }
    LaunchedEffect(Unit) { delay(1400); revealed = true }

    var choices by remember { mutableStateOf<StreamChoices?>(null) }
    var streamsOpen by remember { mutableStateOf(false) }
    // A film not out on digital yet (however many cinema copies there are): its dates, and whether any stream is a proper
    // release (WEB, Blu-ray or remux), which says it's out whatever the dates say
    val feed = LocalDiscoverFeed.current
    val trailerList by androidx.compose.runtime.produceState(emptyList<Pair<String, String>>(), ref.id) {
        if (feed != null) value = runCatching { feed.trailerList(ref.type, ref.id) }.getOrDefault(emptyList())
    }
    val releaseDates by androidx.compose.runtime.produceState<DiscoverFeed.ReleaseDates?>(null, ref.id) {
        if (ref.type == "movie" && feed != null) value = runCatching { feed.releaseDates(ref.id) }.getOrNull()
    }
    val properRelease = choices?.items?.any { it.source in setOf("Remux", "BluRay", "WEB") } == true
    // A digital date still to come keeps the tag ("In Cinemas · Digital 17 Nov") whatever the streams are called: a WEB
    // stream showing up for a film in cinemas replaced it with 4K / HDR. The streams overrule only a cinema date alone
    // (no digital date known), and then a proper release says it's out. (The streams list's warning about cinema
    // recordings goes once there's a proper release, though: those streams aren't CAMs.)
    val dated = releaseDates?.let { r -> r.digital != null && r.digital > System.currentTimeMillis() } == true
    val notice = if (properRelease && !dated) null else releaseDates?.notice()?.let { n -> if (properRelease) n.first to "Not out on digital until the date: check what a stream is before playing" else n }
    // Whether anything can play what Play would start, from the streams the page asks for as it opens: null while the addons
    // are still answering (Play shows, as it nearly always will), false once they've all answered with nothing worth playing
    // (no cinema recordings or low-res rips: those aren't offered), and Play gives way to Look Again
    // A film not out anywhere yet (its cinema and digital dates both still to come) has nothing real to play, whatever the
    // addons have: those are fakes and trailers (Avengers: Doomsday had two "1080p Web" streams of 1 Mbps)
    // …and a film still in cinemas (out there in the last four months, nothing out to stream yet: the same rule as its In
    // Cinemas label) has nothing real either: Hunger Games: Sunrise on the Reaping, out in cinemas the day before, offered Play
    val movieNotOut = releaseDates?.let { r ->
        val now = System.currentTimeMillis()
        val notAnywhere = (r.cinema != null || r.digital != null) && (r.cinema ?: Long.MAX_VALUE) > now && (r.digital ?: Long.MAX_VALUE) > now
        val inCinemas = r.cinema != null && r.cinema <= now && now - r.cinema < 120L * 86_400_000 && (r.digital == null || r.digital > now)
        notAnywhere || inCinemas
    } == true
    // A show whose next episode isn't out yet says when it is. With some episodes out, the main button starts from the beginning;
    // with none out at all, it's the Library's (as a film not out)
    val nextEp = if (ref.type == "series") d?.let(::nextVideo) else null
    val firstOut = d?.videos?.firstOrNull { (it.season ?: 0) > 0 && !comingOut(it) } ?: d?.videos?.firstOrNull { !comingOut(it) }
    val nextUpcoming = nextEp?.let(::comingOut) == true
    val seriesNotOut = nextUpcoming && firstOut == null
    val playFromStart = nextUpcoming && firstOut != null
    val notOut = movieNotOut || seriesNotOut
    val comingNotice = nextEp?.takeIf { nextUpcoming }?.let { v ->
        val day = releaseDay(v)
        val which = if (v.season != null && v.episode != null) episodeLabel(v.season, v.episode) else "The next episode"
        if (day != null) "$which comes out $day" else "$which isn't out yet"
    }
    val available: Boolean? = if (notOut) false else if (playFromStart) true else choices?.takeIf { it.videoId == d?.videoId }?.let { c -> if (c.items.isNotEmpty()) true else if (c.settled) false else null }
    var looking by remember(ref.id) { mutableStateOf(false) }
    LaunchedEffect(available) { if (available != null) looking = false }
    val nothingNotice = when {
        available != false -> null
        // (not out: its dates, even when fakes calling themselves WEB made the page think it was)
        seriesNotOut -> comingNotice
        notOut -> releaseDates?.notice()?.first ?: "Not out yet"
        notice != null -> notice.first
        ref.type == "series" -> "This episode isn't available to stream yet"
        else -> "Not available to stream yet"
    }
    var wantPlay by remember { mutableStateOf(autoPlay) }
    var season by remember { mutableStateOf<Int?>(null) }
    var related by remember { mutableStateOf<List<Title>>(emptyList()) }
    /** The rest of a film's series (Harry Potter's other films), oldest first, with the series' name; null for anything else */
    var series by remember(ref.id) { mutableStateOf<Pair<String, List<Title>>?>(null) }
    LaunchedEffect(ref.id) { if (ref.type == "movie") series = Tmdb.collection(imdbId(ref.id) ?: return@LaunchedEffect) }
    /** An anime's other seasons (Kitsu keeps each as its own show); empty for anything else, or one season */
    var animeSeasons by remember(ref.id) { mutableStateOf<List<AnimeSeason>>(emptyList()) }
    LaunchedEffect(ref.id) { if (ref.id.startsWith("kitsu:")) animeSeasons = stremio.animeSeasons(ref.id) }
    var reviews by remember { mutableStateOf<Reviews?>(null) }
    /** The cast with photos (TMDB, with a key in Lumen settings), else null */
    var cast by remember { mutableStateOf<List<JSONObject>?>(null) }
    // this profile's own score (the iPad's Rate): the star beside ✓, yellow once rated
    var myRating by remember(ref.id) { mutableStateOf<Int?>(null) }
    var rating by remember { mutableStateOf(false) }
    var scoresOpen by remember { mutableStateOf(false) }
    // the versions its streams come in (Extended, Encore...), asked again as the streams come
    var versions by remember { mutableStateOf<List<Stremio.Version>>(emptyList()) }
    LaunchedEffect(ref.id) { myRating = stremio.rating(ref.id) }
    var menu by remember { mutableStateOf<Pair<String, List<Action>>?>(null) }
    // Versions → What's Different?: each version, what it is and what it comes in
    var versionsInfo by remember { mutableStateOf(false) }
    // In the Library: what was just chosen here, else what the title came with, what its own page says, or the Library's
    // own list (a title opened from a catalogue or Continue Watching doesn't carry it, and showed + for one that was in)
    val markedNow by stremio.listMarks.collectAsState()
    val libraryRows by stremio.myList.collectAsState()
    val inList = markedNow[ref.id] ?: (title.inLibrary || mine?.title?.inLibrary == true || libraryRows.any { r -> r.items.any { it.id == ref.id } })
    /** Its age rating, countries and languages (TMDB, with a key) */
    val facts by androidx.compose.runtime.produceState<TitleFacts?>(null, ref.id) {
        imdbId(ref.id)?.let { value = TitleFacts.from(stremio.facts(ref.type, it)) }
    }
    /** Lumen settings → Blur unwatched episodes */
    val blurUnwatched by androidx.compose.runtime.produceState(false) { value = stremio.blurUnwatched() }
    /** Lumen settings → Play Trailers (null until read) */
    val playTrailers by androidx.compose.runtime.produceState<Boolean?>(null) { value = stremio.playTrailers() }

    // Open (and open again when it's back on top)
    // (as the page over it starts to fade out, not once it's gone: its title is ready by the time it's back)
    // …and again if another title took the engine while this page is in front (Home's billboard warming its title as Lumen
    // started from a link left this page's Play spinning: the streams that came were the other title's)
    val coverGoing = LocalUncovering.current
    val leavingNow = LocalLeaving.current
    LaunchedEffect(covered && !coverGoing, live?.metaId) {
        if (!(covered && !coverGoing) && !leavingNow && stremio.details.value?.metaId != ref.id) stremio.open(ref.type, ref.id, kept?.videoId)
    }
    LaunchedEffect(ref.id) { reviews = stremio.reviews(ref.type, ref.id) }
    LaunchedEffect(ready) {
        val dd = mine ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        if (cast == null) {
            val names = JSONArray()
            dd.directors.take(3).forEach { names.put(JSONObject().put("name", it).put("role", "Director")) }
            dd.cast.take(13).forEach { names.put(JSONObject().put("name", it).put("role", "")) }
            // (TMDB direct: Lumos's engine has no phone.cast. Everyone TMDB lists; the catalogue's three or four names if it has none)
            launch { cast = Tmdb.credits(imdbId(ref.id) ?: "") ?: Tmdb.cast(ref.type, imdbId(ref.id) ?: "", names) }
        }
        // (Lumos's own lookup, as Genius Browse's: the engine has no related titles of its own)
        if (related.isEmpty()) launch { related = feed?.related(ref.type, ref.id, dd.title?.genres.orEmpty()).orEmpty().ifEmpty { stremio.related(ref.type, ref.id, dd.title?.genres.orEmpty()) } }
    }

    fun currentChoices(): StreamChoices? {
        val v = stremio.details.value?.takeIf { it.metaId == ref.id }?.videoId ?: return null
        return choices?.takeIf { it.videoId == v }
    }

    val launcher = LocalLauncher.current

    /** A stream chosen from the list: started, with the loading screen */
    fun play(option: StreamOption) {
        streamsOpen = false
        launcher?.play(title, option, d?.let(::episodeLine)) ?: stremio.play(option)
    }

    /**
     * Play plays: Lumen's pick (the stream chosen last time, else the best that's ready), with the
     * loading screen saying what it's doing, and no list to choose from. (… → Choose a Stream has every stream.)
     */
    fun start(videoId: String?, fromStart: Boolean = false, shuffle: Boolean = false) {
        launcher?.play(title, videoId, fromStart, shuffle)
    }

    // A series: the episode they're on, ready before Play is pressed. Play pressed early (or the page
    // opened to play) goes once the title's in.
    LaunchedEffect(ready, wantPlay, if (playVideoId != null) mine?.videoId else null) {
        val dd = mine ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        if (ref.type == "series") {
            if (season == null) season = (playVideoId?.split(":")?.getOrNull(1)?.toIntOrNull()) ?: nextVideo(dd)?.season ?: dd.seasons.firstOrNull()
            // (asked for a particular episode, a channel's: that one's streams, not the next one's)
            if (playVideoId != null && dd.videoId != playVideoId) { stremio.open(ref.type, ref.id, playVideoId); return@LaunchedEffect }
            if (dd.videoId == null) nextVideo(dd)?.let { stremio.open(ref.type, ref.id, it.id) }
        }
        if (wantPlay) {
            wantPlay = false
            start(playVideoId ?: nextVideo(dd)?.id)
        }
    }
    // the episode picked shows in its season (back from the player, it's the next one: dxbi-engine.js afterPlaying)
    // (the streams as they come: whenever the page's details are made again, the versions are asked again)
    LaunchedEffect(mine) { if (mine != null) versions = runCatching { stremio.versions() }.getOrDefault(versions) }
    LaunchedEffect(d?.videoId) {
        d?.videos?.firstOrNull { it.id == d.videoId }?.season?.let { season = it }
    }
    // Lumen's reading of the streams, again as more addons answer
    val streamsKey = mine?.videoId?.let { v -> v + mine.streams.joinToString("|") { "${it.addon}${it.state}${it.streams.size}" } }
    LaunchedEffect(streamsKey) {
        if (streamsKey == null) return@LaunchedEffect
        val c = stremio.streams()
        choices = c
        // The pick checked (and its server asked for the file) while the page is read, once the addons have answered or it's
        // a ready one: Play then goes straight to starting it, with nothing left to wait for
        val pick = c?.picked
        if (pick != null && (c.settled || c.sameAsLastTime || pick.instant)) {
            stremio.probeAhead(pick)
            c.videoId?.let { stremio.prefetchSkips(ref.type, ref.id, it) }
        }
    }

    // (the rows under the billboard are built ahead in the spare time between frames, as Home's are: left to Compose's own, the
    // next row was built in the middle of the glide down to it, a frame missed on a Mi Box)
    val prefetch = remember { PagePrefetchStrategy() }
    val list = rememberLazyListState(prefetchStrategy = prefetch)
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 120 } }

    // The trailer: a moment after the page opens (at once when it carries on from the card's), while
    // it's on top and the app's showing (not under the player). It goes quiet once the page moves away
    // from the top, and stays quiet.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifeState by lifecycle.currentStateFlow.collectAsState()
    // a trailer from the Trailers row, being watched in the app (its id)
    var watching by remember { mutableStateOf<String?>(null) }
    var watchPaused by remember { mutableStateOf(false) }
    var watchJump by remember { mutableStateOf(0) }
    val trailerAllowed = watching == null && title.trailer != null && playTrailers == true && !covered && !streamsOpen && launcher?.title == null && lifeState.isAtLeast(Lifecycle.State.RESUMED)
    var hushed by remember { mutableStateOf(false) }
    var trailerOn by remember { mutableStateOf(false) }
    var trailerShowing by remember { mutableStateOf(false) }
    LaunchedEffect(atTop) {
        if (!atTop) {
            // (moving down: the trailer fades back to the cover picture, then stops, rather than playing on under the page)
            hushed = true
            trailerShowing = false
            delay(1000)
            trailerOn = false
        } else {
            // (back at the top: the trailer's voice comes back with it. It stayed hushed once the page had been down, so
            // the auto-playing trailer was silent from then on)
            hushed = false
        }
    }
    LaunchedEffect(trailerAllowed, atTop) {
        if (!trailerAllowed) {
            trailerOn = false
            trailerShowing = false
            return@LaunchedEffect
        }
        // (only at the top: back from a trailer watched further down, the page's own one waits until the page is back up
        // there, rather than starting behind the rows)
        if (!atTop) return@LaunchedEffect
        // (ten seconds on the picture first, coming back to the page too: the trailer never starts as soon as the page opens)
        delay(10_000)
        // (the art lifts off it once its video's going: Trailer says)
        trailerOn = true
    }

    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }
    // Down from Play lands on the episode they're on, past the seasons (up from the episodes reaches those)
    val episodeFocus = remember { FocusRequester() }
    val seasonsFocus = remember { FocusRequester() }
    FocusOnOpen(playFocus)

    // THE PAGE'S RULES. The page is an ordered list of stops: the billboard, an anime's seasons, a show's episodes, then each
    // row under them that the title has (trailers, related, cast, about). The list is known as soon as the page is built.
    //  - Each stop has ONE place it sits while the remote is on it: how far down the screen the top of its item comes to
    //    (STOP_PLACE). Every item has a fixed height (the name above a row, an episode's words), so it sits there every time.
    //  - Each stop has ONE thing the remote lands on as it arrives (an entry), the card it was last on if it has been there.
    //  - Up and Down go from one stop to the next, in that order, and nothing else moves the page. Left and Right never do.
    //  - The only moves inside a stop are its own: from the billboard's buttons up to More, a show's season tabs and its
    //    episodes (Down from the billboard skips the tabs, Up from the episodes reaches them).
    val hasEpisodes = ref.type == "series" && d != null && d.videos.isNotEmpty()
    // (an anime's seasons row sits between the top and the episodes)
    val hasSeasons = animeSeasons.size >= 2
    val shelves = buildList {
        if (trailerList.isNotEmpty()) add("trailers")
        if (series != null) add("series")
        if (related.isNotEmpty()) add("related")
        if (d != null && (d.cast.isNotEmpty() || d.directors.isNotEmpty())) add("cast")
        if (title.description != null || title.genres.isNotEmpty()) add("about")
    }
    val stops = buildList {
        add("header")
        if (hasSeasons) add("seasons")
        if (hasEpisodes) add("episodes")
        addAll(shelves)
    }
    val entries = remember {
        mapOf("header" to playFocus, "seasons" to seasonsFocus, "episodes" to episodeFocus, "trailers" to FocusRequester(), "series" to FocusRequester(), "related" to FocusRequester(), "cast" to FocusRequester(), "about" to FocusRequester())
    }
    var currentStop by remember { mutableStateOf("header") }
    // (counts each arrival at the episodes: the row goes to the episode the show is on before the remote lands there)
    var episodesEnter by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var moving by remember { mutableStateOf(false) }
    // (the remote is on the billboard's buttons; on the season tabs; on the episodes)
    var buttonsFocused by remember { mutableStateOf(false) }
    var inTabs by remember { mutableStateOf(false) }
    val hasTabs = (d?.seasons?.size ?: 0) > 1
    val screenPx = with(LocalDensity.current) { androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val pageScroller = remember(list) { PageScroller(list, scope) }

    /** Where the top of a stop's item sits on the screen while the remote is on it, as a fraction of the screen's height */
    fun stopPlace(id: String): Float = when (id) {
        "header", "seasons", "episodes" -> 0f
        // (the first row under the billboard has the name above it, from the very top; under a show's episodes, near it)
        shelves.firstOrNull() -> if (hasEpisodes) STOP_FIRST_UNDER_EPISODES else 0f
        "about" -> STOP_ABOUT
        else -> STOP_ROW
    }

    /** Goes to a stop: the page glides to its place and the remote lands on its entry as soon as that's built */
    fun moveTo(id: String) {
        val index = stops.indexOf(id)
        if (index < 0 || moving) return
        moving = true
        if (id == "episodes") episodesEnter++
        pageScroller.place(index, stopPlace(id) * screenPx)
        scope.launch {
            try {
                repeat(150) {
                    runCatching { entries.getValue(id).requestFocus() }
                    delay(16)
                    if (currentStop == id) return@launch
                }
            } finally { moving = false }
        }
    }

    fun step(delta: Int) {
        val to = stops.getOrNull(stops.indexOf(currentStop) + delta) ?: return
        moveTo(to)
    }

    /** Up or Down pressed: false when it's a move inside the stop the remote is on, which the focus makes itself */
    fun leavesStop(down: Boolean): Boolean = when (currentStop) {
        "header" -> down && buttonsFocused
        "episodes" -> if (down) !inTabs else (inTabs || !hasTabs)
        else -> true
    }

    // the trailer to itself after a few seconds of the remote being still
    // (not while a box is open over it: the Rate box left the page faded behind the trailer when it closed)
    val still = rememberStillness(trailerShowing && atTop && !streamsOpen && menu == null && !rating && !scoresOpen)
    val uiAlpha = still.alpha()
    // (the clock fades away with the rest of the page while the trailer has the screen, and is back with it)
    androidx.compose.runtime.SideEffect { ClockFade.alpha = uiAlpha }
    DisposableEffect(Unit) { onDispose { ClockFade.alpha = 1f } }

    val festive by com.notdxbi.dxbi.tv.phone.Festive.touches.collectAsState()
    PageWindow(onBack = { nav.back() }, home = playFocus, solid = true) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                // (clear: the window is black under it, and the trailer plays between the two)
                // Back: down the page, to the top; at the top, the page closes
                .onPreviewKeyEvent {
                    // a trailer being watched: OK pauses, left and right skip, Back closes it
                    if (watching != null) {
                        if (it.type == KeyEventType.KeyDown) when (it.key) {
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause -> watchPaused = !watchPaused
                            Key.DirectionLeft, Key.MediaRewind -> watchJump -= 10
                            Key.DirectionRight, Key.MediaFastForward -> watchJump += 10
                        }
                        // (closed as Back comes up, so the same press doesn't then go on to the page)
                        if (it.key == Key.Back && it.type == KeyEventType.KeyUp) { watching = null; watchPaused = false }
                        return@onPreviewKeyEvent true
                    }
                    if (still.key(it)) return@onPreviewKeyEvent true
                    // Up and Down: from stop to stop (what a move inside a stop is, the focus makes itself)
                    if ((it.key == Key.DirectionUp || it.key == Key.DirectionDown) && menu == null && !streamsOpen && !rating && !scoresOpen) {
                        val down = it.key == Key.DirectionDown
                        if (!leavesStop(down)) return@onPreviewKeyEvent false
                        if (it.type == KeyEventType.KeyDown && !moving) step(if (down) 1 else -1)
                        return@onPreviewKeyEvent true
                    }
                    if (it.key != Key.Back) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyUp) {
                        // (a few pixels short of the top, where the glide left it, counts as the top)
                        if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > list.layoutInfo.viewportSize.height * 0.1f) { moving = false; moveTo("header") } else nav.back()
                    }
                    true
                },
        ) {
            val screen = maxHeight
            // Apple TV's: the art stays where it is, and as the page moves down it blurs into the background of the whole
            // page (the sharp picture fading off a blurred copy of itself), the trailer playing under both while it's at the top
            val covering by remember {
                derivedStateOf { if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / (screenPx * 0.45f)).coerceIn(0f, 1f) }
            }
            // (Back: the picture comes back quickly as the trailer goes, so it's the picture that shrinks into the card)
            val leavingPage = LocalLeaving.current
            val trailerSeen by animateFloatAsState(if (trailerShowing && !leavingPage) 1f else 0f, tween(if (leavingPage) Dx.Fast else 900, easing = Dx.Ease), label = "art")
            if (watching == null) {
                // (only at the top: a trailer that got going just after the page moved down said so then, and hid the
                // picture and its blur with the trailer already gone, leaving the page black)
                if (trailerOn) title.trailer?.let { Trailer(it, Modifier.fillMaxSize(), muted = hushed || menu != null, onPlaying = { if (atTop) trailerShowing = true }) }
                // (alphas read as it draws, not as it composes: the page's scroll moved them, and rebuilt the page every frame)
                BlurredArt(title.backdrop, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - trailerSeen })
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - covering) * (1f - trailerSeen) }) {
                    // (no crossfade: the page grows out of its card with this picture already in it, and says so when it's in;
                    // faded in by the loader as well, the growing window was dark for its first half)
                    val ready = LocalPageReady.current
                    val ctx = coil3.compose.LocalPlatformContext.current
                    val url = billboardSize(fresh(title.backdrop))
                    val request = remember(url) { coil3.request.ImageRequest.Builder(ctx).data(url).crossfade(false).build() }
                    AsyncImage(
                        model = request,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onSuccess = { ready?.value = true },
                        onError = { ready?.value = true },
                    )
                }
                // the shade the words at the top sit on, going with the sharp picture (and with the words, while the trailer plays on its own)
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - covering) * uiAlpha }) {
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 0.2f to Color.Transparent, 0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))))
                    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.65f), 0.55f to Color.Transparent)))
                }
            }

            PageColumn(
                state = list,
                modifier = Modifier.alpha(if (watching != null) 0f else uiAlpha),
                scroller = pageScroller,
                prefetch = prefetch,
                bringIntoViewSpec = NoPageScrolling,
                contentPadding = PaddingValues(bottom = pageBottomPad()),
                verticalArrangement = Arrangement.spacedBy(30.dp),
            ) {
                    item(key = "header") {
                        Box(Modifier.graphicsLayer {
                            // (the words clear early as the page glides down, the picture staying: Apple TV's first press down)
                            alpha = if (list.firstVisibleItemIndex > 0) 0f else 1f - (list.firstVisibleItemScrollOffset / (screenPx * 0.28f)).coerceIn(0f, 1f)
                        }.onFocusChanged { if (it.hasFocus) currentStop = "header" }) {
                        Header(
                            title = title,
                            details = d,
                            reviews = reviews,
                            episode = if (ref.type == "series") d?.let(::nextVideo) else null,
                            badges = streamBadges(choices?.takeIf { c -> c.videoId == d?.videoId }?.let { c -> c.picked ?: c.items.minWithOrNull(StreamOption.BEST) }),
                            notice = nothingNotice ?: comingNotice ?: notice?.first,
                            facts = facts,
                            enter = revealed,
                            onLogo = { logoIn = true },
                            available = available,
                            notOut = notOut,
                            looking = looking,
                            onScores = { scoresOpen = true },
                            versions = versions.size,
                            onVersions = {
                                menu = "${title.name} · Versions" to versions.map { v ->
                                    Action(
                                        "${v.name} · ${v.label}",
                                        if (v.chosen) Icons.Filled.Check else Icons.Outlined.VideoLibrary,
                                    ) {
                                        scope.launch {
                                            // (Choose a Stream then lists this version's streams only)
                                            stremio.chooseVersion(v.edition)
                                            versions = stremio.versions()
                                            choices = stremio.streams() ?: choices
                                            for (wait in listOf(16L, 48L, 100L)) {
                                                delay(wait)
                                                runCatching { playFocus.requestFocus() }
                                            }
                                        }
                                    }
                                } + Action("What's Different?", Icons.Outlined.Info) { versionsInfo = true }
                            },
                            onLookAgain = {
                                looking = true
                                choices = null
                                stremio.open(ref.type, ref.id, d?.videoId, again = true)
                            },
                            // (the same label as its card, where it has one)
                            // (not when the badge by the facts already says it: "In Cinemas" twice)
                            tag = (Labels.known[ref.id]?.takeIf { it.isNotEmpty() && !it.startsWith("#") } ?: if (title.watched) "Watched" else null)
                                ?.takeUnless { t -> (nothingNotice ?: notice?.first)?.startsWith(t, ignoreCase = true) == true },
                            height = screen,
                            // (another version chosen: Play says which)
                            playLabel = if (playFromStart) "Play from Start" else playLabel(ref, d).let { l -> versions.firstOrNull { it.chosen && it.edition != null }?.let { "$l ${it.edition}" } ?: l },
                            inList = inList,
                            playFocus = playFocus,
                            onFocusChange = { buttonsFocused = it },
                            onPlay = { if (playFromStart) start(firstOut?.id) else if (ready) start(mine?.let(::nextVideo)?.id) else wantPlay = true },
                            onList = {
                                val add = !inList
                                stremio.listMarks.value = stremio.listMarks.value + (ref.id to add)
                                stremio.setInList(add)
                                Toast.makeText(context, if (add) "Added to your Library" else "Removed from your Library", Toast.LENGTH_SHORT).show()
                            },
                            rated = myRating,
                            onRate = { rating = true },
                            onMore = {
                                menu = title.name to buildList {
                                    // (a saved place to go back to: the film's, or the episode Play would start's)
                                    val place = d != null && d.resumeMs > 0 && (if (ref.type == "series") nextVideo(d)?.id == d.resumeVideoId else d.resumeVideoId == ref.id)
                                    if (place) add(Action("Start from the beginning", Icons.Filled.Replay) { start(d?.let(::nextVideo)?.id, fromStart = true) })
                                    if (ref.type == "series" && d != null && ready) add(Action("Shuffle", Icons.Filled.Shuffle) { start(d.shuffled()?.id, shuffle = true) })
                                    if (!title.watched) add(Action("Mark as watched", Icons.Filled.Visibility) {
                                        stremio.setWatched(true)
                                        // (watched and not rated: ask for a rating, which they can just dismiss)
                                        if (myRating == null) rating = true
                                    })
                                    // (partly seen counts: Unwatched puts it back to the start)
                                    if (title.watched || (d?.resumeMs ?: 0) > 0) add(Action("Mark as unwatched", Icons.Filled.VisibilityOff) { stremio.setWatched(false) })
                                    // (the library button's other half: not in the Library, so it can be turned down from here, as from a
                                    // card's hold menu; only a real IMDb title, which is all Stremio can be told about)
                                    if (!inList && Regex("""tt\d+""").matches(title.id)) add(Action("Not interested", Icons.Filled.VisibilityOff) {
                                        stremio.notInterested(title)
                                        Toast.makeText(context, "Got it. It won't be recommended again.", Toast.LENGTH_SHORT).show()
                                        nav.back()
                                    })
                                    if (d?.videoId != null) add(Action("Choose a stream", Icons.AutoMirrored.Filled.List) {
                                        streamsOpen = true
                                    })
                                }
                            },
                        )
                        }
                    }
                    if (hasSeasons) {
                        item(key = "seasons") {
                            Box(Modifier.onFocusChanged { if (it.hasFocus) currentStop = "seasons" }) {
                                SeasonsRow(
                                    animeSeasons, entry = seasonsFocus,
                                    onOpen = { nav.open(it) },
                                    modifier = Modifier.padding(top = 24.dp),
                                )
                            }
                        }
                    }
                    if (hasEpisodes && d != null) {
                        item(key = "episodes") {
                            Box(Modifier.onFocusChanged { if (it.hasFocus) currentStop = "episodes" }) {
                            Episodes(
                                title, d, season ?: d.seasons.firstOrNull(), nextVideo(d)?.id, title.backdrop, blurUnwatched,
                                entry = episodeFocus,
                                enterTick = episodesEnter,
                                onTabs = { inTabs = it },
                                onSeason = { season = it },
                                onPlay = { start(it.id) },
                                onMenu = { v ->
                                    menu = episodeName(v) to buildList {
                                        add(Action("Play", Icons.Filled.PlayArrow) { start(v.id) })
                                        if (v.id == d.resumeVideoId && d.resumeMs > 0) add(Action("Start from the beginning", Icons.Filled.Replay) { start(v.id, fromStart = true) })
                                        add(Action("Choose a stream", Icons.AutoMirrored.Filled.List) {
                                            choices = null
                                            stremio.open(ref.type, ref.id, v.id)
                                            streamsOpen = true
                                        })
                                        if (v.watched) add(Action("Mark as unwatched", Icons.Filled.VisibilityOff) { stremio.setWatched(v.id, false) })
                                        else add(Action("Mark as watched", Icons.Filled.Visibility) { stremio.setWatched(v.id, true) })
                                        if ((v.season ?: 0) > 0 && ((v.episode ?: 0) > 1 || (v.season ?: 0) > 1)) add(Action("Mark up to here as watched", Icons.Filled.DoneAll) { stremio.setWatched(v.id, true, upTo = true) })
                                    }
                                },
                            )
                            }
                        }
                    }
                    // each row under them is an item of its own (a stop of its own)
                    shelves.forEachIndexed { n, id ->
                        item(key = id) {
                            Column(
                                Modifier
                                    .then(if (n == 0) Modifier.padding(top = NAME_TOP) else Modifier)
                                    .onFocusChanged { if (it.hasFocus) currentStop = id },
                                verticalArrangement = Arrangement.spacedBy(22.dp),
                            ) {
                                // the name, centred over what follows, as a show's is over its episodes (Apple TV's, once the picture has blurred away)
                                if (n == 0 && !hasEpisodes) NameOverRows(title)
                                when (id) {
                                    "trailers" -> Shelf("Trailers", spacing = 40.dp, centre = false, entry = entries.getValue(id)) {
                                        items(trailerList, key = { it.first }) { (yt, name) ->
                                            TrailerCard(yt, if (name.equals("Trailer", true) || name.isBlank()) "${title.name} Trailer" else name) {
                                                watchPaused = false
                                                watchJump = 0
                                                watching = yt
                                            }
                                        }
                                    }
                                    "series" -> series?.let { (name, films) -> Shelf("More from $name", centre = false, entry = entries.getValue(id)) {
                                        items(films, key = { it.id }) { t -> PreviewPosterCard(t, onClick = { nav.open(t) }) }
                                    } }
                                    "related" -> Shelf("Related", centre = false, entry = entries.getValue(id)) {
                                        items(related, key = { it.id }) { t -> PreviewPosterCard(t, onClick = { nav.open(t) }) }
                                    }
                                    "cast" -> if (d != null) CastRow(d, cast, entries.getValue(id), onPerson = { name, id, photo ->
                                        // (never the search page: someone without an id is looked up by name, and the person page says so if there's nothing)
                                        if (id != null) nav.push(Page.Person(id, name, photo))
                                        else scope.launch { nav.push(Page.Person(Tmdb.personId(name, imdbId(ref.id)) ?: "", name, photo)) }
                                    })
                                    "about" -> About(title, d, facts, entries.getValue(id))
                                }
                            }
                        }
                    }
            }
        }

        // Christmas: snow over the page, but not over a trailer
        if (festive.snow && !trailerShowing && watching == null) Snowfall(Modifier.fillMaxSize())
        watching?.let { yt ->
            var started by remember(yt) { mutableStateOf(false) }
            var trailerFailed by remember(yt) { mutableStateOf(false) }
            Box(Modifier.fillMaxSize()) {
                Trailer(yt, Modifier.fillMaxSize(), loop = false, watching = true, paused = watchPaused, jump = watchJump, onPlaying = { started = true }, onEnded = { watching = null })
                TrailerLoading(title.backdrop, started, trailerFailed, "Opening in YouTube…")
                if (started && watchPaused) Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(72.dp))
            }
            // (one YouTube won't play outside its own app: it opens there instead)
            LaunchedEffect(yt) {
                delay(12000)
                if (!started && watching == yt) {
                    trailerFailed = true
                    delay(1200) // (long enough to read why it's leaving)
                    watching = null
                    val link = android.net.Uri.parse("https://www.youtube.com/watch?v=$yt")
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, link).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { Toast.makeText(context, "This trailer won't play here", Toast.LENGTH_SHORT).show() }
                }
            }
        }

        if (streamsOpen) {
            StreamsPanel(
                title = title,
                choices = currentChoices(),
                heading = title.name,
                subheading = notice?.second ?: d?.let(::episodeLine),
                onPlay = { play(it) },
                onDownload = { option ->
                    scope.launch {
                        val label = d?.let(::episodeLine)?.let { "${title.name} · $it" } ?: title.name
                        val msg = stremio.queueTorBoxDownload(option, label)
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        if (msg.startsWith("Already cached")) {
                            play(option)
                        }
                    }
                },
                onDismiss = { streamsOpen = false },
            )
        }
        menu?.let { (heading, actions) -> ActionMenu(heading, actions, onDismiss = { menu = null }) }
        if (versionsInfo && versions.isNotEmpty()) VersionsInfo(title.name, versions) { versionsInfo = false }
        if (scoresOpen) reviews?.let { r -> ScoresSheet(title.name, r) { scoresOpen = false } }
        if (rating) RatingSheet(title.name, myRating, onDismiss = { rating = false }) { score ->
            myRating = score
            stremio.setRating(title, score)
            // (a rating means they've seen it: marked watched too, if it isn't; taking the rating off leaves that be)
            if (score != null && !title.watched) stremio.setWatched(true)
            Toast.makeText(context, if (score == null) "Rating removed" else "Rated $score out of 10", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Where a stop's item sits while the remote is on it (a fraction of the screen's height down to its top): the page's rules */
private const val STOP_ROW = 0.30f
private const val STOP_FIRST_UNDER_EPISODES = 0.10f
private const val STOP_ABOUT = 0.18f

/** The page moves by its stops only: what the remote lands on never asks it to move */
@OptIn(ExperimentalFoundationApi::class)
private object NoPageScrolling : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * The name over a film's rows, or a show's episodes: always the same height, whatever the logo's shape or a name with no logo
 * (which is set small, on one or two lines), so everything under it sits in the same place every time
 */
@Composable
private fun NameOverRows(title: Title, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(NAME_HEIGHT), contentAlignment = Alignment.Center) {
        TitleLogo(title, maxHeight = 46.dp, maxWidth = 320.dp, textSize = 24.sp, centred = true)
    }
}

private val NAME_HEIGHT = 56.dp

/** Room above the name over a show's episodes and a film's first row (the same either way, a little more than before) */
private val NAME_TOP = 56.dp

/** The room between one episode and the next */
private val EPISODE_GAP = 44.dp

/** What Play starts: the episode last played if it was left part-way, the one after it if it was finished, else the first (the engine decides) */
fun nextVideo(d: Details): Video? {
    if (d.title?.type != "series" && d.videos.none { it.season != null }) return null
    return d.videos.firstOrNull { it.id == d.nextVideoId } ?: d.videos.firstOrNull { it.id == d.videoId } ?: d.videos.firstOrNull { it.id == d.resumeVideoId }
        ?: d.videos.firstOrNull { (it.season ?: 0) > 0 && !it.upcoming } ?: d.videos.firstOrNull()
}

private fun playLabel(ref: Title, d: Details?): String {
    if (d == null) return "Play"
    if (ref.type == "series") {
        val v = nextVideo(d)
        if (v?.season != null && v.episode != null) {
            val resuming = v.id == d.resumeVideoId && d.resumeMs > 0
            return "${if (resuming) "Resume" else "Play"} ${episodeLabel(v.season, v.episode)}"
        }
    }
    return if (d.resumeMs > 0 && d.resumeVideoId == ref.id) "Resume" else "Play"
}

private fun episodeLine(d: Details): String? {
    val v = d.videos.firstOrNull { it.id == d.videoId } ?: return null
    if (v.season == null || v.episode == null) return null
    return episodeLabel(v.season, v.episode, v.title)
}

private fun episodeName(v: Video) = if (v.episode != null) "${v.episode}. ${v.title}" else v.title

/** The title's IMDb id (tt…): Stremio's own id for most titles */
private fun imdbId(id: String) = id.takeIf { Regex("""tt\d+""").matches(it) }

// ---------------------------------------------------------------------------------------------
// The top: logo, facts, Play

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Header(
    title: Title,
    details: Details?,
    reviews: Reviews?,
    episode: Video?,
    badges: List<String>,
    height: Dp,
    playLabel: String,
    inList: Boolean,
    playFocus: FocusRequester,
    onFocusChange: (Boolean) -> Unit = {},
    onPlay: () -> Unit,
    onList: () -> Unit,
    rated: Int?,
    onRate: () -> Unit,
    onMore: () -> Unit,
    onScores: () -> Unit = {},
    /** How many versions its streams come in (Versions shows from 2) */
    versions: Int = 0,
    onVersions: () -> Unit = {},
    notice: String? = null,
    facts: TitleFacts? = null,
    tag: String? = null,
    /** Anything to play (null: still finding out) */
    available: Boolean? = null,
    /** A film not out yet, or still only in cinemas: nothing to play or look for, so the Library takes Play's place */
    notOut: Boolean = false,
    looking: Boolean = false,
    onLookAgain: () -> Unit = {},
    /** The words come in staged once this is true */
    enter: Boolean? = null,
    /** The buttons' turn (once what Play needs is known) */
    enterButtons: Boolean? = enter,
    onLogo: ((Title) -> Unit)? = null,
) {
    Box(Modifier.fillMaxWidth().height(height)) {
        TitleInfo(
            title,
            detailed = true,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = Dx.Gutter, bottom = 40.dp),
            episode = episode,
            reviews = reviews,
            badges = badges,
            notice = notice,
            facts = facts,
            tag = tag,
            enter = enter,
            enterButtons = enterButtons,
            onLogo = onLogo,
            buttonsModifier = Modifier
                // (back up from the rows below always lands on Play, not whichever button is nearest the card it came from)
                .focusProperties { this.enter = { playFocus } }
                .focusGroup()
                .onFocusChanged { onFocusChange(it.hasFocus) },
        ) {
            // (nothing to play: no Play to press for nothing, but a way to ask the addons again; it holds Play's place and focus)
            // (one button that changes, so the remote stays on it: turning while the streams come in, then Play, or Look
            // Again when there's nothing; Look Again turns again while it asks)
            val nothing = available == false && !looking
            // (the first button, whatever it is just now: Play, Resume, Look Again when there's nothing to play, or the Library's
            // when it isn't out (Apple TV's Add to Up Next). ONE button that turns, never one taken away for another as what the
            // page finds out arrives (a film's dates, its streams): the remote is on it from the start and stays on it, and Home,
            // and back up from the rows below, land on it. Taking one away for another left the remote on whichever button was
            // next, which on a film that turned out to be in cinemas was not the first)
            PlayButton(
                if (notOut) (if (inList) "In your Library" else "Add to Library") else if (nothing) "Look Again" else playLabel,
                { if (notOut) onList() else if (nothing) onLookAgain() else if (!looking) onPlay() },
                Modifier.focusRequester(playFocus),
                icon = if (notOut) (if (inList) Icons.Filled.Check else Icons.Filled.Add) else if (nothing) Icons.Filled.Refresh else Icons.Filled.PlayArrow,
                // (Play while the streams are still being found, as it nearly always will be: the buttons come in with the
                // rest of the page, the next step after the facts, never held back for them; only Look Again turns)
                loading = !notOut && looking,
                expands = true,
            )
            if (!notOut) RoundButton(
                if (inList) Icons.Filled.Check else Icons.Filled.Add, if (inList) "In your Library" else "Add to Library", onList,
                Modifier,
                expands = true,
            )
            RoundButton(
                if (rated != null) Icons.Filled.Star else Icons.Outlined.StarBorder,
                if (rated != null) "Rated $rated/10" else "Rate", onRate,
                tint = if (rated != null) RatingYellow else Color.White,
                expands = true,
            )
            // (every score, larger, with how many voted: the summary shows four at most)
            if (reviews?.scores?.isNotEmpty() == true) RoundButton(Icons.Outlined.RateReview, "Scores", onScores, expands = true)
            // (more than one version of it among the streams: Extended, Director's Cut, a re-release like Endgame's Encore)
            if (versions > 1) RoundButton(Icons.Outlined.VideoLibrary, "$versions Versions", onVersions, expands = true)
            RoundButton(Icons.Filled.MoreHoriz, "More", onMore)
        }
        // who's in it, and who made it
        if (details != null && (details.cast.isNotEmpty() || details.directors.isNotEmpty())) {
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = Dx.Gutter, bottom = 44.dp).width(260.dp).rises(enter, 450),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (details.cast.isNotEmpty()) Credit("Starring", details.cast.take(3).joinToString(", "))
                if (details.directors.isNotEmpty()) Credit(if (details.directors.size > 1) "Directors" else "Director", details.directors.take(2).joinToString(", "))
            }
        }
    }
}

@Composable
private fun Credit(role: String, names: String) {
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            pushStyle(androidx.compose.ui.text.SpanStyle(color = Dx.Muted))
            append("$role ")
            pop()
            append(names)
        },
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = Color.White,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Apple TV's facts line: "2026 · 2 hr 6 min", the age rating, what the stream offers (4K, Dolby Vision…), then the
 * scores, each with its own mark. (Watched is the tag over the logo, not in among these.)
 */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun Facts(title: Title, reviews: Reviews?, badges: List<String> = emptyList(), notice: String? = null, rating: String? = null) {
    // (a single line: what doesn't fit across is left off, rather than wrapping or running off the edge)
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxLines = 1,
    ) {
        val when_ = listOfNotNull(title.year, runtimeText(title.runtime)).joinToString(" · ")
        if (when_.isNotEmpty()) Text(when_, fontSize = 14.sp, color = Color.White)
        // Christmas: a gold mark on a Christmas film
        val festive by com.notdxbi.dxbi.tv.phone.Festive.touches.collectAsState()
        if (festive.marks && (lumos.engine.ChristmasLook.looksFestive(title.name) || DiscoverFeed.isChristmasTitle(title.id))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                GoldMark(14.dp)
                Text("Christmas", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = FestiveGold)
            }
        }
        rating?.let { FormatBadge(it) }
        // (a film that isn't on digital yet, whatever cinema copies are about: said plainly)
        notice?.let {
            Text(
                it.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black, maxLines = 1,
                modifier = Modifier.background(Dx.Amber, RoundedCornerShape(Dx.RSmall)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        badges.forEach { FormatBadge(it) }
        // Rotten Tomatoes, then the audience score, Metacritic, IMDb, with a little room before them
        // (one line only: Rotten Tomatoes' critics and its audience first, then IMDb, then whatever else fits; FlowRow's maxLines
        // below drops the ones that don't, and the Scores button has the full list)
        val order = listOf("tomatoes", "popcorn", "imdb", "metacritic", "letterboxd", "tmdb", "trakt")
        val scores = reviews?.scores.orEmpty().filter { it.source in order }.sortedBy { order.indexOf(it.source) }
        if (scores.isNotEmpty()) Spacer(Modifier.width(4.dp))
        scores.forEach { sc -> ScoreChip(sc.source, sc.value) }
    }
}

// ---------------------------------------------------------------------------------------------
// Seasons (anime)

/**
 * An anime's seasons: small posters with "Season 2" under each, plain text. The one open has a white ring
 * and doesn't open (it's here); the others open their own page.
 */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun SeasonsRow(
    seasons: List<AnimeSeason>,
    /** What the remote lands on as it arrives at this row (the season they're on, or the one it was last on) */
    entry: FocusRequester,
    onOpen: (Title) -> Unit,
    modifier: Modifier = Modifier,
) {
    val landing = remember { FocusRequester() }
    val width = 110.dp
    val row = rememberShelfState()
    val here = seasons.indexOfFirst { it.current }.coerceAtLeast(0)
    var landingAttached by remember { mutableStateOf(false) }
    LaunchedEffect(seasons) { row.scrollToItem((here - 1).coerceAtLeast(0)) }
    val endPad = rememberRowEndPadding(row, Dx.Gutter, 18.dp)
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowScrolling(Dx.Gutter, 18.dp)) {
    Column(modifier.fillMaxWidth()) {
        Text("Seasons", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = Dx.Gutter))
        LazyRow(
            state = row,
            contentPadding = PaddingValues(start = Dx.Gutter, end = endPad, top = 18.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            // (back into the seasons: the one it was on, else the one open)
            modifier = Modifier.focusRequester(entry).keepsSideways(left = true).focusRestorer { if (landingAttached) landing else FocusRequester.Default },
        ) {
            itemsIndexed(seasons, key = { _, s -> s.title.id }) { i, s ->
                if (i == here) {
                    DisposableEffect(Unit) {
                        landingAttached = true
                        onDispose { landingAttached = false }
                    }
                }
                Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    FocusCard(
                        onClick = { if (!s.current) onOpen(s.title) },
                        modifier = Modifier.size(width, width * 1.5f).then(if (i == here) Modifier.focusRequester(landing) else Modifier),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Art(s.title.art, Modifier.fillMaxSize())
                            // (the white ring: the season they're on)
                            if (s.current) Box(Modifier.fillMaxSize().border(3.dp, Color.White, RoundedCornerShape(Dx.RCard)))
                        }
                    }
                    Text(
                        s.label, fontSize = 14.sp, fontWeight = if (s.current) FontWeight.Bold else FontWeight.Medium,
                        color = if (s.current) Color.White else Dx.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    }
}

// Episodes

@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Episodes(
    title: Title,
    d: Details,
    season: Int?,
    current: String?,
    fallbackArt: String?,
    blurUnwatched: Boolean,
    /** What the remote lands on as it arrives at the episodes (from the billboard: the episode the show is on, the tabs skipped) */
    entry: FocusRequester,
    /** Goes up by one each time the remote is on its way to the episodes: the row first goes to the episode it's to land on */
    enterTick: Int,
    /** The remote is on the season tabs */
    onTabs: (Boolean) -> Unit,
    onSeason: (Int) -> Unit,
    onPlay: (Video) -> Unit,
    onMenu: (Video) -> Unit,
) {
    val landing = entry
    val tabEntry = remember { FocusRequester() }
    // Every season in one row (Specials last): the tabs above follow the episode the remote is on, and choosing a
    // tab jumps to the start of its season. Move along the episodes or up to the tabs, whichever is nearer.
    val seasons = remember(d.seasons) { d.seasons.filter { it != 0 } + d.seasons.filter { it == 0 } }
    val all = remember(d.videos, seasons) { seasons.flatMap { s -> d.videos.filter { it.season == s } } }
    val row = rememberShelfState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // the episode they're on, in view (once the episodes are there, and again when it changes)
    // (not while the remote is in the row: the details refresh as streams come in and the episode "they're on" can change under
    // it, which jumped the row along by itself)
    var remoteInRow by remember { mutableStateOf(false) }
    LaunchedEffect(all.size, current) {
        if (remoteInRow) return@LaunchedEffect
        val i = all.indexOfFirst { it.id == current }
        if (i > 0) row.scrollToItem(i)
    }
    // (the episode they're on, else the first of the season shown at the start: where Down from Play lands)
    val target = remember(all, current) { all.firstOrNull { it.id == current }?.id ?: all.firstOrNull { it.season == season }?.id ?: all.firstOrNull()?.id }
    var landingAttached by remember { mutableStateOf(false) }
    // (on its way here from above or below: the row is put on the episode the show is on, so it's built to be landed on)
    LaunchedEffect(enterTick) {
        if (enterTick == 0) return@LaunchedEffect
        val i = all.indexOfFirst { it.id == target }
        if (i >= 0) row.scrollToItem(i)
    }
    // A season chosen from the tabs: Down goes to its episode to watch (the one they're on if it's in that season, else
    // its first one not watched that's out, else its first), not back to the episode the remote was last on, which
    // scrolled the row all the way back (season 22 of Taskmaster, back to S1, E1)
    var aimId by remember { mutableStateOf<String?>(null) }
    val aim = remember { FocusRequester() }
    fun seasonEpisode(s: Int): Video? {
        val eps = all.filter { it.season == s }
        return eps.firstOrNull { it.id == current } ?: eps.firstOrNull { !it.watched && !it.upcoming } ?: eps.firstOrNull()
    }
    // (its rows scroll sideways by the row's own rule, not the page's, which is for up and down: a whole card and the room
    // between them at each press, the same for every card in the row)
    val cardsEndPad = rememberRowEndPadding(row, Dx.Gutter, EPISODE_GAP)
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowScrolling(Dx.Gutter, EPISODE_GAP)) {
    Column(Modifier.fillMaxWidth().onFocusChanged { remoteInRow = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // the show's name over its seasons, as on Apple TV (the art it was on has gone by now)
        NameOverRows(title, Modifier.padding(top = NAME_TOP))
        if (seasons.size > 1) {
            val pillGlide = rememberGlide()
            CompositionLocalProvider(LocalGlide provides pillGlide) {
            LazyRow(
                state = rememberShelfState(),
                modifier = Modifier.glideGroup(pillGlide).onFocusChanged { onTabs(it.hasFocus) }.keepsSideways(left = true).onPreviewKeyEvent {
                    if (it.key != Key.DirectionDown || aimId == null) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) runCatching { aim.requestFocus() }.isSuccess else true
                },
                contentPadding = PaddingValues(horizontal = Dx.Gutter), horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(seasons) { s ->
                    Pill(if (s == 0) "Specials" else "Season $s", selected = s == season, modifier = if (s == season) Modifier.focusRequester(tabEntry) else Modifier, onClick = {
                        onSeason(s)
                        val v = seasonEpisode(s)
                        aimId = v?.id
                        scope.launch { row.scrollToItem(all.indexOfFirst { it.id == v?.id }.coerceAtLeast(0)) }
                    })
                }
            }
            }
        } else {
            Text(if (season == 0) "Specials" else "Season ${season ?: 1}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = Dx.Gutter))
        }
        LazyRow(
            state = row,
            // (back up into the episodes: the one the remote was last on, else the one they're on; it landed on whichever was
            // nearest the card it came from, often one half off the screen)
            // (not while a season chosen from the tabs is waiting to be landed on: the row going back to where it was won over it)
            modifier = Modifier.keepsSideways(left = true)
                .onPreviewKeyEvent {
                    // (up to the tabs: the one for the season they're in, not whichever is nearest across)
                    if (seasons.size < 2 || it.key != Key.DirectionUp) return@onPreviewKeyEvent false
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    runCatching { tabEntry.requestFocus() }.isSuccess
                }
                .then(if (aimId != null) Modifier else @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class) Modifier.focusRestorer { if (landingAttached) landing else FocusRequester.Default }),
            contentPadding = PaddingValues(start = Dx.Gutter, end = cardsEndPad, top = 18.dp, bottom = 18.dp),
            // (room for the picture to grow 13% when chosen without touching the episodes on either side)
            horizontalArrangement = Arrangement.spacedBy(EPISODE_GAP),
        ) {
            items(all, key = { it.id }) { v ->
                val here = v.id == target
                if (here) {
                    DisposableEffect(Unit) {
                        landingAttached = true
                        onDispose { landingAttached = false }
                    }
                }
                EpisodeCard(
                    v, fallbackArt, isCurrent = v.id == current, blur = blurUnwatched,
                    onClick = { onPlay(v) }, onLongClick = { onMenu(v) },
                    modifier = (if (here) Modifier.focusRequester(landing) else Modifier)
                        .then(if (v.id == aimId) Modifier.focusRequester(aim) else Modifier)
                        .onFocusChanged {
                            if (!(it.isFocused || it.hasFocus)) return@onFocusChanged
                            // (landed: from here the row remembers it as usual)
                            if (v.id == aimId) aimId = null
                            if (v.season != null && v.season != season) onSeason(v.season!!)
                        },
                    showSeason = seasons.size > 1,
                )
            }
        }
    }
    }
}

@Composable
private fun EpisodeCard(v: Video, fallbackArt: String?, isCurrent: Boolean, blur: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, width: Dp = 250.dp, showSeason: Boolean = false) {
    // (Apple TV's: the words sit on the page; the frosted box behind them comes up only on the episode the remote's on)
    var chosen by remember { mutableStateOf(false) }
    val boxAlpha = animateFloatAsState(if (chosen) 1f else 0f, tween(if (chosen) 300 else 420), label = "episode-box")
    Column(Modifier.width(width).onFocusChanged { chosen = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // (18, not 8: the picture grows 13% when chosen, which brought its edge right down onto the words under it)
        FocusCard(onClick = onClick, onLongClick = onLongClick, modifier = modifier.width(width).height(width * 0.64f)) {
            Box(Modifier.fillMaxSize()) {
                // (Blur unwatched episodes: hidden until it's watched or started; TVs before Android 12 can't
                // blur, so the picture's covered instead)
                val hidden = blur && !v.watched && (v.progress ?: 0f) <= 0f
                // (an episode with no picture of its own yet, or one that can't be had: the show's art)
                var noPicture by remember(v.id) { mutableStateOf(false) }
                Art(
                    if (noPicture) fallbackArt else (v.thumbnail ?: fallbackArt),
                    Modifier.fillMaxSize().alpha(if (comingOut(v)) 0.5f else 1f).then(if (hidden) Modifier.blur(16.dp) else Modifier),
                    onError = { noPicture = true },
                )
                if (hidden && android.os.Build.VERSION.SDK_INT < 31) Box(Modifier.fillMaxSize().background(Dx.Raised2))
                if (v.watched) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = "Watched",
                        tint = Color.White,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).background(Color.Black, CircleShape),
                    )
                }
                val p = v.progress
                if (p != null && p > 0f && !v.watched) {
                    ProgressLine(p, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp))
                }
            }
        }
        // Apple TV's: EPISODE 4, its name, the story and the day it came out
        Column(
            Modifier.fillMaxWidth()
                .drawBehind {
                    val a = boxAlpha.value
                    if (a > 0f) drawRoundRect(Color.White.copy(alpha = 0.1f * a), cornerRadius = androidx.compose.ui.geometry.CornerRadius(Dx.RCard.toPx()))
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // (the same room whatever the words: the name takes one line, or two with the story one line shorter, so a long
            // story or a long name never changes the row's height, and the story always sits right under the name)
            var nameLines by remember(v.id) { mutableStateOf(1) }
            Text(
                v.episode?.let { if (showSeason && v.season != null && v.season != 0) "S${v.season} · EPISODE $it" else "EPISODE $it" } ?: " ",
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isCurrent) Color.White else Dx.Muted, maxLines = 1, minLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                v.title.ifEmpty { " " }, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, minLines = 1, overflow = TextOverflow.Ellipsis,
                onTextLayout = { nameLines = it.lineCount.coerceIn(1, 2) },
            )
            Text(v.overview ?: " ", fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 5 - nameLines, minLines = 5 - nameLines, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
            Text(releasedText(v) ?: " ", fontSize = 12.sp, color = Dx.Muted, maxLines = 1, minLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Cast, about

/** Who's in it: choosing someone opens their page (looked up by name when the cast list didn't give an id), never the search */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun CastRow(d: Details, photos: List<JSONObject>?, entry: FocusRequester, onPerson: (name: String, id: String?, photo: String?) -> Unit) {
    val people: List<List<String?>> = if (!photos.isNullOrEmpty()) {
        photos.map { listOf(it.optString("name"), it.text("role"), it.text("photo"), it.text("id")) }
    } else {
        d.directors.take(3).map { listOf(it, "Director", null, null) } + d.cast.take(15).map { listOf(it, null, null, null) }
    }
    val castState = rememberShelfState()
    val castEndPad = rememberRowEndPadding(castState, Dx.Gutter, 22.dp)
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowScrolling(Dx.Gutter, 22.dp)) {
    Column(Modifier.fillMaxWidth().rowOwnsScrolling()) {
        Text("Cast & Crew", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = Dx.Gutter))
        Spacer(Modifier.height(10.dp))
        LazyRow(state = castState, modifier = Modifier.focusRequester(entry).keepsSideways(left = true).focusRestorer(), contentPadding = PaddingValues(start = Dx.Gutter, end = castEndPad, top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            items(people) { (name, role, photo, id) -> Person(name!!, role, photo) { onPerson(name, id, photo) } }
        }
    }
    }
}

@Composable
fun Person(name: String, role: String?, photo: String?, size: Dp = 96.dp, onClick: () -> Unit) {
    Column(Modifier.width(size + 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(size),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF555555), focusedContainerColor = Color(0xFF666666)),
            border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(2.5.dp, Color.White), shape = CircleShape)),
            scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRound),
        ) {
            var waiting by remember(photo) { mutableStateOf(photo != null) }
            var failed by remember(photo) { mutableStateOf(photo == null) }
            Box(Modifier.fillMaxSize().clip(CircleShape).skeleton(waiting, CircleShape), contentAlignment = Alignment.Center) {
                if (failed) Text(name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), fontSize = (size.value * 0.34f).sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                if (photo != null) AsyncImage(
                    model = photo, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onSuccess = { waiting = false }, onError = { waiting = false; failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 16.sp)
        if (!role.isNullOrEmpty()) Text(role, fontSize = 12.sp, color = Dx.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/**
 * Apple TV's About and Information: the name, its genres and the story in a frosted box the remote can choose (OK opens
 * the whole story), then the facts in columns on a darker band: Information (released, run time, rated, where it's
 * from) and Languages.
 */
@Composable
private fun About(title: Title, d: Details?, facts: TitleFacts?, entry: FocusRequester) {
    var full by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text("About", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = Dx.Gutter))
        Spacer(Modifier.height(12.dp))
        Surface(
            onClick = { full = true },
            modifier = Modifier.padding(horizontal = Dx.Gutter).width(420.dp).focusRequester(entry).rowOwnsScrolling(),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(Dx.RPanel)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Glass.Fill, contentColor = Color.White, focusedContainerColor = Color.White.copy(alpha = 0.32f), focusedContentColor = Color.White),
            border = ClickableSurfaceDefaults.border(border = androidx.tv.material3.Border(BorderStroke(1.dp, Glass.Edge), shape = RoundedCornerShape(Dx.RPanel))),
            scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (title.genres.isNotEmpty()) Text(title.genres.take(3).joinToString(", "), fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                title.description?.let { Text(it, fontSize = 13.sp, color = Color.White.copy(alpha = 0.9f), lineHeight = 18.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        // Information and Languages, on a darker band across the screen
        val info = listOfNotNull(
            title.year?.let { "Released" to it },
            runtimeText(title.runtime)?.let { "Run Time" to it },
            d?.seasons?.count { it > 0 }?.takeIf { it > 0 && title.type != "movie" }?.let { "Seasons" to "$it" },
            facts?.rating?.let { "Rated" to it },
            facts?.countries?.takeIf { it.isNotEmpty() }?.let { (if (it.size > 1) "Regions of Origin" else "Region of Origin") to it.joinToString(", ") },
            d?.directors?.takeIf { it.isNotEmpty() }?.let { (if (it.size > 1) "Directors" else "Director") to it.take(3).joinToString(", ") },
            facts?.studio?.let { (if (title.type == "movie") "Studio" else "Network") to it },
        )
        val languages = listOfNotNull(
            facts?.language?.let { "Original Audio" to it },
            facts?.spoken?.filter { it != facts.language }?.takeIf { it.isNotEmpty() }?.let { "Also Spoken" to it.joinToString(", ") },
        )
        if (info.isNotEmpty() || languages.isNotEmpty()) {
            Spacer(Modifier.height(30.dp))
            // (nothing to press, so the remote doesn't go onto it: About brings it into view. Chosen, its highlight couldn't
            // be seen, and Down from it moved the page back up)
            Box(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.32f))) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Dx.Gutter, vertical = 26.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    if (info.isNotEmpty()) InfoColumn("Information", info, Modifier.weight(1f))
                    if (languages.isNotEmpty()) InfoColumn("Languages", languages, Modifier.weight(1f))
                    // (the third column's room, as Apple TV's three)
                    if (info.isNotEmpty() && languages.isNotEmpty()) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (full) FullText(title.name, title.description.orEmpty(), onDismiss = { full = false })
}

@Composable
private fun InfoColumn(heading: String, rows: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(heading, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.75f))
        rows.forEach { (k, v) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(k, fontSize = 12.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(v, fontSize = 14.sp, color = Color.White, lineHeight = 19.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Not out yet: the core says so, or its day is still to come (the core doesn't say for one far off) */
private fun comingOut(v: Video): Boolean = v.upcoming || (v.released?.take(10)?.let { it.isNotEmpty() && it > Dates.formatLocalDay() } == true)

/** "7 Oct 2026": the day the episode came, or comes, out */
private fun releaseDay(v: Video): String? {
    val day = v.released?.take(10) ?: return null
    val date = Dates.parseLocalDay(day) ?: return null
    return Dates.formatMediumDay(date)
}

/** "7 Oct 2026" (or "Coming 7 Oct 2026") from the episode's release date */
private fun releasedText(v: Video): String? {
    val text = releaseDay(v) ?: return null
    return if (comingOut(v)) "Coming $text" else text
}

private val RatingYellow = Dx.Amber

/**
 * Rate a title out of 10, as on the iPad (TitleView's RatingSheet): the score big in the middle with its word
 * (Masterpiece … Unwatchable), 1 to 5 and 6 to 10 in two rows to choose from, and Remove Rating once rated.
 * Choosing a score saves it and closes, the remote's way: no Done button to go and find.
 */
/** Every score a title has (MDBList's), each with its mark, its value and how many voted: the Scores button's box */
@Composable
private fun ScoresSheet(name: String, reviews: Reviews, onDismiss: () -> Unit) {
    val close = remember { FocusRequester() }
    val anchor = remember { Anchors.focused }
    // (a small box by the Scores button, which it grows out of)
    PopoverWindow(anchor = anchor, width = 330.dp, onDismiss = onDismiss) { dismiss ->
        FocusOnOpen(close)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            reviews.scores.forEach { sc ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.width(44.dp), contentAlignment = Alignment.CenterStart) { ScoreMark(sc.source, sc.value, 22.dp) }
                    Column(Modifier.weight(1f)) {
                        Text(sc.name.ifEmpty { sc.source }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (sc.votes > 0) Text("${java.text.NumberFormat.getIntegerInstance().format(sc.votes)} votes", style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Dx.Muted, fontFeatureSettings = "tnum"))
                    }
                    Text(sc.value, style = androidx.compose.ui.text.TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFeatureSettings = "tnum"))
                }
            }
            reviews.scoresFrom?.let { Text("Scores from $it", fontSize = 11.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Surface(
                onClick = dismiss,
                modifier = Modifier.align(Alignment.CenterHorizontally).focusRequester(close),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.White.copy(alpha = 0.12f), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
                scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
            ) { Text("Done", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 7.dp)) }
        }
    }
}

/** Stars and slider: the Rate card (5 stars filling in half steps over a track with a thumb; left and right move it, OK rates) */
private const val STAR_PATH = "M12 2.5l2.9 6.1 6.6.8-4.9 4.6 1.3 6.6L12 17.3l-5.9 3.3 1.3-6.6L2.5 9.4l6.6-.8z"

@Composable
internal fun RatingSheet(name: String, current: Int?, onDismiss: () -> Unit, onRate: (Int?) -> Unit) {
    val tiers = mapOf(10 to "Masterpiece", 9 to "Outstanding", 8 to "Great", 7 to "Good", 6 to "Decent", 5 to "Average", 4 to "Mediocre", 3 to "Bad", 2 to "Terrible", 1 to "Unwatchable")
    val start = remember { FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val anchor = remember { Anchors.focused }
    var score by remember { mutableStateOf(current ?: 5) }
    // (one spring value drives the stars, the thumb and the number, so they all move as one)
    val v = remember { androidx.compose.animation.core.Animatable((current ?: 5).toFloat()) }
    val yellow = remember { androidx.compose.animation.core.Animatable(0f) }
    var sliderFocused by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(score) { v.animateTo(score.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 380f)) }
    val shown by remember { androidx.compose.runtime.derivedStateOf { v.value.roundToInt().coerceIn(1, 10) } }
    val starPath = remember { androidx.compose.ui.graphics.vector.PathParser().parsePathString(STAR_PATH).toPath() }
    var dismissCard: (() -> Unit)? = null
    fun rate(s: Int?) {
        if (busy) return
        busy = true
        scope.launch {
            // (a yellow flash on what was chosen, then the card folds back into the button)
            if (s != null) { yellow.animateTo(1f, tween(200)); kotlinx.coroutines.delay(300) }
            onRate(s)
            dismissCard?.invoke()
        }
    }
    PopoverWindow(
        anchor = anchor, width = 360.dp, onDismiss = onDismiss,
        onKey = { e ->
            val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
            when {
                !sliderFocused -> false
                ok -> { if (e.type == KeyEventType.KeyUp) rate(score); true }
                e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight -> { if (!busy) score = (score + 1).coerceAtMost(10); true }
                e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft -> { if (!busy) score = (score - 1).coerceAtLeast(1); true }
                else -> false
            }
        },
    ) { dismiss ->
        dismissCard = dismiss
        FocusOnOpen(start)
        val amber = RatingYellow
        fun tint(): Color = androidx.compose.ui.graphics.lerp(Color.White, amber, yellow.value)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                // the stars: each fills as the value passes it (half a star is a point), the one it's on lifting a little
                Box(
                    Modifier.size(width = 170.dp, height = 30.dp).drawBehind {
                        val s = size.height
                        val g = 5.dp.toPx()
                        for (i in 0 until 5) {
                            val f = ((v.value - 2 * i) / 2f).coerceIn(0f, 1f)
                            val bump = 1f + 0.12f * (1f - (kotlin.math.abs(v.value - (2 * i + 1)) / 1.5f).coerceIn(0f, 1f))
                            val k = s / 24f * bump
                            withTransform({
                                translate(i * (s + g) + s / 2f, s / 2f)
                                scale(k, k, androidx.compose.ui.geometry.Offset.Zero)
                                translate(-12f, -12f)
                            }) {
                                drawPath(starPath, Color.White.copy(alpha = 0.35f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f))
                                clipRect(0f, 0f, 24f * f, 24f) { drawPath(starPath, tint()) }
                            }
                        }
                    },
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            append("$shown")
                            pushStyle(androidx.compose.ui.text.SpanStyle(fontSize = 13.sp, color = Dx.Muted, fontWeight = FontWeight.SemiBold))
                            append("/10")
                            pop()
                        },
                        style = androidx.compose.ui.text.TextStyle(fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = tint(), fontFeatureSettings = "tnum"),
                    )
                    Text(tiers[shown].orEmpty(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Dx.Muted)
                }
            }
            // the slider: a track filling to a thumb, which is what the remote is on
            Box(
                Modifier.fillMaxWidth().height(34.dp)
                    .focusRequester(start)
                    .onFocusChanged { sliderFocused = it.isFocused }
                    .focusable()
                    .drawBehind {
                        val r = 14.dp.toPx()
                        val trackH = 10.dp.toPx()
                        val cy = size.height / 2f
                        val x = r + (size.width - 2 * r) * ((v.value - 1f) / 9f)
                        drawRoundRect(Color.White.copy(alpha = 0.18f), androidx.compose.ui.geometry.Offset(0f, cy - trackH / 2f), androidx.compose.ui.geometry.Size(size.width, trackH), androidx.compose.ui.geometry.CornerRadius(trackH / 2f))
                        drawRoundRect(tint(), androidx.compose.ui.geometry.Offset(0f, cy - trackH / 2f), androidx.compose.ui.geometry.Size(x, trackH), androidx.compose.ui.geometry.CornerRadius(trackH / 2f))
                        drawCircle(Color.Black.copy(alpha = 0.3f), r + 1.dp.toPx(), androidx.compose.ui.geometry.Offset(x, cy + 1.dp.toPx()))
                        drawCircle(tint(), r, androidx.compose.ui.geometry.Offset(x, cy))
                    },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Unwatchable", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Dx.Muted)
                Text("Masterpiece", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Dx.Muted)
            }
            if (current != null) {
                Surface(
                    onClick = { rate(null) },
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, contentColor = Dx.Danger, focusedContainerColor = Color.White, focusedContentColor = Color(0xFFD70015)),
                    scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
                ) { Text("Remove rating", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
            }
        }
    }
}

/** One of a title's trailers: YouTube's picture of it, with its name */
@Composable
private fun TrailerCard(id: String, name: String, onClick: () -> Unit) {
    val width = 270.dp
    FocusCard(onClick = onClick, corner = Dx.RCard, modifier = Modifier.size(width, width * 0.64f)) {
        Box(Modifier.fillMaxSize()) {
            // (YouTube's 16:9 picture: the 4:3 one has black bars across it)
            Art("https://img.youtube.com/vi/$id/mqdefault.jpg", Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f))))
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
                    Text("Trailer", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                }
            }
        }
    }
}

/** Versions → What's Different?: each version of the film, what it is, and what its streams come in */
@Composable
private fun VersionsInfo(name: String, versions: List<com.notdxbi.dxbi.tv.phone.Stremio.Version>, onDismiss: () -> Unit) {
    val done = remember { FocusRequester() }
    PopoverWindow(anchor = Anchors.focused, width = 560.dp, onDismiss = onDismiss) { close ->
        FocusOnOpen(done)
        Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("$name · Versions", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            versions.forEach { v ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(v.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        if (v.chosen) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.Check, contentDescription = "Chosen", modifier = Modifier.size(16.dp), tint = Color.White)
                        }
                    }
                    if (v.runtime.isNotEmpty()) Text("Runtime: ${v.runtime}", fontSize = 13.sp, color = Dx.Muted)
                    if (v.comesIn.isNotEmpty()) Text(v.comesIn, fontSize = 13.sp, color = Dx.Muted)
                    if (v.about.isNotEmpty()) Text(v.about, fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f), lineHeight = 19.sp)
                }
            }
            Text("Choosing a version plays it, and Choose a Stream then lists its streams only.", fontSize = 13.sp, color = Dx.Muted, lineHeight = 17.sp)
            Surface(
                onClick = close,
                modifier = Modifier.focusRequester(done),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.White.copy(alpha = 0.14f), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
                scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
            ) {
                Text("Done", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
            }
        }
    }
}
