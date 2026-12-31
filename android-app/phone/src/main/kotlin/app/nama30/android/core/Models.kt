package app.nama30.android.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonObject
import kotlin.math.log10

@Serializable(with = CleanTitle::class)
data class Localized(val english: String = "", val persian: String = "") {
    fun value(fa: Boolean) = if (fa) persian.ifEmpty { english } else english.ifEmpty { persian }
}
@Serializable
private class SavedTitle(val english: String = "", val persian: String = "")
/** What was saved before web codes were taken out is cleaned when it is read. */
object CleanTitle : KSerializer<Localized> {
    private val saved = SavedTitle.serializer()
    override val descriptor = saved.descriptor
    override fun serialize(encoder: Encoder, value: Localized) = encoder.encodeSerializableValue(saved, SavedTitle(value.english, value.persian))
    override fun deserialize(decoder: Decoder) = decoder.decodeSerializableValue(saved).let { Localized(it.english.unescaped, it.persian.unescaped) }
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
    /** Year, length and age rating. The scores are drawn by `ScoreBadges`. */
    fun facts(fa: Boolean): String {
        val minutes = runtime.toIntOrNull()
        val length = if (minutes == null) runtime else listOfNotNull(
            (minutes / 60).takeIf { it > 0 }?.let { "$it" + if (fa) " ساعت" else "h" }, (minutes % 60).takeIf { it > 0 }?.let { "$it" + if (fa) " دقیقه" else "m" }).joinToString(" ")
        return listOf(year, length, age).filter { it.isNotEmpty() }.joinToString(" · ")
    }
    /** Enough for a card on the TV, in 30nama's own form. `known`: identifiers of genres that this title has only by name. */
    fun card(known: Map<String, String>): JsonObject {
        val pairs = if (genreSlugs.size == genres.size) genres.zip(genreSlugs) else genres.mapNotNull { name -> known[name]?.let { name to it } }
        return obj("id" to id, "title" to obj("english" to title.english, "local" to title.persian), "info" to obj("year" to year),
            "image" to obj("poster" to obj("jpg" to obj("medium" to poster.orEmpty())), "cover" to obj("jpg" to cover.orEmpty())),
            "options" to obj("is_series" to isSeries, "title_type" to if (anime) "anime" else "", "free_stream" to freeStream, "coming_soon" to comingSoon),
            "genre" to pairs.map { obj("name" to it.first, "slug" to it.second) },
            "score" to obj("imdb" to obj("score" to imdb, "votes" to votes, "link" to imdbID?.let { "https://www.imdb.com/title/$it" }.orEmpty())))
    }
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

/** One episode's own place, and whether it was watched: an episode that is started again stays watched. Each has its own time, for the sync. */
@Serializable
data class EpisodeMark(val time: Double = 0.0, val duration: Double = 0.0, val updated: Long = 0, val watched: Boolean = false, val said: Long = 0) {
    /** The second at which it goes on. */
    val place get() = if (duration > 0 && time / duration < 0.95) time else 0.0
    val part get() = if (place > 0) place / duration else 0.0
}

data class Category(val id: String, val name: String) {
    companion object {
        fun from(value: J): Category? = value["slug"].text.ifEmpty { null }?.let { Category(it, value["name"].text.ifEmpty { it }) }
    }
}

/** Who is watching. The first profile is the 30nama account itself, with an empty id; 30nama does not know the others. */
@Serializable
data class Profile(
    val id: String = "", val name: String = "", val color: String = COLORS[0],
    /** What the same profile is called on a TV, when the two met by name. */
    val key: String? = null,
    /** When the name or the colour was last chosen. */
    val changed: Long = 0,
) {
    val mark get() = key ?: id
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
    /** Deleted profiles by their mark, and when, for a TV that still has them. */
    val gone: Map<String, Long> = emptyMap(),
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
    /** When it was removed, for a TV that still has it. */
    val dismissedOn: Map<String, Long> = emptyMap(),
    /** When each term was searched for or cleared, in small letters, so that this device and a TV can put theirs together. */
    val searchedOn: Map<String, Long> = emptyMap(),
    val clearedOn: Map<String, Long> = emptyMap(),
    /** Removals 30nama has not confirmed yet. */
    val pendingDismissals: Set<String> = emptySet(),
    /** Watchlist and favorites of a profile that 30nama does not know, newest first. */
    val lists: Map<String, List<Post>> = emptyMap(),
    /** Every episode of a series, by title and then by `Episode.key`. */
    val episodes: Map<String, Map<String, EpisodeMark>> = emptyMap(),
) {
    fun keepEpisode(id: String, key: String, mark: EpisodeMark) = copy(episodes = trimmed(episodes + (id to episodes[id].orEmpty() + (key to mark)), id))
    companion object {
        /** The titles used last stay; one title never pushes itself out. */
        fun trimmed(all: Map<String, Map<String, EpisodeMark>>, id: String = ""): Map<String, Map<String, EpisodeMark>> {
            if (all.values.sumOf { it.size } <= 4000) return all
            var left = 4000 - all[id].orEmpty().size
            return all.filterKeys { it == id } + all.entries.filter { it.key != id }.sortedByDescending { title -> title.value.values.maxOfOrNull { maxOf(it.updated, it.said) } ?: 0 }
                .filter { left -= it.value.size; left >= 0 }.associate { it.toPair() }
        }
    }
    fun keepListed(post: Post, group: String, on: Boolean): AccountData {
        val others = lists[group].orEmpty().filter { it.id != post.id }
        return copy(lists = lists + (group to if (on) listOf(post) + others else others))
    }
    /** The lists of such a profile say the same as its marks. */
    fun follow(mark: TasteMark?, post: Post): AccountData =
        listOf("favorite" to (mark?.opinion == Opinion.LOVE), "watchlist" to (mark?.watchlist == true)).fold(this) { data, (group, on) ->
            if (data.lists[group].orEmpty().any { it.id == post.id } == on) data else data.keepListed(post, group, on)
        }
}

/** What the viewer thinks of a title. There is only ever one answer. */
enum class Opinion(private val en: String, private val fa: String) {
    DISLIKE("I Don’t Like This", "دوستش ندارم"), LIKE("I Like This", "دوستش دارم"), LOVE("Love This", "عاشقشم");
    fun name(store: AppStore) = store.tr(en, fa)
}

@Serializable
data class TasteMark(
    val post: Post,
    /** 1 = like, -1 = dislike, 0 = neither. A dislike never hides a title: `TasteData.titles` does. Love is `favorite`, so it is also in 30nama's own Favorites. */
    val rating: Int = 0,
    val watched: Boolean = false, val favorite: Boolean = false, val watchlist: Boolean = false,
    val date: Long = System.currentTimeMillis(),
    /** When each part was said. A sync with the TV keeps the newest of each, so a like there does not undo a watched mark from here.
     *  Marks from before this have only `date`, which counts for what they do say. */
    val rated: Long? = null, val watchedOn: Long? = null, val listedOn: Long? = null,
) {
    class Times(val opinion: Long, val watched: Long, val watchlist: Long)
    val times get() = Times(rated ?: if (rating != 0 || favorite) date else 0, watchedOn ?: if (watched) date else 0, listedOn ?: if (watchlist) date else 0)
    /** Titles that were both liked and a favorite, from before there was one button, count as loved. */
    val opinion get() = if (rating < 0) Opinion.DISLIKE else if (favorite) Opinion.LOVE else if (rating > 0) Opinion.LIKE else null
    fun says(other: TasteMark?) = rating == (other?.rating ?: 0) && watched == (other?.watched ?: false) && favorite == (other?.favorite ?: false) && watchlist == (other?.watchlist ?: false)
    val empty get() = rating == 0 && !watched && !favorite && !watchlist
}

@Serializable
data class HiddenGenre(val name: String, val date: Long = System.currentTimeMillis())

@Serializable
data class HiddenTitle(val post: Post, val date: Long = System.currentTimeMillis())

@Serializable
data class TasteData(
    val marks: Map<String, TasteMark> = emptyMap(),
    /** The "pick a few titles you like" question has been answered or skipped. */
    val asked: Boolean = false,
    /** Hidden genres, by identifier. */
    val hide: Map<String, HiddenGenre> = emptyMap(),
    /** Hidden titles, by identifier. They have nothing to do with the opinion about a title. */
    val titles: Map<String, HiddenTitle> = emptyMap(),
    /** When a mark, a hidden genre ("g:" and its identifier) or a hidden title ("t:" and its identifier) was taken back, for a TV that still has it. */
    val off: Map<String, Long> = emptyMap(),
    /** Up to 1.9.0 a rating below 0 meant "hidden". Those titles have moved to `titles`. */
    val moved: Boolean = false,
)

/** Why a title is not shown. An empty genre means the title itself is hidden. */
data class Hidden(val genre: String? = null) {
    fun note(store: AppStore) = if (genre == null) store.tr("You hid this title", "این عنوان را پنهان کرده‌اید") else store.tr("You hid $genre", "$genre را پنهان کرده‌اید")
}
