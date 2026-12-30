package app.nama30.media

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.SharedMemory
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min

/** What is ready after the place the player reads: seconds of film and bytes, how many bytes fit, and bytes a second that arrive and that the film needs. */
class Ready(val seconds: Double, val bytes: Long, val limit: Long, val speed: Double, val need: Double) { val slow get() = speed > 0 && speed < need }

/**
 * Downloads a direct file ahead for both players, which by themselves keep a few seconds of a large film.
 * ExoPlayer reads it through [AheadSource], VLC from a small server on this device. Everything stays in memory and is gone
 * after [stop]. Same rules as `ReadAhead.swift` on iPhone and `tizen-app/service/service.js` on the TV.
 */
class ReadAhead private constructor(context: Context, private val original: String, @Volatile private var address: String, val size: Long) {
    companion object {
        private const val PART = 4 shl 20
        private const val FULL = 300.0
        /** After a jump only one minute is fetched until the viewer has stayed there for a while. */
        private const val SHORT = 60.0
        private const val SETTLE = 20_000L
        private const val LEAST = 48L shl 20
        /** The server limits each connection, so a very large film needs more of them. Others stay at the first three. */
        private const val USUAL = 3
        private const val TOP = 8
        private const val MEMORY = 1536L shl 20
        /** Times that a player could not use a file through here; after two, files are opened directly until the app restarts. */
        @Volatile var misses = 0
        private fun now() = SystemClock.elapsedRealtime()

        /** Null when the server cannot give parts of the file; then the player opens it itself. */
        suspend fun open(context: Context, url: String): ReadAhead? = withContext(Dispatchers.IO) {
            if (misses >= 2) return@withContext null
            var connection: HttpURLConnection? = null
            try {
                connection = connect(url, "bytes=0-1")
                val total = connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: 0
                if (connection.responseCode != 206 || total <= 0) null
                else ReadAhead(context.applicationContext, url, connection.url.toString(), total)
            } catch (_: IOException) { null } catch (_: RuntimeException) { null } finally { connection?.disconnect() }
        }
        private fun connect(url: String, range: String) = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Range", range)
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    /** Kept outside the app's own small memory limit where Android allows it. */
    private class Memory(size: Int) {
        private val shared: Boolean
        val buffer: ByteBuffer
        init {
            var mapped: ByteBuffer? = null
            if (Build.VERSION.SDK_INT >= 27) try { SharedMemory.create("film", size).use { mapped = it.mapReadWrite() } } catch (_: Exception) {}
            shared = mapped != null
            buffer = mapped ?: ByteBuffer.allocate(size)
        }
        fun free() { if (shared && Build.VERSION.SDK_INT >= 27) SharedMemory.unmap(buffer) }
    }
    private class Part(val size: Int, val memory: Memory) { var count = 0; var used = now(); var loading = false }

    // Everything below is used under `lock` only, the memory of a part above all: it is unmapped when dropped.
    private val lock = ReentrantLock()
    private val data = lock.newCondition()
    private val space = lock.newCondition()
    private val parts = HashMap<Int, Part>()
    private val readers = mutableListOf<Reader>()
    private var main: Reader? = null
    private var position = 0L
    private var last = 0
    private var lines = USUAL
    private var running = 0
    /** When to try one more connection, and how long to leave it after a refusal. */
    private var more = now() + 2000
    private var pause = 5000L
    private var got = 0L
    private var since = now()
    private var speed = 0.0
    private var fails = 0
    private var rest = 0L
    private var time = 0.0
    private var duration = 0.0
    private var updated = 0L
    private var jumped = now()
    private var most = MEMORY
    private var warned = 0L
    private var bad = false
    private var gone = false
    private var server: ServerSocket? = null
    private val count = ((size + PART - 1) / PART).toInt()
    private val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private var free = 0L
    private var measured = 0L
    private val application = context
    private val pressure = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(configuration: Configuration) {}
        @Deprecated("Deprecated in Java") override fun onLowMemory() = shrink()
        override fun onTrimMemory(level: Int) {
            @Suppress("DEPRECATION")
            if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) shrink()
        }
    }
    init {
        application.registerComponentCallbacks(pressure)
        repeat(TOP) { line -> thread(name = "read-ahead-$line", isDaemon = true) { work() } }
    }
    private fun shrink() = lock.withLock { most = max(LEAST, min(most, kept) / 2); warned = now(); space.signalAll() }

    val broken get() = lock.withLock { bad }
    /** Tells how far the picture is; called often, also while paused. */
    fun update(time: Double, duration: Double): Unit = lock.withLock {
        if (now() - updated < 1000) return
        updated = now()
        this.time = time
        this.duration = duration
        if (running == 0) { got = 0; since = now() } else if (now() - since >= 1000) {
            val passed = got * 1000.0 / (now() - since)
            speed = if (speed == 0.0) passed else speed * 0.7 + passed * 0.3
            got = 0; since = now()
        }
        space.signalAll()
    }
    /** Counted from the bytes, because the place in the file does not tell the time: some scenes are larger. */
    fun ready(duration: Double): Ready? = lock.withLock {
        if (duration <= 0) return null
        var index = (position / PART).toInt()
        var end = position
        while (true) {
            val part = parts[index] ?: break
            if (part.count == 0) break
            end = max(end, index.toLong() * PART + part.count)
            if (part.count < part.size) break
            index++
        }
        val need = size / duration
        Ready((end - position) / need, end - position, limit(room()), speed, need)
    }
    fun stop() {
        lock.withLock {
            if (gone) return
            gone = true
            parts.values.forEach { it.memory.free() }
            parts.clear()
            data.signalAll()
            space.signalAll()
        }
        application.unregisterComponentCallbacks(pressure)
        try { server?.close() } catch (_: IOException) {}
    }

    // Downloading

    private val kept get() = parts.values.sumOf { it.size.toLong() }
    /** A third of what the device has free, up to 1.5 GB, for a while less when Android asks for memory. */
    private fun room(): Long {
        if (most < MEMORY && now() - warned > 30_000) { most = min(MEMORY, most * 2); warned = now() }
        if (now() - measured > 1000) {
            measured = now()
            free = if (Build.VERSION.SDK_INT >= 27) ActivityManager.MemoryInfo().also(manager::getMemoryInfo).let { if (it.lowMemory) 0 else it.availMem }
                else Runtime.getRuntime().let { it.maxMemory() - it.totalMemory() + it.freeMemory() }
        }
        return max(LEAST, min(most, (free + kept) / 3))
    }
    /** How many bytes to have ready after the place the player reads. */
    private fun limit(room: Long): Long {
        val top = room * 7.0 / 8
        if (duration <= 0) return min(top, 64.0 * (1 shl 20)).toLong() // the length is not known yet
        val rate = size / duration
        val seconds = if (now() - jumped < SETTLE) SHORT else FULL
        return min(top, max(4.0 * PART, seconds * rate)).toLong()
    }
    private fun others() = readers.filter { it !== main && it.end > it.at }.map { (it.at / PART).toInt() }
    private fun wanted(index: Int) = index in (position / PART).toInt()..last || index in others()
    /** Decides what to keep and which part to download next, starting at the place the player reads. */
    private fun pick(): Int? {
        val room = room()
        val first = (position / PART).toInt()
        last = min(count - 1L, (position + limit(room)) / PART).toInt()
        val others = others()
        // What was downloaded stays until its memory is needed, the longest unused first, so jumping back costs no data.
        val unused = parts.filterKeys { it !in first..last && it !in others }
        val over = unused.size + last - first + 1 + others.size - (room / PART).toInt()
        if (over > 0) unused.entries.filter { !it.value.loading }.sortedBy { it.value.used }.take(over).forEach { parts.remove(it.key)?.memory?.free() }
        for (index in others + (first..last)) {
            if (index >= count) continue
            val part = parts[index]
            if (part != null) { if (part.loading || part.count >= part.size) continue }
            val next = part ?: try {
                val size = min(PART.toLong(), size - index.toLong() * PART).toInt()
                Part(size, Memory(size)).also { parts[index] = it }
            } catch (_: OutOfMemoryError) { most = max(LEAST, kept / 2); warned = now(); return null }
            next.loading = true
            next.used = now()
            return index
        }
        return null
    }
    /** One connection more while less than a minute is ready. */
    private fun grow() {
        if (lines >= TOP || now() < more) return
        var index = (position / PART).toInt()
        var filled = 0L
        while (true) { val part = parts[index++] ?: break; filled += part.count; if (part.count < part.size) break }
        if (lines < USUAL || duration > 0 && filled < SHORT * size / duration) { lines++; more = now() + 2000; space.signalAll() }
    }
    private fun work() {
        val chunk = ByteArray(64 shl 10)
        while (true) {
            val index = lock.withLock {
                var next: Int? = null
                while (!gone) {
                    grow()
                    if (running < lines && !bad && now() >= rest) next = pick()
                    if (next != null) { running++; break }
                    space.await(500, TimeUnit.MILLISECONDS)
                }
                next
            } ?: return
            fetch(index, chunk)
        }
    }
    private fun fetch(index: Int, chunk: ByteArray) {
        val from = lock.withLock { parts[index]?.count ?: run { running--; return } }
        val start = index.toLong() * PART
        var connection: HttpURLConnection? = null
        var status = 206
        var whole = false
        try {
            connection = connect(address, "bytes=${start + from}-${min(size, start + PART) - 1}")
            status = connection.responseCode
            if (status == 206) {
                address = connection.url.toString()
                val stream = connection.inputStream
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) { whole = true; break }
                    val go = lock.withLock {
                        val part = parts[index]
                        if (gone || part == null || !wanted(index)) false else {
                            val length = min(read, part.size - part.count)
                            part.memory.buffer.duplicate().apply { position(part.count) }.put(chunk, 0, length)
                            part.count += length
                            got += length
                            data.signalAll()
                            true
                        }
                    }
                    if (!go) break
                }
                if (whole) stream.close()
            }
        } catch (_: IOException) { whole = false } catch (_: RuntimeException) { whole = false }
        if (!whole) try { connection?.disconnect() } catch (_: Exception) {}
        lock.withLock {
            running--
            val part = parts[index] ?: return
            part.loading = false
            if (part.count >= part.size) fails = 0
            else if (!gone && wanted(index)) {
                // A server that is busy for a moment (502) only gets the same question again. 503 and the 400s mean too many
                // connections, sometimes only until it has noticed that older ones are closed, so one more is tried again later.
                val refused = status != 206 && (status < 500 || status == 503)
                val alone = running == 0
                val first = now() >= rest // several connections that break together are one failure
                if (refused) {
                    lines = max(1, running)
                    if (first) pause = min(120_000, pause * 2)
                    more = now() + pause
                    if (alone) address = original // or the link has run out
                }
                if (first && (alone || status == 206)) fails++
                if (fails > 8) { bad = true; data.signalAll() }
                rest = max(rest, now() + if (alone || status == 206) min(4000L, 250L * (fails + 1)) else 300L)
            }
            space.signalAll()
        }
    }

    // Reading

    /** One run through the file. `alive` is asked while it waits, so a reader that hung up does not wait forever. */
    inner class Reader(var at: Long, val end: Long, private val alive: () -> Boolean = { true }) : Closeable {
        private var sent = 0L
        private var over = false
        init { lock.withLock { readers += this; if (main == null) lead(this); space.signalAll() } }
        fun read(target: ByteArray, offset: Int, length: Int): Int = lock.withLock {
            while (true) {
                if (gone || over) throw IOException("Closed")
                if (at >= end) return -1
                val index = (at / PART).toInt()
                val inside = (at % PART).toInt()
                val part = parts[index]
                if (part != null && part.count > inside) {
                    val amount = min(min(length, part.count - inside).toLong(), end - at).toInt()
                    part.memory.buffer.duplicate().apply { position(inside) }.get(target, offset, amount)
                    part.used = now()
                    at += amount
                    sent += amount
                    // A second, short read (the index at the end) must not move the download place.
                    if (main !== this && (main == null || sent >= 8L shl 20)) lead(this)
                    if (main === this) {
                        val before = position / PART
                        position = min(at, size - 1)
                        if (position / PART != before) space.signalAll()
                    } else if ((at / PART).toInt() != index) space.signalAll()
                    return amount
                }
                if (bad) throw IOException("The server does not answer")
                data.await(250, TimeUnit.MILLISECONDS)
                if (!alive()) throw IOException("Closed")
            }
            @Suppress("UNREACHABLE_CODE") -1
        }
        override fun close() = lock.withLock { over = true; readers -= this; if (main === this) main = null; data.signalAll() }
    }
    /** This read is where the film plays. */
    private fun lead(reader: Reader) {
        // A player also asks again for a place it already had; only a place that is not joined to what is ready is a jump.
        val near = (min(reader.at, position) / PART).toInt()
        val far = (max(reader.at, position) / PART).toInt()
        if (far - near > 2 && (near until far).any { index -> parts[index].let { it == null || it.count < it.size } }) { jumped = now(); pause = 5000 }
        main = reader
        position = min(reader.at, size - 1)
        space.signalAll()
    }

    // The server for VLC. Only this device can reach it, and other apps cannot guess the address.

    private val path = "/" + UUID.randomUUID() + "/film." + (listOf("mp4", "m4v", "mov", "avi").firstOrNull { it == Uri.parse(original).lastPathSegment?.substringAfterLast('.')?.lowercase() } ?: "mkv")
    suspend fun serve(): String? = withContext(Dispatchers.IO) {
        try {
            val socket = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            server = socket
            thread(name = "read-ahead-server", isDaemon = true) {
                try { while (true) { val client = socket.accept(); thread(isDaemon = true) { answer(client) } } } catch (_: IOException) {}
            }
            "http://127.0.0.1:${socket.localPort}$path"
        } catch (_: IOException) { null }
    }
    private fun answer(socket: Socket) {
        try {
            socket.use {
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    if (next < 0 || head.length > 65_536) return
                    head.append(next.toChar())
                }
                val rows = head.split("\r\n")
                val request = rows[0].split(" ")
                fun reply(status: String, vararg fields: String) =
                    output.write((listOf("HTTP/1.1 $status") + fields + listOf("Connection: close", "", "")).joinToString("\r\n").toByteArray())
                if (request.size < 2 || request[1] != path || request[0] != "GET" && request[0] != "HEAD") return reply("404 Not Found", "Content-Length: 0")
                val range = rows.firstOrNull { it.startsWith("range:", ignoreCase = true) }?.substringAfter('=')?.split("-")?.map { it.trim().toLongOrNull() }
                var from = 0L
                var to = size - 1
                if (range?.size == 2) {
                    val (first, second) = range
                    if (first != null) { from = first; if (second != null) to = min(to, second) } else if (second != null) from = max(0, size - second)
                }
                if (from > to) return reply("416 Range Not Satisfiable", "Content-Range: bytes */$size", "Content-Length: 0")
                val type = "Content-Type: " + if (path.endsWith("mkv")) "video/x-matroska" else if (path.endsWith("avi")) "video/x-msvideo" else "video/mp4"
                val length = "Content-Length: ${to - from + 1}"
                if (range == null) reply("200 OK", type, "Accept-Ranges: bytes", length)
                else reply("206 Partial Content", type, "Accept-Ranges: bytes", length, "Content-Range: bytes $from-$to/$size")
                if (request[0] == "HEAD") return
                socket.soTimeout = 1
                val alive = { try { input.read() >= 0 } catch (_: SocketTimeoutException) { true } catch (_: IOException) { false } }
                val chunk = ByteArray(64 shl 10)
                Reader(from, to + 1, alive).use { reader ->
                    while (true) { val read = reader.read(chunk, 0, chunk.size); if (read < 0) break; output.write(chunk, 0, read) }
                }
            }
        } catch (_: IOException) {}
    }
}

/** Lets ExoPlayer read a film that [ReadAhead] downloads. */
@OptIn(UnstableApi::class)
class AheadSource(private val film: ReadAhead) : BaseDataSource(true) {
    private var reader: ReadAhead.Reader? = null
    private var uri: Uri? = null
    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        if (spec.position > film.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val end = if (spec.length == C.LENGTH_UNSET.toLong()) film.size else min(film.size, spec.position + spec.length)
        reader = film.Reader(spec.position, end)
        transferStarted(spec)
        return end - spec.position
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val read = try { reader?.read(buffer, offset, length) ?: -1 } catch (_: InterruptedException) { throw InterruptedIOException() }
        if (read < 0) return C.RESULT_END_OF_INPUT
        bytesTransferred(read)
        return read
    }
    override fun getUri() = uri
    override fun close() {
        val open = reader ?: return
        reader = null
        open.close()
        transferEnded()
    }
}
