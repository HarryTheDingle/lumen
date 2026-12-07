package com.notdxbi.dxbi.tv.phone

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lumen's settings, kept on this device (the TV or a phone). Which there are, their wording and defaults are the engine's
 * list, shared with the iPhone (lumos.engine.LumenSettingDefs). The screens read them as Lumen's did ([Stremio.settings]: key,
 * type, label, description, group, options, value); the engine applies them ([Engine.applySettings]).
 */
object LumosSettings {
    class Def(
        val key: String,
        val type: String,
        val group: String,
        val label: String,
        val description: String,
        val default: Any,
        val options: List<Pair<Any, String>> = emptyList(),
        val page: String = "",
    )

    const val PLAYBACK = lumos.engine.LumenSettingDefs.PLAYBACK
    const val SUBTITLES = lumos.engine.LumenSettingDefs.SUBTITLES
    const val EPISODES = lumos.engine.LumenSettingDefs.EPISODES
    const val PLAYER = lumos.engine.LumenSettingDefs.PLAYER

    /** The list itself is the engine's (lumos.engine.LumenSettingDefs), shared with the iPhone: change it there */
    val DEFS: List<Def> = lumos.engine.LumenSettingDefs.forPlatform(lumos.engine.LumenSettingDefs.ANDROID).map { d ->
        fun plain(p: kotlinx.serialization.json.JsonPrimitive): Any = if (p.isString) p.content else p.content.toBooleanStrictOrNull() ?: p.content
        Def(d.key, d.type, d.group, d.label, d.description, plain(d.default), d.options.map { (v, l) -> plain(v) to l }, d.page)
    }

    private val byKey = DEFS.associateBy { it.key }
    private var cachedRaw: String? = null
    private var cachedObj: JSONObject? = null

    @Synchronized
    private fun saved(prefs: SharedPreferences): JSONObject {
        val raw = prefs.getString("settings", "{}") ?: "{}"
        if (raw == cachedRaw) cachedObj?.let { return it }
        val parsed = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        cachedRaw = raw
        cachedObj = parsed
        return parsed
    }

    fun value(prefs: SharedPreferences, key: String): Any? {
        val obj = saved(prefs)
        return if (obj.has(key)) obj.opt(key) else byKey[key]?.default
    }

    fun text(prefs: SharedPreferences, key: String) = value(prefs, key)?.toString().orEmpty()
    fun on(prefs: SharedPreferences, key: String) = value(prefs, key) == true

    @Synchronized
    fun save(prefs: SharedPreferences, key: String, value: Any?) {
        if (key !in byKey) return
        val copy = JSONObject(saved(prefs).toString())
        copy.put(key, value ?: JSONObject.NULL)
        val raw = copy.toString()
        cachedRaw = raw
        cachedObj = copy
        prefs.edit().putString("settings", raw).apply()
    }

    /** As Lumen's page listed them; [addons]: the stream addons' names, for Preferred addon */
    fun list(prefs: SharedPreferences, addons: List<String>): JSONArray = JSONArray(DEFS.map { d ->
        val options = if (d.key == "quickPlayAddon") listOf<Pair<Any, String>>("" to "Any") + addons.map { it to it } else d.options
        JSONObject().put("key", d.key).put("type", d.type).put("group", d.group).put("page", d.page).put("label", d.label).put("description", d.description)
            .put("value", value(prefs, d.key) ?: JSONObject.NULL)
            .put("options", JSONArray(options.map { (v, l) -> JSONObject().put("value", v).put("label", l) }))
    })

    /** The player's subtitle look (Lumen's presets), as Stremio's subtitle settings were handed to it */
    fun subtitleStyle(prefs: SharedPreferences): JSONObject {
        val size = text(prefs, "subtitleSize").toIntOrNull() ?: 100
        val o = JSONObject().put("size", size).put("offset", 5)
        when (text(prefs, "subtitleStyle")) {
            "netflix" -> o.put("text", "#FFFFFF").put("outline", "#000000B0")
            "outline" -> o.put("text", "#FFFFFF").put("outline", "#000000").put("bold", true)
            "boxed" -> o.put("text", "#FFFFFF").put("background", "#000000B8").put("outline", "#00000000")
            "yellow" -> o.put("text", "#FFD43B").put("outline", "#000000")
            "soft" -> o.put("text", "#E8E8E8").put("outline", "#00000080").put("opacity", 90)
            else -> o.put("text", "#FFFFFF").put("outline", "#000000")
        }
        return o
    }
}
