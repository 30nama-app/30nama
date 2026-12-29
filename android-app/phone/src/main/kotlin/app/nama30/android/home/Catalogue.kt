package app.nama30.android.home

import android.content.Context
import app.nama30.android.core.AppStore
import app.nama30.android.core.J
import app.nama30.android.core.Post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.TimeZone

/** Themes and award winners bundled with the app: the iPhone app's own file. */
class Catalogue private constructor(root: J) {
    class Theme(value: J) {
        val id = value["id"].text; val en = value["en"].text; val fa = value["fa"].text; val type = value["type"].text
        val genre = value["genre"].array.map { it.text }
        val lang = value["lang"].text; val channel = value["channel"].text; val slug = value["slug"].text
        val min = value["min"].int; val max = value["max"].int; val score = value["score"].double; val gems = value["gems"].truth
    }
    /** `honored` is the award's own year: the film year for the Oscars, the festival year for Cannes. */
    @Serializable
    data class Item(val title: String, val year: Int, val imdb: String, val honored: Int, val won: Boolean,
                    /** Who was honored for it: an actor or a director. */ val person: String = "")
    class Award(value: J) {
        val id = value["id"].text; val en = value["en"].text; val fa = value["fa"].text; val kind = value["kind"].text; val page = value["page"].text
        val items = value["items"].array.map { it.array }.filter { it.size >= 5 }.map { Item(it[0].text, it[1].int, it[2].text, it[3].int, it[4].int == 1, it.getOrNull(5)?.text.orEmpty()) }
        val series get() = kind == "series"
        /** Where it is given, and its name there. */
        val ceremony = value["in"].text; private val cat = value["cat"].text; private val catFa = value["catFa"].text
        /** The best films and series. Acting, directing and the like are read again only when they are opened. */
        val main = value["sub"].isNull
        val personal = !value["who"].isNull
        /** Festivals are listed with their winners only. */
        val hasNominees = value["wins"].isNull
        fun category(fa: Boolean) = if (fa) catFa else cat
    }
    class Ceremony(value: J) {
        val id = value["id"].text; private val en = value["en"].text; private val fa = value["fa"].text
        fun name(fa: Boolean) = if (fa) this.fa else en
    }
    @Serializable
    data class Film(val title: String, val year: Int, val imdb: String)
    /** A streaming service (with its JustWatch code) or a film studio (with its best films). */
    class Shelf(value: J) {
        val id = value["id"].text; val en = value["en"].text; val fa = value["fa"].text; val pack = value["pack"].text
        val studio = !value["items"].isNull
        val items = value["items"].array.map { it.array }.filter { it.size >= 3 }.map { Film(it[0].text, it[1].int, it[2].text) }
        val codes = value["codes"].array.map { it.text }
        fun name(fa: Boolean) = if (fa) this.fa else en
    }
    val themes = root["themes"].array.map(::Theme)
    val ceremonies = root["ceremonies"].array.map(::Ceremony)
    val awards = root["awards"].array.map(::Award)
    val mainAwards = awards.filter { it.main }
    fun awards(ceremony: String) = awards.filter { it.ceremony == ceremony }
    val services = root["services"].array.map(::Shelf)
    val studios = root["studios"].array.map(::Shelf)

    companion object {
        lateinit var shared: Catalogue
            private set
        fun open(context: Context) {
            shared = Catalogue(context.assets.open("Catalogue.json").use { J.parse(String(it.readBytes())) } ?: J.Null)
        }
    }
}

object Week {
    private fun local() = System.currentTimeMillis().let { Math.floorDiv(it + TimeZone.getDefault().getOffset(it), 1000L) }
    /** Weeks since 1970, starting on Monday. */
    val current get() = ((Math.floorDiv(local(), 86400L) + 3) / 7).toInt()
    /** Changes every two hours. */
    val slot get() = Math.floorDiv(local(), 7200L).toInt()
    val day get() = Math.floorDiv(local(), 86400L).toInt()
    /** The same 0...1 value for the same title and period. */
    fun random(text: String, seed: Int): Double {
        var hash = 2166136261u
        for (byte in "$text:$seed".toByteArray()) hash = (hash xor (byte.toInt() and 255).toUInt()) * 16777619u
        hash = hash xor (hash shr 15)
        hash *= 2246822519u
        hash = hash xor (hash shr 13)
        return hash.toDouble() / UInt.MAX_VALUE.toDouble()
    }
}

/** One filtered 30nama list. */
data class TitleQuery(val kind: String, val genres: List<String> = emptyList(), val language: String = "", val channel: String = "",
                      val from: Int = 0, val to: Int = 0, val score: Double = 0.0, val sort: String = "favorite") {
    suspend fun run(store: AppStore, page: Int, background: Boolean = false): List<Post> {
        val parameters = buildJsonObject {
            put("type", JsonArray(listOf(JsonPrimitive(kind))))
            put("stream", "true")
            if (genres.isNotEmpty()) put("genre", JsonArray(genres.map(::JsonPrimitive)))
            if (language.isNotEmpty()) put("language", language)
            if (channel.isNotEmpty()) put("channel", channel)
            if (from > 0) put("min_year", from.toString())
            if (to > 0) put("max_year", to.toString())
            if (score > 0) put("imdb_rate", number(score))
        }
        val posts = store.request("advanced_search", mapOf("parameters" to parameters.toString(), "orderby" to sort, "order" to "DESC", "page" to page.toString()),
            background = background).posts
        // 30nama ignores a filter it does not know, so check what came back.
        return posts.filter { post ->
            !post.comingSoon && post.poster != null && (if (kind == "movie") !post.isSeries else if (kind == "series") post.isSeries else post.anime) &&
                post.genreSlugs.containsAll(genres) && (channel.isEmpty() || post.networks.any { it.contains(channel, ignoreCase = true) })
        }
    }
    companion object {
        /** 7 instead of 7.0, as the other apps send it. */
        fun number(value: Double) = if (value == Math.rint(value)) JsonPrimitive(value.toInt()) else JsonPrimitive(value)
    }
}
