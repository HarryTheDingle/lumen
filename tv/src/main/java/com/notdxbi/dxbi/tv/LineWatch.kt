package com.notdxbi.dxbi.tv

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * How fast a film is really coming in, and a fresh connection when the one it's on has slowed below what the film needs.
 * A film is read over one connection for hours, and one that crawls (without breaking) was waited on until the picture
 * stopped: 20 seconds at a time on the Mi Box, whose line did ten times the film's rate. Now it's opened again from the
 * same byte while there's still film in hand. When that one's no quicker, it's the server holding each connection back (or
 * the line itself, where it does no harm), and the rest is read over eight at once (SplitRead). One of these for each player.
 *
 * The speed is measured only while the player waits for the server: with its buffer full it reads no faster than the film
 * plays, and counting that time made every line look as slow as the film on it (Media3's own estimate does).
 */
@OptIn(UnstableApi::class)
class LineWatch {
    private class Mark(val at: Long, val bytes: Long, val waited: Long)

    private val lock = Any()
    private var bytes = 0L
    private var waited = 0L
    private var waitingSince = 0L
    private val marks = ArrayDeque<Mark>()
    @Volatile private var source: Source? = null
    /** The size of the file playing, 0 when it's not one long file (a live stream, a small file) */
    @Volatile private var total = 0L

    /** What the film needs on average, in Mbit/s (0: not known) */
    @Volatile var needMbps = 0.0
        private set
    /** Fresh connections opened so far */
    var fresh = 0
        private set

    /** Times the player has opened the file: one for each place it's gone to. Many, and it's jumping about in it */
    @Volatile private var opens = 0
    private var most = 0L
    private var lastFresh = 0L
    private var gap = GAP_MS
    private var useless = 0
    private var logged = 0L

    private fun now() = System.nanoTime() / 1_000_000

    private fun starts() = synchronized(lock) { waitingSince = now() }
    private fun ends(n: Int) = synchronized(lock) {
        if (waitingSince > 0) waited += now() - waitingSince
        waitingSince = 0
        if (n > 0) bytes += n
    }

    private fun mark(): Mark = synchronized(lock) { now().let { Mark(it, bytes, waited + if (waitingSince > 0) it - waitingSince else 0) } }

    /** What the connection is giving, in Mbit/s: 0 when it isn't known, the player not waiting for it most of the time */
    fun mbps(): Double = synchronized(marks) {
        val a = marks.firstOrNull() ?: return 0.0
        val b = mark()
        val wall = b.at - a.at
        val wait = b.waited - a.waited
        if (wall < 2000 || wait < wall * BUSY) 0.0 else (b.bytes - a.bytes) * 8 / 1000.0 / wait
    }

    /**
     * Once a second, from the player's own thread: [reserveMs] of film is in hand, the picture
     * [stopped] for more or not. Opens a fresh connection when the one
     * it's on can't keep up and the reserve is running down
     */
    fun tick(reserveMs: Long, durationMs: Long, stopped: Boolean) {
        needMbps = if (total > 0 && durationMs > 60_000) total * 8 / 1000.0 / durationMs else 0.0
        val now = now()
        most = maxOf(most, reserveMs)
        val line = synchronized(marks) {
            marks.addLast(mark())
            while (marks.size > WINDOW_S) marks.removeFirst()
            if (marks.size < WINDOW_S) null else mbps()
        }
        if (needMbps > 0 && now - logged > 60_000) {
            logged = now
            Log.i("lumen-net", "%d s in hand, line %s, film %.1f Mbps, opened %d times, %d fresh".format(reserveMs / 1000, line?.takeIf { it > 0 }?.let { "%.1f Mbps".format(it) } ?: "keeping up", needMbps, opens, fresh))
        }
        // (as it starts, before the film's length is known: a server that hasn't answered, or is barely sending, is asked
        // again on another connection. A 19 Mbps film took 13 seconds to start on one that gave 0.7)
        if (needMbps <= 0 && stopped && reserveMs < 1000) {
            opening?.let { if (now - it.openingAt > OPENING_MS) it.askAgain() }
            val s = source
            if (s != null && s.split == null && now - lastFresh > GAP_MS && now - s.since > STARTING_MS && s.slowSince(now)) {
                Log.i("lumen-net", "barely sending as it starts: a fresh connection")
                lastFresh = now
                fresh++
                s.again()
            }
        }
        if (line == null || needMbps <= 0) return
        // (the player isn't waiting for the server, or it's quicker than the film: whatever it was is over. Not by the
        // reserve alone: one saved up with the picture stopped says nothing of the line)
        val waiting = synchronized(marks) { marks.last().waited - marks.first().waited >= (marks.last().at - marks.first().at) * BUSY }
        if (!waiting || line > needMbps * 1.15) {
            if (reserveMs > most * 7 / 10) { useless = 0; gap = GAP_MS }
            return
        }
        // (with the picture stopped the reserve grows however slow the line is; and with little in hand, as a film starts,
        // there's no waiting to see it run down: Dune: Part Two's server gave half its rate, and it stopped 16 seconds in)
        val thin = reserveMs < THIN_MS
        if ((!stopped && !thin && reserveMs > most * 7 / 10) || now - lastFresh < gap) return
        val s = source ?: return
        // (nor time to try one fresh connection first)
        if (thin && useless == 0 && s.split == null && single != s.uri()) useless = 1
        Log.i("lumen-net", "slow: %.1f Mbps for a %.1f Mbps film, %d s in hand: %s".format(line, needMbps, reserveMs / 1000, if (s.split != null) "left, it's over ${SplitRead.CONNECTIONS} already" else if (useless == 0 || single == s.uri()) "a fresh connection" else "over ${SplitRead.CONNECTIONS} connections"))
        // (one fresh connection for nothing: over eight from here, this film's other places too. Those not keeping up either
        // is the line being slow, where opening again only costs time: left alone for five minutes, or until it has)
        useless++
        if (s.split != null) {
            gap = GAP_SLOW_LINE_MS
            lastFresh = now
            return
        }
        if (useless > 1 && single != s.uri()) splitting = s.uri()
        gap = if (useless == 1) GAP_MS * 8 / 10 else if (splitting != null) GAP_MS * 3 / 2 else GAP_SLOW_LINE_MS
        lastFresh = now
        fresh++
        synchronized(marks) { marks.clear() }
        s.again()
    }

    /** Another stream, or another place in this one: the reserve starts again */
    fun restart() {
        most = 0
        synchronized(marks) { marks.clear() }
    }

    /** The film that one connection doesn't keep up with (its address) */
    @Volatile private var splitting: String? = null
    /** The film's read over several connections: its server holds each one back, which says nothing of the line */
    val several get() = splitting != null
    /** And one whose server wouldn't have so many */
    @Volatile private var single: String? = null
    @Volatile private var http: OkHttpClient? = null
    private val made = ThreadLocal<Call?>()
    /** The film being opened (no answer yet), and the one this thread is opening */
    @Volatile private var opening: Source? = null
    private val openingHere = ThreadLocal<Source?>()
    private val wantsFresh = ThreadLocal<Boolean>()

    /** [client]'s calls, each one known to what it's reading for; a fresh one never shares an open connection */
    fun calls(client: OkHttpClient): Call.Factory = Call.Factory { request ->
        http = client
        val c = if (wantsFresh.get() == true) client.newBuilder().connectionPool(ConnectionPool(1, 1, TimeUnit.MINUTES)).build() else client
        c.newCall(request).also { made.set(it); openingHere.get()?.asking(it) }
    }

    fun over(online: DataSource.Factory): DataSource.Factory = DataSource.Factory { Source(online.createDataSource()) }

    private inner class Source(private val online: DataSource) : DataSource {
        private var spec: DataSpec? = null
        private var position = 0L
        @Volatile private var call: Call? = null
        @Volatile private var again = false
        @Volatile var split: SplitRead? = null
            private set
        private var splitAt = 0L
        @Volatile var openingAt = 0L
            private set
        @Volatile private var asked: Call? = null
        @Volatile private var askedAgain = false
        /** When the file was opened here, and how much has come of it */
        @Volatile var since = 0L
            private set
        private val came get() = position - (spec?.position ?: 0L)

        fun asking(c: Call) { asked = c }

        /** No answer for too long as it opens: that request's stopped, and open() makes another (once) */
        fun askAgain() {
            if (askedAgain) return
            askedAgain = true
            asked?.cancel()
        }

        /** Less has come since it was opened than any film needs */
        fun slowSince(now: Long) = came * 8 / 1000.0 / maxOf(1, now - since) < STARTING_MBPS

        fun uri() = spec?.uri?.toString()

        override fun addTransferListener(transferListener: TransferListener) = online.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            spec = dataSpec
            position = dataSpec.position
            val length = open(dataSpec, false)
            opens++
            // (the film itself, not its subtitles, a live stream's pieces or a picture)
            if (length != C.LENGTH_UNSET.toLong() && dataSpec.position + length >= BIG) {
                total = dataSpec.position + length
                source = this
                // (another place in a film that's read over eight)
                if (splitting == uri()) { runCatching { online.close() }; split() }
            }
            return length
        }

        private fun open(s: DataSpec, freshOne: Boolean): Long {
            made.set(null)
            wantsFresh.set(freshOne)
            openingHere.set(this)
            askedAgain = false
            openingAt = now()
            opening = this
            starts()
            try {
                return try {
                    online.open(s)
                } catch (e: IOException) {
                    if (!askedAgain) throw e
                    Log.i("lumen-net", "no answer in ${now() - openingAt} ms: asked again")
                    runCatching { online.close() }
                    wantsFresh.set(true)
                    online.open(s)
                }
            } finally {
                openingHere.set(null)
                asked = null
                if (opening === this) opening = null
                since = now()
                ends(0)
                wantsFresh.set(false)
                call = made.get()
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            var n = 0
            starts()
            try {
                n = split?.read(buffer, offset, length) ?: online.read(buffer, offset, length)
            } catch (e: IOException) {
                ends(0)
                // (a server that won't have so many at once: one again, from when the player opens it next)
                // (not one that did for a while and then went away: the next one's asked over eight from the start)
                refused(e)
                if (!again) throw e
                again = false
                n = reopened(buffer, offset, length)
            } finally {
                ends(n)
            }
            if (n > 0) position += n
            return n
        }

        private fun refused(e: IOException) {
            if (split != null && e is SplitRead.Refused && now() - splitAt < REFUSED_MS) { splitting = null; single = uri() }
        }

        /** The rest of the file, from where it had got to */
        private fun reopened(buffer: ByteArray, offset: Int, length: Int): Int {
            val s = spec ?: throw IOException("closed")
            val began = now()
            runCatching { online.close() }
            if (splitting == uri() && split()) {
                starts()
                try {
                    return split!!.read(buffer, offset, length)
                } catch (e: IOException) {
                    refused(e)
                    throw e
                }
            }
            open(s.subrange(position - s.position), true)
            Log.i("lumen-net", "fresh connection open after ${now() - began} ms")
            starts()
            return online.read(buffer, offset, length)
        }

        /** The rest of it over several connections */
        private fun split(): Boolean {
            val like = call?.request() ?: return false
            split = SplitRead(http ?: return false, like, position, total)
            splitAt = now()
            Log.i("lumen-net", "over ${SplitRead.CONNECTIONS} connections from ${position / 1000000} MB")
            return true
        }

        /** From the player's thread: what it's reading is stopped, and read() opens it again */
        fun again() {
            val c = call ?: return
            again = true
            c.cancel()
        }

        override fun getUri(): Uri? = online.uri ?: spec?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = online.responseHeaders

        override fun close() {
            if (source === this) source = null
            split?.close()
            split = null
            call = null
            again = false
            online.close()
        }
    }

    companion object {
        private const val BIG = 200L * 1024 * 1024
        /** Seconds the speed is taken over */
        private const val WINDOW_S = 6
        /** The share of them the player must have spent waiting for the server */
        private const val BUSY = 0.7
        private const val GAP_MS = 10_000L
        private const val REFUSED_MS = 60_000L
        private const val OPENING_MS = 5_000L
        private const val STARTING_MS = 2_500L
        private const val STARTING_MBPS = 4.0
        private const val THIN_MS = 10_000L
        private const val GAP_SLOW_LINE_MS = 300_000L
    }
}
