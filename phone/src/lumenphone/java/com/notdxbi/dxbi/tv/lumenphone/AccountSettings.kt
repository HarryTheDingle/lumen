package com.notdxbi.dxbi.tv.lumenphone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notdxbi.dxbi.tv.phone.Stremio
import kotlinx.coroutines.launch

/**
 * Profile → Account (iOS AccountSettingsView): the TorBox key, the stream addons by their links, approving another
 * device's sign-in code (and the devices signed in), and bringing Stremio's history and addons across again (with
 * Stremio kept in step after). Sign Out at the end.
 */
@Composable
fun AccountSettingsPage(stremio: Stremio, layout: AppLayout, bottomSpace: Dp, onBack: () -> Unit) {
    val engine = stremio.engine
    val scope = rememberCoroutineScope()
    var torBox by remember { mutableStateOf(engine.torBoxKey) }
    var addonText by remember { mutableStateOf(engine.addons.joinToString("\n")) }
    var code by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<lumos.engine.Device>>(emptyList()) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var keepsStremio by remember { mutableStateOf(engine.keepsStremio) }
    var signingOut by remember { mutableStateOf(false) }

    suspend fun loadDevices() { devices = runCatching { engine.devices() }.getOrDefault(emptyList()) }
    LaunchedEffect(Unit) { loadDevices() }
    // (the key is kept as it's left, as iOS does when its page closes)
    DisposableEffect(Unit) { onDispose { if (torBox.trim() != engine.torBoxKey) engine.torBoxKey = torBox } }

    ProfilePage("Account", layout, bottomSpace, onBack) {
        item {
            ProfileGroup(header = "TorBox", footer = "For playing torrents your addons find. Your key is at torbox.app/settings and stays on this device.") {
                row { Box(Modifier.padding(10.dp)) { ProfileField(torBox, { torBox = it }, "TorBox API key", password = true, onDone = { engine.torBoxKey = torBox }) } }
            }
        }
        item {
            ProfileGroup(header = "Stream Addons", footer = "StremThru Torz (set up with your TorBox key), Easynews+ and others, by their manifest link. Cinemeta is always on.") {
                row {
                    Box(Modifier.padding(10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF2C2C2C)).padding(14.dp)) {
                        if (addonText.isEmpty()) Text("Addon links, one per line", color = Dx.Faint, style = MaterialTheme.typography.bodyMedium)
                        BasicTextField(
                            addonText, { addonText = it },
                            textStyle = TextStyle(color = Dx.Text, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                            cursorBrush = SolidColor(Dx.Text),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                        )
                    }
                }
                link("Save Addons", chevron = false) {
                    engine.addons = addonText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    message = "Addons saved."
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
        item {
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
                            addonText = engine.addons.joinToString("\n")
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
