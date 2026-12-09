package com.notdxbi.dxbi.tv.lumenphone

import android.content.Context
import com.notdxbi.dxbi.tv.phone.Addon
import com.notdxbi.dxbi.tv.phone.Christmas
import com.notdxbi.dxbi.tv.phone.Discover
import com.notdxbi.dxbi.tv.phone.SavedAccount
import com.notdxbi.dxbi.tv.phone.Stremio
import com.notdxbi.dxbi.tv.phone.Engine
import com.notdxbi.dxbi.tv.phone.ListRow
import com.notdxbi.dxbi.tv.phone.Title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

// What Lumen 2's phone screens asked of their Stremio.kt that Lumen 3's shared one (tv/src/shared) doesn't have, as
// extensions in the screens' own package so the screens stay unchanged copies (the types are in phone/PhoneStremio.kt).
// Stremio's several accounts on one device and its guest mode are gone in Lumen 3 (one Lumen account, signed in with
// Stremio, with its profiles), as on the TV and the iPhone; the rest are filled in batch by batch (PORTING.md).

private object PhoneSide {
    val none = MutableStateFlow(false)
    val noAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val noAccountId = MutableStateFlow<String?>(null)
    val noRemoteAddons = MutableStateFlow<JSONObject?>(null)
}

// Accounts: one Lumen account
val Stremio.accounts: StateFlow<List<SavedAccount>> get() = PhoneSide.noAccounts
val Stremio.addingAccount: StateFlow<Boolean> get() = PhoneSide.none
val Stremio.guest: MutableStateFlow<Boolean> get() = PhoneSide.none
val Stremio.swapping: StateFlow<Boolean> get() = PhoneSide.none
/** Whose taste and Home are read (Lumen 2: the Stremio account): the signed-in account's email */
val Stremio.currentAccountId: StateFlow<String?> get() = PhoneSide.noAccountId.also { flow ->
    account.value?.takeIf { it.signedIn }?.let { flow.value = it.email }
}
fun Stremio.switchAccount(@Suppress("UNUSED_PARAMETER") id: String?) {}
fun Stremio.beginAddAccount() {}
fun Stremio.cancelAddAccount() {}
fun Stremio.forgetAccount(@Suppress("UNUSED_PARAMETER") id: String) {}
fun Stremio.continueAsGuest() {}

/** Sign in with a Stremio email and password, as the TV does: joins that Stremio account's Lumen account. A problem to show, or null */
suspend fun Stremio.signIn(email: String, password: String): String? =
    runCatching { engine.signInWithStremio(email, password) }.exceptionOrNull()?.let { it.message ?: "That email and password didn't work." }

// Playing in another app (VLC, MX Player…): kept on the phone, as Lumen 2 did
val Stremio.playInOtherApp: StateFlow<Boolean> get() = PhoneAppContext.playInOtherApp
fun Stremio.setPlayInOtherApp(on: Boolean) {
    PhoneAppContext.playInOtherApp.value = on
    PhoneAppContext.get()?.getSharedPreferences("phone-cache", Context.MODE_PRIVATE)?.edit()?.putBoolean("playInOtherApp", on)?.apply()
}

/** The app, for what's kept on the phone (Phone.attach sets it as the app starts) */
object PhoneAppContext {
    private var app: Context? = null
    val playInOtherApp = MutableStateFlow(false)
    fun set(context: Context) {
        app = context.applicationContext
        playInOtherApp.value = context.getSharedPreferences("phone-cache", Context.MODE_PRIVATE).getBoolean("playInOtherApp", false)
    }
    fun get() = app
}

// Addons from the catalog (Lumen 2: Stremio's community list): batch 2
val Stremio.remoteAddons: StateFlow<JSONObject?> get() = PhoneSide.noRemoteAddons
fun Stremio.loadRemoteAddons(@Suppress("UNUSED_PARAMETER") catalog: String) = Unit
suspend fun Stremio.install(addon: Addon): String? = installFromLink(addon.transportUrl)
suspend fun Stremio.uninstall(addon: Addon): String? { engine.removeAddon(addon.transportUrl); return null }
suspend fun Stremio.installFromLink(url: String): String? {
    val clean = url.trim().let { if (it.startsWith("stremio://")) "https://" + it.removePrefix("stremio://") else it }
    if (!clean.startsWith("http://") && !clean.startsWith("https://")) return "Enter a valid addon manifest URL."
    val normalized = if (clean.substringBefore('?').endsWith("/manifest.json") || '?' in clean) clean else "${clean.trimEnd('/')}/manifest.json"
    if (normalized in engine.addons) return "That addon is already installed."
    val manifest = PhoneExtras.get(normalized) as? JSONObject
        ?: return "Couldn't load addon manifest from that link."
    if (manifest.optString("id").isBlank() || manifest.optString("name").isBlank()) {
        return "That link isn't a valid Stremio addon manifest."
    }
    engine.addons = engine.addons + normalized
    return null
}

// Discover: Stremio's catalog browser, answered here as the iPhone's Page.swift does (PhoneExtras.discover)
private object DiscoverSide {
    val state = MutableStateFlow<Discover?>(null)
    var last: JSONObject? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var job: Job? = null
}

val Stremio.discover: StateFlow<Discover?> get() = DiscoverSide.state

private fun Stremio.loadDiscover(request: JSONObject, skip: Int, previous: JSONArray) {
    DiscoverSide.job?.cancel()
    DiscoverSide.job = DiscoverSide.scope.launch {
        if (previous.length() == 0) DiscoverSide.state.value = Discover.from(JSONObject().put("request", request).put("state", "Loading").put("items", JSONArray()))
        val urls = listOf(Engine.CINEMETA) + engine.addons.filter { it.isNotBlank() && !it.contains("v3-cinemeta") }
        val answer = PhoneExtras.discover(request, urls, skip, previous)
        DiscoverSide.last = answer
        DiscoverSide.state.value = Discover.from(answer)
    }
}

private fun Stremio.discover(base: String, type: String, catalog: String, extra: JSONArray = JSONArray()) =
    loadDiscover(JSONObject().put("base", base).put("path", JSONObject().put("resource", "catalog").put("type", type).put("id", catalog).put("extra", extra)), 0, JSONArray())

/** A catalog by its link (#/discover/<addon>/<type>/<catalog>?genre=…) */
fun Stremio.discover(link: String) {
    val m = Regex("""#/discover/([^/]+)/([^/]+)/([^/?]+)(?:\?(.*))?""").find(link) ?: return
    val (base, type, catalog, query) = m.destructured
    val extra = JSONArray()
    query.split('&').filter { it.contains('=') }.forEach { pair ->
        val (k, v) = pair.split('=', limit = 2)
        extra.put(JSONArray().put(android.net.Uri.decode(k)).put(android.net.Uri.decode(v)))
    }
    discover(android.net.Uri.decode(base), android.net.Uri.decode(type), android.net.Uri.decode(catalog), extra)
}

/** Discover opened the first time: the first films row's catalog, else Cinemeta's Popular films */
fun Stremio.discoverStart() {
    if (DiscoverSide.state.value?.request != null) return
    val rows = allRows.value
    (rows.firstOrNull { it.type == "movie" }?.discover ?: rows.firstOrNull()?.discover)?.let { discover(it); return }
    discover(Engine.CINEMETA, "movie", "top")
}

fun Stremio.discoverMore() {
    val last = DiscoverSide.last ?: return
    if (!last.optBoolean("nextPage")) return
    val request = last.optJSONObject("request") ?: return
    if (DiscoverSide.job?.isActive == true) return
    loadDiscover(request, last.optInt("skip"), last.optJSONArray("items") ?: JSONArray())
}

/** The same catalog with another genre (null: all) */
fun Stremio.discoverGenre(genre: String?) {
    val request = DiscoverSide.state.value?.request ?: return
    val path = request.optJSONObject("path") ?: return
    val extra = JSONArray()
    path.optJSONArray("extra")?.let { old -> (0 until old.length()).mapNotNull { old.optJSONArray(it) }.filter { it.optString(0) != "genre" }.forEach { extra.put(it) } }
    if (genre != null) extra.put(JSONArray().put("genre").put(genre))
    discover(request.optString("base"), path.optString("type"), path.optString("id"), extra)
}

/** Christmas at Home (TMDB's Christmas keyword), as the iPhone has it */
suspend fun Stremio.christmas(): Christmas? {
    val o = PhoneExtras.christmas()
    val rows = o.optJSONArray("rows") ?: JSONArray()
    return Christmas(
        daysToChristmas = o.optInt("daysToChristmas"),
        inSeason = o.optBoolean("inSeason"),
        rows = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.map { r ->
            val items = r.optJSONArray("items") ?: JSONArray()
            ListRow(r.optString("name"), (0 until items.length()).mapNotNull { items.optJSONObject(it) }.map(Title::from))
        }.filter { it.items.isNotEmpty() },
    )
}

/** Someone's page from TMDB (the TV's Tmdb.person): who they are and what they're known for */
suspend fun Stremio.person(id: String?, name: String): JSONObject? = com.notdxbi.dxbi.tv.lumen.Tmdb.person(id, name)

/** Plays a stream where it's chosen to go (Lumen 2's phone: the player, another app, a Chromecast or a download) */
fun Stremio.play(option: com.notdxbi.dxbi.tv.phone.StreamOption, target: com.notdxbi.dxbi.tv.Phone.Target): kotlinx.coroutines.Job {
    PhoneAppContext.get()?.let { com.notdxbi.dxbi.tv.Phone.route(it, option, target, playInOtherApp.value) }
        ?: run { com.notdxbi.dxbi.tv.Phone.nextTarget = target }
    return play(option)
}

/** Lumen 2's page could get stuck and be started again; Lumen 3's engine has no page */
@Suppress("UNUSED_PARAMETER")
fun com.notdxbi.dxbi.tv.phone.Engine.stuck(why: String) {}
