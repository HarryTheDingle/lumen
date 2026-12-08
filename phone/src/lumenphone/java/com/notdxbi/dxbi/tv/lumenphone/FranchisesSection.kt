package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.Franchise
import com.notdxbi.dxbi.tv.phone.Franchises
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title

/**
 * Discover's Franchises (iOS: FranchisesSection): a row of wide cards, a still from each franchise darkened to the
 * foot with its name and how far through it this profile is, then Complete the Collection: the next film of each
 * franchise that's been started. The list and its order are shared with the TV (phone/Franchises.kt).
 */
@Composable
fun FranchisesSection(stremio: Stremio, layout: AppLayout, onFranchise: (Franchise) -> Unit, onOpen: (Title) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val watched by stremio.watchedIds.collectAsState()
    val library by stremio.library.collectAsState()
    val going by stremio.continueWatching.collectAsState()
    // (this profile's franchises first: put in order as Discover opens, not as marks change under a finger)
    val list = remember { Franchises.ordered(Franchises.all(context), watched + library.map { it.id } + going.map { it.title.id }) }
    val next = remember(watched) { Franchises.next(list, watched) }
    if (list.isEmpty()) return
    val width = if (layout.compact) 232.dp else 300.dp
    Column(modifier, verticalArrangement = Arrangement.spacedBy(30.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BrowseHeader("Franchises", layout.gutter)
            LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(list, key = { it.id }) { f -> FranchiseCard(f, Franchises.note(f, watched), width) { onFranchise(f) } }
            }
        }
        if (next.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BrowseHeader("Complete the Collection", layout.gutter)
            LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(if (layout.compact) 12.dp else 14.dp)) {
                items(next, key = { it.second.id }) { (f, t) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PosterCard(t, layout.poster, onClick = { onOpen(t) })
                        Text(f.name, color = Dx.Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(layout.poster))
                    }
                }
            }
        }
    }
}

@Composable
private fun FranchiseCard(f: Franchise, note: String?, width: Dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(width, width * 9 / 16).clip(shape).background(Dx.Raised)
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape).clickable(onClick = onClick),
    ) {
        Art(f.picture, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.82f))))
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1) }
        }
    }
}

/**
 * A franchise (iOS: FranchiseView): its still across the top fading into the page with its name and how many of its
 * films are watched, then every film in the order they came out, then the series that go with them.
 */
@Composable
fun FranchisePage(stremio: Stremio, id: String, name: String, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onOpen: (Title) -> Unit) {
    val context = LocalContext.current
    val franchise = remember(id) { Franchises.find(context, id) }
    val watched by stremio.watchedIds.collectAsState()
    val films = remember(franchise, watched) { franchise?.films.orEmpty().map { it.title("movie").copy(watched = it.id in watched) } }
    val series = remember(franchise) { franchise?.series.orEmpty().map { it.title("series") } }
    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        BrowseGrid(
            films, layout, bottomSpace,
            header = {
                item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                    // (the picture runs to the page's edges: out past the grid's own margins)
                    val height = if (layout.compact) 280.dp else 420.dp
                    Box(Modifier.fillMaxWidth().height(height)) {
                        Box(Modifier.layoutBleed(layout.gutter - 4.dp).fillMaxSize()) {
                            franchise?.let { Art(it.bigPicture, Modifier.fillMaxSize()) }
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.3f to Color.Transparent, 0.78f to Color.Black.copy(alpha = 0.7f), 1f to Dx.Background)))
                        }
                        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 4.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(name, color = Color.White, fontSize = if (layout.compact) 34.sp else 44.sp, lineHeight = if (layout.compact) 40.sp else 50.sp, fontWeight = FontWeight.Bold)
                            franchise?.let { Franchises.facts(it, watched) }?.let { Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp) }
                        }
                    }
                }
                if (films.isEmpty() && series.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                    BrowseEmpty("Nothing to show", "Couldn't find the films of $name right now.")
                }
            },
            footer = {
                if (series.isNotEmpty()) item(key = "series", span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.layoutBleed(layout.gutter - 4.dp).padding(top = 18.dp)) { BrowseShelf("Series", series, layout, onOpen = onOpen) }
                }
            },
            onOpen = onOpen,
        )
        BrowseBar(null, layout, onBack)
    }
}

/** Out past the grid's side margins by [by] each side, for a picture or a row that runs edge to edge */
private fun Modifier.layoutBleed(by: Dp): Modifier = layout { m, c ->
    val extra = by.roundToPx() * 2
    val p = m.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
    layout(c.maxWidth, p.height) { p.place(-by.roundToPx(), 0) }
}
