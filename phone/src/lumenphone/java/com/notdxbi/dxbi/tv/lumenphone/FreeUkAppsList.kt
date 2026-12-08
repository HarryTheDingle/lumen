package com.notdxbi.dxbi.tv.lumenphone

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.FreeUkApp
import com.notdxbi.dxbi.tv.phone.FreeUkApps
import com.notdxbi.dxbi.tv.phone.Title
import java.util.concurrent.ConcurrentHashMap

/**
 * No addon has it: the free UK apps that do (iOS: FreeUKApps), under "No streams found". Each opens its web link,
 * which the app takes when it's installed (else the browser opens the site). The list is shared (phone/FreeUkApps.kt).
 */
@Composable
fun FreeUkAppsList(title: Title, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val apps by produceState(emptyList<FreeUkApp>(), title.id, title.type) { value = FreeUkAppsLookup.find(title) }
    if (apps.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Free to watch on", color = Dx.Muted, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
        apps.forEach { app ->
            Row(
                Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .clickable { openFreeUkApp(context, app, title.name) }
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = Dx.Text, modifier = Modifier.size(18.dp))
                Text("Watch on ${app.name}", color = Dx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** [app] at [name]: its web link, which the app takes when it's installed */
fun openFreeUkApp(context: android.content.Context, app: FreeUkApp, name: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(app.link(name))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(context, "Couldn't open ${app.name}", Toast.LENGTH_SHORT).show() }
}

/** A title's free UK apps from TMDB's GB watch providers, kept while the app runs */
object FreeUkAppsLookup {
    private val kept = ConcurrentHashMap<String, List<FreeUkApp>>()

    suspend fun find(title: Title): List<FreeUkApp> {
        val imdb = title.imdb?.takeIf { it.startsWith("tt") } ?: title.id.takeIf { it.startsWith("tt") } ?: return emptyList()
        kept["${title.type}:$imdb"]?.let { return it }
        val tmdb = PhoneExtras.tmdbId(title.type, imdb) ?: return emptyList()
        val providers = PhoneExtras.tmdb("/${if (title.type == "movie") "movie" else "tv"}/$tmdb/watch/providers") ?: return emptyList()
        return FreeUkApps.match(providers.optJSONObject("results")?.optJSONObject("GB")).also { kept["${title.type}:$imdb"] = it }
    }
}
