package app.nama30.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.core.AppStore
import app.nama30.android.core.Post
import app.nama30.android.core.readable
import app.nama30.android.home.AwardQuery
import app.nama30.android.home.Catalogue
import app.nama30.android.home.Discover
import app.nama30.android.home.Found
import app.nama30.android.home.News
import app.nama30.android.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A list that grows page by page. `K` is what it currently shows, such as an order or a filter. */
class Pages<K : Any>(private val scope: CoroutineScope, private val enough: Int = 6, private val turns: Int = 4, private val fetch: suspend (K, Int) -> Found) {
    var posts by mutableStateOf(emptyList<Post>())
        private set
    var notes by mutableStateOf(emptyMap<String, List<String>>())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var more by mutableStateOf(true)
        private set
    /** Pages read so far. */
    var page by mutableStateOf(0)
        private set
    val grid = LazyGridState()
    private var shown: K? = null
    private var job: Job? = null

    /** Loads the first page, unless this list is already there. */
    fun show(key: K) { if (shown != key) reload(key) }
    fun reload(key: K? = shown) {
        shown = key ?: return
        posts = emptyList()
        notes = emptyMap()
        page = 0
        more = true
        job?.cancel()
        loading = false
        load()
    }
    fun load() {
        val key = shown ?: return
        if (loading) return
        loading = true
        error = null
        job = scope.launch {
            try {
                val before = posts.size
                // Filters can empty a page, so go on until there is something to see.
                for (turn in 0 until turns) {
                    if (!more || posts.size - before >= enough) break
                    val result = fetch(key, page)
                    posts = (posts + result.posts).distinctBy { it.id }
                    if (result.notes.isNotEmpty()) notes = notes + result.notes.mapValues { notes[it.key].orEmpty() + it.value }
                    page++
                    more = result.more
                }
                loading = false
            } catch (problem: CancellationException) { throw problem } catch (problem: Exception) {
                error = problem.readable
                loading = false
            }
        }
    }
}

/** 30nama's own numbered pages. */
suspend fun numbered(store: AppStore, action: String, fields: Map<String, String>, page: Int): Found {
    val result = store.request(action, fields + ("page" to "${page + 1}"))
    return Found(result.posts, page + 1 < result["pages"].int)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <K : Any> PagesGrid(pages: Pages<K>, own: Boolean = false, header: LazyGridScope.() -> Unit = {}) {
    val store = LocalStore.current
    PullToRefreshBox(false, { pages.reload() }, Modifier.fillMaxSize()) {
        // Your own lists show everything.
        PosterGrid(if (own) pages.posts else pages.posts.filter { !store.titleHidden(it.id) }, pages.grid, own, pages.notes, header) {
            val error = pages.error
            when {
                error != null -> Retry(error) { pages.load() }
                pages.loading || pages.more && pages.page > 0 -> MoreLoader(pages.grid, pages.loading) { pages.load() }
                pages.posts.isEmpty() && pages.page > 0 -> Empty(store.tr("No titles", "عنوانی یافت نشد"))
            }
        }
    }
}

@Composable
fun ResultsPage(fields: Map<String, String>) {
    val store = LocalStore.current
    val pages = held("pages") { entry -> Pages<Map<String, String>>(entry.scope) { key, page -> numbered(store, "advanced_search", key, page) } }
    LaunchedEffect(Unit) { pages.show(fields) }
    PagesGrid(pages)
}

@Composable
fun ArchivePage(category: String) {
    val store = LocalStore.current
    val sort = held("sort") { mutableStateOf("date") }
    val pages = held("pages") { entry ->
        Pages<String>(entry.scope) { key, page -> numbered(store, "archive", mapOf("slugs" to category, "streamonly" to "true", "orderby" to key, "order" to "desc"), page) }
    }
    LaunchedEffect(sort.value) { pages.show(sort.value) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Segments(listOf("date" to store.tr("Newest", "جدیدترین"), "favorite" to store.tr("Popular", "محبوب‌ترین"), "update" to store.tr("Updated", "به‌روز شده")),
            sort.value, Modifier.padding(horizontal = 16.dp)) { sort.value = it }
        PagesGrid(pages)
    }
}

/** One streaming service or studio. */
@Composable
fun ShelfPage(shelf: Catalogue.Shelf) {
    val store = LocalStore.current
    val series = held("series") { mutableStateOf(true) }
    val pages = held("pages") { entry -> Pages<Boolean>(entry.scope, enough = 30, turns = 100) { key, page -> Discover.page(shelf, key, page, store) } }
    LaunchedEffect(series.value) { pages.show(series.value) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!shelf.studio) Segments(listOf(true to store.tr("Series", "سریال‌ها"), false to store.tr("Movies", "فیلم‌ها")), series.value, Modifier.padding(horizontal = 16.dp)) { series.value = it }
        PagesGrid(pages)
    }
}

/** Winners and nominees of one award, one year, or an Advanced Search. */
@Composable
fun AwardsPage(start: Screen.Awards) {
    val store = LocalStore.current
    val query = held("query") { mutableStateOf(start.query) }
    val award = Catalogue.shared.awards.firstOrNull { it.id == query.value.award }
    val pages = held("pages") { entry -> Pages<AwardQuery>(entry.scope, enough = 18, turns = 8) { key, page -> Discover.page(key, page, store) } }
    val menu = held("menu") { mutableStateOf(false) }
    val categories = award?.let { Catalogue.shared.awards(it.ceremony) }.orEmpty()
    val row = held("categories") { LazyListState(categories.indexOf(award).coerceAtLeast(0)) }
    val names = held("names") { entry -> AwardNames(entry.scope) }
    LaunchedEffect(query.value) {
        if (query.value.asksPosts) return@LaunchedEffect pages.show(query.value)
        names.show(query.value, store)
        if (News.opened(query.value.award)) names.show(query.value, store, again = true)
    }
    val name = Catalogue.shared.ceremonies.firstOrNull { it.id == award?.ceremony }?.name(store.fa) ?: store.tr("Main Awards", "جوایز اصلی")
    Page(if (query.value.year > 0) "$name ${query.value.year}" else name, actions = {
        IconButton(R.drawable.ic_calendar_month, store.tr("Year", "سال")) { menu.value = true }
        Choices(menu.value, listOf(0 to store.tr("All Years", "همه سال‌ها")) + News.years(query.value.award).map { it to it.toString() }, query.value.year,
            { menu.value = false }) { query.value = query.value.copy(year = it) }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (categories.isNotEmpty()) LazyRow(state = row, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, { it.id }) { item ->
                    val on = item.id == award?.id
                    Text(item.category(store.fa), Modifier.clip(CircleShape).background(if (on) Theme.red else Theme.card).selectable(on, role = Role.Tab) {
                        // The year stays when the other category has it too.
                        query.value = query.value.copy(award = item.id, year = query.value.year.takeIf { it in News.years(item.id) } ?: 0)
                    }.padding(horizontal = 14.dp, vertical = 9.dp), Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (award?.hasNominees != false) Segments(listOf(true to store.tr("Winners", "برندگان"), false to store.tr("Nominees", "نامزدها")),
                query.value.winners, Modifier.padding(horizontal = 16.dp)) { query.value = query.value.copy(winners = it) }
            if (query.value.asksPosts) PagesGrid(pages) else AwardGrid(names)
        }
    }
}

/** The whole list at once, as its names and posters are known beforehand. Each title is looked up on 30nama when it comes into view. */
private class AwardNames(private val scope: CoroutineScope) {
    var rows by mutableStateOf<List<News.Row>?>(null)
        private set
    val found = mutableStateMapOf<String, Discover.Known>()
    /** Tapped before 30nama had answered. */
    var waiting by mutableStateOf<String?>(null)
    var failed by mutableStateOf<String?>(null)
    val grid = LazyGridState()
    private var shown: AwardQuery? = null
    private val stopped = mutableSetOf<String>()

    fun show(query: AwardQuery, store: AppStore, again: Boolean = false) {
        if (query == shown && !again) return
        if (query != shown) { waiting = null; scope.launch { grid.scrollToItem(0) } }
        shown = query
        rows = News.rows(query).onEach { row -> if (row.id !in found) Discover.known(row.item, store)?.let { found[row.id] = it } }
    }
    /** Titles 30nama failed on are asked for again by a tap. */
    fun tap(row: News.Row, store: AppStore) {
        waiting = row.id
        if (stopped.remove(row.id)) scope.launch { look(row, store) }
    }
    suspend fun look(row: News.Row, store: AppStore) {
        val known = found[row.id]
        if (known != null && !known.old || row.id in stopped) return
        try {
            val post = Discover.look(row.item, again = known != null, store)
            found[row.id] = Discover.Known(post)
            if (waiting == row.id) { waiting = null; if (post != null) Nav.open(Screen.Title(post)) }
        } catch (error: CancellationException) { if (waiting == row.id) waiting = null; throw error } catch (error: Exception) {
            stopped += row.id
            if (waiting == row.id) { waiting = null; failed = error.readable }
        }
    }
}

@Composable
private fun AwardGrid(names: AwardNames) {
    val store = LocalStore.current
    val seen = mutableSetOf<String>()
    val rows = names.rows.orEmpty().filter { row -> names.found[row.id]?.post?.let { !store.titleHidden(it.id) && seen.add(it.id) } ?: true }
    LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize(), names.grid, PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        items(rows, { it.id }) { row ->
            // Stops when it is scrolled past, so what is on screen comes first.
            LaunchedEffect(row.id) { names.look(row, store) }
            val known = names.found[row.id]
            val post = known?.post
            if (post != null) PosterCard(post, note = row.people.joinToString("\n").ifEmpty { null })
            else ListedCard(row, missing = known != null, waiting = names.waiting == row.id) { names.tap(row, store) }
        }
        if (names.rows?.isEmpty() == true) wide { Empty(store.tr("No titles", "عنوانی یافت نشد")) }
    }
    names.failed?.let { message ->
        AlertDialog({ names.failed = null }, containerColor = Theme.card, text = { Text(message, color = Color.White) },
            confirmButton = { TextButton({ names.failed = null }) { Text(store.tr("OK", "باشه"), color = Theme.red) } })
    }
}

/** An award title as the list knows it, before 30nama's own takes its place, or when 30nama does not have it. */
@Composable
private fun ListedCard(row: News.Row, missing: Boolean, waiting: Boolean, onTap: () -> Unit) {
    val store = LocalStore.current
    val item = row.item
    Column(if (missing) Modifier else Modifier.clickable(role = Role.Button, onClick = onTap), Arrangement.spacedBy(7.dp)) {
        Box(Modifier.aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp)), Alignment.Center) {
            Artwork(if (item.imdb.isEmpty()) null else "https://images.metahub.space/poster/medium/${item.imdb}/img", item.title, Modifier.fillMaxSize().alpha(if (waiting) 0.5f else 1f), dim = missing)
            if (missing) Column(Modifier.padding(8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Glyph(R.drawable.ic_block)
                Text(store.tr("Not on 30nama", "در ۳۰نما نیست"), fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            } else if (waiting) Busy()
        }
        Text(if (item.year > 0) "${item.title} ${item.year}" else item.title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 2,
            overflow = TextOverflow.Ellipsis, color = if (missing) Theme.quiet else Color.White)
        if (row.people.isNotEmpty()) Text(row.people.joinToString("\n"), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, color = Theme.quiet)
    }
}

/** Everything finished or marked as watched, the ones you liked first. */
@Composable
fun WatchedPage() {
    val store = LocalStore.current
    val posts = store.watchAgain
    PosterGrid(posts, held("grid") { LazyGridState() }, own = true) { if (posts.isEmpty()) Empty(store.tr("Nothing here yet", "هنوز موردی وجود ندارد")) }
}
