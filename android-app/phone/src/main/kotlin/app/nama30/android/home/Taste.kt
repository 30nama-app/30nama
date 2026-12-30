package app.nama30.android.home

import app.nama30.android.core.AppStore
import app.nama30.android.core.DAY
import app.nama30.android.core.Opinion
import app.nama30.android.core.Post
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.pow

object Titles {
    private val marks = Regex("""\p{Mn}+""")
    private val gaps = Regex("""[^\p{L}\p{M}\p{N}]+""")
    /** For comparing names: no accents, case or punctuation. */
    fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase().replace("&", " and ").replace(gaps, " ").trim()
    fun overlap(a: String, b: String): Double {
        val first = a.split(" ").filter { it.isNotEmpty() }.toSet()
        val second = b.split(" ").filter { it.isNotEmpty() }.toSet()
        return if (first.isEmpty() || second.isEmpty()) 0.0 else 2.0 * (first intersect second).size / (first.size + second.size)
    }
}

/** What the app has learned: how much each genre and kind of title is liked, from -1 to 1. */
class TasteProfile(store: AppStore, favorites: List<Post>) {
    class Anchor(val post: Post, val liked: Boolean)
    private class Signal(val post: Post, val weight: Double, val date: Long, val liked: Boolean)
    private val genres = mutableMapOf<String, Double>()
    val kinds = mutableMapOf<String, Double>()
    /** Titles not to suggest: watched, rated, favorites, or already started. */
    val seen = mutableSetOf<String>()
    /** Titles that say something good about the user's taste, newest first. */
    val anchors: List<Anchor>

    init {
        val now = System.currentTimeMillis()
        val signals = mutableMapOf<String, Signal>()
        for (record in store.data.history.values) {
            seen += record.id
            val days = (now - record.updated) / DAY.toDouble()
            val weight = if (record.fraction >= 0.6 || record.post.isSeries && record.fraction >= 0.3) 1.5
                else if (record.fraction < 0.1 && days > 14 && !record.post.isSeries) -0.5 else 0.3
            signals[record.id] = Signal(record.post, weight, record.updated, false)
        }
        seen += store.data.serverProgress.keys
        seen += store.taste.titles.keys // hiding says nothing about genres
        favorites.forEachIndexed { index, post ->
            seen += post.id
            signals[post.id] = Signal(post, 3.0, now - (index + 1) * 7 * DAY, true)
        }
        for ((id, mark) in store.taste.marks) {
            if (mark.rating != 0 || mark.watched || mark.favorite) seen += id
            signals[id] = when (mark.opinion) {
                Opinion.DISLIKE -> Signal(mark.post, -3.0, mark.date, false)
                Opinion.LIKE -> Signal(mark.post, 2.0, mark.date, true)
                Opinion.LOVE -> Signal(mark.post, 3.0, mark.date, true)
                null -> Signal(mark.post, max(signals[id]?.weight ?: 0.0, 1.0), mark.date, signals[id]?.liked == true)
            }
        }
        val sum = mutableMapOf<String, Double>()
        val count = mutableMapOf<String, Int>()
        val kindSum = mutableMapOf<String, Double>()
        val kindCount = mutableMapOf<String, Int>()
        for (signal in signals.values) {
            // Recent opinions count more; old ones fade but never disappear.
            val age = max(0.0, (now - signal.date) / DAY.toDouble())
            val weight = signal.weight / 3 * max(0.35, 0.5.pow(age / 180))
            for (genre in signal.post.genreSlugs) { sum.merge(genre, weight, Double::plus); count.merge(genre, 1, Int::plus) }
            kindSum.merge(signal.post.kind, weight, Double::plus)
            kindCount.merge(signal.post.kind, 1, Int::plus)
        }
        // Dividing by (n + 2) keeps one title from deciding everything.
        for ((genre, total) in sum) genres[genre] = total / (count.getValue(genre) + 2)
        for ((kind, total) in kindSum) kinds[kind] = total / (kindCount.getValue(kind) + 2)
        anchors = signals.values.filter { it.weight >= 1.5 && it.post.genreSlugs.isNotEmpty() }.sortedByDescending { it.date }.map { Anchor(it.post, it.liked) }
    }
    val ready = genres.values.any { it > 0 }
    // Nearly every title is tagged drama, so it says the least about taste.
    private fun weight(genre: String) = if (genre == "drama") 0.6 else 1.0
    fun topGenres(limit: Int, hidden: (String) -> Boolean) = genres.filter { !hidden(it.key) }.map { it.key to it.value * weight(it.key) }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenByDescending { it.first }).take(limit).map { it.first }
    fun fit(list: List<String>) = if (list.isEmpty()) 0.0 else list.sumOf { (genres[it] ?: 0.0) * weight(it) } / list.size
    fun score(post: Post, week: Int) = 1.6 * fit(post.genreSlugs) + 0.4 * (kinds[post.kind] ?: 0.0) + 0.12 * (post.quality - 7) + 0.15 * Week.random(post.id, week)
}
