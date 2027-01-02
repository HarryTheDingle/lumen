package com.notdxbi.dxbi.tv

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** The web client of the player and of [HeadStart]: one between them, so the player finds the server's connection open */
object PlayerHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30L, TimeUnit.SECONDS)
            .followRedirects(true)
            // (a debrid link that's been followed once goes straight to its file: RedirectMemory)
            .addInterceptor(RedirectMemory.interceptor)
            .addNetworkInterceptor(LinkLogin.interceptor)
            .build()
    }
}

/**
 * The parts of a film the player reads before its first picture, read ahead while its title's page is up: the file's start,
 * its index, and a few seconds from where it would play. Each is a request to the debrid's server, one after the other,
 * and they were most of the loading screen (3 s of it on the Mi Box), however fast the connection. Found by reading the
 * file as the player does, with the player's own file readers, so MKV and MP4 alike. One film's at a time, a few MB (up to 35 for
 * the biggest 4K files, whose index is big), in memory; what isn't here the player reads as it always did.
 */
@OptIn(UnstableApi::class)
object HeadStart {
    private const val KEEP_MS = 30 * 60 * 1000L
    private const val PIECE = 256 * 1024
    /**
     * The most read looking for the index: a 4K film's MP4 has 6 to 10 MB of it, at the file's end, and a 75 GB disc copy
     * 21 MB (given up on at 16, it was read all over again by the player: a 15-second start)
     */
    private const val LOOK_BYTES = 32 * 1024 * 1024
    private const val PIECES_MOST = 4L * 1024 * 1024
    /** From the place to play from: this many seconds of it, between these sizes */
    private const val AHEAD_S = 3.0
    private const val AHEAD_LEAST = 1024 * 1024
    private const val AHEAD_MOST = 10 * 1024 * 1024
    private const val AHEAD_MOST_SMALL = 5 * 1024 * 1024

    /** Bytes of the file from [at] */
    private class Piece(val at: Long, val bytes: ByteArray) { val end get() = at + bytes.size }

    private class Film(val url: String, val startMs: Long) {
        val began = System.currentTimeMillis()
        val pieces = CopyOnWriteArrayList<Piece>()
        @Volatile var total = -1L
        @Volatile var type: String? = null
        @Volatile var call: Call? = null
        @Volatile var stopped = false
        fun at(position: Long) = pieces.firstOrNull { position >= it.at && position < it.end }
    }

    @Volatile private var film: Film? = null

    private fun kept(url: String): Film? = film?.takeIf { it.url == url && it.total > 0 && System.currentTimeMillis() - it.began < KEEP_MS }

    /** Reads [url]'s beginning, index and place to start from ([startMs]); [mbps] its bitrate, 0 when it isn't known. Blocks: not for the main thread */
    fun read(context: Context, url: String, headers: Map<String, String>, startMs: Long, mbps: Double) {
        val f = synchronized(this) {
            film?.let { if (it.url == url && it.startMs == startMs && System.currentTimeMillis() - it.began < KEEP_MS) return }
            stop()
            film = null
            // (a box that's out of memory is better left alone)
            if (SmallBox.short(context)) return
            Film(url, startMs).also { film = it }
        }
        try {
            val from = look(f, headers, startMs)
            val most = if (SmallBox.isSmall(context)) AHEAD_MOST_SMALL else AHEAD_MOST
            val want = if (mbps > 0) (mbps * 1e6 / 8 * AHEAD_S).toLong().coerceIn(AHEAD_LEAST.toLong(), most.toLong()) else 3L * AHEAD_LEAST
            var at = from
            // (in one request, not one for each piece: each is a wait for the server)
            val to = minOf(from + want, f.total)
            while (at < to) at = f.at(at)?.end ?: fetch(f, headers, at, to - at)
            Log.i("lumen-play", "head start: ${f.pieces.sumOf { it.bytes.size } / 1000} kB in ${System.currentTimeMillis() - f.began} ms, from ${startMs / 1000} s")
        } catch (e: Exception) {
            // (what was read still counts, as long as it's the file's)
            Log.i("lumen-play", "head start ${if (f.stopped) "stopped" else "gave up (${e.javaClass.simpleName}: ${e.message})"} after ${f.pieces.sumOf { it.bytes.size } / 1000} kB, ${System.currentTimeMillis() - f.began} ms")
        } catch (e: OutOfMemoryError) {
            if (film === f) film = null
        } finally {
            f.call = null
        }
    }

    /** The player's opening: it reads for itself from here, with what there is */
    fun stop() {
        film?.let { it.stopped = true; it.call?.cancel() }
    }

    /** The TV is short of memory */
    fun clear() {
        stop()
        film = null
    }

    /** Reads the file as the player will, up to knowing its tracks and its index; where the film's [startMs] is in it */
    private fun look(f: Film, headers: Map<String, String>, startMs: Long): Long {
        fetch(f, headers, 0)
        var read = 0L
        var seeks: SeekMap? = null
        var tracks = false
        var kind = "unknown"
        var size = PIECE.toLong()
        var lastEnd = -1L
        val reader = object : DataReader {
            var position = 0L
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                if (position >= f.total) return C.RESULT_END_OF_INPUT
                val p = f.at(position) ?: run {
                    if (read > LOOK_BYTES) throw IOException("its index is too far in: $kind, at ${position / 1000} of ${f.total / 1000} kB")
                    // (read on and on, a big index: more in each request, as each is a wait for the server)
                    // (an index at the file's end: the whole of it at once. In pieces, a 21 MB one took nine waits)
                    size = if (position > 0 && f.total - position <= LOOK_BYTES) f.total - position
                        else if (position == lastEnd) minOf(size * 2, PIECES_MOST) else PIECE.toLong()
                    lastEnd = fetch(f, headers, position, size)
                    read += lastEnd - position
                    f.at(position) ?: throw IOException("nothing there")
                }
                val n = minOf(length.toLong(), p.end - position).toInt()
                System.arraycopy(p.bytes, (position - p.at).toInt(), buffer, offset, n)
                position += n
                return n
            }
        }
        val output = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = DiscardingTrackOutput()
            override fun endTracks() { tracks = true }
            override fun seekMap(seekMap: SeekMap) { seeks = seekMap }
        }
        var input = DefaultExtractorInput(reader, 0, f.total)
        val types = f.type?.let { mapOf("Content-Type" to listOf(it)) }.orEmpty()
        val extractor = RateExtractors(VideoRate()).createExtractors(Uri.parse(f.url), types).firstOrNull { e ->
            try { e.sniff(input) } catch (_: java.io.EOFException) { false } finally { input.resetPeekPosition() }
        } ?: throw IOException("not a file it knows")
        kind = extractor.javaClass.simpleName
        try {
            extractor.init(output)
            val seek = PositionHolder()
            while (seeks == null || !tracks) {
                if (f.stopped) throw IOException("stopped")
                when (extractor.read(input, seek)) {
                    Extractor.RESULT_SEEK -> {
                        reader.position = seek.position
                        input = DefaultExtractorInput(reader, seek.position, f.total)
                    }
                    Extractor.RESULT_END_OF_INPUT -> throw IOException("it ended")
                }
            }
        } finally {
            extractor.release()
        }
        return seeks?.takeIf { it.isSeekable }?.getSeekPoints(startMs * 1000)?.first?.position ?: 0L
    }

    /** Reads [size] bytes from [at], kept as they come; where it got to */
    private fun fetch(f: Film, headers: Map<String, String>, at: Long, size: Long = PIECE.toLong()): Long {
        if (f.stopped) throw IOException("stopped")
        val request = Request.Builder().url(f.url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=$at-${at + size - 1}")
            .header("Accept-Encoding", "identity")
            .build()
        val call = PlayerHttp.client.newCall(request)
        f.call = call
        if (f.stopped) throw IOException("stopped")
        call.execute().use { r ->
            // (a server that can't send a part of a file would send it all)
            val range = r.header("Content-Range")
            val total = range?.substringAfterLast('/')?.toLongOrNull()
            if (r.code != 206 || total == null || range.substringAfter("bytes ").substringBefore('-').trim().toLongOrNull() != at) throw IOException("answered ${r.code}")
            if (f.total >= 0 && f.total != total) throw IOException("another file")
            f.type = r.header("Content-Type")
            // (never more than was asked for, whatever it sends)
            val end = minOf(at + size, total)
            val source = r.body!!.source()
            var from = at
            while (from < end) {
                if (f.stopped) throw IOException("stopped")
                val piece = Piece(from, source.readByteArray(minOf(PIECE.toLong(), end - from)))
                f.pieces += piece
                f.total = total
                from = piece.end
            }
            return from
        }
    }

    /** The player's reading: from here when it's here, else from [online] */
    fun over(online: DataSource.Factory): DataSource.Factory = DataSource.Factory { Source(online.createDataSource()) }

    private class Source(private val online: DataSource) : DataSource {
        private var spec: DataSpec? = null
        private var film: Film? = null
        private var position = 0L
        /** Where it was asked to end, or the file's end */
        private var end = 0L
        private var opened = false

        override fun addTransferListener(transferListener: TransferListener) = online.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            spec = dataSpec
            position = dataSpec.position
            val f = if (dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET) kept(dataSpec.uri.toString())?.takeIf { it.at(dataSpec.position) != null } else null
            film = f
            if (f == null) {
                opened = true
                return online.open(dataSpec)
            }
            end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(f.total, position + dataSpec.length) else f.total
            return end - position
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (opened) return online.read(buffer, offset, length)
            if (position >= end) return C.RESULT_END_OF_INPUT
            val p = film?.at(position)
            if (p == null) {
                // (past what was read ahead: the rest from the server, from here)
                opened = true
                online.open(spec!!.subrange(position - spec!!.position))
                return online.read(buffer, offset, length)
            }
            val n = minOf(length.toLong(), p.end - position, end - position).toInt()
            System.arraycopy(p.bytes, (position - p.at).toInt(), buffer, offset, n)
            position += n
            return n
        }

        override fun getUri(): Uri? = if (opened) online.uri else spec?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            if (opened) online.responseHeaders else film?.type?.let { mapOf("Content-Type" to listOf(it)) }.orEmpty()

        override fun close() {
            try { if (opened) online.close() } finally { opened = false; film = null; spec = null }
        }
    }
}
