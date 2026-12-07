package com.notdxbi.dxbi.tv.lumenphone

import android.content.Context
import com.notdxbi.dxbi.tv.phone.Addon
import com.notdxbi.dxbi.tv.phone.Christmas
import com.notdxbi.dxbi.tv.phone.Discover
import com.notdxbi.dxbi.tv.phone.SavedAccount
import com.notdxbi.dxbi.tv.phone.Stremio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

// What Lumen 2's phone screens asked of their Stremio.kt that Lumen 3's shared one (tv/src/shared) doesn't have, as
// extensions in the screens' own package so the screens stay unchanged copies (the types are in phone/PhoneStremio.kt).
// Stremio's several accounts on one device and its guest mode are gone in Lumen 3 (one Lumen account, signed in with
// Stremio, with its profiles), as on the TV and the iPhone; the rest are filled in batch by batch (PORTING.md).

private object PhoneSide {
    val none = MutableStateFlow(false)
    val noAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val noAccountId = MutableStateFlow<String?>(null)
    val noDiscover = MutableStateFlow<Discover?>(null)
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
suspend fun Stremio.install(@Suppress("UNUSED_PARAMETER") addon: Addon): String? = "Adding addons comes in a later update."
suspend fun Stremio.uninstall(addon: Addon): String? { engine.removeAddon(addon.transportUrl); return null }
suspend fun Stremio.installFromLink(@Suppress("UNUSED_PARAMETER") url: String): String? = "Adding addons comes in a later update."

// Discover (batch 3)
val Stremio.discover: StateFlow<Discover?> get() = PhoneSide.noDiscover
fun Stremio.discover(@Suppress("UNUSED_PARAMETER") link: String) = Unit
fun Stremio.discoverStart() = Unit
fun Stremio.discoverMore() = Unit
fun Stremio.discoverGenre(@Suppress("UNUSED_PARAMETER") genre: String?) = Unit

// Pages the TV builds itself from TMDB (batch 3)
suspend fun Stremio.christmas(): Christmas? = null
suspend fun Stremio.person(@Suppress("UNUSED_PARAMETER") id: String?, @Suppress("UNUSED_PARAMETER") name: String): JSONObject? = null

/** Plays a stream where it's chosen to go (Lumen 2's phone: the player, another app, a Chromecast or a download) */
fun Stremio.play(option: com.notdxbi.dxbi.tv.phone.StreamOption, target: com.notdxbi.dxbi.tv.Phone.Target): kotlinx.coroutines.Job {
    PhoneAppContext.get()?.let { com.notdxbi.dxbi.tv.Phone.route(it, option, target, playInOtherApp.value) }
        ?: run { com.notdxbi.dxbi.tv.Phone.nextTarget = target }
    return play(option)
}

/** Lumen 2's page could get stuck and be started again; Lumen 3's engine has no page */
@Suppress("UNUSED_PARAMETER")
fun com.notdxbi.dxbi.tv.phone.Engine.stuck(why: String) {}
