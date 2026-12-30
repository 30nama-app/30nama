package app.nama30.android.home

import android.content.Context
import app.nama30.android.core.DAY
import app.nama30.android.core.Files
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.util.Calendar
import java.util.GregorianCalendar

/** What an awards page shows: one award, one year, or all of them, with the Advanced Search filters on top. */
data class AwardQuery(
    /** Empty for all main awards. */
    val award: String = "",
    /** 0 for every year. */
    val year: Int = 0,
    val winners: Boolean = false, val type: String = "", val genre: String = "", val score: Double = 0.0, val decade: Int = 0,
) {
    /** Genre, score and the finer types are only known to 30nama; the rest is in the lists. */
    val asksPosts get() = genre.isNotEmpty() || score > 0 || type !in listOf("", "movie", "series")
    fun matches(post: Post) = (type.isEmpty() || (if (type == "movie") !post.isSeries else if (type == "series") post.isSeries else post.kind == type)) &&
        (genre.isEmpty() || genre in post.genreSlugs) && post.score >= score
}

/**
 * Keeps awards and studio films current. The bundled lists go up to `known`; later winners and nominees come from
 * Wikipedia's award tables and new studio films from Wikidata, a few at a time in the background. No account detail is sent.
 */
object News {
    data class Nominee(val title: String, val year: Int, val series: Boolean, val imdb: String, val honored: Int, val won: Boolean, val person: String = "", val count: Int = 1)
    @Serializable private data class AwardBlock(val date: Long, val items: List<Catalogue.Item>)
    @Serializable private data class FilmBlock(val date: Long, val items: List<Catalogue.Film>)
    @Serializable private data class Saved(val awards: Map<String, AwardBlock> = emptyMap(), val studios: Map<String, FilmBlock> = emptyMap())

    private const val KNOWN = 2025
    private var saved = Saved()
    private val merged = mutableMapOf<String, List<Catalogue.Item>>()
    private lateinit var file: File
    val thisYear get() = GregorianCalendar().get(Calendar.YEAR)
    fun open(context: Context) {
        file = File(context.cacheDir, "award-news.json")
        saved = Files.read(file, Saved.serializer()) ?: Saved()
    }

    // Reading the lists

    /** Bundled entries plus what was read later, newest year first, winners first. */
    private fun entries(award: Catalogue.Award): List<Catalogue.Item> = merged.getOrPut(award.id) {
        val new = saved.awards[award.id]?.items.orEmpty()
        if (new.isEmpty()) return@getOrPut award.items
        val list = award.items.toMutableList()
        fun key(item: Catalogue.Item) = "${item.honored}" + Titles.plain(item.title) + Titles.plain(item.person)
        val at = mutableMapOf<String, Int>()
        list.forEachIndexed { index, item -> if (item.honored >= KNOWN - 1) at[key(item)] = index }
        for (item in new) {
            val index = at[key(item)]
            if (index != null) { if (item.won) list[index] = list[index].copy(won = true) }
            else {
                at[key(item)] = list.size
                list += Catalogue.Item(item.title, if (award.series) 0 else item.honored, "", item.honored, item.won, item.person)
            }
        }
        list.sortedWith(compareByDescending<Catalogue.Item> { it.honored }.thenByDescending { it.won })
    }
    private fun nominee(item: Catalogue.Item, award: Catalogue.Award) = Nominee(item.title, item.year, award.series, item.imdb, item.honored, item.won, item.person)
    /** Everything nominated in one year (0 for all years), winners first; each title once. */
    fun nominees(year: Int): List<Nominee> {
        val list = LinkedHashMap<String, Nominee>()
        for (award in Catalogue.shared.mainAwards) for (item in entries(award)) if (year == 0 || item.honored == year) {
            val key = Titles.plain(item.title) + (if (award.series) "|s" else "") + (if (year == 0 && !award.series) "|${item.year / 3}" else "")
            val old = list[key]
            list[key] = old?.copy(won = old.won || item.won, count = old.count + 1, imdb = old.imdb.ifEmpty { item.imdb }) ?: nominee(item, award)
        }
        return list.values.sortedWith(compareByDescending<Nominee> { if (year == 0) it.honored else 0 }.thenByDescending { it.won }.thenByDescending { it.count })
    }
    fun titles(query: AwardQuery): List<Nominee> {
        val award = Catalogue.shared.awards.firstOrNull { it.id == query.award }
        val list = if (award == null) nominees(query.year) else entries(award).filter { query.year == 0 || it.honored == query.year }.map { nominee(it, award) }
        return list.filter { item ->
            val year = if (item.year > 0) item.year else item.honored
            (!query.winners || item.won) && (query.type != "movie" || !item.series) && (query.type != "series" || item.series) &&
                (query.decade == 0 || year in query.decade..query.decade + 9)
        }
    }
    data class Row(val id: String, val item: Nominee, val people: List<String> = emptyList())
    /** Each title once, with who was honored for it and when: a series often stands for several people. */
    fun rows(query: AwardQuery): List<Row> {
        val rows = LinkedHashMap<String, Row>()
        for (item in titles(query)) {
            val key = Titles.plain(item.title) + if (item.series) "|s" else "|${if (item.year > 0) item.year else item.honored}"
            val row = rows[key] ?: Row(key, item)
            rows[key] = row.copy(item = if (row.item.imdb.isEmpty()) row.item.copy(imdb = item.imdb) else row.item,
                people = if (item.person.isEmpty()) row.people else row.people + "${item.person} · ${item.honored}")
        }
        return rows.values.toList()
    }
    /** The years with enough nominees for a row; for one award, every year it has. */
    fun years(id: String = ""): List<Int> {
        val count = mutableMapOf<Int, Int>()
        for (award in Catalogue.shared.awards) if (if (id.isEmpty()) award.hasNominees && award.main else award.id == id)
            for (item in entries(award)) if (id.isNotEmpty() || !item.won) count.merge(item.honored, 1, Int::plus)
        return count.filter { id.isNotEmpty() || it.key >= 1990 && it.value >= 8 }.keys.sortedDescending()
    }
    /** Another year every day, in an order that visits all of them. */
    val yearOfDay: Int
        get() {
            val years = years()
            if (years.isEmpty()) return 0
            val round = Week.day / years.size
            return years.sortedBy { Week.random("y$it", round) }[Week.day % years.size]
        }
    /** Films of a studio newer than the bundled list. */
    fun films(studio: Catalogue.Shelf) = saved.studios[studio.id]?.items.orEmpty()

    // Staying current

    private fun old(date: Long?, days: Int = 7) = date == null || System.currentTimeMillis() - date > days * DAY
    /** At most `limit` old pages are read again each time Home loads. */
    suspend fun refresh(limit: Int, studios: List<Catalogue.Shelf>) {
        var left = limit
        for (award in Catalogue.shared.mainAwards) if (left > 0 && old(saved.awards[award.id]?.date)) {
            left--
            update(award)
        }
        for (studio in studios) if (left > 0 && old(saved.studios[studio.id]?.date, 14)) {
            left--
            val films = attempt { read(studio) } ?: continue
            saved = saved.copy(studios = saved.studios + (studio.id to FilmBlock(System.currentTimeMillis(), films)))
            Files.write(file, Saved.serializer(), saved)
        }
    }
    private suspend fun update(award: Catalogue.Award) {
        val items = attempt { read(award) } ?: return
        saved = saved.copy(awards = saved.awards + (award.id to AwardBlock(System.currentTimeMillis(), items)))
        merged.clear()
        Files.write(file, Saved.serializer(), saved)
    }
    /** Reads the later winners of an award that was just opened, at most once a week. Says whether the list changed. */
    suspend fun opened(id: String): Boolean {
        val award = Catalogue.shared.awards.firstOrNull { it.id == id }?.takeIf { old(saved.awards[id]?.date) } ?: return false
        val before = entries(award)
        update(award)
        return entries(award) != before
    }
    private suspend fun json(base: String, query: Map<String, String>): J {
        val url = base.toHttpUrl().newBuilder().apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        return Http.json(url.toString(), 30)
    }
    private suspend fun wiki(page: String) = json("https://en.wikipedia.org/w/api.php",
        mapOf("action" to "parse", "prop" to "text", "redirects" to "1", "format" to "json", "formatversion" to "2", "page" to page))["parse"]["text"].text
    private suspend fun read(award: Catalogue.Award): List<Catalogue.Item> {
        val year = thisYear
        val page = wiki(award.page).let { if (award.id == "venice-director") it.substringBefore("id=\"Defunct") else it } // older prizes of the same name
        var items = withContext(Dispatchers.Default) { AwardTables.rows(page, people = award.personal).filter { it.honored >= KNOWN } }
        if (!award.hasNominees || award.id == "cannes") items = items.map { it.copy(won = true) } // a page of winners only
        if (award.id == "cannes") attempt { wiki("$year Cannes Film Festival") }?.let { festival ->
            items = items + withContext(Dispatchers.Default) { AwardTables.rows(AwardTables.competition(festival), year) }.map { it.copy(won = false) }
        }
        return items
    }
    private suspend fun read(studio: Catalogue.Shelf): List<Catalogue.Film> {
        if (studio.codes.isEmpty()) return emptyList()
        val codes = studio.codes.joinToString(" ") { "wd:$it" }
        val made = if (studio.id == "a24") "wdt:P272|wdt:P750" else "wdt:P272"
        val query = "SELECT ?i ?t (MIN(YEAR(?d)) AS ?y) WHERE{VALUES ?c{$codes} ?f $made ?c; wdt:P345 ?i; wdt:P577 ?d. FILTER(?d>=\"${KNOWN + 1}-01-01T00:00:00Z\"^^xsd:dateTime && ?d<=NOW()) ?f rdfs:label ?t FILTER(lang(?t)=\"en\")} GROUP BY ?i ?t LIMIT 60"
        val have = studio.items.map { it.imdb }.toSet()
        return json("https://query.wikidata.org/sparql", mapOf("format" to "json", "query" to query))["results"]["bindings"].array
            .map { Catalogue.Film(it["t"]["value"].text, it["y"]["value"].int, it["i"]["value"].text) }.filter { it.imdb !in have }
    }
}

/** Reads titles, years and winners out of Wikipedia's award tables. */
object AwardTables {
    private val yearPattern = Regex("""\b(19|20)\d\d\b""")
    private val colour = Regex("""background(-color)?:\s*#?(FAEB86|B0C4DE|EEDD82)""", RegexOption.IGNORE_CASE)
    private val heading = Regex("^(main |in |feature film |official )*competition", RegexOption.IGNORE_CASE)

    private val head = Regex("""<th[\s\S]*?</th>""")
    private val dated = Regex("""^(19|20)\d\d""")
    private val spans = Regex("""^[^>]*rowspan="?(\d+)""")

    /**
     * `year` is given for a festival's own page, which lists titles without years.
     * With `people`, the first cell of a row names the person, also for the rows it spans.
     */
    fun rows(html: String, year: Int? = null, people: Boolean = false): List<Catalogue.Item> {
        val result = mutableListOf<Catalogue.Item>()
        for (table in if (year == null) tables(html) else listOf(html.replace("<li", "<tr"))) {
            if (people && !plain(head.find(table)?.value.orEmpty()).startsWith("year", true)) continue // tables of records
            var current = year ?: 0
            var person = ""
            var span = 0
            for (row in table.split("<tr").drop(1)) {
                val start = listOf(row.indexOf("<i>"), row.indexOf("<i ")).filter { it >= 0 }.minOrNull() ?: -1
                val end = if (start < 0) -1 else row.indexOf("</i>", start).let { if (it < 0) -1 else it + 4 }
                val before = if (start >= 0 && end >= 0) row.substring(0, start) else row
                if (year == null) yearPattern.find(plain("<$before"))?.let { current = it.value.toInt() }
                if (people) {
                    val cells = before.split("<td").drop(1).let { if (start >= 0 && end >= 0) it.dropLast(1) else it }.filterNot { dated.containsMatchIn(plain("<td$it")) }
                    if (span > 0) span--
                    else if (cells.isNotEmpty()) {
                        person = plain("<td" + cells[0]).trimEnd(' ', '‡', '†', '*', '§', '#', '^')
                        span = (spans.find(cells[0])?.groupValues?.get(1)?.toIntOrNull() ?: 1) - 1
                    }
                }
                if (start < 0 || end < 0 || current <= 0) continue
                val cell = row.substring(start, end)
                val title = plain(cell).ifEmpty { continue }
                // Winners have a coloured background or bold text.
                val bold = before.lastIndexOf("<b>").let { it >= 0 && it > before.lastIndexOf("</b>") }
                result += Catalogue.Item(title, 0, "", current, colour.containsMatchIn(before) || bold || "<b>" in cell, person)
            }
        }
        return result
    }
    /** The longest "Competition" part of a festival page. */
    fun competition(html: String): String {
        var best = ""
        var most = 0
        for (part in html.split(Regex("<h[2345](?=[ >])")).drop(1)) {
            val count = part.split("<i").size
            if (count > most && heading.containsMatchIn(plain("<" + part.substringBefore("</h", "")))) { most = count; best = part }
        }
        return best
    }
    private fun tables(html: String): List<String> {
        val result = mutableListOf<String>()
        var from = 0
        while (true) {
            val open = html.indexOf("<table", from)
            val tag = if (open < 0) -1 else html.indexOf('>', open)
            if (tag < 0) break
            if ("wikitable" !in html.substring(open, tag)) { from = tag + 1; continue }
            val close = html.indexOf("</table>", tag)
            if (close < 0) break
            from = close + 8
            result += html.substring(open, from)
        }
        return result
    }
    fun plain(html: String): String {
        val text = html.replace(Regex("""<sup[\s\S]*?</sup>"""), "").replace(Regex("<[^>]+>"), "")
            .replace(Regex("&#(x?)([0-9a-fA-F]+);")) { match ->
                val code = match.groupValues[2].toIntOrNull(if (match.groupValues[1].isEmpty()) 10 else 16)
                if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
            }
        return listOf("&nbsp;" to " ", "&quot;" to "\"", "&lt;" to "<", "&gt;" to ">", "&amp;" to "&").fold(text) { sum, (name, value) -> sum.replace(name, value) }
            .split(Regex("[\\s\\u00A0]+")).filter { it.isNotEmpty() }.joinToString(" ")
    }
}
