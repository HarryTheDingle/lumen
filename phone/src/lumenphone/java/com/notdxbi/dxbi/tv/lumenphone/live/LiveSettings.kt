package com.notdxbi.dxbi.tv.lumenphone.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.live.LiveTvStore
import com.notdxbi.dxbi.tv.lumenphone.AppLayout
import com.notdxbi.dxbi.tv.lumenphone.Dx
import kotlinx.coroutines.launch
import lumos.iptv.IptvSource

@Composable
private fun SettingRow(title: String, detail: String? = null, trailing: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Dx.Text, style = MaterialTheme.typography.bodyLarge)
            if (!detail.isNullOrBlank()) Text(detail, color = Dx.Muted, style = MaterialTheme.typography.bodySmall)
        }
        trailing?.invoke()
    }
}

@Composable
private fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) = Switch(
    on, onChange,
    colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black, uncheckedTrackColor = Color(0xFF3A3A3C), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent),
)

@Composable
internal fun LiveSettings(store: LiveTvStore, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sources by store.sources.collectAsState()
    val reports by store.sourceReports.collectAsState()
    val prefs by store.prefs.collectAsState()
    val ui by store.uiState.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<IptvSource?>(null) }
    if (adding) { AddProvider(store, layout, bottomSpace, onDone = { adding = false }); return }
    androidx.activity.compose.BackHandler(onBack = onBack)

    Column(Modifier.fillMaxSize().background(Dx.Background).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(onClick = onBack).padding(12.dp)) { Icon(Icons.Filled.ArrowBack, "Back", tint = Dx.Text) }
            Text("Live TV Providers", color = Dx.Text, style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomSpace + 24.dp)) {
            item { SectionTitle("Providers") }
            item {
                Text("Your account's: added here or on the TV, they're on every device you're signed in on.", color = Dx.Muted,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = Dx.Gutter).padding(bottom = 6.dp))
            }
            items(sources, key = { it.id }) { s ->
                val r = reports.firstOrNull { it.sourceId == s.id }
                val info = r?.accountInfo
                SettingRow(
                    s.name,
                    listOfNotNull(
                        lumos.iptv.ProviderForm.describe(s),
                        when { !s.enabled -> "Off"; r == null -> null; r.success -> "${r.streamCount} channels"; else -> r.error ?: "Couldn't load" },
                        info?.let { "${it.activeConnections}/${it.maxConnections} connections" },
                        info?.expiresAtMs?.let { "expires " + java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.UK).format(java.util.Date(it)) },
                    ).joinToString(" · "),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Toggle(s.enabled) { on -> scope.launch { store.toggleSource(s.id, on) } }
                            Box(Modifier.clickable { removing = s }.padding(10.dp)) { Icon(Icons.Filled.Delete, "Remove ${s.name}", tint = Dx.Muted) }
                        }
                    },
                )
            }
            item { SettingRow("Add a Provider", "Xtream login, M3U link or Stalker portal", onClick = { adding = true }) }
            item { SettingRow("Refresh Channels and Guide", if (ui.refreshing) "Refreshing…" else null, onClick = { store.refreshAll(forceEpg = true) }) }
            item { SectionTitle("Channels") }
            item { SettingRow("Show channels from other countries", "Off keeps the guide to UK and Irish channels", trailing = { Toggle(prefs.showNonUk) { store.setShowNonUk(it) } }) }
            item { SectionTitle("Sports") }
            item { SettingRow("Hide scores", "No spoilers on the Sports page", trailing = { Toggle(prefs.hideSportsScores) { store.setHideSportsScores(it) } }) }
        }
    }
    removing?.let { s ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { removing = null }, containerColor = Color(0xFF2A2A2A),
            title = { Text("Remove ${s.name}?", color = Dx.Text) },
            text = { Text("Its channels go from Live TV on every device signed in to your account.", color = Dx.Muted) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { removing = null; scope.launch { store.removeSource(s.id) } }) { Text("Remove", color = Dx.Problem) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { removing = null }) { Text("Cancel", color = Dx.Text) } },
        )
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, password: Boolean = false, multiline: Boolean = false, type: KeyboardType = KeyboardType.Text) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(label, color = Dx.Muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 4.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Dx.Raised).padding(horizontal = 14.dp, vertical = 12.dp)) {
            BasicTextField(
                value, onChange, singleLine = !multiline, minLines = if (multiline) 4 else 1,
                textStyle = TextStyle(color = Color.White, fontSize = 16.sp), cursorBrush = SolidColor(Color.White),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else type),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private enum class ProviderType(val key: String, val label: String) { Xtream("xtream", "Xtream login"), M3u("m3u", "M3U link"), Stalker("stalker", "Stalker portal") }

/** Adding an IPTV provider: paste the message it sent and the form fills itself (the engine reads it), or type it in */
@Composable
internal fun AddProvider(store: LiveTvStore, layout: AppLayout, bottomSpace: Dp, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(ProviderType.Xtream) }
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var m3u by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var portal by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var conns by remember { mutableStateOf("1") }
    var paste by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(onBack = onDone)

    fun read(t: String) {
        paste = t
        val f = lumos.iptv.ProviderForm.read(t)
        ProviderType.entries.firstOrNull { it.key == f["type"] }?.let { type = it }
        f["server"]?.let { server = it }; f["username"]?.let { user = it }; f["password"]?.let { pass = it }
        f["playlist"]?.let { m3u = it }; f["guide"]?.let { epg = it }
        f["portal"]?.let { portal = it }; f["mac"]?.let { mac = it }; f["connections"]?.let { conns = it }
    }
    val fields = mapOf("type" to type.key, "name" to name, "server" to server, "username" to user, "password" to pass,
        "playlist" to m3u, "guide" to epg, "portal" to portal, "mac" to mac, "connections" to conns)
    val ready = lumos.iptv.ProviderForm.ready(fields)
    Column(Modifier.fillMaxSize().background(Dx.Background).windowInsetsPadding(WindowInsets.statusBars).verticalScroll(rememberScrollState()).padding(horizontal = layout.gutter)) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable { onDone() }.padding(end = 12.dp, top = 8.dp, bottom = 8.dp)) { Icon(Icons.Filled.ArrowBack, "Back", tint = Dx.Text) }
            Text("Add a Provider", color = Dx.Text, style = MaterialTheme.typography.headlineMedium)
        }
        Text("Paste the login message your IPTV provider sent and Lumen fills the rest in. It's added to your account, so your TV and other devices get it too.",
            color = Dx.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
        Field("Paste the message here", paste, ::read, multiline = true)
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ProviderType.entries.forEach { LiveChip(it.label, type == it, { type = it }) } }
        Field("Name (optional)", name, { name = it })
        when (type) {
            ProviderType.Xtream -> { Field("Server", server, { server = it }, type = KeyboardType.Uri); Field("Username", user, { user = it }); Field("Password", pass, { pass = it }, password = true) }
            ProviderType.M3u -> { Field("Playlist link", m3u, { m3u = it }, type = KeyboardType.Uri); Field("Guide (XMLTV) link, optional", epg, { epg = it }, type = KeyboardType.Uri) }
            ProviderType.Stalker -> { Field("Portal link", portal, { portal = it }, type = KeyboardType.Uri); Field("MAC address", mac, { mac = it.uppercase() }) }
        }
        Field("Screens it allows at once", conns, { conns = it.filter(Char::isDigit).take(2) }, type = KeyboardType.Number)
        error?.let { Text(it, color = Dx.Problem, modifier = Modifier.padding(bottom = 8.dp)) }
        LiveButton(if (saving) "Adding…" else "Add Provider", Modifier.fillMaxWidth(), primary = ready && !saving, onClick = {
            if (!ready || saving) return@LiveButton
            when (val made = lumos.iptv.ProviderForm.build(fields)) {
                is lumos.iptv.ProviderForm.Result.Problem -> error = made.message
                is lumos.iptv.ProviderForm.Result.Made -> {
                    saving = true; error = null
                    scope.launch {
                        val failed = runCatching { store.addSource(made.source) }.exceptionOrNull()
                        saving = false
                        if (failed != null) error = "Couldn't add it: ${failed.message}" else onDone()
                    }
                }
            }
        })
        Spacer(Modifier.height(bottomSpace + 24.dp))
    }
}
