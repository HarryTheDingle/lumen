package lumos.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PickTest {
    private fun s(
        source: String,
        name: String,
        title: String? = null,
        url: String? = "https://x/$source/$name",
        group: String? = null,
        cached: Boolean? = null,
        hash: String? = null,
        size: Long? = null,
    ) = Stream(
        source = source,
        name = name,
        title = title,
        url = url,
        infoHash = hash,
        cached = cached,
        bingeGroup = group,
        size = size,
    )

    private fun lumosWith(
        streams: List<Stream>,
        videoId: String = "tt1160419",
        type: String = "movie",
        settled: Boolean = true,
        speed: Double = 0.0,
        netCap: Int = 0,
        meta: Meta? = null,
        configure: Lumos.() -> Unit = {},
    ): Pair<Lumos, List<Pair<Stream, Described>>> {
        val lumos = Lumos("https://sync.test").apply(configure)
        lumos.phone.seedStreams(videoId, streams, type = type, settled = settled, speed = speed, netCap = netCap, meta = meta)
        return lumos to lumos.phone.described()
    }

    private val baseStreams = listOf(
        s("Torz", "4K HDR", title = "Dune.2160p.HDR.BluRay", group = "torz|4k"),
        s("Torz", "1080p", title = "Dune.1080p.WEB-DL", group = "torz|1080"),
        s("Comet", "1080p WEB", title = "Dune.1080p.WEB-DL"),
        s("P2P", "2160p", title = "Dune.2160p.Remux", url = null, hash = "abc"),
    )

    @Test fun dolbyVisionOnlyIsAvoidedWhenAsked() {
        val streams = listOf(
            s("Torz", "4K DV", title = "Show.2160p.WEB-DL.DV"),
            s("Torz", "1080p", title = "Show.1080p.WEB-DL"),
            s("Torz", "4K DV HDR", title = "Show.720p.WEB-DL.DV.HDR"),
        )
        val (plain, all) = lumosWith(streams)
        assertEquals("Show.2160p.WEB-DL.DV", all[plain.phone.pick(all)!!.index].first.title)

        val (lumos, list) = lumosWith(streams) { avoidDolbyVisionOnly = true }
        assertEquals("Show.1080p.WEB-DL", list[lumos.phone.pick(list)!!.index].first.title)
        assertEquals("Show.2160p.WEB-DL.DV", list.last().first.title)

        // Still played when it's all there is
        val (only, one) = lumosWith(streams.take(1)) { avoidDolbyVisionOnly = true }
        assertNotNull(only.phone.pick(one))
    }

    @Test fun listAndPickShareUnifiedRanking() {
        val (lumos, list) = lumosWith(baseStreams)
        val pick = lumos.phone.pick(list)
        assertNotNull(pick)
        // Ready streams rank above unready torrents in both list order and pick
        assertEquals(0, pick.index)
        assertEquals(2160, list[pick.index].second.res)
        assertEquals("Torz", list[pick.index].first.source)
        assertNull(list.last().first.url)
    }

    @Test fun dvBeatsHdrAndRemuxBeatsBluRay() {
        val streams = listOf(
            s("Torz", "4K HDR BluRay", title = "Movie.2160p.HDR.BluRay"),
            s("Torz", "4K DV BluRay", title = "Movie.2160p.DV.BluRay"),
            s("Torz", "4K DV Remux", title = "Movie.2160p.DV.Remux"),
        )
        val (lumos, list) = lumosWith(streams)
        assertEquals(listOf("4K DV Remux", "4K DV BluRay", "4K HDR BluRay"), list.map { it.first.name })
        val pick = lumos.phone.pick(list)!!
        assertEquals("4K DV Remux", list[pick.index].first.name)
    }

    @Test fun qualityCapAndNetworkCap() {
        val (lumos, list) = lumosWith(baseStreams) { qualityCap = 1080 }
        val pick = lumos.phone.pick(list)!!
        assertEquals(1080, list[pick.index].second.res)
        assertEquals(Triple(2160, 1080, "cap"), pick.lowered)

        val (lumosNet, listNet) = lumosWith(baseStreams, netCap = 1080)
        val netPick = lumosNet.phone.pick(listNet)!!
        assertEquals(1080, listNet[netPick.index].second.res)
        assertEquals(Triple(2160, 1080, "cap"), netPick.lowered)
    }

    @Test fun speedMatchingLowersToFittingStream() {
        // 4K guesses 20 Mbps, 1080p guesses 8 Mbps; at 15 Mbps * 0.75 = 11.25 Mbps, 1080p fits
        val (lumos, list) = lumosWith(baseStreams, speed = 15.0)
        val pick = lumos.phone.pick(list)!!
        assertEquals(1080, list[pick.index].second.res)
        assertEquals(Triple(2160, 1080, "speed"), pick.lowered)
    }

    @Test fun fourKNeedsRoomForItsPeaks() {
        // 4K guesses 20 Mbps: with a fifth more for its busy scenes (24) it doesn't fit 30 * 0.75 = 22.5, but fits 35 * 0.75
        val (tight, tightList) = lumosWith(baseStreams, speed = 30.0)
        assertEquals(1080, tightList[tight.phone.pick(tightList)!!.index].second.res)
        val (room, roomList) = lumosWith(baseStreams, speed = 35.0)
        assertEquals(2160, roomList[room.phone.pick(roomList)!!.index].second.res)
    }

    @Test fun preferImaxWinsAtSameResolution() {
        val streams = listOf(
            s("Torz", "4K DV Remux", title = "Dune.2160p.DV.Remux"),
            s("Torz", "4K IMAX WEB", title = "Dune.2160p.IMAX.WEB-DL"),
        )
        val (lumosOff, listOff) = lumosWith(streams) { preferImax = false }
        assertEquals("4K DV Remux", listOff[lumosOff.phone.pick(listOff)!!.index].first.name)

        val (lumosOn, listOn) = lumosWith(streams) { preferImax = true }
        // Both list order and pick honor preferImax
        assertEquals("4K IMAX WEB", listOn.first().first.name)
        assertEquals("4K IMAX WEB", listOn[lumosOn.phone.pick(listOn)!!.index].first.name)
    }

    @Test fun preferredAddon() {
        val streams = listOf(
            s("Torz", "4K BluRay", title = "Movie.2160p.BluRay"),
            s("Comet", "1080p WEB", title = "Movie.1080p.WEB-DL"),
        )
        val (lumos, list) = lumosWith(streams) { preferredAddon = "comet" }
        val pick = lumos.phone.pick(list)!!
        assertEquals("Comet", list[pick.index].first.source)
    }

    @Test fun oldMemoryBelow4KGivesWayWhenTheLineEasilyPlays4K() {
        val (fast, list) = lumosWith(baseStreams, speed = 84.0) { rememberChoice("tt1160419", "Torz|1080|torz|1080") }
        assertEquals(2160, list[fast.phone.pick(list)!!.index].second.res)
        val (slow, slowList) = lumosWith(baseStreams, speed = 30.0) { rememberChoice("tt1160419", "Torz|1080|torz|1080") }
        assertEquals("same", slow.phone.pick(slowList)!!.how)
    }

    @Test fun choiceByHandBelow4KSticks() {
        val (lumos, list) = lumosWith(baseStreams, speed = 84.0) { rememberChoice("tt1160419", "!Torz|1080|torz|1080") }
        assertEquals("torz|1080", list[lumos.phone.pick(list)!!.index].first.bingeGroup)
    }

    @Test fun onlyAChoiceByHandIsRemembered() = kotlinx.coroutines.test.runTest {
        val (lumos, list) = lumosWith(baseStreams)
        lumos.phone.streams()
        val other = list.indexOfFirst { it.first.bingeGroup == "torz|1080" }
        lumos.phone.source(other, own = true)
        assertNull(lumos.rememberedChoice("tt1160419"))
        lumos.phone.source(other)
        assertEquals("!Torz|1080|torz|1080", lumos.rememberedChoice("tt1160419"))
        lumos.phone.back(0)
        assertNull(lumos.rememberedChoice("tt1160419"))
    }

    @Test fun remembersBingeGroupAndAddon() {
        val (lumos1, list1) = lumosWith(baseStreams) { rememberChoice("tt1160419", "Torz|1080|torz|1080") }
        val pick1 = lumos1.phone.pick(list1)!!
        assertEquals("same", pick1.how)
        assertEquals("torz|1080", list1[pick1.index].first.bingeGroup)

        val (lumos2, list2) = lumosWith(baseStreams) { rememberChoice("tt1160419", "Comet|1080|") }
        val pick2 = lumos2.phone.pick(list2)!!
        assertEquals("same", pick2.how)
        assertEquals("Comet", list2[pick2.index].first.source)

        val (lumosAsk, listAsk) = lumosWith(baseStreams) {
            rememberChoice("tt1160419", "GoneAddon|2160|gone")
            fallbackAsk = true
        }
        assertNull(lumosAsk.phone.pick(listAsk))
    }

    @Test fun nothingReadyReturnsNull() {
        val (lumos, list) = lumosWith(listOf(s("P2P", "1080p", title = "Movie.1080p", url = null, hash = "h")))
        assertNull(lumos.phone.pick(list))
    }

    /** An episode put back to unwatched: Play starts it, not the one after, nor the show's first */
    @Test fun unwatchedEpisodeIsNextAgain() {
        fun ep(s: Int, e: Int) = Video("tt9:$s:$e", "Ep", s, e, null, null, null)
        val meta = Meta(MetaPreview("tt9", "series", "Show"), "40 min", emptyList(), emptyList(), emptyList(), listOf(ep(1, 1), ep(1, 2), ep(1, 3), ep(1, 4)))
        val lumos = lumosWith(baseStreams, videoId = "tt9:1:3", type = "series", meta = meta).first
        fun place() = lumos.continueWatching().firstOrNull { it.id == "tt9" }?.let { it.video to it.position.toLong() }
        // part-way through
        lumos.saveProgress("tt9", "series", "tt9:1:3", "Show", null, 300.0, 1000.0, 1)
        lumos.phone.markUnwatched("tt9:1:3", 2)
        assertEquals("tt9:1:3" to 0L, place())
        // finished, and moved on to the next
        lumos.setWatched("tt9:1:3", true, 3)
        lumos.setUpNext("tt9", "tt9:1:4", "Show", null, 3)
        lumos.phone.markUnwatched("tt9:1:3", 4)
        assertEquals("tt9:1:3" to 0L, place())
        assertTrue("tt9:1:3" !in lumos.watchedIds())
        // an earlier one: where they'd got to stays
        lumos.setWatched("tt9:1:1", true, 5)
        lumos.phone.markUnwatched("tt9:1:1", 6)
        assertEquals("tt9:1:3" to 0L, place())
        // the first, part-way through: not started after all
        lumos.saveProgress("tt9", "series", "tt9:1:1", "Show", null, 300.0, 1000.0, 7)
        lumos.phone.markUnwatched("tt9:1:1", 8)
        assertNull(place())
    }

    @Test fun finishedThresholdAndEpisodeOrder() {
        val lumos = Lumos("https://sync.test")
        lumos.saveProgress("tt0903747", "series", "tt0903747:1:1", "Breaking Bad", null, 91.0, 100.0, 1L)
        assertNotNull(lumos.resumeOf("tt0903747"))
        lumos.saveProgress("tt0903747", "series", "tt0903747:1:1", "Breaking Bad", null, 92.0, 100.0, 2L)
        assertNull(lumos.resumeOf("tt0903747"))
        assertTrue("tt0903747:1:1" in lumos.watchedIds())

        val meta = Meta(
            preview = MetaPreview("tt0903747", "series", "Breaking Bad"),
            runtime = "47 min",
            cast = emptyList(),
            director = emptyList(),
            trailers = emptyList(),
            videos = listOf(
                Video("tt0903747:0:1", "Special", 0, 1, null, null, null),
                Video("tt0903747:1:2", "Ep 2", 1, 2, null, null, null),
                Video("tt0903747:1:1", "Ep 1", 1, 1, null, null, null),
                Video("tt0903747:2:1", "S2E1", 2, 1, null, null, null),
            ),
        )
        assertEquals("tt0903747:1:2", lumos.phone.guessVideo("series", "tt0903747", meta))
    }

    @Test fun playPlaysTheVersionChosen() {
        val streams = listOf(
            s("Torz", "4K", title = "Avengers.Endgame.2019.Encore.2160p.WEB-DL.DV", group = "torz|encore"),
            s("Torz", "4K", title = "Avengers.Endgame.2019.2160p.WEB-DL.DV", group = "torz|4k"),
            s("Torz", "1080p", title = "Avengers.Endgame.2019.Encore.1080p.WEB-DL", group = "torz|encore1080"),
        )
        val (lumos, list) = lumosWith(streams)
        // (as released, unless another is chosen)
        assertEquals(null, list[lumos.phone.pick(list)!!.index].second.edition)
        assertEquals(2, kotlinx.serialization.json.Json.parseToJsonElement(lumos.phone.versions()).let { (it as kotlinx.serialization.json.JsonArray).size })
        lumos.phone.chooseVersion("Encore")
        val picked = list[lumos.phone.pick(list)!!.index].second
        assertEquals("Encore", picked.edition)
        assertEquals(2160, picked.res)
    }

    @Test fun pendingStreamWithUrlIsNotReady() {
        val uncached = s(
            source = "[TB] StremThru",
            name = "4K HDR",
            title = "Dune.2160p.HDR.BluRay",
            url = "https://stremthru.example/playback/abcdef0123456789abcdef0123456789abcdef01/0",
        )
        val cached = s(
            source = "[TB+] StremThru",
            name = "1080p WEB",
            title = "Dune.1080p.WEB-DL",
            url = "https://stremthru.example/playback/1111111111111111111111111111111111111111/0",
        )
        val (lumos, list) = lumosWith(listOf(uncached, cached))
        val uncachedPair = list.first { it.first.source == "[TB] StremThru" }
        assertTrue(uncachedPair.second.pending)
        assertEquals(false, lumos.phone.ready(uncachedPair.first, uncachedPair.second))

        val payload = json.parseToJsonElement(lumos.phone.streams()).obj()!!
        val items = payload["items"].arr().map { it.obj()!! }
        val uncachedOption = items.first { it.str("addon") == "[TB] StremThru" }
        assertEquals(false, uncachedOption.bool("instant"))
        assertEquals(true, uncachedOption.bool("pending"))

        // Cached 1080p ranks above uncached 4K and is picked
        val pick = lumos.phone.pick(list)!!
        assertEquals("[TB+] StremThru", list[pick.index].first.source)
    }

    @Test fun extractInfoHashFromFieldAndUrl() {
        val lumos = Lumos("https://sync.test")
        val hashUpper = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val hashLower = hashUpper.lowercase()

        val direct = s("P2P", "1080p", url = null, hash = hashUpper)
        assertEquals(hashLower, lumos.phone.extractInfoHash(direct))

        val stremThru = s(
            "[TB] StremThru",
            "1080p",
            url = "https://stremthru.example/stremio/torz/playback/token/$hashUpper/0/movie.mkv",
            hash = null,
        )
        assertEquals(hashLower, lumos.phone.extractInfoHash(stremThru))

        val noHash = s("Web", "1080p", url = "https://cdn.example/video/12345.mp4", hash = null)
        assertNull(lumos.phone.extractInfoHash(noHash))
    }
}
