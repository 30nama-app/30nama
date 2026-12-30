package app.nama30.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.AppLinks
import app.nama30.android.R
import app.nama30.android.ask.AskCard
import app.nama30.android.core.AppStore
import app.nama30.android.core.J
import app.nama30.android.core.Post
import app.nama30.android.core.attempt
import app.nama30.android.core.readable
import app.nama30.android.home.AwardQuery
import app.nama30.android.home.Catalogue
import app.nama30.android.home.Discover
import app.nama30.android.home.News
import app.nama30.android.home.TitleQuery
import app.nama30.android.home.Titles
import java.util.Calendar
import java.util.GregorianCalendar
import kotlin.math.log10
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Composable
fun SearchField(value: String, prompt: String, modifier: Modifier = Modifier, onSubmit: () -> Unit = {}, onChange: (String) -> Unit) {
    val store = LocalStore.current
    val focus = LocalFocusManager.current
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), placeholder = { Text(prompt, color = Theme.quiet) }, singleLine = true, shape = RoundedCornerShape(12.dp),
        leadingIcon = { Glyph(R.drawable.ic_search, size = 22.dp, tint = Theme.quiet) },
        trailingIcon = if (value.isEmpty()) null else ({ IconButton(R.drawable.ic_close, store.tr("Clear", "پاک کردن"), 20.dp, Theme.quiet) { onChange("") } }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Theme.card, unfocusedContainerColor = Theme.card, focusedBorderColor = Theme.red, unfocusedBorderColor = Color.Transparent))
}

/** Titles whose name contains the typed letters, wherever they are. Same rules as tizen-app/js/screens.js. */
private class TitleNames {
    class Match(val id: String, val name: String, val year: Int, val post: Post?, val listed: Discover.Listed?)
    private class Known(val id: String, val english: String, val persian: String, val year: Int, val weight: Double, val post: Post?, val listed: Discover.Listed?) {
        /** A name and its text for comparing. */
        val names = listOf(english to key(english), persian to key(persian))
    }
    private val pool = mutableListOf<Known>()
    private val ids = mutableSetOf<String>()

    fun add(posts: List<Post>) {
        for (post in posts) if (ids.add(post.id)) {
            // The year is shown beside the name.
            val year = post.yearNumber
            val english = if (post.title.english.trimEnd(')', ']').endsWith("$year")) post.bareTitle else post.title.english
            pool += Known("p" + post.id, english, post.title.persian, year, log10(1.0 + post.votes), post, null)
        }
    }
    /** The start of a name comes first, then the start of a word, then the inside of one. */
    fun matches(text: String, fa: Boolean, limit: Int = 6): List<Match> {
        val wanted = key(text)
        if (wanted.isEmpty()) return emptyList()
        class Hit(val known: Known, val rank: Int, val name: String, val key: String)
        val hits = (pool + bundled).mapNotNull { known ->
            (if (fa) known.names.reversed() else known.names).firstNotNullOfOrNull { (name, key) -> rank(key, wanted)?.let { Hit(known, it, name, key) } }
        }.sortedWith(compareBy<Hit> { it.rank }.thenByDescending { it.known.weight })
        // The same film from the bundled list is left out when 30nama's own entry is there.
        val seen = hits.filter { it.known.post != null }.map { it.key to it.known.year }.toMutableSet()
        return hits.filter { hit -> hit.known.post != null || (-1..1).none { hit.key to hit.known.year + it in seen } && seen.add(hit.key to hit.known.year) }
            .take(limit).map { Match(it.known.id, it.name, it.known.year, it.known.post, it.known.listed) }
    }
    /** [posts] with [extra] put in by how well the name fits, each title once. */
    fun placed(extra: List<Post>, posts: List<Post>, text: String, fa: Boolean): List<Post> {
        val wanted = key(text)
        val concerned = (extra + posts).map { "p" + it.id }.toSet()
        val ranks = pool.filter { it.id in concerned }.associate { known ->
            known.id to ((if (fa) known.names.reversed() else known.names).firstNotNullOfOrNull { rank(it.second, wanted) } ?: 9)
        }
        fun rank(post: Post) = ranks["p" + post.id] ?: 9
        val out = posts.toMutableList()
        for (post in extra) if (out.none { it.id == post.id }) {
            val at = out.indexOfFirst { rank(it) > rank(post) }
            out.add(if (at < 0) out.size else at, post)
        }
        return out
    }
    private companion object {
        val bundled by lazy { Discover.bundled.map { Known(it.imdb, it.title, "", it.year, 4.0, null, it) } }
        fun rank(key: String, wanted: String): Int? {
            val words = wanted.split(" ")
            return when {
                key.isEmpty() -> null
                key == wanted -> 0
                key.startsWith(wanted) -> 1
                " $wanted" in key -> 2
                wanted in key -> 3
                words.size > 1 && words.all { " $it" in " $key" } -> 4
                wanted.length > 3 && wanted.replace(" ", "") in key.replace(" ", "") -> 4 // "spiderman"
                else -> null
            }
        }
        /** "Pride & Prejudice" and "pride and prejudice" become the same text; so do Arabic and Persian letters. */
        fun key(text: String) = Titles.plain(text.filter { it !in "'’`" }).map { letter ->
            when (letter) { 'ي', 'ى' -> 'ی'; 'ك' -> 'ک'; else -> if (letter.code > 127 && letter.isDigit()) '0' + letter.digitToInt() else letter }
        }.joinToString("")
    }
}

private class SearchModel(private val store: AppStore, private val scope: CoroutineScope) {
    var query by mutableStateOf("")
    var results by mutableStateOf(emptyList<Post>())
    var popular by mutableStateOf(emptyList<Post>())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var page by mutableStateOf(1)
    var pages by mutableStateOf(1)
    val grid = LazyGridState()
    val list = LazyListState()
    private var shown: String? = null
    private var job: Job? = null
    val term get() = query.trim()
    private val known = TitleNames()
    var names by mutableStateOf(emptyList<TitleNames.Match>())
        private set
    var opening by mutableStateOf<String?>(null)
        private set

    private fun showNames() {
        if (term.isNotEmpty()) known.add(Discover.posts(store))
        names = known.matches(term, store.fa)
    }
    fun open(match: TitleNames.Match) {
        if (opening != null) return
        store.rememberSearch(match.name)
        if (match.post != null) { Nav.open(Screen.Title(match.post)); return }
        opening = match.id
        val typed = query
        scope.launch {
            val post = attempt { Discover.lookup(match.listed!!, store) }
            opening = null
            if (query != typed) return@launch // something else was typed meanwhile
            if (post != null) Nav.open(Screen.Title(post)) else query = match.name // not found under this exact name: search for it
        }
    }

    fun show() { if (shown != key()) load() }
    private fun key() = "$term|${store.language}"
    fun load() {
        shown = key()
        job?.cancel()
        results = emptyList()
        page = 1
        pages = 1
        error = null
        loading = term.isNotEmpty()
        showNames()
        job = scope.launch {
            if (term.isEmpty()) {
                val home = attempt { store.request("home_stream", ttl = 90) } ?: return@launch
                known.add(home.fields.values.flatMap { it.posts })
                popular = home["suggested"].posts.ifEmpty { home["movies"].posts }.filter { store.hidden(it) == null }.take(15)
            } else { delay(400); search(1) }
        }
    }
    fun next() {
        if (loading) return
        loading = true
        job = scope.launch { search(page + 1) }
    }
    private suspend fun search(number: Int) {
        val term = term
        error = null
        try {
            // "streamonly" would also hide titles that 30nama has only as files, and the app plays those too.
            val result = store.request("search", mapOf("query" to term.replace('ي', 'ی').replace('ك', 'ک'), "streamonly" to "false", "page" to "$number"), ttl = 600)
            page = number
            pages = result["pages"].int.coerceAtLeast(1)
            results = ((if (number > 1) results else emptyList()) + result.posts).distinctBy { it.id }
            known.add(result.posts)
            showNames()
            // A title that is known by name has its picture here too, also when 30nama has it on a later page.
            if (number == 1) results = known.placed(names.mapNotNull { it.post }, results, term, store.fa)
            if (results.isNotEmpty()) store.rememberSearch(term)
            if (number == 1) {
                // Names from the bundled lists have no picture yet: ask 30nama for them.
                loading = results.isEmpty()
                for (listed in names.mapNotNull { it.listed }) {
                    val post = attempt { Discover.lookup(listed, store) } ?: continue
                    if (term != this.term) return
                    known.add(listOf(post))
                    results = known.placed(listOf(post), results, term, store.fa)
                }
                if (term != this.term) return
                showNames()
                if (results.isNotEmpty()) return // "loading" may belong to the next page by now
            }
        } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { error = problem.readable }
        loading = false
    }
}

@Composable
private fun AdvancedSearchCard(modifier: Modifier = Modifier) {
    val store = LocalStore.current
    Line(store.tr("Advanced Search", "جستجوی پیشرفته"), modifier.clip(RoundedCornerShape(12.dp)).background(Theme.card), icon = R.drawable.ic_tune,
        detail = store.tr("By genre, year, country, rating or award", "بر اساس ژانر، سال، کشور، امتیاز یا جایزه"), onClick = { Nav.open(Screen.AdvancedSearch) }) {
        Glyph(R.drawable.ic_chevron_right, size = 20.dp, tint = Theme.quiet)
    }
}

@Composable
fun SearchPage() {
    val store = LocalStore.current
    val model = held("search") { SearchModel(store, it.scope) }
    LaunchedEffect(model.term, store.language) { model.show() }
    LaunchedEffect(AppLinks.query) { AppLinks.query?.let { model.query = it; AppLinks.query = null } } // from a shared link
    Column(Modifier.fillMaxSize()) {
        SearchField(model.query, store.tr("Movies, series, people", "فیلم، سریال، افراد"), Modifier.padding(horizontal = 16.dp),
            { if (model.term.isNotEmpty()) store.rememberSearch(model.term) }) { model.query = it }
        val error = model.error
        if (model.term.isNotEmpty()) PosterGrid(model.results, model.grid, header = {
            if (model.names.isNotEmpty()) wide { Names(model) }
        }) {
            when {
                error != null -> Retry(error) { if (model.results.isEmpty()) model.load() else model.next() }
                model.results.isEmpty() -> if (model.loading) Loading() else {
                    Empty(store.tr("No matching titles", "عنوانی یافت نشد"), R.drawable.ic_search)
                    AskCard(Modifier.padding(bottom = 12.dp), model.term)
                    AdvancedSearchCard()
                }
                model.page < model.pages -> MoreLoader(model.grid, model.loading) { model.next() }
                model.loading -> Loading()
            }
        } else LazyColumn(Modifier.fillMaxSize(), model.list, PaddingValues(bottom = 24.dp)) {
            item {
                AskCard(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                AdvancedSearchCard(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
            if (store.data.recentSearches.isNotEmpty()) {
                item {
                    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(store.tr("Recent Searches", "جستجوهای اخیر"), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        TextButton({ store.clearSearches() }) { Text(store.tr("Clear", "پاک کردن"), color = Theme.red) }
                    }
                }
                items(store.data.recentSearches.size) { index ->
                    val term = store.data.recentSearches[index]
                    Line(term, icon = R.drawable.ic_schedule, onClick = { model.query = term }) { Glyph(R.drawable.ic_north_west, size = 18.dp, tint = Theme.quiet) }
                }
            }
            item { Column(Modifier.padding(top = 16.dp)) { PosterRail(store.tr("Popular Now", "محبوب‌ترین‌ها"), model.popular) } }
        }
    }
}

/** Names under the search field; choosing one opens the title. */
@Composable
private fun Names(model: SearchModel) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.card)) {
    for (match in model.names) Row(Modifier.fillMaxWidth().clickable { model.open(match) }.heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_search, size = 18.dp, tint = Theme.quiet)
        val at = match.name.indexOf(model.term, ignoreCase = true)
        Text(buildAnnotatedString {
            append(match.name)
            if (at >= 0 && model.term.isNotEmpty()) addStyle(SpanStyle(Theme.red, fontWeight = FontWeight.Bold), at, at + model.term.length)
        }, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (model.opening == match.id) Busy(size = 18.dp) else if (match.year > 0) Text("${match.year}", color = Theme.quiet, fontSize = 14.sp)
    }
}

private class Filters(value: J) {
    private fun choices(value: J) = value.array.map { item ->
        val id = if (item.fields.isEmpty()) item.text else item["value"].text
        id to (if (item.fields.isEmpty()) item.text else item["name"].text).ifEmpty { id }
    }.filter { it.first.isNotEmpty() }.distinctBy { it.first }
    val genres = choices(value["genre"])
    val types = choices(value["type"]).filter { it.first != "movie_anime" }
    val countries = choices(value["country"])
    val languages = choices(value["language"])
    val scores = choices(value["imdb_rate"]).filter { (it.first.toDoubleOrNull() ?: 0.0) > 0 }
    val decades: List<Int>
    init {
        val current = GregorianCalendar().get(Calendar.YEAR)
        val upper = value["max_year"].int
        val newest = (if (upper > 0) minOf(upper, current + 10) else current) / 10 * 10
        decades = (newest downTo minOf(newest, maxOf(1950, value["min_year"].int / 10 * 10)) step 10).toList()
    }
}
/** "all" for every main award. Award lists are the app's own, so 30nama's country, language and order do not apply. */
private data class Search(val genre: String = "", val type: String = "", val country: String = "", val language: String = "", val score: String = "", val decade: Int = 0,
                          val sort: String = "relevant", val award: String = "", val awardYear: Int = 0, val winners: Boolean = false) {
    val screen: Screen
        get() {
            if (award.isNotEmpty()) return Screen.Awards(AwardQuery(if (award == "all") "" else award, awardYear, winners, type, genre, score.toDoubleOrNull() ?: 0.0, if (awardYear > 0) 0 else decade))
            // The API expects type and genre as arrays; a scalar type can be ignored.
            val parameters = buildJsonObject {
                if (genre.isNotEmpty()) put("genre", JsonArray(listOf(JsonPrimitive(genre))))
                if (type.isNotEmpty()) put("type", JsonArray(listOf(JsonPrimitive(type))))
                if (country.isNotEmpty()) put("country", country)
                if (language.isNotEmpty()) put("language", language)
                score.toDoubleOrNull()?.takeIf { it > 0 }?.let { put("imdb_rate", TitleQuery.number(it)) }
                if (decade > 0) { put("min_year", "$decade"); put("max_year", "${decade + 9}") }
            }
            return Screen.Results(mapOf("parameters" to parameters.toString(), "orderby" to sort, "order" to "DESC"))
        }
}
private class AdvancedModel(private val store: AppStore, private val scope: CoroutineScope) {
    var filters by mutableStateOf<Filters?>(null)
    var query by mutableStateOf(Search())
    var problem by mutableStateOf<String?>(null)
    init { load() }
    fun load() {
        problem = null
        scope.launch {
            try { filters = Filters(store.request("advanced_search_parameters", ttl = 21600)) }
            catch (error: CancellationException) { throw error } catch (error: Exception) { problem = error.readable }
        }
    }
}

@Composable
fun AdvancedSearchPage() {
    val store = LocalStore.current
    val model = held("advanced") { AdvancedModel(store, it.scope) }
    val filters = model.filters
    val problem = model.problem
    if (problem != null) return Retry(problem) { model.load() }
    if (filters == null) return Loading()
    val query = model.query
    val any = store.tr("Any", "همه")
    @Composable
    fun choose(title: String, list: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
        if (list.isNotEmpty()) Picker(title, listOf("" to any) + list.map { if (store.genreHidden(it.first)) it.first to it.second + store.tr(" (hidden)", " (پنهان)") else it }, selected, onSelect)
    }
    LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp)) {
        item {
            Section(store.tr("Awards", "جوایز")) {
                Picker(store.tr("Award", "جایزه"), listOf("" to any, "all" to store.tr("All Main Awards", "همه جوایز اصلی")) + Catalogue.shared.awards.map { it.id to if (store.fa) it.fa else it.en }, query.award) {
                    model.query = query.copy(award = it, awardYear = 0)
                }
                if (query.award.isNotEmpty()) {
                    Picker(store.tr("Award Year", "سال جایزه"), listOf(0 to any) + News.years(if (query.award == "all") "" else query.award).map { it to "$it" }, query.awardYear) { model.query = query.copy(awardYear = it) }
                    Toggle(store.tr("Winners only", "فقط برندگان"), query.winners) { model.query = query.copy(winners = it) }
                }
            }
        }
        item {
            Section(store.tr("Filters", "فیلترها")) {
                choose(store.tr("Type", "نوع"), filters.types, query.type) { model.query = query.copy(type = it) }
                choose(store.tr("Genre", "ژانر"), filters.genres, query.genre) { model.query = query.copy(genre = it) }
                if (query.award.isEmpty()) {
                    choose(store.tr("Country", "کشور"), filters.countries, query.country) { model.query = query.copy(country = it) }
                    choose(store.tr("Language", "زبان"), filters.languages, query.language) { model.query = query.copy(language = it) }
                }
                choose(store.tr("IMDb Rating", "امتیاز IMDb"), filters.scores, query.score) { model.query = query.copy(score = it) }
                if (query.awardYear == 0) Picker(store.tr("Decade", "دهه"), listOf(0 to any) + filters.decades.map { it to "$it–${it + 9}" }, query.decade) { model.query = query.copy(decade = it) }
                if (query.award.isEmpty()) {
                    Picker(store.tr("Sort", "مرتب‌سازی"), listOf("relevant" to store.tr("Relevant", "مرتبط"), "update" to store.tr("Updated", "به‌روز شده"), "year" to store.tr("Release Year", "سال ساخت"),
                        "imdb-rate" to store.tr("IMDb Rating", "امتیاز IMDb"), "favorite" to store.tr("Popular", "محبوب‌ترین")), query.sort) { model.query = query.copy(sort = it) }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Button({ Nav.open(query.screen) }, Modifier.fillMaxWidth()) { Text(store.tr("Find Titles", "جستجوی عناوین")) }
                TextButton({ model.query = Search() }) { Text(store.tr("Reset Filters", "بازنشانی فیلترها"), color = Color.White) }
            }
        }
    }
}
