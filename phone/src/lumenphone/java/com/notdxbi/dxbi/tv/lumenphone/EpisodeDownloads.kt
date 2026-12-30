package com.notdxbi.dxbi.tv.lumenphone

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.Downloads
import com.notdxbi.dxbi.tv.Phone
import com.notdxbi.dxbi.tv.phone.Details
import com.notdxbi.dxbi.tv.phone.StreamChoices
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Video
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Whether an episode can be downloaded: not one still to come (by its date too: the list doesn't always say) */
fun released(v: Video): Boolean =
    !v.upcoming && v.released?.take(10).orEmpty().let { it.isEmpty() || it <= com.notdxbi.dxbi.tv.phone.Dates.formatLocalDay() }

private val SIZE_NAMES = listOf("Small", "Medium", "High")

/** The file for a size: that one, else the next one up (two sizes on one file are listed once, under the bigger), else down */
fun pickSize(sizes: List<DownloadSize>, name: String): DownloadSize? {
    val at = SIZE_NAMES.indexOf(name)
    val order = SIZE_NAMES.drop(at.coerceAtLeast(0)) + SIZE_NAMES.take(at.coerceAtLeast(0)).reversed()
    return order.firstNotNullOfOrNull { n -> sizes.firstOrNull { it.name == n } }
}

/**
 * Several episodes downloaded one after another (iOS: Stremio.downloadEpisodes): each is opened, its streams found,
 * and the file of the chosen size handed to Downloads before the next is opened. More can be added while it runs.
 * Stops if another title is opened, rather than taking that page's place.
 */
object EpisodeQueue {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var series = ""
    private val pending = ArrayDeque<Pair<String, String>>()
    private val _waiting = MutableStateFlow<Set<String>>(emptySet())

    /** The episodes (video ids) still to be handed to Downloads */
    val waiting: StateFlow<Set<String>> = _waiting

    fun start(context: Context, stremio: Stremio, type: String, metaId: String, ids: List<String>, size: String, minutes: Int) {
        val app = context.applicationContext
        if (job?.isActive == true && series != metaId) { job?.cancel(); pending.clear() }
        series = metaId
        ids.filter { id -> pending.none { it.first == id } && id !in _waiting.value }.forEach { pending.add(it to size) }
        _waiting.value = _waiting.value + ids
        if (job?.isActive == true) return
        job = scope.launch {
            var missed = 0
            while (pending.isNotEmpty()) {
                val (id, wanted) = pending.removeFirst()
                if (stremio.details.value?.metaId != metaId) {
                    Toast.makeText(app, "Stopped downloading episodes: another title was opened", Toast.LENGTH_LONG).show()
                    pending.clear()
                    break
                }
                // (the addons answer over a few seconds: once they've all answered, or a while has gone and
                // there's something to download)
                var found: List<DownloadSize> = emptyList()
                val began = System.currentTimeMillis()
                var opened = 0L
                while (System.currentTimeMillis() - began < 15_000) {
                    val now = System.currentTimeMillis()
                    if (stremio.details.value?.metaId != metaId) break
                    if (stremio.details.value?.videoId != id && now - opened > 3_000) { stremio.open(type, metaId, id); opened = now }
                    delay(500)
                    val c = runCatching { stremio.streams() }.getOrNull()?.takeIf { it.videoId == id } ?: continue
                    found = downloadSizes(c.items, minutes)
                    if (c.settled || (System.currentTimeMillis() - began > 6_000 && found.isNotEmpty())) break
                }
                val pick = pickSize(found, wanted)
                if (pick != null) {
                    stremio.play(pick.option, Phone.Target.Download)
                    // (handed over before the next episode's streams take this one's place)
                    repeat(40) { if (Phone.nextTarget == Phone.Target.Download) delay(250) }
                    if (Phone.nextTarget == Phone.Target.Download) Phone.nextTarget = Phone.Target.Player
                    // (saved a moment later, subtitles first: the card shows waiting until then)
                    delay(1500)
                } else {
                    missed++
                }
                _waiting.value = _waiting.value - id
            }
            if (missed > 0) Toast.makeText(app, if (missed == 1) "1 episode has no file to download yet" else "$missed episodes have no file to download yet", Toast.LENGTH_LONG).show()
            _waiting.value = emptySet()
        }
    }
}

/**
 * A series' Download (iOS: EpisodeDownloadSheet): tick episodes (any in a season, or all of it), choose Small, Medium
 * or High, and they download one after another. With one ticked its streams are read, so its real size shows and
 * Choose a File… lists them all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeDownloadSheet(
    d: Details,
    heading: String,
    startSelected: Set<String>,
    startSeason: Int?,
    /** The episodes already saved, saving or waiting to */
    taken: Set<String>,
    /** The streams of the episode open on the page */
    current: StreamChoices?,
    minutes: Int,
    seasonLabel: (Int?) -> String,
    onPreview: (String) -> Unit,
    onChooseFile: () -> Unit,
    onDownload: (ids: List<String>, size: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("downloads", Context.MODE_PRIVATE) }
    var size by remember { mutableStateOf(prefs.getString("episodeSize", "Medium") ?: "Medium") }
    var selected by remember { mutableStateOf(startSelected - taken) }
    var season by remember { mutableStateOf(startSeason ?: d.seasons.firstOrNull()) }
    var seasons by remember { mutableStateOf(false) }
    val wifiOnly by Downloads.wifiOnly.collectAsState()

    val episodes = d.videos.filter { it.season == season && released(it) }
    val free = episodes.filter { it.id !in taken }.map { it.id }
    val single = selected.singleOrNull()
    val sizes = if (single != null && current?.videoId == single) downloadSizes(current.items, minutes) else emptyList()
    val pick = pickSize(sizes, size)
    LaunchedEffect(single) { if (single != null && current?.videoId != single) onPreview(single) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color(0xFF111111)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Download", style = MaterialTheme.typography.titleLarge, color = Dx.Text)
                    Text(heading, color = Dx.Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (d.seasons.size > 1) Box {
                    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { seasons = true }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(seasonLabel(season), color = Dx.Text, style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Dx.Muted)
                    }
                    DropdownMenu(expanded = seasons, onDismissRequest = { seasons = false }) {
                        d.seasons.forEach { s -> DropdownMenuItem(text = { Text(seasonLabel(s)) }, onClick = { seasons = false; season = s }) }
                    }
                }
            }
            if (onMobileData(context) && !wifiOnly) Text("You're on mobile data. Wi-Fi is better for a download this size.", color = Dx.Muted, style = MaterialTheme.typography.bodySmall)

            Row(Modifier.fillMaxWidth().clip(CircleShape).background(Dx.Raised).padding(4.dp)) {
                SIZE_NAMES.forEach { name ->
                    Box(
                        Modifier.weight(1f).clip(CircleShape).background(if (size == name) Color.White else Color.Transparent)
                            .clickable { size = name; prefs.edit().putString("episodeSize", name).apply() }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(name, color = if (size == name) Color.Black else Dx.Text, fontWeight = FontWeight.SemiBold) }
                }
            }
            Text(
                when {
                    pick != null -> listOfNotNull(pick.option.quality, pick.sizeText, pick.option.provider.takeIf { it.isNotBlank() }).joinToString(" · ")
                    single != null && (current?.videoId != single || !current.settled) -> "Finding files…"
                    single != null -> "No size is known for this one. Choose a file instead."
                    selected.size > 1 -> "Each episode gets the file nearest this size."
                    else -> "Tick the episodes to download."
                },
                color = Dx.Muted, style = MaterialTheme.typography.bodySmall,
            )
            if (single != null) Text("Choose a File…", color = Dx.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onChooseFile).padding(vertical = 4.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Episodes", color = Dx.Muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                val all = free.isNotEmpty() && selected.containsAll(free)
                if (free.isNotEmpty()) Text(
                    if (all) "Select None" else "Select All", color = Dx.Text, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { selected = if (all) selected - free.toSet() else selected + free }.padding(6.dp),
                )
            }
            val height = (LocalConfiguration.current.screenHeightDp * 0.42f).dp
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = height).clip(RoundedCornerShape(16.dp)).background(Dx.Raised)) {
                items(episodes, key = { it.id }) { v ->
                    val has = v.id in taken
                    val on = v.id in selected
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !has) { selected = if (on) selected - v.id else selected + v.id }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (on || has) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, contentDescription = if (on) "Ticked" else null, tint = if (on) Color.White else Dx.Faint, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("E${v.episode ?: 0} · ${v.title.ifEmpty { "Episode ${v.episode ?: 0}" }}", color = if (has) Dx.Muted else Dx.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val note = if (has) "In Downloads" else if (v.watched) "Watched" else null
                            if (note != null) Text(note, color = Dx.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Button(
                onClick = { onDownload(d.videos.map { it.id }.filter { it in selected }, size) },
                enabled = selected.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black, disabledContainerColor = Dx.Raised, disabledContentColor = Dx.Muted),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when (selected.size) { 0 -> "Choose Episodes"; 1 -> "Download Episode"; else -> "Download ${selected.size} Episodes" },
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }
    }
}
