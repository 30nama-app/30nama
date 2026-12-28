package app.nama30.android.downloads

import app.nama30.android.core.send
import app.nama30.android.player.Manifests
import app.nama30.android.player.MediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Saves one quality of a stream: every piece as a file, and playlists that point to those files. */
class HlsSaver(private val client: OkHttpClient, private val folder: File, private val progress: suspend (Double) -> Unit, private val check: () -> Unit) {
    private val pieces = LinkedHashMap<String, String>()

    private fun value(line: String, key: String) = Regex("(?:[:,])$key=(?:\"([^\"]*)\"|([^,]*))").find(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
    private fun refuseProtected(line: String) {
        val method = value(line, "METHOD")
        if (method != null && method != "NONE" && method != "AES-128" || (value(line, "KEYFORMAT") ?: "identity") != "identity") throw LinkRefused()
    }
    private fun piece(url: String): String = pieces.getOrPut(url) {
        "piece-%05d.%s".format(pieces.size, url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "bin").filter { it.isLetterOrDigit() }.take(5).ifEmpty { "bin" })
    }
    private fun local(line: String, base: String): String {
        val link = value(line, "URI") ?: return line
        val url = Manifests.resolve(base, link) ?: throw LinkRefused()
        return line.replace("URI=\"$link\"", "URI=\"${piece(url)}\"")
    }
    private fun media(text: String, base: String): String {
        if (!text.startsWith("#EXTM3U")) throw LinkRefused()
        if ("#EXT-X-ENDLIST" !in text && "#EXT-X-PLAYLIST-TYPE:VOD" !in text) throw LinkRefused() // a live stream has no end to save
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            when {
                line.startsWith("#EXT-X-KEY") -> { refuseProtected(line); local(line, base) }
                line.startsWith("#EXT-X-MAP") -> local(line, base)
                line.startsWith("#") -> line
                else -> piece(Manifests.resolve(base, line) ?: throw LinkRefused())
            }
        }
        return (if (lines.last() == "#EXT-X-ENDLIST") lines else lines + "#EXT-X-ENDLIST").joinToString("\n")
    }

    suspend fun save(source: MediaSource): File {
        val text = Manifests.text(source.url)
        val playlists = mutableMapOf<String, String>()
        if ("#EXT-X-STREAM-INF" in text) {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val wanted = source.variantUrl ?: Manifests.variants(text, source, source.hdr).firstOrNull()?.variantUrl ?: throw LinkRefused()
            val at = lines.indices.firstOrNull { index -> lines[index].startsWith("#EXT-X-STREAM-INF") && lines.getOrNull(index + 1)?.let { Manifests.resolve(source.url, it) } == wanted } ?: throw LinkRefused()
            val groups = listOf("AUDIO", "SUBTITLES", "CLOSED-CAPTIONS").mapNotNull { type -> value(lines[at], type)?.let { type to it } }
            val master = mutableListOf("#EXTM3U")
            for (line in lines) {
                if (line.startsWith("#EXT-X-SESSION-KEY")) refuseProtected(line)
                if (line.startsWith("#EXT-X-DEFINE")) throw LinkRefused()
                if (!line.startsWith("#EXT-X-MEDIA:") || (value(line, "TYPE") to value(line, "GROUP-ID")) !in groups) continue
                val link = value(line, "URI")
                if (link == null) { master += line; continue }
                val url = Manifests.resolve(source.url, link) ?: throw LinkRefused()
                val name = "track-${playlists.size}.m3u8"
                playlists[name] = media(Manifests.text(url), url)
                master += line.replace("URI=\"$link\"", "URI=\"$name\"")
            }
            playlists["video.m3u8"] = media(Manifests.text(wanted), wanted)
            master += lines[at]
            master += "video.m3u8"
            playlists["index.m3u8"] = master.joinToString("\n")
        } else playlists["index.m3u8"] = media(text, source.url)

        withContext(Dispatchers.IO) {
            folder.mkdirs()
            // Pieces of an earlier try are kept only when the stream is still the same.
            val mark = File(folder, "pieces.txt")
            val names = pieces.keys.joinToString("\n") { it.substringBefore('?').substringAfterLast('/') }.hashCode().toString() + ":" + pieces.size
            if (!mark.exists() || mark.readText() != names) folder.listFiles { file -> file.name.startsWith("piece-") }?.forEach { it.delete() }
            mark.writeText(names)
        }
        val done = AtomicInteger()
        val gate = Semaphore(4)
        coroutineScope {
            pieces.entries.map { (url, name) ->
                async(Dispatchers.IO) {
                    gate.withPermit { if (!File(folder, name).exists()) fetch(url, name) }
                    val count = done.incrementAndGet()
                    if (count % 5 == 0 || count == pieces.size) progress(count.toDouble() / pieces.size)
                }
            }.awaitAll()
        }
        return withContext(Dispatchers.IO) {
            playlists.forEach { (name, body) -> File(folder, name).writeText(body) }
            File(folder, "index.m3u8")
        }
    }
    private suspend fun fetch(url: String, name: String) {
        check()
        if (folder.usableSpace < 100_000_000) throw NoSpace()
        val part = File(folder, "$name.part")
        client.send(Request.Builder().url(url).build()).use { response ->
            if (response.code >= 500 || response.code == 429) throw IOException("HTTP ${response.code}")
            if (response.code !in 200..299 || "text/html" in response.header("Content-Type").orEmpty()) throw LinkRefused()
            val length = response.body.contentLength()
            part.outputStream().use { response.body.byteStream().copyTo(it, 64 * 1024) }
            if (length > 0 && part.length() != length) throw IOException("Incomplete")
        }
        if (!part.renameTo(File(folder, name))) throw IOException("Could not finish the file")
    }
}
