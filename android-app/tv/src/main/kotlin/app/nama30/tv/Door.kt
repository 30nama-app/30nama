package app.nama30.tv

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The TV's door on the home network, for a phone as keyboard and remote. What arrives is passed to the page, which runs the same code as the
 * helper on a Samsung TV (assets/host/door.js) and decides who gets an answer. Open only after the page asked for it and while the app is on the screen.
 */
class Door(private val tell: (String, JSONObject) -> Unit) {
    private class Answer(val status: Int, val headers: Map<String, String>, val body: ByteArray)
    private val waiting = ConcurrentHashMap<String, LinkedBlockingQueue<Answer>>()
    private val count = AtomicInteger()
    private val visitors = ThreadPoolExecutor(0, 24, 30, TimeUnit.SECONDS, SynchronousQueue())
    private var server: ServerSocket? = null
    /** The port the page asked for. Nothing while the door is closed. */
    private var port: Int? = null
    private var shown = true

    fun handle(message: JSONObject) {
        if (message.optBoolean("close")) { port = null; shut(); return }
        shut()
        port = message.getInt("port")
        if (open()) tell("door", JSONObject().put("open", true)) else { port = null; tell("door", JSONObject().put("failed", true)) }
    }
    fun answer(message: JSONObject) {
        val headers = message.getJSONObject("headers")
        waiting[message.getString("id")]?.offer(Answer(message.getInt("status"), headers.keys().asSequence().associateWith(headers::getString), message.getString("body").toByteArray()))
    }
    /** A TV that shows another app takes no orders. */
    fun show(on: Boolean) {
        shown = on
        if (!on) shut() else if (port != null && server == null) open()
    }
    fun close() {
        port = null
        shut()
        visitors.shutdownNow()
    }
    private fun shut() {
        runCatching { server?.close() }
        server = null
    }
    private fun open(): Boolean {
        if (!shown) return true // later, in show()
        val socket = try { ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(port!!), 24) } } catch (_: Exception) { return false }
        server = socket
        Thread({
            while (!socket.isClosed) {
                val visitor = try { socket.accept() } catch (_: Exception) { break }
                try { visitors.execute { visitor.use { runCatching { serve(it) } } } } catch (_: Exception) { runCatching { visitor.close() } } // too many at once
            }
        }, "door").apply { isDaemon = true }.start()
        return true
    }
    private fun serve(visitor: Socket) {
        visitor.soTimeout = 10_000
        val input = BufferedInputStream(visitor.getInputStream())
        val first = line(input)?.split(' ') ?: return
        if (first.size < 3) return
        var length = 0
        var lines = 0
        while (true) {
            val header = line(input) ?: return
            if (header.isEmpty()) break
            if (++lines > 100) return
            if (header.startsWith("content-length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: return
        }
        if (first[0] !in setOf("GET", "POST") || !first[1].startsWith("/") || length !in 0..LARGEST) return write(visitor, Answer(400, emptyMap(), ByteArray(0)))
        val body = ByteArray(length)
        var at = 0
        while (at < length) at += input.read(body, at, length - at).also { if (it < 0) return }
        val id = count.incrementAndGet().toString()
        val queue = LinkedBlockingQueue<Answer>(1)
        waiting[id] = queue
        try {
            tell("door", JSONObject().put("id", id).put("method", first[0]).put("url", first[1]).put("body", String(body)))
            write(visitor, queue.poll(20, TimeUnit.SECONDS) ?: Answer(504, emptyMap(), ByteArray(0)))
        } finally { waiting.remove(id) }
    }
    private fun line(input: InputStream): String? {
        val out = StringBuilder()
        while (out.length < 8192) {
            val byte = input.read()
            if (byte < 0) return null
            if (byte == '\n'.code) return out.toString().trimEnd('\r')
            out.append(byte.toChar())
        }
        return null
    }
    private fun write(visitor: Socket, answer: Answer) {
        val head = buildString {
            append("HTTP/1.1 ${answer.status} ${if (answer.status == 200) "OK" else "Answer"}\r\n")
            answer.headers.forEach { (name, value) -> append("$name: ${value.replace(Regex("[\\r\\n]"), " ")}\r\n") }
            append("Content-Length: ${answer.body.size}\r\nConnection: close\r\n\r\n")
        }
        visitor.getOutputStream().apply { write(head.toByteArray()); write(answer.body); flush() }
    }

    companion object {
        private const val LARGEST = 4 * 1024 * 1024
        /** In the form of Node's `os.networkInterfaces()`. */
        fun addresses(): String {
            val all = JSONObject()
            runCatching {
                for (net in NetworkInterface.getNetworkInterfaces()) {
                    if (!net.isUp || net.isLoopback) continue
                    val list = JSONArray()
                    for (address in net.inetAddresses) if (address is Inet4Address) list.put(JSONObject().put("address", address.hostAddress).put("family", "IPv4").put("internal", false))
                    all.put(net.name, list)
                }
            }
            return all.toString()
        }
        fun mac(key: String, text: String): String = Mac.getInstance("HmacSHA256").run {
            // Java refuses an empty key, and a key is never empty here.
            init(SecretKeySpec(key.ifEmpty { "\u0000" }.toByteArray(), "HmacSHA256"))
            doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}
