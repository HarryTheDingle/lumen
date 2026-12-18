package lumos.iptv

/** Curated UK, Irish, and US English channel metadata used for canonical channel merging and EPG lookup. */
data class UkChannelEntry(
    val id: String,
    val number: Int?,
    val name: String,
    val category: ChannelCategory,
    val aliases: List<String> = emptyList(),
    val epgIds: List<String> = emptyList(),
)

/**
 * Curated registry of ~185 UK, Irish, and US English linear channels with provider alias resolution.
 */
object UkChannelRegistry {
    private val PLUS_ONE_KEY_REGEX = Regex("""\s*\+\s*1\b""")
    private val TRAILING_PLUS_KEY_REGEX = Regex("""(?<=\w)\+(?=\s|$)""")
    private val PLUS_ONE_MARKER_REGEX = Regex("""(?:^|\s|\w)\+\s*1(?:\b|$)""")
    private val US_GROUP_HINT_REGEX = Regex("""\b(us|usa|united states)\b""")

    private val REGION_SUFFIXES = listOf(
        "east yorkshire lincolnshire",
        "westcountry south west",
        "north east cumbria",
        "northern ireland",
        "channel islands",
        "border scotland",
        "westcountry west",
        "channel island",
        "anglia tv west",
        "north east cam",
        "east midlands",
        "west midlands",
        "thames valley",
        "central west",
        "central east",
        "anglia east",
        "westcountry",
        "look north",
        "north west",
        "north east",
        "south east",
        "south west",
        "northwest",
        "northeast",
        "tyne tees",
        "spotlight",
        "cambridge",
        "yorkshire",
        "meridian",
        "midlands",
        "scotland",
        "calendar",
        "england",
        "ireland",
        "granada",
        "central",
        "london",
        "anglia",
        "border",
        "oxford",
        "east w",
        "yk li",
        "wales",
        "south",
        "north",
        "yorks",
        "scot",
        "west",
        "east",
        "htv",
        "ni",
        "uk",
        "ie",
    ).sortedByDescending { it.length }

    private val ACCENT_MAP = mapOf(
        'é' to 'e', 'è' to 'e', 'ê' to 'e', 'ë' to 'e',
        'á' to 'a', 'à' to 'a', 'â' to 'a', 'ä' to 'a',
        'í' to 'i', 'ì' to 'i', 'î' to 'i', 'ï' to 'i',
        'ó' to 'o', 'ò' to 'o', 'ô' to 'o', 'ö' to 'o',
        'ú' to 'u', 'ù' to 'u', 'û' to 'u', 'ü' to 'u',
    )

    val entries: List<UkChannelEntry> = listOf(
        // --- Terrestrial / UK TV ---
        UkChannelEntry("uk.bbc.one", 101, "BBC One", ChannelCategory.TERRESTRIAL,
            aliases = listOf("BBC 1", "BBC1", "BBC One Lon", "BBC 1 Lon", "BBC One South"),
            epgIds = listOf("bbc1.uk", "bbcone.uk", "bbc1.london.uk")),
        UkChannelEntry("uk.bbc.two", 102, "BBC Two", ChannelCategory.TERRESTRIAL,
            aliases = listOf("BBC 2", "BBC2"),
            epgIds = listOf("bbc2.uk", "bbctwo.uk")),
        UkChannelEntry("uk.itv.one", 103, "ITV1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV", "ITV 1", "ITV1 London", "ITV London"),
            epgIds = listOf("itv1.uk", "itv.uk")),
        UkChannelEntry("uk.ch4", 104, "Channel 4", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Ch 4", "Ch4", "C4"),
            epgIds = listOf("channel4.uk", "ch4.uk")),
        UkChannelEntry("uk.ch5", 105, "Channel 5", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Ch 5", "Ch5", "C5"),
            epgIds = listOf("channel5.uk", "ch5.uk")),
        UkChannelEntry("uk.itv.two", 106, "ITV2", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 2"),
            epgIds = listOf("itv2.uk")),
        UkChannelEntry("uk.bbc.three", 107, "BBC Three", ChannelCategory.TERRESTRIAL,
            aliases = listOf("BBC 3", "BBC3", "BBC 3 CBBC", "BBC Three CBBC"),
            epgIds = listOf("bbc3.uk", "bbcthree.uk")),
        UkChannelEntry("uk.bbc.four", 108, "BBC Four", ChannelCategory.TERRESTRIAL,
            aliases = listOf("BBC 4", "BBC4", "BBC 4 CBeebies", "BBC Four CBeebies"),
            epgIds = listOf("bbc4.uk", "bbcfour.uk")),
        UkChannelEntry("uk.itv.three", 109, "ITV3", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 3"),
            epgIds = listOf("itv3.uk")),
        UkChannelEntry("uk.itv.four", 110, "ITV4", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 4"),
            epgIds = listOf("itv4.uk")),
        UkChannelEntry("uk.e4", 111, "E4", ChannelCategory.TERRESTRIAL,
            aliases = listOf("E4 UK"),
            epgIds = listOf("e4.uk")),
        UkChannelEntry("uk.more4", 112, "More4", ChannelCategory.TERRESTRIAL,
            aliases = listOf("More 4"),
            epgIds = listOf("more4.uk")),
        UkChannelEntry("uk.film4", 113, "Film4", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Film 4"),
            epgIds = listOf("film4.uk")),
        UkChannelEntry("uk.itvbe", 114, "ITVBe", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV Be"),
            epgIds = listOf("itvbe.uk")),
        UkChannelEntry("uk.5star", 115, "5STAR", ChannelCategory.TERRESTRIAL,
            aliases = listOf("5 Star", "Five Star"),
            epgIds = listOf("5star.uk")),
        UkChannelEntry("uk.5usa", 116, "5USA", ChannelCategory.TERRESTRIAL,
            aliases = listOf("5 USA", "Five USA"),
            epgIds = listOf("5usa.uk")),
        UkChannelEntry("uk.5action", 117, "5ACTION", ChannelCategory.TERRESTRIAL,
            aliases = listOf("5 Action", "Paramount Network", "Paramount Network UK"),
            epgIds = listOf("5action.uk")),
        UkChannelEntry("uk.5select", 118, "5SELECT", ChannelCategory.TERRESTRIAL,
            aliases = listOf("5 Select"),
            epgIds = listOf("5select.uk")),
        UkChannelEntry("uk.dave", 119, "U&Dave", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Dave", "U & Dave", "UKTV Dave"),
            epgIds = listOf("dave.uk", "udave.uk")),
        UkChannelEntry("uk.drama", 120, "U&Drama", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Drama", "U & Drama", "UKTV Drama"),
            epgIds = listOf("drama.uk", "udrama.uk")),
        UkChannelEntry("uk.yesterday", 121, "U&Yesterday", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Yesterday", "U & Yesterday", "UKTV Yesterday"),
            epgIds = listOf("yesterday.uk", "uyesterday.uk")),
        UkChannelEntry("uk.w", 122, "U&W", ChannelCategory.TERRESTRIAL,
            aliases = listOf("W", "U & W", "UKTV W", "Watch"),
            epgIds = listOf("w.uk", "uw.uk")),
        UkChannelEntry("uk.alibi", 123, "U&alibi", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Alibi", "U & Alibi", "UKTV Alibi"),
            epgIds = listOf("alibi.uk", "ualibi.uk")),
        UkChannelEntry("uk.gold", 124, "U&GOLD", ChannelCategory.TERRESTRIAL,
            aliases = listOf("GOLD", "Gold UK", "U & Gold", "UKTV Gold"),
            epgIds = listOf("gold.uk", "ugold.uk")),
        UkChannelEntry("uk.eden", 125, "U&Eden", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Eden", "U & Eden", "UKTV Eden"),
            epgIds = listOf("eden.uk", "ueden.uk")),
        UkChannelEntry("uk.bbc.scotland", 126, "BBC Scotland", ChannelCategory.TERRESTRIAL,
            aliases = listOf("BBC1 Scotland", "BBC One Scotland"),
            epgIds = listOf("bbcscotland.uk")),
        UkChannelEntry("uk.stv", 127, "STV", ChannelCategory.TERRESTRIAL,
            aliases = listOf("STV Central", "STV North", "STV Scotland"),
            epgIds = listOf("stv.uk")),
        UkChannelEntry("uk.utv", 128, "UTV", ChannelCategory.TERRESTRIAL,
            aliases = listOf("UTV Northern Ireland", "ITV1 UTV"),
            epgIds = listOf("utv.uk")),
        UkChannelEntry("uk.s4c", 129, "S4C", ChannelCategory.TERRESTRIAL,
            aliases = listOf("S4C Wales"),
            epgIds = listOf("s4c.uk")),
        UkChannelEntry("uk.bbc.alba", 130, "BBC Alba", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Alba"),
            epgIds = listOf("bbcalba.uk")),
        UkChannelEntry("uk.4seven", 131, "4seven", ChannelCategory.TERRESTRIAL,
            aliases = listOf("4 Seven", "Channel 4 Seven"),
            epgIds = listOf("4seven.uk")),
        UkChannelEntry("uk.e4.extra", 132, "E4 Extra", ChannelCategory.TERRESTRIAL,
            aliases = listOf("E4X"),
            epgIds = listOf("e4extra.uk")),
        UkChannelEntry("uk.really", 133, "Really", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Really UK"),
            epgIds = listOf("really.uk")),
        UkChannelEntry("uk.quest", 134, "Quest", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Quest UK"),
            epgIds = listOf("quest.uk")),
        UkChannelEntry("uk.quest.red", 135, "Quest Red", ChannelCategory.TERRESTRIAL,
            aliases = listOf("QuestRed"),
            epgIds = listOf("questred.uk")),
        UkChannelEntry("uk.blaze", 136, "Blaze", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Blaze UK"),
            epgIds = listOf("blaze.uk")),
        UkChannelEntry("uk.challenge", 137, "Challenge", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Challenge TV"),
            epgIds = listOf("challenge.uk")),
        UkChannelEntry("uk.sky.mix", 138, "Sky Mix", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Pick", "Pick TV"),
            epgIds = listOf("skymix.uk", "pick.uk")),
        UkChannelEntry("uk.sky.arts", 139, "Sky Arts", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Sky Arts 1"),
            epgIds = listOf("skyarts.uk")),
        UkChannelEntry("uk.great.tv", 140, "GREAT! tv", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Great TV", "Great! TV", "Sony Channel"),
            epgIds = listOf("greattv.uk")),
        UkChannelEntry("uk.great.movies", 141, "GREAT! movies", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Great Movies", "Great! Movies"),
            epgIds = listOf("greatmovies.uk")),
        UkChannelEntry("uk.great.action", 142, "GREAT! action", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Great Action", "Great! Action", "Movies4Men"),
            epgIds = listOf("greataction.uk")),
        UkChannelEntry("uk.talking.pictures", 143, "Talking Pictures TV", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Talking Pictures", "TPTV"),
            epgIds = listOf("talkingpicturestv.uk")),
        UkChannelEntry("uk.legend", 144, "Legend", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Legend TV", "Horror Channel"),
            epgIds = listOf("legend.uk")),
        UkChannelEntry("uk.london.live", 145, "London Live", ChannelCategory.TERRESTRIAL,
            epgIds = listOf("londonlive.uk")),
        UkChannelEntry("uk.together.tv", 146, "Together TV", ChannelCategory.TERRESTRIAL,
            epgIds = listOf("togethertv.uk")),

        // --- +1 Variants ---
        UkChannelEntry("uk.itv.one.plus1", 150, "ITV1 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV +1", "ITV 1 +1", "ITV1+1"),
            epgIds = listOf("itv1plus1.uk")),
        UkChannelEntry("uk.ch4.plus1", 151, "Channel 4 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Ch 4 +1", "Ch4 +1", "C4 +1", "Channel 4+1"),
            epgIds = listOf("channel4plus1.uk", "ch4plus1.uk")),
        UkChannelEntry("uk.ch5.plus1", 152, "Channel 5 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Ch 5 +1", "Ch5 +1", "C5 +1", "Channel 5+1"),
            epgIds = listOf("channel5plus1.uk", "ch5plus1.uk")),
        UkChannelEntry("uk.itv.two.plus1", 153, "ITV2 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 2 +1", "ITV2+1"),
            epgIds = listOf("itv2plus1.uk")),
        UkChannelEntry("uk.itv.three.plus1", 154, "ITV3 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 3 +1", "ITV3+1"),
            epgIds = listOf("itv3plus1.uk")),
        UkChannelEntry("uk.itv.four.plus1", 155, "ITV4 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV 4 +1", "ITV4+1"),
            epgIds = listOf("itv4plus1.uk")),
        UkChannelEntry("uk.e4.plus1", 156, "E4 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("E4+1"),
            epgIds = listOf("e4plus1.uk")),
        UkChannelEntry("uk.more4.plus1", 157, "More4 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("More 4 +1", "More4+1"),
            epgIds = listOf("more4plus1.uk")),
        UkChannelEntry("uk.film4.plus1", 158, "Film4 +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Film 4 +1", "Film4+1"),
            epgIds = listOf("film4plus1.uk")),
        UkChannelEntry("uk.dave.plus1", 159, "U&Dave +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("Dave +1", "Dave+1", "Dave ja vu", "U & Dave +1"),
            epgIds = listOf("daveplus1.uk")),
        UkChannelEntry("uk.itvbe.plus1", 160, "ITVBe +1", ChannelCategory.TERRESTRIAL,
            aliases = listOf("ITV Be +1"),
            epgIds = listOf("itvbeplus1.uk")),
        UkChannelEntry("uk.quest.plus1", 161, "Quest +1", ChannelCategory.TERRESTRIAL,
            epgIds = listOf("questplus1.uk")),

        // --- Entertainment ---
        UkChannelEntry("uk.sky.showcase", 201, "Sky Showcase", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Sky One", "Sky 1", "Sky1"),
            epgIds = listOf("skyshowcase.uk", "skyone.uk")),
        UkChannelEntry("uk.sky.max", 202, "Sky Max", ChannelCategory.ENTERTAINMENT,
            epgIds = listOf("skymax.uk")),
        UkChannelEntry("uk.sky.atlantic", 203, "Sky Atlantic", ChannelCategory.ENTERTAINMENT,
            epgIds = listOf("skyatlantic.uk")),
        UkChannelEntry("uk.sky.witness", 204, "Sky Witness", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Sky Living", "Living"),
            epgIds = listOf("skywitness.uk")),
        UkChannelEntry("uk.sky.comedy", 205, "Sky Comedy", ChannelCategory.ENTERTAINMENT,
            epgIds = listOf("skycomedy.uk")),
        UkChannelEntry("uk.sky.scifi", 206, "Sky Sci-Fi", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Sky SciFi", "Sky Sci Fi", "Syfy", "Syfy UK"),
            epgIds = listOf("skyscifi.uk", "syfy.uk")),
        UkChannelEntry("uk.sky.crime", 207, "Sky Crime", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Real Lives"),
            epgIds = listOf("skycrime.uk")),
        UkChannelEntry("uk.sky.replay", 208, "Sky Replay", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Sky Two", "Sky 2", "Sky2"),
            epgIds = listOf("skyreplay.uk")),
        UkChannelEntry("uk.comedy.central", 209, "Comedy Central", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Comedy Central UK"),
            epgIds = listOf("comedycentral.uk")),
        UkChannelEntry("uk.comedy.central.extra", 210, "Comedy Central Extra", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Comedy Central Xtra"),
            epgIds = listOf("comedycentralextra.uk")),
        UkChannelEntry("uk.mtv.uk", 211, "MTV UK", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("MTV"),
            epgIds = listOf("mtv.uk")),
        UkChannelEntry("uk.e.entertainment", 212, "E! Entertainment", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("E!", "E Entertainment", "E! UK"),
            epgIds = listOf("eentertainment.uk")),
        UkChannelEntry("uk.tlc", 213, "TLC", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("TLC UK"),
            epgIds = listOf("tlc.uk")),
        UkChannelEntry("uk.crime.investigation", 214, "Crime + Investigation", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Crime & Investigation", "Crime and Investigation", "CI", "C+I"),
            epgIds = listOf("crimeinvestigation.uk")),
        UkChannelEntry("uk.gold.plus1", 215, "U&GOLD +1", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("GOLD +1", "Gold +1", "U & Gold +1"),
            epgIds = listOf("goldplus1.uk")),
        UkChannelEntry("uk.alibi.plus1", 216, "U&alibi +1", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Alibi +1", "U & Alibi +1"),
            epgIds = listOf("alibiplus1.uk")),
        UkChannelEntry("uk.drama.plus1", 217, "U&Drama +1", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Drama +1", "U & Drama +1"),
            epgIds = listOf("dramaplus1.uk")),
        UkChannelEntry("uk.w.plus1", 218, "U&W +1", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("W +1", "U & W +1"),
            epgIds = listOf("wplus1.uk")),
        UkChannelEntry("uk.comedy.central.plus1", 219, "Comedy Central +1", ChannelCategory.ENTERTAINMENT,
            epgIds = listOf("comedycentralplus1.uk")),
        UkChannelEntry("uk.sky.witness.plus1", 220, "Sky Witness +1", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Sky Living +1"),
            epgIds = listOf("skywitnessplus1.uk")),
        UkChannelEntry("uk.tlc.plus1", 221, "TLC +1", ChannelCategory.ENTERTAINMENT,
            epgIds = listOf("tlcplus1.uk")),
        UkChannelEntry("uk.dmax", 222, "DMAX", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("DMAX UK"),
            epgIds = listOf("dmax.uk")),
        UkChannelEntry("uk.food.network", 223, "Food Network", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Food Network UK"),
            epgIds = listOf("foodnetwork.uk")),
        UkChannelEntry("uk.hgtv.uk", 224, "HGTV", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("HGTV UK"),
            epgIds = listOf("hgtv.uk")),
        UkChannelEntry("uk.id.uk", 225, "ID", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Investigation Discovery", "ID UK"),
            epgIds = listOf("id.uk")),
        UkChannelEntry("uk.true.crime", 226, "TRUE CRIME", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("True Crime UK", "CBS Justice"),
            epgIds = listOf("truecrime.uk")),
        UkChannelEntry("uk.reality.xtra", 227, "Legend Xtra", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("RealityXtra", "CBS Reality"),
            epgIds = listOf("legendxtra.uk")),
        UkChannelEntry("uk.thatstv", 228, "That's TV", ChannelCategory.ENTERTAINMENT,
            aliases = listOf("Thats TV", "That's TV UK"),
            epgIds = listOf("thatstv.uk")),

        // --- Sports ---
        UkChannelEntry("uk.sky.sports.main", 301, "Sky Sports Main Event", ChannelCategory.SPORTS,
            aliases = listOf("Sky Sports ME", "Sky Sports Main", "SS Main Event"),
            epgIds = listOf("skysportsmainevent.uk", "skysportsme.uk")),
        UkChannelEntry("uk.sky.sports.pl", 302, "Sky Sports Premier League", ChannelCategory.SPORTS,
            aliases = listOf("Sky Sports PL", "Sky Sports Prem", "Sky Sports EPL", "SS Premier League"),
            epgIds = listOf("skysportspremierleague.uk", "skysportspl.uk")),
        UkChannelEntry("uk.sky.sports.football", 303, "Sky Sports Football", ChannelCategory.SPORTS,
            aliases = listOf("SS Football"),
            epgIds = listOf("skysportsfootball.uk")),
        UkChannelEntry("uk.sky.sports.cricket", 304, "Sky Sports Cricket", ChannelCategory.SPORTS,
            aliases = listOf("SS Cricket"),
            epgIds = listOf("skysportscricket.uk")),
        UkChannelEntry("uk.sky.sports.golf", 305, "Sky Sports Golf", ChannelCategory.SPORTS,
            aliases = listOf("SS Golf"),
            epgIds = listOf("skysportsgolf.uk")),
        UkChannelEntry("uk.sky.sports.f1", 306, "Sky Sports F1", ChannelCategory.SPORTS,
            aliases = listOf("Sky Sports Formula 1", "SS F1"),
            epgIds = listOf("skysportsf1.uk")),
        UkChannelEntry("uk.sky.sports.action", 307, "Sky Sports Action", ChannelCategory.SPORTS,
            aliases = listOf("Sky Sports NFL", "SS Action"),
            epgIds = listOf("skysportsaction.uk")),
        UkChannelEntry("uk.sky.sports.arena", 308, "Sky Sports Arena", ChannelCategory.SPORTS,
            aliases = listOf("SS Arena"),
            epgIds = listOf("skysportsarena.uk")),
        UkChannelEntry("uk.sky.sports.tennis", 309, "Sky Sports Tennis", ChannelCategory.SPORTS,
            aliases = listOf("SS Tennis"),
            epgIds = listOf("skysportstennis.uk")),
        UkChannelEntry("uk.sky.sports.racing", 310, "Sky Sports Racing", ChannelCategory.SPORTS,
            aliases = listOf("At The Races", "ATR"),
            epgIds = listOf("skysportsracing.uk")),
        UkChannelEntry("uk.sky.sports.news", 311, "Sky Sports News", ChannelCategory.SPORTS,
            aliases = listOf("SSN", "SS News"),
            epgIds = listOf("skysportsnews.uk")),
        UkChannelEntry("uk.sky.sports.mix", 312, "Sky Sports Mix", ChannelCategory.SPORTS,
            aliases = listOf("SS Mix"),
            epgIds = listOf("skysportsmix.uk")),
        UkChannelEntry("uk.sky.sports.plus", 313, "Sky Sports+", ChannelCategory.SPORTS,
            aliases = listOf("Sky Sports Plus", "Sky Sports +", "Sky Sports+ Main", "Sky Sports Plus Main", "SS+"),
            epgIds = listOf("skysportsplus.uk")),
        UkChannelEntry("uk.tnt.sports.1", 314, "TNT Sports 1", ChannelCategory.SPORTS,
            aliases = listOf("TNT Sport 1", "BT Sport 1", "BT Sports 1"),
            epgIds = listOf("tntsports1.uk", "btsport1.uk")),
        UkChannelEntry("uk.tnt.sports.2", 315, "TNT Sports 2", ChannelCategory.SPORTS,
            aliases = listOf("TNT Sport 2", "BT Sport 2", "BT Sports 2"),
            epgIds = listOf("tntsports2.uk", "btsport2.uk")),
        UkChannelEntry("uk.tnt.sports.3", 316, "TNT Sports 3", ChannelCategory.SPORTS,
            aliases = listOf("TNT Sport 3", "BT Sport 3", "BT Sports 3"),
            epgIds = listOf("tntsports3.uk", "btsport3.uk")),
        UkChannelEntry("uk.tnt.sports.4", 317, "TNT Sports 4", ChannelCategory.SPORTS,
            aliases = listOf("TNT Sport 4", "BT Sport 4", "BT Sport ESPN", "BT Sports 4"),
            epgIds = listOf("tntsports4.uk", "btsport4.uk")),
        UkChannelEntry("uk.tnt.sports.ultimate", 318, "TNT Sports Ultimate", ChannelCategory.SPORTS,
            aliases = listOf("TNT Sport Ultimate", "BT Sport Ultimate", "BT Sport 4K", "TNT Sports UHD"),
            epgIds = listOf("tntsportsultimate.uk")),
        UkChannelEntry("uk.premier.sports.1", 319, "Premier Sports 1", ChannelCategory.SPORTS,
            aliases = listOf("Premier Sport 1", "Viaplay Sports 1", "Viaplay 1"),
            epgIds = listOf("premiersports1.uk")),
        UkChannelEntry("uk.premier.sports.2", 320, "Premier Sports 2", ChannelCategory.SPORTS,
            aliases = listOf("Premier Sport 2", "Viaplay Sports 2", "Viaplay 2"),
            epgIds = listOf("premiersports2.uk")),
        UkChannelEntry("uk.premier.sports.rugby", 321, "Premier Sports Rugby", ChannelCategory.SPORTS,
            aliases = listOf("Viaplay Xtra", "Premier Sports Xtra", "FreeSports"),
            epgIds = listOf("premiersportsrugby.uk")),
        UkChannelEntry("uk.eurosport.1", 322, "Eurosport 1", ChannelCategory.SPORTS,
            aliases = listOf("British Eurosport 1", "Eurosport 1 UK"),
            epgIds = listOf("eurosport1.uk")),
        UkChannelEntry("uk.eurosport.2", 323, "Eurosport 2", ChannelCategory.SPORTS,
            aliases = listOf("British Eurosport 2", "Eurosport 2 UK"),
            epgIds = listOf("eurosport2.uk")),
        UkChannelEntry("uk.racing.tv", 324, "Racing TV", ChannelCategory.SPORTS,
            aliases = listOf("Racing UK"),
            epgIds = listOf("racingtv.uk")),
        UkChannelEntry("uk.mutv", 325, "MUTV", ChannelCategory.SPORTS,
            aliases = listOf("Manchester United TV"),
            epgIds = listOf("mutv.uk")),
        UkChannelEntry("uk.lfctv", 326, "LFCTV", ChannelCategory.SPORTS,
            aliases = listOf("LFC TV", "Liverpool TV"),
            epgIds = listOf("lfctv.uk")),
        UkChannelEntry("uk.dazn.uk", 327, "DAZN UK", ChannelCategory.SPORTS,
            aliases = listOf("DAZN 1 UK", "DAZN"),
            epgIds = listOf("dazn.uk")),
        UkChannelEntry("uk.sky.sports.box.office", 328, "Sky Sports Box Office", ChannelCategory.SPORTS,
            aliases = listOf("SS Box Office"),
            epgIds = listOf("skysportsboxoffice.uk")),
        UkChannelEntry("uk.tnt.sports.box.office", 329, "TNT Sports Box Office", ChannelCategory.SPORTS,
            aliases = listOf("BT Sport Box Office"),
            epgIds = listOf("tntsportsboxoffice.uk")),
        UkChannelEntry("uk.celtic.tv", 330, "Celtic TV", ChannelCategory.SPORTS,
            epgIds = listOf("celtictv.uk")),
        UkChannelEntry("uk.rangers.tv", 331, "Rangers TV", ChannelCategory.SPORTS,
            epgIds = listOf("rangerstv.uk")),
        UkChannelEntry("uk.la.liga.tv", 332, "LaLigaTV", ChannelCategory.SPORTS,
            aliases = listOf("La Liga TV", "LALIGATV"),
            epgIds = listOf("laligatv.uk")),

        // --- Movies ---
        UkChannelEntry("uk.sky.cinema.premiere", 401, "Sky Cinema Premiere", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Premiere"),
            epgIds = listOf("skycinemapremiere.uk")),
        UkChannelEntry("uk.sky.cinema.hits", 402, "Sky Cinema Hits", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Hits"),
            epgIds = listOf("skycinemahits.uk")),
        UkChannelEntry("uk.sky.cinema.greats", 403, "Sky Cinema Greats", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Greats"),
            epgIds = listOf("skycinemagreats.uk")),
        UkChannelEntry("uk.sky.cinema.action", 404, "Sky Cinema Action", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Action", "Sky Cinema Action & Adventure"),
            epgIds = listOf("skycinemaaction.uk")),
        UkChannelEntry("uk.sky.cinema.comedy", 405, "Sky Cinema Comedy", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Comedy"),
            epgIds = listOf("skycinemacomedy.uk")),
        UkChannelEntry("uk.sky.cinema.family", 406, "Sky Cinema Family", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Family"),
            epgIds = listOf("skycinemafamily.uk")),
        UkChannelEntry("uk.sky.cinema.thriller", 407, "Sky Cinema Thriller", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Thriller", "Sky Cinema Crime & Thriller"),
            epgIds = listOf("skycinemathriller.uk")),
        UkChannelEntry("uk.sky.cinema.drama", 408, "Sky Cinema Drama", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Drama", "Sky Cinema Drama & Romance"),
            epgIds = listOf("skycinemadrama.uk")),
        UkChannelEntry("uk.sky.cinema.scifi", 409, "Sky Cinema Sci-Fi & Horror", ChannelCategory.MOVIES,
            aliases = listOf("Sky Cinema Sci-Fi", "Sky Cinema SciFi", "Sky Movies Sci-Fi & Horror"),
            epgIds = listOf("skycinemascifi.uk")),
        UkChannelEntry("uk.sky.cinema.animation", 410, "Sky Cinema Animation", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Animation"),
            epgIds = listOf("skycinemaanimation.uk")),
        UkChannelEntry("uk.sky.cinema.select", 411, "Sky Cinema Select", ChannelCategory.MOVIES,
            aliases = listOf("Sky Movies Select"),
            epgIds = listOf("skycinemaselect.uk")),
        UkChannelEntry("uk.tcm.movies", 412, "TCM Movies", ChannelCategory.MOVIES,
            aliases = listOf("TCM", "Turner Classic Movies"),
            epgIds = listOf("tcmmovies.uk")),
        UkChannelEntry("uk.sony.movies", 413, "Sony Movies", ChannelCategory.MOVIES,
            aliases = listOf("GREAT! movies classic", "Great Movies Classic"),
            epgIds = listOf("sonymovies.uk")),
        UkChannelEntry("uk.great.romance", 414, "GREAT! romance", ChannelCategory.MOVIES,
            aliases = listOf("Great Romance", "Great! Romance", "GREAT! christmas"),
            epgIds = listOf("greatromance.uk")),
        UkChannelEntry("uk.movies.24", 415, "Movies 24", ChannelCategory.MOVIES,
            epgIds = listOf("movies24.uk")),
        UkChannelEntry("uk.movies.24.plus", 416, "Movies 24+", ChannelCategory.MOVIES,
            aliases = listOf("Movies 24 Plus"),
            epgIds = listOf("movies24plus.uk")),

        // --- News ---
        UkChannelEntry("uk.bbc.news", 501, "BBC News", ChannelCategory.NEWS,
            aliases = listOf("BBC News 24", "BBC News Channel"),
            epgIds = listOf("bbcnews.uk")),
        UkChannelEntry("uk.bbc.parliament", 502, "BBC Parliament", ChannelCategory.NEWS,
            epgIds = listOf("bbcparliament.uk")),
        UkChannelEntry("uk.sky.news", 503, "Sky News", ChannelCategory.NEWS,
            aliases = listOf("Sky News UK"),
            epgIds = listOf("skynews.uk")),
        UkChannelEntry("uk.gb.news", 504, "GB News", ChannelCategory.NEWS,
            aliases = listOf("GBNews"),
            epgIds = listOf("gbnews.uk")),
        UkChannelEntry("uk.talktv", 505, "TalkTV", ChannelCategory.NEWS,
            aliases = listOf("Talk TV", "Talk"),
            epgIds = listOf("talktv.uk")),
        UkChannelEntry("uk.cnn.uk", 506, "CNN International", ChannelCategory.NEWS,
            aliases = listOf("CNN UK", "CNN Intl"),
            epgIds = listOf("cnn.uk", "cnninternational.uk")),
        UkChannelEntry("uk.bloomberg.uk", 507, "Bloomberg TV", ChannelCategory.NEWS,
            aliases = listOf("Bloomberg", "Bloomberg UK", "Bloomberg Television"),
            epgIds = listOf("bloomberg.uk")),
        UkChannelEntry("uk.cnbc.uk", 508, "CNBC", ChannelCategory.NEWS,
            aliases = listOf("CNBC UK", "CNBC Europe"),
            epgIds = listOf("cnbc.uk")),
        UkChannelEntry("uk.al.jazeera.en", 509, "Al Jazeera English", ChannelCategory.NEWS,
            aliases = listOf("Al Jazeera", "Al Jazeera Eng"),
            epgIds = listOf("aljazeeraenglish.uk")),
        UkChannelEntry("uk.euronews.en", 510, "Euronews", ChannelCategory.NEWS,
            aliases = listOf("Euronews English"),
            epgIds = listOf("euronews.uk")),
        UkChannelEntry("uk.france24.en", 511, "France 24 English", ChannelCategory.NEWS,
            aliases = listOf("France 24", "France 24 Eng"),
            epgIds = listOf("france24english.uk")),
        UkChannelEntry("uk.nhk.world", 512, "NHK World-Japan", ChannelCategory.NEWS,
            aliases = listOf("NHK World"),
            epgIds = listOf("nhkworld.uk")),
        UkChannelEntry("uk.trt.world", 513, "TRT World", ChannelCategory.NEWS,
            epgIds = listOf("trtworld.uk")),

        // --- Documentaries ---
        UkChannelEntry("uk.discovery", 601, "Discovery Channel", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Discovery", "Discovery UK"),
            epgIds = listOf("discovery.uk")),
        UkChannelEntry("uk.discovery.history", 602, "Discovery History", ChannelCategory.DOCUMENTARY,
            epgIds = listOf("discoveryhistory.uk")),
        UkChannelEntry("uk.discovery.science", 603, "Discovery Science", ChannelCategory.DOCUMENTARY,
            epgIds = listOf("discoveryscience.uk")),
        UkChannelEntry("uk.discovery.turbo", 604, "Discovery Turbo", ChannelCategory.DOCUMENTARY,
            epgIds = listOf("discoveryturbo.uk")),
        UkChannelEntry("uk.natgeo", 605, "National Geographic", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Nat Geo", "NatGeo", "National Geographic UK"),
            epgIds = listOf("natgeo.uk")),
        UkChannelEntry("uk.natgeo.wild", 606, "National Geographic Wild", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Nat Geo Wild", "NatGeo Wild"),
            epgIds = listOf("natgeowild.uk")),
        UkChannelEntry("uk.sky.documentaries", 607, "Sky Documentaries", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Sky Docs"),
            epgIds = listOf("skydocumentaries.uk")),
        UkChannelEntry("uk.sky.nature", 608, "Sky Nature", ChannelCategory.DOCUMENTARY,
            epgIds = listOf("skynature.uk")),
        UkChannelEntry("uk.sky.history", 609, "Sky History", ChannelCategory.DOCUMENTARY,
            aliases = listOf("History", "History UK", "History Channel"),
            epgIds = listOf("skyhistory.uk")),
        UkChannelEntry("uk.sky.history.2", 610, "Sky History 2", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Sky History2", "History 2", "H2"),
            epgIds = listOf("skyhistory2.uk")),
        UkChannelEntry("uk.animal.planet", 611, "Animal Planet", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Animal Planet UK"),
            epgIds = listOf("animalplanet.uk")),
        UkChannelEntry("uk.pbs.america", 612, "PBS America", ChannelCategory.DOCUMENTARY,
            epgIds = listOf("pbsamerica.uk")),
        UkChannelEntry("uk.smithsonian", 613, "Smithsonian Channel", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Smithsonian", "Smithsonian UK"),
            epgIds = listOf("smithsonian.uk")),
        UkChannelEntry("uk.discovery.plus1", 614, "Discovery +1", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Discovery Channel +1"),
            epgIds = listOf("discoveryplus1.uk")),
        UkChannelEntry("uk.natgeo.plus1", 615, "National Geographic +1", ChannelCategory.DOCUMENTARY,
            aliases = listOf("Nat Geo +1"),
            epgIds = listOf("natgeoplus1.uk")),
        UkChannelEntry("uk.sky.history.plus1", 616, "Sky History +1", ChannelCategory.DOCUMENTARY,
            aliases = listOf("History +1"),
            epgIds = listOf("skyhistoryplus1.uk")),

        // --- Kids ---
        UkChannelEntry("uk.cbeebies", 701, "CBeebies", ChannelCategory.KIDS,
            epgIds = listOf("cbeebies.uk")),
        UkChannelEntry("uk.cbbc", 702, "CBBC", ChannelCategory.KIDS,
            epgIds = listOf("cbbc.uk")),
        UkChannelEntry("uk.milkshake", 703, "Milkshake!", ChannelCategory.KIDS,
            aliases = listOf("Milkshake"),
            epgIds = listOf("milkshake.uk")),
        UkChannelEntry("uk.nickelodeon", 704, "Nickelodeon", ChannelCategory.KIDS,
            aliases = listOf("Nick", "Nickelodeon UK"),
            epgIds = listOf("nickelodeon.uk")),
        UkChannelEntry("uk.nick.jr", 705, "Nick Jr.", ChannelCategory.KIDS,
            aliases = listOf("Nick Jr", "Nick Junior"),
            epgIds = listOf("nickjr.uk")),
        UkChannelEntry("uk.nicktoons", 706, "Nicktoons", ChannelCategory.KIDS,
            aliases = listOf("Nick Toons"),
            epgIds = listOf("nicktoons.uk")),
        UkChannelEntry("uk.cartoon.network", 707, "Cartoon Network", ChannelCategory.KIDS,
            aliases = listOf("Cartoon Network UK", "CN"),
            epgIds = listOf("cartoonnetwork.uk")),
        UkChannelEntry("uk.boomerang", 708, "Boomerang", ChannelCategory.KIDS,
            aliases = listOf("Boomerang UK"),
            epgIds = listOf("boomerang.uk")),
        UkChannelEntry("uk.cartoonito", 709, "Cartoonito", ChannelCategory.KIDS,
            epgIds = listOf("cartoonito.uk")),
        UkChannelEntry("uk.pop", 710, "POP", ChannelCategory.KIDS,
            aliases = listOf("POP TV"),
            epgIds = listOf("pop.uk")),
        UkChannelEntry("uk.tiny.pop", 711, "Tiny Pop", ChannelCategory.KIDS,
            epgIds = listOf("tinypop.uk")),
        UkChannelEntry("uk.sky.kids", 712, "Sky Kids", ChannelCategory.KIDS,
            epgIds = listOf("skykids.uk")),
        UkChannelEntry("uk.nick.jr.too", 713, "Nick Jr. Too", ChannelCategory.KIDS,
            aliases = listOf("Nick Jr Too"),
            epgIds = listOf("nickjrtoo.uk")),
        UkChannelEntry("uk.pop.max", 714, "POP Max", ChannelCategory.KIDS,
            epgIds = listOf("popmax.uk")),
        UkChannelEntry("uk.baby.tv", 715, "BabyTV", ChannelCategory.KIDS,
            aliases = listOf("Baby TV"),
            epgIds = listOf("babytv.uk")),

        // --- Music ---
        UkChannelEntry("uk.mtv.music", 801, "MTV Music", ChannelCategory.MUSIC,
            epgIds = listOf("mtvmusic.uk")),
        UkChannelEntry("uk.mtv.hits", 802, "MTV Hits", ChannelCategory.MUSIC,
            epgIds = listOf("mtvhits.uk")),
        UkChannelEntry("uk.mtv.80s", 803, "MTV 80s", ChannelCategory.MUSIC,
            epgIds = listOf("mtv80s.uk")),
        UkChannelEntry("uk.mtv.90s", 804, "MTV 90s", ChannelCategory.MUSIC,
            epgIds = listOf("mtv90s.uk")),
        UkChannelEntry("uk.now.70s", 805, "NOW 70s", ChannelCategory.MUSIC,
            epgIds = listOf("now70s.uk")),
        UkChannelEntry("uk.now.80s", 806, "NOW 80s", ChannelCategory.MUSIC,
            epgIds = listOf("now80s.uk")),
        UkChannelEntry("uk.now.90s", 807, "NOW 90s", ChannelCategory.MUSIC,
            aliases = listOf("NOW 90s & 00s"),
            epgIds = listOf("now90s.uk")),
        UkChannelEntry("uk.now.rock", 808, "NOW Rock", ChannelCategory.MUSIC,
            epgIds = listOf("nowrock.uk")),
        UkChannelEntry("uk.clubland.tv", 809, "Clubland TV", ChannelCategory.MUSIC,
            aliases = listOf("Clubland"),
            epgIds = listOf("clublandtv.uk")),
        UkChannelEntry("uk.club.mtv", 810, "Club MTV", ChannelCategory.MUSIC,
            epgIds = listOf("clubmtv.uk")),
        UkChannelEntry("uk.the.box", 811, "The Box", ChannelCategory.MUSIC,
            epgIds = listOf("thebox.uk")),
        UkChannelEntry("uk.4music", 812, "4Music", ChannelCategory.MUSIC,
            aliases = listOf("4 Music"),
            epgIds = listOf("4music.uk")),
        UkChannelEntry("uk.kiss", 813, "Kiss", ChannelCategory.MUSIC,
            aliases = listOf("Kiss TV"),
            epgIds = listOf("kiss.uk")),
        UkChannelEntry("uk.magic", 814, "Magic", ChannelCategory.MUSIC,
            aliases = listOf("Magic TV"),
            epgIds = listOf("magic.uk")),
        UkChannelEntry("uk.kerrang", 815, "Kerrang!", ChannelCategory.MUSIC,
            aliases = listOf("Kerrang", "Kerrang TV"),
            epgIds = listOf("kerrang.uk")),
        UkChannelEntry("uk.mtv.live", 816, "MTV Live", ChannelCategory.MUSIC,
            epgIds = listOf("mtvlive.uk")),

        // --- Ireland ---
        UkChannelEntry("ie.rte.one", 901, "RTÉ One", ChannelCategory.IRELAND,
            aliases = listOf("RTE One", "RTE 1", "RTÉ 1", "RTE1"),
            epgIds = listOf("rte1.ie", "rteone.ie")),
        UkChannelEntry("ie.rte.two", 902, "RTÉ2", ChannelCategory.IRELAND,
            aliases = listOf("RTE Two", "RTE 2", "RTÉ Two", "RTÉ 2", "RTE2"),
            epgIds = listOf("rte2.ie", "rtetwo.ie")),
        UkChannelEntry("ie.virgin.media.one", 903, "Virgin Media One", ChannelCategory.IRELAND,
            aliases = listOf("Virgin Media 1", "TV3 Ireland", "TV3 IE"),
            epgIds = listOf("virginmediaone.ie")),
        UkChannelEntry("ie.virgin.media.two", 904, "Virgin Media Two", ChannelCategory.IRELAND,
            aliases = listOf("Virgin Media 2", "3e"),
            epgIds = listOf("virginmediatwo.ie")),
        UkChannelEntry("ie.virgin.media.three", 905, "Virgin Media Three", ChannelCategory.IRELAND,
            aliases = listOf("Virgin Media 3", "be3"),
            epgIds = listOf("virginmediathree.ie")),
        UkChannelEntry("ie.tg4", 906, "TG4", ChannelCategory.IRELAND,
            epgIds = listOf("tg4.ie")),
        UkChannelEntry("ie.rte.news", 907, "RTÉ News", ChannelCategory.IRELAND,
            aliases = listOf("RTE News"),
            epgIds = listOf("rtenews.ie")),
        UkChannelEntry("ie.virgin.media.four", 908, "Virgin Media Four", ChannelCategory.IRELAND,
            aliases = listOf("Virgin Media 4"),
            epgIds = listOf("virginmediafour.ie")),

        // --- US English ---
        UkChannelEntry("us.abc", 951, "ABC", ChannelCategory.US_ENGLISH,
            aliases = listOf("ABC US", "ABC East", "ABC West"),
            epgIds = listOf("abc.us")),
        UkChannelEntry("us.cbs", 952, "CBS", ChannelCategory.US_ENGLISH,
            aliases = listOf("CBS US", "CBS East", "CBS West"),
            epgIds = listOf("cbs.us")),
        UkChannelEntry("us.nbc", 953, "NBC", ChannelCategory.US_ENGLISH,
            aliases = listOf("NBC US", "NBC East", "NBC West"),
            epgIds = listOf("nbc.us")),
        UkChannelEntry("us.fox", 954, "FOX", ChannelCategory.US_ENGLISH,
            aliases = listOf("FOX US", "FOX East", "FOX West"),
            epgIds = listOf("fox.us")),
        UkChannelEntry("us.espn", 955, "ESPN", ChannelCategory.US_ENGLISH,
            aliases = listOf("ESPN US", "ESPN 1", "ESPN USA"),
            epgIds = listOf("espn.us")),
        UkChannelEntry("us.espn2", 956, "ESPN2", ChannelCategory.US_ENGLISH,
            aliases = listOf("ESPN 2", "ESPN2 US", "ESPN 2 US"),
            epgIds = listOf("espn2.us")),
        UkChannelEntry("us.hbo", 957, "HBO", ChannelCategory.US_ENGLISH,
            aliases = listOf("HBO East", "HBO US"),
            epgIds = listOf("hbo.us")),
        UkChannelEntry("us.cnn", 958, "CNN", ChannelCategory.US_ENGLISH,
            aliases = listOf("CNN US", "CNN USA"),
            epgIds = listOf("cnn.us")),
        UkChannelEntry("us.fox.news", 959, "Fox News", ChannelCategory.US_ENGLISH,
            aliases = listOf("Fox News Channel", "FNC"),
            epgIds = listOf("foxnews.us")),
        UkChannelEntry("us.nfl.network", 960, "NFL Network", ChannelCategory.US_ENGLISH,
            aliases = listOf("NFL Net", "NFL Network US"),
            epgIds = listOf("nflnetwork.us")),
        UkChannelEntry("us.nba.tv", 961, "NBA TV", ChannelCategory.US_ENGLISH,
            aliases = listOf("NBATV", "NBA TV US"),
            epgIds = listOf("nbatv.us")),
        UkChannelEntry("us.msnbc", 962, "MSNBC", ChannelCategory.US_ENGLISH,
            epgIds = listOf("msnbc.us")),
        UkChannelEntry("us.tnt", 963, "TNT", ChannelCategory.US_ENGLISH,
            aliases = listOf("TNT US", "TNT USA", "TNT East", "TNT West"),
            epgIds = listOf("tnt.us")),
        UkChannelEntry("us.tbs", 964, "TBS", ChannelCategory.US_ENGLISH,
            aliases = listOf("TBS US"),
            epgIds = listOf("tbs.us")),
        UkChannelEntry("us.fs1", 965, "FS1", ChannelCategory.US_ENGLISH,
            aliases = listOf("Fox Sports 1", "FS1 US"),
            epgIds = listOf("fs1.us")),
        UkChannelEntry("us.fs2", 966, "FS2", ChannelCategory.US_ENGLISH,
            aliases = listOf("Fox Sports 2", "FS2 US"),
            epgIds = listOf("fs2.us")),
        UkChannelEntry("us.amc", 967, "AMC", ChannelCategory.US_ENGLISH,
            aliases = listOf("AMC US"),
            epgIds = listOf("amc.us")),
        UkChannelEntry("us.fx", 968, "FX", ChannelCategory.US_ENGLISH,
            aliases = listOf("FX US"),
            epgIds = listOf("fx.us")),
        UkChannelEntry("us.mlb.network", 969, "MLB Network", ChannelCategory.US_ENGLISH,
            aliases = listOf("MLB Net", "MLB Network US"),
            epgIds = listOf("mlbnetwork.us")),
        UkChannelEntry("us.nhl.network", 970, "NHL Network", ChannelCategory.US_ENGLISH,
            aliases = listOf("NHL Net", "NHL Network US"),
            epgIds = listOf("nhlnetwork.us")),
        UkChannelEntry("us.cbssn", 971, "CBS Sports Network", ChannelCategory.US_ENGLISH,
            aliases = listOf("CBSSN", "CBS Sports", "CBS Sports Net", "CBS Sports Network US"),
            epgIds = listOf("cbssn.us")),
        UkChannelEntry("us.usa.network", 972, "USA Network", ChannelCategory.US_ENGLISH,
            aliases = listOf("USA Network US", "USA Net", "USA East"),
            epgIds = listOf("usanetwork.us")),
    )

    private val byId: Map<String, UkChannelEntry> = entries.associateBy { it.id }

    private val byNameKey: Map<String, List<UkChannelEntry>> = buildMap<String, MutableList<UkChannelEntry>> {
        for (entry in this@UkChannelRegistry.entries) {
            val allNames = listOf(entry.name) + entry.aliases
            for (candidate in allNames) {
                val key = normalizeNameKey(candidate)
                if (key.isNotEmpty()) {
                    getOrPut(key) { mutableListOf() }.add(entry)
                }
            }
        }
    }

    private val byEpgId: Map<String, UkChannelEntry> = buildMap {
        for (entry in this@UkChannelRegistry.entries) {
            put(entry.id.lowercase(), entry)
            for (epg in entry.epgIds) {
                put(epg.lowercase(), entry)
            }
        }
    }

    internal fun normalizeNameKey(name: String): String {
        val folded = buildString(name.length) {
            for (ch in name.lowercase()) {
                append(ACCENT_MAP[ch] ?: ch)
            }
        }
        val plusHandled = folded
            .replace(PLUS_ONE_KEY_REGEX, " plus1")
            .replace(TRAILING_PLUS_KEY_REGEX, "plus")
            .replace("&", " ")
        return buildString(plusHandled.length) {
            var prevSpace = true
            for (ch in plusHandled) {
                if (ch.isLetterOrDigit()) {
                    append(ch)
                    prevSpace = false
                } else if (!prevSpace) {
                    append(' ')
                    prevSpace = true
                }
            }
        }.trim()
    }

    private fun hasPlusOneMarker(text: String): Boolean =
        PLUS_ONE_MARKER_REGEX.containsMatchIn(text) ||
            text.lowercase().contains("plus1")

    private fun isUsHint(tvgId: String?, rawGroup: String?): Boolean {
        val t = tvgId?.lowercase().orEmpty()
        val g = rawGroup?.lowercase().orEmpty()
        return t.endsWith(".us") ||
            US_GROUP_HINT_REGEX.containsMatchIn(g)
    }

    private fun pickCandidate(
        candidates: List<UkChannelEntry>?,
        tvgId: String?,
        rawGroup: String?,
    ): UkChannelEntry? {
        if (candidates.isNullOrEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        val usHint = isUsHint(tvgId, rawGroup)
        return if (usHint) {
            candidates.firstOrNull { it.category == ChannelCategory.US_ENGLISH } ?: candidates[0]
        } else {
            candidates.firstOrNull { it.category != ChannelCategory.US_ENGLISH } ?: candidates[0]
        }
    }

    /** Looks up a canonical entry by normalized channel name, optional XMLTV [tvgId], and [rawGroup]. */
    fun match(cleanedName: String, tvgId: String? = null, rawGroup: String? = null): UkChannelEntry? {
        val trimmedName = cleanedName.trim()
        val namePlusOne = hasPlusOneMarker(trimmedName)
        val nameNation = nationMarker(trimmedName)

        // A nation's own feed (BBC One NI, BBC Ireland, ...) must never be folded into the England channel
        // just because it shares its name stem or guide id.
        fun clashes(entry: UkChannelEntry): Boolean =
            nameNation != null && entry.id.startsWith("uk.bbc.") &&
                nationMarker(entry.name) != nameNation &&
                entry.aliases.none { nationMarker(it) == nameNation }

        if (trimmedName.isNotEmpty()) {
            val key = normalizeNameKey(trimmedName)
            pickCandidate(byNameKey[key], tvgId, rawGroup)?.let { return it }

            val regionKey = stripTrailingRegion(key)
            if (regionKey != key) {
                pickCandidate(byNameKey[regionKey], tvgId, rawGroup)?.takeIf { !clashes(it) }?.let { return it }
            }
        }

        val normalizedTvg = tvgId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalizedTvg != null) {
            val epgMatch = byEpgId[normalizedTvg] ?: run {
                val stem = normalizedTvg.substringBefore('.')
                val ukCandidate = byEpgId["$stem.uk"] ?: byEpgId["$stem.ie"] ?: byEpgId["$stem.us"]
                ukCandidate
            }
            if (epgMatch != null && hasPlusOneMarker(epgMatch.name) == namePlusOne && !clashes(epgMatch)) {
                return epgMatch
            }
        }
        return null
    }

    private val NATION_REGEX = Regex(
        """\b(northern ireland|n ireland|ni|ireland|irish|eire|scotland|scottish|wales|welsh|cymru)\b"""
    )

    /** The nation a channel name points at ("ni" for Northern Ireland, "ie", "scotland", "wales"), or null. */
    internal fun nationMarker(name: String): String? {
        val m = NATION_REGEX.find(normalizeNameKey(name)) ?: return null
        return when (m.value) {
            "northern ireland", "n ireland", "ni" -> "ni"
            "ireland", "irish", "eire" -> "ie"
            "scotland", "scottish" -> "scotland"
            else -> "wales"
        }
    }

    /** The registry channel owning guide id [tvgId] (also by its `.uk`/`.ie`/`.us` stem), or null. */
    internal fun matchByEpgId(tvgId: String): UkChannelEntry? {
        val t = tvgId.trim().lowercase().takeIf { it.isNotEmpty() } ?: return null
        val stem = t.substringBefore('.')
        return byEpgId[t] ?: byEpgId["$stem.uk"] ?: byEpgId["$stem.ie"] ?: byEpgId["$stem.us"]
    }

    fun findById(id: String): UkChannelEntry? = byId[id]

    /** Curated US Sports channels exposed as [GuideChannel]s for the Sports Live tab. */
    fun curatedUsSportsGuideChannels(): List<GuideChannel> = US_SPORTS_GUIDE_IDS.mapNotNull { id ->
        findById(id)?.let { entry ->
            GuideChannel(
                id = entry.id,
                name = entry.name,
                category = "Sports",
                number = entry.number,
                logoUrl = null,
                mainGuide = false,
                sportsGuide = true,
            )
        }
    }

    private val US_SPORTS_GUIDE_IDS = listOf(
        "us.espn",
        "us.espn2",
        "us.fs1",
        "us.tnt",
        "us.cbssn",
        "us.nfl.network",
        "us.nba.tv",
        "us.nhl.network",
        "us.mlb.network",
    )

    private fun stripTrailingRegion(name: String): String {
        val normalized = normalizeNameKey(name)
        for (region in REGION_SUFFIXES) {
            if (normalized.endsWith(" $region") && normalized.length > region.length + 2) {
                return normalized.substring(0, normalized.length - region.length).trim()
            }
        }
        return normalized
    }
}
