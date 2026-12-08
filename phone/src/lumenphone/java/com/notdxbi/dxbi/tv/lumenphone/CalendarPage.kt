package com.notdxbi.dxbi.tv.lumenphone

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.Dates
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.util.Calendar

/**
 * The Calendar (iOS: CalendarView, opened from the Library's calendar button): a month of days, each marked with the
 * poster of what comes out on it, and the chosen day's list underneath. What comes out: new episodes of the Library's
 * shows (Cinemeta's episode dates) and the Library's films out on digital (the dvdsreleasedates.com months Discover
 * reads). "Everything" adds the popular shows' episodes and every film out on digital. Last month to two months ahead.
 */
private data class CalEntry(val day: Long, val title: Title, val line: String, val mine: Boolean)

@Composable
fun CalendarPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit, onOpen: (Title) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lumen", Context.MODE_PRIVATE) }
    val feed = remember { discoverFeed(context) }
    val stored by stremio.library.collectAsState()
    val marks by stremio.listMarks.collectAsState()
    // (what was just taken out of the Library on a title page counts at once, before the list catches up)
    val library = remember(stored, marks) { stored.filter { marks[it.id] != false } }
    LaunchedEffect(Unit) { stremio.loadLibrary(null) }

    var everything by remember { mutableStateOf(prefs.getBoolean("calendar.everything", false)) }
    // the month shown: 0 this one, -1 last month, up to 2 ahead
    var shift by rememberSaveable { mutableIntStateOf(0) }
    val today = remember { startOfDay(System.currentTimeMillis()) }
    var chosen by rememberSaveable { mutableLongStateOf(today) }
    var entries by remember { mutableStateOf<List<CalEntry>?>(null) }

    // (the Library arrives a page at a time: a short wait lets its pages settle before the lookups start, and what's
    // shown stays up while a change to the Library is looked up; switching My Library / Everything starts afresh)
    val ids = remember(library) { library.map { it.id }.distinct().sorted().joinToString(",") }
    var shownFor by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(ids, everything) {
        if (shownFor != everything) entries = null
        delay(400)
        entries = gather(feed, library, everything)
        shownFor = everything
    }
    val byDay = remember(entries) {
        (entries ?: emptyList()).groupBy { it.day }
            .mapValues { (_, l) -> l.sortedWith(compareBy<CalEntry> { if (it.mine) 0 else 1 }.thenBy { it.title.name }) }
    }
    val month = remember(shift) {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, shift)
        }
    }

    Column(Modifier.fillMaxSize().background(Dx.Background)) {
        BrowseBar("Calendar", layout, onBack)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.fillMaxSize().then(if (layout.compact) Modifier else Modifier.widthIn(max = 720.dp)),
                contentPadding = PaddingValues(start = layout.gutter, end = layout.gutter, top = 6.dp, bottom = 30.dp + bottomSpace),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "show") {
                    BrowseSegments(listOf("My Library" to false, "Everything" to true), everything) {
                        everything = it
                        prefs.edit().putBoolean("calendar.everything", it).apply()
                    }
                }
                item(key = "month") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Dates.formatMonthYear(month.time), color = Dx.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        MonthButton(Icons.Filled.ChevronLeft, "Last month", enabled = shift > -1) { shift -= 1 }
                        Spacer(Modifier.size(10.dp))
                        MonthButton(Icons.Filled.ChevronRight, "Next month", enabled = shift < 2) { shift += 1 }
                    }
                }
                item(key = "grid") { MonthGrid(month, today, chosen, byDay) { chosen = it } }
                item(key = "heading") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(dayHeading(chosen, today), color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        val items = byDay[chosen].orEmpty()
                        if (entries == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(color = Dx.Muted, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Text("Looking up dates…", color = Dx.Muted, fontSize = 15.sp)
                        } else if (items.isEmpty()) Text("Nothing out on this day.", color = Dx.Muted, fontSize = 15.sp)
                    }
                }
                items(byDay[chosen].orEmpty(), key = { it.title.id + it.line + it.day }) { e -> DayRow(e) { onOpen(e.title) } }
            }
        }
    }
}

@Composable
private fun MonthButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = if (enabled) 0.14f else 0.06f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = if (enabled) Dx.Text else Dx.Muted.copy(alpha = 0.5f), modifier = Modifier.size(24.dp)) }
}

/** The month as weeks from Monday: each day its number (today's in a white circle) and the first poster with how many more */
@Composable
private fun MonthGrid(month: Calendar, today: Long, chosen: Long, byDay: Map<Long, List<CalEntry>>, onChoose: (Long) -> Unit) {
    val count = month.getActualMaximum(Calendar.DAY_OF_MONTH)
    // (Monday first: Calendar's Sunday is 1)
    val lead = (month.get(Calendar.DAY_OF_WEEK) + 5) % 7
    val cells = lead + count
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(it, color = Dx.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        for (week in 0 until (cells + 6) / 7) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (d in 0 until 7) {
                val i = week * 7 + d
                if (i < lead || i >= cells) Spacer(Modifier.weight(1f).height(62.dp))
                else {
                    val day = (month.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i - lead) }.timeInMillis
                    DayCell(i - lead + 1, day, today, day == chosen, byDay[day].orEmpty(), Modifier.weight(1f)) { onChoose(day) }
                }
            }
        }
    }
}

@Composable
private fun DayCell(n: Int, day: Long, today: Long, on: Boolean, items: List<CalEntry>, modifier: Modifier, onClick: () -> Unit) {
    val isToday = day == today
    val shape = RoundedCornerShape(10.dp)
    val ring by animateColorAsState(Color.White.copy(alpha = if (on) 0.8f else 0f), label = "ring")
    Column(
        modifier.height(62.dp).clip(shape)
            .background(Color.White.copy(alpha = if (on) 0.2f else if (items.isEmpty()) 0.03f else 0.07f))
            .border(1.5.dp, ring, shape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = Dates.formatWeekdayDayMonth(day) + if (items.isEmpty()) "" else ", ${items.size} out" }
            .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (isToday) Color.White else Color.Transparent), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (isToday) Color.Black else if (day < today) Dx.Muted else Dx.Text)
        }
        items.firstOrNull()?.let { first ->
            Box {
                Art(first.title.art, Modifier.size(22.dp, 33.dp).clip(RoundedCornerShape(4.dp)))
                if (items.size > 1) Text(
                    "${items.size}", fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-4).dp).background(Color.White, CircleShape).padding(horizontal = 3.dp),
                )
            }
        }
    }
}

/** One thing out on the chosen day: its poster, name and what it is; a long press has the title's menu */
@Composable
private fun DayRow(e: CalEntry, onClick: () -> Unit) {
    val actions = LocalTitleActions.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.05f))
                .combinedClickable(onLongClick = if (actions != null) ({ menu = true }) else null, onClick = onClick)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Art(e.title.art, Modifier.size(40.dp, 60.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(e.title.name, color = Dx.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(e.line + if (e.mine) " · In your Library" else "", color = Dx.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = Dx.Muted, modifier = Modifier.size(20.dp))
        }
        if (actions != null) TitleMenu(e.title, false, menu, actions) { menu = false }
    }
}

/** The episodes and the films, each on its day; [everything]: the popular shows and every film too */
private suspend fun gather(feed: DiscoverFeed, library: List<Title>, everything: Boolean): List<CalEntry> = coroutineScope {
    val mine = library.map { it.id }.toSet()
    val months = (-1..2).map { d -> Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, d) } }
    val libraryShows = async {
        library.filter { it.type == "series" && it.id.startsWith("tt") }.distinctBy { it.id }
            .map { s -> async { s to runCatching { feed.episodes(s.id) }.getOrDefault(emptyList()) } }.awaitAll()
    }
    val releases = months.map { c -> async { runCatching { feed.digital(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1) }.getOrDefault(emptyList()) } }
    // (the popular shows: Cinemeta's top 30 not in the Library)
    val popular = if (!everything) null else async {
        runCatching { feed.popular("series") }.getOrDefault(emptyList()).map { it.title }.filter { it.id.startsWith("tt") && it.id !in mine }.take(30)
            .map { s -> async { s to runCatching { feed.episodes(s.id) }.getOrDefault(emptyList()) } }.awaitAll()
    }
    val from = startOfDay(months.first().timeInMillis)
    val to = Calendar.getInstance().apply { timeInMillis = months.last().timeInMillis; add(Calendar.MONTH, 1) }.timeInMillis

    val out = ArrayList<CalEntry>()
    /** A show's episodes on one day as one entry ("Season 2, Episodes 7–9") */
    fun addShow(t: Title, eps: List<DiscoverFeed.Episode>, isMine: Boolean) {
        val show = t.copy(type = "series")
        for ((day, list) in eps.filter { it.time in from until to }.groupBy { startOfDay(it.time) }) {
            val seasons = list.map { it.season }.distinct()
            val numbers = list.map { it.episode }.sorted()
            val first = list.minBy { it.season * 10_000 + it.episode }
            val line = when {
                list.size == 1 -> "Season ${first.season}, Episode ${first.episode}"
                seasons.size == 1 && numbers.last() - numbers.first() == numbers.size - 1 -> "Season ${first.season}, Episodes ${numbers.first()}–${numbers.last()}"
                seasons.size == 1 -> "Season ${first.season}, ${list.size} episodes"
                else -> "${list.size} episodes"
            }
            out += CalEntry(day, show, line, isMine)
        }
    }
    libraryShows.await().forEach { (s, eps) -> addShow(s, eps, true) }
    popular?.await()?.forEach { (s, eps) -> addShow(s, eps, false) }
    val seen = HashSet<String>()
    for (r in releases.awaitAll().flatten()) {
        val isMine = r.id in mine
        if ((!isMine && !everything) || !seen.add(r.id)) continue
        out += CalEntry(startOfDay(r.date), r.title, "Film · Out on digital", isMine)
    }
    out
}

private const val DAY_MS = 24L * 60 * 60 * 1000

private fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
    timeInMillis = t
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** "Today · …", "Tomorrow · …", "Yesterday · …", then "Thursday 13 November" */
private fun dayHeading(day: Long, today: Long): String {
    val date = Dates.formatWeekdayDayMonth(day)
    return when ((day - today + DAY_MS / 2).floorDiv(DAY_MS)) {
        0L -> "Today · $date"
        1L -> "Tomorrow · $date"
        -1L -> "Yesterday · $date"
        else -> date
    }
}
