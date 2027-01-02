package lumos.engine

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

class EngineTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun mock(routes: Map<String, String>) = HttpClient(MockEngine { req ->
        val body = routes[req.url.toString()]
        if (body == null) respond("{}", HttpStatusCode.NotFound, jsonHeaders) else respond(body, HttpStatusCode.OK, jsonHeaders)
    })

    private val manifest = """
        {"id":"x","name":"Torz","types":["movie","series"],"idPrefixes":["tt"],
         "resources":["stream",{"name":"catalog","types":["movie"]}],
         "catalogs":[{"type":"movie","id":"top","name":"Top"},{"type":"movie","id":"s","name":"Search","extra":[{"name":"search","isRequired":true}]}]}
    """

    @Test fun readsManifestAndAnswers() = runTest {
        val a = Addon("stremio://addon.test/abc/manifest.json", mock(mapOf("https://addon.test/abc/manifest.json" to manifest)))
        val m = a.manifest()
        assertEquals("Torz", m.name)
        assertTrue(m.answers("stream", "series", "tt0944947:1:1"))
        assertTrue(!m.answers("stream", "movie", "kitsu:1"))
        assertEquals(listOf("search"), m.catalogs[1].requiredExtras)
    }

    @Test fun readsStreams() = runBlocking {
        val http = mock(mapOf(
            "https://addon.test/manifest.json" to manifest,
            "https://addon.test/stream/series/tt0944947:1:1.json" to """
                {"streams":[
                  {"name":"TB 2160p","title":"Game.of.Thrones.S01E01.2160p","url":"https://cdn/x.mkv","behaviorHints":{"filename":"x.mkv","videoSize":12345,"proxyHeaders":{"request":{"Referer":"r"}}}},
                  {"name":"P2P","infoHash":"ABCDEF","fileIdx":3},
                  {"name":"nothing playable"}
                ]}""",
        ))
        val a = Addon("https://addon.test/manifest.json", http)
        val s = a.streams("series", "tt0944947:1:1")
        assertEquals(2, s.size)
        assertEquals(12345L, s[0].size)
        assertEquals("r", s[0].headers["Referer"])
        assertEquals("abcdef", s[1].infoHash)
    }

    /** The title's page asks for the subtitles, and Play uses what it got: one asking between them. A miss isn't kept */
    @Test fun subtitlesFetchedOnceForThePageAndPlay() = runBlocking {
        var asked = 0
        var up = false
        val http = HttpClient(MockEngine { req ->
            val url = req.url.toString()
            when {
                url.endsWith("manifest.json") -> respond("""{"id":"s","name":"Subs","types":["movie"],"idPrefixes":["tt"],"resources":["subtitles"]}""", HttpStatusCode.OK, jsonHeaders)
                url.contains("/subtitles/") -> { asked++; if (up) respond("""{"subtitles":[{"id":"1","url":"https://subs/1.srt","lang":"eng"}]}""", HttpStatusCode.OK, jsonHeaders) else respond("{}", HttpStatusCode.InternalServerError, jsonHeaders) }
                else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val lumos = Lumos("https://sync.test").apply { clock = { 1_000L }; engine = Engine(listOf("https://subs.test/manifest.json"), null, http) }
        assertEquals("[]", lumos.phone.subtitles("movie", "tt1", "eng"))
        up = true
        val before = asked
        lumos.phone.subtitlesAhead("movie", "tt1")
        assertTrue(lumos.phone.subtitles("movie", "tt1", "eng").contains("https://subs/1.srt"))
        assertTrue(lumos.phone.subtitles("movie", "tt1", "eng").contains("\"start\":true"))
        assertEquals(1, asked - before)
    }

    /** Finished shows with something new come back to Continue Watching; ones left half-way, taken out or long over don't */
    @Test fun finishedShowsComeBackWithANewSeason() = runBlocking {
        fun day(d: String) = Dates.millis(d)!!
        assertEquals(1_796_860_800_000L, day("2026-12-10"))
        assertEquals(951_782_400_000L, day("2000-02-29"))
        assertEquals(1_796_860_800_000L + 21 * 3_600_000L + 30 * 60_000L, day("2026-12-10T21:30:00.000Z"))
        assertEquals(null, Dates.millis("soon"))
        fun show(id: String, vararg eps: Triple<Int, Int, String>) = """{"meta":{"id":"$id","type":"series","name":"$id","videos":[""" +
            eps.joinToString(",") { (s, e, d) -> """{"id":"$id:$s:$e","title":"E","season":$s,"episode":$e,"released":"${d}T00:00:00.000Z"}""" } + "]}}"
        val shows = mapOf(
            // a new season since; one not out yet; a season that was already out when they stopped; one from years ago
            "tt1" to show("tt1", Triple(1, 1, "2026-01-01"), Triple(1, 2, "2026-01-08"), Triple(2, 1, "2026-12-10")),
            "tt2" to show("tt2", Triple(1, 1, "2026-01-01"), Triple(2, 1, "2027-02-10")),
            "tt3" to show("tt3", Triple(1, 1, "2026-01-01"), Triple(1, 2, "2026-01-08"), Triple(2, 1, "2026-12-10")),
            "tt4" to show("tt4", Triple(1, 1, "2020-01-01"), Triple(2, 1, "2022-01-10")),
            "tt5" to show("tt5", Triple(1, 1, "2026-01-01"), Triple(2, 1, "2026-12-10")),
            // marked watched as a whole: a new season since; nothing since; (tt8 is a film)
            "tt6" to show("tt6", Triple(1, 1, "2026-01-01"), Triple(1, 2, "2026-01-08"), Triple(2, 1, "2026-12-20"), Triple(2, 2, "2026-12-27")),
            "tt7" to show("tt7", Triple(1, 1, "2026-01-01"), Triple(1, 2, "2026-01-08")),
        )
        var asked = 0
        val http = HttpClient(MockEngine { req ->
            val url = req.url.toString()
            val id = Regex("/meta/series/(tt\\d)").find(url)?.groupValues?.get(1)
            when {
                url.endsWith("manifest.json") -> respond("""{"id":"m","name":"Meta","types":["series"],"idPrefixes":["tt"],"resources":["meta"],
                    "catalogs":[{"type":"series","id":"last-videos","extra":[{"name":"lastVideosIds","isRequired":true}]}]}""", HttpStatusCode.OK, jsonHeaders)
                url.contains("lastVideosIds") -> respond("""{"metasDetailed":[null,{"id":"tt6","videos":[{"released":"2026-12-20T00:00:00.000Z"},{"released":"2026-12-27T00:00:00.000Z"}]},
                    {"id":"tt7","videos":[{"released":"2026-01-08T00:00:00.000Z"}]}]}""", HttpStatusCode.OK, jsonHeaders)
                id != null -> { asked++; respond(shows.getValue(id), HttpStatusCode.OK, jsonHeaders) }
                else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        val now = day("2027-01-01")
        val lumos = Lumos("https://sync.test").apply { clock = { now }; engine = Engine(listOf("https://meta.test/manifest.json"), null, http) }
        val then = day("2026-03-01")
        lumos.setWatchedAll(listOf("tt1:1:1", "tt1:1:2", "tt2:1:1", "tt3:1:1"), true, then)
        lumos.setWatchedAll(listOf("tt4:1:1"), true, day("2020-02-01"))
        // (its new season came back once already, and was taken out)
        lumos.setWatchedAll(listOf("tt5:1:1"), true, then)
        lumos.setUpNext("tt5", "tt5:2:1", "tt5", null, day("2026-12-11"))
        lumos.forget("tt5", day("2026-12-12"))
        for (id in listOf("tt6", "tt7", "tt8")) lumos.setWatched(id, true, then)
        assertTrue(lumos.continueWatching().isEmpty())
        assertTrue(lumos.phone.backWithNewEpisodes(now))
        assertEquals(setOf("tt1" to "tt1:2:1", "tt6" to "tt6:2:1"), lumos.continueWatching().map { it.id to it.video }.toSet())
        // (not asked again the same day)
        val before = asked
        assertEquals(false, lumos.phone.backWithNewEpisodes(now + 3_600_000))
        assertEquals(before, asked)
    }

    /** A show with an episode just out comes to the front of Continue Watching, on the episode they're up to, and not before it's out */
    @Test fun aNewEpisodeBringsItsShowToTheFront() = runBlocking {
        fun day(d: String) = Dates.millis(d)!!
        var now = day("2027-01-03")
        var asked = 0
        var up = true
        val http = HttpClient(MockEngine { req ->
            val url = req.url.toString()
            when {
                url.endsWith("manifest.json") -> respond("""{"id":"m","name":"Meta","types":["series"],"idPrefixes":["tt"],"resources":["meta"],
                    "catalogs":[{"type":"series","id":"last-videos","extra":[{"name":"lastVideosIds","isRequired":true}]}]}""", HttpStatusCode.OK, jsonHeaders)
                url.contains("lastVideosIds") && up -> { asked++; respond("""{"metasDetailed":[{"id":"tt1","videos":[{"released":"2026-12-26T04:00:00.000Z"},{"released":"2027-01-04T04:00:00.000Z"}]},
                    {"id":"tt2","videos":[{"released":"2025-05-01T00:00:00.000Z"}]}]}""", HttpStatusCode.OK, jsonHeaders) }
                else -> respond("{}", HttpStatusCode.NotFound, jsonHeaders)
            }
        })
        fun make() = Lumos("https://sync.test").apply { clock = { now }; engine = Engine(listOf("https://meta.test/manifest.json"), null, http) }
        val lumos = make()
        // (two episodes behind on tt1, which was watched longest ago)
        lumos.saveProgress("tt1", "series", "tt1:1:1", "Behind", null, 600.0, 3000.0, day("2026-12-27"))
        lumos.setUpNext("tt2", "tt2:1:2", "Old", null, day("2027-01-01"))
        lumos.saveProgress("tt3", "movie", "tt3", "Film", null, 600.0, 3000.0, day("2027-01-02"))
        fun row(l: Lumos = lumos) = l.continueWatching().map { it.id }
        assertEquals(listOf("tt3", "tt2", "tt1"), row())
        up = false
        assertEquals(false, lumos.lookForEpisodesOut(now))
        // (not out until tomorrow: nothing moves, and the answer that didn't come is asked for again)
        up = true
        assertEquals(false, lumos.lookForEpisodesOut(now))
        assertEquals(1, asked)
        assertEquals(listOf("tt3", "tt2", "tt1"), row())
        // the day it's out: first, with nothing asked again, still on their own episode; the same after a restart
        now = day("2027-01-04") + 5 * 3_600_000
        assertEquals(listOf("tt1", "tt3", "tt2"), row())
        assertEquals("tt1:1:1", lumos.continueWatching().first().video)
        assertEquals(1, asked)
        assertEquals(listOf("tt1", "tt3", "tt2"), row(make().apply { restore(lumos.state()) }))
        // something watched since goes ahead of it
        now += 3_600_000
        lumos.saveProgress("tt3", "movie", "tt3", "Film", null, 900.0, 3000.0, now)
        assertEquals(listOf("tt3", "tt1", "tt2"), row())
        // found out while the app's open: it says so
        val late = make().apply { restore(lumos.state().replace(Regex(""""episodesOut":\{[^}]*\}"""), """"episodesOut":{}""")) }
        assertEquals(listOf("tt3", "tt2", "tt1"), row(late))
        assertTrue(late.lookForEpisodesOut(now))
        assertEquals(listOf("tt3", "tt1", "tt2"), row(late))
        // taken out by hand: stays out
        lumos.forget("tt1", now)
        assertEquals(listOf("tt3", "tt2"), row())
    }

    @Test fun picksTheEpisodeFile() {
        val files = listOf(
            TorBox.File(1, "Show.S01E01.1080p.mkv", 2_000, null),
            TorBox.File(2, "Show.S01E02.1080p.mkv", 1_900, null),
            TorBox.File(3, "Show.S01E10.1080p.mkv", 2_100, null),
            TorBox.File(4, "sample.mkv", 50, null),
            TorBox.File(5, "readme.txt", 1, null),
        )
        assertEquals(2, TorBox.pickFile(files, null, 1, 2)?.id)
        assertEquals(1, TorBox.pickFile(files, null, 1, 1)?.id)
        assertEquals(3, TorBox.pickFile(files, null, null, null)?.id)
        // (the addon's file number doesn't win over the episode's own tag: TorBox numbers files its own way)
        assertEquals(2, TorBox.pickFile(files, 1, 1, 2)?.id)
        // an episode that isn't in the pack: nothing, rather than another episode
        assertEquals(null, TorBox.pickFile(files, null, 1, 5))
        // the addon's file name, exactly
        assertEquals(3, TorBox.pickFile(files, null, 1, 2, "Show.S01E10.1080p.mkv")?.id)
        // anime: no season, the episode by number
        val anime = listOf(TorBox.File(1, "[Sub] Death Note - 04 [1080p].mkv", 900, null), TorBox.File(2, "[Sub] Death Note - 05 [1080p].mkv", 900, null),
            TorBox.File(3, "[Sub] Death Note - 15 [1080p].mkv", 900, null))
        assertEquals(2, TorBox.pickFile(anime, null, null, 5)?.id)
        // a film: the largest video
        assertEquals(3, TorBox.pickFile(files, null, null, null)?.id)
    }

    /** Real network: Cinemeta's Home rows and a title, timed. Run with -Dlive=true */
    @Test fun liveCinemeta() {
        if (System.getProperty("live") != "true") return
        runBlocking {
            val e = Engine(listOf("https://v3-cinemeta.strem.io/manifest.json"))
            lateinit var rows: List<Pair<Addon, Catalog>>
            val t = measureTime { rows = e.homeCatalogs() }
            println("Cinemeta Home: ${rows.size} catalogs in $t")
            assertTrue(rows.isNotEmpty())
            val meta = e.meta("series", "tt0944947")
            assertNotNull(meta)
            println("Game of Thrones: ${meta.videos.size} episodes")
        }
    }
}
