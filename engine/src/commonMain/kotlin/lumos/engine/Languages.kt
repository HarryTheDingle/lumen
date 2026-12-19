package lumos.engine

/** Subtitle languages as addons write them (ISO 639-2 "eng", 639-1 "en", or a name), to compare and to show */
object Languages {
    private val NAMES = mapOf(
        "eng" to "English", "spa" to "Spanish", "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German",
        "ita" to "Italian", "por" to "Portuguese", "pob" to "Portuguese (Brazil)", "dut" to "Dutch", "nld" to "Dutch",
        "pol" to "Polish", "rus" to "Russian", "ukr" to "Ukrainian", "swe" to "Swedish", "nor" to "Norwegian", "dan" to "Danish",
        "fin" to "Finnish", "jpn" to "Japanese", "kor" to "Korean", "chi" to "Chinese", "zho" to "Chinese", "hin" to "Hindi",
        "tur" to "Turkish", "gre" to "Greek", "ell" to "Greek", "cze" to "Czech", "ces" to "Czech", "hun" to "Hungarian",
        "rum" to "Romanian", "ron" to "Romanian", "heb" to "Hebrew", "ara" to "Arabic", "tha" to "Thai", "vie" to "Vietnamese",
        "ind" to "Indonesian", "may" to "Malay", "msa" to "Malay", "bul" to "Bulgarian", "hrv" to "Croatian", "srp" to "Serbian",
        "slv" to "Slovenian", "slo" to "Slovak", "slk" to "Slovak", "est" to "Estonian", "lav" to "Latvian", "lit" to "Lithuanian",
        "per" to "Persian", "fas" to "Persian", "ice" to "Icelandic", "isl" to "Icelandic",
    )
    private val TWO = mapOf(
        "en" to "eng", "es" to "spa", "fr" to "fre", "de" to "ger", "it" to "ita", "pt" to "por", "nl" to "dut", "pl" to "pol",
        "ru" to "rus", "uk" to "ukr", "sv" to "swe", "no" to "nor", "da" to "dan", "fi" to "fin", "ja" to "jpn", "ko" to "kor",
        "zh" to "chi", "hi" to "hin", "tr" to "tur", "el" to "gre", "cs" to "cze", "hu" to "hun", "ro" to "rum", "he" to "heb",
        "ar" to "ara", "th" to "tha", "vi" to "vie", "id" to "ind",
    )

    private fun norm(x: String): String {
        val l = x.trim().lowercase()
        if (l == "pt-br" || l == "pb") return "pob"
        TWO[l]?.let { return it }
        NAMES.entries.firstOrNull { it.value.lowercase() == l }?.let { return it.key }
        return l
    }

    /** The language a title made in [country] is in ("United States" → English); the first named counts; null when not known */
    fun ofCountry(country: String?): String? {
        val first = country?.split(',')?.firstOrNull()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return COUNTRY_LANGUAGE[first]
    }

    private val COUNTRY_LANGUAGE = mapOf(
        "united states" to "English", "usa" to "English", "united kingdom" to "English", "uk" to "English", "canada" to "English",
        "australia" to "English", "ireland" to "English", "new zealand" to "English", "south africa" to "English",
        "france" to "French", "belgium" to "French", "germany" to "German", "west germany" to "German", "austria" to "German",
        "italy" to "Italian", "spain" to "Spanish", "mexico" to "Spanish", "argentina" to "Spanish", "colombia" to "Spanish",
        "chile" to "Spanish", "brazil" to "Portuguese", "portugal" to "Portuguese", "japan" to "Japanese",
        "south korea" to "Korean", "korea" to "Korean", "china" to "Chinese", "hong kong" to "Chinese", "taiwan" to "Chinese",
        "india" to "Hindi", "russia" to "Russian", "soviet union" to "Russian", "ukraine" to "Ukrainian", "denmark" to "Danish",
        "sweden" to "Swedish", "norway" to "Norwegian", "finland" to "Finnish", "netherlands" to "Dutch", "poland" to "Polish",
        "turkey" to "Turkish", "iran" to "Persian", "israel" to "Hebrew", "thailand" to "Thai", "indonesia" to "Indonesian",
        "greece" to "Greek", "czech republic" to "Czech", "czechia" to "Czech", "hungary" to "Hungarian", "romania" to "Romanian",
        "iceland" to "Icelandic", "vietnam" to "Vietnamese",
    )

    fun same(a: String, b: String): Boolean = name(a).lowercase() == name(b).lowercase()

    fun name(code: String): String = NAMES[norm(code)] ?: code.ifEmpty { "Unknown" }
}
