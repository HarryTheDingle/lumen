package lumos.engine

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.forms.formData
import kotlinx.serialization.json.JsonObject

/**
 * TorBox spoken to directly, for playing a torrent an addon found: add it (only if TorBox already
 * has it), pick the file, ask for its link. (TorBox's own search was retired in 2026: addons such as
 * StremThru Torz do the finding.)
 */
class TorBox(private val apiKey: String, private val http: HttpClient) {

    data class DownloadStatus(
        val torrentId: Int,
        val name: String,
        val progress: Double,
        val state: String,
        val ready: Boolean,
    )

    sealed class QueueResult {
        data class Queued(val torrentId: Int, val name: String) : QueueResult()
        data class AlreadyCached(val torrentId: Int, val name: String) : QueueResult()
        data class SlotsFull(val active: Int, val limit: Int) : QueueResult()
        data class Failed(val reason: String) : QueueResult()
    }

    suspend fun activeDownloadingCount(): Int {
        val data = runCatching {
            body(http.get("$API/torrents/mylist") {
                bearerAuth(apiKey)
                parameter("active", true)
                parameter("files", false)
                parameter("bypass_cache", true)
            })?.get("data")
        }.getOrNull() ?: return 0
        return data.arr().mapNotNull { it.obj() }.count {
            it.bool("download_finished") != true && it.bool("download_present") != true
        }
    }

    suspend fun queueUncached(hash: String, maxSlots: Int = 3): QueueResult {
        val active = activeDownloadingCount()
        if (active >= maxSlots) return QueueResult.SlotsFull(active, maxSlots)

        val root = runCatching {
            rawBody(http.submitFormWithBinaryData(
                url = "$API/torrents/createtorrent",
                formData = formData {
                    append("magnet", "magnet:?xt=urn:btih:$hash")
                    append("add_only_if_cached", "false")
                    append("allow_zip", "false")
                },
            ) { bearerAuth(apiKey) })
        }.getOrElse { return QueueResult.Failed(it.message ?: "Could not queue download") }
            ?: return QueueResult.Failed("Could not queue download")

        val detail = root.str("detail")
        if (root.bool("success") == false) return QueueResult.Failed(detail ?: "Could not queue download")
        val data = root["data"].obj() ?: return QueueResult.Failed(detail ?: "Could not queue download")
        val torrentId = data.int("torrent_id") ?: return QueueResult.Failed(detail ?: "Could not queue download")
        val name = data.str("name") ?: ""
        val alreadyCached = data.bool("cached") == true || detail?.contains("cached", ignoreCase = true) == true
        return if (alreadyCached) QueueResult.AlreadyCached(torrentId, name) else QueueResult.Queued(torrentId, name)
    }

    suspend fun downloadStatus(torrentId: Int): DownloadStatus? {
        val data = runCatching {
            body(http.get("$API/torrents/mylist") {
                bearerAuth(apiKey)
                parameter("id", torrentId)
                parameter("files", false)
                parameter("bypass_cache", true)
            })?.get("data")
        }.getOrNull() ?: return null
        val info = data.obj() ?: data.arr().firstOrNull()?.obj() ?: return null
        return DownloadStatus(
            torrentId = info.int("id") ?: torrentId,
            name = info.str("name") ?: "",
            progress = (info.double("progress") ?: 0.0).coerceIn(0.0, 1.0),
            state = info.str("download_state") ?: "",
            ready = info.bool("download_finished") == true || info.bool("download_present") == true,
        )
    }

    /**
     * A playable link for [stream] (a torrent): added to TorBox only if it's cached there, then the
     * file wanted (by [fileIdx], else the episode's, else the largest video) is asked for.
     * Null when TorBox doesn't have it ready.
     */
    suspend fun resolve(stream: Stream, season: Int? = null, episode: Int? = null): String? {
        val hash = stream.infoHash ?: return stream.url
        val added = body(http.submitFormWithBinaryData(
            url = "$API/torrents/createtorrent",
            formData = formData {
                append("magnet", "magnet:?xt=urn:btih:$hash")
                append("add_only_if_cached", "true")
                append("allow_zip", "false")
            },
        ) { bearerAuth(apiKey) })?.get("data").obj() ?: return null
        val torrentId = added.int("torrent_id") ?: return null

        val info = body(http.get("$API/torrents/mylist") {
            bearerAuth(apiKey)
            parameter("id", torrentId)
            parameter("bypass_cache", true)
        })?.get("data").obj() ?: return null
        val files = info["files"].arr().mapNotNull { it.obj() }.mapNotNull { f ->
            File(f.int("id") ?: return@mapNotNull null, f.str("short_name") ?: f.str("name") ?: "", f.long("size") ?: 0, f.str("mimetype"))
        }
        val file = pickFile(files, stream.fileIdx, season, episode, stream.filename) ?: return null

        val link = body(http.get("$API/torrents/requestdl") {
            parameter("token", apiKey)
            parameter("torrent_id", torrentId)
            parameter("file_id", file.id)
            parameter("zip_link", false)
            parameter("redirect", false)
        })
        return link?.str("data")
    }

    internal data class File(val id: Int, val name: String, val size: Long, val mime: String?) {
        val isVideo get() = mime?.startsWith("video/") == true || VIDEO.containsMatchIn(name)
    }

    private suspend fun rawBody(r: HttpResponse): JsonObject? =
        runCatching { json.parseToJsonElement(r.bodyAsText()).obj() }.getOrNull()

    private suspend fun body(r: HttpResponse): JsonObject? =
        rawBody(r)?.takeIf { it.bool("success") != false }

    companion object {
        private const val API = "https://api.torbox.app/v1/api"
        private val VIDEO = Regex("""\.(mkv|mp4|m4v|avi|mov|ts|webm)$""", RegexOption.IGNORE_CASE)

        /**
         * The file to play. The one the addon named (by file name, exact) first; for an episode, the file tagged with it
         * (S02E03, 2x03, or for anime with no season, "- 05"/"E05"), else the addon's file number if that file names no
         * other episode, else the only video: never a guess, which played another episode. A film: the addon's file, else
         * the largest video.
         */
        internal fun pickFile(files: List<File>, fileIdx: Int?, season: Int?, episode: Int?, filename: String? = null): File? {
            val videos = files.filter { it.isVideo && !Regex("""\bsample\b""", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
            val base = filename?.substringAfterLast('/')?.lowercase()
            if (!base.isNullOrBlank()) videos.firstOrNull { it.name.substringAfterLast('/').lowercase() == base }?.let { return it }
            val byIndex = fileIdx?.let { i -> videos.firstOrNull { it.id == i } }
            if (episode != null) {
                val tag = if (season != null) Regex("""(?i)(s0*$season[ ._-]?e0*$episode(?!\d))|(\b0*${season}x0*$episode(?!\d))""")
                else Regex("""(?i)(e0*$episode(?!\d))|([ ._\[-]0*$episode(v\d)?[ ._\])-](?!\d))|(^0*$episode[ ._-])""")
                videos.filter { tag.containsMatchIn(it.name.substringAfterLast('/')) }.maxByOrNull { it.size }?.let { return it }
                val anyEpisode = Regex("""(?i)s\d{1,2}[ ._-]?e\d{1,3}|\b\d{1,2}x\d{2,3}\b""")
                if (byIndex != null && !anyEpisode.containsMatchIn(byIndex.name)) return byIndex
                return videos.singleOrNull()
            }
            return byIndex ?: videos.maxByOrNull { it.size }
        }
    }
}
