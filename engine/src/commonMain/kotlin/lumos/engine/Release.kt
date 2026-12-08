package lumos.engine

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Whether a film is out to stream, for the phones' title pages (the TV's twin: TitlePage.kt's movieNotOut, from the
 * same TMDB dates). A film not out anywhere yet (cinema and digital dates both to come), or still in cinemas (out there
 * in the last four months with no digital date passed), has nothing real to play whatever the addons have: those are
 * fakes, trailers and cinema recordings. Its page shows Add to Library in Play's place, and the dates.
 */
object Release {
    private const val DAY = 86_400_000L
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** "2026-11-21…" as that day's midnight UTC in ms, or null */
    fun dayMs(s: String?): Long? {
        if (s == null || s.length < 10) return null
        val y = s.substring(0, 4).toIntOrNull() ?: return null
        val m = s.substring(5, 7).toIntOrNull() ?: return null
        val d = s.substring(8, 10).toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        // (days from 1970-01-01, the civil-calendar way)
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return (era * 146097L + doe - 719468) * DAY
    }

    /** "21 Nov" */
    fun shortDay(ms: Long): String {
        var z = ms / DAY + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return "$d ${MONTHS[(m - 1).toInt()]}"
    }

    /** From the sync server's facts for a film ({cinema, release, digital, physical} days): {notOut, notice} */
    fun read(facts: JsonObject?, now: Long): JsonObject {
        val digital = listOfNotNull(dayMs(facts?.str("digital")), dayMs(facts?.str("physical"))).minOrNull()
        val cinema = dayMs(facts?.str("cinema")) ?: dayMs(facts?.str("release"))
        val notAnywhere = (cinema != null || digital != null) && (cinema ?: Long.MAX_VALUE) > now && (digital ?: Long.MAX_VALUE) > now
        val inCinemas = cinema != null && cinema <= now && now - cinema < 120 * DAY && (digital == null || digital > now)
        // (the tag the TV's page shows: "In Cinemas · Digital 17 Nov", "Not Released · Cinemas 21 Nov")
        val notice = when {
            digital != null && digital <= now -> null
            digital != null && cinema != null && cinema <= now -> "In Cinemas · Digital ${shortDay(digital)}"
            digital != null -> "Digital ${shortDay(digital)}"
            cinema == null -> null
            cinema > now -> "Not Released · Cinemas ${shortDay(cinema)}"
            now - cinema < 150 * DAY -> "In Cinemas"
            else -> null
        }
        return buildJsonObject {
            put("notOut", notAnywhere || inCinemas)
            put("notice", notice?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
        }
    }
}
