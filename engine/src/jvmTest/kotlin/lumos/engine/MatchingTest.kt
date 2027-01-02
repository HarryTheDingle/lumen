package lumos.engine

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MatchingTest {
    private fun s(name: String) = Stream(source = "Test", name = "Test 1080p", title = name, url = "https://x/y")

    @Test fun episodes() {
        val v = "tt0903747:2:3"
        assertTrue(Matching.fits(s("Breaking.Bad.S02E03.1080p.BluRay.x264"), v, 2008))
        assertFalse(Matching.fits(s("Breaking.Bad.S02E04.1080p.BluRay.x264"), v, 2008))
        assertFalse(Matching.fits(s("Breaking.Bad.S03E03.720p"), v, 2008))
        assertTrue(Matching.fits(s("Breaking Bad 2x03 720p"), v, 2008))
        assertTrue(Matching.fits(s("Breaking.Bad.S02E01-E05.1080p"), v, 2008))
        assertTrue(Matching.fits(s("Breaking Bad [02x01-05 of 13] (2009) WEB-DL"), v, 2008))
        assertFalse(Matching.fits(s("Breaking Bad [02x04-05 of 13] (2009) WEB-DL"), v, 2008))
        // a season pack names no episode: TorBox picks the file
        assertTrue(Matching.fits(s("Breaking.Bad.S02.COMPLETE.1080p"), v, 2008))
        assertTrue(Matching.fits(s("Breaking Bad complete series"), v, 2008))
    }

    @Test fun anime() {
        assertTrue(Matching.fits(s("[Sub] Death Note - S01E05 1080p"), "kitsu:1376:5", null))
        assertFalse(Matching.fits(s("[Sub] Death Note - S01E06 1080p"), "kitsu:1376:5", null))
    }

    @Test fun films() {
        assertTrue(Matching.fits(s("Dune.2021.2160p.WEB-DL"), "tt1160419", 2021))
        assertTrue(Matching.fits(s("Dune.2160p.WEB-DL"), "tt1160419", 2021))
        assertFalse(Matching.fits(s("Dune.1984.1080p.BluRay"), "tt1160419", 2021))
        // (a 2022 release of a late-2021 film)
        assertTrue(Matching.fits(s("Dune.2022.Remux"), "tt1160419", 2021))
    }

    @Test fun searchAddonsName() {
        // Easynews finds by name: Dark Matter (2015) is not Dark Matter (2024)
        assertTrue(Matching.named(s("Dark.Matter.2024.S02E06.1080p.WEB.h264"), "Dark Matter", 2024))
        assertTrue(Matching.named(s("Dark.Matter.S02E06.2160p.ATVP.WEB-DL"), "Dark Matter", 2024))
        assertFalse(Matching.named(s("Dark.Matter.2015.S02E06.720p.HDTV"), "Dark Matter", 2024))
        assertFalse(Matching.named(s("Dark.Matter.Reloaded.S02E06.1080p"), "Dark Matter", 2024))
        assertFalse(Matching.named(s("The.Dark.Side.S02E06.1080p"), "Dark Matter", 2024))
        assertTrue(Matching.named(s("The.Office.US.S02E03.1080p"), "The Office", 2005))
        assertTrue(Matching.named(s("Blade.Runner.2049.2017.2160p.UHD"), "Blade Runner 2049", 2017))
        assertTrue(Matching.named(s("Dune.Part.Two.2024.EXTENDED.2160p"), "Dune: Part Two", 2024))
        assertTrue(Matching.named(s("Fast & Furious 6 2013 1080p"), "Fast & Furious 6", 2013))
        assertTrue(Matching.searchBased("Easynews++"))
        assertFalse(Matching.searchBased("StremThru Torz"))
    }

    @Test fun episodeTitles() {
        val t = "The Pyramid"
        assertFalse(Matching.episodeTitled(s("Dark Matter. s02e07. She's One of Them Now.mkv"), t))
        assertTrue(Matching.episodeTitled(s("Dark.Matter.S02E07.The.Pyramid.ATVP.DV.HDR.WEB-DL.2160p.by.AKTEP.mkv"), t))
        assertTrue(Matching.episodeTitled(s("Dark.Matter.S02E07.MULTi.VFF.AD.2160p.HDR.DV.WEB.EAC3.5.1.Atmos.H265-FRQC.mkv"), t))
        assertTrue(Matching.episodeTitled(s("Dark Matter S02E07 1080p"), t))
        assertTrue(Matching.episodeTitled(s("Dark Matter. s02e07. She's One of Them Now.mkv"), null))
    }

    @Test fun aWrongNameFromCinemetaKeepsTheIdStreams() {
        fun from(source: String, name: String) = Stream(source = source, name = "$source 2160p", title = name, url = "https://x/$name")
        val torz = from("Torz", "Guarding.Stars.2026.2160p.NF.WEB-DL")
        val easy = from("Easynews+", "Guarding.Stars.2026.1080p.WEB")
        val (kept, wrong) = Matching.byName(listOf(torz, easy), "The Bodyguard", 2026)
        assertTrue(wrong)
        kotlin.test.assertEquals(listOf(torz), kept)
        // (one id stream with the name: the name is right, the others go, as for Dark Matter 2015 against 2024)
        val right = from("Torz", "Dark.Matter.2024.S01E01.1080p")
        val other = from("Torz", "Dark.Matter.Season.1.2015.1080p")
        val (k2, w2) = Matching.byName(listOf(right, from("Easynews+", "Dark.Matter.2015.S01E01.720p"), other), "Dark Matter", 2024)
        assertFalse(w2)
        assertTrue(right in k2)
    }

    /** The Twin (2027) is "The Undertow" at Cinemeta, and one release's name is in Cyrillic: that one mustn't pass for the name */
    @Test fun aNameInAnotherAlphabetDoesNotConfirmTheTitle() {
        fun from(source: String, name: String) = Stream(source = source, name = "$source 1080p", title = name, url = "https://x/$name")
        val twin = from("Torz", "The.Twin.S01E01.1080p.NF.WEB-DL.mkv")
        val russian = from("Torz", "Брат-близнец.S01E01.WEB-DLRip.x264.mkv")
        val (kept, wrong) = Matching.byName(listOf(twin, russian), "The Undertow", 2026)
        assertTrue(wrong)
        assertTrue(twin in kept)
        // (where the name is right, it's still only left alone, and another show still goes)
        val (k2, w2) = Matching.byName(listOf(twin, russian, from("Torz", "The.Undertow.S01E01.1080p.mkv")), "The Undertow", 2026)
        assertFalse(w2)
        assertFalse(twin in k2)
    }
}
