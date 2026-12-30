package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.Stremio
import kotlinx.coroutines.launch
import lumos.engine.ManagedAccount

/**
 * Profile → Manage Accounts, only in the owner's login (iOS ManageAccountsView): who's asked to join, everyone who has,
 * and the AIOStreams template their streams are copied from. The server refuses all of it to anyone else.
 */
@Composable
fun ManageAccountsPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf<List<ManagedAccount>?>(null) }
    var picked by remember { mutableStateOf<ManagedAccount?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var isSet by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var uuid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var accessKey by remember { mutableStateOf("") }

    suspend fun load() {
        runCatching { engine.accounts() }.onSuccess { accounts = it }.onFailure { message = it.message ?: "Couldn't load the accounts." }
    }
    LaunchedEffect(Unit) {
        load()
        runCatching { engine.streamsTemplate() }.onSuccess { isSet = it.set; url = it.url; uuid = it.uuid }
    }
    fun act(done: String?, what: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            message = runCatching { what(); done }.getOrElse { it.message ?: "That didn't work. Try again." }
            load()
            busy = false
        }
    }

    ProfilePage("Manage Accounts", layout, bottomSpace, onBack) {
        message?.let { m -> item { Text(m, color = Dx.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp)) } }
        val all = accounts
        if (all == null) item { Text("Loading…", color = Dx.Muted, modifier = Modifier.padding(horizontal = 16.dp)) }
        else {
            val asking = all.filter { it.status == "waiting" }
            item {
                ProfileGroup(header = "Waiting for You", footer = if (asking.isEmpty()) "New requests to join show here." else null) {
                    if (asking.isEmpty()) link("No requests", chevron = false) {}
                    asking.forEach { a -> link(a.title, note = a.note, value = "Review") { picked = a } }
                }
            }
            item {
                ProfileGroup(header = "Accounts") {
                    all.filter { it.status != "waiting" }.forEach { a ->
                        link(a.title, note = a.note.ifEmpty { null }, value = if (a.owner) "You" else if (a.status == "blocked") "Blocked" else if (a.shared) "Your streams" else null, chevron = !a.owner) { if (!a.owner) picked = a }
                    }
                }
            }
        }
        item {
            ProfileGroup(
                header = "AIOStreams",
                footer = "Everyone's streams are a copy of this configuration with their own TorBox key. Save one on your AIOStreams with your addons, filters and sorting. Your own debrid keys are never copied, but anything typed into an addon's own options is.",
            ) {
                row {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileField(url, { url = it }, "https:// address", keyboard = KeyboardType.Uri)
                        ProfileField(uuid, { uuid = it }, "Configuration UUID")
                        ProfileField(password, { password = it }, if (isSet) "Password (saved)" else "Configuration password", keyboard = KeyboardType.Password, password = true)
                        ProfileField(accessKey, { accessKey = it }, "Access key, if yours needs one", keyboard = KeyboardType.Password, password = true)
                    }
                }
                link(if (busy) "Checking…" else "Check and Save", chevron = false) {
                    act("AIOStreams is set up.") {
                        val t = engine.setStreamsTemplate(url, uuid, password, accessKey)
                        isSet = t.set; url = t.url; uuid = t.uuid; password = ""; accessKey = ""
                    }
                }
            }
        }
    }

    picked?.let { a ->
        val close = { picked = null }
        @Composable fun choice(text: String, danger: Boolean = false, onClick: () -> Unit) =
            TextButton(onClick = { close(); onClick() }) { Text(text, color = if (danger) Dx.Problem else Dx.Text) }
        AlertDialog(
            onDismissRequest = close,
            containerColor = Dx.Raised,
            title = { Text(a.title, color = Dx.Text) },
            text = { Text(if (a.status == "waiting") "${a.email.orEmpty()}\nLet them use Lumen?" else a.note.ifEmpty { "Lumen account" }, color = Dx.Muted) },
            confirmButton = {
                when (a.status) {
                    "waiting" -> choice("Approve") { act("${a.title} is in.") { engine.setAccount(a.account, "ok") } }
                    "blocked" -> choice("Unblock") { act("${a.title} can use Lumen again.") { engine.setAccount(a.account, "ok") } }
                    else -> choice("Block", danger = true) { act("${a.title} is blocked.") { engine.setAccount(a.account, "blocked") } }
                }
            },
            dismissButton = {
                if (a.status == "waiting") choice("Decline", danger = true) { act("Request declined.") { engine.setAccount(a.account, "declined") } }
                else Column {
                    if (a.status == "ok" && a.shared) choice("Stop Sharing My Streams") { act("${a.title} no longer has your streams.") { engine.shareStreams(a.account, false) } }
                    else if (a.status == "ok") choice("Share My Streams") { act("${a.title} has your streams.") { engine.shareStreams(a.account, true) } }
                    if (a.email != null) choice("Reset Password") {
                    if (!busy) { busy = true; scope.launch {
                        message = runCatching { "New password for ${a.title}: ${engine.resetPassword(a.account)}" }.getOrElse { it.message ?: "That didn't work. Try again." }
                        busy = false
                    } }
                    }
                }
            },
        )
    }
}
