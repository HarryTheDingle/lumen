package com.notdxbi.dxbi.tv.lumen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.ComposeView
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.BackCover
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.delay

/**
 * What Back opens in the player before it closes, as Netflix does: the title's page over the paused picture. The same
 * glass buttons as the title page (Resume, Play from the beginning, More like this); More like this brings the page's
 * Related row up beneath. Back closes the row first, then leaves the player.
 */
class BackOverlay(
    private val title: Title,
    private val episode: String?,
    private val stremio: Stremio?,
    private val feed: DiscoverFeed?,
    private val onResume: () -> Unit,
    private val onStart: () -> Unit,
    private val onOpen: (Title) -> Unit,
) : BackCover {
    var view: ComposeView? = null
    private var shown by mutableStateOf(false)
    private var relatedOpen by mutableStateOf(false)
    private var position by mutableStateOf(0L)
    private var duration by mutableStateOf(0L)

    override val showing get() = shown

    override fun show(positionMs: Long, durationMs: Long) {
        position = positionMs
        duration = durationMs
        relatedOpen = false
        shown = true
        view?.requestFocus()
    }

    override fun hide() {
        shown = false
        relatedOpen = false
        view?.clearFocus()
    }

    override fun back(): Boolean {
        if (!relatedOpen) return false
        relatedOpen = false
        return true
    }

    @Composable
    fun Content() {
        val details = stremio?.details?.collectAsState()?.value?.takeIf { it.metaId == title.id }
        // (a title from Continue Watching doesn't carry its story or facts: what the page loaded for it fills them in)
        val more = details?.title
        val year = title.year ?: more?.year
        val genre = title.genres.firstOrNull() ?: more?.genres?.firstOrNull()
        val runtime = title.runtime ?: more?.runtime
        val story = title.description ?: more?.description
        val related by produceState<List<Title>>(emptyList(), title.id, shown) {
            if (!shown || value.isNotEmpty()) return@produceState
            val genres = title.genres.ifEmpty { details?.title?.genres.orEmpty() }
            value = runCatching {
                feed?.related(title.type, title.id, genres).orEmpty().ifEmpty { stremio?.related(title.type, title.id, genres).orEmpty() }
            }.getOrDefault(emptyList())
        }
        val playFocus = remember { FocusRequester() }
        val moreFocus = remember { FocusRequester() }
        val relatedFocus = remember { FocusRequester() }
        LaunchedEffect(shown) {
            if (!shown) return@LaunchedEffect
            delay(80)
            runCatching { playFocus.requestFocus() }
        }
        var wasOpen by remember { mutableStateOf(false) }
        LaunchedEffect(relatedOpen) {
            if (relatedOpen) {
                delay(160)
                runCatching { relatedFocus.requestFocus() }
            } else if (wasOpen && shown) runCatching { moreFocus.requestFocus() }
            wasOpen = relatedOpen
        }
        AnimatedVisibility(shown, enter = fadeIn(tween(Dx.Med, easing = Dx.Ease)), exit = fadeOut(tween(Dx.Fast))) {
            Box(Modifier.fillMaxSize()) {
                // (the picture stays: dimmed from the left, where the words are)
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.88f), 0.55f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black.copy(alpha = 0.5f))))
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    Column(Modifier.padding(start = Dx.Gutter).width(520.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TitleLogo(title, maxHeight = if (relatedOpen) 64.dp else 90.dp, maxWidth = 340.dp, textSize = 34.sp)
                        episode?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.85f), maxLines = 1) }
                        val meta = listOfNotNull(year, genre, runtimeText(runtime)).joinToString("  ·  ")
                        if (meta.isNotEmpty()) Text(meta, fontSize = 14.sp, color = Dx.Muted, maxLines = 1)
                        story?.let {
                            Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = 22.sp, maxLines = if (relatedOpen) 2 else 4, overflow = TextOverflow.Ellipsis)
                        }
                        val cast = details?.cast.orEmpty().take(3)
                        val directors = details?.directors.orEmpty().take(2)
                        if (!relatedOpen && (cast.isNotEmpty() || directors.isNotEmpty())) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (cast.isNotEmpty()) Text("Cast  ${cast.joinToString(", ")}", fontSize = 13.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (directors.isNotEmpty()) Text("Director  ${directors.joinToString(", ")}", fontSize = 13.sp, color = Dx.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (duration > 0 && position > 0) {
                            val left = ((duration - position) / 60_000L).coerceAtLeast(0)
                            val leftText = if (left >= 60) "${left / 60}h ${left % 60}m left" else "${left}m left"
                            Text("${(position * 100 / duration).coerceIn(0, 100)}% watched  ·  $leftText", fontSize = 13.sp, color = Dx.Faint, maxLines = 1)
                        }
                        Spacer(Modifier.height(4.dp))
                        // (the title page's own buttons: the one the remote is on opens out into a pill with its name)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            PlayButton("Resume", onResume, Modifier.focusRequester(playFocus), icon = Icons.Filled.PlayArrow, expands = true)
                            RoundButton(Icons.Filled.Replay, "Play from beginning", onStart, expands = true)
                            RoundButton(Icons.Filled.Apps, "More like this", { if (related.isNotEmpty()) relatedOpen = true }, Modifier.focusRequester(moreFocus), expands = true)
                        }
                    }
                    AnimatedVisibility(
                        relatedOpen && related.isNotEmpty(),
                        enter = expandVertically(spring(dampingRatio = 1f, stiffness = 260f)) + fadeIn(tween(Dx.Med)),
                        exit = shrinkVertically(spring(dampingRatio = 1f, stiffness = 400f)) + fadeOut(tween(Dx.Fast)),
                    ) {
                        Shelf("Related", Modifier.padding(top = 24.dp), centre = false, entry = relatedFocus) {
                            items(related, key = { it.id }) { t -> PreviewPosterCard(t, onClick = { onOpen(t) }) }
                        }
                    }
                }
            }
        }
    }
}
