package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/** A past race: a tap plays it over the page, a hold offers it from the start */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RaceCard(r: RaceReplay, width: Dp, busy: Boolean, /** Beside other series': which it is, over the race */ showsSeries: Boolean, onPlay: (fromStart: Boolean) -> Unit) {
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
            Text(if (showsSeries) r.seriesName else r.dayText, color = Dx.Muted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(if (showsSeries) r.name else r.title, color = Dx.Text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
