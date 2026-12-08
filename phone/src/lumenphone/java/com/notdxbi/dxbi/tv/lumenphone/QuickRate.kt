package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.lumenphone.live.Segmented
import com.notdxbi.dxbi.tv.phone.RateTitles
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A rating's yellow (iOS Color.yellow) */
val RateYellow = Color(0xFFFFD60A)

/** A score's word, 10 Masterpiece to 1 Unwatchable (iOS RatingSheet's tiers) */
val RatingWords = mapOf(10 to "Masterpiece", 9 to "Outstanding", 8 to "Great", 7 to "Good", 6 to "Decent", 5 to "Average", 4 to "Mediocre", 3 to "Bad", 2 to "Terrible", 1 to "Unwatchable")

/**
 * Rate Movies & Series (iOS QuickRateView), from Profile: popular titles not yet rated, a search, and what's been
 * rated (best first) to change or take away. The ratings tune Top Picks and the suggestions.
 */
@Composable
fun QuickRatePage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val library by stremio.library.collectAsState()
    var tab by remember { mutableStateOf(0) }
    val ratings = remember { mutableStateMapOf<String, Int>() }
    var ratingsLoaded by remember { mutableStateOf(false) }
    val known = remember { mutableStateMapOf<String, Title>() }
    var discover by remember { mutableStateOf<List<Title>>(emptyList()) }
    var loadingDiscover by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Title>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Title?>(null) }

    fun titleFor(id: String): Title = known[id]?.takeIf { it.name.isNotEmpty() } ?: library.firstOrNull { it.id == id } ?: Title(id = id, type = "movie", name = "")

    LaunchedEffect(Unit) {
        ratings.putAll(stremio.ratings())
        ratingsLoaded = true
        discover = RateTitles.popular().also { list -> list.forEach { known[it.id] = it } }
        loadingDiscover = false
        // (a rated title that isn't in the library or the lists: its name and poster looked up)
        val libraryIds = library.map { it.id }.toSet()
        RateTitles.titles(ratings.keys.filter { known[it] == null && it !in libraryIds }) { known[it.id] = it }
    }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = emptyList(); searching = false; return@LaunchedEffect }
        searching = true
        delay(350)
        results = RateTitles.search(q).also { list -> list.forEach { known[it.id] = it } }
        searching = false
    }

    val columns = if (layout.compact) 3 else 5
    fun androidx.compose.foundation.lazy.LazyListScope.grid(titles: List<Title>, scoreOf: (Title) -> Int?) {
        titles.chunked(columns).forEachIndexed { i, chunk ->
            item(key = "row$i-${chunk.first().id}") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    chunk.forEach { t -> RateCard(t, scoreOf(t), Modifier.weight(1f)) { target = t } }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

    ProfilePage("Rate Movies & Series", layout, bottomSpace, onBack) {
        item(key = "tabs") {
            Segmented(listOf("Discover", "Search", if (ratings.isEmpty()) "Rated" else "Rated (${ratings.size})"), tab) { tab = it }
        }
        when (tab) {
            0 -> {
                item(key = "discover head") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Popular to Rate", color = Dx.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Rate titles you've watched to fine-tune Top Picks and personalized suggestions.", color = Dx.Muted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                val unrated = discover.filter { ratings[it.id] == null }
                when {
                    loadingDiscover && unrated.isEmpty() -> item(key = "spinner") { Spinner() }
                    unrated.isEmpty() -> item(key = "caught up") {
                        Empty(Icons.Filled.Verified, RateYellow, "All Caught Up!", "You've rated all current popular titles. Use Search to find more movies and series to rate.", "Search Titles") { tab = 1 }
                    }
                    else -> grid(unrated) { null }
                }
            }
            1 -> {
                item(key = "field") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF2C2C2C)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = Dx.Muted, modifier = Modifier.size(20.dp))
                        ProfileField(query, { query = it }, "Search movies & series to rate…", modifier = Modifier.weight(1f))
                    }
                }
                when {
                    searching -> item(key = "spinner") { Spinner() }
                    query.isNotBlank() && results.isEmpty() -> item(key = "none") {
                        Empty(Icons.Filled.Movie, Dx.Muted, "No results for \"$query\"", "Check the spelling or try searching for another title.")
                    }
                    results.isEmpty() -> item(key = "hint") {
                        Empty(Icons.Filled.Search, Dx.Muted, "Find Titles to Rate", "Type any movie or TV series name to find and rate it.")
                    }
                    else -> grid(results) { ratings[it.id] }
                }
            }
            else -> {
                if (!ratingsLoaded) item(key = "spinner") { Spinner() }
                else if (ratings.isEmpty()) item(key = "no ratings") {
                    Empty(Icons.Filled.StarOutline, Dx.Muted, "No Ratings Yet", "Rate titles in Discover or Search to tune your recommendations.", "Discover Titles to Rate") { tab = 0 }
                } else {
                    item(key = "rated head") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${ratings.size} Titles Rated", color = Dx.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                val avg = ratings.values.average()
                                Text("Avg ★ ${"%.1f".format(avg)}", color = Dx.Muted, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            }
                            Text("Sorted highest to lowest. Tap any title to adjust or remove.", color = Dx.Muted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    val rated = ratings.entries.map { titleFor(it.key) to it.value }.sortedWith(compareByDescending<Pair<Title, Int>> { it.second }.thenBy { it.first.name })
                    grid(rated.map { it.first }) { ratings[it.id] }
                }
            }
        }
    }

    target?.let { t ->
        RateSheet(t.name.ifEmpty { "Title" }, ratings[t.id], onDismiss = { target = null }) { score ->
            if (score != null) ratings[t.id] = score else ratings.remove(t.id)
            known[t.id] = t
            stremio.setRating(t, score)
        }
    }
}

@Composable
private fun Spinner() = Box(Modifier.fillMaxWidth().padding(top = 50.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(color = Dx.Text, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
}

/** An empty list's picture, words and (sometimes) a white button to go elsewhere */
@Composable
private fun Empty(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, text: String, button: String? = null, onButton: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp, start = 16.dp, end = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(48.dp))
        Text(title, color = Dx.Text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, color = Dx.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (button != null) Box(
            Modifier.padding(top = 6.dp).clip(RoundedCornerShape(50)).background(Color.White).clickable(onClick = onButton).padding(horizontal = 20.dp, vertical = 10.dp),
        ) { Text(button, color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
    }
}

/** A poster to rate (iOS TitleRateCard): its rating in a small badge once rated, the name and year below */
@Composable
private fun RateCard(title: Title, rating: Int?, modifier: Modifier, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.clickable { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).background(Dx.Raised)
                .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.3f), Color.White.copy(alpha = 0.08f))), shape),
        ) {
            Art(title.art, Modifier.matchParentSize())
            if (rating != null) Row(
                Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.7f))
                    .border(1.dp, RateYellow.copy(alpha = 0.4f), CircleShape).padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(Icons.Filled.Star, contentDescription = null, tint = RateYellow, modifier = Modifier.size(11.dp))
                Text("$rating", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title.name.ifEmpty { title.id }, color = Dx.Text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            title.year?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Dx.Muted, fontSize = 11.sp) }
        }
    }
}

/**
 * Rate a title out of 10 (iOS RatingSheet): the score big with its word, 1 to 5 and 6 to 10 to tap, and Remove
 * Rating once rated. A tap saves it and the sheet closes a moment later, so the yellow choice is seen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RateSheet(name: String, current: Int?, onDismiss: () -> Unit, onRate: (Int?) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var score by remember { mutableStateOf(current) }
    var busy by remember { mutableStateOf(false) }
    fun pick(s: Int?) {
        if (busy) return
        busy = true
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        score = s
        onRate(s)
        scope.launch { delay(350); state.hide(); onDismiss() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Color(0xFF111111)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = Dx.Gutter, end = Dx.Gutter, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) {
                Text("Rate $name", color = Dx.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(horizontal = 60.dp))
                Text("Done", color = Dx.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable { scope.launch { state.hide(); onDismiss() } }.padding(6.dp))
            }
            Spacer(Modifier.heightIn(min = 22.dp))
            val s = score
            if (s != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$s", color = RateYellow, fontSize = 60.sp, fontWeight = FontWeight.Bold)
                    Text("/10", color = Dx.Muted, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, bottom = 12.dp))
                }
                Text(RatingWords[s].orEmpty(), color = Dx.Text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            } else {
                Text("Not Rated", color = Dx.Muted, fontSize = 40.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Text("Tap a score to rate", color = Dx.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.heightIn(min = 24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(1..5, 6..10).forEach { range ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        range.forEach { n ->
                            val on = score == n
                            Box(
                                Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (on) RateYellow else Color.White.copy(alpha = 0.12f)).clickable { pick(n) },
                                contentAlignment = Alignment.Center,
                            ) { Text("$n", color = if (on) Color.Black else Color.White, fontSize = 17.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium) }
                        }
                    }
                }
            }
            if (score != null) Text(
                "Remove Rating", color = Color(0xFFFF453A), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 16.dp).clip(RoundedCornerShape(8.dp)).clickable { pick(null) }.padding(8.dp),
            )
        }
    }
}
