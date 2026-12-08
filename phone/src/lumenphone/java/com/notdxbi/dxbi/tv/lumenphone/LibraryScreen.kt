package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title

/**
 * What's saved to their Stremio library, synced with their other devices (iOS: LibraryView): all of it, or just
 * movies or TV shows, newest watched first, as a grid that goes on loading as they scroll. A white tick marks
 * what's watched. The grid fits the room, so the opened Fold shows more across rather than a stretched phone.
 */
@Composable
fun LibraryScreen(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onCalendar: () -> Unit, onOpen: (Title) -> Unit) {
    val library by stremio.library.collectAsState()
    // (null: all of it)
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var downloads by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(type) { stremio.loadLibrary(type) }

    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        BrowseGrid(
            library, layout, bottomSpace,
            top = statusBarTop(),
            header = {
                item(key = "title", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth()) {
                        // (iOS's Library has Calendar and Downloads at the top right, over its large title)
                        Row(Modifier.fillMaxWidth().height(InlineTitleHeight), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable(onClick = onCalendar),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.CalendarMonth, contentDescription = "Calendar", tint = Dx.Text, modifier = Modifier.size(22.dp)) }
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable { downloads = true },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.ArrowCircleDown, contentDescription = "Downloads", tint = Dx.Text, modifier = Modifier.size(24.dp)) }
                        }
                        Text("Library", modifier = Modifier.padding(horizontal = 4.dp), color = Dx.Text, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                    }
                }
                item(key = "type", span = { GridItemSpan(maxLineSpan) }) {
                    BrowseSegments(
                        listOf("All" to null, "Movies" to "movie", "TV Shows" to "series"), type,
                        Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    ) { type = it }
                }
                if (library.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    BrowseEmpty("Your Library Is Empty", "Tap + on a title to keep it here.")
                }
            },
            onEnd = { stremio.libraryMore() },
            onOpen = onOpen,
        )
        // Downloads over the Library, closed by Back
        if (downloads) {
            BackHandler { downloads = false }
            DownloadsPage(layout, bottomSpace, onBack = { downloads = false })
        }
    }
}
