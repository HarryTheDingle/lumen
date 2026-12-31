package com.notdxbi.dxbi.tv.lumenphone

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notdxbi.dxbi.tv.phone.Stremio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import lumos.engine.AccountGuide
import lumos.engine.Explained

/** Something the account pages ask of the server: one at a time, and what came of it in words (iOS: Asking) */
internal class Asking(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** [what] gives the words to show when it's done (null: none) */
    fun run(what: suspend () -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            message = runCatching { what() }.getOrElse { it.message ?: "That didn't work. Try again." }
            busy = false
        }
    }
}

@Composable
internal fun rememberAsking(): Asking {
    val scope = rememberCoroutineScope()
    return remember { Asking(scope) }
}

/** What came of it, under the group it was asked in */
internal fun LazyListScope.said(asking: Asking) {
    asking.message?.let { m ->
        item { androidx.compose.foundation.text.selection.SelectionContainer { Text(m, color = Dx.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp)) } }
    }
}

/** A row with its name, and what it's for under it */
internal fun ProfileGroupScope.link(words: Explained, icon: ImageVector? = null, chevron: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) =
    link(words.title, note = words.note, icon = icon, chevron = chevron, destructive = destructive, onClick = onClick)

private enum class AccountPage { Streams, Login, Devices, Stremio }

/**
 * Profile → Account (iOS AccountSettingsView): a row for each part of it, saying what it's for, and Sign Out. The
 * owner's login also has Addons and Stremio. The words are the engine's (AccountGuide), the same as iOS.
 */
@Composable
fun AccountSettingsPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, openAddons: () -> Unit, onBack: () -> Unit) {
    val engine = stremio.engine
    val owner by engine.owner.collectAsState()
    val loginEmail by engine.loginEmail.collectAsState()
    var page by rememberSaveable { mutableStateOf<AccountPage?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    val close = { page = null }
    BackHandler(enabled = page != null, onBack = close)

    when (page) {
        AccountPage.Streams -> return StreamsKeyPage(stremio, layout, bottomSpace, close)
        AccountPage.Login -> return LoginPage(stremio, layout, bottomSpace, close)
        AccountPage.Devices -> return DevicesPage(stremio, layout, bottomSpace, close)
        AccountPage.Stremio -> return FromStremioPage(stremio, layout, bottomSpace, close)
        null -> {}
    }

    ProfilePage("Account", layout, bottomSpace, onBack) {
        item {
            ProfileGroup(footer = loginEmail?.takeIf { it.isNotEmpty() }?.let { "Signed in as $it." }) {
                link(AccountGuide.streams, Icons.Filled.VideoLibrary) { page = AccountPage.Streams }
                if (loginEmail != null) link(AccountGuide.login, Icons.Filled.Email) { page = AccountPage.Login }
                link(AccountGuide.devices, Icons.Filled.Devices) { page = AccountPage.Devices }
            }
        }
        // (only in the owner's login)
        if (owner) item {
            ProfileGroup {
                link(AccountGuide.addons, Icons.Filled.Extension) { openAddons() }
                link(AccountGuide.stremio, Icons.Filled.Sync) { page = AccountPage.Stremio }
            }
        }
        item {
            ProfileGroup(footer = AccountGuide.signOut.note) { link(AccountGuide.signOut.title, chevron = false, destructive = true) { signingOut = true } }
        }
    }

    if (signingOut) Confirm("Sign out of Lumen on this device?", AccountGuide.signOut, onDismiss = { signingOut = false }) { engine.signOut(); onBack() }
}

/** Asked before something that signs out, blocks or resets: what it does, then its button */
@Composable
internal fun Confirm(question: String, words: Explained, danger: Boolean = true, onDismiss: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Dx.Raised,
        title = { Text(question, color = Dx.Text) },
        text = { Text(words.note, color = Dx.Muted) },
        confirmButton = { ProfileTextButton(words.title, destructive = danger) { onDismiss(); onYes() } },
        dismissButton = { ProfileTextButton("Cancel", onClick = onDismiss) },
    )
}

/** Account → Streams: the TorBox key */
@Composable
private fun StreamsKeyPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val asking = rememberAsking()
    var torBox by remember { mutableStateOf(stremio.engine.torBoxKey) }
    ProfilePage(AccountGuide.streams.title, layout, bottomSpace, onBack) {
        item {
            ProfileGroup(footer = AccountGuide.streamsHelp) {
                row { Box(Modifier.padding(10.dp)) { ProfileField(torBox, { torBox = it }, "TorBox API key", password = true) } }
                link(if (asking.busy) "Setting Up…" else "Set Up Streams", chevron = false) {
                    if (torBox.isNotBlank()) asking.run { stremio.engine.setUpStreams(torBox); "Your streams are ready." }
                }
            }
        }
        said(asking)
    }
}

/** Account → Email & Password: a password to change, or a first login for an account that came from Stremio */
@Composable
private fun LoginPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val asking = rememberAsking()
    val login = engine.loginEmail.collectAsState().value.orEmpty()
    var newEmail by remember { mutableStateOf("") }
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    ProfilePage(AccountGuide.login.title, layout, bottomSpace, onBack) {
        item {
            ProfileGroup(footer = if (login.isEmpty()) "Choose the email and password you'll sign in to Lumen with." else "You sign in as $login.") {
                row {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (login.isEmpty()) ProfileField(newEmail, { newEmail = it }, "Email", keyboard = KeyboardType.Email)
                        else ProfileField(oldPassword, { oldPassword = it }, "Current password", keyboard = KeyboardType.Password, password = true)
                        ProfileField(newPassword, { newPassword = it }, "New password", keyboard = KeyboardType.Password, password = true)
                    }
                }
                link(if (login.isEmpty()) "Save Login" else "Change Password", chevron = false) {
                    if (newPassword.isNotEmpty()) asking.run {
                        if (login.isEmpty()) engine.setLogin(newEmail, newPassword) else engine.changePassword(oldPassword, newPassword)
                        oldPassword = ""; newPassword = ""
                        "Saved."
                    }
                }
            }
        }
        said(asking)
    }
}

/** Account → Devices: let one in with its code, and the ones signed in */
@Composable
private fun DevicesPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val asking = rememberAsking()
    var code by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<lumos.engine.Device>>(emptyList()) }
    suspend fun load() { runCatching { engine.devices() }.onSuccess { devices = it } }
    LaunchedEffect(Unit) { load() }
    ProfilePage(AccountGuide.devices.title, layout, bottomSpace, onBack) {
        item {
            ProfileGroup(header = "Sign In a Device", footer = AccountGuide.codeHelp) {
                row { Box(Modifier.padding(10.dp)) { ProfileField(code, { code = it.uppercase() }, "Code on the other device") } }
                link("Approve", chevron = false) {
                    if (code.trim().length >= 8) asking.run {
                        val name = engine.approveSignIn(code)
                        code = ""
                        load()
                        "$name is signed in."
                    }
                }
            }
        }
        said(asking)
        if (devices.isNotEmpty()) item {
            ProfileGroup(header = "Signed In", footer = AccountGuide.devicesHelp) {
                devices.forEach { d ->
                    if (d.current) link(d.name, value = "This one", chevron = false) {}
                    else link(d.name, value = "Sign Out", chevron = false) { asking.run { engine.signOut(d); load(); null } }
                }
            }
        }
    }
}

/** Account → Stremio, only in the owner's login: history and addons brought across, and the two kept in step */
@Composable
private fun FromStremioPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val asking = rememberAsking()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var keepsStremio by remember { mutableStateOf(engine.keepsStremio) }
    ProfilePage(AccountGuide.stremio.title, layout, bottomSpace, onBack) {
        if (keepsStremio) item {
            ProfileGroup(footer = AccountGuide.keepStremio.note) {
                toggle(AccountGuide.keepStremio.title, on = true) { if (!it) { engine.stopKeepingStremio(); keepsStremio = false } }
            }
        }
        item {
            ProfileGroup(header = "Bring from Stremio", footer = AccountGuide.stremioHelp) {
                row {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileField(email, { email = it }, "Stremio email", keyboard = KeyboardType.Email)
                        ProfileField(password, { password = it }, "Stremio password", keyboard = KeyboardType.Password, password = true)
                    }
                }
                link(if (asking.busy) "Bringing Your History Across…" else "Bring My History and Addons Across", chevron = false) {
                    if (email.isNotBlank() && password.isNotEmpty()) asking.run {
                        val (titles, addons) = engine.importStremio(email, password)
                        password = ""
                        keepsStremio = true
                        "Done: $titles titles and $addons stream addon${if (addons == 1) "" else "s"} from Stremio."
                    }
                }
            }
        }
        said(asking)
    }
}
