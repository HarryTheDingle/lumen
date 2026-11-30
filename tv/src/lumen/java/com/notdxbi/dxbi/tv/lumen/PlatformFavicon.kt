package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage

/** Maps normalized streaming network/provider names to official TMDB square app icon URLs (with a Google s2 favicon fallback for My5). */
object PlatformFavicon {
    private const val TMDB_BASE = "https://image.tmdb.org/t/p/w92"
    private fun tmdb(path: String) = "$TMDB_BASE$path"

    private val APPLE_TV = tmdb("/v9SnyvYt0U3KGgBH3Sbh3z4yODe.png")
    private val NETFLIX = tmdb("/rK1KljqmbvO9HQa1PBFLILWah72.png")
    private val DISNEY_PLUS = tmdb("/5eZ872CghnHFLB1j8grszbrx0dx.png")
    private val PRIME_VIDEO = tmdb("/gMZdpavHmxFNnLpMHwVxfqeux2g.png")
    private val HBO_MAX = tmdb("/skypuy7SXuugIQeYg0IglmzoKaS.png")
    private val BBC = tmdb("/vi6XJCpJ9GpAPD3rDSRzMC812Z.png")
    private val CHANNEL_4 = tmdb("/kMT8p43W3BsXBe9mqCIPDNepser.png")
    private val ITV = tmdb("/nIViE3wOPV5Jyv45T7hetHyG6iS.png")
    private const val MY5 = "https://www.google.com/s2/favicons?domain=channel5.com&sz=64"
    private val U = tmdb("/fcceE9Ktrv1j1lhFcnIOvuFxb0U.png")
    private val SKY = tmdb("/1Yvl9eP3pmktqChitnFhHJHcBtX.png")
    private val NOW = tmdb("/oFAnvlaEW2KT6J7XM0DXjlWqKu9.png")
    private val PARAMOUNT = tmdb("/pkx3klJlwW5JdtaulvDx6hDNtch.png")
    private val HULU = tmdb("/44uAnmSqvA4yBOdbPWN8YgQHjWm.png")
    private val AMC = tmdb("/wsCUflcmL4dCkzBUaGP8cj1cTkh.png")
    private val FX = tmdb("/a7ZF6Ng3d6KDMylLUMH1OjAeTqW.png")
    private val PEACOCK = tmdb("/a1UIdq5BrkcAxnxcUhFsNbXnxeu.png")
    private val STARZ = tmdb("/h25xjouKmiSmFiiqw0aDXbxGZo7.png")
    private val CRUNCHYROLL = tmdb("/uFL3c4Cq8M6WoLymlC5Y8bmGytV.png")

    private val URLS = mapOf(
        "apple tv+" to APPLE_TV,
        "apple tv" to APPLE_TV,
        "apple tv plus" to APPLE_TV,
        "netflix" to NETFLIX,
        "disney+" to DISNEY_PLUS,
        "disney plus" to DISNEY_PLUS,
        "prime video" to PRIME_VIDEO,
        "amazon prime video" to PRIME_VIDEO,
        "amazon" to PRIME_VIDEO,
        "hbo" to HBO_MAX,
        "hbo max" to HBO_MAX,
        "max" to HBO_MAX,
        "bbc" to BBC,
        "bbc iplayer" to BBC,
        "channel 4" to CHANNEL_4,
        "all 4" to CHANNEL_4,
        "e4" to CHANNEL_4,
        "more4" to CHANNEL_4,
        "itvx" to ITV,
        "itv" to ITV,
        "itv hub" to ITV,
        "my5" to MY5,
        "channel 5" to MY5,
        "u" to U,
        "uktv play" to U,
        "u (uktv play)" to U,
        "sky" to SKY,
        "now" to NOW,
        "now tv" to NOW,
        "paramount+" to PARAMOUNT,
        "paramount plus" to PARAMOUNT,
        "hulu" to HULU,
        "amc" to AMC,
        "amc+" to AMC,
        "fx" to FX,
        "fxx" to FX,
        "fxnow" to FX,
        "peacock" to PEACOCK,
        "starz" to STARZ,
        "crunchyroll" to CRUNCHYROLL,
        "showtime" to PARAMOUNT,
    )

    fun urlFor(network: String?): String? {
        val key = network?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        URLS[key]?.let { return it }
        return when {
            key.startsWith("bbc ") -> BBC
            key.startsWith("sky ") -> SKY
            key.startsWith("itv") && key.length <= 5 -> ITV
            key.startsWith("u&") -> U
            key.startsWith("netflix ") -> NETFLIX
            key.startsWith("peacock ") -> PEACOCK
            key.startsWith("paramount") -> PARAMOUNT
            key.startsWith("now ") -> NOW
            else -> null
        }
    }
}

private val FaviconShape = RoundedCornerShape(4.dp)
private val FaviconGlassEdge = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.42f),
    0.5f to Color.White.copy(alpha = 0.16f),
    1f to Color.Black.copy(alpha = 0.2f),
)

@Composable
fun PlatformFaviconBadge(
    network: String,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val url = remember(network) { PlatformFavicon.urlFor(network) } ?: return
    val context = LocalContext.current
    val alreadyCached = remember(url) {
        SingletonImageLoader.get(context).memoryCache?.keys?.any { it.key == url } == true
    }
    var loaded by remember(url) { mutableStateOf(alreadyCached) }
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return

    Box(
        modifier
            .size(size)
            .graphicsLayer { alpha = if (loaded) 1f else 0f }
            .clip(FaviconShape)
            .background(Color(0xFF141416), FaviconShape)
            .border(0.5.dp, FaviconGlassEdge, FaviconShape),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = url,
            contentDescription = network,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
