package com.notdxbi.dxbi.tv.lumen.live

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.live.RaceReplay
import com.notdxbi.dxbi.tv.lumen.Art
import com.notdxbi.dxbi.tv.lumen.Dx
import com.notdxbi.dxbi.tv.lumen.FocusCard
import com.notdxbi.dxbi.tv.lumen.LocalGlide
import com.notdxbi.dxbi.tv.lumen.Pill
import com.notdxbi.dxbi.tv.lumen.ProgressLine
import com.notdxbi.dxbi.tv.lumen.centredWhenFocused
import com.notdxbi.dxbi.tv.lumen.glideGroup
import com.notdxbi.dxbi.tv.lumen.keepsSideways
import com.notdxbi.dxbi.tv.lumen.rememberGlide
import com.notdxbi.dxbi.tv.lumen.rememberRowEndPadding
import com.notdxbi.dxbi.tv.lumen.rememberRowScrolling
import com.notdxbi.dxbi.tv.lumen.rememberShelfState
import kotlinx.coroutines.launch

private val GAP = 44.dp

/**
 * A series' past races, set out as a show's episodes are: the months (Formula 1: the weekends) along the top as its seasons,
 * and every race in one row under them. Only races with a video are here; OK plays it over the page, held it starts again.
 */
internal fun LazyListScope.raceReplays(page: String, races: List<RaceReplay>, looking: Boolean, opening: String?, seen: MutableSet<String>, onPlay: (RaceReplay, fromStart: Boolean) -> Unit) {
    if (races.isEmpty() && !looking) return
    item(key = "replays:$page") {
        Column(Modifier.fillMaxWidth().loadIn(seen, "replays:$page").centredWhenFocused()) {
            SectionName(if (races.isEmpty()) "Looking for replays…" else "Replays")
            if (races.isNotEmpty()) RaceRow(races, opening, onPlay)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RaceRow(races: List<RaceReplay>, opening: String?, onPlay: (RaceReplay, Boolean) -> Unit) {
    val tabs = remember(races) { races.map { it.tab }.distinct() }
    var chosen by remember { mutableStateOf<String?>(null) }
    val tab = chosen?.takeIf { it in tabs } ?: tabs.first()
    val row = rememberShelfState()
    val tabRow = rememberShelfState()
    val scope = rememberCoroutineScope()
    val tabEntry = remember { FocusRequester() }
    // A tab chosen: Down goes to its first race, not back to the one the remote was last on
    var aim by remember { mutableStateOf<String?>(null) }
    val aimed = remember { FocusRequester() }
    fun open(t: String) {
        chosen = t
        val i = races.indexOfFirst { it.tab == t }.coerceAtLeast(0)
        aim = races[i].key
        scope.launch { row.scrollToItem(i) }
    }
    val end = rememberRowEndPadding(row, Dx.Gutter, GAP)
    val glide = rememberGlide()
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowScrolling(Dx.Gutter, 4.dp), LocalGlide provides glide) {
        LazyRow(
            state = tabRow,
            modifier = Modifier.glideGroup(glide).keepsSideways(left = true).onPreviewKeyEvent {
                if (it.key != Key.DirectionDown || aim == null) return@onPreviewKeyEvent false
                if (it.type == KeyEventType.KeyDown) runCatching { aimed.requestFocus() }.isSuccess else true
            },
            contentPadding = PaddingValues(horizontal = Dx.Gutter), horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(tabs, key = { it }) { t -> Pill(t, selected = t == tab, onClick = { open(t) }, modifier = if (t == tab) Modifier.focusRequester(tabEntry) else Modifier) }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberRowScrolling(Dx.Gutter, GAP)) {
        LazyRow(
            state = row,
            modifier = Modifier.keepsSideways(left = true)
                // (up to the tabs: the one this race is under, not whichever is nearest across; it may be off the screen)
                .onPreviewKeyEvent {
                    if (it.key != Key.DirectionUp) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) scope.launch {
                        val i = tabs.indexOf(tab)
                        if (tabRow.layoutInfo.visibleItemsInfo.none { v -> v.index == i }) { tabRow.scrollToItem(i); androidx.compose.runtime.withFrameNanos { } }
                        runCatching { tabEntry.requestFocus() }
                    }
                    true
                }
                .then(if (aim != null) Modifier else Modifier.focusRestorer()),
            contentPadding = PaddingValues(start = Dx.Gutter, end = end, top = 18.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(GAP),
        ) {
            items(races, key = { it.key }) { r ->
                RaceCard(
                    r, busy = opening == r.key, onClick = { onPlay(r, false) }, onLongClick = { onPlay(r, true) },
                    modifier = (if (r.key == aim) Modifier.focusRequester(aimed) else Modifier).onFocusChanged {
                        if (!it.hasFocus) return@onFocusChanged
                        if (r.key == aim) aim = null
                        chosen = r.tab
                    },
                )
            }
        }
    }
}

@Composable
private fun RaceCard(r: RaceReplay, busy: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(false) }
    val box = animateFloatAsState(if (on) 1f else 0f, tween(if (on) 300 else 420), label = "race-box")
    // (the photo; when it can't be had, the addon's own copy of it)
    var spare by remember(r.key) { mutableStateOf(false) }
    Column(Modifier.width(250.dp).onFocusChanged { on = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FocusCard(onClick = onClick, onLongClick = onLongClick, modifier = modifier.width(250.dp).height(141.dp)) {
            Box(Modifier.fillMaxSize().background(Dx.Raised)) {
                Art(if (spare) r.spare else r.picture, Modifier.fillMaxSize(), onError = { if (r.spare != null) spare = true })
                if (r.watched) Icon(
                    Icons.Filled.CheckCircle, contentDescription = "Watched", tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).background(Color.Black, CircleShape),
                )
                if (r.progress > 0f) {
                    Box(Modifier.fillMaxSize().drawWithContent { drawRect(Brush.verticalGradient(0.7f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))) })
                    ProgressLine(r.progress, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp))
                }
                if (busy) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Turning() }
            }
        }
        Column(
            Modifier.fillMaxWidth()
                .drawBehind { val a = box.value; if (a > 0f) drawRoundRect(Color.White.copy(alpha = 0.1f * a), cornerRadius = CornerRadius(Dx.RCard.toPx())) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(r.dayText.ifEmpty { " " }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Dx.Muted, maxLines = 1)
            Text(r.title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Finding its video: a ring going round, drawn without laying anything out again */
@Composable
private fun Turning() {
    val turn = rememberInfiniteTransition(label = "turning").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "turn")
    Canvas(Modifier.size(30.dp)) {
        drawArc(Color.White, turn.value, 270f, useCenter = false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}
