package app.nama30.android.home

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.core.AppStore
import app.nama30.android.core.DAY
import app.nama30.android.core.Files
import app.nama30.android.core.Http
import app.nama30.android.core.J
import app.nama30.android.core.Localized
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import app.nama30.android.ui.Screen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.GregorianCalendar
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

class DiscoverRow(val id: String, val title: Localized, val posts: List<Post>, val more: Screen? = null)
class HeroSlide(val id: String, val label: Localized, val post: Post)
/** `notes`: lines to show under a title. */
class Found(val posts: List<Post>, val more: Boolean, val notes: Map<String, List<String>> = emptyMap())

/**
 * Builds the changing part of Home. Lists are kept on disk for the week, so Home opens at once and only
 * a new week (or a new day, for trending and this month) asks 30nama again.
 */
object Discover {
    var rows by mutableStateOf(emptyList<DiscoverRow>())
        private set
    var heroes by mutableStateOf(emptyList<HeroSlide>())
        private set

    @Serializable private data class Entry(val date: Long, val posts: List<Post>)
    @Serializable private data class Match(val date: Long, val post: Post? = null)
    @Serializable private class Cache(
        var week: Int = 0, var slot: Int = 0, var lists: Map<String, Entry> = emptyMap(), var found: Map<String, Match> = emptyMap(),
        /** The carousel's titles by slide for these two hours, and the ones before, which are not repeated. */
        var heroes: Map<String, String> = emptyMap(), var lastHeroes: List<String> = emptyList(),
        /** Raised when titles are looked up in a better way: what was not found before is then asked for again. */
        var looked: Int = 0)
    private const val LOOKUP = 2
    private class Allowed(val genres: Set<String>, val languages: Set<String>, val channels: Set<String>)
    class Listed(val title: String, val year: Int, val series: Boolean, val imdb: String)
    private class Chart(val date: Long, val series: List<Listed>, val movies: List<Listed>)

    private lateinit var folder: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cache = Cache()
    private var language = ""
    private var home = J.Null
    private var task: Job? = null
    private var again = false
    private var allowed: Allowed? = null
    private var failures = 0
    private var builtSlot = 0
    private val charts = mutableMapOf<String, Chart>()
    private const val PICKS = 14
    private const val KEEP = 40
    private const val THEMES = 6
    private const val STUDIOS = 4
    private fun now() = System.currentTimeMillis()
    private val file get() = File(folder, "discover-$language.json")
    fun open(context: Context) { folder = context.cacheDir }

    /** Every two hours the same lists give other titles, and lists of a new day are fetched. */
    fun turnIfDue(store: AppStore) { if (language.isNotEmpty() && builtSlot != Week.slot) start(store, J.Null) }

    /** Shows what is known at once, then fills in the rest without blocking Home. */
    /** A new like, favorite, watched mark or hidden title counts at once. */
    fun tasteChanged(store: AppStore, home: J) {
        cache.heroes -= "picks"
        start(store, home)
    }
    /** Somebody else is watching: their own pick, from the lists that are already here. */
    fun profileChanged() { cache.heroes -= "picks"; rows = emptyList(); heroes = emptyList() }
    fun start(store: AppStore, home: J) {
        if (!home.isNull) this.home = home
        prepare(store)
        if (cache.week != Week.current) {
            cache.week = Week.current
            cache.lists = cache.lists.filter { (key, entry) ->
                key.startsWith("month:$month:") || key.startsWith("favorites:") || key.startsWith("watchlist:") ||
                    key.startsWith("service:") && now() - entry.date < 21 * DAY // stays up until its next list is ready
            }
            cache.found = cache.found.filter { now() - it.value.date < (if (it.value.post == null) 7 else 60) * DAY }
        }
        rebuild(store)
        if (task != null) { again = true; return }
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { do { again = false; load(store) } while (again) }
        task = job
        job.invokeOnCompletion { scope.launch { if (task === job) task = null } }
        job.start()
    }
    private fun prepare(store: AppStore) {
        if (language == store.language) return
        task?.cancel()
        task = null
        language = store.language
        cache = Files.read(file, Cache.serializer()) ?: Cache()
        if (cache.looked != LOOKUP) { cache.found = cache.found.filterValues { it.post != null }; cache.looked = LOOKUP }
    }

    // Loading

    private val month get() = GregorianCalendar().let { "${it.get(Calendar.YEAR)}-${it.get(Calendar.MONTH) + 1}" }
    private val year get() = News.thisYear
    /** In January and February "this year" still includes last year's titles. */
    private val season get() = year - if (GregorianCalendar().get(Calendar.MONTH) < 2) 1 else 0
    private fun fresh(key: String, age: Long) = cache.lists[key]?.let { now() - it.date < age } == true
    private fun save() = Files.write(file, Cache.serializer(), Cache(cache.week, cache.slot, cache.lists, cache.found, cache.heroes, cache.lastHeroes, cache.looked))
    private var saving: Job? = null
    /** Once for many titles that come in one by one. */
    private fun saveSoon() {
        if (saving?.isActive == true) return
        saving = scope.launch { delay(2000); save() }
    }

    /** Runs one list. Two failures in a row end this round; the rest is tried the next time Home opens. */
    private suspend fun step(key: String, store: AppStore, age: Long = 8 * DAY, work: suspend () -> List<Post>) {
        if (failures >= 2 || fresh(key, age)) return
        try {
            val posts = work()
            failures = 0
            cache.lists += key to Entry(now(), posts.distinctBy { it.id }.take(KEEP))
            rebuild(store)
            save()
        } catch (error: CancellationException) { throw error } catch (_: Exception) { failures++ }
    }
    private suspend fun page(query: TitleQuery, store: AppStore, page: Int) =
        query.run(store, page, background = true).ifEmpty { if (page > 1) query.run(store, 1, background = true) else emptyList() }
    /** Two pages when one is short, so a list lasts the week. */
    private suspend fun twoPages(query: TitleQuery, store: AppStore, number: Int): List<Post> {
        val posts = page(query, store, number)
        return if (posts.size in 8..31) posts + attempt { query.run(store, number + 1, background = true) }.orEmpty() else posts
    }

    private suspend fun load(store: AppStore) {
        failures = 0
        val week = Week.current
        if (!store.onDeviceOnly) store.session?.scope?.let { account ->
            for ((key, group) in listOf("favorites" to "favorite", "watchlist" to "watchlist")) step("$key:$account", store, DAY) {
                store.request("user_list", mapOf("action" to "list", "group" to group, "orderby" to "add_list", "order" to "DESC", "page" to "1"), background = true).posts
            }
        }
        for ((kind, from) in listOf("movie" to season, "series" to 0)) {
            val key = "month:$month:$kind"
            step(key, store, DAY) {
                // Added to over the month, so the row grows into the best of everything that arrived.
                var pool = cache.lists[key]?.posts.orEmpty()
                for (number in 1..3) {
                    val posts = TitleQuery(kind, from = from, sort = "update").run(store, number, background = true)
                    val ids = posts.map { it.id }.toSet()
                    pool = pool.filter { it.id !in ids } + posts
                }
                pool.sortedByDescending(::buzz).take(40)
            }
        }
        for (kind in listOf("movie", "series")) step("year:$kind", store) {
            (1..2).flatMap { TitleQuery(kind, from = season, to = year, score = 7.0).run(store, it, background = true) }.sortedByDescending { it.acclaim }
        }
        step("trending", store, DAY) { trending(store) }
        for ((key, query) in pickQueries(store)) step(key, store) { page(query, store, 1 + week % 3) }
        for (anchor in anchors(store)) step("because:${anchor.post.id}", store) { similar(anchor.post, store) }
        for (award in awards) step("award:${award.id}", store) { winners(award, store) }
        News.yearOfDay.let { step("nominees:$it", store) { match(News.nominees(it).map(::listed), 30, store) } }
        for (service in Catalogue.shared.services) {
            if (failures >= 2 || fresh("service:${service.id}", 2 * DAY)) continue
            // JustWatch being away must not hold up the lists that come from 30nama.
            val chart = attempt { chart(service) } ?: break
            val mixed = (0 until 16).flatMap { index -> listOfNotNull(chart.series.getOrNull(index), chart.movies.getOrNull(index)) }
            step("service:${service.id}", store, 2 * DAY) { match(mixed, 26, store) }
        }
        for (studio in studios) step("studio:${studio.id}", store) { films(studio, store) }
        step("imdb:movie", store) { topRated("movie", 25000, store) }
        step("imdb:series", store) { topRated("series", 10000, store) }
        loadAllowed(store)
        for (theme in themePool(store)) if (themeCount(store) < THEMES) step(key(theme), store) { run(theme, store) }
        save()
        // Last, so it never holds up a row: anything newer than the bundled lists.
        News.refresh(4, studios)
    }
    private suspend fun loadAllowed(store: AppStore) {
        if (allowed != null) return
        val value = attempt { store.request("advanced_search_parameters", ttl = 21600, background = true) } ?: return
        fun list(key: String) = value[key].array.map { if (it.fields.isEmpty()) it.text else it["value"].text }.toSet()
        allowed = Allowed(list("genre"), list("language"), list("channel"))
    }
    /** The public weekly TMDB trending list, matched to 30nama titles. No account detail is sent. */
    private suspend fun trending(store: AppStore): List<Post> {
        val lists = Http.json("https://raw.githubusercontent.com/thesaikodelik/30nama-apps/data/trending.json", 12)["lists"].fields.values
        return lists.flatMap { it.array }.take(20).mapNotNull { item ->
            val title = item.first("title", "name").text.ifEmpty { return@mapNotNull null }
            find(title, item.first("release_date", "first_air_date").text.take(4).toIntOrNull() ?: 0, item["media_type"].text == "tv", store = store)
        }
    }
    /** One title by name, checked against its IMDb number when both sides have one. */
    private suspend fun find(title: String, year: Int, series: Boolean, imdb: String = "", now: Boolean = false, again: Boolean = false, store: AppStore): Post? {
        val key = key(title, year, series)
        if (!again) cache.found[key]?.let { if (it.post != null || now() - it.date < 2 * DAY) return it.post }
        val wanted = Titles.plain(title)
        fun best(posts: List<Post>, exact: Boolean = false) = posts.filter { post ->
            if (post.isSeries != series || post.comingSoon || post.poster == null) return@filter false
            if (imdb.isNotEmpty() && post.imdbID != null) return@filter post.imdbID == imdb
            val known = post.yearNumber
            if (year != 0 && known != 0 && abs(known - year) > 1) return@filter false
            val name = Titles.plain(post.bareTitle)
            name == wanted || Titles.plain(post.title.english) == wanted || !exact && Titles.overlap(name, wanted) >= 0.8
        }.maxWithOrNull(compareBy<Post> { Titles.plain(it.bareTitle) == wanted }.thenBy { it.likes })
        suspend fun ask(query: String) = store.request("search", mapOf("query" to query, "streamonly" to "false", "page" to "1"), background = !now).posts
        val first = ask(title)
        var match = best(first)
        for (query in otherNames(title, year, many = first.size >= 20)) { if (match != null) break; match = best(ask(query), exact = true) }
        cache.found += key to Match(now(), match)
        return match
    }
    /**
     * What to ask 30nama when a title is not among the first results. Its names end with the year ("Frankenstein 2025"), which helps
     * when many share the name. It may also write one differently: "500 Days of Summer", "The Godfather: Part II", "Ford v. Ferrari".
     */
    private fun otherNames(title: String, year: Int, many: Boolean): List<String> {
        val parts = title.split('(', ')', ':').map { it.trim() }
        val words = Titles.plain(title).split(" ").filter { it.isNotEmpty() }
        val names = mutableListOf<String>()
        if (many && year > 0) names += "$title $year"
        if (parts.size > 1) names += parts.filter { it.length > 3 }
        if (words.size > 1) words.maxByOrNull { it.length }?.takeIf { it.length > 5 }?.let { names += it }
        // Other signs in the name: "WALL·E 2008" for WALL-E has "E 2008" in it, and "Thunderbolts" has no star.
        if (words.isNotEmpty() && words.joinToString(" ") != title.lowercase()) {
            if (year > 0) names += "${words.last()} $year"
            if (words.size == 1) names += words.last()
        }
        return names
    }
    private fun key(title: String, year: Int, series: Boolean) = "$title|$year|$series"
    private fun buzz(post: Post) = post.quality + 0.75 * log10(1.0 + post.likes)
    private suspend fun topRated(kind: String, votes: Int, store: AppStore): List<Post> {
        val posts = twoPages(TitleQuery(kind, score = 8.0), store, 1 + Week.current % 4)
        val known = posts.filter { it.votes >= votes }
        return (if (known.size >= 6) known else posts).sortedByDescending { it.score }
    }

    // Streaming services and studios

    /** Well-rated titles trending on a service in the US, from JustWatch's public list. No account detail is sent. */
    private suspend fun chart(service: Catalogue.Shelf, all: Boolean = false): Chart {
        // `all`: up to 300 of each kind for the service's own screen, otherwise the first 60 for Home.
        val key = service.id + if (all) ":all" else ""
        val starts = if (all) listOf(0, 100, 200) else listOf(0)
        charts[key]?.let { if (now() - it.date < 21_600_000) return it }
        fun list(name: String) = starts.joinToString(" ") {
            "$name$it:popularTitles(country:US,filter:\$$name,first:${if (all) 100 else 60},offset:$it,sortBy:TRENDING){edges{node{content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}}}}"
        }
        val body = buildJsonObject {
            put("query", "query(\$movie:TitleFilter,\$series:TitleFilter){" + list("movie") + " " + list("series") + "}")
            putJsonObject("variables") {
                for ((name, type) in listOf("movie" to "MOVIE", "series" to "SHOW")) putJsonObject(name) {
                    put("packages", JsonArray(listOf(JsonPrimitive(service.pack))))
                    put("objectTypes", JsonArray(listOf(JsonPrimitive(type))))
                    putJsonObject("imdbScore") { put("min", 7) }
                }
            }
        }
        val value = Http.json(Request.Builder().url("https://apis.justwatch.com/graphql").post(body.toString().toRequestBody("application/json".toMediaType())).build())["data"]
        fun titles(name: String) = starts.flatMap { value["$name$it"]["edges"].array }.map { it["node"]["content"] }
            .filter { it["title"].text.isNotEmpty() && it["scoring"]["imdbVotes"].double >= 3000 } // a high score from a handful of votes says nothing
            .map { Listed(it["title"].text, it["originalReleaseYear"].int, name == "series", it["externalIds"]["imdbId"].text) }
            .distinctBy { it.imdb.ifEmpty { it.title + it.year } }
        val chart = Chart(now(), titles("series"), titles("movie"))
        if (chart.series.isEmpty() && chart.movies.isEmpty()) throw IOException("Empty list")
        charts[key] = chart
        return chart
    }

    /**
     * A list from outside names hundreds of titles, and searching 30nama finds one title per request. So its most saved
     * well-rated titles are read first, a whole page per request, and only what they lack is searched by name. In memory only.
     */
    private class Pool { val date = now(); var next = 1; val ids = mutableMapOf<String, Post>(); val names = mutableMapOf<String, MutableList<Post>>() }
    private val pools = mutableMapOf<String, Pool>()
    private const val POOL = 12
    private fun pool(series: Boolean): Pool {
        val key = "$language:$series"
        pools[key]?.let { if (now() - it.date < 21_600_000) return it }
        return Pool().also { pools[key] = it }
    }
    private suspend fun learn(series: Boolean, store: AppStore) {
        val pool = pool(series)
        val posts = TitleQuery(if (series) "series" else "movie", score = 7.0).run(store, pool.next++)
        if (posts.isEmpty()) pool.next = POOL + 1
        for (post in posts) {
            post.imdbID?.let { pool.ids[it] = post }
            pool.names.getOrPut(Titles.plain(post.bareTitle)) { mutableListOf() } += post
        }
    }
    private fun pooled(item: Listed): Post? {
        val pool = pool(item.series)
        if (item.imdb.isNotEmpty()) pool.ids[item.imdb]?.let { return it }
        return pool.names[Titles.plain(item.title)]?.firstOrNull {
            (it.imdbID == null || item.imdb.isEmpty()) && it.yearNumber != 0 && item.year != 0 && abs(it.yearNumber - item.year) <= 1
        }
    }
    /** By the listed name, then by the English name (JustWatch lists some anime under the Japanese one). */
    private suspend fun match(item: Listed, now: Boolean, store: AppStore, again: Boolean = false): Post? {
        pooled(item)?.let { return it }
        find(item.title, item.year, item.series, item.imdb, now, again, store)?.let { return it }
        if (item.imdb.isEmpty()) return null
        val key = key(item.title, item.year, item.series)
        try {
            val name = attempt { Http.json("https://v3-cinemeta.strem.io/meta/${if (item.series) "series" else "movie"}/${item.imdb}.json", 10) }?.get("meta")?.get("name")?.text.orEmpty()
            if (name.isEmpty() || Titles.plain(name) == Titles.plain(item.title)) return null
            val post = find(name, item.year, item.series, item.imdb, now, again, store)
            if (post != null) cache.found += key to Match(now(), post)
            return post
        } catch (error: Exception) {
            // Stopped halfway: it is not known yet that 30nama lacks the title.
            cache.found -= key
            throw error
        }
    }
    private suspend fun match(items: List<Listed>, limit: Int, store: AppStore): List<Post> {
        val posts = mutableListOf<Post>()
        for (item in items) { if (posts.size >= limit) break; match(item, false, store)?.let { posts += it } }
        return posts
    }
    /** For Search: every title kept from Home's lists. */
    fun posts(store: AppStore): List<Post> {
        prepare(store)
        return cache.lists.values.flatMap { it.posts } + cache.found.values.mapNotNull { it.post }
    }
    /** For Search: the bundled award and studio titles, which 30nama is asked for only when one is chosen. */
    val bundled by lazy {
        (Catalogue.shared.studios.flatMap { it.items.map(::listed) } +
            Catalogue.shared.awards.flatMap { award -> award.items.map { Listed(it.title, it.year, award.series, it.imdb) } }).distinctBy { it.imdb }
    }
    suspend fun lookup(item: Listed, store: AppStore) = match(item, true, store).also { save() }
    private fun listed(item: News.Nominee) = Listed(item.title, item.year, item.series, item.imdb)
    private fun listed(film: Catalogue.Film) = Listed(film.title, film.year, false, film.imdb)
    /** A new film counts once viewers rate it well; the bundled ones already passed. */
    private fun good(studio: Catalogue.Shelf, posts: List<Post>): List<Post> {
        val new = News.films(studio).map { Titles.plain(it.title) }.toSet()
        return posts.filter { Titles.plain(it.bareTitle) !in new || it.score >= 6.8 }
    }
    /** A few studios a week, each time with the next part of its best films. */
    private val studios get() = Catalogue.shared.studios.let { all -> (0 until min(STUDIOS, all.size)).map { all[(Week.current * STUDIOS + it) % all.size] } }
    private suspend fun films(studio: Catalogue.Shelf, store: AppStore): List<Post> {
        val all = studio.items
        val size = 24
        val start = Week.current * STUDIOS / max(1, Catalogue.shared.studios.size) * size
        val films = News.films(studio).take(12) + (0 until min(size, all.size)).map { all[(start + it) % all.size] }
        return good(studio, match(films.map(::listed), 34, store))
    }
    private class ShelfList(var left: List<Listed>) { val date = now(); val ids = mutableSetOf<String>(); var dry = false; val parts = mutableListOf<List<Post>>() }
    private val shelves = mutableMapOf<String, ShelfList>()
    /** The next part of a service or studio for its own screen, given as soon as anything is found; the screen asks on until it is full. */
    suspend fun page(shelf: Catalogue.Shelf, series: Boolean, number: Int, store: AppStore): Found {
        prepare(store)
        val key = "$language:${shelf.id}:$series"
        val list = shelves[key]?.takeIf { now() - it.date < 21_600_000 && number <= it.parts.size }
            ?: ShelfList(if (shelf.studio) (News.films(shelf) + shelf.items).map(::listed) else chart(shelf, all = true).let { if (series) it.series else it.movies }).also { shelves[key] = it }
        list.parts.getOrNull(number)?.let { return Found(it, number + 1 < list.parts.size || list.left.isNotEmpty()) }
        val posts = nextPart(list, shelf, !shelf.studio && series, store)
        list.parts += posts
        save()
        return Found(posts, list.left.isNotEmpty())
    }
    private suspend fun nextPart(list: ShelfList, shelf: Catalogue.Shelf, series: Boolean, store: AppStore): List<Post> {
        fun give(found: List<Pair<Listed, Post?>>): List<Post> {
            val done = found.map { it.first }.toSet()
            list.left = list.left.filter { it !in done }
            val posts = found.mapNotNull { it.second }
            return (if (shelf.studio) good(shelf, posts) else posts).filter { list.ids.add(it.id) }
        }
        repeat(4) {
            val ready = give(list.left.asSequence().mapNotNull { item -> (cache.found[key(item.title, item.year, item.series)]?.post ?: pooled(item))?.let { item to it } }.take(42).toList())
            if (ready.isNotEmpty() || list.left.isEmpty()) return ready
            if (!list.dry && pool(series).next <= POOL) {
                list.dry = attempt { coroutineScope { listOf(async { learn(series, store) }, async { learn(series, store) }).awaitAll() } } == null || list.left.count { pooled(it) != null } < 3
                return@repeat
            }
            var failure: Exception? = null
            val found = coroutineScope {
                list.left.take(6).map { item ->
                    async {
                        try { item to match(item, true, store) } catch (error: CancellationException) { throw error } catch (error: Exception) { failure = error; null }
                    }
                }.awaitAll().filterNotNull()
            }
            if (found.isEmpty()) failure?.let { throw it }
            give(found).let { if (it.isNotEmpty()) return it }
        }
        return emptyList()
    }
    /** What is known about an award title: its post, or none when 30nama does not have it. `old`: worth asking for again. */
    class Known(val post: Post?, val old: Boolean = false)
    fun known(item: News.Nominee, store: AppStore): Known? {
        prepare(store)
        return cache.found[key(item.title, item.year, item.series)]?.let { Known(it.post, now() - it.date > (if (it.post == null) 2 else 30) * DAY) }
    }
    /** Asks 30nama for one award title. The answer is kept on the device. */
    suspend fun look(item: News.Nominee, again: Boolean, store: AppStore): Post? {
        prepare(store)
        return match(listed(item), !again, store, again).also { saveSoon() }
    }
    /** One page of winners or nominees by genre or score, which only 30nama knows. */
    suspend fun page(query: AwardQuery, number: Int, store: AppStore): Found {
        prepare(store)
        val size = 6
        val all = News.rows(query)
        val items = all.drop(number * size).take(size)
        var failure: Exception? = null
        var answers = 0
        val found = coroutineScope {
            items.map { row ->
                async {
                    try { match(listed(row.item), true, store).also { answers++ }?.let { it to row.people } }
                    catch (error: CancellationException) { throw error } catch (error: Exception) { failure = error; null }
                }
            }.awaitAll().filterNotNull()
        }
        // One title that 30nama fails on must not hold back the rest.
        if (answers == 0) failure?.let { throw it }
        save()
        val shown = found.filter { query.matches(it.first) }
        return Found(shown.map { it.first }, all.size > (number + 1) * size, shown.filter { it.second.isNotEmpty() }.groupBy({ it.first.id }) { it.second }.mapValues { it.value.flatten() })
    }

    // Awards

    /** The Oscars every week, then one more film award and one series award by turns. */
    private val awards: List<Catalogue.Award>
        get() {
            val all = Catalogue.shared.mainAwards
            return all.filter { it.id == "oscar-picture" } + listOf("movie", "series").mapNotNull { kind ->
                all.filter { it.kind == kind && it.id != "oscar-picture" }.let { if (it.isEmpty()) null else it[Week.current % it.size] }
            }
        }
    private suspend fun winners(award: Catalogue.Award, store: AppStore): List<Post> {
        val all = News.titles(AwardQuery(award.id, winners = true))
        val size = 24
        return match((0 until min(size, all.size)).map { listed(all[(Week.current * size + it) % all.size]) }, size, store)
    }

    // Themes

    private fun themePool(store: AppStore): List<Catalogue.Theme> {
        val all = Catalogue.shared.themes
        val known = allowed
        fun ok(value: String, list: Set<String>) = value.isEmpty() || list.isEmpty() || value in list
        return (0 until min(all.size, THEMES + 4)).map { all[(Week.current * THEMES + it) % all.size] }.filter { theme ->
            theme.genre.none(store::genreHidden) &&
                (known == null || theme.genre.all { ok(it, known.genres) } && ok(theme.lang, known.languages) && ok(theme.channel, known.channels))
        }
    }
    private fun key(theme: Catalogue.Theme) = "theme:${theme.id}"
    private fun themeCount(store: AppStore) = themePool(store).count { (cache.lists[key(it)]?.posts?.size ?: 0) >= 6 }
    private suspend fun run(theme: Catalogue.Theme, store: AppStore): List<Post> {
        // Each time a theme returns it shows the next page of titles.
        val number = 1 + Week.current * THEMES / max(1, Catalogue.shared.themes.size) % 3
        if (theme.slug.isNotEmpty()) return store.request("archive", mapOf("slugs" to theme.slug, "streamonly" to "true", "orderby" to "favorite", "order" to "desc", "page" to number.toString()),
            background = true).posts.filter { !it.comingSoon && it.poster != null }
        val query = TitleQuery(theme.type, theme.genre, theme.lang, theme.channel, theme.min, theme.max, theme.score)
        if (!theme.gems) return twoPages(query, store, number)
        // Rated highly by few people: found past the most saved titles.
        return (0 until 3).flatMap { query.run(store, 4 + number * 3 + it, background = true) }.filter { it.votes in 2000..90000 }.sortedByDescending { it.quality }
    }

    // Taste

    private fun listed(name: String, store: AppStore) = if (store.onDeviceOnly) emptyList() else cache.lists["$name:${store.session?.scope.orEmpty()}"]?.posts.orEmpty()
    /** The account's favorites on 30nama. Another profile's are in its taste. */
    fun favorites(store: AppStore) = listed("favorites", store)
    /** The account's watchlist on 30nama, also what was saved on its site or before this app. */
    fun saved(store: AppStore) = listed("watchlist", store)
    /** Not loved or saved any more, so the list from this morning must not say so. */
    fun forget(id: String, list: String, store: AppStore) {
        val key = "$list:${store.session?.scope.orEmpty()}"
        val entry = cache.lists[key]
        if (store.onDeviceOnly || entry == null || entry.posts.none { it.id == id }) return
        cache.lists += key to Entry(entry.date, entry.posts.filter { it.id != id })
        save()
    }
    private fun profile(store: AppStore) = TasteProfile(store, favorites(store))
    private fun pickQueries(store: AppStore, profile: TasteProfile = profile(store)): List<Pair<String, TitleQuery>> {
        if (!profile.ready) return emptyList()
        val kinds = listOf("movie", "series") + if ((profile.kinds["anime"] ?: 0.0) > 0.15) listOf("anime") else emptyList()
        return profile.topGenres(3, store::genreHidden).flatMap { genre -> kinds.map { "pick:$it:$genre" to TitleQuery(it, listOf(genre), score = 7.0) } }
    }
    private fun anchors(store: AppStore, profile: TasteProfile = profile(store)): List<TasteProfile.Anchor> {
        val list = profile.anchors.take(8)
        // The newest title you liked, and one of the seven before it by turns.
        return if (list.size < 2) list else listOf(list[0], list[1 + Week.current % (list.size - 1)])
    }
    /** What people who watch this title also watch, from JustWatch's public list. Only the title is sent. */
    private suspend fun alike(post: Post): List<Listed> {
        val title = post.bareTitle.ifEmpty { return emptyList() }
        val more = "similarTitlesV2(country:US,first:40){edges{node{...x}}}"
        val body = buildJsonObject {
            put("query", "query(\$q:String!,\$t:[ObjectType!]){popularTitles(country:US,filter:{searchQuery:\$q,objectTypes:\$t},first:5){edges{node{...x ...on Movie{$more} ...on Show{$more}}}}} fragment x on MovieOrShow{objectType content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}}")
            putJsonObject("variables") { put("q", title); put("t", JsonArray(listOf(JsonPrimitive(if (post.isSeries) "SHOW" else "MOVIE")))) }
        }
        val found = Http.json(Request.Builder().url("https://apis.justwatch.com/graphql").post(body.toString().toRequestBody("application/json".toMediaType())).build())["data"]["popularTitles"]["edges"].array.map { it["node"] }
        fun number(node: J) = node["content"]["externalIds"]["imdbId"].text
        val match = found.firstOrNull { post.imdbID != null && number(it) == post.imdbID } ?: found.firstOrNull {
            val known = it["content"]["originalReleaseYear"].int
            (post.imdbID == null || number(it).isEmpty()) && Titles.plain(it["content"]["title"].text) == Titles.plain(title) &&
                (post.yearNumber == 0 || known == 0 || abs(known - post.yearNumber) < 2)
        } ?: return emptyList()
        return match["similarTitlesV2"]["edges"].array.map { it["node"] }
            .filter { it["content"]["title"].text.isNotEmpty() && it["content"]["originalReleaseYear"].int <= year && it["content"]["scoring"]["imdbVotes"].double >= 3000 }
            .map { Listed(it["content"]["title"].text, it["content"]["originalReleaseYear"].int, it["objectType"].text == "SHOW", number(it)) }
    }
    private suspend fun similar(post: Post, store: AppStore): List<Post> {
        val posts = match(attempt { alike(post) }.orEmpty().take(30), 16, store)
        return (if (posts.size >= 10) posts else posts + sameGenres(post, store)).filter { it.id != post.id }
    }
    /** The same for a title's own page: looked up six at a time, and the ones that suit your taste come first. */
    suspend fun moreLike(post: Post, store: AppStore): List<Post> {
        prepare(store)
        val posts = mutableListOf<Post>()
        for (part in attempt { alike(post) }.orEmpty().take(26).chunked(6)) {
            if (posts.size >= 18) break
            posts += coroutineScope { part.map { async { attempt { match(it, true, store) } } }.awaitAll() }.filterNotNull()
        }
        if (posts.size < 6) posts += attempt { sameGenres(post, store) }.orEmpty()
        save()
        val taste = profile(store)
        return posts.distinctBy { it.id }.filter { it.id != post.id && !store.unwanted(it) && !store.isWatched(it.id) }
            .mapIndexed { index, it -> it to taste.fit(it.genreSlugs) + 0.1 * (it.quality - 7) - 0.06 * index }.sortedByDescending { it.second }.take(14).map { it.first }
    }
    /** Titles by the same genres, for when JustWatch knows too few. */
    private suspend fun sameGenres(post: Post, store: AppStore): List<Post> {
        // The less common genres describe a title best, so drama goes last.
        val genres = post.genreSlugs.sortedBy { it == "drama" }
        var result = emptyList<Post>()
        for (count in listOf(2, 1)) if (result.size < 12 && genres.size >= count) {
            val known = result.map { it.id }.toSet()
            result = result + page(TitleQuery(post.kind, genres.take(count), score = 6.5), store, 1).filter { it.id != post.id && it.id !in known }
        }
        return result.sortedByDescending { other ->
            val shared = (genres intersect other.genreSlugs.toSet()).size.toDouble() / max(1, (genres union other.genreSlugs).size)
            2 * shared + 0.12 * other.quality - min(abs(post.yearNumber - other.yearNumber), 40) / 100.0
        }
    }

    // The two-hour change

    /** The next part of a list every two hours, best first. Once all parts were shown they are mixed anew. */
    private fun turn(posts: List<Post>, size: Int): List<Post> {
        val slot = Week.slot
        fun mixed(seed: Int) = posts.sortedByDescending { Week.random(it.id, seed) }
        if (posts.size <= size) return mixed(slot) // too short to split: another order
        val parts = (posts.size + size - 1) / size
        val mix = mixed(slot / parts)
        val chosen = (0 until size).map { mix[(slot % parts * size + it) % mix.size].id }.toSet()
        return posts.filter { it.id in chosen }
    }
    private fun shown(key: String, store: AppStore) = cache.lists[key]?.posts.orEmpty().filter { store.hidden(it) == null }
    /** Everything known, ranked by your taste. */
    private fun ranked(profile: TasteProfile, store: AppStore): List<Post> {
        if (!profile.ready) return emptyList()
        val queried = pickQueries(store, profile).flatMap { shown(it.first, store) }
        val others = cache.lists.keys.filter { !it.startsWith("favorites:") && !it.startsWith("watchlist:") && !it.startsWith("pick:") }.sorted().flatMap { shown(it, store) } + home["suggested"].posts
        val week = Week.current
        val near = anchors(store, profile).flatMap { shown("because:${it.post.id}", store) }.map { it.id }.toSet() // close to what you just liked
        // Keep a mix: no more than two thirds from one kind.
        val counts = mutableMapOf<String, Int>()
        return (queried + others).distinctBy { it.id }.filter { it.id !in profile.seen && store.hidden(it) == null && !it.comingSoon }
            .map { it to profile.score(it, week) + (if (it.id in near) 0.25 else 0.0) }.sortedByDescending { it.second }.map { it.first }
            .filter { counts.merge(it.kind, 1, Int::plus)!! <= PICKS * 8 / 3 }.take(PICKS * 4)
    }

    // Carousel

    /** One well-reviewed title per slide. It stays for two hours and is swapped early only if you watched or hid it. */
    private fun chooseHeroes(profile: TasteProfile, picks: List<Post>, store: AppStore) {
        val slot = Week.slot
        if (cache.slot != slot) { cache.lastHeroes = cache.heroes.values.toList(); cache.heroes = emptyMap(); cache.slot = slot }
        fun <T> ready(list: List<T>, key: (T) -> String): T? = list.indices.map { list[(slot + it) % list.size] }.firstOrNull { shown(key(it), store).size >= 5 }
        class Slide(val id: String, val posts: List<Post>, val en: String, val fa: String)
        val slides = mutableListOf(Slide("picks", picks.take(24), "Picked for You", "پیشنهاد ویژه شما"))
        val series = slot % 2 == 1
        slides += if (series) Slide("imdb", shown("imdb:series", store), "Top Rated Series on IMDb", "برترین سریال‌های IMDb")
            else Slide("imdb", shown("imdb:movie", store), "Top Rated Movies on IMDb", "برترین فیلم‌های IMDb")
        ready(Catalogue.shared.services) { "service:${it.id}" }?.let { slides += Slide("service", shown("service:${it.id}", store), "Top on ${it.en}", "برترین‌های ${it.fa}") }
        val awards = awards
        val oscars = awards.firstOrNull()?.takeIf { series && shown("award:${it.id}", store).isNotEmpty() }
        (oscars ?: ready(awards) { "award:${it.id}" })?.let { slides += Slide("award", shown("award:${it.id}", store), it.en + " Winners", "برندگان " + it.fa) }
        slides += listOf(
            Slide("month:movie", shown("month:$month:movie", store), "Popular Movie This Month", "فیلم محبوب این ماه"),
            Slide("month:series", shown("month:$month:series", store), "Popular Series This Month", "سریال محبوب این ماه"),
            Slide("year:movie", shown("year:movie", store), "Popular Movie This Year", "فیلم محبوب امسال"),
            Slide("year:series", shown("year:series", store), "Popular Series This Year", "سریال محبوب امسال"),
            Slide("trending", shown("trending", store), "Trending This Week", "پرطرفدار این هفته"))
        val taken = mutableSetOf<String>()
        heroes = slides.mapNotNull { slide ->
            val posts = slide.posts.filter { it.id !in profile.seen && it.id !in taken }
            val chosen = posts.firstOrNull { it.id == cache.heroes[slide.id] } ?: run {
                val new = posts.filter { it.id !in cache.lastHeroes && it.cover != null }
                new.ifEmpty { posts }.sortedByDescending { it.acclaim }.take(12).maxByOrNull { Week.random(it.id, slot) }?.also { cache.heroes += slide.id to it.id }
            } ?: return@mapNotNull null
            taken += chosen.id
            HeroSlide(slide.id, Localized(slide.en, slide.fa), chosen)
        }
    }

    // Rows

    private fun rebuild(store: AppStore) {
        val profile = profile(store)
        val picks = ranked(profile, store)
        builtSlot = Week.slot
        chooseHeroes(profile, picks, store)
        fun list(key: String) = shown(key, store)
        fun fromHome(key: String) = home[key].posts.filter { store.hidden(it) == null }
        val result = mutableListOf<DiscoverRow>()
        val used = mutableSetOf<String>()
        fun add(id: String, en: String, fa: String, all: List<Post>, minimum: Int = 5, avoidRepeats: Boolean = false, fixed: Boolean = false, more: Screen? = null) {
            var posts = all.distinctBy { it.id }
            if (avoidRepeats) posts.filter { it.id !in used }.let { if (it.size >= 8) posts = it }
            if (posts.size < minimum) return
            posts = (if (fixed) posts else turn(posts, PICKS)).take(PICKS)
            used += posts.map { it.id }
            result += DiscoverRow(id, Localized(en, fa), posts, more)
        }

        if (profile.ready) add("picks", "Picked for You", "پیشنهاد ویژه شما", picks)
        else add("suggested", "Popular on 30nama", "محبوب در ۳۰نما", fromHome("suggested"), minimum = 1)
        val because = anchors(store, profile)
        fun addBecause(index: Int) {
            val anchor = because.getOrNull(index) ?: return
            val name = anchor.post.bareTitle
            val fa = anchor.post.title.persian.ifEmpty { name }
            add("because:${anchor.post.id}", (if (anchor.liked) "Because You Liked " else "Because You Watched ") + name,
                if (anchor.liked) "چون «$fa» را دوست داشتید" else "چون «$fa» را دیدید", list("because:${anchor.post.id}").filter { it.id !in profile.seen }, avoidRepeats = true)
        }
        // This week's themes; the order changes daily and leans toward your taste.
        val themes = themePool(store).filter { list(key(it)).size >= 6 }.take(THEMES).sortedByDescending { profile.fit(it.genre) + 0.6 * Week.random(it.id, Week.day) }
        fun addTheme(index: Int) { themes.getOrNull(index)?.let { add(key(it), it.en, it.fa, list(key(it)), avoidRepeats = true) } }
        val awards = awards
        fun addAward(index: Int) {
            awards.getOrNull(index)?.let { add("award:${it.id}", it.en + " Winners", "برندگان " + it.fa, list("award:${it.id}"), minimum = 4, more = Screen.Awards(AwardQuery(it.id, winners = true))) }
        }
        val studios = studios
        fun addStudio(index: Int) { studios.getOrNull(index)?.let { add("studio:${it.id}", "Best of ${it.en}", "بهترین‌های ${it.fa}", list("studio:${it.id}"), more = Screen.Shelf(it)) } }

        add("trending", "Trending This Week", "پرطرفدارهای این هفته", list("trending"), minimum = 4)
        add("month:movie", "Top Movies This Month", "برترین فیلم‌های این ماه", list("month:$month:movie"))
        add("month:series", "Top Series This Month", "برترین سریال‌های این ماه", list("month:$month:series"))
        add("again", "Watch Again", "تماشای دوباره", store.watchAgain.filter { store.hidden(it) == null }, minimum = 1, fixed = true, more = Screen.Watched)
        addAward(0)
        val year = News.yearOfDay
        add("nominees:$year", "Award Nominees of $year", "نامزدهای جوایز $year", list("nominees:$year"), more = Screen.Awards(AwardQuery(year = year)))
        val onService = mutableSetOf<String>()
        for (service in Catalogue.shared.services) {
            var posts = list("service:${service.id}")
            posts.filter { it.id !in onService }.let { if (it.size >= 8) posts = it } // the same film is often on several services
            onService += posts.map { it.id }
            add("service:${service.id}", "Top on ${service.en}", "برترین‌های ${service.fa}", posts, more = Screen.Shelf(service))
        }
        addBecause(0)
        add("new_releases", "New Releases", "تازه‌ها", fromHome("new_releases"), minimum = 1)
        addTheme(0)
        addStudio(0)
        addAward(1)
        add("top_10", "Top 10 on 30nama", "۱۰ برتر ۳۰نما", fromHome("top_10").take(10), minimum = 1, fixed = true)
        addTheme(1)
        add("imdb:movie", "Top Rated Movies on IMDb", "برترین فیلم‌های IMDb", list("imdb:movie"))
        addStudio(1)
        addBecause(1)
        addTheme(2)
        add("imdb:series", "Top Rated Series on IMDb", "برترین سریال‌های IMDb", list("imdb:series"))
        addTheme(3)
        addStudio(2)
        addAward(2)
        addTheme(4)
        add("year:movie", "Best Movies of the Year", "بهترین فیلم‌های سال", list("year:movie"))
        addStudio(3)
        addTheme(5)
        add("year:series", "Best Series of the Year", "بهترین سریال‌های سال", list("year:series"))
        rows = result
    }
}
