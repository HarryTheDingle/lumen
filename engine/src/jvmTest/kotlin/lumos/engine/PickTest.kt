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

    /** A box that can't keep much film ahead: nothing over what it plays steadily, and Dolby Vision first among the rest */
    @Test fun aSmallBoxPicksWhatItPlaysSteadily() {
        // (100 minutes: 15 GB is 20 Mbps, 30 GB is 40, 48 GB is 64)
        val film = Meta(MetaPreview("tt1160419", "movie", "Dune"), "100 min", emptyList(), emptyList(), emptyList(), emptyList())
        fun gb(n: Int) = n * 1_000_000_000L
        val streams = listOf(
            s("Torz", "big DV remux", title = "Dune.2160p.DV.Remux", size = gb(48), group = "big"),
            s("Torz", "HDR BluRay", title = "Dune.2160p.HDR.BluRay", size = gb(30)),
            s("Torz", "DV WEB", title = "Dune.2160p.WEB-DL.DV.HDR", size = gb(15)),
            s("Torz", "1080p", title = "Dune.1080p.BluRay", size = gb(9)),
        )
        fun picked(from: List<Stream> = streams, configure: Lumos.() -> Unit): String? {
            val (lumos, list) = lumosWith(from, speed = 400.0, meta = film, configure = configure)
            return list[lumos.phone.pick(list)!!.index].first.name
        }
        assertEquals("big DV remux", picked { })
        assertEquals("HDR BluRay", picked { steadyMbps = 50.0 })
        assertEquals("DV WEB", picked { steadyMbps = 50.0; dolbyVisionFirst = true })
        // (Dolby Vision never at the cost of 4K, nor over the IMAX version when that's preferred)
        assertEquals("HDR BluRay", picked(listOf(streams[1], s("Torz", "1080p DV", title = "Dune.1080p.WEB-DL.DV.HDR", size = gb(6)))) { steadyMbps = 50.0; dolbyVisionFirst = true })
        assertEquals("IMAX", picked(streams + s("Torz", "IMAX", title = "Dune.2160p.IMAX.HDR.WEB-DL", size = gb(20))) { steadyMbps = 50.0; dolbyVisionFirst = true; preferImax = true })
        // (everything's too heavy: the lightest)
        assertEquals("1080p", picked { steadyMbps = 5.0 })
        // (the same as last time, unless it's too heavy; one chosen by hand plays all the same)
        assertEquals("HDR BluRay", picked { steadyMbps = 50.0; rememberChoice("tt1160419", "Torz|2160|big") })
        assertEquals("big DV remux", picked { steadyMbps = 50.0; rememberChoice("tt1160419", "!Torz|2160|big") })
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

    /** The mark is in the stream's own label, as addons write it (this test had it in the addon's name, and missed that Lumen never saw it) */
    @Test fun pendingStreamWithUrlIsNotReady() {
        val uncached = s("StremThru", "[TB⏳] 4K HDR", title = "Dune.2160p.HDR.BluRay", url = "https://stremthru.example/playback/abc/0")
        val (lumos, list) = lumosWith(listOf(uncached))
        assertTrue(list.single().second.pending)
        assertEquals(false, lumos.phone.ready(uncached, list.single().second))
        val payload = json.parseToJsonElement(lumos.phone.streams()).obj()!!
        val option = payload["items"].arr().single().obj()!!
        assertEquals(false, option.bool("instant"))
        assertEquals(true, option.bool("pending"))
        assertEquals("-1", payload["pick"].toString())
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

    // ---- Cached or not ----

    /** Every way AIOStreams' own styles (and the addons themselves) say it, as they come: without Lumen's name for the addon */
    @Test fun cachedMarks() {
        for (n in listOf("[TB+] Torz 1080p", "[TB⚡] Torz 1080p", "🕵️ [TB☁️⚡] Torz", "Torz (Instant TB) (1080p)", "🧿1080p 🎫 ", "⚡ [TB] Torz", "[TB cached] X"))
            assertEquals(Mark.Ready, Describe.mark(n), n)
        for (n in listOf("[TB download] Torz 1080p", "[TB⏳] Torz 1080p", "[TB] uncached 1080p", "[TB⬇️] Comet", "🧿1080p 🎟️ ", "1080P ⏳", "[TB] not cached"))
            assertEquals(Mark.NotReady, Describe.mark(n), n)
        assertEquals(Mark.Ready, Describe.mark("1080p", "Show\n⚡Ready (TB)"))
        assertEquals(Mark.NotReady, Describe.mark("1080p", "Show\n❌ Not Ready (TB)"))
        assertEquals(Mark.NotReady, Describe.mark("1080p", "", "aio|torbox|uncached|1080p"))
        assertEquals(Mark.Service, Describe.mark("Torz (TB) (1080p)"))
        assertEquals(Mark.None, Describe.mark("Easynews 1080p ⏳ 22m HDR10+"))
    }

    @Test fun uncachedIsNeverPickedAndHiddenWhenAnythingIsReady() {
        val (l, all) = lumosWith(listOf(
            s("AIOStreams", "[TB⏳] Torz 4K", title = "Dune.2160p.Remux"),
            s("AIOStreams", "[TB⚡] Torz 1080p", title = "Dune.1080p.WEB-DL"),
        ))
        assertEquals(listOf("Dune.1080p.WEB-DL"), all.map { it.first.title })
        assertEquals("Dune.1080p.WEB-DL", all[l.phone.pick(all)!!.index].first.title)
    }

    @Test fun uncachedIsListedButNotPickedWhenItIsAllThereIs() {
        val (l, all) = lumosWith(listOf(s("AIOStreams", "[TB⏳] Torz 4K", title = "Dune.2160p.Remux")))
        assertTrue(all.single().second.pending)
        assertNull(l.phone.pick(all))
    }

    @Test fun aServiceAloneIsNotReadyOnlyWhereTheAddonMarksOthers() {
        val plain = s("Other", "[TB] 1080p", title = "Dune.1080p.WEB-DL")
        val (l, all) = lumosWith(listOf(plain))
        assertNotNull(l.phone.pick(all))
        val (_, marked) = lumosWith(listOf(plain, s("Other", "[TB+] 720p", title = "Dune.720p.WEB-DL")))
        assertEquals(listOf("Dune.720p.WEB-DL"), marked.map { it.first.title })
    }

    // ---- Sizes that can't be right, and servers that don't answer ----

    private val newGirl = Meta(MetaPreview(id = "tt1826940", type = "series", name = "New Girl"), runtime = "22 min", cast = emptyList(), director = emptyList(), trailers = emptyList(), videos = emptyList())

    @Test fun aSeasonsSizeOnAnEpisodeIsPassedOver() {
        val pack = s("Torz", "1080p A", title = "New.Girl.S01E01.1080p.WEB-DL", size = 10_000_000_000)
        val real = s("Torz", "1080p B", title = "New.Girl.S01E01.1080p.WEB-DL", size = 1_200_000_000)
        val (l, all) = lumosWith(listOf(pack, real), videoId = "tt1826940:1:1", type = "series", speed = 89.7, meta = newGirl)
        assertEquals(real.url, all[l.phone.pick(all)!!.index].first.url)
        val (only, one) = lumosWith(listOf(pack), videoId = "tt1826940:1:1", type = "series", speed = 89.7, meta = newGirl)
        assertNotNull(only.phone.pick(one))
    }

    @Test fun aSilentStreamIsPassedOverForNow() {
        val (l, _) = lumosWith(listOf(s("Torz", "4K", title = "Dune.2160p.WEB-DL"), s("Torz", "1080p", title = "Dune.1080p.WEB-DL")))
        l.phone.streams()
        val all = l.phone.described()
        assertEquals(2160, all[l.phone.pick(all)!!.index].second.res)
        l.phone.noAnswer(l.phone.pick(all)!!.index)
        assertEquals(1080, all[l.phone.pick(all)!!.index].second.res)
        // (none answers: the best of them again, rather than nothing)
        l.phone.noAnswer(l.phone.pick(all)!!.index)
        assertEquals(2160, all[l.phone.pick(all)!!.index].second.res)
    }

    @Test fun theLogLineNamesTheServerAndMarkButNoKey() {
        val (l, _) = lumosWith(listOf(s("AIOStreams", "[TB⚡] Torz 1080p", title = "Dune.1080p.WEB-DL", url = "https://me:pw@host.example/SECRETKEY/file")))
        l.phone.streams()
        val line = l.phone.probe(0)!!.substringAfter("\"about\"")
        assertTrue("host.example" in line && "· cached ·" in line, line)
        assertTrue("SECRET" !in line && "pw@" !in line, line)
    }
}
