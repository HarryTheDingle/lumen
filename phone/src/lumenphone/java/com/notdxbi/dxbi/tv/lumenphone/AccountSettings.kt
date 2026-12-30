package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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

/**
 * Profile → Account (iOS AccountSettingsView): streams from a TorBox key, the Lumen login, and approving another device's
 * sign-in code (and the devices signed in). The owner's login also has the Addons page, and bringing Stremio
 * across again. Sign Out at the end.
 */
@Composable
fun AccountSettingsPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, openAddons: () -> Unit, onBack: () -> Unit) {
    val engine = stremio.engine
    val scope = rememberCoroutineScope()
    var torBox by remember { mutableStateOf(engine.torBoxKey) }
    var code by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<lumos.engine.Device>>(emptyList()) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var keepsStremio by remember { mutableStateOf(engine.keepsStremio) }
    val owner by engine.owner.collectAsState()
    val loginEmail by engine.loginEmail.collectAsState()
    var settingUp by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var signingOut by remember { mutableStateOf(false) }

    suspend fun loadDevices() { devices = runCatching { engine.devices() }.getOrDefault(emptyList()) }
    LaunchedEffect(Unit) { loadDevices() }

    ProfilePage("Account", layout, bottomSpace, onBack) {
        item {
            ProfileGroup(header = "Streams", footer = "Your key is at torbox.app/settings. Paste it and Lumen sets up your streams with it, or changes the key they use.") {
                row { Box(Modifier.padding(10.dp)) { ProfileField(torBox, { torBox = it }, "TorBox API key", password = true) } }
                link(if (settingUp) "Setting Up…" else "Set Up Streams", chevron = false) {
                    if (torBox.isBlank() || busy) return@link
                    busy = true
                    settingUp = true
                    scope.launch {
                        message = runCatching { engine.setUpStreams(torBox); "Your streams are ready." }.getOrElse { it.message ?: "That didn't work. Try again." }
                        settingUp = false
                        busy = false
                    }
                }
            }
        }
        // (the login: a password to change, or a first one for an account that came from Stremio)
        loginEmail?.let { login ->
            item {
                ProfileGroup(
                    header = "Lumen Login",
                    footer = if (login.isEmpty()) "Choose the email and password you'll sign in to Lumen with." else "You sign in as $login.",
                ) {
                    row {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (login.isEmpty()) ProfileField(newEmail, { newEmail = it }, "Email", keyboard = KeyboardType.Email)
                            else ProfileField(oldPassword, { oldPassword = it }, "Current password", keyboard = KeyboardType.Password, password = true)
                            ProfileField(newPassword, { newPassword = it }, "New password", keyboard = KeyboardType.Password, password = true)
                        }
                    }
                    link(if (login.isEmpty()) "Save Login" else "Change Password", chevron = false) {
                        if (busy || newPassword.isEmpty()) return@link
                        busy = true
                        scope.launch {
                            message = runCatching {
                                if (login.isEmpty()) engine.setLogin(newEmail, newPassword) else engine.changePassword(oldPassword, newPassword)
                                oldPassword = ""; newPassword = ""
                                "Saved."
                            }.getOrElse { it.message ?: "That didn't work. Try again." }
                            busy = false
                        }
                    }
                }
            }
        }
        item {
            ProfileGroup(header = "Sign In a Device") {
                row { Box(Modifier.padding(10.dp)) { ProfileField(code, { code = it.uppercase() }, "Code shown on the other device") } }
                link("Approve", chevron = false) {
                    if (code.trim().length < 8 || busy) return@link
                    busy = true
                    scope.launch {
                        message = runCatching { "${engine.approveSignIn(code)} is signed in." }.getOrElse { it.message ?: "That code didn't work." }
                        code = ""
                        loadDevices()
                        busy = false
                    }
                }
                devices.forEach { d ->
                    if (d.current) link(d.name + " (this one)", chevron = false) {}
                    else link(d.name, value = "Sign Out", chevron = false) { scope.launch { runCatching { engine.signOut(d) }; loadDevices() } }
                }
            }
        }
        // (only in the owner's login)
        if (owner) item { ProfileGroup(header = "Addons") { link("Addons", note = "Add or remove addons by their link") { openAddons() } } }
        if (owner) item {
            ProfileGroup(
                header = "From Lumen and Stremio",
                footer = "Your stream addons, Lumen profiles, Continue Watching, watched titles and library come into Lumen. While you still use Lumen, what you watch here goes to Stremio and what you watch in Lumen comes back. Your password isn't kept.",
            ) {
                row {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileField(email, { email = it }, "Stremio email", keyboard = KeyboardType.Email)
                        ProfileField(password, { password = it }, "Stremio password", keyboard = KeyboardType.Password, password = true)
                    }
                }
                link("Bring My History and Addons Across", chevron = false) {
                    if (email.isBlank() || password.isEmpty() || busy) return@link
                    busy = true
                    message = "Bringing your history across…"
                    scope.launch {
                        message = runCatching {
                            val (titles, addons) = engine.importStremio(email, password)
                            password = ""
                            keepsStremio = true
                            "Done: $titles titles and $addons stream addon${if (addons == 1) "" else "s"} from Stremio."
                        }.getOrElse { it.message ?: "Stremio didn't answer." }
                        busy = false
                    }
                }
                if (keepsStremio) toggle("Keep Stremio in Step", on = true) { if (!it) { engine.stopKeepingStremio(); keepsStremio = false } }
            }
        }
        message?.let { m -> item { Text(m, color = Dx.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp)) } }
        item {
            ProfileGroup {
                link("Sign Out", chevron = false, destructive = true) {
                    if (signingOut) { stremio.engine.signOut(); onBack() } else { signingOut = true; message = "Press Sign Out again to sign this phone out." }
                }
            }
        }
    }
}
