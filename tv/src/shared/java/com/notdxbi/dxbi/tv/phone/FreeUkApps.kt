package com.notdxbi.dxbi.tv.phone

import org.json.JSONObject
import java.net.URLEncoder

/**
 * The free UK apps Lumen offers when no addon has a title (iOS: FreeUKApps.swift): BBC iPlayer, Channel 4, ITVX, My5
 * and U, matched against TMDB's GB watch providers. The TV opens each app's package; the phones open its web link
 * (the app takes the link when it's installed, else the browser opens the site): iPlayer and Channel 4 straight to a
 * search for the title, the others at their front page.
 */
data class FreeUkApp(val id: String, val name: String, val providers: Set<Int>, val names: Set<String>, private val search: String?, private val home: String) {
    /** Where the phones send [title] */
    fun link(title: String): String = search?.let { it + URLEncoder.encode(title, "UTF-8").replace("+", "%20") } ?: home
}

object FreeUkApps {
    val apps = listOf(
        FreeUkApp("bbc", "BBC iPlayer", setOf(38), setOf("bbc iplayer", "bbc"), "https://www.bbc.co.uk/iplayer/search?q=", "https://www.bbc.co.uk/iplayer"),
        FreeUkApp("c4", "Channel 4", setOf(103), setOf("channel 4", "all 4"), "https://www.channel4.com/search?q=", "https://www.channel4.com"),
        FreeUkApp("itv", "ITVX", setOf(41), setOf("itvx", "itv", "itv hub"), null, "https://www.itv.com/watch"),
        FreeUkApp("my5", "My5", setOf(333), setOf("my5", "channel 5"), null, "https://www.channel5.com"),
        FreeUkApp("u", "U", setOf(137), setOf("u", "uktv play", "u&dave"), null, "https://u.co.uk"),
    )

    /** The apps among a title's GB providers ([gb]: TMDB's watch/providers "GB" object), free, with ads or included, in TMDB's order */
    fun match(gb: JSONObject?): List<FreeUkApp> {
        if (gb == null) return emptyList()
        val found = LinkedHashMap<String, FreeUkApp>()
        for (bucket in listOf("free", "ads", "flatrate")) {
            val list = gb.optJSONArray(bucket) ?: continue
            for (i in 0 until list.length()) {
                val p = list.optJSONObject(i) ?: continue
                val pid = p.optInt("provider_id", -1)
                val pname = p.optString("provider_name").trim().lowercase()
                val app = apps.firstOrNull { pid in it.providers || pname in it.names } ?: continue
                found.putIfAbsent(app.id, app)
            }
        }
        return found.values.toList()
    }
}
