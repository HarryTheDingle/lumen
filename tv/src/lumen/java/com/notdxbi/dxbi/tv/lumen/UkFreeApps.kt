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
import com.notdxbi.dxbi.tv.phone.FreeUkApp
import com.notdxbi.dxbi.tv.phone.FreeUkApps
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A free UK app (the shared list: phone/FreeUkApps.kt) with its Android TV packages */
data class UkFreeApp(val app: FreeUkApp, val packages: List<String>) {
    val id get() = app.id
    val displayName get() = app.name
}

data class UkFreeAppMatch(
    val app: UkFreeApp,
    val installedPackage: String?,
    val launchIntent: Intent?,
) {
    val installed: Boolean get() = launchIntent != null
}

/**
 * Resolves free UK streaming apps (BBC iPlayer, Channel 4, ITVX, My5, U) via TMDB GB watch providers when no addon
 * streams are found, and launches installed Android TV apps directly.
 */
object UkFreeApps {
    private val PACKAGES = mapOf(
        "bbc" to listOf("com.nvidia.bbciplayer", "bbc.iplayer.android", "uk.co.bbc.iplayer"),
        "c4" to listOf("com.channel4.ondemand"),
        "itv" to listOf("air.ITVMobilePlayer"),
        "my5" to listOf("com.channel5.my5"),
        "u" to listOf("uk.co.uktv.dave", "com.uktv.uktvplay"),
    )

    suspend fun resolve(context: Context, title: Title): List<UkFreeAppMatch> {
        val imdb = title.imdb?.takeIf { it.startsWith("tt") } ?: title.id.takeIf { it.startsWith("tt") } ?: return emptyList()
        val matched = FreeUkApps.match(Tmdb.watchProvidersGb(imdb, title.type)).map { UkFreeApp(it, PACKAGES[it.id].orEmpty()) }
        if (matched.isEmpty()) return emptyList()

        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            val pm = appContext.packageManager
            matched.map { app ->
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
