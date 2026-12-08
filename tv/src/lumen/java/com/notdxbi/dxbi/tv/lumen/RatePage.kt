package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.RateTitles
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.delay

/**
 * Settings → Home → Rate Movies & Series (iOS QuickRateView, as the phones have it): popular titles not yet rated, a
 * search, and what's been rated (best first) to change or take away. OK on a poster opens the title page's star card.
 * The ratings tune Top Picks and the suggestions.
 */
@Composable
fun RatePage(stremio: Stremio, nav: Nav) {
    val library by stremio.library.collectAsState()
    var tab by remember { mutableStateOf(0) }
    val ratings = remember { mutableStateMapOf<String, Int>() }
    var ratingsLoaded by remember { mutableStateOf(false) }
    val known = remember { mutableStateMapOf<String, Title>() }
    var discover by remember { mutableStateOf<List<Title>?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Title>?>(null) }
    var target by remember { mutableStateOf<Title?>(null) }
    val first = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        ratings.putAll(stremio.ratings())
        ratingsLoaded = true
        discover = RateTitles.popular().also { l -> l.forEach { known[it.id] = it } }
        val libraryIds = library.map { it.id }.toSet()
        RateTitles.titles(ratings.keys.filter { known[it] == null && it !in libraryIds }) { known[it.id] = it }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { first.requestFocus() } }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = null; return@LaunchedEffect }
        delay(350)
        results = RateTitles.search(q).also { l -> l.forEach { known[it.id] = it } }
    }
    fun titleFor(id: String) = known[id]?.takeIf { it.name.isNotEmpty() } ?: library.firstOrNull { it.id == id } ?: Title(id = id, type = "movie", name = "")

    val shown: List<Title>? = when (tab) {
        0 -> discover?.filter { ratings[it.id] == null }
        1 -> results
        else -> ratings.entries.map { titleFor(it.key) to it.value }
            .sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenBy { it.first.name }).map { it.first }
    }
    val note = when (tab) {
        0 -> when {
            discover == null -> "Finding popular titles…"
            shown.isNullOrEmpty() -> "All caught up: you've rated every popular title. Search finds more."
            else -> "Rate titles you've watched to fine-tune Top Picks and your suggestions."
        }
        1 -> when {
            query.trim().length < 2 -> "Type any film or series to find and rate it."
            results == null -> "Searching…"
            results!!.isEmpty() -> "No results for \"${query.trim()}\". Check the spelling or try another title."
            else -> ""
        }
        else -> if (!ratingsLoaded) "Loading your ratings…" else if (ratings.isEmpty()) "No ratings yet. Rate titles in Discover or Search to tune your suggestions."
        else "${ratings.size} titles rated · Avg ★ ${"%.1f".format(ratings.values.average())} · Best first. OK to change or remove."
    }

    PageWindow(onBack = { nav.back() }, home = first) {
        Box(Modifier.fillMaxSize().background(Dx.Background)) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(7),
                contentPadding = PaddingValues(start = Dx.Gutter, end = Dx.Gutter, top = Dx.Gutter, bottom = 80.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Rate Movies & Series", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("Discover", selected = tab == 0, onClick = { tab = 0 }, modifier = Modifier.focusRequester(first))
                            Pill("Search", selected = tab == 1, onClick = { tab = 1 })
                            Pill(if (ratings.isEmpty()) "Rated" else "Rated (${ratings.size})", selected = tab == 2, onClick = { tab = 2 })
                        }
                        if (tab == 1) Box(Modifier.width(520.dp)) {
                            Field("Search films & series to rate", query, { query = it }, KeyboardType.Text, downWhenDone = true,
                                leading = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Dx.Muted, modifier = Modifier.size(22.dp)) })
                        }
                        if (note.isNotEmpty()) Text(note, fontSize = 15.sp, color = Dx.Muted)
                    }
                }
                items(shown.orEmpty(), key = { it.id }) { t ->
                    RatePoster(t, ratings[t.id]) { target = t }
                }
            }
        }
    }

    target?.let { t ->
        RatingSheet(t.name.ifEmpty { "Title" }, ratings[t.id], onDismiss = { target = null }) { score ->
            if (score != null) ratings[t.id] = score else ratings.remove(t.id)
            known[t.id] = t
            stremio.setRating(t, score)
        }
    }
}

/** A poster to rate, its score in a small badge once rated, the name and year under it */
@Composable
private fun RatePoster(title: Title, rating: Int?, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FocusCard(onClick = onClick, modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Box(Modifier.fillMaxSize()) {
                Art(title.art, Modifier.fillMaxSize())
                if (rating != null) Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.7f), CircleShape)
                        .border(1.dp, Dx.Amber.copy(alpha = 0.45f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Star, contentDescription = null, tint = Dx.Amber, modifier = Modifier.size(14.dp))
                    Text("$rating", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
            }
        }
        Text(title.name.ifEmpty { title.id }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        title.year?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = Dx.Muted) }
    }
}
