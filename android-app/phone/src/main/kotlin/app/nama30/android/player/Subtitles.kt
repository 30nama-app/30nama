package app.nama30.android.player

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

class SubtitleCue(val start: Double, val end: Double, val text: String) {
    companion object {
        fun parse(input: String): List<SubtitleCue> {
            val text = input.replace("\r\n", "\n").replace("\r", "\n").replace("\uFEFF", "").replace(Regex("""\n[ \t]*\n+"""), "\n\n")
            val cues = text.split("\n\n").mapNotNull { block ->
                val lines = block.split("\n")
                val index = lines.indexOfFirst { "-->" in it }
                if (index < 0) return@mapNotNull null
                val times = lines[index].split("-->")
                val start = timestamp(times[0]) ?: return@mapNotNull null
                val end = times.getOrNull(1)?.trim()?.split(Regex("""\s+"""))?.firstOrNull()?.let(::timestamp) ?: return@mapNotNull null
                val words = lines.drop(index + 1).joinToString("\n").replace(Regex("""<[^>]+>|\{\\an?\d+\}"""), "")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&lrm;", "").replace("&rlm;", "").replace("&amp;", "&").trim()
                if (end <= start || words.isEmpty()) null else SubtitleCue(start, end, words)
            }
            return correctDirection(cues).sortedBy { it.start }
        }
        fun text(data: ByteArray): String? {
            fun read(charset: Charset) = try {
                charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString()
            } catch (_: Exception) { null }
            read(Charsets.UTF_8)?.let { return it }
            if (data.size > 1 && (data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte() || data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte())) return read(Charsets.UTF_16)
            return try { String(data, Charset.forName("windows-1256")) } catch (_: Exception) { null }
        }
        private fun timestamp(value: String): Double? {
            val parts = value.trim().replace(",", ".").split(":").map { it.toDoubleOrNull() ?: return null }
            if (parts.size !in 2..3 || parts.any { it < 0 || !it.isFinite() }) return null
            return parts.fold(0.0) { sum, part -> sum * 60 + part }
        }

        // Adapted from thesaikodelik/30nama-apps (MIT), Core/Subtitles.swift.
        // Detects old subtitles whose punctuation was typed for a left-to-right player.
        private fun correctDirection(cues: List<SubtitleCue>): List<SubtitleCue> {
            fun rtl(line: String) = line.any { it.code in 0x0590..0x08FF || it.code in 0xFB1D..0xFDFF || it.code in 0xFE70..0xFEFC }
            val persian = cues.any { cue -> cue.text.any { it in "پچژگ" } }
            val lines = cues.flatMap { it.text.split("\n") }.filter(::rtl)
            if (lines.isEmpty()) return cues
            val punctuation = ".!?…:"
            val leading = lines.count { line -> line.trim().firstOrNull()?.let { it in punctuation } == true }
            val trailing = lines.count { line -> line.trim().lastOrNull()?.let { it in punctuation } == true }
            val isolate = if (leading > trailing) "\u2066" else "\u2067"
            return cues.map { cue ->
                SubtitleCue(cue.start, cue.end, cue.text.split("\n").joinToString("\n") { line ->
                    if (!rtl(line)) line else isolate + (if (persian) line.replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک') else line) + "\u2069"
                })
            }
        }
    }
}

class SubtitleTrack(private val cues: List<SubtitleCue> = emptyList()) {
    private val latestEnds = DoubleArray(cues.size).also { ends -> cues.forEachIndexed { index, cue -> ends[index] = maxOf(cue.end, if (index > 0) ends[index - 1] else 0.0) } }
    val isEmpty get() = cues.isEmpty()
    fun textAt(time: Double): String {
        var lower = 0
        var upper = cues.size
        while (lower < upper) {
            val middle = (lower + upper) / 2
            if (cues[middle].start <= time) lower = middle + 1 else upper = middle
        }
        var index = lower - 1
        while (index >= 0 && latestEnds[index] > time) {
            if (cues[index].end > time) return cues[index].text
            index--
        }
        return ""
    }
}
