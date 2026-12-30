package app.nama30.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Category
import app.nama30.android.core.Post
import app.nama30.android.home.AwardQuery
import app.nama30.android.home.Catalogue
import app.nama30.android.player.Episode
import app.nama30.android.player.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

enum class Tab(val icon: Int, private val en: String, private val fa: String) {
    HOME(R.drawable.ic_home, "Home", "خانه"), BROWSE(R.drawable.ic_grid_view, "Browse", "مرور"), SEARCH(R.drawable.ic_search, "Search", "جستجو"),
    TV(R.drawable.ic_tv, "TV", "تلویزیون"), LIBRARY(R.drawable.ic_bookmark, "My List", "فهرست من"), SETTINGS(R.drawable.ic_settings, "Settings", "تنظیمات");
    fun title(store: AppStore) = store.tr(en, fa)
    companion object {
        /** A phone has room for five; Settings is behind the gear at the top there. */
        val bar = entries.filter { it != SETTINGS }
    }
}

/** Every page below a tab. */
sealed interface Screen {
    data object Root : Screen
    data class Title(val post: Post, val play: Boolean = false) : Screen
    data object AdvancedSearch : Screen
    data class Results(val fields: Map<String, String>) : Screen
    data class Archive(val category: Category) : Screen
    data class Shelf(val shelf: Catalogue.Shelf) : Screen
    data class Awards(val query: AwardQuery) : Screen
    data object Watched : Screen
    data object Taste : Screen
    data object Downloads : Screen
    data class Ask(val text: String) : Screen
    data object AI : Screen
    data object AskKey : Screen
    data object TV : Screen
    data object Settings : Screen
}

/** Pages that cover everything until they are closed. */
sealed interface Overlay {
    data object TastePicker : Overlay
    data class DownloadPicker(val post: Post, val episode: String) : Overlay
    class QualityPicker(val episodes: List<Episode>, val index: Int, val onPick: (Int, MediaSource) -> Unit) : Overlay
}

/** An open page. What it loaded stays here, so going back shows it as it was. */
class Entry(val screen: Screen) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val held = mutableMapOf<String, Any>()
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> hold(key: String, make: () -> T): T = held.getOrPut(key, make) as T
    fun close() = scope.cancel()
}
val LocalEntry = compositionLocalOf<Entry> { error("No page") }
@Composable
fun <T : Any> held(key: String, make: (Entry) -> T): T = LocalEntry.current.let { entry -> entry.hold(key) { make(entry) } }

object Nav {
    var tab by mutableStateOf(Tab.HOME)
        private set
    var overlay by mutableStateOf<Overlay?>(null)
    private val stacks = Tab.entries.associateWith { mutableStateListOf(Entry(Screen.Root)) }
    val stack: List<Entry> get() = stacks.getValue(tab)

    fun open(screen: Screen) { stacks.getValue(tab).add(Entry(screen)) }
    fun back() { stacks.getValue(tab).let { if (it.size > 1) it.removeAt(it.lastIndex).close() } }
    /** Choosing the open tab again goes back to its first page. */
    fun select(new: Tab) {
        if (new == tab) while (stack.size > 1) back() else tab = new
    }
    /** The first page of a tab, whatever was open. */
    fun home(new: Tab) {
        overlay = null
        tab = new
        while (stack.size > 1) back()
    }
    /** Another account starts again from the first page. */
    fun reset() {
        for (stack in stacks.values) {
            stack.forEach { it.close() }
            stack.clear()
            stack.add(Entry(Screen.Root))
        }
        overlay = null
    }
}
