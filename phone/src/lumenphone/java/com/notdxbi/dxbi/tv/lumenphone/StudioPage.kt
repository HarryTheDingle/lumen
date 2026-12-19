package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title

/** A studio's page, from Search: its name, then rows of its popular, newest and best loved films and its series (the engine's, as on the TV and iOS) */
@Composable
fun StudioPage(stremio: Stremio, id: Int, name: String, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onOpen: (Title) -> Unit) {
    val watched by stremio.watchedIds.collectAsState()
    var rows by remember(id) { mutableStateOf<List<Pair<String, List<Title>>>?>(null) }
    LaunchedEffect(id) { rows = stremio.studio(id) }
    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        LazyColumn(
            contentPadding = PaddingValues(top = statusBarTop() + 56.dp, bottom = bottomSpace + 20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item(key = "name") { Text(name, color = Dx.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = layout.gutter)) }
            val list = rows
            when {
                list == null -> item(key = "wait") { BrowseSpinner() }
                list.isEmpty() -> item(key = "none") { BrowseEmpty("Nothing to show", "Couldn't find the films of $name right now.") }
                else -> list.forEach { (row, titles) ->
                    item(key = row) { BrowseShelf(row, titles.map { it.copy(watched = it.id in watched) }, layout, onOpen = onOpen) }
                }
            }
        }
        BrowseBar(null, layout, onBack)
    }
}
