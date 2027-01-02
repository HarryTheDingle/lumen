package com.notdxbi.dxbi.tv

import android.util.Log
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The rest of a file over eight connections at once, for a server that gives each one only so much: the 100 Mbps Dune came
 * at 25 over one, 124 over four and 230 over eight (the Mi Box, 2027-01-02). Each reads a part of its own, the parts one
 * after another, and they're handed on in order. Only once a fresh connection didn't help (LineWatch).
 */
class SplitRead(client: OkHttpClient, like: Request, from: Long, private val total: Long) {
    /** The server answered, and not with the part asked for */
    class Refused(code: Int) : IOException("answered $code")

    private class Part(val at: Long, val size: Int) {
        val pieces = ArrayDeque<ByteArray>()
        var got = 0
        var call: Call? = null
        /** Stopped here, to be asked for again on another connection: not the server failing */
        var hurried = false
    }

    /** (one that goes quiet is asked for again, from where it had got to, well before the player runs dry) */
    private val client = client.newBuilder().readTimeout(QUIET_MS, TimeUnit.MILLISECONDS)
        .connectionPool(ConnectionPool(CONNECTIONS, 1, TimeUnit.MINUTES)).build()
    /** (straight to the file, not by way of the addon's link each time) */
    private val like = like.newBuilder().url(RedirectMemory.target(like.url.toString()) ?: like.url.toString()).build()
    private val lock = Object()
    private val parts = ArrayDeque<Part>()
    /** Pieces handed on, used again: new ones all the time kept the memory being tidied */
    private val spare = ArrayDeque<ByteArray>()
    private var next = from
    private var closed = false
    private var error: IOException? = null
    private var again = 0
    private var quiet = 0
    /** In the part being handed on: how much of its first piece has been */
    private var used = 0
    private var handed = 0

    init {
        repeat(CONNECTIONS) { thread(name = "split-$it") { work() } }
    }

    private fun work() {
        while (true) {
            val part = synchronized(lock) {
                // (only so many waiting to be handed on: that's the memory it takes, 32 MB at most)
                while (!closed && next < total && parts.size >= PARTS) lock.wait()
                if (closed || next >= total) return
                Part(next, minOf(PART, total - next).toInt()).also { parts.addLast(it); next += it.size }
            }
            var tries = 0
            var had = 0
            while (true) {
                try {
                    fetch(part)
                    break
                } catch (e: IOException) {
                    synchronized(lock) {
                        if (closed) return
                        quiet++
                        // (one that gave something is still there)
                        if (part.got > had || part.hurried) { had = part.got; tries = 0; part.hurried = false }
                        if (++tries >= TRIES) {
                            // (the server's gone, or won't: the player opens the file again from there, which finds another,
                            // while there's still film in hand)
                            Log.i("lumen-net", "a part failed $tries times: ${e.javaClass.simpleName} ${e.message}")
                            error = e
                            lock.notifyAll()
                            return
                        }
                        lock.wait(100L * tries)
                    }
                }
            }
        }
    }

    private fun fetch(part: Part) {
        val at = part.at + part.got
        val call = client.newCall(like.newBuilder().header("Range", "bytes=$at-${part.at + part.size - 1}").build())
        synchronized(lock) { if (closed) return; part.call = call }
        try {
            call.execute().use { r ->
                if (r.code != 206) throw Refused(r.code)
                val source = r.body!!.source()
                while (part.got < part.size) {
                    val size = minOf(PIECE, part.size - part.got)
                    val piece = synchronized(lock) { if (size == PIECE) spare.removeLastOrNull() else null } ?: ByteArray(size)
                    source.readFully(piece)
                    synchronized(lock) {
                        if (closed) return
                        part.pieces.addLast(piece)
                        part.got += piece.size
                        lock.notifyAll()
                    }
                }
            }
        } finally {
            synchronized(lock) { if (part.call === call) part.call = null }
        }
    }

    /** As a DataSource's: waits for the next bytes, and gives what there is of them */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(lock) {
        var since = 0L
        while (true) {
            if (closed) throw IOException("closed")
            val part = parts.firstOrNull()
            val piece = part?.pieces?.firstOrNull()
            if (piece != null) {
                val n = minOf(length, piece.size - used)
                System.arraycopy(piece, used, buffer, offset, n)
                used += n
                handed += n
                if (used == piece.size) {
                    part.pieces.removeFirst()
                    if (piece.size == PIECE) spare.addLast(piece)
                    used = 0
                }
                if (handed == part.size) { parts.removeFirst(); handed = 0; lock.notifyAll() }
                return n
            }
            error?.let { throw it }
            if (part == null && next >= total) return -1
            // (the next part is holding up all the others, which are in: asked for again, on another connection)
            val now = System.nanoTime() / 1_000_000
            if (since == 0L) since = now
            if (part != null && now - since > SLOW_PART_MS) {
                since = now
                part.call?.let { slow -> again++; part.hurried = true; thread(name = "split-again") { slow.cancel() } }
            }
            try {
                lock.wait(250)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
        @Suppress("UNREACHABLE_CODE") -1
    }

    fun close() {
        val open = synchronized(lock) { closed = true; lock.notifyAll(); parts.mapNotNull { it.call }.also { parts.clear() } }
        // (not on the player's thread: cancelling a call closes its socket)
        if (open.isNotEmpty()) thread(name = "split-close") { open.forEach { it.cancel() } }
        Log.i("lumen-net", "split reading closed, $quiet parts asked for again, $again of them holding up the rest")
    }

    companion object {
        const val CONNECTIONS = 8
        private const val PART = 2L * 1024 * 1024
        private const val PARTS = 16
        private const val SLOW_PART_MS = 1_200L
        private const val QUIET_MS = 2_000L
        private const val PIECE = 128 * 1024
        private const val TRIES = 4
    }
}
