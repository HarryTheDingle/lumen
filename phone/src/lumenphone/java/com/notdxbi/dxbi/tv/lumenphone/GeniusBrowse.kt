package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.Genius
import com.notdxbi.dxbi.tv.phone.Mood
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Genius Browse (iOS: GeniusBrowseView): Home's row of mood tiles, each opening the mood's own page. The page has
 * TV Shows & Movies / TV Shows / Movies and a genre to choose, the mood's titles, and under them an endless chain of
 * "More like <title>" rows: tapping a title in a row chooses it and rebuilds the rows below from it; tapping the chosen
 * one opens it. The moods and their titles are shared with the TV (phone/Genius.kt).
 */

private fun colour(v: Long) = Color(0xFF000000 or v)

/** Home's "Genius Browse": tall mood tiles */
@Composable
fun GeniusShelf(layout: AppLayout, onMood: (Mood) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("Genius Browse", layout.gutter)
        LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(if (layout.compact) 12.dp else 14.dp)) {
            items(Genius.moods, key = { it.name }) { m -> MoodTile(m, if (layout.compact) layout.poster else 160.dp) { onMood(m) } }
        }
    }
}

@Composable
private fun MoodTile(mood: Mood, width: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(width, width * 1.5f).clip(RoundedCornerShape(minOf(18f, width.value * 0.12f).dp))
            .background(Brush.verticalGradient(listOf(colour(mood.top), colour(mood.bottom)))).clickable(onClick = onClick),
    ) {
        Text(
            mood.name, color = Color.White, fontSize = maxOf(14f, width.value * 0.11f).sp, lineHeight = (maxOf(14f, width.value * 0.11f) * 1.2f).sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
        )
    }
}

/** A row of the chain: its name, its titles, and the one chosen (whose "More like" row is next) */
private class ChainRow(val id: Int, val name: String, val items: List<Title>, selected: String) {
    var selected by mutableStateOf(selected)
    val chosen: Title? get() = items.firstOrNull { it.id == selected }
}

/** A mood's page: the kind and genre to choose, then the chain */
@Composable
fun GeniusPage(stremio: Stremio, moodName: String, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onOpen: (Title) -> Unit) {
    val mood = remember(moodName) { Genius.mood(moodName) ?: Genius.moods.first() }
    val feed = discoverFeed(LocalContext.current)
    val scope = rememberCoroutineScope()
    var kind by remember { mutableIntStateOf(0) }
    var genre by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val rows = remember { mutableStateListOf<ChainRow>() }
    var ids by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    // (a row that found nothing new ends the chain until something is chosen again)
    var exhausted by remember { mutableStateOf(false) }

    /** Related titles not shown yet; a few repeats are kept when too few are new */
    suspend fun next(t: Title, seen: Set<String>): List<Title> {
        val all = runCatching { stremio.related(t.type, t.id, t.genres) }.getOrDefault(emptyList()).filter { it.id != t.id }.distinctBy { it.id }
        val fresh = all.filter { it.id !in seen }
        return if (fresh.size >= 6) fresh else fresh + all.filter { it.id in seen }
    }

    /** The next "More like <the last row's chosen title>" row */
    fun more() {
        if (job?.isActive == true || exhausted) return
        val last = rows.lastOrNull() ?: return
        val t = last.chosen ?: return
        val seen = rows.flatMap { r -> r.items.map { it.id } }.toSet()
        job = scope.launch {
            val items = next(t, seen)
            if (rows.lastOrNull() !== last) return@launch
            if (items.isEmpty()) exhausted = true else rows += ChainRow(ids++, "More like ${t.name}", items, items.first().id)
        }
    }

    /** Chooses [t] in [row]: every row below it is rebuilt from it (the old ones stay until the new one is in) */
    fun choose(row: ChainRow, t: Title) {
        if (row.selected == t.id) return
        row.selected = t.id
        job?.cancel()
        exhausted = false
        val i = rows.indexOf(row)
        val seen = rows.take(i + 1).flatMap { r -> r.items.map { it.id } }.toSet()
        job = scope.launch {
            val items = next(t, seen)
            val j = rows.indexOf(row)
            if (j < 0 || row.selected != t.id) return@launch
            while (rows.size > j + 1) rows.removeAt(rows.lastIndex)
            if (items.isEmpty()) exhausted = true else rows += ChainRow(ids++, "More like ${t.name}", items, items.first().id)
        }
    }

    LaunchedEffect(kind, genre) {
        loading = true
        job?.cancel()
        val found = Genius.titles(mood, kind, genre) { type, g -> (feed.popular(type, g) + feed.topRated(type, g)).map { it.title } }
        rows.clear()
        exhausted = false
        found.firstOrNull()?.let { rows += ChainRow(ids++, mood.name, found, it.id) }
        loading = false
        more()
    }

    val list = rememberLazyListState()
    // (near the bottom: the next row, and again each time one lands while the end is in view)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 2) more() }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to colour(mood.top).copy(alpha = 0.35f), 0.35f to Dx.Background))) {
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(top = statusBarTop() + 58.dp, bottom = bottomSpace + 30.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "head") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Genius Browse", color = Dx.Text, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChoicePill(Genius.kinds[kind], Genius.kinds, kind) { kind = it }
                        ChoicePill(genre ?: "All Genres", listOf("All Genres") + Genius.genres, if (genre == null) 0 else Genius.genres.indexOf(genre) + 1) {
                            genre = if (it == 0) null else Genius.genres[it - 1]
                        }
                    }
                    if (loading) BrowseSpinner()
                    else if (rows.isEmpty()) Text("Nothing matched, try another genre", color = Dx.Muted, modifier = Modifier.padding(top = 30.dp))
                }
            }
            if (!loading) items(rows, key = { it.id }) { row -> ChainRowView(row, layout, onChoose = { choose(row, it) }, onOpen = onOpen) }
        }
        BrowseBar(null, layout, onBack)
    }
}

/** A row of the chain: the chosen poster a little larger, its name and kind under the row */
@Composable
private fun ChainRowView(row: ChainRow, layout: AppLayout, onChoose: (Title) -> Unit, onOpen: (Title) -> Unit) {
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader(row.name, layout.gutter)
        LazyRow(
            contentPadding = PaddingValues(horizontal = layout.gutter, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(row.items, key = { it.id }) { t ->
                val on = t.id == row.selected
                val scale by animateFloatAsState(if (on) 1.08f else 1f, spring(dampingRatio = 0.8f, stiffness = 400f), label = "chosen")
                PosterCard(t, if (layout.compact) layout.poster else 160.dp, Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
                    if (on) onOpen(t) else onChoose(t)
                }
            }
        }
        val t = row.chosen
        Column(Modifier.padding(horizontal = layout.gutter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t?.name ?: " ", color = Dx.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(t?.let { typeName(it.type) }, t?.genres?.firstOrNull()).joinToString(" · ").ifEmpty { " " }, color = Dx.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
    }
}

/** A glass pill with a menu of choices, the chosen one ticked (iOS: the page's Menu pills) */
@Composable
private fun ChoicePill(label: String, options: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable { open = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, color = Dx.Text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Dx.Text, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(
                    text = { Text(o) },
                    leadingIcon = { if (i == chosen) Icon(Icons.Filled.Check, contentDescription = null) else Box(Modifier.size(24.dp)) },
                    onClick = { open = false; onChoose(i) },
                )
            }
        }
    }
}
