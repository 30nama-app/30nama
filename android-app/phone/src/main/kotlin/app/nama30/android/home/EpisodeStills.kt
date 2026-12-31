package app.nama30.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.EpisodeMark
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Localized
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import app.nama30.android.player.Episode
import app.nama30.android.ui.Artwork
import app.nama30.android.ui.Glyph
import app.nama30.android.ui.LocalStore
import app.nama30.android.ui.Theme

class EpisodeStill(val url: String?, val name: String, val season: Int, val episode: Int)

/**
 * Where the intro, the recap and the end credits of an episode are, for a file of which 30nama does not say so. IntroDB first, then TheIntroDB.
 * They get the IMDb number, season and episode, nothing else. Same rules as `D.skips` in tizen-app/js/discover.js.
 */
class SkipTimes(val intro: Pair<Double, Double>?, val recap: Pair<Double, Double>?, val credits: Credits? = null) {
    /** The second they start and, when something follows them, the second they stop. */
    data class Credits(val start: Double, val end: Double = 0.0, val more: Boolean = false)
    companion object {
        private val known = mutableMapOf<String, SkipTimes>()

        suspend fun find(post: Post, episodes: List<Episode>, index: Int): SkipTimes? {
            val episode = episodes.getOrNull(index)?.takeIf { post.isSeries } ?: return null
            val number = episode.number.trim().takeWhile { it.isDigit() }.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val key = "${post.id}:${episode.season}x$number"
            known[key]?.let { return it }
            val id = Trailers.imdb(post, "series") ?: return null
            val still = EpisodeStills.load(post, episodes)[index]
            val query = "?imdb_id=$id&season=${still?.season ?: episode.season.toIntOrNull() ?: 1}&episode=${still?.episode ?: number}"
            val first = attempt { Http.json("https://api.introdb.app/segments$query", 10) }
            var intro = span(first?.get("intro"))
            var recap = span(first?.get("recap"))
            var credits = tail(first?.get("outro"))
            first?.get("post_credits")?.let { if (it.array.isNotEmpty() || it["start_ms"].double > 0) credits = credits?.copy(more = true) }
            val noIntro = first?.get("no_intro")?.truth == true
            if (intro == null && !noIntro || credits == null && first?.get("no_outro")?.truth != true) {
                val second = attempt { Http.json("https://api.theintrodb.org/v4/media$query", 10) }
                if (first == null && second == null) return null
                if (!noIntro) intro = intro ?: span(second?.get("intro"))
                credits = credits ?: tail(second?.get("credits"))
                recap = recap ?: span(second?.get("recap"))
            }
            return SkipTimes(intro, recap, credits).also { known[key] = it }
        }
        /** The last part that is long enough. Its end can be missing: then the credits run to the end. */
        private fun tail(value: J?): Credits? = value?.let { it.array.ifEmpty { listOf(it) } }.orEmpty()
            .map { Credits(it["start_ms"].double / 1000, maxOf(0.0, it["end_ms"].double / 1000)) }
            .filter { it.start > 0 && (it.end <= 0 || it.end - it.start >= 5) }.maxByOrNull { it.start }
        /** One part or a list of them; the longest counts. More than five minutes is not an intro but a mistake. */
        private fun span(value: J?): Pair<Double, Double>? = value?.let { it.array.ifEmpty { listOf(it) } }.orEmpty()
            .map { maxOf(0.0, it["start_ms"].double / 1000) to it["end_ms"].double / 1000 }
            .filter { it.second - it.first in 5.0..300.0 }.maxByOrNull { it.second - it.first }
    }
}

/** Episode pictures and names from Cinemeta, by the IMDb number of the series. 30nama has no pictures of episodes. */
object EpisodeStills {
    private class Video(val season: Int, val episode: Int, val value: J)
    private val known = mutableMapOf<String, List<Video>>()

    /** One for each position in `episodes` that Cinemeta knows. */
    suspend fun load(post: Post, episodes: List<Episode>): Map<Int, EpisodeStill> {
        if (!post.isSeries || episodes.isEmpty()) return emptyMap()
        val videos = known[post.id] ?: run {
            val number = Trailers.imdb(post, "series") ?: return emptyMap()
            val value = attempt { Http.json("https://v3-cinemeta.strem.io/meta/series/$number.json") } ?: return emptyMap()
            value["meta"]["videos"].array.filter { it["season"].int > 0 }.map { Video(it["season"].int, it.first("episode", "number").int, it) }
                .sortedWith(compareBy({ it.season }, { it.episode })).also { known[post.id] = it }
        }
        val result = mutableMapOf<Int, EpisodeStill>()
        for ((season, items) in episodes.withIndex().groupBy { it.value.season.toIntOrNull() ?: 1 }) {
            val own = videos.filter { it.season == season }
            // Some long anime are one single season on 30nama and many there: count straight through.
            val through = season == 1 && items.size > own.size * 1.5
            val byNumber = own.associateBy { it.episode }
            for ((index, episode) in items) {
                val number = episode.number.trim().takeWhile { it.isDigit() }.toIntOrNull() ?: continue
                (if (through) videos.getOrNull(number - 1) else byNumber[number])?.let { result[index] = still(it.value) }
            }
        }
        return result
    }
    /** The same episodes with the names that were found, where 30nama has none. */
    fun named(episodes: List<Episode>, stills: Map<Int, EpisodeStill>) = episodes.mapIndexed { index, episode ->
        val name = stills[index]?.name.orEmpty()
        if (name.isEmpty() || episode.title.value(false).isNotEmpty()) episode else episode.copy(title = Localized(name, ""))
    }
    private fun still(value: J): EpisodeStill {
        val name = value["name"].text
        return EpisodeStill(value["thumbnail"].text.replace(Regex("""/w\d+\.jpg$"""), "/w500.jpg").ifEmpty { null }, if (Regex("(?i)episode \\d+").matches(name)) "" else name,
            value["season"].int, value.first("episode", "number").int)
    }
}

/** `here` is set for the one episode where the viewer is. One episode in a list: its picture, name and number, a tick when it was watched, and how far you got. */
@Composable
fun EpisodeLabel(episode: Episode, still: EpisodeStill?, modifier: Modifier = Modifier, mark: EpisodeMark? = null, here: String? = null) {
    val store = LocalStore.current
    Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val part = mark?.part ?: 0.0
        val watched = mark?.watched == true
        Box(Modifier.size(124.dp, 70.dp).clip(RoundedCornerShape(7.dp))) {
            Artwork(still?.url, "", Modifier.fillMaxSize().alpha(if (watched && part == 0.0) 0.45f else 1f))
            if (part > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxWidth(part.toFloat().coerceIn(0.03f, 1f)).fillMaxHeight().background(Theme.red))
            }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            val name = episode.title.value(store.fa).ifEmpty { still?.name.orEmpty() }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (name.isEmpty()) store.tr("Season", "فصل") + " " + episode.season else "\u2066" + episode.label + "\u2069", fontSize = 12.sp, color = Theme.quiet)
                if (watched) Glyph(R.drawable.ic_check, store.tr("Watched", "دیده شده"), size = 14.dp, tint = Theme.quiet)
            }
            Text(name.ifEmpty { store.tr("Episode", "قسمت") + " " + episode.number.ifEmpty { "1" } }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = if (watched && part == 0.0 && here == null) Theme.quiet else Color.Unspecified, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val left = mark?.takeIf { part > 0 }?.let { ((it.duration - it.time) / 60).toInt().coerceAtLeast(1) }
            if (here != null || left != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (here != null) Text(here, color = Theme.red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (left != null) Text(store.tr("$left min left", "$left دقیقه مانده"), color = Theme.quiet, fontSize = 12.sp)
            }
        }
    }
}
