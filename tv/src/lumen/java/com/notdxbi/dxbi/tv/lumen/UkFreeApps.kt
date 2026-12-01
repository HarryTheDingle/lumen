package com.notdxbi.dxbi.tv.lumen

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Title
import com.notdxbi.dxbi.tv.phone.objects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A free UK catch-up / streaming app mapped to its Android TV packages and TMDB GB watch providers. */
data class UkFreeApp(
    val id: String,
    val displayName: String,
    val packages: List<String>,
    val tmdbProviderIds: Set<Int>,
    val tmdbNames: Set<String>,
)

data class UkFreeAppMatch(
    val app: UkFreeApp,
    val installedPackage: String?,
    val launchIntent: Intent?,
) {
    val installed: Boolean get() = launchIntent != null
}

/**
 * Resolves free UK streaming apps (BBC iPlayer, Channel 4, ITVX, My5, U / UKTV Play) via TMDB GB watch providers
 * when no addon streams are found, and launches installed Android TV apps directly.
 */
object UkFreeApps {
    val REGISTRY = listOf(
        UkFreeApp(
            id = "bbc_iplayer",
            displayName = "BBC iPlayer",
            packages = listOf("com.nvidia.bbciplayer", "bbc.iplayer.android", "uk.co.bbc.iplayer"),
            tmdbProviderIds = setOf(38),
            tmdbNames = setOf("bbc iplayer", "bbc"),
        ),
        UkFreeApp(
            id = "channel4",
            displayName = "Channel 4",
            packages = listOf("com.channel4.ondemand"),
            tmdbProviderIds = setOf(103),
            tmdbNames = setOf("channel 4", "all 4"),
        ),
        UkFreeApp(
            id = "itvx",
            displayName = "ITVX",
            packages = listOf("air.ITVMobilePlayer"),
            tmdbProviderIds = setOf(41),
            tmdbNames = setOf("itvx", "itv", "itv hub"),
        ),
        UkFreeApp(
            id = "my5",
            displayName = "My5",
            packages = listOf("com.channel5.my5"),
            tmdbProviderIds = setOf(333),
            tmdbNames = setOf("my5", "channel 5"),
        ),
        UkFreeApp(
            id = "uktv_play",
            displayName = "U (UKTV Play)",
            packages = listOf("uk.co.uktv.dave", "com.uktv.uktvplay"),
            tmdbProviderIds = setOf(137),
            tmdbNames = setOf("u", "uktv play", "u&dave"),
        ),
    )

    suspend fun resolve(context: Context, title: Title): List<UkFreeAppMatch> {
        val imdb = title.imdb?.takeIf { it.startsWith("tt") } ?: title.id.takeIf { it.startsWith("tt") } ?: return emptyList()
        val gb = Tmdb.watchProvidersGb(imdb, title.type) ?: return emptyList()
        val matched = LinkedHashMap<String, UkFreeApp>()
        for (bucket in arrayOf("free", "ads", "flatrate")) {
            for (provider in gb.optJSONArray(bucket).objects()) {
                val pid = provider.optInt("provider_id", -1)
                val pname = provider.optString("provider_name").trim().lowercase()
                val app = REGISTRY.firstOrNull { candidate ->
                    pid in candidate.tmdbProviderIds || pname in candidate.tmdbNames
                } ?: continue
                matched.putIfAbsent(app.id, app)
            }
        }
        if (matched.isEmpty()) return emptyList()

        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            val pm = appContext.packageManager
            matched.values.map { app ->
                var foundPkg: String? = null
                var foundIntent: Intent? = null
                for (pkg in app.packages) {
                    val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                    if (intent != null) {
                        foundPkg = pkg
                        foundIntent = intent
                        break
                    }
                }
                UkFreeAppMatch(app, foundPkg, foundIntent)
            }.sortedByDescending { it.installed }
        }
    }

    fun launch(context: Context, match: UkFreeAppMatch) {
        val intent = match.launchIntent
        if (intent == null) {
            Toast.makeText(context, "Install ${match.app.displayName} on your TV to watch", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(context, "Couldn't open ${match.app.displayName}", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun UkFreeAppsSection(
    title: Title,
    focusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    maxButtons: Int = 2,
) {
    val context = LocalContext.current
    val matches by produceState<List<UkFreeAppMatch>>(emptyList(), title.id, title.imdb, title.type) {
        value = UkFreeApps.resolve(context, title)
    }
    if (matches.isEmpty()) return

    if (focusRequester != null) {
        LaunchedEffect(matches) {
            delay(60)
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        matches.take(maxButtons).forEachIndexed { index, match ->
            UkFreeAppButton(
                match = match,
                onClick = { UkFreeApps.launch(context, match) },
                modifier = if (index == 0 && focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
            )
        }
    }
}

@Composable
fun UkFreeAppButton(
    match: UkFreeAppMatch,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val installed = match.installed
    val label = if (installed) {
        "Watch free on ${match.app.displayName}"
    } else {
        "Available free on ${match.app.displayName} (not installed)"
    }
    val shape = RoundedCornerShape(50)
    Button(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        colors = ButtonDefaults.colors(
            containerColor = if (installed) Glass.Fill else Color.White.copy(alpha = 0.08f),
            contentColor = if (installed) Color.White else Dx.Muted,
            focusedContainerColor = Color(0xFFE8E8E8),
            focusedContentColor = Color.Black,
        ),
        scale = ButtonDefaults.scale(pressedScale = 0.96f, focusedScale = Dx.FocusButton),
        border = ButtonDefaults.border(
            border = Border(BorderStroke(1.dp, Glass.Edge), shape = shape),
            focusedBorder = Border.None,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlatformFaviconBadge(
                network = match.app.displayName,
                size = 18.dp,
            )
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
