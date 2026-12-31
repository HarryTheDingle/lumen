package lumos.engine

import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplaysTest {
    private fun read(t: String, d: String? = null) = ReplayNames.read(t, d)!!

    @Test fun names() {
        read("⏪ NASCAR YellaWood 500 - Full Race Replay - October 25, 2026").let {
            assertEquals(listOf("nascar", "YellaWood 500", "2026-10-25", "October"), listOf(it.series, it.name, it.day, it.tab)); assertNull(it.session)
        }
        read("⏪ RACE - F1 2026 - Italian Grand Prix - Full Race Replay - September 6, 2026 - Formula 1").let {
            assertEquals(listOf("f1", "Italian Grand Prix", "Race", "2026-09-06", "Italian"), listOf(it.series, it.name, it.session, it.day, it.tab))
        }
        assertEquals("Practice 3", read("Practice 3 - F1 2026 - Monaco Grand Prix - Full Race Replay - June 6, 2026 - Formula 1").session)
        assertEquals("Practice 3", read("3rd Practice - F1 2026 - Japanese Grand Prix Full Race Replay March 28, 2026 Formula 1").session)
        read("F1 Bahrain Pre-Season 2nd Test - Day 3 - F1 2026 - Full Race Replay February 20, 2026").let { assertEquals("Bahrain Pre-Season 2nd Test" to "Day 3", it.name to it.session) }
        read("Barcelona Shakedown Day 4 - F1 2026 - Full Show Replay January 29, 2026 Formula 1").let { assertEquals("Barcelona Shakedown" to "Day 4", it.name to it.session) }
        read("MotoGP - ItalyGP - Grand Prix of Italy 2026 - Full Race Replay", "2026-05-31").let { assertEquals("Italy Grand Prix" to null, it.name to it.session) }
        read("RACE - MotoGP - Grand Prix of Brazil March 22, 2026 Full Race Replay").let { assertEquals("Brazil Grand Prix" to "Race", it.name to it.session) }
        assertEquals("Thai Grand Prix · Sprint", read("MotoGP - Sprint - Thai GP - February 28, 2026 Full Race Replay").title)
        assertEquals("2026-08-02", read("WRC Rally Finland - Full Race Replay - July 30 - August 2, 2026 - World Rally Championship").day)
        assertEquals("2026-08-30", read("Indycar Snap-on Milwaukee Mile 250 - Full Race Replay - August 29-30, 2026").day)
        read("2021 WSBK Donington Park UK Full Race Replay", "2026-12-30").let { assertEquals("Donington Park UK" to "2021", it.name to it.day) }
        assertEquals("Monaco ePrix", read("Monaco ePrix - Formula E Full Race Replay - May 17, 2026").name)
        assertEquals("f1academy", read("F1 Academy Dutch Grand Prix - Full Race Replay 2026 - Formula 4", "2026-08-23").series)
        assertNull(ReplayNames.read("Formula 1 - Drive To Survive - Season 8 Watch Online 2026", "2026-12-30"))
    }

    @Test fun days() {
        assertEquals(1788652800000L, ReplayNames.millis("2026-09-06"))
        assertEquals(0L, ReplayNames.millis("1970-01-01"))
        assertEquals("6 September 2026", ReplayNames.dayText("2026-09-06"))
        assertEquals("https://x.com/a b.jpg", Replays.photo("http://h:7000/img?url=https%3A%2F%2Fx.com%2Fa%20b.jpg&text=MOTORSPORT&color=1"))
    }

    /** Nothing's shown until it's had an answer with a video; places and answers are still there next time */
    @Test fun onlyShownOnceItPlays() = runBlocking {
        var now = ReplayNames.millis("2026-10-26")
        val asks = mutableListOf<String>()
        val lumos = Lumos("https://sync.test").apply { clock = { now } }
        lumos.engine = Engine(listOf("http://home.test/manifest.json"), null, io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { req ->
            val path = req.url.encodedPath
            fun m(id: String, n: String) = """{"id":"$id","type":"tv","name":"$n"}"""
            respond(when {
                path.endsWith("manifest.json") -> """{"id":"community.nuvio.live-sports","name":"Nuvio Live Sports","version":"1","types":["tv"],"resources":["catalog","stream"],"catalogs":[{"type":"tv","id":"nuvio_sports_replays_motorsport","name":"r","extra":[{"name":"skip","isRequired":true}]}]}"""
                "/catalog/" in path && "skip=0" in path -> """{"metas":[${m("a", "NASCAR One 500 - Full Race Replay - October 25, 2026")},${m("b", "NASCAR Two 400 - Full Race Replay - October 1, 2026")}]}"""
                "/catalog/" in path -> """{"metas":[]}"""
                else -> { asks += path; if (path.endsWith("/a.json")) """{"streams":[{"name":"Web Stream","externalUrl":"https://x"},{"name":"Direct","title":"1080p","url":"https://v.test/1"}]}""" else """{"streams":[{"name":"Web Stream","externalUrl":"https://x"}]}""" }
            }, headers = io.ktor.http.headersOf("Content-Type", "application/json"))
        }))
        val r = lumos.replays
        assertEquals("[]", r.motor())
        assertTrue(r.any())
        val first = r.next("nascar")!!; assertTrue(r.check(first))
        val second = r.next("nascar")!!; assertTrue(!r.check(second))
        assertNull(r.next("nascar"))
        assertTrue("One 500" in r.list() && "Two 400" !in r.list())
        val before = asks.size
        assertTrue("https://v.test/1" in r.sources(first)); assertEquals(before, asks.size)
        r.place(first, 600.0, 6000.0)
        val again = Lumos("https://sync.test").apply { clock = { now }; engine = lumos.engine }.replays
        again.restore(r.saved())
        assertEquals(r.list(), again.list()); assertEquals(600.0, again.startOf(first))
        now += 25 * 3_600_000L; assertEquals(second, again.next("nascar"))
        // (its addon taken out: its races go too)
        assertEquals("[]", Lumos("https://sync.test").replays.also { it.restore(r.saved()) }.list())
    }

    @Test fun sportSync() {
        ReplayNames.event("f1", "Abu Dhabi Grand Prix Qualifying", "qualifying", "2026-12-05")!!.let { assertEquals("Abu Dhabi Grand Prix" to "Qualifying", it.name to it.session) }
        assertEquals("Race", ReplayNames.event("f1", "Abu Dhabi Grand Prix", "race", "2026-12-06")!!.session)
    }

    /** Every title the addon had on 31 December 2026 */
    @Test fun theWholeList() {
        val all = javaClass.getResource("/motor-replays.txt")!!.readText().trim().lines().map { it.split('\t') }
        val read = all.mapNotNull { (n, d) -> ReplayNames.read(n, d) }
        assertEquals(all.size - 1, read.size)
        read.forEach { r ->
            assertTrue(Regex("Replay|Full |20\\d\\d|Formula 1$| - ").containsMatchIn(r.name).not() || r.name.contains("Season Review"), "left over in: $r")
            assertTrue(r.day.length == 10 || r.day.length == 4, "no day: $r")
        }
        val merged = Replays.merge(read.mapIndexed { i, r -> Replays.Replay(r, null, listOf(Replays.Source("a", "tv", "$i"))) })
        val f1 = merged.filter { it.read.series == "f1" }
        println(merged.groupBy { it.read.series }.mapValues { it.value.size })
        println(f1.map { it.read.tab }.distinct())
        println(merged.filter { it.read.series == "nascar" }.take(4).map { it.read.title } + merged.filter { it.read.series in setOf("motogp", "indycar", "wrc") }.map { it.read.title })
        assertEquals("Race", f1.first().read.session)
        assertEquals("Abu Dhabi", f1.first().read.tab)
        // (the weekends are whole: none comes up twice in the row)
        val tabs = f1.map { it.read.tab }; assertEquals(tabs.distinct().size, tabs.zipWithNext().count { (a, b) -> a != b } + 1)
        assertEquals(merged.size, merged.map { it.key }.distinct().size)
    }

    @Test fun onlyWhatPlays() {
        fun s(name: String, url: String?, ext: String? = null) = Stream("x", name, null, url = url, externalUrl = ext)
        assertTrue(!Replays.plays(s("🧿 Support Us", null, "https://x")))
        assertTrue(!Replays.plays(s("🌐 Web Stream", null, "https://x")))
        assertTrue(!Replays.plays(s("📥 Warm to TorBox", "https://x/warm/torbox/1")))
        val list = listOf(s("Direct 📺 Auto HLS", "https://x/a.m3u8"), s("Direct 720p", "https://x/b"), s("Direct 1080p", "https://x/c"))
        assertEquals(listOf("https://x/c", "https://x/b", "https://x/a.m3u8"), Replays.best(list).map { it.url })
    }
}
