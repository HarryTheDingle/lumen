@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.AiPhase
import com.notdxbi.dxbi.tv.phone.Load
import com.notdxbi.dxbi.tv.phone.rememberAiSearch
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.delay

/**
 * Search, as the Apple TV app's: its own letters down the left (no TV keyboard to bring up; OK on the box still opens it,
 * for the remote's voice typing), the box across the top, and as each letter goes in: suggestions (the names it's
 * finding; resting on one searches for it, moving off goes back to what was typed), Top Results / TV Shows / Movies, and
 * the results as frosted tiles in three rows. Moving right into them, the letters slide away; left brings them back.
 * Nothing typed: the genres, to browse.
 */
@Composable
fun SearchScreen(stremio: Stremio, nav: Nav) {
    val results by stremio.search.collectAsState()
    var text by remember { mutableStateOf(nav.query) }
    // a name chosen on a title's page
    LaunchedEffect(nav.query) { if (nav.query.isNotEmpty()) text = nav.query }
    /** A suggestion the remote is resting on: its results show, the box says it */
    var previewing by remember { mutableStateOf<String?>(null) }
    val asked = (previewing ?: text).trim()
    // looks a moment after the typing stops (a suggestion, once the remote's rested on it)
    LaunchedEffect(asked) {
        if (asked.length < 2) return@LaunchedEffect
        if (asked != nav.query) delay(if (previewing != null) 350 else 450)
        stremio.search(asked)
    }
    val rows = if (asked.length < 2) emptyList() else results.filter { it.type !in LEFT_OUT }
    // the addons that haven't answered after a few seconds aren't waited for
    var patient by remember { mutableStateOf(true) }
    LaunchedEffect(asked) { patient = true; delay(6000); patient = false }
    val loading = patient && rows.any { it.state == Load.Loading }

    // what's found, as one list for each tab: Top Results takes each row's best in turn
    val ready = rows.filter { it.state == Load.Ready }
    val shows = ready.filter { it.type == "series" || it.type == "anime" }.flatMap { it.items }.distinctBy { it.id }
    val films = ready.filter { it.type == "movie" }.flatMap { it.items }.distinctBy { it.id }
    val top = buildList {
        val lists = ready.map { it.items }
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(::add) }
    }.distinctBy { it.id }
    // suggestions: what it's finding, by name (kept while one is being looked at, so the row doesn't change under the remote)
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(top, text, previewing) {
        if (previewing != null) return@LaunchedEffect
        suggestions = if (text.trim().length < 2) emptyList() else top.map { it.name.lowercase() }.distinct().take(8)
    }
    // studios and people by that name (TMDB), beside the suggestions: Marvel Studios opens its page, Tom Hanks his
    var more by remember { mutableStateOf<Pair<List<Tmdb.StudioHit>, List<Tmdb.PersonHit>>>(emptyList<Tmdb.StudioHit>() to emptyList()) }
    LaunchedEffect(text) {
        val q = text.trim()
        if (q.length < 3) { more = emptyList<Tmdb.StudioHit>() to emptyList(); return@LaunchedEffect }
        delay(500)
        more = Tmdb.searchMore(q)
    }
    var tab by remember { mutableStateOf(0) }
    val tabs = listOfNotNull("Top Results", "TV Shows".takeIf { shows.isNotEmpty() }, "Films".takeIf { films.isNotEmpty() })
    val shown = when (tabs.getOrNull(tab)) { "TV Shows" -> shows; "Films" -> films; else -> top }

    // the letters slide away while the remote is over on the right, and come back when it moves left onto them
    var inLetters by remember { mutableStateOf(true) }
    val lettersWidth by animateDpAsState(if (inLetters) 300.dp else 0.dp, tween(Dx.Med, easing = Dx.Ease), label = "letters")
    val firstLetter = remember { FocusRequester() }
    // (up from the letters' top row goes to the box: focus skipped it for the corner above, which opened the menu, so
    // the box, and the TV keyboard's voice typing, couldn't be reached)
    val searchBox = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Ask AI: say what you're after; the posters come back as one row below the box (typing in the letters puts it away)
    val ai = rememberAiSearch(stremio)
    LaunchedEffect(ai.phase) {
        // the results open as a page of their own (a "More like" chain); Back returns to the box with Ask AI cleared
        if (ai.phase == AiPhase.Ready && ai.titles.isNotEmpty()) {
            nav.push(Page.Chain(ai.prompt.replaceFirstChar { it.uppercase() }, ai.titles))
            ai.close()
        }
    }
    // the microphone: what's said goes in the box, as if typed (voice is how most search on a TV)
    // (spoken: once its results are in, the remote goes to the first of them and the letters slide away)
    var spoken by remember { mutableStateOf(false) }
    val firstResult = remember { FocusRequester() }
    val voice = com.notdxbi.dxbi.tv.phone.rememberVoiceTyping { said -> previewing = null; ai.close(); text = said; spoken = true }
    LaunchedEffect(spoken, shown) {
        if (!spoken || shown.isEmpty()) return@LaunchedEffect
        delay(120)
        if (runCatching { firstResult.requestFocus() }.isSuccess) spoken = false
    }
    val mic = remember { FocusRequester() }
    // lumen://listen (the TV remote's mic button): listen now, for Ask AI when it's open, else into the box
    val listenAsked by com.notdxbi.dxbi.tv.Phone.pendingListen.collectAsState()
    LaunchedEffect(listenAsked) {
        if (!listenAsked) return@LaunchedEffect
        com.notdxbi.dxbi.tv.Phone.pendingListen.value = false
        delay(250)
        if (ai.active) ai.start(text) else if (voice.available) { runCatching { mic.requestFocus() }; voice.start() }
    }
    // Search chosen from the menu: the remote starts on the microphone (the letters when the box can't listen)
    LaunchedEffect(Unit) {
        delay(300)
        if (nav.query.isEmpty()) runCatching { if (voice.available) mic.requestFocus() else firstLetter.requestFocus() }
    }

    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        Column(Modifier.fillMaxSize()) {
            ScreenTag(nav)
            // the box: what's typed, or the suggestion being looked at; OK opens the TV's keyboard (and its voice typing)
            Row(
                Modifier.padding(start = Dx.Gutter, end = Dx.Gutter, top = 6.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (voice.available) MicButton(voice.listening, { if (voice.listening) voice.stop() else voice.start() }, Modifier.focusRequester(mic))
                // (the box last, so it takes whatever width the mic and Ask AI leave)
                AskAiButton(onClick = { ai.start(text) })
                Field(
                    if (voice.listening) "Listening…" else "Films, shows and more",
                    if (voice.listening) voice.heard else previewing ?: text,
                    { previewing = null; ai.close(); text = it }, KeyboardType.Text,
                    Modifier.weight(1f).focusRequester(searchBox),
                    shape = RoundedCornerShape(50),
                    leading = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(22.dp)) },
                    downWhenDone = true,
                )
            }
            Row(Modifier.fillMaxSize().padding(top = 18.dp)) {
                // the letters
                Box(
                    Modifier.width(lettersWidth).fillMaxHeight().clipToBounds()
                        .onFocusChanged { if (it.hasFocus) inLetters = true },
                ) {
                    Letters(
                        firstLetter,
                        onUpFromTop = { runCatching { searchBox.requestFocus() } },
                        onType = { previewing = null; ai.close(); text += it },
                        onDelete = { previewing = null; ai.close(); text = text.dropLast(1) },
                        onClear = { previewing = null; ai.close(); text = "" },
                        modifier = Modifier.width(300.dp).padding(start = Dx.Gutter - 8.dp, end = 12.dp),
                    )
                }
                // what's found (or the genres): left off its start goes back to the letters
                Box(
                    Modifier.fillMaxSize()
                        .onFocusChanged { if (it.hasFocus) inLetters = false }
                        .onPreviewKeyEvent {
                            if (it.key != Key.DirectionLeft || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (focusManager.moveFocus(FocusDirection.Left)) return@onPreviewKeyEvent true
                            inLetters = true
                            runCatching { firstLetter.requestFocus() }
                            true
                        },
                ) {
                    if (ai.active) {
                        AiSearchPanel(ai, onRetry = { ai.retry() })
                    } else if (asked.length < 2 && text.trim().length < 2) {
                        // (as many across as fit beside the letters; the page moves a row at a time)
                        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                            val perRow = ((maxWidth - Dx.Gutter * 2 + 18.dp) / (Dx.Poster + 18.dp)).toInt().coerceAtLeast(3)
                            PageColumn(contentPadding = PaddingValues(bottom = 40.dp)) {
                                item(key = "hint") {
                                    Text("Browse", fontSize = 15.sp, color = Dx.Muted, modifier = Modifier.padding(horizontal = Dx.Gutter, vertical = 4.dp))
                                }
                                genresGrid(nav, inChristmasSeason(), perRow)
                            }
                        }
                    } else {
                        Found(
                            typed = text.trim(), suggestions = suggestions, previewing = previewing,
                            onPreview = { previewing = it }, onChoose = { previewing = null; text = it },
                            tabs = tabs, tab = tab.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)), onTab = { tab = it },
                            titles = shown, loading = loading, onOpen = { nav.open(it) }, firstResult = firstResult,
                            studios = more.first, people = more.second,
                            onStudio = { nav.push(Page.Studio(it.id, it.name, it.logo)) },
                            onPerson = { nav.push(Page.Person(it.id.toString(), it.name, it.photo)) },
                        )
                    }
                }
            }
        }
    }
}

/** Search's microphone: a round frosted button, white when the remote's on it; a soft pulse while it's listening */
@Composable
internal fun MicButton(listening: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "mic")
    val glow by pulse.animateFloat(
        0.25f, 0.6f,
        androidx.compose.animation.core.infiniteRepeatable(tween(700, easing = Dx.Ease), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "mic-glow",
    )
    Surface(
        onClick = onClick,
        modifier = modifier.size(52.dp),
        shape = ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (listening) Color.White.copy(alpha = glow) else Glass.Fill,
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(border = androidx.tv.material3.Border(BorderStroke(1.dp, Glass.Edge), shape = androidx.compose.foundation.shape.CircleShape)),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRound),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Mic, contentDescription = if (listening) "Stop listening" else "Search by voice", modifier = Modifier.size(24.dp))
        }
    }
}

/** Apple TV's letters: a to z six across (or the numbers), then Space, delete and Clear */
@Composable
internal fun Letters(first: FocusRequester, onUpFromTop: () -> Unit, onType: (String) -> Unit, onDelete: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    var numbers by remember { mutableStateOf(false) }
    var onToggle by remember { mutableStateOf(false) }
    val keys = if (numbers) "1234567890".map { it.toString() } else ('a'..'z').map { it.toString() }
    // (left off the letters goes nowhere: it went up to the corner, which opened the menu)
    Column(
        modifier.focusRestorer(first).focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Left) cancelFocusChange() } },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // abc / 123
        Row(
            Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(50)).padding(3.dp)
                .onFocusChanged { onToggle = it.hasFocus }
                .onPreviewKeyEvent {
                    if (it.key == Key.DirectionUp && onToggle) { if (it.type == KeyEventType.KeyDown) onUpFromTop(); true } else false
                },
        ) {
            listOf("abc", "123").forEachIndexed { i, label ->
                val on = (i == 1) == numbers
                KeyButton(label, Modifier.weight(1f).height(32.dp), selected = on, small = true) { numbers = i == 1 }
            }
        }
        keys.chunked(6).forEachIndexed { r, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                line.forEachIndexed { c, k ->
                    KeyButton(k, Modifier.size(42.dp).then(if (r == 0 && c == 0) Modifier.focusRequester(first) else Modifier)) { onType(k) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            KeyButton("SPACE", Modifier.width(92.dp).height(38.dp), small = true) { onType(" ") }
            KeyButton("⌫", Modifier.width(70.dp).height(38.dp), icon = true) { onDelete() }
            KeyButton("CLEAR", Modifier.width(92.dp).height(38.dp), small = true) { onClear() }
        }
    }
}

/** One key: plain grey type, a white rounded square with dark type when the remote's on it */
@Composable
private fun KeyButton(label: String, modifier: Modifier, selected: Boolean = false, small: Boolean = false, icon: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(Dx.RCard)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Color.White.copy(alpha = 0.2f) else Color.Transparent,
            contentColor = Color.White.copy(alpha = if (selected) 1f else 0.7f),
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRound),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (icon) Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete", modifier = Modifier.size(20.dp))
            else Text(label, fontSize = if (small) 13.sp else 22.sp, fontWeight = if (small) FontWeight.SemiBold else FontWeight.Medium)
        }
    }
}

/** The suggestions, the tabs and the results */
@Composable
private fun Found(
    typed: String,
    suggestions: List<String>,
    previewing: String?,
    onPreview: (String?) -> Unit,
    onChoose: (String) -> Unit,
    tabs: List<String>,
    tab: Int,
    onTab: (Int) -> Unit,
    titles: List<Title>,
    loading: Boolean,
    onOpen: (Title) -> Unit,
    firstResult: FocusRequester = remember { FocusRequester() },
    studios: List<Tmdb.StudioHit> = emptyList(),
    people: List<Tmdb.PersonHit> = emptyList(),
    onStudio: (Tmdb.StudioHit) -> Unit = {},
    onPerson: (Tmdb.PersonHit) -> Unit = {},
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides RowScrolling) {
            // suggestions: resting on one shows its results; moving off them goes back to what was typed
            if (suggestions.isNotEmpty() || studios.isNotEmpty() || people.isNotEmpty()) {
                // (up into them: the first, what was typed, not whichever sits above; its results don't change under the remote)
                val firstSuggestion = remember { FocusRequester() }
                var firstAttached by remember { mutableStateOf(false) }
                LazyRow(
                    Modifier.focusProperties { enter = { if (firstAttached) firstSuggestion else FocusRequester.Default } }.focusGroup().onFocusChanged { if (!it.hasFocus) onPreview(null) },
                    contentPadding = PaddingValues(horizontal = Dx.Gutter),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(suggestions, key = { _, it -> it }) { i, s ->
                        if (i == 0) {
                            DisposableEffect(Unit) {
                                firstAttached = true
                                onDispose { firstAttached = false }
                            }
                        }
                        Suggestion(s, typed, onFocus = { onPreview(s) }, onClick = { onChoose(s) }, modifier = if (i == 0) Modifier.focusRequester(firstSuggestion) else Modifier)
                    }
                    // (then the people and studios of that name: the results stay as typed while the remote's on them)
                    items(people, key = { "p${it.id}" }) { p ->
                        MoreChip(p.name, if (p.known == "Directing") "Director" else if (p.known == "Acting" || p.known == null) "Actor" else p.known, p.photo, round = true, onFocus = { onPreview(null) }) { onPerson(p) }
                    }
                    items(studios, key = { "s${it.id}" }) { s ->
                        MoreChip(s.name, "Studio", s.logo, round = false, onFocus = { onPreview(null) }) { onStudio(s) }
                    }
                }
            }
            // the tabs: the one the remote's on is chosen
            // (into the tabs from above or below: the one that's chosen, never the one that happens to be nearest, which
            // switched the results)
            val tabFocus = remember(tabs.size) { List(tabs.size) { FocusRequester() } }
            GlideScope { group ->
            Row(
                Modifier.padding(horizontal = Dx.Gutter).then(group).focusProperties { enter = { tabFocus.getOrNull(tab) ?: FocusRequester.Default } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tabs.forEachIndexed { i, name -> TabPill(name, i == tab, onFocus = { onTab(i) }, modifier = Modifier.focusRequester(tabFocus[i])) }
            }
            }
            if (titles.isEmpty()) {
                Text(if (loading) "Searching…" else "No results for “${previewing ?: typed}”.", fontSize = 15.sp, color = Dx.Muted, modifier = Modifier.padding(horizontal = Dx.Gutter))
            } else {
                LazyHorizontalGrid(
                    rows = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxWidth().height(328.dp).focusRestorer(),
                    contentPadding = PaddingValues(horizontal = Dx.Gutter, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    gridItemsIndexed(titles.take(45), key = { _, t -> t.id }) { i, t -> ResultTile(t, if (i == 0) Modifier.focusRequester(firstResult) else Modifier) { onOpen(t) } }
                }
            }
        }
    }
}

/** A suggestion: a small frosted pill, the letters typed bright and the rest softer; white when the remote's on it */
@Composable
private fun Suggestion(text: String, typed: String, onFocus: () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Glass.Fill, contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
        border = ClickableSurfaceDefaults.border(border = androidx.tv.material3.Border(BorderStroke(1.dp, Glass.Edge), shape = shape)),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            val lead = typed.lowercase()
            Text(
                buildAnnotatedString {
                    if (lead.isNotEmpty() && text.startsWith(lead)) {
                        append(text.take(lead.length))
                        withStyle(SpanStyle(color = (if (focused) Color.Black else Color.White).copy(alpha = 0.55f))) { append(text.drop(lead.length)) }
                    } else append(text)
                },
                fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A person or studio a search found: a frosted pill with their photo (or the studio's logo), the name and what they are */
@Composable
private fun MoreChip(name: String, kind: String, image: String?, round: Boolean, onFocus: () -> Unit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Surface(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Glass.Fill, contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = Color.Black),
        border = ClickableSurfaceDefaults.border(border = androidx.tv.material3.Border(BorderStroke(1.dp, Glass.Edge), shape = shape)),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
    ) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (round) Art(image, Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape))
            else Box(Modifier.size(24.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape).padding(3.dp)) {
                Art(image, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            }
            Spacer(Modifier.width(7.dp))
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" · $kind", fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 2.dp), color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.6f))
        }
    }
}

/** A tab: plain type, a white pill when it's the one shown */
@Composable
private fun TabPill(name: String, chosen: Boolean, onFocus: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Surface(
        onClick = {},
        modifier = modifier.glideChild(Dx.FocusRow).onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (chosen) Color.White.copy(alpha = 0.2f) else Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = if (chosen) Color.White.copy(alpha = 0.2f) else Color.Transparent,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusRow),
    ) {
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.glideInk().padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

/** A result: a frosted tile with the poster small on the left, the name and "TV Show · Thriller · 2026" */
@Composable
private fun ResultTile(t: Title, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Dx.RCard)
    Surface(
        onClick = onClick,
        modifier = modifier.width(300.dp).height(92.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.White.copy(alpha = 0.1f), contentColor = Color.White, focusedContainerColor = Color.White.copy(alpha = 0.3f), focusedContentColor = Color.White),
        border = ClickableSurfaceDefaults.border(
            border = androidx.tv.material3.Border.None,
            focusedBorder = androidx.tv.material3.Border.None,
        ),
        glow = ClickableSurfaceDefaults.glow(
            focusedGlow = androidx.tv.material3.Glow(Color.White.copy(alpha = 0.22f), 10.dp),
        ),
        scale = ClickableSurfaceDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
    ) {
        Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(t.art, Modifier.width(48.dp).height(72.dp).clip(RoundedCornerShape(Dx.RSmall)))
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(t.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                Text(
                    listOfNotNull(typeName(t.type), t.genres.firstOrNull(), t.year?.take(4)).joinToString(" · "),
                    fontSize = 12.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
