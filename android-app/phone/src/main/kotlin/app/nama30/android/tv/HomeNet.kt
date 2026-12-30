package app.nama30.android.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Talks to a TV on the home network. TVs have no certificate, so this is plain HTTP; everything else in the app allows https only.
 * It writes the few lines itself, so that the rest of the app stays unable to open an unprotected address.
 */
internal object HomeNet {
    class Answer(val code: Int, val text: String)
    private const val LIMIT = 24 * 1024 * 1024

    /** Only addresses that exist inside a home are taken. */
    fun home(host: String): Boolean {
        val n = host.split(".").map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
        return n.size == 4 && (n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31)
    }
    suspend fun call(host: String, port: Int, path: String, body: String? = null, timeout: Long = 4000): Answer {
        if (!home(host)) throw IOException("Not a home address")
        val answer = try { withTimeoutOrNull(timeout) {
            withContext(Dispatchers.IO) {
                Socket().use { socket ->
                    coroutineScope {
                        // Reading does not notice that nobody waits any more; closing the line ends it.
                        val guard = launch { try { awaitCancellation() } finally { try { socket.close() } catch (_: IOException) {} } }
                        try {
                            socket.connect(InetSocketAddress(InetAddress.getByName(host), port), timeout.toInt())
                            socket.soTimeout = timeout.toInt()
                            val bytes = body?.toByteArray()
                            val head = "${if (bytes == null) "GET" else "POST"} $path HTTP/1.0\r\nHost: $host:$port\r\nConnection: close\r\n" +
                                (if (bytes == null) "" else "Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\n") + "\r\n"
                            socket.getOutputStream().run { write(head.toByteArray()); if (bytes != null) write(bytes); flush() }
                            read(BufferedInputStream(socket.getInputStream()))
                        } finally { guard.cancel() }
                    }
                }
            }
        } } catch (error: IOException) { currentCoroutineContext().ensureActive(); throw error } // closed because the caller gave up
        return answer ?: throw IOException("No answer")
    }
    private fun line(from: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val byte = from.read()
            if (byte < 0 || byte == 10) break
            if (byte != 13) out.write(byte)
            if (out.size() > 16_384) throw IOException("Unreadable answer")
        }
        return out.toString("UTF-8")
    }
    private fun read(from: InputStream): Answer {
        val code = line(from).split(" ").getOrNull(1)?.toIntOrNull() ?: throw IOException("Unreadable answer")
        var length = -1
        var chunked = false
        while (true) {
            val header = line(from)
            if (header.isEmpty()) break
            val value = header.substringAfter(':').trim()
            when (header.substringBefore(':').trim().lowercase()) {
                "content-length" -> length = value.toIntOrNull() ?: -1
                "transfer-encoding" -> chunked = "chunked" in value.lowercase()
            }
        }
        val out = ByteArrayOutputStream()
        val part = ByteArray(16_384)
        fun take(count: Int) {
            var left = count
            while (left != 0) {
                val got = from.read(part, 0, if (left < 0) part.size else minOf(left, part.size))
                if (got < 0) { if (left > 0) throw IOException("Cut off"); return }
                out.write(part, 0, got)
                if (out.size() > LIMIT) throw IOException("Too long")
                if (left > 0) left -= got
            }
        }
        if (chunked) while (true) {
            val size = line(from).substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("Unreadable answer")
            if (size <= 0) break
            take(size)
            line(from)
        } else take(length)
        return Answer(code, out.toString("UTF-8"))
    }
    /** The packet that wakes a sleeping network card: six times FF, then its number sixteen times. */
    suspend fun wake(host: String, mac: String) = withContext(Dispatchers.IO) {
        val number = mac.split(':', '-').mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (number.size != 6 || !home(host)) return@withContext
        val packet = ByteArray(6) { -1 } + (0 until 16).flatMap { number }
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                // To everyone at home too: the phone may have forgotten where a TV that was off for long is.
                for (to in listOf(host, host.substringBeforeLast('.') + ".255")) repeat(3) {
                    try { socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(to), 9)) } catch (_: IOException) {}
                }
            }
        } catch (_: IOException) {}
    }
}
