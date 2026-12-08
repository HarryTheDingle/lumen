package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Franchise
import com.notdxbi.dxbi.tv.phone.Franchises
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title

/**
 * Discover's Franchises, as on the iPad: a row of wide cards (the list and its order are shared with the phones:
 * phone/Franchises.kt), each opening its page: its films in the order they came out, then its series. Under the row,
 * Complete the Collection: the next film of each franchise that's been started.
 */
private fun note(f: Franchise, watched: Set<String>) = Franchises.note(f, watched)

/** Discover's Franchises row: a still from each franchise, darkened to the foot, with its name and how far through it they are */
internal fun androidx.compose.foundation.lazy.LazyListScope.franchisesItem(stremio: Stremio, nav: Nav, modifier: Modifier = Modifier) {
    item(key = "franchises") {
        val context = LocalContext.current
        val watched by stremio.watchedIds.collectAsState()
        val library by stremio.library.collectAsState()
        // (this profile's franchises first: put in order once as Discover opens, not as marks change under the remote)
        val list = remember { Franchises.ordered(Franchises.all(context), watched + library.map { it.id }) }
        val next = remember(watched) { Franchises.next(list, watched) }
        if (list.isNotEmpty()) Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // (wide gaps, as Continue Watching: these cards are wide and grow when chosen, so they'd touch)
            Shelf("Franchises", spacing = 40.dp) {
                items(list, key = { it.id }) { f -> FranchiseCard(f, note(f, watched)) { nav.push(Page.Franchise(f.id, f.name)) } }
            }
            if (next.isNotEmpty()) Shelf("Complete the Collection") {
                items(next, key = { it.second.id }) { (f, t) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PreviewPosterCard(t, onClick = { nav.open(t) })
                        Text(f.name, fontSize = 13.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(Dx.Poster))
                    }
                }
            }
        }
    }
}

@Composable
private fun FranchiseCard(f: Franchise, note: String?, onClick: () -> Unit) {
    val width = 270.dp
    FocusCard(onClick = onClick, corner = 16.dp, modifier = Modifier.size(width, width * 0.64f)) {
        Box(Modifier.fillMaxSize()) {
            Art(f.picture, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
            Column(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(f.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                note?.let { Text(it, fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1) }
            }
        }
    }
}

/** A franchise's page: its films in the order they came out, then its series, as rows of posters */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun FranchisePage(stremio: Stremio, nav: Nav, id: String, name: String) {
    val context = LocalContext.current
    val franchise = remember(id) { Franchises.find(context, id) }
    // (every film this profile has marked or finished, in the Library or not: the Library only knew the ones saved there)
    val watched by stremio.watchedIds.collectAsState()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { first.requestFocus() }
    }
    PageWindow(onBack = { nav.back() }, home = first) {
        Box(Modifier.fillMaxSize().background(Dx.Background)) {
            if (franchise != null) Art(franchise.picture, Modifier.fillMaxSize().background(Color.Black))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.38f to Dx.Background.copy(alpha = 0.94f), 0.5f to Dx.Background)))
            PageColumn(
                contentPadding = PaddingValues(top = 48.dp, bottom = pageBottomPad()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                    item(key = "title") {
                        // (room above: the name sits well down, clear of the page's tag in the corner, over the franchise's picture)
                        Column(Modifier.padding(start = Dx.Gutter, end = Dx.Gutter, top = 168.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            franchise?.let { note(it, watched) }?.let { Text(it, fontSize = 18.sp, color = Color.White.copy(alpha = 0.75f)) }
                        }
                    }
                    if (franchise == null || (franchise.films.isEmpty() && franchise.series.isEmpty())) {
                        item(key = "empty") { Text("Nothing listed yet.", fontSize = 16.sp, color = Dx.Muted, modifier = Modifier.padding(horizontal = Dx.Gutter)) }
                    }
                    if (franchise != null && franchise.films.isNotEmpty()) {
                        item(key = "films") {
                            Shelf("Films", Modifier.focusRequester(first)) {
                                items(franchise.films, key = { it.id }) { f -> PreviewPosterCard(f.title("movie").copy(watched = f.id in watched), onClick = { nav.open(f.title("movie")) }) }
                            }
                        }
                    }
                    if (franchise != null && franchise.series.isNotEmpty()) {
                        item(key = "series") {
                            Shelf("Series", if (franchise.films.isEmpty()) Modifier.focusRequester(first) else Modifier) {
                                items(franchise.series, key = { it.id }) { f -> PreviewPosterCard(f.title("series"), onClick = { nav.open(f.title("series")) }) }
                            }
                        }
                    }
            }
        }
    }
}
