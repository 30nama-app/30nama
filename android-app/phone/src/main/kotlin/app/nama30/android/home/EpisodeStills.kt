package app.nama30.android.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import app.nama30.android.player.Episode
import app.nama30.android.ui.Artwork
import app.nama30.android.ui.LocalStore
import app.nama30.android.ui.Progress
import app.nama30.android.ui.Theme

class EpisodeStill(val url: String?, val name: String)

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
    private fun still(value: J): EpisodeStill {
        val name = value["name"].text
        return EpisodeStill(value["thumbnail"].text.replace(Regex("""/w\d+\.jpg$"""), "/w500.jpg").ifEmpty { null }, if (Regex("(?i)episode \\d+").matches(name)) "" else name)
    }
}

/** One episode in a list: its picture, number, name and how far you got. */
@Composable
fun EpisodeLabel(episode: Episode, still: EpisodeStill?, modifier: Modifier = Modifier, progress: Double? = null) {
    val store = LocalStore.current
    Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Artwork(still?.url, "", Modifier.size(124.dp, 70.dp).clip(RoundedCornerShape(7.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Text(episode.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            val name = episode.title.value(store.fa).ifEmpty { still?.name.orEmpty() }
            if (name.isNotEmpty()) Text(name, fontSize = 14.sp, color = Theme.quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (progress != null) Progress(progress)
        }
    }
}
