package com.notdxbi.dxbi.tv.lumen

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import com.notdxbi.dxbi.tv.phone.Stremio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.notdxbi.dxbi.tv.phone.Engine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lumos.engine.PendingSignIn

/** A QR code drawn here (no picture service is told the code), white with a quiet edge */
@Composable
private fun Qr(text: String?, size: androidx.compose.ui.unit.Dp, what: String) {
    val picture = remember(text) {
        text?.let {
            runCatching {
                val m = com.google.zxing.qrcode.QRCodeWriter().encode(it, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
                android.graphics.Bitmap.createBitmap(m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888).apply {
                    for (y in 0 until m.height) for (x in 0 until m.width) setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size).background(Color.White, RoundedCornerShape(20.dp)).padding(18.dp)) {
        picture?.let { Image(it, contentDescription = what, modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
}

@Composable
private fun CodeText(code: String?) =
    Text(code ?: "· · · ·", style = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp, color = Color.White, fontFeatureSettings = "tnum"))

/**
 * Lit from its own focus rather than the Button's: focused the moment its screen opens, the Button isn't listening yet
 * and stays dark (Mi Box, 3.15.0's test)
 */
@Composable
private fun WhiteButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var lit by remember { mutableStateOf(false) }
    val container = if (lit) Color.White else Color.White.copy(alpha = 0.12f)
    val content = if (lit) Color.Black else Color.White
    Button(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { lit = it.hasFocus }.then(modifier),
        colors = ButtonDefaults.colors(containerColor = container, contentColor = content, focusedContainerColor = container, focusedContentColor = content),
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * Signing this TV in, with one Lumen login and one code:
 *  - the code opens Lumen's own page on a phone, to sign in or ask for an account there (a signed-in Lumen app can also
 *    let the TV in with the same code: Profile → Account → Sign In a Device)
 *  - or the same email and password typed here
 * A new account waits here until it's approved, then carries on by itself.
 */
@Composable
fun LumosSignIn(stremio: Stremio) {
    val engine = stremio.engine
    val waiting by engine.waiting.collectAsState()
    val turnedDown by engine.waitingProblem.collectAsState()
    if (waiting) { WaitingToJoin(engine); return }
    var pending by remember { mutableStateOf<PendingSignIn?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    LaunchedEffect(Unit) {
        while (true) {
            val made = runCatching { engine.startSignIn() }.getOrNull()
            pending = made
            if (made == null) { status = "Can't connect to Lumen. Check your connection."; delay(15_000); continue }
            if (status?.startsWith("Can't connect") == true) status = null
            val until = System.currentTimeMillis() + 9 * 60_000
            while (System.currentTimeMillis() < until) {
                delay(3_000)
                if (busy) continue
                val session = runCatching { engine.pollSignIn(made) }.getOrNull() ?: continue
                engine.signedIn(session)
                return@LaunchedEffect
            }
        }
    }

    Row(Modifier.fillMaxSize().background(Dx.Background), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Logo(90.dp)
            Text("Sign in to Lumen", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Scan the code with your phone to sign in or create an account. Or type your email and password here.", fontSize = 15.sp, lineHeight = 22.sp, color = Dx.Muted)
            Field("Email", email, { email = it }, KeyboardType.Email, Modifier.focusRequester(first), downWhenDone = true)
            Field("Password", password, { password = it }, KeyboardType.Password, downWhenDone = true)
            (status ?: turnedDown)?.let { Text(it, fontSize = 15.sp, color = Color.White) }
            WhiteButton(if (busy) "Signing in…" else "Sign In", {
                if (!busy && email.isNotBlank() && password.isNotEmpty()) {
                    busy = true
                    status = null
                    scope.launch {
                        runCatching { engine.signIn(email, password) }.onFailure { status = it.message ?: "That didn't work. Try again." }
                        busy = false
                    }
                }
            })
        }
        Spacer(Modifier.width(88.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val url = pending?.let { engine.signInPage(it.code) }
            Qr(url, 240.dp, "QR code to sign in on your phone")
            Text("Your phone shows this code", fontSize = 13.sp, color = Dx.Muted)
            CodeText(pending?.code)
        }
    }
}

/** A new account, asked for and not approved yet */
@Composable
private fun WaitingToJoin(engine: Engine) {
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { back.requestFocus() } }
    Column(Modifier.fillMaxSize().background(Dx.Background), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(90.dp)
        Text("Waiting to be approved", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Your request has been sent. This TV carries on by itself once it's approved.", fontSize = 15.sp, color = Dx.Muted)
        Spacer(Modifier.height(8.dp))
        WhiteButton("Use Another Account", { engine.stopWaiting() }, Modifier.focusRequester(back))
    }
}

/** Streams from a TorBox key, pasted on a phone (nobody types a key with a remote): the server does the rest */
@Composable
fun StreamsSetup(stremio: Stremio) {
    val engine = stremio.engine
    var made by remember { mutableStateOf<lumos.engine.WebCode?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val skip = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { skip.requestFocus() } }
    androidx.activity.compose.BackHandler { engine.closeStreamsSetup() }
    LaunchedEffect(Unit) {
        while (true) {
            val code = runCatching { engine.startStreamsSetup() }.getOrNull()
            made = code
            if (code == null) { status = "Can't connect to Lumen. Check your connection."; delay(15_000); continue }
            status = null
            val until = System.currentTimeMillis() + 9 * 60_000
            while (System.currentTimeMillis() < until) {
                delay(4_000)
                if (runCatching { engine.streamsArrived(code.code) }.getOrDefault(false)) {
                    status = "Your streams are ready."
                    delay(1_500)
                    engine.closeStreamsSetup()
                    return@LaunchedEffect
                }
            }
        }
    }
    Row(Modifier.fillMaxSize().background(Dx.Background), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Set up your streams", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Scan the code with your phone and paste your TorBox API key. Lumen does the rest, and this TV carries on by itself.", fontSize = 15.sp, lineHeight = 22.sp, color = Dx.Muted)
            status?.let { Text(it, fontSize = 15.sp, color = Color.White) }
            Spacer(Modifier.height(4.dp))
            WhiteButton("Not Now", { engine.closeStreamsSetup() }, Modifier.focusRequester(skip))
        }
        Spacer(Modifier.width(88.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Qr(made?.url, 240.dp, "QR code to add your TorBox key on your phone")
            Text("Your phone shows this code", fontSize = 13.sp, color = Dx.Muted)
            CodeText(made?.code)
        }
    }
}

/**
 * Settings → Bring from Stremio (the owner's login only): the TV's stream addons and Stremio history, brought across with Stremio's own link code (scanned
 * or entered on a phone, as Lumen TV's sign-in does), so nothing is typed with the remote. Stremio is kept in step
 * from then on while Lumen's still in use.
 */
@Composable
fun LumosAddons(stremio: Stremio) {
    val engine = stremio.engine
    var link by remember { mutableStateOf<Stremio.LinkCode?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val skip = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { skip.requestFocus() } }
    LaunchedEffect(Unit) {
        while (true) {
            val made = stremio.linkCreate()
            link = made
            if (made == null) { status = "Can't connect to Stremio. Trying again…"; delay(15_000); continue }
            val until = System.currentTimeMillis() + 4 * 60_000
            while (System.currentTimeMillis() < until) {
                delay(3_000)
                val key = stremio.linkRead(made.code) ?: continue
                status = "Bringing your addons and history across…"
                val result = runCatching { engine.importStremio(key) }
                result.onSuccess { (titles, addons) ->
                    status = "Done: $addons stream addon${if (addons == 1) "" else "s"} and $titles titles."
                    delay(2_000)
                    engine.bringing.value = false
                    return@LaunchedEffect
                }
                status = result.exceptionOrNull()?.message ?: "That didn't work. Try again."
            }
        }
    }

    Row(Modifier.fillMaxSize().background(Dx.Background), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Column(Modifier.width(380.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Scan with your phone", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            androidx.compose.foundation.layout.Box(Modifier.size(260.dp).background(Color.White, RoundedCornerShape(Dx.RPanel)).padding(14.dp)) {
                link?.let { AsyncImage(model = it.qrUrl, contentDescription = "QR code to sign in to Stremio", modifier = Modifier.fillMaxSize()) }
            }
            Text("or go to link.stremio.com and enter", fontSize = 14.sp, color = Dx.Muted)
            Text(link?.code ?: "· · · ·", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 8.sp)
        }
        Spacer(Modifier.width(72.dp))
        Column(Modifier.width(440.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Logo(90.dp)
            Text("Your addons and history from Stremio", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center)
            Text(
                "Sign in to Stremio on your phone with this code. Your stream addons, Continue Watching and watched titles come across, and what you watch here goes back to Stremio. Your password never touches this TV.",
                fontSize = 14.sp, color = Dx.Muted, textAlign = TextAlign.Center,
            )
            status?.let { Text(it, fontSize = 15.sp, color = Color.White, textAlign = TextAlign.Center) }
            WhiteButton("Cancel", { engine.bringing.value = false }, Modifier.focusRequester(skip))
        }
    }
}
