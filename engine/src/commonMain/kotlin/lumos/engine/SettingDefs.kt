package lumos.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Lumen's settings: the one list every app shows (Lumen Settings on the TV, Android phones, the iPhone and iPad),
 * with its keys, wording, defaults and choices. Each app keeps the values itself (Android's LumosSettings, iOS's
 * LumenSettings) and only reads the list from here, so a new setting or a reworded one is changed once.
 *
 * [page]: the Profile page it's on (Playback, Audio & Subtitles, Player & Episodes, Christmas), beside that page's own rows;
 * [group]: its heading there.
 * [platforms]: where a setting means something, when not everywhere (null): "android" (the TV and phones), "ios".
 */
class SettingDef(
    val key: String,
    val type: String,
    val group: String,
    val label: String,
    val description: String,
    val default: JsonPrimitive,
    val options: List<Pair<JsonPrimitive, String>> = emptyList(),
    val platforms: Set<String>? = null,
) {
    val page: String get() = when (group) {
        LumenSettingDefs.PLAYBACK -> LumenSettingDefs.PAGE_PLAYBACK
        LumenSettingDefs.SUBTITLES -> LumenSettingDefs.PAGE_SUBTITLES
        LumenSettingDefs.CHRISTMAS -> LumenSettingDefs.PAGE_CHRISTMAS
        else -> LumenSettingDefs.PAGE_PLAYER
    }
}

object LumenSettingDefs {
    const val ANDROID = "android"
    const val IOS = "ios"

    const val PLAYBACK = "Playback"
    const val SUBTITLES = "Subtitles"
    const val EPISODES = "Episodes"
    const val PLAYER = "Player"
    const val CHRISTMAS = "Christmas"

    /** The pages in Profile the settings are shared out to (no "Lumen Settings": it's all Lumen's) */
    const val PAGE_PLAYBACK = "Playback"
    const val PAGE_SUBTITLES = "Audio & Subtitles"
    const val PAGE_PLAYER = "Player & Episodes"
    const val PAGE_CHRISTMAS = "Christmas"

    private fun opts(vararg o: Pair<String, String>) = o.map { (v, l) -> JsonPrimitive(v) to l }
    private fun on(b: Boolean) = JsonPrimitive(b)
    private fun s(v: String) = JsonPrimitive(v)

    val all: List<SettingDef> = listOf(
        SettingDef("quickPlay", "toggle", PLAYBACK, "Just press Play", "Play and episodes start the best stream straight away, and Lumen remembers what you choose. Skips streams that would start a new debrid download.", on(true)),
        SettingDef("quickPlayQuality", "select", PLAYBACK, "Highest quality to pick", "The best Just press Play will go to. Choose a stream yourself for anything else.", s("best"),
            opts("best" to "Best available", "2160" to "4K", "1080" to "1080p", "720" to "720p")),
        SettingDef("quickPlaySpeed", "toggle", PLAYBACK, "Match my internet speed", "Before picking, Lumen checks your connection with a short download from Cloudflare's speed test (rechecked every 10 minutes) and skips streams too big for it. If a stream still buffers, Streams in the player has lighter ones.", on(true)),
        SettingDef("preferImax", "toggle", PLAYBACK, "Prefer IMAX", "When the stream list has an IMAX version at the same quality, the automatic pick takes it.", on(false)),
        // (its choices are the stream addons' names, added by each app)
        SettingDef("quickPlayAddon", "select", PLAYBACK, "Preferred addon", "Lumen picks from this addon whenever it has a stream that suits, and from the others when it doesn't.", s(""),
            opts("" to "Any")),
        SettingDef("quickPlayFallback", "select", PLAYBACK, "If my usual stream is missing", "For a title you chose a stream for yourself, when that stream isn't there any more.", s("best"),
            opts("best" to "Play the next best", "ask" to "Show me the list")),

        SettingDef("subtitlesStart", "select", SUBTITLES, "Subtitles when a video starts", "Off works like Netflix: turn them on from the subtitles button when you want them.", s("off"),
            opts("off" to "Off", "eng" to "On, in English")),
        SettingDef("subtitleStyle", "select", SUBTITLES, "Subtitle style", "How subtitles look. Picture-based subtitles keep their own look.", s("stremio"),
            opts("stremio" to "Standard", "netflix" to "Netflix (white, soft edge)", "outline" to "Bold outline", "boxed" to "Boxed (dark background)", "yellow" to "Classic yellow", "soft" to "Soft")),
        SettingDef("subtitleSize", "select", SUBTITLES, "Subtitle size", "", s("100"),
            opts("75" to "Small", "100" to "Medium", "125" to "Large", "150" to "Extra large")),

        SettingDef("skipButtons", "toggle", EPISODES, "Skip intro, recap & credits", "Skip Intro and Next Episode buttons. Times come from TheIntroDB (films and series) and AniSkip (anime), both community databases.", on(true)),
        SettingDef("autoSkip", "select", EPISODES, "Skip automatically", "", s("off"),
            opts("off" to "Never (show the button)", "intro" to "Intros and recaps", "all" to "Intros, recaps and credits")),
        SettingDef("upNext", "select", EPISODES, "Up next countdown", "When the credits roll, a card counts down and plays the next episode.", s("10"),
            opts("5" to "5 seconds", "10" to "10 seconds", "15" to "15 seconds", "20" to "20 seconds", "off" to "Off")),
        SettingDef("blurUnwatched", "toggle", EPISODES, "Blur unwatched episodes", "Episode pictures stay blurred until you've watched or started them, so they don't give anything away.", on(false)),

        // (the iPhone's player always shows the time and its seek previews)
        SettingDef("playerClock", "toggle", PLAYER, "Show the time in the player", "The time now and when this ends, at the top right, while the controls are showing.", on(true),
            platforms = setOf(ANDROID)),
        SettingDef("seekPreviews", "toggle", PLAYER, "Seek bar previews", "Pictures above the seek bar as you move along it, from the lightest stream of what's playing.", on(true),
            platforms = setOf(ANDROID)),
        SettingDef("playTrailers", "toggle", PLAYER, "Play trailers", "A title's page fades its trailer in over the picture after a moment. Off: the picture stays.", on(true)),

        // Christmas: small touches over the usual look, each on its own (ChristmasLook has the dates and rules)
        SettingDef(ChristmasLook.MODE, "select", CHRISTMAS, "Christmas look", "Automatic turns the touches below on from 1 December to 6 January. Nothing else about Lumen changes.", s("auto"),
            opts("auto" to "Automatic", "on" to "On", "off" to "Off")),
        SettingDef(ChristmasLook.SNOW, "toggle", CHRISTMAS, "Snow", "Slow snow falling over Home, title pages and the Christmas page. Never over a playing picture.", on(true)),
        SettingDef(ChristmasLook.LIGHTS, "toggle", CHRISTMAS, "Fairy lights", "A string of twinkling lights along the top of Home.", on(true)),
        SettingDef(ChristmasLook.COLOURS, "toggle", CHRISTMAS, "Festive colours", "A soft red and green tint at the top of Home (and the TV's guide).", on(true)),
        SettingDef(ChristmasLook.MARKS, "toggle", CHRISTMAS, "Gold marks", "A gold snowflake by Christmas films and programmes.", on(true)),
        SettingDef(ChristmasLook.PAGE, "toggle", CHRISTMAS, "Christmas page", "A way in to Christmas at Home: in the TV's menu with a gold star, and a card on Discover.", on(true)),
        SettingDef(ChristmasLook.COUNTDOWN, "toggle", CHRISTMAS, "Countdown row", "A row on Home until the 25th: a Christmas film opens each day.", on(true)),
        SettingDef(ChristmasLook.HATS, "toggle", CHRISTMAS, "Santa hats", "A Santa hat on everyone's profile picture.", on(false)),
    )

    /**
     * The player's subtitle look for the Subtitle style and Subtitle size settings, in the shape Stremio's subtitle
     * settings had (every app's player reads it): {size, offset, text, outline, background?, bold?, opacity?}, colours
     * as #RRGGBB or #RRGGBBAA. As JSON text, for Swift and Android alike.
     */
    fun subtitleLook(style: String, size: String): String = buildJsonObject {
        put("size", size.toIntOrNull() ?: 100)
        put("offset", 5)
        when (style) {
            "netflix" -> { put("text", "#FFFFFF"); put("outline", "#000000B0") }
            "outline" -> { put("text", "#FFFFFF"); put("outline", "#000000"); put("bold", true) }
            "boxed" -> { put("text", "#FFFFFF"); put("background", "#000000B8"); put("outline", "#00000000") }
            "yellow" -> { put("text", "#FFD43B"); put("outline", "#000000") }
            "soft" -> { put("text", "#E8E8E8"); put("outline", "#00000080"); put("opacity", 90) }
            else -> { put("text", "#FFFFFF"); put("outline", "#000000") }
        }
    }.toString()

    /** The settings that mean something on [platform] */
    fun forPlatform(platform: String): List<SettingDef> = all.filter { it.platforms == null || platform in it.platforms }

    /** [forPlatform] as JSON, for Swift: [{key, type, group, page, label, description, default, options: [{value, label}]}] */
    fun json(platform: String): String = jsonArray(platform).toString()

    private fun jsonArray(platform: String): JsonArray = buildJsonArray {
        forPlatform(platform).forEach { d ->
            add(buildJsonObject {
                put("key", d.key); put("type", d.type); put("group", d.group); put("page", d.page); put("label", d.label); put("description", d.description)
                put("default", d.default)
                put("options", buildJsonArray { d.options.forEach { (v, l) -> add(buildJsonObject { put("value", v); put("label", l) }) } })
            })
        }
    }
}
