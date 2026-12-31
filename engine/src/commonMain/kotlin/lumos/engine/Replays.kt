package lumos.engine

import io.ktor.http.decodeURLQueryComponent
import kotlin.concurrent.Volatile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Past races to watch, for the Sports section of every app: the replay addons' lists (Nuvio Live Sports and
 * SeriousSportSync) read into one season per series, set out as a show's episodes are. Being listed doesn't mean there's a video:
 * [sources] says, and the apps only show a race once it has answered with one.
 */
class Replays(private val lumos: Lumos) {
    /** Where a replay's video is asked for: the addon, and its own type and id for it */
    internal data class Source(val addon: String, val type: String, val id: String)

    internal data class Replay(val read: ReplayNames.Read, val picture: String?, val sources: List<Source>) {
        /** The same on every device and every time, whichever addon had it: what the place in it is kept under */
        val key: String get() = read.key
    }

    /** Whether a race had a video when it was last asked about, and when that was */
    private data class Asked(val ok: Boolean, val at: Long)
    /** Where someone got to in a race, in seconds */
    private data class Place(val position: Double, val duration: Double, val at: Long)

    // (each is replaced whole, never changed in place, so a screen can read them while something else is being asked)
    @Volatile private var kept: List<Replay> = emptyList()
    @Volatile private var keptAt = 0L
    @Volatile private var asked: Map<String, Asked> = emptyMap()
    @Volatile private var places: Map<String, Place> = emptyMap()
    /** Videos just found, so choosing a race that's only now been checked plays at once (their links don't last) */
    @Volatile private var fresh: Map<String, Pair<Long, List<Stream>>> = emptyMap()
    /** Someone chose a race and is waiting: the checking stands aside */
    @Volatile private var waiting = 0
    private val listing = Mutex()

    /** Fetches the lists again when they're a while old, then as [list] */
    @Throws(Exception::class)
    suspend fun motor(): String = listing.withLock {
        if (kept.isEmpty() || lumos.clock() - keptAt > KEEP_MS) {
            val found = find()
            // (an addon that's asleep mustn't empty a list that was there)
            if (found.isNotEmpty()) { kept = found; keptAt = lumos.clock() }
        }
        list()
    }

    /** No lists yet (no answer from the addons so far): worth asking again soon, rather than in a while */
    fun nothingYet(): Boolean = kept.isEmpty()

    /**
     * Every race that's known to have a video, in the order to show them, as JSON:
     * [{key, page, seriesName, tab, title, name, session, day, picture, spare, position, duration, watched}]
     */
    fun list(): String = buildJsonArray {
        val there = shown().filter { asked[it.key]?.ok == true }
        // (the smaller series share a page, one after the other in the order of [ReplayNames.SERIES], each under its own name)
        val order = ReplayNames.SERIES.keys.toList()
        val newest = there.filter { it.read.day.isNotEmpty() }.groupBy { it.read.page }.mapValues { (_, l) -> l.maxOf { it.read.day.take(4) } }
        for (r in there.sortedBy { if (it.read.page == ReplayNames.MORE) order.indexOf(it.read.series) else -1 }) add(buildJsonObject {
            val name = ReplayNames.SERIES[r.read.series] ?: r.read.series
            // (last season's October isn't this one's)
            val year = r.read.day.take(4)
            val tab = if (r.read.page == ReplayNames.MORE) name else if (year.isEmpty() || year == newest[r.read.page] || r.read.tab == year) r.read.tab else "${r.read.tab} $year"
            put("key", r.key); put("page", r.read.page); put("seriesName", name)
            put("tab", tab); put("title", r.read.title); put("name", r.read.name); put("session", r.read.session ?: "")
            put("day", r.read.day); put("dayText", ReplayNames.dayText(r.read.day))
            val own = photo(r.picture)
            (own ?: r.picture)?.let { put("picture", it) }
            // (the addon's own copy of the picture, for when the first can't be had)
            if (own != null) put("spare", r.picture!!)
            places[placeKey(r.key)]?.let { p ->
                put("position", p.position); put("duration", p.duration); put("watched", p.duration > 0 && p.position / p.duration >= Lumos.FINISHED)
            }
        })
    }.toString()

    /** Whether any replay addon that's installed has races listed at all */
    fun any(): Boolean = shown().isNotEmpty()

    /** (an addon that's been taken out takes its races with it) */
    private fun shown(): List<Replay> {
        val here = lumos.engine.addons.mapTo(HashSet()) { it.base }
        return kept.mapNotNull { r -> r.sources.filter { it.addon in here }.takeIf { it.isNotEmpty() }?.let { r.copy(sources = it) } }
    }

    /**
     * The next race to ask about, the ones on [page] first, newest first; null when all are known. A race with a video is
     * believed for a week; one without is asked about again next day, or the same hour while the race is only just over
     */
    fun next(page: String): String? {
        val now = lumos.clock()
        return shown().sortedBy { if (it.read.page == page) 0 else 1 }.firstOrNull { r ->
            val a = asked[r.key] ?: return@firstOrNull true
            val recent = r.read.day.length == 10 && a.at - ReplayNames.millis(r.read.day) < 4 * DAY_MS
            now - a.at > if (a.ok) 7 * DAY_MS else if (recent) DAY_MS / 24 else DAY_MS
        }?.key
    }

    /** Asks whether the race [key] has a video now. Asked one at a time: the addons answer with nothing when hurried */
    @Throws(Exception::class)
    suspend fun check(key: String): Boolean {
        while (waiting > 0) delay(500)
        val r = shown().firstOrNull { it.key == key } ?: return false
        val found = videos(r, 2)
        note(key, found)
        return found.isNotEmpty()
    }

    /** The videos of the race [key], best first, as JSON: [{url, headers, label}]. Empty: none to be had */
    @Throws(Exception::class)
    suspend fun sources(key: String): String {
        val replay = shown().firstOrNull { it.key == key } ?: return "[]"
        val ready = fresh[key]?.takeIf { lumos.clock() - it.first < FRESH_MS }?.second
        val found = ready ?: try {
            waiting++
            videos(replay, 3).also { note(key, it) }
        } finally { waiting-- }
        return buildJsonArray {
            for (s in found) add(buildJsonObject {
                put("url", s.url!!)
                putJsonObject("headers") { s.headers.forEach { (k, v) -> put(k, v) } }
                put("label", listOfNotNull(s.name, s.title).joinToString(" · ").replace(Regex("\\s+"), " ").take(120))
            })
        }.toString()
    }

    /** None of the videos of [key] would play: its links are made again next time it's chosen */
    fun failed(key: String) { fresh = fresh - key }

    /** Where they've got to in the race [key], in seconds. Kept apart from Continue Watching, which is films and shows */
    fun place(key: String, position: Double, duration: Double) {
        if (duration <= 0 || position <= 5) return
        places = places + (placeKey(key) to Place(position, duration, lumos.clock()))
    }

    /** Where to start the race [key], in seconds: where they were, or the start once it's been watched */
    fun startOf(key: String): Double = places[placeKey(key)]?.takeIf { it.position / it.duration < Lumos.FINISHED }?.position ?: 0.0

    private fun placeKey(key: String) = "${lumos.viewer}/$key"

    private fun note(key: String, found: List<Stream>) {
        val now = lumos.clock()
        asked = asked + (key to Asked(found.isNotEmpty(), now))
        fresh = (if (found.isEmpty()) fresh - key else fresh + (key to (now to found))).filterValues { now - it.first < FRESH_MS }
    }

    private suspend fun videos(r: Replay, tries: Int): List<Stream> {
        for (attempt in 0 until tries) {
            val streams = r.sources.flatMap { ask(it) }
            if (streams.isNotEmpty()) return best(streams)
            // (it's still looking: it has the answer a moment later)
            if (attempt < tries - 1) delay(1500)
        }
        return emptyList()
    }

    private suspend fun ask(s: Source): List<Stream> {
        val addon = lumos.engine.addons.firstOrNull { it.base == s.addon } ?: return emptyList()
        return withTimeoutOrNull(STREAM_MS) { runCatching { addon.streams(s.type, s.id) }.getOrNull() }.orEmpty().filter(::plays)
    }

    /** Everything to keep between runs, for the app to put in its own private file (the addons' addresses are in it) */
    fun saved(): String = buildJsonObject {
        put("at", keptAt)
        put("list", buildJsonArray {
            for (r in kept) add(buildJsonObject {
                put("s", r.read.series); put("n", r.read.name); r.read.session?.let { put("e", it) }; put("d", r.read.day); put("t", r.read.tab)
                r.picture?.let { put("p", it) }
                put("from", buildJsonArray { r.sources.forEach { x -> add(buildJsonObject { put("a", x.addon); put("t", x.type); put("i", x.id) }) } })
            })
        })
        putJsonObject("asked") { asked.forEach { (k, a) -> putJsonObject(k) { put("ok", a.ok); put("at", a.at) } } }
        putJsonObject("places") { places.forEach { (k, p) -> putJsonObject(k) { put("p", p.position); put("d", p.duration); put("at", p.at) } } }
    }.toString()

    fun restore(text: String) {
        val o = runCatching { json.parseToJsonElement(text).obj() }.getOrNull() ?: return
        kept = o["list"].arr().mapNotNull { e ->
            val r = e.obj() ?: return@mapNotNull null
            val read = ReplayNames.Read(r.str("s") ?: return@mapNotNull null, r.str("n") ?: return@mapNotNull null, r.str("e"), r.str("d") ?: "", r.str("t") ?: "")
            Replay(read, r.str("p"), r["from"].arr().mapNotNull { x -> x.obj()?.let { Source(it.str("a") ?: "", it.str("t") ?: "", it.str("i") ?: "") } })
        }
        keptAt = o.long("at") ?: 0L
        asked = o["asked"].obj()?.mapNotNull { (k, v) -> v.obj()?.let { k to Asked(it.bool("ok") == true, it.long("at") ?: 0L) } }?.toMap().orEmpty()
        places = o["places"].obj()?.mapNotNull { (k, v) -> v.obj()?.let { k to Place(it.double("p") ?: 0.0, it.double("d") ?: 0.0, it.long("at") ?: 0L) } }?.toMap().orEmpty()
    }

    private suspend fun find(): List<Replay> = coroutineScope {
        val addons = lumos.engine.manifests()
        val lists = addons.map { (a, m) -> async {
            val who = "${m.id} ${m.name}".lowercase()
            runCatching {
                when {
                    "nuvio" in who && "sport" in who -> nuvio(a, m)
                    "serioussport" in who -> serious(a, m)
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())
        } }.awaitAll()
        merge(lists.flatten())
    }

    /** Nuvio Live Sports: one long motorsport list, a page at a time */
    private suspend fun nuvio(a: Addon, m: Manifest): List<Replay> {
        val c = m.catalogs.firstOrNull { it.id.endsWith("replays_motorsport") } ?: return emptyList()
        val all = LinkedHashMap<String, MetaPreview>()
        var skip = 0
        while (skip <= MOST) {
            val page = withTimeoutOrNull(LIST_MS) { runCatching { a.catalog(c.type, c.id, mapOf("skip" to "$skip")) }.getOrNull() }.orEmpty()
            val before = all.size
            page.forEach { all.getOrPut(it.id) { it } }
            if (all.size == before) break
            skip += page.size
        }
        return all.values.mapNotNull { p ->
            ReplayNames.read(p.name, p.releaseInfo)?.let { Replay(it, p.background ?: p.poster, listOf(Source(a.base, p.type, p.id))) }
        }
    }

    /** SeriousSportSync: a list per kind of session */
    private suspend fun serious(a: Addon, m: Manifest): List<Replay> = coroutineScope {
        m.catalogs.filter { (it.id.startsWith("f1-") || it.id.startsWith("motogp-")) && !it.id.endsWith("upcoming") }.map { c -> async {
            val list = withTimeoutOrNull(LIST_MS) { runCatching { a.catalog(c.type, c.id) }.getOrNull() }.orEmpty()
            list.mapNotNull { p ->
                ReplayNames.event(c.id.substringBefore('-'), p.name, c.id.substringAfter('-').replace('-', ' '), p.releaseInfo)
                    ?.let { Replay(it, p.background ?: p.poster, listOf(Source(a.base, p.type, p.id))) }
            }
        } }.awaitAll().flatten()
    }

    internal companion object {
        const val KEEP_MS = 15 * 60_000L
        const val LIST_MS = 15_000L
        const val STREAM_MS = 20_000L
        const val FRESH_MS = 20 * 60_000L
        const val DAY_MS = 24 * 3_600_000L
        const val MOST = 1500

        /** The real photo behind Nuvio Live Sports' picture, which has the title written over it: …/img?url=<the photo>&text=… */
        fun photo(picture: String?): String? = picture?.takeIf { "/img?" in it }?.let { Regex("[?&]url=([^&]+)").find(it)?.groupValues?.get(1) }
            ?.let { runCatching { it.decodeURLQueryComponent() }.getOrNull() }?.takeIf { it.startsWith("http") }

        /** A video a player can open: not a web page, a donation link, or a button that starts a download */
        fun plays(s: Stream): Boolean {
            val url = s.url ?: return false
            if (!url.startsWith("http")) return false
            val text = s.text.lowercase()
            return listOf("support us", "donat", "/warm/", "warm to", "web stream", "live search:").none { it in text || it in url.lowercase() }
        }

        /** A whole file before the site's own ladder of sizes (it opens in a third of the time), the largest picture first */
        fun best(list: List<Stream>): List<Stream> = list.distinctBy { it.url }.sortedWith(
            compareBy<Stream> { if (".m3u8" in it.url!!.lowercase() || "hls" in it.text.lowercase()) 1 else 0 }
                .thenByDescending { Regex("(\\d{3,4})p").find(it.text)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
        )

        /** The same race from two addons is one race, with both to ask; a weekend is one weekend however each part names it */
        fun merge(all: List<Replay>): List<Replay> {
            // ("Spanish Grand Prix" on the preview show, "Spanish Madrid Grand Prix" on the race, three days apart)
            val races = all.filter { it.read.series == "f1" && it.read.session == "Race" && it.read.day.length == 10 }
            val named = all.map { r ->
                val x = r.read
                if (x.series != "f1" || x.day.length != 10 || races.any { it.read.name == x.name }) return@map r
                val near = races.filter { it.read.name.substringBefore(' ') == x.name.substringBefore(' ') }
                    .firstOrNull { kotlin.math.abs(ReplayNames.dayNumber(it.read.day) - ReplayNames.dayNumber(x.day)) <= 5 }
                if (near == null) r else r.copy(read = x.copy(name = near.read.name, tab = near.read.tab))
            }
            val one = named.groupBy { it.key }.values.map { same ->
                val first = same.first()
                val day = same.map { it.read.day }.filter { it.isNotEmpty() }.maxByOrNull { it.length } ?: ""
                first.copy(read = first.read.copy(day = day), picture = same.firstNotNullOfOrNull { it.picture }, sources = same.flatMap { it.sources }.distinct())
            }
            // (Formula 1 by weekend, the newest first, and in each the race, then what led up to it; the rest by day)
            fun of(r: Replay) = r.read.name + r.read.day.take(4)
            val weekend = one.filter { it.read.series == "f1" }.groupBy(::of).mapValues { (_, l) -> l.maxOf { it.read.day } }
            return one.sortedWith(
                compareByDescending<Replay> { if (it.read.series == "f1") weekend[of(it)] ?: "" else it.read.day }
                    .thenBy { it.read.name }
                    .thenBy { ReplayNames.order(it.read.session) }
                    .thenByDescending { it.read.day },
            )
        }
    }
}

/** What the replay addons' long titles say: the series, the race, the session and the day */
object ReplayNames {
    val SERIES = linkedMapOf(
        "f1" to "Formula 1", "indycar" to "IndyCar", "nascar" to "NASCAR", "motogp" to "MotoGP", "f2" to "Formula 2", "f3" to "Formula 3",
        "f1academy" to "F1 Academy", "formulae" to "Formula E", "wrc" to "World Rally", "wsbk" to "Superbikes", "dtm" to "DTM",
    )

    /** The page for every series without one of its own */
    const val MORE = "more"
    private val PAGES = setOf("f1", "indycar", "nascar", "motogp")

    data class Read(
        val series: String,
        /** The race: "Italian Grand Prix", "YellaWood 500" */
        val name: String,
        /** "Race", "Qualifying"…; null when the replay is the race and says no more */
        val session: String?,
        /** 2026-09-06; only the year when that's all there is; empty when unknown */
        val day: String,
        /** What it's filed under, as an episode under its season: the weekend for Formula 1, else the month */
        val tab: String,
    ) {
        /** The page it's on: f1, indycar, nascar, motogp or more */
        val page: String get() = if (series in PAGES) series else MORE
        /** What its card says */
        val title: String get() = when {
            session == null -> name
            series == "f1" -> session
            else -> "$name · $session"
        }
        val key: String get() = listOf(series, name, session ?: "", day.take(4)).joinToString("|").lowercase()
    }

    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val M = MONTHS.joinToString("|")
    private val DATE = Regex("($M) (\\d{1,2})(?:\\s*-\\s*(?:($M) )?(\\d{1,2}))?,? (20\\d\\d)")
    private val SHORT = Regex("([A-Z][a-z]{2}) (\\d{1,2}), (20\\d\\d)")

    fun dayNumber(day: String): Int {
        val (y, m, d) = day.split('-').map { it.toInt() }
        return y * 372 + m * 31 + d
    }

    /** The start of the day, UTC */
    fun millis(day: String): Long {
        val (y0, m, d) = day.split('-').map { it.toLong() }
        val y = if (m <= 2) y0 - 1 else y0
        val era = y / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        return (era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468) * 86_400_000L
    }

    /** "6 September 2026", or just the year when that's all that's known */
    fun dayText(day: String): String = if (day.length != 10) day else day.split('-').let { (y, m, d) -> "${d.toInt()} ${MONTHS[m.toInt() - 1]} $y" }

    private fun iso(y: String, month: Int, d: String) = "$y-${month.toString().padStart(2, '0')}-${d.padStart(2, '0')}"

    /** The (last) day in a title, or one written as "Dec 30, 2026" or "2026-12-30…" */
    fun day(text: String?): String? {
        text ?: return null
        DATE.find(text)?.let { x ->
            val (from, d1, to, d2, y) = x.destructured
            return iso(y, MONTHS.indexOf(to.ifEmpty { from }) + 1, d2.ifEmpty { d1 })
        }
        SHORT.find(text)?.let { x ->
            val i = MONTHS.indexOfFirst { it.startsWith(x.groupValues[1]) }
            if (i >= 0) return iso(x.groupValues[3], i + 1, x.groupValues[2])
        }
        return Regex("^20\\d\\d-\\d\\d-\\d\\d").find(text)?.value
    }

    private fun series(t: String): String? = when {
        Regex("F1 Academy", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "f1academy"
        Regex("Formula E\\b|E-?Prix", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "formulae"
        Regex("^NASCAR", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "nascar"
        Regex("^Indy ?Car", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "indycar"
        Regex("MotoGP", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "motogp"
        Regex("^WRC", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "wrc"
        Regex("\\bWSBK\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "wsbk"
        Regex("^DTM").containsMatchIn(t) -> "dtm"
        Regex("^Formula 2\\b").containsMatchIn(t) -> "f2"
        Regex("^Formula 3\\b").containsMatchIn(t) -> "f3"
        Regex("\\bF1\\b|Formula 1").containsMatchIn(t) -> "f1"
        else -> null
    }

    /** "3rd Practice", "Practice 3", "Free Practice Three" and "FP3" are the same thing; so are "RACE" and "Race" */
    fun session(text: String): String {
        val t = text.trim().trim('-', ' ')
        val low = t.lowercase()
        val number = Regex("(\\d)").find(low)?.value ?: listOf("one", "two", "three").indexOfFirst { Regex("\\b$it\\b").containsMatchIn(low) }.takeIf { it >= 0 }?.let { "${it + 1}" }
        return when {
            low == "race" -> "Race"
            low == "sprint" -> "Sprint"
            low.startsWith("sprint quali") || low.startsWith("sprint shootout") -> "Sprint Qualifying"
            low == "qualifying" -> "Qualifying"
            "practice" in low -> if (number != null) "Practice $number" else "Practice"
            Regex("pre[- ]race").containsMatchIn(low) -> "Pre-Race Show"
            low == "f1 show" -> "The F1 Show"
            else -> t
        }
    }

    private val ORDER = listOf("Race", "Sprint", "Qualifying", "Sprint Qualifying", "Practice 3", "Practice 2", "Practice 1", "Practice", "Pre-Race Show")
    fun order(session: String?): Int = if (session == null) 0 else ORDER.indexOf(session).let { if (it < 0) ORDER.size else it }

    private fun tab(series: String, name: String, day: String): String = when {
        series == "f1" -> name.removeSuffix(" Grand Prix")
        day.length == 10 -> MONTHS[day.substring(5, 7).toInt() - 1]
        else -> day.ifEmpty { "Earlier" }
    }

    /** One of Nuvio Live Sports' titles; [released] is the day it gives when the title has none */
    fun read(title: String, released: String?): Read? {
        val t = title.replace("⏪", "").replace(Regex("\\s+"), " ").trim()
        // (a documentary, not a race)
        if (t.contains("Drive To Survive", true)) return null
        val series = series(t) ?: return null
        val dated = day(t)
        // the words before "Full Race Replay"
        var core = t.replace(Regex("\\s*-?\\s*Full (?:Race |Show )?Replay.*$", RegexOption.IGNORE_CASE), "").replace(DATE, "").trim(' ', '-')
        // (a title about another year than the day the site put it up: only its year is known)
        val said = Regex("\\b(20\\d\\d)\\b").find(core)?.value
        val given = day(released)
        val day = dated ?: if (said != null && given != null && !given.startsWith(said)) said else given ?: said ?: ""
        if (series == "f1") {
            val parts = core.split(" - ").map { it.trim() }.filter { it.isNotEmpty() && !Regex("^(F1 20\\d\\d|Formula 1|Sky Sports F1)$").matches(it) }
            val main = parts.firstOrNull { Regex("Grand Prix|\\bTest\\b|Shakedown|Review").containsMatchIn(it) } ?: parts.firstOrNull() ?: return null
            // ("Barcelona Shakedown Day 4": the day is the part of it)
            val dayOf = Regex("\\s+(Day \\d)$").find(main)
            val name = main.replace(Regex("\\s+Day \\d$"), "").replace(Regex("^F1 (20\\d\\d )?"), "").trim()
            val sess = dayOf?.groupValues?.get(1) ?: parts.firstOrNull { it != main }?.let(::session)
            return Read(series, name, sess, day, tab(series, name, day))
        }
        if (series == "motogp") {
            val parts = core.split(" - ").map { it.replace(Regex("\\s*\\b20\\d\\d\\b"), "").trim() }.filter { it.isNotEmpty() && it != "MotoGP" }
            val main = parts.lastOrNull { Regex("Grand Prix|\\bGP\\b").containsMatchIn(it) } ?: parts.lastOrNull() ?: return null
            val sess = parts.firstOrNull { it != main && !it.endsWith("GP") }?.let(::session)
            val name = main.replace(Regex("^Grand Prix of (?:the )?(.+)$"), "$1 Grand Prix").replace(Regex("\\bGP$"), "Grand Prix")
            return Read(series, name, sess, day, tab(series, name, day))
        }
        core = core.replace(Regex("\\s*-?\\s*Formula E$"), "")
            .replace(Regex("^(?:20\\d\\d )?(?:NASCAR|Indy ?Car|WRC|WSBK|DTM|Formula [23]|F1 Academy)\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\b20\\d\\d\\b"), "").trim(' ', '-')
        val name = core.ifEmpty { return null }
        return Read(series, name, null, day, tab(series, name, day))
    }

    /** An event of SeriousSportSync's: its name, the kind of session its list is for, and its day */
    fun event(series: String, name: String, kind: String, released: String?): Read? {
        val day = day(released) ?: return null
        val said = Regex("(Sprint Qualifying|Sprint Shootout|Qualifying|Sprint|(?:Free )?Practice(?: \\d)?|Race)\\s*$", RegexOption.IGNORE_CASE).find(name)?.value
        var main = name.replace(Regex("\\b20\\d\\d\\b"), "").replace(Regex("\\s+"), " ").trim()
        Regex("^(.*?Grand Prix(?: of [A-Z][\\w ]*?)?)(?=\\s*(?:-|Sprint|Qualifying|Free|Practice|Race|$))", RegexOption.IGNORE_CASE).find(main)?.let { main = it.value }
        main = main.replace(Regex("^(?:Formula 1|F1|MotoGP)\\s+", RegexOption.IGNORE_CASE), "").trim(' ', '-')
        if (main.isEmpty()) return null
        return Read(series, main, session(said ?: kind), day, tab(series, main, day))
    }
}
