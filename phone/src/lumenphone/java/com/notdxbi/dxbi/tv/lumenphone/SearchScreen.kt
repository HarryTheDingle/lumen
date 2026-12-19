package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.AiPhase
import com.notdxbi.dxbi.tv.phone.Load
import com.notdxbi.dxbi.tv.phone.rememberAiSearch
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.delay

/**
 * Search (iOS: SearchView): a field, and as they type (after a pause) what each addon finds, one row per
 * catalog with a See All on it. With nothing typed: their recent searches, and the Genres as tiles, as Apple
 * TV's Search page has them. The keyboard goes as the results are scrolled, and its height is left clear at
 * the foot so the last row can be reached.
 */
@Composable
fun SearchScreen(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onOpen: (Title) -> Unit, onPerson: (Stremio.Person) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lumen.search", 0) }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    var recent by remember { mutableStateOf(prefs.getString("recent", "")!!.split("\n").filter { it.isNotEmpty() }) }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val results by stremio.search.collectAsState()
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    // Ask AI: say what you're after; one row of posters comes back above the usual results
    val ai = rememberAiSearch(stremio)

    fun noteRecent(q: String) {
        recent = (listOf(q) + recent.filter { it != q }).take(8)
        prefs.edit().putString("recent", recent.joinToString("\n")).apply()
    }

    fun run(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q
        searched = q
        stremio.search(q)
        noteRecent(q)
        focus.clearFocus()
    }

    // As they type, after a moment's pause (a name or two is too little to look for)
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) { searched = ""; return@LaunchedEffect }
        if (q.length < 3) return@LaunchedEffect
        delay(600)
        if (q != searched) { searched = q; stremio.search(q) }
    }
    // the studios and people of that name (the engine's TMDB search, as on the TV and iOS)
    var more by remember { mutableStateOf(Stremio.SearchMore()) }
    LaunchedEffect(searched) {
        more = if (searched.length < 3) Stremio.SearchMore() else stremio.searchMore(searched)
    }
    // Scrolling the results puts the keyboard away
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) focus.clearFocus() }
    }

    val ime = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
    // (rows that gave nothing, and anything that isn't a film or show: no channels or live TV)
    val rows = results.filter { it.items.isNotEmpty() && it.type in WATCHABLE }
    // A row whose addon hasn't answered after a few seconds goes, so a stuck one isn't a spinner for good
    var patient by remember(searched) { mutableStateOf(true) }
    LaunchedEffect(searched) { patient = true; delay(6000); patient = false }

    BrowseHost(page, { page = it }, stremio, layout, bottomSpace, onOpen) {
        Box(Modifier.fillMaxSize().background(Dx.Background)) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = statusBarTop(), bottom = maxOf(bottomSpace, ime + 16.dp) + 20.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                item(key = "head") {
                    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        // (iOS: the title small and centred, Ask AI's sparkles in a glass circle at the right, the field always under it)
                        Box(Modifier.fillMaxWidth().height(InlineTitleHeight).padding(horizontal = layout.gutter - 4.dp), contentAlignment = Alignment.Center) {
                            Text("Search", color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Box(
                                Modifier.align(Alignment.CenterEnd).size(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(Color.White.copy(alpha = 0.1f)).clickable { ai.start(query) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.AutoAwesome, contentDescription = "Ask AI", tint = Dx.Text, modifier = Modifier.size(22.dp)) }
                        }
                        SearchField(query, layout, onChange = { ai.close(); query = it }, onSearch = { run(query) }, onClear = { query = ""; searched = "" })
                    }
                }
                if (ai.active) item(key = "ai") {
                    when (ai.phase) {
                        AiPhase.Listening -> BrowseEmpty(if (ai.prompt.isBlank()) "Listening…" else ai.prompt, "Say what you feel like watching")
                        AiPhase.Finding -> androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BrowseSpinner()
                            Text("Finding titles…", color = Dx.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        AiPhase.Failed -> AiMessage("Couldn't search right now", ai::retry)
                        AiPhase.Empty -> AiMessage("Nothing matched, try describing it differently", ai::retry)
                        AiPhase.NeedsText -> BrowseEmpty("Type what you're after", "Then tap ✨ again")
                        AiPhase.Ready -> BrowseShelf(ai.prompt.replaceFirstChar { it.uppercase() }, ai.titles, layout, onOpen = onOpen)
                        AiPhase.Idle -> {}
                    }
                }
                if (searched.isEmpty()) {
                    if (recent.isNotEmpty()) item(key = "recent") {
                        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = layout.gutter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Recent Searches", modifier = Modifier.weight(1f), color = Dx.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Clear", color = Dx.Text, fontSize = 15.sp,
                                    modifier = Modifier.clickable { recent = emptyList(); prefs.edit().remove("recent").apply() }.padding(vertical = 4.dp, horizontal = 4.dp),
                                )
                            }
                            recent.forEach { r ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { run(r) }.padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Filled.History, contentDescription = null, tint = Dx.Text, modifier = Modifier.size(22.dp))
                                    Text(r, color = Dx.Text, fontSize = 17.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    // (nothing typed: the genres, as Apple TV's Search page has them)
                    item(key = "genres") {
                        GenresSection(stremio, layout, onGenre = { page = BrowsePage.Genre(it).encode() }, onChristmas = { page = BrowsePage.Christmas.encode() })
                    }
                } else {
                    if (more.people.isNotEmpty() || more.studios.isNotEmpty()) item(key = "more") {
                        androidx.compose.foundation.lazy.LazyRow(
                            contentPadding = PaddingValues(horizontal = layout.gutter),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(more.people.size) { i -> val p = more.people[i]; MoreChip(p.name, p.known ?: "Actor", p.photo, round = true) { onPerson(p) } }
                            items(more.studios.size) { i -> val s = more.studios[i]; MoreChip(s.name, "Studio", s.logo, round = false) { page = BrowsePage.Studio(s.id, s.name).encode() } }
                        }
                    }
                    rows.forEach { row ->
                        item(key = "row:${row.key}:${row.index}") {
                            // (iOS: what the row holds, "Films" or "TV Shows", and whose it is when two addons found the same kind)
                            val kind = when (row.type) { "movie" -> "Films"; "series" -> "TV Shows"; else -> row.type.replaceFirstChar { it.uppercase() } }
                            val heading = if (rows.count { it.type == row.type } > 1 && row.addon.isNotEmpty()) "$kind · ${row.addon}" else kind
                            BrowseShelf(heading, row.items, layout, onSeeAll = row.discover?.let { link -> { page = BrowsePage.All(link, heading).encode() } }, onOpen = onOpen)
                        }
                    }
                    if (rows.isEmpty()) item(key = "state") {
                        if (patient && (results.isEmpty() || results.any { it.state == Load.Loading })) BrowseSpinner()
                        else BrowseEmpty("No Results for \"$searched\"", "Check the spelling or try a new search.")
                    }
                }
            }
        }
    }
}

/** The box to type in: a rounded grey field with a magnifier, and a cross to clear it (iOS: .searchable) */
@Composable
private fun SearchField(query: String, layout: AppLayout, onChange: (String) -> Unit, onSearch: () -> Unit, onClear: () -> Unit) {
    val focus = remember { FocusRequester() }
    Row(
        Modifier.padding(horizontal = layout.gutter - 4.dp).fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF1E1E1E))
            .border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(22.dp)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = Dx.Muted, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Films, shows, people", color = Dx.Muted, fontSize = 17.sp, maxLines = 1)
            BasicTextField(
                query, onChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Dx.Text, fontSize = 17.sp),
                cursorBrush = SolidColor(Dx.Text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            )
        }
        if (query.isNotEmpty()) Icon(
            Icons.Filled.Close, contentDescription = "Clear", tint = Dx.Muted,
            modifier = Modifier.size(20.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onClear),
        )
    }
}

/** A short line with Retry under it */
@Composable
private fun AiMessage(line: String, onRetry: () -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(line, color = Dx.Text, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("Retry", color = Dx.Muted, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).clickable(onClick = onRetry).padding(horizontal = 18.dp, vertical = 8.dp))
    }
}

/** A person or studio a search found: a grey pill with their photo (or the studio's logo on white), the name and what they are */
@Composable
private fun MoreChip(name: String, kind: String, image: String?, round: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f)).clickable(onClick = onClick)
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (round) Art(image, Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape))
        else Box(Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White).padding(4.dp)) {
            Art(image, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        }
        Text(name, color = Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
        Text(" · $kind", color = Dx.Muted, fontSize = 13.sp, maxLines = 1)
    }
}
