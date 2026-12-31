package app.nama30.android.player

import app.nama30.android.core.Prefs
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Localized
import app.nama30.android.core.ProgressRecord
import app.nama30.android.core.ProviderError
import app.nama30.android.core.attempt
import app.nama30.android.core.secureUrl
import app.nama30.android.core.send
import app.nama30.media.Device
import app.nama30.media.EngineKind
import app.nama30.media.MediaRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

@Serializable
enum class AudioMix(val key: String, val label: String) { ORIGINAL("original", "Original"), STEREO("stereo", "Stereo (2ch)"), SURROUND("surround", "Surround (5.1)") }

/** "2" comes before "10". */
val natural = Comparator<String> { a, b ->
    val pieces = Regex("""\d+|\D+""")
    val x = pieces.findAll(a).map { it.value }.toList()
    val y = pieces.findAll(b).map { it.value }.toList()
    for (index in 0 until minOf(x.size, y.size)) {
        val first = x[index].toLongOrNull()
        val second = y[index].toLongOrNull()
        val order = if (first != null && second != null) first.compareTo(second) else x[index].compareTo(y[index], ignoreCase = true)
        if (order != 0) return@Comparator order
    }
    x.size - y.size
}
private fun search(pattern: String, text: String) = Regex(pattern, RegexOption.IGNORE_CASE).find(text)?.groupValues
fun readableSize(bytes: Double) = when {
    bytes >= 1e9 -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
    bytes >= 1e6 -> String.format(Locale.US, "%.0f MB", bytes / 1e6)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1e3)
}

data class MediaSource(
    val url: String,
    val height: Int = 0, val bandwidth: Int = 0, val hdr: Boolean = false, val codec: String = "", val release: String = "", val size: Double = 0.0,
    val container: String = "HLS", val adaptive: Boolean = false, val ceiling: Int = 0,
    val fileID: String = "", val season: String = "", val episode: String = "",
    val knownIncompatible: Boolean = false, val mix: AudioMix? = null, val mixGroup: String = "",
    val matchedSubtitles: Map<String, String> = emptyMap(), val downloadID: String = "", val fromDownload: Boolean = false,
    val variantUrl: String? = null,
) {
    val id get() = "$url|$ceiling"
    val local get() = url.startsWith("file:")
    val direct get() = container != "HLS"
    val name: String get() = url.substringBefore('?').substringAfterLast('/')
    val supported get() = container == "HLS" || container in FILES
    /** The device's own decoder can probably play it; otherwise VLC goes first. */
    val nativeSupported get() = supported && !knownIncompatible
    val request get() = MediaRequest(url, !direct, adaptive, ceiling, height, free = adaptive && ceiling == 0 && Prefs.startQuality == "auto")
    /** The same choice behind another link: links change each time 30nama is asked. */
    fun sameKind(other: MediaSource) = height == other.height && container == other.container && release == other.release && adaptive == other.adaptive && mix == other.mix
    fun engine(preference: String) = if (preference == "vlc" || !nativeSupported) EngineKind.VLC else EngineKind.EXO
    val label: String
        get() = listOfNotNull(
            if (height > 0) "${height}p" else "Unknown resolution", "HDR".takeIf { hdr }, codec.ifEmpty { null }, release.ifEmpty { null },
            if (direct) container else if (adaptive) "HLS Adaptive" else "HLS", mix?.label,
            if (size > 0) readableSize(size) else null, if (bandwidth > 0) String.format(Locale.US, "%.1f Mbps", bandwidth / 1e6) else null,
        ).joinToString(" · ")
    private val releaseRank get() = mapOf("Remux" to 4, "BluRay" to 3, "WEB-DL" to 2, "WEBRip" to 1)[release] ?: 0
    fun sameRendition(other: MediaSource) = mixGroup.isNotEmpty() && mixGroup == other.mixGroup && height == other.height && hdr == other.hdr && adaptive == other.adaptive

    companion object {
        val FILES = setOf("MKV", "MP4", "M4V", "MOV", "AVI")
        fun ranked(sources: List<MediaSource>, hdrEligible: Boolean = true): List<MediaSource> = sources.distinctBy { it.id }.sortedWith { a, b ->
            fun first(value: Boolean) = if (value) -1 else 1
            // At the same resolution a fixed source for the device's own decoder plays most smoothly.
            val aSmooth = a.nativeSupported && !a.adaptive
            val bSmooth = b.nativeSupported && !b.adaptive
            when {
                a.supported != b.supported -> first(a.supported)
                a.height != b.height -> b.height.compareTo(a.height)
                aSmooth != bSmooth -> first(aSmooth)
                a.hdr != b.hdr -> first(a.hdr == hdrEligible)
                a.bandwidth > 0 && b.bandwidth > 0 && a.bandwidth != b.bandwidth -> b.bandwidth.compareTo(a.bandwidth)
                a.direct != b.direct -> first(a.direct)
                a.releaseRank != b.releaseRank -> b.releaseRank.compareTo(a.releaseRank)
                a.size != b.size -> b.size.compareTo(a.size)
                a.adaptive != b.adaptive -> first(!a.adaptive)
                else -> a.id.compareTo(b.id)
            }
        }
        /** Best first, then ordered by the choice in Settings: what fits it, what does not say, and the least above it. Nothing is left out, in case the rest fails. */
        fun ordered(ranked: List<MediaSource>, choice: String): List<MediaSource> {
            // A stream that the player may lower and raise with the connection.
            if (choice == "auto") return ranked.sortedBy { if (it.adaptive && it.ceiling == 0) 0 else 1 }
            val limit = choice.toIntOrNull() ?: return ranked
            return ranked.filter { it.height in 1..limit } + ranked.filter { it.height == 0 } + ranked.filter { it.height > limit }.sortedBy { it.height }
        }
        fun preferred(ranked: List<MediaSource>, mix: AudioMix?): MediaSource? {
            val best = ranked.firstOrNull { it.supported } ?: return null
            if (mix == null) return best
            return ranked.firstOrNull { it.supported && it.sameRendition(best) && it.mix == mix } ?: best
        }
        fun from(url: String, hint: String, context: J = J.Null): MediaSource {
            val file = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            val name = try { URLDecoder.decode(file.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { file }
            val info = "$name $hint".replace(Regex("[._-]"), " ")
            fun has(pattern: String) = search("""\b($pattern)\b""", info) != null
            val height = context.first("height", "h").int.takeIf { it > 0 }
                ?: search("""\b(4320|2160|1440|1080|960|900|720|576|540|480|360|240)(?:p|\b)""", info)?.get(1)?.toInt()
                ?: if (has("4k|uhd")) 2160 else if (has("8k")) 4320 else if (has("full hd|fhd")) 1080 else 0
            val extension = file.substringAfterLast('.', "").uppercase()
            val container = if (extension in FILES) extension else "HLS"
            val sizeField = context.first("size", "file_size", "filesize", "bytes", "volume")
            val written = search("""([0-9.]+)\s*(GB|MB)""", sizeField.text)
            val numbered = search("""\bS(\d{1,2}) ?E(\d{1,3})\b""", info)
            return MediaSource(
                url = url, height = height, bandwidth = context.first("bitrate", "bandwidth").int,
                hdr = context["hdr"].truth || has("HDR(?:10)?|DV|DoVi|Dolby Vision"),
                codec = if (has("av1")) "AV1" else if (has("x264|avc|h ?264")) "H.264" else if (has("x265|hevc|h ?265")) "HEVC" else "",
                release = listOf("remux" to "Remux", "blu ?ray|bdrip|brrip" to "BluRay", "web ?dl" to "WEB-DL", "web ?rip" to "WEBRip").firstOrNull { has(it.first) }?.second.orEmpty(),
                size = sizeField.double.takeIf { it > 0 } ?: written?.let { (it[1].toDoubleOrNull() ?: 0.0) * if (it[2].uppercase() == "GB") 1_073_741_824.0 else 1_048_576.0 } ?: 0.0,
                container = container, adaptive = hint.lowercase() == "auto" || hint == "خودکار",
                fileID = context["file_id"].text, downloadID = context["id"].text,
                season = numbered?.get(1)?.toInt()?.toString() ?: context["season"].text,
                episode = numbered?.get(2)?.toInt()?.toString() ?: context["episode"].text,
                // Only flag known unsupported audio when no alternate compatible track is named.
                knownIncompatible = container != "HLS" && search("""\b(DTS|True ?HD|MLP)""", info) != null && !has("AAC|AC ?3|EAC ?3|DDP|DD|MP3|ALAC"),
                matchedSubtitles = listOf("fa" to "persian_subtitle", "en" to "english_subtitle").mapNotNull { (language, key) -> Episode.link(context[key])?.let { language to it } }.toMap(),
            )
        }
    }
}

data class Episode(
    val fileID: String = "", val postID: String = "", val season: String = "1", val number: String = "", val title: Localized = Localized(), val reportToken: String = "",
    val sources: List<MediaSource> = emptyList(), val subtitles: Map<String, String> = emptyMap(),
    val introStart: Double = 0.0, val introEnd: Double = 0.0, val recapStart: Double = 0.0, val recapEnd: Double = 0.0, val credits: Double = 0.0,
) {
    val id get() = fileID.ifEmpty { "$season:$number" }
    val label get() = label(season, number)
    /** Names an episode in `AccountData.episodes` and on the TV (tizen-app/js/progress.js). Empty without a number. */
    val key get() = tidy(number).let { if (it.isEmpty()) "" else seasonNumber(season) + "x" + (it.toIntOrNull()?.toString() ?: it) }
    fun subtitles(source: MediaSource?) = subtitles + source?.matchedSubtitles.orEmpty()
    fun sameEpisode(other: Episode) = fileID.isNotEmpty() && fileID == other.fileID || season == other.season && sameNumber(number, other.number)
    fun matches(progress: ProgressRecord) = fileID.isNotEmpty() && progress.fileID == fileID ||
        number.isNotEmpty() && sameNumber(number, progress.episode) && season == seasonNumber(progress.season) || number.isEmpty() && progress.episode.isEmpty()

    companion object {
        private val joined = Regex("""\s*[,&+\-–]\s*""")
        private fun tidy(number: String) = number.trim().let { if (it.toIntOrNull() != null) it else it.replace(joined, "–") }
        fun label(season: String, number: String) = "S" + seasonNumber(season) + " · E" + tidy(number)
        fun seasonNumber(raw: String) = Regex("""\d+""").find(raw)?.value?.toIntOrNull()?.toString() ?: "1"
        fun sameNumber(first: String, second: String): Boolean {
            val a = first.trim()
            val b = second.trim()
            return a == b || a.toIntOrNull() != null && a.toIntOrNull() == b.toIntOrNull()
        }
        private fun seconds(value: J) = if (':' in value.text) value.text.split(':').fold(0.0) { sum, part -> sum * 60 + (part.toDoubleOrNull() ?: 0.0) } else value.double
        fun link(value: J): String? {
            value.text.secureUrl?.let { return it }
            value.array.firstOrNull()?.let { return link(it) }
            return listOf("default", "file", "url", "src", "link", "m3u8", "path", "source", "vtt", "6ch", "2ch").firstNotNullOfOrNull { key ->
                value[key].takeIf { !it.isNull }?.let(::link)
            }
        }
        private fun hls(value: J): List<MediaSource> = value.array.ifEmpty { listOf(value) }.flatMap { entry ->
            val stereo = link(entry["2ch"])
            val surround = link(entry["6ch"])
            val original = link(entry.first("default", "file", "url", "src", "link", "m3u8", "path", "source"))
            val base = original ?: stereo ?: surround ?: link(entry) ?: return@flatMap emptyList()
            val choices = listOfNotNull(original?.let { it to AudioMix.ORIGINAL }, stereo?.let { it to AudioMix.STEREO }, surround?.let { it to AudioMix.SURROUND })
                .distinctBy { it.first }.ifEmpty { listOf(base to AudioMix.ORIGINAL) }
            val mixed = choices.size > 1 || original == null && (stereo != null || surround != null)
            choices.map { (url, mix) -> MediaSource.from(url, entry["label"].text, entry).let { if (mixed) it.copy(mix = mix, mixGroup = base) else it } }
        }
        private val noName = Regex("^\\s*((season|فصل)\\s*[0-9۰-۹]+\\s*[-–·:,]?\\s*)?(episode|قسمت)\\s*[0-9۰-۹]+\\s*$", RegexOption.IGNORE_CASE)
        /** "Season 3 - Episode 5" is not a name. Without it the real one from outside shows. */
        private fun real(name: String) = if (noName.matches(name)) "" else name
        fun from(dto: J): Episode {
            val info = dto["info"]
            val options = dto["options"]
            val file = dto["file"]
            val name = info.first("title", "name", "episode_name")
            return Episode(info["file_id"].text, info["post_id"].text, seasonNumber(info["season"].text), info.first("episode", "episode_number").text,
                (if (name.isNull) dto["title"] else name).localized.let { it.copy(english = real(it.english), persian = real(it.persian)) }, options["token"].text, hls(file["m3u8"]),
                listOf("en", "fa").mapNotNull { language -> link(file["subtitle"][language])?.let { language to it } }.toMap(),
                seconds(options["intro_start"]), seconds(options["intro_end"]), seconds(options["previously_start"]), seconds(options["previously_end"]), seconds(options["end"]))
        }
    }
}

class PlaybackCatalogue(val episodes: List<Episode>, val serverProgress: J = J.Null, val partial: Boolean = false, val fetched: Long = System.currentTimeMillis()) {
    /** Stream links are reused for a short time to avoid asking 30nama twice before playback. */
    val fresh get() = System.currentTimeMillis() - fetched < 300_000
    /** The names found for these episodes before; 30nama often has none. */
    fun named(old: List<Episode>): PlaybackCatalogue {
        val names = old.associate { it.key to it.title }
        return PlaybackCatalogue(episodes.map { if (it.title.value(false).isEmpty() && it.key.isNotEmpty()) it.copy(title = names[it.key] ?: it.title) else it }, serverProgress, partial, fetched)
    }

    companion object {
        fun from(stream: J, download: J, series: Boolean, partial: Boolean): PlaybackCatalogue {
            val episodes = stream["hls"].array.map(Episode::from).toMutableList()
            val files = downloads(download)
            if (series || episodes.any { it.number.isNotEmpty() } || files.any { it.episode.isNotEmpty() }) {
                for (file in files) if (file.episode.isNotEmpty()) {
                    val season = Episode.seasonNumber(file.season)
                    val index = episodes.indexOfFirst { it.season == season && Episode.sameNumber(it.number, file.episode) }
                    if (index >= 0) episodes[index] = episodes[index].let { it.copy(sources = it.sources + file) }
                    else episodes += Episode(fileID = file.fileID, season = season, number = file.episode, sources = listOf(file))
                }
            } else if (files.isNotEmpty()) {
                if (episodes.isEmpty()) episodes += Episode(fileID = files.first().fileID)
                if (episodes.size == 1) episodes[0] = episodes[0].let { it.copy(sources = it.sources + files) }
            }
            return PlaybackCatalogue(episodes.filter { it.sources.isNotEmpty() }.sortedWith(compareBy(natural, Episode::season).thenBy(natural, Episode::number)),
                stream["continue_watching"], partial)
        }
        private fun isVideo(url: String) = url.substringBefore('?').substringAfterLast('.').lowercase() in setOf("mkv", "mp4", "m4v", "mov")

        private fun downloads(root: J): List<MediaSource> {
            val sources = mutableListOf<MediaSource>()
            val seen = mutableSetOf<String>()
            val downloads = root["download"]
            fun append(entry: J, pack: J = J.Null, season: String? = null) {
                val url = Episode.link(entry["dl"]) ?: return
                if (!isVideo(url) || !seen.add(url)) return
                // 30nama places quality, size and encoder on the season pack, and subtitle and file identity on each link.
                val context = J(kotlinx.serialization.json.JsonObject((pack.fields + entry.fields).mapValues { it.value.element }))
                val hint = listOf("quality", "encoder", "label").joinToString(" ") { context[it].text } + " " + context["tags"].array.joinToString(" ") { it.text }
                val source = MediaSource.from(url, hint, context)
                // A download identifier alone is not a valid identifier for watch reports.
                sources += source.copy(season = season?.let(Episode::seasonNumber) ?: source.season, episode = entry["episode"].text.ifEmpty { source.episode },
                    fileID = entry["file_id"].text, downloadID = entry["id"].text, fromDownload = true)
            }
            downloads.array.forEach { append(it) }
            for ((key, group) in downloads.fields) for (pack in group.array) {
                val season = pack.first("season_int", "season").text.ifEmpty { key }
                pack["link"].array.forEach { append(it, pack, season) }
            }
            if (sources.isNotEmpty()) return sources
            // Some older answers have other shapes; look through them for video links.
            var count = 0
            fun walk(node: J, context: J, key: String, depth: Int) {
                if (++count >= 5000 || depth >= 10) return
                node.text.secureUrl?.let { url ->
                    if (isVideo(url) && seen.add(url)) sources += MediaSource.from(url, listOf("label", "quality", "title", "name").joinToString(" ") { context[it].text } + " " + key, context).copy(fromDownload = true)
                }
                for ((name, value) in node.fields) walk(value, node, name, depth + 1)
                for (value in node.array) walk(value, context, key, depth + 1)
            }
            walk(root, J.Null, "", 0)
            return sources
        }
    }
}

object Manifests {
    private val client = Http.open.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    suspend fun bytes(url: String, limit: Long = 1_048_576): ByteArray = withContext(Dispatchers.IO) {
        client.send(Request.Builder().url(url).build()).use { response ->
            if (response.code != 200 || !response.request.url.isHttps) throw ProviderError.Unavailable()
            val source = response.body.source()
            if (source.request(limit + 1)) throw ProviderError.InvalidResponse()
            source.readByteArray()
        }
    }
    suspend fun text(url: String) = String(bytes(url))
    fun resolve(base: String, link: String): String? = base.toHttpUrlOrNull()?.resolve(link)?.takeIf { it.isHttps }?.toString()

    fun variants(text: String, source: MediaSource, hdrEligible: Boolean): List<MediaSource> {
        val lines = text.lines().map { it.trim() }
        val requiresMaster = lines.any { line -> listOf("#EXT-X-MEDIA:", "#EXT-X-SESSION-KEY:", "#EXT-X-DEFINE:", "#EXT-X-CONTENT-STEERING:").any(line::startsWith) }
        val output = lines.mapIndexedNotNull { index, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
            val link = lines.getOrNull(index + 1)?.takeIf { it.isNotEmpty() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
            val url = resolve(source.url, link) ?: return@mapIndexedNotNull null
            val bandwidth = search("(?:[:,])BANDWIDTH=(\\d+)", line)?.get(1)?.toIntOrNull() ?: 0
            val codecs = search("CODECS=\"([^\"]+)\"", line)?.get(1)?.lowercase().orEmpty()
            source.copy(
                // Separate sound, protection and variables need the original list.
                url = if (requiresMaster) source.url else url, variantUrl = url, adaptive = requiresMaster, ceiling = if (requiresMaster) bandwidth else source.ceiling,
                height = search("RESOLUTION=\\d+x(\\d+)", line)?.get(1)?.toIntOrNull() ?: 0, bandwidth = bandwidth,
                hdr = search("VIDEO-RANGE=(PQ|HLG)", line) != null,
                codec = if ("av01" in codecs) "AV1" else if ("hvc1" in codecs || "hev1" in codecs || "dvhe" in codecs) "HEVC" else if ("avc1" in codecs) "H.264" else source.codec)
        }
        val ranked = MediaSource.ranked(output, hdrEligible)
        val best = ranked.firstOrNull() ?: return listOf(source)
        // The best adaptive entry has no limit. Lower entries state one.
        if (requiresMaster) return listOf(best.copy(ceiling = 0)) + ranked.drop(1)
        // The signed list itself may carry authorization, so keep it as an adaptive alternative.
        return ranked + best.copy(url = source.url, adaptive = true, ceiling = 0)
    }
    suspend fun inspect(sources: List<MediaSource>, hdrEligible: Boolean): List<MediaSource> = coroutineScope {
        val gate = Semaphore(6)
        val output = sources.map { source ->
            async {
                if (source.direct || source.local) return@async listOf(source)
                val text = gate.withPermit { attempt { text(source.url) } }
                if (text?.startsWith("#EXTM3U") == true) variants(text, source, hdrEligible) else listOf(source.copy(adaptive = true))
            }
        }.awaitAll().flatten()
        MediaSource.ranked(output.map { if (it.codec == "AV1" && !Device.av1) it.copy(knownIncompatible = true) else it }, hdrEligible)
    }
}

/** Finds files whose embedded release title names another episode than their link. Only the first part of a file is read. */
object EpisodeFiles {
    private val client = Http.open.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private suspend fun actual(url: String): Pair<String, String>? = attempt {
        withContext(Dispatchers.IO) {
            client.send(Request.Builder().url(url).header("Range", "bytes=0-262143").build()).use { response ->
                if (response.code != 206) return@use null
                val source = response.body.source()
                source.request(262_144)
                val bytes = source.buffer.readByteArray(minOf(source.buffer.size, 262_144))
                val text = String(CharArray(bytes.size) { index -> bytes[index].toInt().let { if (it in 32..126) it.toChar() else '\n' } })
                search("[A-Za-z0-9 ._|-]{5,}S(\\d{1,2})[ ._]?E(\\d{1,3})(?![0-9])", text)?.let { it[1].toInt().toString() to it[2].toInt().toString() }
            }
        }
    }
    suspend fun resolve(source: MediaSource, episode: Episode, all: List<Episode>): MediaSource? {
        val wanted = episode.number.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        if (!source.direct || source.local || wanted <= 0) return source
        val right = episode.season to wanted.toString()
        val actual = actual(source.url)
        if (actual == null || actual == right) return source
        fun release(value: MediaSource) = value.name.replace(Regex("(?i)S\\d{1,2}[ ._]?E\\d{1,3}"), "")
        for (candidate in all.filter { it.season == episode.season }.flatMap { it.sources }) {
            if (!candidate.direct || candidate.url == source.url || release(candidate) != release(source)) continue
            if (actual(candidate.url) == right) return source.copy(url = candidate.url, matchedSubtitles = candidate.matchedSubtitles, downloadID = candidate.downloadID)
        }
        return null
    }
}
