package app.nama30.android.core

import kotlinx.serialization.Serializable
import kotlin.math.log10

@Serializable
data class Localized(val english: String = "", val persian: String = "") {
    fun value(fa: Boolean) = if (fa) persian.ifEmpty { english } else english.ifEmpty { persian }
}

@Serializable
data class Post(
    val id: String,
    val title: Localized,
    val plot: Localized = Localized(),
    val poster: String? = null,
    val cover: String? = null,
    val isSeries: Boolean = false,
    val freeStream: Boolean = false,
    val freeDownload: Boolean = false,
    val comingSoon: Boolean = false,
    val year: String = "",
    val runtime: String = "",
    val age: String = "",
    val imdb: String = "",
    val rottenTomatoes: String = "",
    val metacritic: String = "",
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val genreSlugs: List<String> = emptyList(),
    val votes: Int = 0,
    val likes: Int = 0,
    val networks: List<String> = emptyList(),
    val anime: Boolean = false,
    val imdbID: String? = null,
) {
    val metadata: String
        get() = listOfNotNull(
            imdb.ifEmpty { null }?.let { "IMDb $it" }, rottenTomatoes.ifEmpty { null }?.let { "RT $it%" },
            metacritic.ifEmpty { null }?.let { "MC $it" }, year.ifEmpty { null }, runtime.ifEmpty { null }, age.ifEmpty { null },
        ).joinToString(" · ")
    val kind get() = if (anime) "anime" else if (isSeries) "series" else "movie"
    val score get() = imdb.toDoubleOrNull() ?: 0.0
    val yearNumber get() = year.take(4).toIntOrNull() ?: 0

    /** IMDb score pulled toward average when few people voted. */
    private val fairScore get() = (votes * score + 3000 * 6.3) / (votes + 3000)
    /** The fair score plus how many 30nama members saved it. */
    val quality get() = fairScore + 0.25 * log10(1.0 + likes)
    /** What viewers and critics think together: IMDb, Rotten Tomatoes and Metacritic, then how many members saved it. */
    val acclaim: Double
        get() {
            val scores = mutableListOf(fairScore)
            rottenTomatoes.toDoubleOrNull()?.takeIf { it > 0 }?.let { scores += it / 10 }
            metacritic.toDoubleOrNull()?.takeIf { it > 0 }?.let { scores += it / 10 }
            return scores.average() + 0.5 * log10(1.0 + likes)
        }
    val bareTitle get() = title.english.replace(Regex("""\s*[(\[]?\b(19|20)\d\d[)\]]?\s*$"""), "").ifEmpty { title.english }

    companion object {
        private val imdbNumber = Regex("""tt\d{6,10}""")
        fun from(dto: J): Post? {
            val id = dto["id"].text.ifEmpty { return null }
            val poster = dto["image"]["poster"]
            val cover = dto["image"]["cover"].first("jpg", "webp").text.secureUrl
            val options = dto["options"]
            val info = dto["info"]
            val score = dto["score"]
            fun names(list: J, key: String) = list.array.map { it[key].text }.filter { it.isNotEmpty() }
            return Post(
                id = id, title = dto["title"].localized, plot = dto["plot"].localized,
                poster = poster["jpg"].first("medium", "large").text.secureUrl ?: poster["webp"].first("medium", "large").text.secureUrl,
                cover = cover?.takeIf { "none-cover_30nama" !in it.lowercase() },
                isSeries = options["is_series"].truth, freeStream = options["free_stream"].truth,
                freeDownload = options["free_download"].truth, comingSoon = options["coming_soon"].truth,
                year = info["year"].text, runtime = info["time"].first("default").text.ifEmpty { info["time"].text }, age = info["age"].text,
                imdb = score["imdb"]["score"].text, rottenTomatoes = score["rottentomatoes"]["score"].text, metacritic = score["metacritic"]["score"].text,
                genres = names(dto["genre"], "name"), cast = names(dto["cast"], "name"), genreSlugs = names(dto["genre"], "slug"),
                votes = score["imdb"]["votes"].int, likes = dto["list"]["watchlist"].int + dto["list"]["favorite"].int,
                networks = dto["network"].array.map { it.text.ifEmpty { it["name"].text } }.filter { it.isNotEmpty() },
                anime = options["title_type"].text == "anime",
                imdbID = imdbNumber.find(score["imdb"]["link"].text)?.value,
            )
        }
    }
}

@Serializable
data class Account(val id: String = "", val name: String = "", val email: String = "", val type: String = "", val expires: String = "") {
    companion object {
        fun from(dto: J): Account {
            val user = if (dto["user"].isNull) dto else dto["user"]
            return Account(user.first("user_id", "id").text, user["user_name"].text, user["user_email"].text, user["user_type"].text, user["user_expire"].text)
        }
    }
}

@Serializable
data class SessionRecord(val token: String, val account: Account, val scope: String)

@Serializable
data class ProgressRecord(
    val post: Post, val fileID: String, val season: String, val episode: String,
    val time: Double, val duration: Double, val updated: Long,
) {
    val id get() = post.id
    /** A film's credits start earlier than an episode's. */
    val finished get() = duration > 0 && time / duration >= (if (post.isSeries) 0.95 else 0.9)
    val fraction get() = if (duration > 0) (time / duration).coerceIn(0.0, 1.0) else 0.0
}

data class Category(val id: String, val name: String) {
    companion object {
        fun from(value: J): Category? = value["slug"].text.ifEmpty { null }?.let { Category(it, value["name"].text.ifEmpty { it }) }
    }
}

/** Who is watching. The first profile is the 30nama account itself, with an empty id; the others are kept on this device only. */
@Serializable
data class Profile(val id: String = "", val name: String = "", val color: String = COLORS[0]) {
    companion object {
        const val LIMIT = 6
        val COLORS = listOf("#e5173f", "#2f7df6", "#17a673", "#f08c1a", "#8b5cf6", "#e0559f", "#0fa3b1", "#6b7785")
    }
}

/** The profiles of one account on this device. */
@Serializable
data class ProfileBook(
    /** The account's own profile, once it was renamed. */
    val main: Profile? = null,
    val list: List<Profile> = emptyList(),
    val last: String = "",
    /** Somebody has chosen a profile on this device before. */
    val seen: Boolean = false,
)

@Serializable
data class DismissedPosition(val fileID: String, val time: Double)

@Serializable
data class AccountData(
    val schema: Int = 1,
    val recentSearches: List<String> = emptyList(),
    val history: Map<String, ProgressRecord> = emptyMap(),
    val serverProgress: Map<String, ProgressRecord> = emptyMap(),
    val dismissed: Set<String> = emptySet(),
    /** Where a removed title stood, so watching it further on another device brings it back. */
    val dismissedAt: Map<String, DismissedPosition> = emptyMap(),
    /** Removals 30nama has not confirmed yet. */
    val pendingDismissals: Set<String> = emptySet(),
    /** Watchlist and favorites of a profile kept on this device only, newest first. */
    val lists: Map<String, List<Post>> = emptyMap(),
)

@Serializable
data class TasteMark(
    val post: Post,
    /** 1 = like, -1 = hidden, 0 = no opinion. */
    val rating: Int = 0,
    val watched: Boolean = false, val favorite: Boolean = false, val watchlist: Boolean = false,
    val date: Long = System.currentTimeMillis(),
) {
    val empty get() = rating == 0 && !watched && !favorite && !watchlist
}

@Serializable
data class HiddenGenre(val name: String, val date: Long = System.currentTimeMillis())

@Serializable
data class TasteData(
    val marks: Map<String, TasteMark> = emptyMap(),
    /** The "pick a few titles you like" question has been answered or skipped. */
    val asked: Boolean = false,
    /** Genres hidden with "Don't Show", by identifier. Hidden titles are the marks with a rating below 0. */
    val hide: Map<String, HiddenGenre> = emptyMap(),
)

/** Why a title is not suggested. An empty genre means the title itself is hidden. */
data class Hidden(val genre: String? = null) {
    fun note(store: AppStore) = if (genre == null) store.tr("You hid this", "پنهان کرده‌اید") else store.tr("You hid $genre", "$genre را پنهان کرده‌اید")
}
