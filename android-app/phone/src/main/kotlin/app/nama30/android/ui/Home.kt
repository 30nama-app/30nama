package app.nama30.android.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.nama30.android.R
import app.nama30.android.ask.PickRail
import app.nama30.android.core.AppStore
import app.nama30.android.core.Category
import app.nama30.android.core.J
import app.nama30.android.core.Localized
import app.nama30.android.core.Opinion
import app.nama30.android.core.Post
import app.nama30.android.core.ProgressRecord
import app.nama30.android.core.attempt
import app.nama30.android.core.readable
import app.nama30.android.home.AwardQuery
import app.nama30.android.home.Catalogue
import app.nama30.android.home.Discover
import app.nama30.android.home.HeroSlide
import app.nama30.android.home.News
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Everything finished is left out; the latest comes first. */
private fun AppStore.unfinished() = data.history.values.filter { !it.finished && it.id !in data.dismissed }.sortedByDescending { it.updated }

class HomeModel(private val store: AppStore, private val scope: CoroutineScope) {
    var home by mutableStateOf(J.Null)
        private set
    var records by mutableStateOf(emptyList<ProgressRecord>())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    private var language = ""
    private var job: Job? = null

    init {
        // The page itself may be covered by a title while these change.
        scope.launch { snapshotFlow { store.taste }.drop(1).collect { Discover.tasteChanged(store, home) } }
        scope.launch {
            snapshotFlow { store.data.history to store.data.dismissed }.drop(1).collect {
                val current = records.filter { it.id !in store.data.dismissed }.mapNotNull { store.resume(it.id) ?: store.readyForNext(it.id) }
                records = (current + store.localProgress(records.map { it.id }.toSet())).distinctBy { it.id }.sortedByDescending { it.updated }
            }
        }
    }
    fun show() { if (language != store.language) load() }
    fun load() {
        language = store.language
        loading = true
        error = null
        job?.cancel()
        job = scope.launch {
            Discover.start(store, home)
            launch { store.sendDismissals() }
            coroutineScope {
                val watching = async { if (store.signedIn) attempt { store.request("continue_watching", retry = false) } else null }
                try {
                    val value = store.request("home_stream")
                    home = value
                    Discover.start(store, value)
                    // Asked once, when Home opens for the first time.
                    if (!store.taste.asked && !store.loginPresented && Nav.overlay == null) Nav.overlay = Overlay.TastePicker
                } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { error = problem.readable }
                records = watching.await()?.let(store::continueWatching) ?: store.unfinished()
            }
            loading = false
        }
    }
    fun remove(post: Post) {
        records = records.filter { it.id != post.id }
        store.dismiss(post)
    }
    /** What you were watching, then this week's popular titles. 30nama's own picks fill in until those are ready. */
    val slides: List<HeroSlide>
        get() {
            val result = mutableListOf<HeroSlide>()
            records.firstOrNull { !it.finished && it.id !in store.data.dismissed }?.let { result += HeroSlide("continue", Localized("Continue Watching", "ادامه تماشا"), it.post) }
            result += Discover.heroes.filter { it.post.id != result.firstOrNull()?.post?.id }
            for (post in home["hero_header"].posts) if (result.size < 5 && store.hidden(post) == null && result.none { it.post.id == post.id })
                result += HeroSlide("featured:" + post.id, Localized("Featured", "ویژه"), post)
            return result.distinctBy { it.id }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomePage() {
    val store = LocalStore.current
    val model = held("home") { HomeModel(store, it.scope) }
    LaunchedEffect(store.language) { model.show() }
    LifecycleResumeEffect(Unit) { Discover.turnIfDue(store); onPauseOrDispose {} }
    val slides = model.slides
    PullToRefreshBox(false, { model.load() }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            if (model.loading && model.home.isNull) item("loading") { Loading(if (slides.isEmpty()) 60.dp else 8.dp) }
            model.error?.let { item("error") { Retry(it) { model.load() } } }
            if (slides.isNotEmpty()) item("heroes") { HeroCarousel(slides) }
            if (model.records.isNotEmpty()) item("continue") {
                PosterRail(store.tr("Continue Watching", "ادامه تماشا"), model.records.map { it.post }, model.records.associate { it.id to it.fraction }, own = true, onRemove = model::remove)
            }
            item("picks") { PickRail(Discover.rows.flatMap { it.posts }.take(6)) }
            items(Discover.rows, { it.id }) { PosterRail(it.title.value(store.fa), it.posts, more = it.more) }
            if (!model.home.isNull && store.taste.marks.values.none { it.opinion == Opinion.LIKE || it.opinion == Opinion.LOVE }) item("taste") {
                OutlinedButton({ Nav.overlay = Overlay.TastePicker }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Glyph(R.drawable.ic_thumb_up, size = 18.dp)
                    Text(store.tr("Pick titles you like for better suggestions", "برای پیشنهاد بهتر، عنوان‌های محبوبتان را انتخاب کنید"), Modifier.padding(start = 8.dp), Color.White)
                }
            }
            if (!model.loading && model.error == null && model.home.fields.isEmpty()) item("empty") { Empty(store.tr("No titles available", "عنوانی یافت نشد")) }
        }
    }
}

@Composable
private fun HeroCarousel(slides: List<HeroSlide>) {
    val pager = rememberPagerState { slides.size }
    val still = still()
    // Moves on by itself; a swipe starts the wait again.
    LaunchedEffect(pager.settledPage, slides.map { it.id }, still) {
        if (slides.size < 2 || still) return@LaunchedEffect
        while (true) {
            delay(7000)
            if (!pager.isScrollInProgress) pager.animateScrollToPage((pager.currentPage + 1) % slides.size, animationSpec = tween(500))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(pager, Modifier.fillMaxWidth().height(380.dp), key = { slides.getOrNull(it)?.id ?: it }) { index -> slides.getOrNull(index)?.let { Hero(it) } }
        Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(6.dp)) {
            slides.indices.forEach { Box(Modifier.width(if (it == pager.currentPage) 18.dp else 6.dp).height(6.dp).background(if (it == pager.currentPage) Theme.red else Color.White.copy(alpha = 0.3f), CircleShape)) }
        }
    }
}
@Composable
private fun Hero(slide: HeroSlide) {
    val store = LocalStore.current
    val post = slide.post
    val title = post.title.value(store.fa)
    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp)).clickable { Nav.open(Screen.Title(post)) }.semantics { contentDescription = title }) {
        Artwork(post.cover ?: post.poster, title, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f))))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp), Arrangement.spacedBy(8.dp)) {
            Text(slide.label.value(store.fa), color = Theme.red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(title, fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            ScoreBadges(post)
            post.facts(store.fa).takeIf { it.isNotEmpty() }?.let { Text(it, color = Theme.quiet, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(post.plot.value(store.fa), fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            PlayButton(if (store.resume(post.id) != null) store.tr("Resume", "ادامه") else store.tr("Play", "پخش")) { Nav.open(Screen.Title(post, play = true)) }
        }
    }
}
/** `detail`: which episode, in small under the label. */
@Composable
fun PlayButton(label: String, wide: Boolean = true, detail: String = "", enabled: Boolean = true, onClick: () -> Unit) =
    Row(Modifier.height(36.dp).clip(CircleShape).background(if (enabled) Theme.red else Theme.red.copy(alpha = 0.5f)).clickable(enabled, onClick = onClick)
        .padding(horizontal = 16.dp).semantics(mergeDescendants = true) { contentDescription = "$label $detail".trim() }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_play_arrow_fill, size = 20.dp)
        if (wide && detail.isEmpty()) Text(label, Modifier.clearAndSetSemantics {}, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        else if (wide) Column(Modifier.clearAndSetSemantics {}) {
            Text(label, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(detail, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }

private class BrowseModel(private val store: AppStore, private val scope: CoroutineScope) {
    var categories by mutableStateOf(emptyList<Category>())
    var genres by mutableStateOf(emptyList<Category>())
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    private var language = ""
    fun show() { if (language != store.language) load() }
    fun load() {
        language = store.language
        loading = true
        error = null
        scope.launch {
            try {
                val value = store.request("menu", ttl = 21600)
                categories = value["categories"].array.mapNotNull(Category::from).distinctBy { it.id }
                genres = value["genres"].array.mapNotNull(Category::from).distinctBy { it.id }
            } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { error = problem.readable }
            loading = false
        }
    }
}

@Composable
fun BrowsePage() {
    val store = LocalStore.current
    val model = held("browse") { BrowseModel(store, it.scope) }
    val years = held("years") { mutableStateOf(false) }
    LaunchedEffect(store.language) { model.show() }
    LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp)) {
        item { Section { Opens(store.tr("Advanced Search", "جستجوی پیشرفته"), R.drawable.ic_tune, Screen.AdvancedSearch) } }
        if (model.loading) item { Loading() }
        model.error?.let { item { Retry(it) { model.load() } } }
        if (model.categories.isNotEmpty()) item { Section(store.tr("Categories", "دسته‌ها")) { model.categories.forEach { Opens(it.name, screen = Screen.Archive(it)) } } }
        item { Section(store.tr("Streaming Services", "سرویس‌های پخش")) { Catalogue.shared.services.forEach { Opens(it.name(store.fa), screen = Screen.Shelf(it)) } } }
        item { Section(store.tr("Studios", "استودیوها")) { Catalogue.shared.studios.forEach { Opens(it.name(store.fa), screen = Screen.Shelf(it)) } } }
        item {
            Section(store.tr("Awards", "جوایز")) {
                Catalogue.shared.ceremonies.forEach { Opens(it.name(store.fa), screen = Screen.Awards(AwardQuery(Catalogue.shared.awards(it.id).first().id, winners = true))) }
                Line(store.tr("Nominees by Year", "نامزدها بر اساس سال"), value = if (years.value) "−" else "+", onClick = { years.value = !years.value })
                if (years.value) News.years().forEach { Opens(it.toString(), screen = Screen.Awards(AwardQuery(year = it))) }
            }
        }
        if (model.genres.isNotEmpty()) item {
            Section(store.tr("Genres", "ژانرها"), store.tr("Tap the eye of a genre to hide it from suggestions.", "برای پنهان کردن یک ژانر از پیشنهادها، چشم کنار آن را بزنید.")) {
                for (genre in model.genres) {
                    val hidden = store.genreHidden(genre.id)
                    Line(genre.name, Modifier.heightIn(min = 50.dp), color = if (hidden) Theme.quiet else Color.White, detail = if (hidden) store.tr("Hidden by you", "پنهان شده") else null,
                        onClick = { Nav.open(Screen.Archive(genre)) }) {
                        IconButton(if (hidden) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                            if (hidden) store.tr("Show ${genre.name} Again", "نمایش دوبارهٔ ${genre.name}") else store.tr("Don't Show ${genre.name}", "${genre.name} را نشان نده"),
                            20.dp, if (hidden) Theme.red else Theme.quiet) { store.hideGenre(genre.id, genre.name, !hidden) }
                    }
                }
            }
        }
    }
}
