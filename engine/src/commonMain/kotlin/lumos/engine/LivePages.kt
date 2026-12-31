package lumos.engine

import kotlin.math.abs
import lumos.iptv.SportsFixture

/**
 * What the phones' and tablets' TV tab shares (Android and iOS): which sport's page a match belongs on, the colours behind
 * its teams and channels when there's no picture, and where a competition's pictures are kept.
 */
object LivePages {
    /** The sport's page a match belongs on: football, motorsport, nfl, nba, nhl, mlb, ufc, golf, tennis, or "" */
    fun sportOf(f: SportsFixture): String {
        val s = f.sport.lowercase()
        val l = f.league.lowercase()
        val ln = f.leagueName.lowercase()
        return when {
            l.contains("nfl") || (s == "football" && (ln.contains("nfl") || l.contains("american"))) -> "nfl"
            s == "soccer" || l.contains("soccer") || FOOTBALL.any { l.contains(it) } || ln.contains("premier league") || ln.contains("champions league") -> "football"
            s.contains("basketball") || l.contains("nba") -> "nba"
            s.contains("hockey") || l.contains("nhl") -> "nhl"
            s.contains("baseball") || l.contains("mlb") -> "mlb"
            s.contains("racing") || s.contains("motorsport") || l.contains("f1") || ln.contains("formula") -> "motorsport"
            s.contains("mma") || s.contains("ufc") || l.contains("ufc") -> "ufc"
            s.contains("golf") || l.contains("pga") -> "golf"
            s.contains("tennis") || l.contains("atp") || l.contains("wta") -> "tennis"
            else -> ""
        }
    }

    private val FOOTBALL = listOf("eng.", "uefa", "esp.", "ger.", "ita.", "fra.", "sco.")

    /** A competition's pictures (TheSportsDB's number for it), as [Lumos.sportsArt] is asked for them */
    fun leagueArt(league: String): String? = LEAGUES[league.lowercase()]?.let { "league:$it" }

    private val LEAGUES = mapOf(
        "eng.1" to "4328", "eng.2" to "4329", "eng.3" to "4396", "uefa.champions" to "4480", "uefa.europa" to "4481",
        "eng.fa" to "4482", "eng.league_cup" to "4570", "sco.1" to "4330", "f1" to "4370",
        "irl" to "4373", "nascar-premier" to "4393", "ufc" to "4443", "atp" to "4464", "wta" to "4517", "pga" to "4425",
    )

    /** The colour behind a team's badge (0xAARRGGBB): the club's own where it's known, else one that stays the same for its name */
    fun teamColour(name: String): Long {
        val n = name.lowercase()
        TEAMS.firstOrNull { (key, _) -> n.contains(key) }?.let { return it.second }
        return TEAM_FALLBACK[steady(n, TEAM_FALLBACK.size)]
    }

    // (dark enough for white words and a light badge)
    private val TEAMS: List<Pair<String, Long>> = listOf(
        "tottenham" to 0xFF1B2A5C, "spurs" to 0xFF1B2A5C, "wycombe" to 0xFF15497F, "arsenal" to 0xFFA4121D, "aston villa" to 0xFF6B1538,
        "bournemouth" to 0xFF98121B, "brentford" to 0xFFA3141C, "brighton" to 0xFF0B4FA5, "burnley" to 0xFF6A1C34, "chelsea" to 0xFF1238A0,
        "crystal palace" to 0xFF1B3F94, "everton" to 0xFF163F99, "fulham" to 0xFF33363B, "leeds" to 0xFF1D3F8C, "liverpool" to 0xFFA1141F,
        "manchester city" to 0xFF3D7FB5, "man city" to 0xFF3D7FB5, "manchester united" to 0xFFA8131B, "man united" to 0xFFA8131B, "man utd" to 0xFFA8131B,
        "newcastle" to 0xFF2A2C30, "nottingham" to 0xFFA8131B, "sunderland" to 0xFFB0161F, "west ham" to 0xFF6A1C34, "wolverhampton" to 0xFF9A6A0C,
        "wolves" to 0xFF9A6A0C, "leicester" to 0xFF1546A8, "coventry" to 0xFF3A7CAB, "hull" to 0xFFA85D10, "ipswich" to 0xFF1546A8, "southampton" to 0xFFA8131B,
        "real madrid" to 0xFF33407A, "barcelona" to 0xFF7A1640, "atletico" to 0xFFA3141C, "atlético" to 0xFFA3141C, "bayern" to 0xFFB0121E, "dortmund" to 0xFF8F7A00,
        "juventus" to 0xFF26262B, "milan" to 0xFF8E1220, "napoli" to 0xFF12639E, "paris" to 0xFF12305E, "celtic" to 0xFF0F6B3C, "rangers" to 0xFF163F99,
        "49ers" to 0xFF8F1717, "chiefs" to 0xFFB01C2E, "giants" to 0xFF173A86, "lions" to 0xFF1173AB, "cowboys" to 0xFF1A315C, "packers" to 0xFF1E4034,
        "eagles" to 0xFF0B4A50, "ravens" to 0xFF2D2163, "bills" to 0xFF123C86, "lakers" to 0xFF4F2A7D, "celtics" to 0xFF0E6B38, "warriors" to 0xFF1C4591,
        "bulls" to 0xFFA8131B, "knicks" to 0xFF1A5796, "heat" to 0xFF8E1430,
    )
    private val TEAM_FALLBACK = longArrayOf(0xFF1B3A8A, 0xFF8E1A24, 0xFF1F5F3A, 0xFF5E346E, 0xFF8F560F, 0xFF0F626C, 0xFF6E1C52, 0xFF3A4A5A)

    /** A badge drawn to sit on a dark colour (ESPN keeps both: Tottenham's own is navy, lost on navy); the same address when there's none */
    fun badge(url: String): String = if (url.contains("espncdn.com/")) url.replace("/500/", "/500-dark/") else url

    /** A driver's team, for the colour beside their name; "" when it isn't known */
    fun driverTeam(driver: String): String = DRIVER_TEAMS[driver.substringAfterLast(' ').lowercase()] ?: ""

    /** A Formula 1 team's colour */
    fun racingColour(team: String): Long = RACING.firstOrNull { (key, _) -> team.contains(key, true) }?.second ?: 0xFF8A8D93

    private val RACING = listOf(
        "mercedes" to 0xFF27F4D2, "red bull" to 0xFF3671C6, "racing bulls" to 0xFF6692FF, "alphatauri" to 0xFF6692FF, "mclaren" to 0xFFFF8000,
        "ferrari" to 0xFFE80020, "aston" to 0xFF229971, "alpine" to 0xFF0093CC, "williams" to 0xFF64C4FF, "haas" to 0xFFB6BABD,
        "audi" to 0xFF52E252, "sauber" to 0xFF52E252, "cadillac" to 0xFFC0C0C0,
    )

    private val DRIVER_TEAMS = mapOf(
        "antonelli" to "Mercedes", "russell" to "Mercedes", "verstappen" to "Red Bull", "hadjar" to "Red Bull",
        "lawson" to "Racing Bulls", "lindblad" to "Racing Bulls", "norris" to "McLaren", "piastri" to "McLaren",
        "leclerc" to "Ferrari", "hamilton" to "Ferrari", "alonso" to "Aston Martin", "stroll" to "Aston Martin",
        "gasly" to "Alpine", "colapinto" to "Alpine", "albon" to "Williams", "sainz" to "Williams",
        "ocon" to "Haas", "bearman" to "Haas", "hulkenberg" to "Audi", "hülkenberg" to "Audi", "bortoleto" to "Audi",
        "perez" to "Cadillac", "pérez" to "Cadillac", "bottas" to "Cadillac", "tsunoda" to "Red Bull",
    )

    /** The colour a channel group's tile has */
    fun groupColour(label: String): Long = GROUPS[label] ?: 0xFF3E3E46

    private val GROUPS = mapOf(
        "UK TV" to 0xFF8D1A22, "Entertainment" to 0xFF5B2A86, "Sports" to 0xFF0A4EA2, "Movies" to 0xFF9B3512, "News" to 0xFF7A1426,
        "Documentaries" to 0xFF6A4A12, "Kids" to 0xFF0F6B57, "Music" to 0xFF8A1F62, "Live Events" to 0xFF1B3A8A, "Ireland" to 0xFF1F6B3A,
        "US TV" to 0xFF2C4A73,
    )

    /** Muted tiles for channels with no brand colour known, steady per name */
    private val FALLBACK_TILES = longArrayOf(0xFF2E3A4F, 0xFF3B2F4F, 0xFF2F4A43, 0xFF4A3A2C, 0xFF433044, 0xFF2C4250, 0xFF3E3E46)

    /** Brand colours by channel name (most specific first), close to the tiles UK guides use */
    private val BRAND_COLOURS: List<Pair<String, Long>> = listOf(
        // BBC
        "bbc one" to 0xFFD8202A, "bbc 1" to 0xFFD8202A, "bbc1" to 0xFFD8202A,
        "bbc two" to 0xFF1F9C83, "bbc 2" to 0xFF1F9C83, "bbc2" to 0xFF1F9C83,
        "bbc three" to 0xFFB0217A, "bbc four" to 0xFF2D3A8C, "bbc news" to 0xFFA4161A,
        "bbc parliament" to 0xFF1E5C3A, "bbc scotland" to 0xFF233E8B, "bbc alba" to 0xFF2C5E8E,
        "cbbc" to 0xFF5A9E1E, "cbeebies" to 0xFFE5A100,
        // ITV
        "itvbe" to 0xFFB8306E, "itv quiz" to 0xFFF04B4B, "itv4" to 0xFF1F5A41, "itv 4" to 0xFF1F5A41,
        "itv3" to 0xFF3E1F6E, "itv 3" to 0xFF3E1F6E, "itv2" to 0xFF3D24C8, "itv 2" to 0xFF3D24C8,
        "itv1" to 0xFF1D5566, "itv 1" to 0xFF1D5566, "itv" to 0xFF1D5566, "stv" to 0xFF1E5AA8,
        // Channel 4 family
        "film4" to 0xFF5B2A86, "film 4" to 0xFF5B2A86, "more4" to 0xFF1A7F7A, "more 4" to 0xFF1A7F7A,
        "e4" to 0xFF6E2C8F, "4seven" to 0xFF2D2D6E, "channel 4" to 0xFF1E1E21,
        // Channel 5 family
        "5usa" to 0xFF1F3F8F, "5 usa" to 0xFF1F3F8F, "5star" to 0xFFB23A7A, "5 star" to 0xFFB23A7A,
        "5action" to 0xFF8F1F1F, "channel 5" to 0xFF2D1B5E,
        // Sky
        "sky cinema" to 0xFFC4001A, "sky sports f1" to 0xFFC40000, "sky sports news" to 0xFF0B2A6F,
        "sky sports premier" to 0xFF3D0A5A, "sky sports football" to 0xFF1B5E20, "sky sports cricket" to 0xFF0D5E3A,
        "sky sports golf" to 0xFF1C5E2E, "sky sports" to 0xFF0B2A6F, "sky atlantic" to 0xFF0A3B5C,
        "sky showcase" to 0xFF1F5FA8, "sky news" to 0xFFB4001C, "sky max" to 0xFF4E2A84, "sky witness" to 0xFF8E2B6E,
        "sky comedy" to 0xFFC27A00, "sky crime" to 0xFFF2C200, "sky documentaries" to 0xFF00757F, "sky history" to 0xFFA4161A,
        "sky nature" to 0xFF2E7D32, "sky arts" to 0xFF6A1B9A, "sky kids" to 0xFF0E7FC2, "sky mix" to 0xFF2B4FA8,
        "sky replay" to 0xFF3B3B8F, "sky sci-fi" to 0xFF243A6E, "sky" to 0xFF1F5FA8,
        // TNT, Premier, Eurosport
        "tnt sports" to 0xFF2A1458, "premier sports" to 0xFF5A1A6E, "eurosport" to 0xFF102A6E, "laliga" to 0xFFD2232A,
        "racing tv" to 0xFF1E5631, "sky sports racing" to 0xFF1E5631, "mutv" to 0xFFC8102E, "lfctv" to 0xFFC8102E,
        // UKTV
        "u&gold" to 0xFF2A2118, "u & gold" to 0xFF2A2118, "gold" to 0xFF2A2118,
        "u&dave" to 0xFF0E2A44, "dave" to 0xFF0E2A44, "u&alibi" to 0xFF2A1840, "alibi" to 0xFF2A1840,
        "u&drama" to 0xFF4A1030, "drama" to 0xFF4A1030, "u&w" to 0xFF3A1240, "u&yesterday" to 0xFF6E4A1E, "yesterday" to 0xFF6E4A1E,
        "u&eden" to 0xFF2E7D32, "eden" to 0xFF2E7D32,
        // Discovery / Warner
        "discovery" to 0xFF0071CE, "dmax" to 0xFF2B2B2B, "quest red" to 0xFFB5122E, "quest" to 0xFFE4002B,
        "really" to 0xFFE04A8A, "food network" to 0xFFD84315, "hgtv" to 0xFF2E7D32, "tlc" to 0xFF1E5AA8,
        "animal planet" to 0xFF2E7D32, "investigation discovery" to 0xFF8E1B1B,
        // others
        "national geographic" to 0xFF3A3A40, "nat geo" to 0xFF3A3A40, "comedy central" to 0xFF1E1E21,
        "mtv" to 0xFF2B2B2B, "nickelodeon" to 0xFFE65100, "nick jr" to 0xFF6A1B9A, "nicktoons" to 0xFFE65100,
        "disney" to 0xFF113CCF, "cartoon network" to 0xFF2B2B2B, "boomerang" to 0xFF1E5AA8, "cartoonito" to 0xFF1E88E5,
        "s4c" to 0xFFD9531E, "rte" to 0xFF1B4F8C, "virgin media" to 0xFFC8102E, "tg4" to 0xFF2C6E8E,
        "gb news" to 0xFF1A2E5A, "talktv" to 0xFFB4001C, "al jazeera" to 0xFFC27A00, "cnn" to 0xFFCC0000,
        "bloomberg" to 0xFF2B2B2B, "cnbc" to 0xFF1E5AA8, "euronews" to 0xFF1E5AA8, "france 24" to 0xFF1E5AA8,
        "great movies" to 0xFF8E1B1B, "great tv" to 0xFF1E5AA8, "legend" to 0xFF5A1F1F, "talking pictures" to 0xFF3E3E46,
        "pbs america" to 0xFF1E5AA8, "blaze" to 0xFFB5122E, "together" to 0xFF2E7D5B, "quidem" to 0xFF3E3E46,
        "qvc" to 0xFF1E5AA8, "ideal world" to 0xFF2E7D32, "jewellery maker" to 0xFF6A1B9A,
    )

    private val VARIANT = Regex("\\s+(hd|uhd|fhd|4k|sd|\\+1)\\b")

    fun channelColour(name: String): Long {
        val n = name.lowercase().replace(VARIANT, "").trim()
        return BRAND_COLOURS.firstOrNull { (key, _) -> n.startsWith(key) || n.contains(" $key") }?.second ?: FALLBACK_TILES[steady(n, FALLBACK_TILES.size)]
    }

    private fun steady(name: String, count: Int): Int = abs(name.hashCode() % count)
}
