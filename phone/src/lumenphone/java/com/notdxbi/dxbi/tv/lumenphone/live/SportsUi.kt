package com.notdxbi.dxbi.tv.lumenphone.live

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsGolf
import androidx.compose.material.icons.filled.SportsHockey
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.SportsTennis
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.live.LiveReminders
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.live.RaceReplay
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Dx
import com.notdxbi.dxbi.tv.lumenphone.InlineTitle
import com.notdxbi.dxbi.tv.lumenphone.InlineTitleHeight
import com.notdxbi.dxbi.tv.lumenphone.PlayPill
import com.notdxbi.dxbi.tv.lumenphone.statusBarTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lumos.engine.LivePages
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.FixtureStatus
import lumos.iptv.SportsFixture
import lumos.iptv.TeamScheduleGroup
import org.json.JSONObject

/** A sport's page: For You is the one it opens on. [sport]: the engine's name for it (LivePages.sportOf) */
internal enum class SportPage(val label: String, val sport: String, val icon: ImageVector) {
    YOU("For You", "", Icons.Filled.Star), FOOTBALL("Football", "football", Icons.Filled.SportsSoccer), MOTORSPORT("Motorsport", "motorsport", Icons.Filled.SportsScore),
    NFL("NFL", "nfl", Icons.Filled.SportsFootball), NBA("NBA", "nba", Icons.Filled.SportsBasketball), NHL("NHL", "nhl", Icons.Filled.SportsHockey),
    MLB("MLB", "mlb", Icons.Filled.SportsBaseball), UFC("UFC", "ufc", Icons.Filled.SportsMma), GOLF("Golf", "golf", Icons.Filled.SportsGolf), TENNIS("Tennis", "tennis", Icons.Filled.SportsTennis);

    val teams get() = this in setOf(FOOTBALL, NFL, NBA, NHL, MLB)
}

/** A racing series: its page of replays, and ESPN's names for it (MotoGP and the rest have no calendar or table there) */
private enum class Series(val label: String, val page: String, val sport: String, val code: String) {
    F1("Formula 1", "f1", "f1", "f1"), INDY("IndyCar", "indycar", "indycar", "irl"), NASCAR("NASCAR", "nascar", "nascar", "nascar-premier"),
    MOTOGP("MotoGP", "motogp", "", ""), MORE("More", "more", "", "")
}

/** A place in a championship */
private data class Place(val rank: String, val name: String, val points: String, val team: String)

private fun places(json: JSONObject?, key: String, f1: Boolean): List<Place> {
    val a = json?.optJSONArray(key) ?: return emptyList()
    return (0 until a.length()).map { i ->
        val o = a.getJSONObject(i); val name = o.optString("name")
        Place(o.optString("rank"), name, o.optString("points"), if (key != "drivers") name else if (f1) LivePages.driverTeam(name) else "")
    }
}

/**
 * Sports, as the iPhone's TVSports: one big picture (what's live, your team's next match, the latest race), the sports as
 * icons, and rows to swipe. For You has something of everything; Motorsport is laid out as a show, its series and weekends
 * as seasons.
 */
@Composable
internal fun SportsPage(store: LiveTvStore, layout: AppLayout, bottomSpace: Dp, hero: Dp, list: LazyListState, onLeague: (String, List<SportsFixture>) -> Unit) {
    val context = LocalContext.current
    val prefs by store.prefs.collectAsState()
    val schedules by store.teamSchedules.collectAsState()
    val fixtures by store.sportsFixtures.collectAsState()
    val loading by store.sportsLoading.collectAsState()
    val channels by store.channels.collectAsState()
    val sportNow by store.liveSportsNow.collectAsState()
    val reminders by LiveReminders.all.collectAsState()
    val races by store.replays.races.collectAsState()
    val looking by store.replays.looking.collectAsState()
    val opening by store.replays.opening.collectAsState()
    val nowMs = rememberMinute()
    val kept = remember { context.getSharedPreferences("lumen_tv", android.content.Context.MODE_PRIVATE) }
    var page by rememberSaveable { mutableStateOf(SportPage.entries.firstOrNull { it.name == kept.getString("sport", null) } ?: SportPage.YOU) }
    var series by rememberSaveable { mutableStateOf(Series.entries.firstOrNull { it.name == kept.getString("series", null) } ?: Series.F1) }
    /** The weekend (or month) chosen in Motorsport; the latest until one is */
    var round by rememberSaveable { mutableStateOf<String?>(null) }
    var allDrivers by rememberSaveable { mutableStateOf(false) }
    var openMatch by remember { mutableStateOf<SportsFixture?>(null) }
    var addingTeam by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf<Map<Series, List<SportsFixture>>>(emptyMap()) }
    var tables by remember { mutableStateOf<Map<Series, JSONObject>>(emptyMap()) }
    /** Competitions' own photos, by league (its fan art: a race, a fight), for events with no two sides to show */
    var photos by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    /** The channels here with a match on, by its id */
    var on by remember { mutableStateOf<Map<String, List<CanonicalChannel>>>(emptyMap()) }

    val wide = !layout.compact
    val matchWidth = if (wide) 260.dp else 226.dp
    val hide = prefs.hideSportsScores
    val motor = page == SportPage.MOTORSPORT

    LaunchedEffect(Unit) { LiveReminders.load(context); while (true) { store.loadSportsFixtures(); store.refreshSavedTeamSchedules(); delay(60_000L) } }
    LaunchedEffect(motor, series) {
        if (!motor || series.code.isEmpty()) return@LaunchedEffect
        launch { store.f1Standings(series.code)?.let { tables = tables + (series to it) } }
        val now = store.raceFixtures(series.sport, series.code)
        if (now.isNotEmpty()) calendars = calendars + (series to now)
        val next = store.upcomingRaces(series.sport, series.code)
        calendars = calendars + (series to (now + next).distinctBy { it.id }.sortedBy { it.startMs })
    }
    // (past races are looked for only while a page that shows them is up)
    LaunchedEffect(page == SportPage.YOU || motor, series) { if (page == SportPage.YOU || motor) store.replays.keepLooking(series.page) }

    // What there is: today's matches and your teams'
    val teamIds = remember(prefs.favouriteTeams) { prefs.favouriteTeams.mapTo(HashSet()) { it.teamId } }
    val everything = remember(fixtures, schedules) { (fixtures + schedules.flatMap { it.live + it.upcoming + it.past }).distinctBy { it.id } }
    val pool = remember(everything, page) { if (page == SportPage.YOU) everything else everything.filter { LivePages.sportOf(it) == page.sport } }
    val calendar = calendars[series].orEmpty()
    LaunchedEffect(everything, calendar, channels) {
        on = withContext(Dispatchers.Default) {
            (everything + calendar).filter { it.status != FixtureStatus.FINAL }.associate { f -> f.id to runCatching { store.resolveFixtureStreams(f).map { it.channel }.distinctBy { it.id } }.getOrDefault(emptyList()) }
        }
    }
    LaunchedEffect(pool, motor) {
        val want = (pool.filterNot { it.sided }.map { it.league } + if (motor) listOf("f1") else emptyList()).distinct().filter { it !in photos }.mapNotNull { l -> LivePages.leagueArt(l)?.let { l to it } }
        if (want.isEmpty()) return@LaunchedEffect
        val found = store.sportsArt(want.map { it.second })
        photos = photos + want.mapNotNull { (l, k) -> found[k]?.optJSONArray("fanart")?.let { a -> l to (0 until a.length()).map { a.optString(it) } }?.takeIf { it.second.isNotEmpty() } }
    }
    fun photo(f: SportsFixture) = photos[f.league]?.let { it[f.name.sumOf { c -> c.code } % it.size] }
    fun here(f: SportsFixture) = on[f.id].orEmpty()
    fun isMine(f: SportsFixture) = f.home?.id in teamIds || f.away?.id in teamIds
    fun watchable(f: SportsFixture) = f.status == FixtureStatus.LIVE && here(f).isNotEmpty()
    fun rank(f: SportsFixture) = if (isMine(f)) 0 else if (here(f).isNotEmpty()) 1 else 2

    val liveNow = pool.filter { it.status == FixtureStatus.LIVE }.sortedWith(compareBy({ rank(it) }, { it.startMs }))
    val coming = pool.filter { it.status == FixtureStatus.UPCOMING && it.startMs > nowMs - 3_600_000L }.sortedBy { it.startMs }
    val results = pool.filter { it.status == FixtureStatus.FINAL }.sortedByDescending { it.startMs }
    val latest = remember(races) {
        val real = races.filter { it.isRace }
        (races.filter { it.progress > 0f } + real.distinctBy { it.page } + real).distinctBy { it.key }.take(8)
    }
    val seriesRaces = races.filter { it.page == series.page }
    val rounds = seriesRaces.map { it.tab }.distinct()
    val chosenRound = round?.takeIf { it in rounds } ?: rounds.firstOrNull().orEmpty()
    val chosenRaces = seriesRaces.filter { it.tab == chosenRound }

    fun remind(f: SportsFixture) {
        val had = reminders.any { it.id == "fixture:${f.id}" }
        Toast.makeText(context, if (had) "Reminder removed" else "We'll remind you before ${f.title} starts", Toast.LENGTH_SHORT).show()
        LiveReminders.toggle(context, LiveReminders.Reminder("fixture:${f.id}", f.title, f.startMs, null, here(f).firstOrNull()?.name ?: f.ukChannelName, fixtureId = f.id))
    }
    /** Plays it when it's on here, else says more about it */
    fun open(f: SportsFixture) { if (watchable(f)) store.playFixture(context, f) else openMatch = f }

    // MARK: The big picture

    @Composable
    fun matchHero(f: SportsFixture) {
        val art = if (f.sided) TvArt.Match(f.home!!, f.away!!) else TvArt.Photo(photo(f), null, Color(LivePages.teamColour(f.leagueName)))
        TvHero(art, f.leagueName, f.title, f.line(hide, here(f).firstOrNull()?.name), hero, layout, live = f.status == FixtureStatus.LIVE) {
            when {
                watchable(f) -> PlayPill("Watch Live", modifier = Modifier.weight(1f)) { store.playFixture(context, f) }
                f.status == FixtureStatus.UPCOMING -> {
                    val set = reminders.any { it.id == "fixture:${f.id}" }
                    PlayPill(if (set) "Reminder Set" else "Remind Me", modifier = Modifier.weight(1f), icon = if (set) Icons.Filled.NotificationsActive else Icons.Filled.Notifications) { remind(f) }
                }
                else -> PlayPill("Match Details", modifier = Modifier.weight(1f), icon = Icons.Filled.Info) { openMatch = f }
            }
        }
    }
    @Composable
    fun raceHero(r: RaceReplay) = TvHero(
        TvArt.Photo(r.picture, r.spare, Color(LivePages.teamColour(r.seriesName))), r.seriesName, r.name,
        listOf(r.session, r.dayText).filter { it.isNotEmpty() }.joinToString(" · "), hero, layout,
    ) { PlayPill(if (r.progress > 0f) "Resume" else "Watch Replay", modifier = Modifier.weight(1f), loading = opening == r.key) { store.replays.play(context, r) } }
    @Composable
    fun channelHero(c: CanonicalChannel, p: EpgProgramme) = TvHero(
        p.iconUrl?.takeIf { it.isNotBlank() }?.let { TvArt.Photo(it, null, channelBrandColour(c.name)) } ?: TvArt.Channel(c.name, tileLogoFor(c)),
        c.name, p.title, "On now until ${LiveTime.hm(p.endMs)}", hero, layout, live = true,
    ) { PlayPill("Watch Live", modifier = Modifier.weight(1f)) { store.playLive(context, c) } }
    @Composable
    fun emptyHero() {
        val waiting = loading || (motor && looking)
        val art = if (motor) photos["f1"]?.firstOrNull()?.let { TvArt.Photo(it, null, Color.Black) } else null
        TvHero(art ?: TvArt.Symbol(page.icon), page.label, if (waiting) "Looking…" else "Nothing on right now", if (waiting) "" else "What's next shows here as soon as there's something to watch.", hero, layout) {}
    }
    @Composable
    fun top() {
        val mine = coming.firstOrNull { isMine(it) }
        val sport = sportNow.firstOrNull { !it.second.iconUrl.isNullOrBlank() } ?: sportNow.firstOrNull()
        val you = page == SportPage.YOU
        if (motor) {
            val live = calendar.firstOrNull { watchable(it) }
            val race = chosenRaces.firstOrNull { it.isRace } ?: chosenRaces.firstOrNull()
            val next = calendar.firstOrNull { it.status == FixtureStatus.UPCOMING }
            if (live != null) matchHero(live) else if (race != null) raceHero(race) else if (next != null) matchHero(next) else emptyHero()
            return
        }
        val match = liveNow.firstOrNull { watchable(it) } ?: mine ?: coming.firstOrNull { here(it).isNotEmpty() } ?: if (you) null else coming.firstOrNull()
        val done = results.firstOrNull { isMine(it) } ?: results.firstOrNull()
        val myLive = liveNow.firstOrNull { watchable(it) && isMine(it) }
        when {
            myLive != null -> matchHero(myLive)
            you && sport != null -> channelHero(sport.first, sport.second)
            match != null -> matchHero(match)
            you && latest.isNotEmpty() -> raceHero(latest.first())
            done != null -> matchHero(done)
            else -> emptyHero()
        }
    }

    // MARK: The rows

    fun LazyListScope.matches(title: String, all: List<SportsFixture>) {
        if (all.isEmpty()) return
        item(key = "m:$title") {
            Shelf(title, layout) { items(all, key = { it.id }) { f -> MatchCard(f, matchWidth, hide, here(f).firstOrNull()?.name, photo(f)) { open(f) } } }
        }
    }
    fun LazyListScope.yourTeams() {
        val teams = if (page == SportPage.YOU) schedules else schedules.filter { t -> (t.live + t.upcoming + t.past).any { LivePages.sportOf(it) == page.sport } }
        item(key = "teams") {
            Shelf("Your Teams", layout, trailing = {
                Row(Modifier.clip(CircleShape).clickable { addingTeam = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Add, null, tint = Dx.Muted, modifier = Modifier.size(18.dp)); Text(if (teams.isEmpty()) "Add Teams" else "Add", color = Dx.Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }) {
                if (teams.isEmpty()) item { Text(if (loading) "Finding your teams…" else "Add your teams, and their next matches show here.", color = Dx.Muted, fontSize = 15.sp) }
                items(teams, key = { it.team.league + it.team.teamId }) { t -> TeamCard(t, matchWidth, hide, { here(it).firstOrNull()?.name }, ::photo, onStop = { store.removeFavouriteTeam(t.team.teamId) }, onOpen = ::open) }
            }
        }
    }
    /** Today's matches, a card for each competition: yours first, then those that are on your channels */
    fun LazyListScope.today(title: String, all: List<SportsFixture>) {
        val groups = all.filter { it.status == FixtureStatus.LIVE || dayName(it.startMs) == "Today" }.filter { it.leagueName.isNotBlank() }.groupBy { it.leagueName }.toList().sortedBy { (_, l) -> l.minOf(::rank) }
        if (groups.isEmpty()) return
        item(key = "today") {
            Shelf(title, layout) { items(groups, key = { it.first }) { (name, l) -> LeagueCard(name, l, if (wide) 360.dp else 318.dp, hide, onAll = { onLeague(name, l) }, onOpen = ::open) } }
        }
    }
    @Composable
    fun raceRow(all: List<RaceReplay>, showsSeries: Boolean) {
        LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(all, key = { it.key }) { r -> RaceCard(r, if (wide) 310.dp else 262.dp, busy = opening == r.key, showsSeries = showsSeries, onPlay = { fromStart -> store.replays.play(context, r, fromStart) }) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomSpace + 30.dp)) {
        item(key = "hero") { top() }
        item(key = "sports") { SportPicker(page, layout) { page = it; kept.edit().putString("sport", it.name).apply() } }
        when {
            page == SportPage.YOU -> {
                yourTeams()
                matches("Live Now", liveNow)
                if (latest.isNotEmpty()) item(key = "replays") {
                    Column(Modifier.padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { ShelfTitle("Latest Replays", layout); raceRow(latest, showsSeries = true) }
                }
                today("On Today", fixtures)
            }
            motor -> {
                item(key = "races") {
                    Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = layout.gutter), verticalAlignment = Alignment.CenterVertically) {
                            Choice(series.label, true, Series.entries.map { it.label }) { name ->
                                series = Series.entries.first { it.label == name }; round = null; kept.edit().putString("series", series.name).apply()
                            }
                            Spacer(Modifier.weight(1f))
                            if (rounds.size > 1) Choice(chosenRound, false, rounds) { round = it }
                        }
                        if (chosenRaces.isEmpty()) Text(if (looking) "Looking for replays…" else "No replays to watch just now.", color = Dx.Muted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = layout.gutter))
                        else androidx.compose.runtime.key(series, chosenRound) { raceRow(chosenRaces, showsSeries = false) }
                    }
                }
                matches("Coming Up", calendar.filter { it.status != FixtureStatus.FINAL })
                val drivers = places(tables[series], "drivers", series == Series.F1); val makers = places(tables[series], "constructors", series == Series.F1)
                if (drivers.isNotEmpty()) item(key = "tables") {
                    val colours = series == Series.F1
                    if (wide && makers.isNotEmpty()) Row(Modifier.padding(horizontal = layout.gutter).padding(top = 30.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Table("Drivers", drivers, colours, allDrivers, Modifier.weight(1f)) { allDrivers = !allDrivers }
                        Table("Constructors", makers, colours, allDrivers, Modifier.weight(1f)) { allDrivers = !allDrivers }
                    } else Column(Modifier.padding(horizontal = layout.gutter).padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(30.dp)) {
                        Table("Drivers", drivers, colours, allDrivers, Modifier.widthIn(max = 720.dp)) { allDrivers = !allDrivers }
                        if (allDrivers && makers.isNotEmpty()) Table("Constructors", makers, colours, true, Modifier.widthIn(max = 720.dp)) { allDrivers = !allDrivers }
                    }
                }
            }
            else -> {
                if (page.teams) yourTeams()
                matches("Live Now", liveNow.filterNot { isMine(it) })
                if (page == SportPage.FOOTBALL) {
                    today("Today's Matches", fixtures.filter { LivePages.sportOf(it) == page.sport })
                    matches("Results", results.filter { isMine(it) }.take(16))
                } else {
                    matches("Coming Up", coming.filter { !page.teams || !isMine(it) }.take(16))
                    matches("Results", results.take(16))
                }
            }
        }
    }

    openMatch?.let { f ->
        MatchSheet(store, f, hide, reminders.any { it.id == "fixture:${f.id}" }, here(f), photo(f), onWatch = { c -> openMatch = null; if (c != null) store.playLive(context, c) else store.playFixture(context, f) }, onRemind = { remind(f) }, onDismiss = { openMatch = null })
    }
    if (addingTeam) AddTeamSheet(store, prefs.favouriteTeams, onClose = { addingTeam = false })
}

// MARK: - Pieces

/** The sports as icons, the chosen one opened out to its name */
@Composable
private fun SportPicker(page: SportPage, layout: AppLayout, onPick: (SportPage) -> Unit) {
    val row = rememberLazyListState(initialFirstVisibleItemIndex = (page.ordinal - 2).coerceAtLeast(0))
    LazyRow(state = row, modifier = Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(SportPage.entries, key = { it.name }) { p ->
            val on = p == page
            Row(
                Modifier.height(44.dp).widthIn(min = 44.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.12f)).clickable { onPick(p) }
                    .semantics(mergeDescendants = true) { contentDescription = p.label; selected = on }.animateContentSize().padding(horizontal = if (on) 16.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            ) {
                Icon(p.icon, null, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(22.dp))
                if (on) Text(p.label, color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/** "Formula 1 ⌄": the choice as a heading, the others in its menu */
@Composable
private fun Choice(title: String, large: Boolean, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colour = Color.White.copy(alpha = if (large) 1f else 0.72f)
    Box {
        Row(Modifier.height(44.dp).clip(RoundedCornerShape(10.dp)).clickable { open = true }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colour, fontSize = if (large) 22.sp else 17.sp, fontWeight = if (large) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.Filled.KeyboardArrowDown, null, tint = colour, modifier = Modifier.size(if (large) 24.dp else 20.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Color(0xFF262626)) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o) }, trailingIcon = { if (o == title) Icon(Icons.Filled.Check, "Chosen") }, onClick = { open = false; onPick(o) }) }
        }
    }
}

/** A team followed: its match on now, next or last. Held: stop following it */
@Composable
private fun TeamCard(t: TeamScheduleGroup, width: Dp, hide: Boolean, channel: (SportsFixture) -> String?, photo: (SportsFixture) -> String?, onStop: () -> Unit, onOpen: (SportsFixture) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        val f = t.live.firstOrNull() ?: t.upcoming.minByOrNull { it.startMs } ?: t.past.maxByOrNull { it.startMs }
        if (f != null) MatchCard(f, width, hide, channel(f), photo(f), onLong = { menu = true }) { onOpen(f) }
        else Column(Modifier.size(width, width * 0.65f).clip(RoundedCornerShape(18.dp)).background(Color(LivePages.teamColour(t.team.name))).clickable { menu = true }.padding(14.dp)) {
            Crest(t.team.logoUrl, t.team.name, 58.dp)
            Spacer(Modifier.weight(1f))
            Text(t.team.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("No matches coming up", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = Color(0xFF262626)) { DropdownMenuItem(text = { Text("Stop Following ${t.team.name}") }, onClick = { menu = false; onStop() }) }
    }
}

@Composable
private fun Table(title: String, rows: List<Place>, colours: Boolean, all: Boolean, modifier: Modifier, onAll: () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Dx.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (rows.size > 5) Text(if (all) "Show Less" else "Show All", color = Dx.Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).clickable(onClick = onAll).padding(vertical = 6.dp))
        }
        Column(Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFF171717)).padding(horizontal = 16.dp, vertical = 4.dp)) {
            val list = if (all) rows else rows.take(5)
            val number = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
            list.forEachIndexed { i, r ->
                Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(r.rank, color = Dx.Muted, style = number, modifier = Modifier.width(24.dp))
                    if (colours) Box(Modifier.size(4.dp, 24.dp).clip(CircleShape).background(Color(LivePages.racingColour(r.team))))
                    Text(r.name, color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(r.points, color = Dx.Text, style = number)
                }
                if (i < list.lastIndex) Box(Modifier.fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.12f)))
            }
        }
    }
}

/** All of a competition's matches */
@Composable
internal fun LeaguePage(store: LiveTvStore, name: String, matches: List<SportsFixture>, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val prefs by store.prefs.collectAsState()
    val reminders by LiveReminders.all.collectAsState()
    var open by remember { mutableStateOf<SportsFixture?>(null) }
    val list = rememberLazyListState()
    val across = if (layout.compact) 1 else 2
    Box(Modifier.fillMaxSize().background(Dx.Background)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = layout.gutter, end = layout.gutter, top = statusBarTop() + InlineTitleHeight + 8.dp, bottom = bottomSpace + 24.dp)) {
            items(matches.chunked(across)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    pair.forEach { f -> Box(Modifier.weight(1f)) { FixtureRow(f, prefs.hideSportsScores) { open = f } } }
                    repeat(across - pair.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        InlineTitle(name, list)
        BackButton(onBack)
    }
    open?.let { f ->
        val here = remember(f.id) { if (f.status == FixtureStatus.FINAL) emptyList() else store.resolveFixtureStreams(f).map { it.channel }.distinctBy { it.id } }
        MatchSheet(store, f, prefs.hideSportsScores, reminders.any { it.id == "fixture:${f.id}" }, here, null, onWatch = { c -> open = null; if (c != null) store.playLive(context, c) else store.playFixture(context, f) },
            onRemind = { LiveReminders.toggle(context, LiveReminders.Reminder("fixture:${f.id}", f.title, f.startMs, null, here.firstOrNull()?.name ?: f.ukChannelName, fixtureId = f.id)) }, onDismiss = { open = null })
    }
}
