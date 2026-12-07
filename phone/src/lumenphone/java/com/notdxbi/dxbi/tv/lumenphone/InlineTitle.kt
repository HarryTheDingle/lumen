package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How much room an [InlineTitle] takes under the status bar: a page's first row starts below it */
val InlineTitleHeight = 44.dp

/**
 * A page's title as the iPhone's inline bar has it (.toolbarTitleDisplayMode(.inline)): small, bold and centred, staying
 * at the top. Nothing behind it while the page is at its top; once it's scrolled, what's under it fades out (iOS's
 * scroll edge effect). Drawn over the page, after it.
 */
@Composable
fun InlineTitle(title: String, list: LazyListState) {
    val scrolled by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 4 } }
    InlineTitle(title, scrolled)
}

@Composable
fun InlineTitle(title: String, scrolled: Boolean) {
    val fade by animateFloatAsState(if (scrolled) 1f else 0f, label = "edge")
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth()
                .graphicsLayer { alpha = fade }
                .background(Brush.verticalGradient(0f to Color.Black, 0.6f to Color.Black.copy(alpha = 0.82f), 1f to Color.Transparent)),
        ) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            Spacer(Modifier.height(InlineTitleHeight + 22.dp))
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            Box(Modifier.height(InlineTitleHeight), contentAlignment = Alignment.Center) {
                Text(title, color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
