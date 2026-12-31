package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import coil3.compose.AsyncImage
import com.notdxbi.dxbi.tv.lumenphone.Dx

/**
 * A channel as a rectangle tile in its own colour with its logo in white (as Freely and Sky Glass show them): Sky's
 * channel logos are white marks on nothing, so they sit on the channel's brand colour. A logo from elsewhere (the
 * provider's, in its own colours) sits on a dark tile. No logo at all: the name, in white, on the tile.
 */
@Composable
internal fun ChannelTile(
    logoUrl: String?,
    name: String,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
) {
    val url = remember(logoUrl) { logoUrl?.trim()?.takeIf { it.isNotEmpty() }?.let(::sharperSkyLogo) }
    var failed by remember(url) { mutableStateOf(false) }
    val whiteMark = url != null && url.contains("newchanlogos")
    val fill = remember(name, whiteMark) { if (url == null || whiteMark) channelBrandColour(name) else NEUTRAL_TILE }
    Box(
        modifier = modifier
            .size(width, height)
            .clip(RoundedCornerShape(corner))
            .background(fill),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize().padding(horizontal = width * 0.07f, vertical = height * 0.09f),
            )
        } else {
            Text(
                text = name,
                fontSize = (height.value * 0.26f).coerceIn(12f, 16f).sp,
                lineHeight = (height.value * 0.30f).coerceIn(14f, 18f).sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

/** A channel's logo alone, on whatever's behind it, or its name when there's none */
@Composable
internal fun ChannelMark(logoUrl: String?, name: String, modifier: Modifier = Modifier, textSize: Int = 13) {
    val url = remember(logoUrl) { logoUrl?.trim()?.takeIf { it.isNotEmpty() }?.let(::sharperSkyLogo) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (url != null && !failed) AsyncImage(url, name, contentScale = ContentScale.Fit, onError = { failed = true }, modifier = Modifier.fillMaxSize())
        else Text(name, color = Color.White, fontSize = textSize.sp, lineHeight = (textSize * 1.2f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** Sky's logos come at 150 px from the guide; tiles on a 4K TV want more */
private fun sharperSkyLogo(url: String): String = url.replace("/newchanlogos/150/150/", "/newchanlogos/300/300/")

private val NEUTRAL_TILE = Dx.Raised

internal fun channelBrandColour(name: String): Color = Color(lumos.engine.LivePages.channelColour(name))

/** The guide's logo for a provider channel (Sky's white mark, for the coloured tile), or the provider's own */
internal fun tileLogoFor(channel: lumos.iptv.CanonicalChannel): String? =
    com.notdxbi.dxbi.tv.live.LiveTvRuntime.currentStore()?.mainGuideRows?.value
        ?.firstOrNull { it.linkedChannel?.id == channel.id }?.guideChannel?.logoUrl?.takeIf { it.isNotBlank() }
        ?: channel.logoUrl


/**
 * The colour the guide washes its top with for a channel: its tile's colour, or where the tile is dark (its logo
 * carries the colour), the colour people know the channel by
 */
private val WASH: List<Pair<String, Long>> = listOf(
    "national geographic" to 0xFFE5B800, "nat geo" to 0xFFE5B800, "comedy central" to 0xFFE5B800, "channel 4" to 0xFF5DBB3F,
    "u&gold" to 0xFFF2A02B, "gold" to 0xFFF2A02B, "u&dave" to 0xFF1E8CC8, "dave" to 0xFF1E8CC8, "u&alibi" to 0xFF6A3FA8,
    "alibi" to 0xFF6A3FA8, "u&drama" to 0xFFD0367E, "drama" to 0xFFD0367E, "u&w" to 0xFF9C2BA0, "itv1" to 0xFF2A9DB5, "itv 1" to 0xFF2A9DB5,
    "itv" to 0xFF2A9DB5, "dmax" to 0xFFE36B1C, "cartoon network" to 0xFF8E8E8E, "mtv" to 0xFFE5B800,
)

internal fun channelWashColour(name: String): Color {
    val n = name.lowercase().replace(Regex("\\s+(hd|uhd|fhd|4k|sd|\\+1)\\b"), "").trim()
    WASH.firstOrNull { (key, _) -> n.startsWith(key) || n.contains(" $key") || n == key }?.let { return Color(it.second) }
    return channelBrandColour(name)
}
