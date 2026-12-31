package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Dx
import lumos.engine.LivePages
import lumos.iptv.CanonicalChannel
import lumos.iptv.EpgProgramme
import lumos.iptv.FixtureStatus
import lumos.iptv.SportsFixture
import lumos.iptv.SportsTeamSide

// The TV tab's pieces, as the iPhone's TVPieces has them: the big picture at a page's top, and the cards in its rows

internal val LiveRed = Color(0xFFFF453A)
private val TabularBold = TextStyle(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")

// MARK: - Fixtures in words

internal val SportsFixture.sided get() = !home?.name.isNullOrBlank() && !away?.name.isNullOrBlank()

/** "Man City v Spurs", or the event's name */
internal val SportsFixture.title: String get() =
    if (sided) "${home!!.shortName ?: home!!.name} v ${away!!.shortName ?: away!!.name}" else name.ifBlank { shortName ?: leagueName }

/** "Today", "Tomorrow", "Sun 3 Jan" */
internal fun dayName(ms: Long): String {
    fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return when (java.time.temporal.ChronoUnit.DAYS.between(day(System.currentTimeMillis()), day(ms))) { 0L -> "Today"; 1L -> "Tomorrow"; -1L -> "Yesterday"; else -> LiveTime.day(ms) }
}

internal fun SportsFixture.score(hidden: Boolean): String? {
    if (hidden || status == FixtureStatus.UPCOMING) return null
    return "${home?.score ?: return null} – ${away?.score ?: return null}"
}

/** The line under its name: when it is, or how it stands, and where it's on ([channel]: one here that has it) */
internal fun SportsFixture.line(hideScores: Boolean, channel: String?): String {
    val where = channel ?: ukChannelName ?: broadcasts.firstOrNull()
    return when (status) {
        FixtureStatus.LIVE -> listOf("Live", clock ?: statusDetail, score(hideScores), where)
        FixtureStatus.FINAL -> listOf(statusDetail ?: "Full time", score(hideScores), dayName(startMs))
        else -> listOf("${dayName(startMs)} ${LiveTime.hm(startMs)}", where)
    }.filter { !it.isNullOrBlank() }.joinToString(" · ")
}

// MARK: - Teams

/** A team's badge: the one drawn for dark colours, then its usual one, then its initials */
@Composable
internal fun Crest(logo: String?, name: String, size: Dp) {
    val usual = logo?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    val tries = remember(usual) { listOfNotNull(usual?.let { LivePages.badge(it) }, usual).distinct() }
    var at by remember(usual) { mutableIntStateOf(0) }
    val url = tries.getOrNull(at)
    if (url != null) AsyncImage(url, null, contentScale = ContentScale.Fit, onError = { at++ }, modifier = Modifier.size(size))
    else Box(Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Text(name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.34f).sp)
    }
}

@Composable
internal fun Crest(side: SportsTeamSide?, size: Dp) = Crest(side?.logoUrl, side?.name.orEmpty(), size)

/** Two teams' colours, meeting on a slant */
internal fun Modifier.teamColours(home: String, away: String): Modifier = drawBehind {
    drawRect(Color(LivePages.teamColour(home)))
    val lean = size.height * 0.13f; val mid = size.width / 2
    drawPath(Path().apply { moveTo(mid + lean, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height); lineTo(mid - lean, size.height); close() }, Color(LivePages.teamColour(away)))
}

// MARK: - The big picture

internal sealed interface TvArt {
    /** A photo, another address for it, and the colour while there's neither */
    data class Photo(val url: String?, val spare: String?, val tint: Color) : TvArt
    data class Match(val home: SportsTeamSide, val away: SportsTeamSide) : TvArt
    data class Channel(val name: String, val logo: String?) : TvArt
    data class Symbol(val icon: ImageVector) : TvArt
}

/** How tall the big picture is on a screen [screen] tall */
internal fun heroHeight(layout: AppLayout, screen: Dp): Dp = if (layout.compact) (screen * 0.55f).coerceIn(340.dp, 500.dp) else (screen * 0.56f).coerceIn(300.dp, 620.dp)

/** The top of a TV page: one picture from edge to edge, what it is, and the button that plays it */
@Composable
internal fun TvHero(art: TvArt, kicker: String, title: String, line: String, height: Dp, layout: AppLayout, live: Boolean = false, actions: @Composable RowScope.() -> Unit) {
    val wide = !layout.compact
    Box(Modifier.fillMaxWidth().height(height).background(Color.Black)) {
        HeroPicture(art, height)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.36f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black)))
        if (wide && art is TvArt.Photo) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.5f to Color.Transparent)))
        Column(Modifier.align(Alignment.BottomStart).widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = layout.gutter).padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (kicker.isNotEmpty()) Text(kicker, color = Color.White.copy(alpha = 0.8f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // (a long name comes down a size or two, rather than being cut)
            val size = when { title.length > 44 -> if (wide) 32 else 25; title.length > 28 -> if (wide) 38 else 29; else -> if (wide) 44 else 34 }
            Text(title, color = Color.White, fontSize = size.sp, lineHeight = (size * 1.12f).sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (live) Box(Modifier.size(8.dp).clip(CircleShape).background(LiveRed))
                Text(line, color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.widthIn(max = if (wide) 340.dp else Dp.Infinity).fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = actions)
        }
    }
}

private fun wash(c: Color) = Brush.linearGradient(listOf(c, c.copy(alpha = 0.35f)))

@Composable
private fun HeroPicture(art: TvArt, height: Dp) {
    when (art) {
        is TvArt.Photo -> {
            val tries = remember(art) { listOfNotNull(art.url, art.spare).distinct() }
            var at by remember(art) { mutableIntStateOf(0) }
            Box(Modifier.fillMaxSize().background(wash(art.tint)))
            tries.getOrNull(at)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, onError = { at++ }, modifier = Modifier.fillMaxSize()) }
        }
        is TvArt.Match -> Row(Modifier.fillMaxSize().teamColours(art.home.name, art.away.name).padding(top = height * 0.28f)) {
            listOf(art.home, art.away).forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { Crest(it, height * 0.25f) } }
        }
        is TvArt.Channel -> Box(Modifier.fillMaxSize().background(wash(channelBrandColour(art.name))).padding(top = height * 0.27f), contentAlignment = Alignment.TopCenter) {
            ChannelMark(art.logo, art.name, Modifier.size(190.dp, 110.dp), 26)
        }
        is TvArt.Symbol -> Box(Modifier.fillMaxSize().background(wash(Color(0xFF292929))).padding(top = height * 0.3f), contentAlignment = Alignment.TopCenter) {
            Icon(art.icon, null, tint = Color.White.copy(alpha = 0.16f), modifier = Modifier.size(height * 0.24f))
        }
    }
}

// MARK: - Rows

@Composable
internal fun ShelfTitle(title: String, layout: AppLayout, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = layout.gutter), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Dx.Text, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** A row of cards under a heading, with something at its right when there is */
@Composable
internal fun Shelf(title: String, layout: AppLayout, trailing: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Column(Modifier.padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ShelfTitle(title, layout, trailing)
        LazyRow(contentPadding = PaddingValues(horizontal = layout.gutter), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** What's on a channel: its tile, how far through, and the programme under it */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChannelCard(ch: CanonicalChannel, now: EpgProgramme?, nowMs: Long, width: Dp, onClick: () -> Unit, onLong: () -> Unit) {
    // (square at the foot: a round corner there would cut into the name)
    Column(Modifier.width(width).clip(RoundedCornerShape(14.dp, 14.dp, 2.dp, 2.dp)).combinedClickable(onClick = onClick, onLongClick = onLong), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            ChannelTile(tileLogoFor(ch), ch.name, width, width * 9f / 16f, corner = 14.dp)
            if (now != null) ProgressLine(now.progressAt(nowMs), Modifier.align(Alignment.BottomCenter).padding(10.dp))
        }
        Column {
            // (a channel with no guide: just its name)
            if (now != null) Text(ch.name, color = Dx.Muted, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(now?.title ?: ch.name, color = Dx.Text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A match as a card in its teams' colours: their badges, who's playing, when and where */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MatchCard(f: SportsFixture, width: Dp, hideScores: Boolean, channel: String?, photo: String?, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(width, width * 0.65f).clip(RoundedCornerShape(18.dp)).background(Dx.Raised).combinedClickable(onClick = onClick, onLongClick = onLong)
            .semantics(mergeDescendants = true) { contentDescription = "${f.title}, ${f.line(hideScores, channel)}" },
    ) {
        if (f.sided) Box(Modifier.fillMaxSize().teamColours(f.home!!.name, f.away!!.name))
        else if (photo != null) AsyncImage(photo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.5f))))
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            if (f.sided) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Crest(f.home, 58.dp) }
                f.score(hideScores)?.let { Text(it, color = Color.White, fontSize = 20.sp, style = TabularBold, maxLines = 1) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Crest(f.away, 58.dp) }
            }
            Spacer(Modifier.weight(1f))
            Text(f.title, color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = if (f.sided) 1 else 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (f.status == FixtureStatus.LIVE) Box(Modifier.size(7.dp).clip(CircleShape).background(LiveRed))
                // (the score is up between the badges)
                Text(f.line(true, channel), color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A competition's matches as one card: up to four of them, and the rest a tap away */
@Composable
internal fun LeagueCard(name: String, matches: List<SportsFixture>, width: Dp, hideScores: Boolean, onAll: () -> Unit, onOpen: (SportsFixture) -> Unit) {
    Column(Modifier.size(width, (56 + 46 * 4).dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF171717)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp).then(if (matches.size > 4) Modifier.clickable(onClick = onAll) else Modifier), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Dx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (matches.size > 4) {
                Text("All ${matches.size}", color = Dx.Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Dx.Muted, modifier = Modifier.size(18.dp))
            }
        }
        matches.take(4).forEach { f -> FixtureRow(f, hideScores) { onOpen(f) } }
    }
}

/** A match on one line: the time (or the score) between the two sides */
@Composable
internal fun FixtureRow(f: SportsFixture, hideScores: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(46.dp).clickable(onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "${f.title}, ${f.line(hideScores, null)}" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        @Composable
        fun side(t: SportsTeamSide, align: TextAlign) =
            Text(t.shortName ?: t.name, color = Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        val score = f.score(hideScores)?.replace(" ", "")
        @Composable
        fun middle(m: Modifier) = when (f.status) {
            FixtureStatus.LIVE -> Text(score ?: "Live", color = LiveRed, fontSize = 15.sp, style = TabularBold, textAlign = TextAlign.Center, maxLines = 1, modifier = m)
            FixtureStatus.FINAL -> Text(score ?: "FT", color = Dx.Text, fontSize = 15.sp, style = TabularBold, textAlign = TextAlign.Center, maxLines = 1, modifier = m)
            else -> Text(LiveTime.hm(f.startMs), color = Dx.Muted, fontSize = 13.sp, style = TabularBold, textAlign = TextAlign.Center, maxLines = 1, modifier = m)
        }
        if (f.sided) {
            side(f.home!!, TextAlign.End); Crest(f.home, 26.dp); middle(Modifier.widthIn(min = 58.dp)); Crest(f.away, 26.dp); side(f.away!!, TextAlign.Start)
        } else {
            Text(f.title, color = Dx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            middle(Modifier)
        }
    }
}
