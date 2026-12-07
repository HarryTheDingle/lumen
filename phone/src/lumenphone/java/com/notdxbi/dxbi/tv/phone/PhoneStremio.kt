package com.notdxbi.dxbi.tv.phone

import org.json.JSONObject

// What Lumen 2's phone screens asked of their Stremio.kt that Lumen 3's shared one (tv/src/shared) doesn't have, so the
// screens stay unchanged copies. Each says what it means in Lumen 3: Stremio's several accounts on one device and its
// guest mode are gone (one Lumen account, signed in with Stremio, with its profiles), as on the TV and the iPhone; the
// rest are filled in batch by batch (PORTING.md, "Lumen 3 for Android phones").

/** A Stremio account kept on the device (Lumen 2): Lumen 3 keeps one account, so there are none to list */
data class SavedAccount(val id: String, val email: String, val avatar: String?) {
    val isGuest get() = false
}

data class Pickable(val name: String, val selected: Boolean, val link: String?)

/** Discover's catalog with filters, as Lumen 2 read Stremio's (lumenphone/PhoneExtras.discover answers it now) */
data class Discover(
    val request: JSONObject?, val types: List<Pickable>, val catalogs: List<Pickable>, val genres: List<String>,
    val state: Load, val items: List<Title>, val nextPage: Boolean,
) {
    val genre: String? get() = request?.optJSONObject("path")?.optJSONArray("extra")?.let { extra ->
        (0 until extra.length()).mapNotNull { extra.optJSONArray(it) }.firstOrNull { it.optString(0) == "genre" }?.optString(1)
    }

    companion object {
        fun from(o: JSONObject) = Discover(
            o.optJSONObject("request"),
            o.optJSONArray("types").objects().map { t -> Pickable(t.optString("type"), t.optBoolean("selected"), t.optString("link").ifEmpty { null }) },
            o.optJSONArray("catalogs").objects().map { c ->
                val addon = c.optString("addon")
                Pickable(if (addon.isNotEmpty() && addon != "Cinemeta") "${c.optString("name")} · $addon" else c.optString("name"), c.optBoolean("selected"), c.optString("link").ifEmpty { null })
            },
            o.optJSONArray("genres").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } },
            when (o.optString("state")) { "Ready" -> Load.Ready; "Err" -> Load.Err; "Loading" -> Load.Loading; else -> Load.None },
            o.optJSONArray("items").objects().map(Title::from),
            o.optBoolean("nextPage"),
        )
    }
}
