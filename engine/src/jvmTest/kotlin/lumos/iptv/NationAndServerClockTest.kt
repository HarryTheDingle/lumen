package lumos.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class NationAndServerClockTest {
    @Test
    fun nationFeedsAreNotFoldedIntoEnglandChannel() {
        // same guide id as BBC One, but it is the Northern Ireland / Ireland feed
        assertNull(UkChannelRegistry.match("BBC Ireland", tvgId = "bbc1.uk"))
        assertNull(UkChannelRegistry.match("BBC One NI", tvgId = "bbc1.uk"))
        assertNull(UkChannelRegistry.match("BBC One Northern Ireland", tvgId = "bbc1.uk"))
        assertEquals("uk.bbc.one", UkChannelRegistry.match("BBC One", tvgId = "bbc1.uk")?.id)
        assertEquals("uk.bbc.one", UkChannelRegistry.match("BBC One London")?.id)
        assertEquals("uk.bbc.scotland", UkChannelRegistry.match("BBC One Scotland")?.id)
    }

    @Test
    fun serverClockOffsets() {
        val dec = fromUtcFields(2026, 12, 18, 12)
        val jul = fromUtcFields(2026, 7, 1, 12)
        assertEquals(0, ServerClock.offsetMinutes("Europe/London", dec))
        assertEquals(60, ServerClock.offsetMinutes("Europe/London", jul))
        assertEquals(0, ServerClock.offsetMinutes(null, jul))
        assertEquals(120, ServerClock.offsetMinutes("UTC+02:00", dec))
    }

    @Test
    fun xtreamTimeshiftUsesProviderClock() {
        val jul = fromUtcFields(2026, 7, 1, 19, 0)
        val src = IptvSource.Xtream(id = "s", name = "S", serverUrl = "https://x.test", username = "u", password = "p", outputFormat = "m3u8")
        val stream = StreamSource(
            id = "a", sourceId = "s", sourceName = "S", rawName = "BBC One", groupTitle = "UK", tvgId = "bbc1.uk",
            logoUrl = null, streamUrl = "https://x.test/live/u/p/55.ts", quality = StreamQuality(1080),
            catchup = CatchupConfig(CatchupMode.XTREAM, days = 7, streamId = "55"),
        )
        val now = jul + 3_600_000L
        val utc = CatchupUrlBuilder.buildM3uOrXtreamCatchupUrl(stream, src, jul, jul + 1_800_000L, now)!!
        val london = CatchupUrlBuilder.buildM3uOrXtreamCatchupUrl(stream, src, jul, jul + 1_800_000L, now, "Europe/London")!!
        assertNotEquals(utc, london)
        assertEquals(true, utc.contains("2026-07-01:19-00"))
        assertEquals(true, london.contains("2026-07-01:20-00"))
    }
}
