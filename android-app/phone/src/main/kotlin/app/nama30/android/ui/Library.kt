package app.nama30.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.ProgressRecord
import app.nama30.android.core.readable
import app.nama30.android.home.Found
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private class LibraryModel(private val store: AppStore, private val scope: CoroutineScope) {
    var group by mutableStateOf("watchlist")
    var records by mutableStateOf(emptyList<ProgressRecord>())
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    private var job: Job? = null
    /** The list, the language, and what was added or removed here, so a change shows on return and nothing else reloads it. */
    val lists = Pages<List<Any>>(scope) { key, page -> if (store.onDeviceOnly) Found(store.data.lists["${key[0]}"].orEmpty(), false) else numbered(store, "user_list", mapOf("action" to "list", "group" to "${key[0]}", "orderby" to "add_list", "order" to "DESC"), page) }
    fun key() = listOf(group, store.language, store.taste.marks.filterValues { if (group == "favorite") it.favorite else it.watchlist }.keys)
    val continued = LazyListState()
    val history = LazyListState()

    fun load() {
        job?.cancel()
        error = null
        val own = { store.data.history.values.filter { !it.finished && it.id !in store.data.dismissed }.sortedByDescending { it.updated } }
        if (!store.signedIn) { records = own(); loading = false; return }
        loading = true
        job = scope.launch {
            try { records = store.continueWatching(store.request("continue_watching")) }
            catch (problem: CancellationException) { throw problem } catch (problem: Exception) { records = own(); error = problem.readable }
            loading = false
        }
    }
    fun remove(record: ProgressRecord) {
        records = records.filter { it.id != record.id }
        store.dismiss(record.post)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryPage() {
    val store = LocalStore.current
    val model = held("library") { LibraryModel(store, it.scope) }
    val group = model.group
    LaunchedEffect(group, store.language) {
        if (group == "continue") model.load() else if (group != "history" && store.signedIn) model.lists.show(model.key())
    }
    Column(Modifier.fillMaxSize()) {
        Segments(listOf("watchlist" to store.tr("Watchlist", "تماشا"), "favorite" to store.tr("Favorites", "علاقه‌ها"), "continue" to store.tr("Continue", "ادامه"), "history" to store.tr("History", "تاریخچه")),
            group, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { model.group = it }
        when {
            group == "continue" || group == "history" -> {
                val records = if (group == "history") store.data.history.values.sortedByDescending { it.updated } else model.records
                PullToRefreshBox(false, { if (group == "continue") model.load() }, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), if (group == "history") model.history else model.continued, PaddingValues(vertical = 8.dp)) {
                        if (group == "continue") model.error?.let { item { Text(it, Modifier.padding(16.dp), Theme.quiet) } }
                        if (group == "continue" && model.loading && records.isEmpty()) item { Loading() }
                        else if (records.isEmpty()) item { Empty(store.tr("Nothing here yet", "هنوز موردی وجود ندارد")) }
                        items(records, { it.id }) { record -> Record(record, if (group == "continue") model::remove else null) }
                    }
                }
            }
            store.signedIn -> PagesGrid(model.lists, own = true)
            else -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Empty(store.tr("Sign in to see your library", "برای دیدن فهرست وارد شوید"), R.drawable.ic_bookmark)
                Button({ store.loginPresented = true }) { Text(store.tr("Sign In", "ورود")) }
            }
        }
    }
}
@Composable
private fun Record(record: ProgressRecord, onRemove: ((ProgressRecord) -> Unit)?) {
    val store = LocalStore.current
    val title = record.post.title.value(store.fa)
    Row(Modifier.fillMaxWidth().clickable { Nav.open(Screen.Title(record.post)) }.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Artwork(record.post.poster, "", Modifier.size(55.dp, 82.dp).clip(RoundedCornerShape(5.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (record.episode.isNotEmpty()) Text("S${record.season} · E${record.episode}", color = Theme.quiet, fontSize = 12.sp)
            Progress(record.fraction)
        }
        if (onRemove != null) IconButton(R.drawable.ic_close, store.tr("Dismiss", "حذف"), 20.dp, Theme.quiet) { onRemove(record) }
    }
}
