package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title

/** A studio's page, from Search: its logo (or name), then rows of its popular, newest and best loved films, and its series */
@Composable
fun StudioPage(stremio: Stremio, nav: Nav, page: Page.Studio) {
    val watched by stremio.watchedIds.collectAsState()
    var rows by remember(page.id) { mutableStateOf<List<Pair<String, List<Title>>>?>(null) }
    LaunchedEffect(page.id) { rows = stremio.studio(page.id) }
    val first = remember { FocusRequester() }
    val shown = rows?.filter { it.second.isNotEmpty() }.orEmpty()
    LaunchedEffect(shown.isNotEmpty()) {
        if (shown.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        runCatching { first.requestFocus() }
    }
    PageWindow(onBack = { nav.back() }, home = first) {
        Box(Modifier.fillMaxSize().background(Dx.Background)) {
            PageColumn(
                contentPadding = PaddingValues(top = 48.dp, bottom = pageBottomPad()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "title") {
                    Column(Modifier.padding(start = Dx.Gutter, end = Dx.Gutter, top = 72.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        // (TMDB's logos are dark on clear as often as light: on a white card, so every one shows)
                        if (page.logo != null) Box(Modifier.background(Color.White, androidx.compose.foundation.shape.RoundedCornerShape(Dx.RCard)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                            Art(page.logo, Modifier.height(56.dp).width(220.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                        }
                        Text(page.name, fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                if (rows == null) item(key = "loading") { Text("Loading…", fontSize = 16.sp, color = Dx.Muted, modifier = Modifier.padding(horizontal = Dx.Gutter)) }
                else if (shown.isEmpty()) item(key = "empty") { Text("Nothing listed for ${page.name}.", fontSize = 16.sp, color = Dx.Muted, modifier = Modifier.padding(horizontal = Dx.Gutter)) }
                shown.forEachIndexed { i, (name, titles) ->
                    item(key = name) {
                        Shelf(name, if (i == 0) Modifier.focusRequester(first) else Modifier) {
                            items(titles, key = { it.id }) { t -> PreviewPosterCard(t.copy(watched = t.id in watched), onClick = { nav.open(t) }) }
                        }
                    }
                }
            }
        }
    }
}
