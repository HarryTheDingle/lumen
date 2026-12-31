package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.live.RaceReplay
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Art
import com.notdxbi.dxbi.tv.lumenphone.Dx
import com.notdxbi.dxbi.tv.lumenphone.ProgressLine
import kotlinx.coroutines.launch

/**
 * A series' past races, set out as a show's episodes are: the months (Formula 1: the weekends) as its seasons, and every race
 * in one row under them. Only races with a video are here; a tap plays it over the page, a hold offers it from the start.
 */
internal fun LazyListScope.raceReplays(page: String, races: List<RaceReplay>, looking: Boolean, opening: String?, layout: AppLayout, onPlay: (RaceReplay, fromStart: Boolean) -> Unit) {
    if (races.isEmpty() && !looking) return
    item(key = "replays:$page") {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (races.isEmpty()) "Looking for replays…" else "Replays", color = if (races.isEmpty()) Dx.Muted else Dx.Text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = layout.gutter))
            if (races.isNotEmpty()) RaceRow(races, opening, layout, onPlay)
        }
    }
}

@Composable
private fun RaceRow(races: List<RaceReplay>, opening: String?, layout: AppLayout, onPlay: (RaceReplay, Boolean) -> Unit) {
    val tabs = remember(races) { races.map { it.tab }.distinct() }
    val row = rememberLazyListState()
    val tabRow = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // (the tab follows the race at the front of the row, as it's swiped)
    val tab by remember(races) { derivedStateOf { races.getOrNull(row.firstVisibleItemIndex)?.tab ?: races.first().tab } }
    LaunchedEffect(tab) { tabs.indexOf(tab).let { i -> if (i >= 0 && tabRow.layoutInfo.visibleItemsInfo.none { it.index == i && it.offset >= 0 }) tabRow.animateScrollToItem(i) } }
    LazyRow(state = tabRow, contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tabs, key = { it }) { t -> LiveChip(t, t == tab, onClick = { scope.launch { row.animateScrollToItem(races.indexOfFirst { it.tab == t }.coerceAtLeast(0)) } }) }
    }
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(races, key = { it.key }) { r -> RaceCard(r, layout.episodeCard, busy = opening == r.key, onPlay = { fromStart -> onPlay(r, fromStart) }) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RaceCard(r: RaceReplay, width: Dp, busy: Boolean, onPlay: (fromStart: Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // (the photo; when it can't be had, the addon's own copy of it)
    var spare by remember(r.key) { mutableStateOf(false) }
    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.08f)).combinedClickable(onLongClick = { menu = true }) { onPlay(false) }) {
            Art(if (spare) r.spare else r.picture, Modifier.fillMaxSize(), onError = { if (r.spare != null) spare = true })
            if (r.watched) Icon(Icons.Filled.CheckCircle, contentDescription = "Watched", tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp))
            if (r.progress > 0f) ProgressLine(r.progress, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp))
            if (busy) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (r.progress > 0f) "Resume" else "Play") }, onClick = { menu = false; onPlay(false) })
                if (r.progress > 0f) DropdownMenuItem(text = { Text("Start from the beginning") }, onClick = { menu = false; onPlay(true) })
            }
        }
        Column {
            Text(r.dayText, color = Dx.Muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(r.title, color = Dx.Text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
