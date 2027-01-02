package lumos.engine

/** An addon's dates ("2026-12-10", "2026-12-10T21:00:00.000Z") as times */
internal object Dates {
    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:T(\d{2}):(\d{2}))?""")

    /** In ms since 1970, UTC; null when it isn't a date */
    fun millis(date: String?): Long? {
        val g = ISO.find(date ?: return null)?.groupValues ?: return null
        val month = g[2].toInt()
        val day = g[3].toInt()
        if (month !in 1..12 || day !in 1..31) return null
        // (days since 1970 by the civil calendar: years counted from March, so a leap day comes last)
        val y = g[1].toLong() - if (month <= 2) 1 else 0
        val era = y.floorDiv(400)
        val inEra = y - era * 400
        val ofYear = (153 * (month + if (month > 2) -3 else 9) + 2) / 5 + day - 1
        val days = era * 146097 + inEra * 365 + inEra / 4 - inEra / 100 + ofYear - 719468
        return days * 86_400_000L + (g[4].toLongOrNull() ?: 0) * 3_600_000L + (g[5].toLongOrNull() ?: 0) * 60_000L
    }
}
