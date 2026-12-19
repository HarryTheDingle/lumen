package lumos.engine

/**
 * Lumen's Christmas look: small festive touches over the usual look, each one a switch of its own on Settings'
 * Christmas page (keys in [LumenSettingDefs]). Every app asks here whether a touch is on today, so the dates and the
 * rules are the same on the TV, Android phones, the iPhone and iPad. Months are 1 to 12.
 */
object ChristmasLook {
    const val MODE = "christmasLook"
    const val SNOW = "christmasSnow"
    const val LIGHTS = "christmasLights"
    const val COLOURS = "christmasColours"
    const val MARKS = "christmasMarks"
    const val PAGE = "christmasPage"
    const val COUNTDOWN = "christmasCountdown"
    const val HATS = "christmasHats"

    /** The touches, in Settings' order */
    val TOUCHES = listOf(SNOW, LIGHTS, COLOURS, MARKS, PAGE, COUNTDOWN, HATS)

    /** Automatic: from 1 December to 6 January (Twelfth Night) */
    fun inSeason(month: Int, day: Int): Boolean = month == 12 || (month == 1 && day <= 6)

    /** The look as a whole, for the Christmas look setting's value ("auto", "on", "off") */
    fun active(mode: String, month: Int, day: Int): Boolean = when (mode) {
        "on" -> true
        "off" -> false
        else -> inSeason(month, day)
    }

    /** One touch: the look is on today and the touch's own switch is on */
    fun touchOn(mode: String, touch: Boolean, month: Int, day: Int): Boolean = touch && active(mode, month, day)

    /** The countdown row's day, 1 to 25 in December; null outside it (the row isn't shown then) */
    fun adventDay(month: Int, day: Int): Int? = if (month == 12 && day in 1..25) day else null

    /** Days left to Christmas Day in December (0 on the day), null otherwise */
    fun daysToGo(month: Int, day: Int): Int? = if (month == 12 && day <= 25) 25 - day else null

    /** The countdown row's name, as every app shows it */
    fun countdownName(month: Int, day: Int): String = when (daysToGo(month, day)) {
        null -> "Countdown to Christmas"
        0 -> "Happy Christmas"
        1 -> "Countdown to Christmas · 1 day to go"
        else -> "Countdown to Christmas · ${daysToGo(month, day)} days to go"
    }

    /**
     * The countdown's titles: one opens each day of Advent from [titles] (a fixed order, so day 16 is the same film on
     * every TV and phone), today's first, then the days before it.
     */
    fun <T> countdown(titles: List<T>, month: Int, day: Int): List<T> {
        val d = adventDay(month, day) ?: return emptyList()
        if (titles.isEmpty()) return emptyList()
        return (d downTo 1).map { titles[(it - 1) % titles.size] }.distinct()
    }

    private val festiveWords = Regex(
        "\\b(christmas|xmas|x-mas|santa|noel|nativity|carols?|yule|yuletide|grinch|scrooge|snowman|reindeer|mistletoe|festive|advent|elf|elves|nutcracker|jingle|sleigh|north pole|holly|hanukkah)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Whether a name (a film, a programme) looks like a Christmas one, for the gold marks */
    fun looksFestive(text: String?): Boolean = !text.isNullOrBlank() && festiveWords.containsMatchIn(text)
}
