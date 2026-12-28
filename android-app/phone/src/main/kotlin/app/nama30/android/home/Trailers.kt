package app.nama30.android.home

import android.net.Uri
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs

/**
 * Official trailers. The IMDb number of a title is looked up in Stremio's public Cinemeta list; YouTube then says who
 * uploaded each video, and only official ones count. Same rules as tizen-app/js/trailer.js. No account detail is sent.
 */
object Trailers {
    private val known = mutableMapOf<String, String>()
    private const val STUDIOS = """warner|universal|netflix|\bhbo\b|\bmax\b|marvel|sony|paramount|20th century|disney|\ba24\b|\bneon\b|lionsgate|focus features|searchlight|\bmgm\b|amazon|prime video|apple tv|hulu|\bamc\b|\bfx\b|crunchyroll|\bbbc\b|showtime|peacock|starz|magnolia|\bifc\b|studiocanal|path[eé]|miramax|\bdc\b|pixar|dreamworks|illumination|funimation|aniplex|\bviz\b|syfy|\btoho\b|yash raj|\bcbs\b|\bnbc\b|\babc\b|\bitv\b|channel 4|madman|gkids|roadside|bleecker|\bstx"""

    private suspend fun json(url: String): J? = attempt { Http.json(url, 10) }
    private fun has(text: String, pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(text)
    private fun plain(text: String) = text.lowercase().replace("&", " and ").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** The YouTube number of the best official trailer. */
    suspend fun find(post: Post): String? {
        known[post.id]?.let { return it.ifEmpty { null } }
        val type = if (post.isSeries) "series" else "movie"
        val id = imdb(post, type) ?: return null
        val meta = json("https://v3-cinemeta.strem.io/meta/$type/$id.json") ?: return null
        val videos = meta["meta"]["trailers"].array.map { it["source"].text }.filter { has(it, """^[\w-]{11}$""") }.distinct().take(8)
        val best = coroutineScope {
            videos.mapIndexed { index, video ->
                async {
                    // No answer: removed, private or not allowed in other apps.
                    val info = json("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$video")
                    video to if (info == null) 0.0 else score(info["title"].text, info["author_name"].text, index)
                }
            }.awaitAll()
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        known[post.id] = best.orEmpty()
        return best
    }
    /** The IMDb number 30nama gives, else the title with the same name and year. */
    suspend fun imdb(post: Post, type: String): String? {
        post.imdbID?.let { return it }
        val name = post.bareTitle
        val year = post.yearNumber
        if (plain(name).isEmpty() || year <= 0) return null
        val found = json("https://v3-cinemeta.strem.io/catalog/$type/top/search=${Uri.encode(name)}.json") ?: return null
        return found["metas"].array.firstOrNull {
            plain(it["name"].text) == plain(name) && abs((it["releaseInfo"].text.take(4).toIntOrNull() ?: 0) - year) <= 1 && has(it["id"].text, """^tt\d+$""")
        }?.get("id")?.text
    }
    private fun score(title: String, author: String, index: Int): Double {
        val official = has(title, "official")
        val studio = has(author, STUDIOS)
        if (!official && !studio || has("$title $author", "fan[- ]?made|reaction|concept|parody")) return 0.0
        var score = -0.1 * index
        if (has(title, "trailer")) score += 3
        if (official) score += 2
        if (studio) score += 3
        if (has(title, "teaser")) score -= 1
        if (has(title, """(trailer\s*#?|#)\s*[2-9]\b""")) score -= 0.5
        if (has(title, """season\s*([2-9]|\d\d)""")) score -= 2
        if (has(title, """sign language|audio descri|\bspot\b|\bclip\b|featurette|behind the scenes|review|tickets|encore|re-?release|b&w|policy|anniversary|restor(ed|ation)|remaster""")) score -= 4
        return score
    }
}
