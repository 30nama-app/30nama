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
        PosterGrid(pages.posts, pages.grid, own, pages.notes, header) {
            val error = pages.error
            when {
                pages.loading -> Loading()
                error != null -> Retry(error) { pages.load() }
                pages.more && pages.page > 0 -> QuietButton(store.tr("Load More", "نمایش بیشتر")) { pages.load() }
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
    val pages = held("pages") { entry -> Pages<app.nama30.android.home.AwardQuery>(entry.scope, enough = 18, turns = 8) { key, page -> Discover.page(key, page, store) } }
    val menu = held("menu") { mutableStateOf(false) }
    val categories = award?.let { Catalogue.shared.awards(it.ceremony) }.orEmpty()
    val row = held("categories") { LazyListState(categories.indexOf(award).coerceAtLeast(0)) }
    LaunchedEffect(query.value) { pages.show(query.value); News.opened(query.value.award) }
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
            PagesGrid(pages)
        }
    }
}

/** Everything finished or marked as watched, the ones you liked first. */
@Composable
fun WatchedPage() {
    val store = LocalStore.current
    val posts = store.watchAgain
    PosterGrid(posts, held("grid") { LazyGridState() }, own = true) { if (posts.isEmpty()) Empty(store.tr("Nothing here yet", "هنوز موردی وجود ندارد")) }
}
