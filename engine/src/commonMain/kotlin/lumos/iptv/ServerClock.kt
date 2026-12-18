package lumos.iptv

/**
 * Converts between UTC and a provider's own clock (Xtream `server_info.timezone`, e.g. "Europe/London").
 * Common code knows UTC/GMT/fixed offsets and the UK/Ireland rules; the Android app installs [resolver]
 * with the full platform zone database for every other zone.
 */
object ServerClock {
    /** Platform lookup of a zone's UTC offset in minutes at [atMs]; null when the zone is unknown. */
    var resolver: ((zone: String, atMs: Long) -> Int?)? = null

    /** Offset of [zone] from UTC in minutes at [atMs]; 0 (UTC) when [zone] is blank or unknown. */
    fun offsetMinutes(zone: String?, atMs: Long): Int {
        val z = zone?.trim().orEmpty()
        if (z.isEmpty()) return 0
        resolver?.let { r -> runCatching { r(z, atMs) }.getOrNull()?.let { return it } }
        return when (z.lowercase()) {
            "utc", "gmt", "etc/utc", "etc/gmt", "z" -> 0
            "europe/london", "europe/dublin", "gb", "europe/belfast" -> if (isUkSummerTime(atMs)) 60 else 0
            else -> parseOffset(z) ?: 0
        }
    }

    private fun parseOffset(z: String): Int? {
        val m = Regex("""^(?:UTC|GMT)?([+-])(\d{1,2})(?::?(\d{2}))?$""", RegexOption.IGNORE_CASE).matchEntire(z) ?: return null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        return sign * (m.groupValues[2].toInt() * 60 + (m.groupValues[3].toIntOrNull() ?: 0))
    }

    /** UK summer time: 01:00 UTC on the last Sunday of March until 01:00 UTC on the last Sunday of October. */
    private fun isUkSummerTime(atMs: Long): Boolean {
        val year = toUtcFields(atMs).year
        return atMs >= lastSundayUtc(year, 3) && atMs < lastSundayUtc(year, 10)
    }

    private fun lastSundayUtc(year: Int, month: Int): Long {
        val lastDay = 31
        val ms = fromUtcFields(year, month, lastDay, 1)
        val dow = (((ms / 86_400_000L) + 4) % 7).toInt() // 0 = Sunday
        return ms - dow * 86_400_000L
    }
}
