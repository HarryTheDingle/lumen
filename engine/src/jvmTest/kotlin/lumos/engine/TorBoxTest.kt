package lumos.engine

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TorBoxTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private fun mockClient(handler: (url: String, method: String) -> String): HttpClient = HttpClient(
        MockEngine { request ->
            val body = handler(request.url.toString(), request.method.value)
            respond(body, HttpStatusCode.OK, jsonHeaders)
        },
    )

    @Test fun rejectsWhenThreeSlotsActive() = runTest {
        var createCalled = false
        val client = mockClient { url, _ ->
            when {
                url.contains("/torrents/mylist") -> """
                    {
                      "success": true,
                      "data": [
                        {"id": 1, "download_finished": false, "download_present": false},
                        {"id": 2, "download_finished": false, "download_present": false},
                        {"id": 3, "download_finished": false, "download_present": false},
                        {"id": 4, "download_finished": true, "download_present": true}
                      ]
                    }
                """.trimIndent()
                url.contains("/torrents/createtorrent") -> {
                    createCalled = true
                    """{"success": true, "data": {"torrent_id": 99, "name": "Nope"}}"""
                }
                else -> error("Unexpected URL: $url")
            }
        }

        val torBox = TorBox("key", client)
        assertEquals(3, torBox.activeDownloadingCount())
        val result = torBox.queueUncached("abcdef0123456789abcdef0123456789abcdef01", maxSlots = 3)
        assertEquals(TorBox.QueueResult.SlotsFull(3, 3), result)
        assertFalse(createCalled)
    }

    @Test fun queuesUncachedTorrentWhenSlotsAvailable() = runTest {
        val client = mockClient { url, _ ->
            when {
                url.contains("/torrents/mylist") -> """
                    {
                      "success": true,
                      "data": [
                        {"id": 1, "download_finished": false, "download_present": false},
                        {"id": 2, "download_finished": true, "download_present": true}
                      ]
                    }
                """.trimIndent()
                url.contains("/torrents/createtorrent") -> """
                    {
                      "success": true,
                      "detail": "Added Torrent Successfully",
                      "data": {"torrent_id": 42, "name": "Dune.2160p.mkv"}
                    }
                """.trimIndent()
                else -> error("Unexpected URL: $url")
            }
        }

        val torBox = TorBox("key", client)
        val result = torBox.queueUncached("abcdef0123456789abcdef0123456789abcdef01")
        assertEquals(TorBox.QueueResult.Queued(42, "Dune.2160p.mkv"), result)
    }

    @Test fun detectsAlreadyCachedFromDetailOrFlag() = runTest {
        val byDetail = TorBox("key", mockClient { url, _ ->
            if (url.contains("/torrents/mylist")) """{"success": true, "data": []}"""
            else """{"success": true, "detail": "Found Cached Torrent. Using Cached Torrent.", "data": {"torrent_id": 7, "name": "Cached.mkv"}}"""
        })
        assertEquals(
            TorBox.QueueResult.AlreadyCached(7, "Cached.mkv"),
            byDetail.queueUncached("abcdef0123456789abcdef0123456789abcdef01"),
        )

        val byFlag = TorBox("key", mockClient { url, _ ->
            if (url.contains("/torrents/mylist")) """{"success": true, "data": []}"""
            else """{"success": true, "detail": "OK", "data": {"torrent_id": 8, "name": "CachedFlag.mkv", "cached": true}}"""
        })
        assertEquals(
            TorBox.QueueResult.AlreadyCached(8, "CachedFlag.mkv"),
            byFlag.queueUncached("abcdef0123456789abcdef0123456789abcdef01"),
        )
    }

    @Test fun downloadStatusTransitionsToReady() = runTest {
        var poll = 0
        val client = mockClient { url, _ ->
            assertTrue(url.contains("/torrents/mylist"))
            assertTrue(url.contains("id=42"))
            poll++
            if (poll == 1) {
                """
                    {
                      "success": true,
                      "data": {
                        "id": 42,
                        "name": "Dune.2160p.mkv",
                        "progress": 0.45,
                        "download_state": "downloading",
                        "download_finished": false,
                        "download_present": false
                      }
                    }
                """.trimIndent()
            } else {
                """
                    {
                      "success": true,
                      "data": {
                        "id": 42,
                        "name": "Dune.2160p.mkv",
                        "progress": 1.0,
                        "download_state": "cached",
                        "download_finished": true,
                        "download_present": true
                      }
                    }
                """.trimIndent()
            }
        }

        val torBox = TorBox("key", client)
        val first = assertNotNull(torBox.downloadStatus(42))
        assertEquals(0.45, first.progress)
        assertEquals("downloading", first.state)
        assertFalse(first.ready)

        val second = assertNotNull(torBox.downloadStatus(42))
        assertEquals(1.0, second.progress)
        assertEquals("cached", second.state)
        assertTrue(second.ready)
    }

    @Test fun phoneQueuePollAndDismissLifecycle() = runTest {
        var poll = 0
        val client = mockClient { url, _ ->
            when {
                url.contains("/torrents/mylist") && url.contains("active=true") -> """{"success": true, "data": []}"""
                url.contains("/torrents/createtorrent") -> """
                    {"success": true, "detail": "Added", "data": {"torrent_id": 55, "name": "Show.S01E02.mkv"}}
                """.trimIndent()
                url.contains("/torrents/mylist") && url.contains("id=55") -> {
                    poll++
                    if (poll == 1) {
                        """{"success": true, "data": {"id": 55, "name": "Show.S01E02.mkv", "progress": 0.5, "download_state": "downloading", "download_finished": false, "download_present": false}}"""
                    } else {
                        """{"success": true, "data": {"id": 55, "name": "Show.S01E02.mkv", "progress": 1.0, "download_state": "cached", "download_finished": true, "download_present": true}}"""
                    }
                }
                else -> error("Unexpected URL: $url")
            }
        }

        val lumos = Lumos("https://sync.test")
        lumos.engine = Engine(emptyList(), "test-key", client)
        val hash = "0123456789abcdef0123456789abcdef01234567"
        lumos.phone.seedStreams(
            videoId = "tt0944947:1:2",
            type = "series",
            streams = listOf(
                Stream(
                    source = "[TB] StremThru",
                    name = "1080p",
                    title = "Show.S01E02.1080p.WEB-DL",
                    url = "https://stremthru.example/playback/$hash/0",
                ),
            ),
        )
        // Populate `shown` via streams()
        lumos.phone.streams()

        assertFalse(lumos.phone.hasActiveDownloads())
        val queued = json.parseToJsonElement(lumos.phone.queueDownload(0, "Game of Thrones")).obj()!!
        assertEquals("queued", queued.str("status"))
        assertEquals(55, queued.int("torrentId"))
        assertTrue(lumos.phone.hasActiveDownloads())

        val firstPoll = json.parseToJsonElement(lumos.phone.pollDownloads()).obj()!!
        val item1 = firstPoll["items"].arr().single().obj()!!
        assertEquals(55, item1.int("torrentId"))
        assertEquals(hash, item1.str("hash"))
        assertEquals("Game of Thrones", item1.str("title"))
        assertEquals("tt0944947:1:2", item1.str("videoId"))
        assertEquals(0.5, item1.double("progress"))
        assertEquals(false, item1.bool("ready"))

        val secondPoll = json.parseToJsonElement(lumos.phone.pollDownloads()).obj()!!
        val item2 = secondPoll["items"].arr().single().obj()!!
        assertEquals(1.0, item2.double("progress"))
        assertEquals(true, item2.bool("ready"))

        lumos.phone.dismissDownload(55)
        assertFalse(lumos.phone.hasActiveDownloads())
        assertEquals("""{"items":[]}""", lumos.phone.pollDownloads())
    }

    @Test fun queueUncachedReturnsFailedOnErrorResponse() = runTest {
        val client = mockClient { url, _ ->
            if (url.contains("/torrents/mylist")) """{"success": true, "data": []}"""
            else """{"success": false, "detail": "Invalid magnet"}"""
        }
        val torBox = TorBox("key", client)
        val result = torBox.queueUncached("abcdef0123456789abcdef0123456789abcdef01")
        val failed = assertIs<TorBox.QueueResult.Failed>(result)
        assertEquals("Invalid magnet", failed.reason)
    }
}
