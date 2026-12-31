package com.notdxbi.dxbi.tv.lumenphone

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.Stremio
import lumos.engine.AccountGuide
import lumos.engine.ManagedAccount

/**
 * Profile → Manage Accounts, only in the owner's login (iOS ManageAccountsView): who's asked to join, and everyone who
 * has, by their email. Each opens a page of what can be done; the AIOStreams template is a page of its own. The server
 * refuses all of it to anyone else.
 */
@Composable
fun ManageAccountsPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    var accounts by remember { mutableStateOf<List<ManagedAccount>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<ManagedAccount?>(null) }
    var template by remember { mutableStateOf(false) }

    suspend fun load() {
        runCatching { engine.accounts() }.onSuccess { accounts = it; problem = null }.onFailure { problem = it.message ?: "Couldn't load the accounts." }
    }
    // (again on coming back from someone's page, where they may have been let in or blocked)
    LaunchedEffect(picked == null) { if (picked == null) load() }
    val close = { picked = null; template = false }
    BackHandler(enabled = picked != null || template, onBack = close)

    picked?.let { return ManagedAccountPage(stremio, it, layout, bottomSpace, close) }
    if (template) return StreamsTemplatePage(stremio, layout, bottomSpace, close)

    ProfilePage("Manage Accounts", layout, bottomSpace, onBack) {
        problem?.let { item { Text(it, color = Dx.Text, modifier = Modifier.padding(horizontal = 16.dp)) } }
        val all = accounts
        if (all == null) { if (problem == null) item { Text("Loading…", color = Dx.Muted, modifier = Modifier.padding(horizontal = 16.dp)) } }
        else {
            val now = System.currentTimeMillis()
            val asking = all.filter { it.status == "waiting" }
            item {
                ProfileGroup(header = "Waiting for You", footer = AccountGuide.waiting) {
                    if (asking.isEmpty()) link("No Requests", chevron = false) {}
                    asking.forEach { a -> link(a.title, note = a.note(now)) { picked = a } }
                }
            }
            item {
                ProfileGroup(header = "Accounts", footer = AccountGuide.accounts) {
                    all.filter { it.status != "waiting" }.forEach { a ->
                        link(a.title, note = a.note(now), value = if (a.owner) "You" else if (a.status == "blocked") "Blocked" else if (a.shared) "Your Streams" else null, chevron = !a.owner) { if (!a.owner) picked = a }
                    }
                }
            }
        }
        item { ProfileGroup { link(AccountGuide.everyone) { template = true } } }
    }
}

/** One person on Manage Accounts: what the owner can do about them, each with what it does */
@Composable
private fun ManagedAccountPage(stremio: Stremio, picked: ManagedAccount, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val asking = rememberAsking()
    var a by remember { mutableStateOf(picked) }
    var blocking by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }

    suspend fun again() { engine.accounts().firstOrNull { it.account == a.account }?.let { a = it } }
    fun set(status: String, done: String) = asking.run { engine.setAccount(a.account, status); again(); done }
    fun share(on: Boolean) = asking.run {
        engine.shareStreams(a.account, on)
        again()
        if (on) "${a.title} has your streams." else "${a.title} no longer has your streams."
    }

    ProfilePage("Account", layout, bottomSpace, onBack) {
        item { ProfileGroup { link(a.title, note = a.note(System.currentTimeMillis()), chevron = false) {} } }
        said(asking)
        item {
            ProfileGroup(footer = if (a.status == "ok" && !a.login) AccountGuide.noLogin else null) {
                when (a.status) {
                    "waiting" -> {
                        link(AccountGuide.approve, chevron = false) { set("ok", "${a.title} is in.") }
                        link(AccountGuide.decline, chevron = false, destructive = true) { asking.run { engine.setAccount(a.account, "declined"); onBack(); null } }
                    }
                    "blocked" -> link(AccountGuide.unblock, chevron = false) { set("ok", "${a.title} can use Lumen again.") }
                    else -> {
                        if (a.shared) link(AccountGuide.unshare, chevron = false) { share(false) } else link(AccountGuide.share, chevron = false) { share(true) }
                        if (a.login) link(AccountGuide.reset, chevron = false) { resetting = true }
                        link(AccountGuide.block, chevron = false, destructive = true) { blocking = true }
                    }
                }
            }
        }
    }

    if (blocking) Confirm("Block ${a.title}?", AccountGuide.block, onDismiss = { blocking = false }) { set("blocked", "${a.title} is blocked.") }
    if (resetting) Confirm("Reset the password for ${a.title}?", AccountGuide.reset, danger = false, onDismiss = { resetting = false }) {
        asking.run { "New password for ${a.title}: ${engine.resetPassword(a.account)}" }
    }
}

/** Manage Accounts → Streams for Everyone: the owner's AIOStreams configuration that everyone's are copied from */
@Composable
private fun StreamsTemplatePage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val asking = rememberAsking()
    var isSet by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var uuid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var accessKey by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { runCatching { engine.streamsTemplate() }.onSuccess { isSet = it.set; url = it.url; uuid = it.uuid } }
    ProfilePage(AccountGuide.everyone.title, layout, bottomSpace, onBack) {
        item {
            ProfileGroup(header = "AIOStreams", footer = AccountGuide.templateHelp) {
                row {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileField(url, { url = it }, "https:// address", keyboard = KeyboardType.Uri)
                        ProfileField(uuid, { uuid = it }, "Configuration UUID")
                        ProfileField(password, { password = it }, if (isSet) "Password (saved)" else "Configuration password", keyboard = KeyboardType.Password, password = true)
                        ProfileField(accessKey, { accessKey = it }, "Access key, if yours needs one", keyboard = KeyboardType.Password, password = true)
                    }
                }
                link(if (asking.busy) "Checking…" else "Check and Save", chevron = false) {
                    asking.run {
                        val t = engine.setStreamsTemplate(url, uuid, password, accessKey)
                        isSet = t.set; url = t.url; uuid = t.uuid; password = ""; accessKey = ""
                        "AIOStreams is set up."
                    }
                }
            }
        }
        said(asking)
    }
}
