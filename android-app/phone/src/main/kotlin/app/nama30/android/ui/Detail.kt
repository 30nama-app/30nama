package app.nama30.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.ask.TitleVerdict
import app.nama30.android.core.AppStore
import app.nama30.android.core.EpisodeMark
import app.nama30.android.core.Opinion
import app.nama30.android.core.Post
import app.nama30.android.core.Prefs
import app.nama30.android.core.ProviderError
import app.nama30.android.core.attempt
import app.nama30.android.core.readable
import app.nama30.android.downloads.DownloadRecord
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.Discover
import app.nama30.android.home.EpisodeLabel
import app.nama30.android.home.EpisodeStill
import app.nama30.android.home.EpisodeStills
import app.nama30.android.home.Trailers
import app.nama30.android.player.AudioMix
import app.nama30.android.player.Episode
import app.nama30.android.player.Manifests
import app.nama30.android.player.MediaSource
import app.nama30.android.player.PlaybackCatalogue
import app.nama30.android.player.PlaybackRequest
import app.nama30.android.player.PlayerActivity
import app.nama30.android.player.natural
import app.nama30.android.tv.PlayOnTVPill
import app.nama30.android.tv.PlayOnTVRow
import app.nama30.android.tv.TVLink
import app.nama30.media.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class DetailModel(private val initial: Post, private val autoPlay: Boolean, private val store: AppStore, private val scope: CoroutineScope, private val context: Context) {
    var detail by mutableStateOf<Post?>(null)
    var catalogue by mutableStateOf<PlaybackCatalogue?>(null)
    var season by mutableStateOf("1")
    var watchlist by mutableStateOf(false)
    var favorite by mutableStateOf(false)
    var membershipLoaded by mutableStateOf(false)
    var changing by mutableStateOf(false)
    var fetching by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var playbackError by mutableStateOf<String?>(null)
    var trailer by mutableStateOf<String?>(null)
    var stills by mutableStateOf(emptyMap<Int, EpisodeStill>())
    var similar by mutableStateOf(emptyList<Post>())
    private var autoStarted = false
    private var language = ""
    private var job: Job? = null

    val post get() = detail ?: initial
    val episodes get() = catalogue?.episodes.orEmpty()
    val seasons get() = episodes.map { it.season }.distinct().sortedWith(natural)
    val resume get() = store.resume(post.id)
    val resumeIndex get() = store.goesOn(post, episodes)?.first ?: 0
    /** What Play does, and for a series with which episode. */
    val playWords: Pair<String, String>
        get() {
            val resuming = store.tr("Resume", "ادامه")
            val play = store.tr("Play", "پخش")
            fun apart(label: String) = "\u2066" + label + "\u2069" // stays in this order in Persian too
            if (episodes.isEmpty()) return resume?.let { resuming to if (post.isSeries && it.episode.isNotEmpty()) apart(Episode.label(it.season, it.episode)) else "" } ?: (play to "")
            val (index, time) = store.goesOn(post, episodes) ?: return play to ""
            return (if (time > 0) resuming else play) to if (post.isSeries && episodes[index].number.isNotEmpty()) apart(episodes[index].label) else ""
        }
    val saved get() = Downloads.saved(store.scope, post)
    fun savedRecord(episode: Episode) = Downloads.saved(store.scope, post, episode, only = episodes.size == 1)
    /** A download that can start before (or without) an answer from 30nama. */
    private val instantDownload: DownloadRecord?
        get() {
            if (episodes.isNotEmpty()) return null
            val records = saved
            if (!post.isSeries) return records.firstOrNull()
            resume?.let { value -> records.firstOrNull { it.localEpisode?.matches(value) == true }?.let { return it } }
            return if (fetching) null else store.goesOn(post, records.mapNotNull { it.localEpisode })?.let { records.getOrNull(it.first) } ?: records.firstOrNull()
        }
    val waitingToPlay get() = fetching && store.signedIn && instantDownload == null

    fun show() { if (language != store.language) load() }
    fun load() {
        language = store.language
        fetching = true
        error = null
        playbackError = null
        membershipLoaded = false
        job?.cancel()
        job = scope.launch {
            coroutineScope {
                val metadata = async { attempt { store.request("single", mapOf("post_id" to initial.id), ttl = 600) } }
                val membership = async { store.membership(initial.id) }
                val early = async { if (store.signedIn) attempt { store.playback(initial) } else null }
                metadata.await()?.let(Post::from)?.let { detail = it }
                launch { trailer = Trailers.find(post) }
                if (detail != null && similar.isEmpty()) launch { similar = Discover.moreLike(post, store).takeIf { it.size >= 3 }.orEmpty() }
                membership.await()?.let { list ->
                    watchlist = list.first
                    favorite = list.second
                    membershipLoaded = true
                }
                val result = early.await()
                if (result != null && result.episodes.isNotEmpty()) catalogue = result
                else if (store.signedIn || post.freeStream || post.freeDownload) try { catalogue = store.playback(post) }
                    catch (problem: CancellationException) { throw problem } catch (problem: Exception) { playbackError = problem.readable }
                episodes.getOrNull(resumeIndex)?.let { season = it.season }
                catalogue?.let { store.noteFinished(post, it) }
                launch {
                    val all = episodes
                    val found = EpisodeStills.load(post, all)
                    stills = found
                    catalogue = catalogue?.named(EpisodeStills.named(all, found)) // for the player and the lists of episodes
                }
                if (detail == null) error = store.tr("Some title details are unavailable.", "برخی جزئیات در دسترس نیست.")
                fetching = false
                if (autoPlay && !autoStarted) { autoStarted = true; start(null) }
            }
        }
    }
    fun play(index: Int? = null, source: MediaSource? = null) { scope.launch { start(index, source) } }
    private suspend fun start(index: Int?, source: MediaSource? = null) {
        // A saved copy starts at once, without asking 30nama for stream links.
        val instant = instantDownload
        if (instant != null && index == null) {
            playbackError = null
            Downloads.playback(instant)?.let { PlayerActivity.open(context, it) }
            return
        }
        val wanted = index ?: resumeIndex
        val known = catalogue
        val item = episodes.getOrNull(wanted)
        if (known != null && item != null && (source == null && savedRecord(item) != null || known.fresh && !known.partial)) {
            playbackError = null
            PlayerActivity.open(context, PlaybackRequest(post, known, wanted, position(item), source = source))
            return
        }
        if (!store.signedIn && !post.freeStream && !post.freeDownload) { store.loginPresented = true; return }
        val old = index?.let(episodes::getOrNull)
        fetching = true
        playbackError = null
        try {
            val result = store.playback(post).named(episodes)
            catalogue = result
            if (result.episodes.isEmpty()) throw ProviderError.Unavailable()
            val chosen = (old?.let { item -> result.episodes.indexOfFirst { it.sameEpisode(item) } }?.takeIf { it >= 0 }) ?: resumeIndex
            PlayerActivity.open(context, PlaybackRequest(post, result, chosen, position(result.episodes[chosen]), source = source))
        } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { playbackError = problem.readable }
        fetching = false
    }
    private fun position(episode: Episode) = store.place(post, episode)
    fun toggleWatchlist() {
        if (!store.signedIn) { store.loginPresented = true; return }
        changing = true
        scope.launch {
            try {
                store.setListed(post, "watchlist", !watchlist)
                watchlist = !watchlist
            } catch (problem: CancellationException) { throw problem } catch (problem: Exception) { error = problem.readable }
            changing = false
        }
    }
}

fun browse(context: Context, url: String) = try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: ActivityNotFoundException) { false }

@Composable
fun DetailPage(screen: Screen.Title) {
    val store = LocalStore.current
    val context = LocalContext.current
    val model = held("detail") { DetailModel(screen.post, screen.play, store, it.scope, context.applicationContext) }
    LaunchedEffect(store.language) { model.show() }
    var removing by remember { mutableStateOf(emptyList<DownloadRecord>()) }
    // Back from the player: the list goes to where it stopped, perhaps in the next season.
    LaunchedEffect(model.resumeIndex) { model.episodes.getOrNull(model.resumeIndex)?.let { model.season = it.season } }
    var earlier by remember(model.season, model.resumeIndex) { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    val post = model.post
    val resume = model.resume
    val mark = store.marks(post)
    if (forgetting) Confirm(store.tr("Remove from Continue Watching?", "از ادامه تماشا حذف شود؟"), store.tr("Remove", "حذف"), { forgetting = false },
        store.tr("Your place is forgotten, and it leaves History and the AI picks. Your rating stays, and so do the marks on episodes.",
            "جای شما فراموش می‌شود و از تاریخچه و پیشنهادهای هوش مصنوعی هم می‌رود. نظر شما و علامت قسمت‌ها می‌ماند.")) { store.dismiss(post) }
    val saved = model.saved
    val title = post.title.value(store.fa)
    if (removing.isNotEmpty()) Confirm(if (removing.size > 1) store.tr("Delete ${removing.size} downloads?", "${removing.size} دانلود حذف شود؟") else store.tr("Delete this download?", "این دانلود حذف شود؟"),
        store.tr("Delete", "حذف"), { removing = emptyList() }) { Downloads.remove(removing) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Box(Modifier.fillMaxWidth().heightIn(max = 460.dp).aspectRatio(16f / 10, matchHeightConstraintsFirst = false).clip(RoundedCornerShape(0.dp))) {
                    Artwork(post.cover ?: post.poster, "", Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.35f to Color.Transparent, 1f to Theme.background)))
                    Text(title, Modifier.align(Alignment.BottomStart).padding(16.dp), fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    model.trailer?.let { id ->
                        Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(12.dp).clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.7f)).clickable(role = Role.Button) { browse(context, "https://www.youtube.com/watch?v=$id") }.padding(horizontal = 14.dp, vertical = 9.dp),
                            Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Glyph(R.drawable.ic_smart_display_fill, size = 18.dp)
                            Text(store.tr("Trailer", "پیش‌نمایش"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp)) {
                    val other = post.title.value(!store.fa)
                    if (other != title && other.isNotEmpty()) Text(other, color = Theme.quiet, fontSize = 19.sp)
                    ScoreBadges(post)
                    post.facts(store.fa).takeIf { it.isNotEmpty() }?.let { Text(it, color = Theme.quiet, fontSize = 14.sp) }
                    if (post.genres.isNotEmpty()) Text(post.genres.joinToString(" · "), color = Theme.quiet, fontSize = 14.sp)
                    Actions(model)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Qualities(model); PlayOnTVPill(post) }
                    if (store.listProblem == post.id) Note(store.tr("Your rating is saved, but your Favorites on 30nama could not be updated.", "نظر شما ذخیره شد، ولی علاقه‌مندی‌های شما در ۳۰نما به‌روز نشد."), R.drawable.ic_warning)
                    store.hidden(post)?.let { hidden ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Glyph(R.drawable.ic_block, size = 18.dp, tint = Theme.quiet)
                            Text(hidden.note(store), Modifier.weight(1f), Theme.quiet, fontSize = 14.sp)
                            TextButton({ store.show(post) }) { Text(store.tr("Show Again", "نمایش دوباره"), color = Theme.red) }
                        }
                    }
                    if (saved.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Glyph(R.drawable.ic_check_circle_fill, size = 18.dp, tint = Theme.green)
                        Text(if (post.isSeries) store.tr("${saved.size} downloaded", "${saved.size} قسمت دانلود شده") else store.tr("Downloaded. Plays from this device.", "دانلود شده؛ از همین دستگاه پخش می‌شود."),
                            Modifier.weight(1f), Theme.green, fontSize = 14.sp)
                        TextButton({ removing = saved }) { Text(if (post.isSeries) store.tr("Delete All", "حذف همه") else store.tr("Delete", "حذف"), color = Theme.red) }
                    }
                    if (model.fetching) Loading(8.dp)
                    model.error?.let { Retry(it) { model.load() } }
                    model.playbackError?.let { Retry(it) { model.load() } }
                    if (store.started(post.id)) Column {
                        if (resume != null) Progress(resume.fraction)
                        Row(Modifier.clickable(role = Role.Button) { forgetting = true }.heightIn(min = 44.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Glyph(R.drawable.ic_close, size = 16.dp, tint = Theme.quiet)
                            Text(store.tr("Remove from Continue Watching", "حذف از ادامه تماشا"), color = Theme.quiet, fontSize = 14.sp)
                        }
                    }
                    Text(post.plot.value(store.fa), fontSize = 16.sp, lineHeight = 24.sp)
                    TitleVerdict(post)
                    if (post.cast.isNotEmpty()) {
                        Text(store.tr("Cast", "بازیگران"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(post.cast.joinToString(" · "), color = Theme.quiet, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                    if (post.isSeries && model.episodes.isNotEmpty()) {
                        val watched = model.episodes.filter { mark(it)?.watched == true }.groupingBy { it.season }.eachCount()
                        val count = watched.values.sum()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(store.tr("Episodes", "قسمت‌ها"), Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            if (count > 0) Text(store.tr("$count of ${model.episodes.size} watched", "$count از ${model.episodes.size} دیده شده"), color = Theme.quiet, fontSize = 13.sp)
                        }
                        if (model.seasons.size > 1) Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Theme.card)) {
                            Picker(store.tr("Season", "فصل"), model.seasons.map { season ->
                                val all = model.episodes.count { it.season == season }
                                val seen = watched[season] ?: 0
                                season to season + if (seen == 0) "" else if (seen == all) "  ✓" else "  ·  \u2066$seen/$all\u2069"
                            }, model.season) { model.season = it }
                        }
                    }
                }
            }
            // Opens where the viewer is: the episodes before it wait behind one row.
            val list = model.episodes.withIndex().filter { it.value.season == model.season }
            val goes = store.goesOn(post, model.episodes)
            val at = list.indexOfFirst { it.index == goes?.first }
            val hidden = if (earlier || at < 3) 0 else at - 1
            if (post.isSeries && hidden > 0) item("earlier") {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { earlier = true }.heightIn(min = 44.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    Glyph(R.drawable.ic_chevron_up, size = 18.dp, tint = Theme.quiet)
                    val first = list.first().value.number
                    val last = list[hidden - 1].value.number
                    Text(store.tr("Episodes $first–$last", "قسمت‌های $first تا $last"), color = Theme.quiet, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (post.isSeries) items(list.drop(hidden), { it.index }) { (index, episode) ->
                val here = if (goes?.first != index) null else if (goes.second > 0) store.tr("You are here", "اینجا هستید") else store.tr("Up next", "بعدی")
                EpisodeRow(index, episode, model, mark(episode), here, onPlay = { model.play(index) }) { removing = listOf(it) }
            }
            item { Box(Modifier.padding(top = 20.dp)) { PosterRail(store.tr("More Like This", "مشابه این عنوان"), model.similar) } }
        }
        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(8.dp).size(40.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) {
            IconButton(R.drawable.ic_arrow_back, store.tr("Back", "بازگشت")) { Nav.back() }
        }
    }
}

@Composable
private fun EpisodeRow(index: Int, episode: Episode, model: DetailModel, mark: EpisodeMark?, here: String?, onPlay: () -> Unit, onDelete: (DownloadRecord) -> Unit) {
    val store = LocalStore.current
    val record = model.savedRecord(episode)
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(10.dp)).background(Theme.card)
        .then(if (here != null) Modifier.border(1.5.dp, Theme.red.copy(alpha = 0.7f), RoundedCornerShape(10.dp)) else Modifier)
        .combinedClickable(onLongClick = { menu = true }, onClick = onPlay).heightIn(min = 64.dp).padding(12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        EpisodeLabel(episode, model.stills[index], Modifier.weight(1f), mark, here)
        if (record != null) IconButton(R.drawable.ic_check_circle_fill, store.tr("Downloaded", "دانلود شده"), tint = Theme.green) { menu = true }
        Box {
            Glyph(R.drawable.ic_chevron_right, size = 20.dp, tint = Theme.quiet)
            DropdownMenu(menu, { menu = false }, containerColor = Theme.card) {
                PlayOnTVRow(model.post, episode) { menu = false }
                val done = mark?.watched == true
                MenuRow(if (done) store.tr("Mark as Not Watched", "این قسمت را ندیده‌ام") else store.tr("Mark as Watched", "این قسمت را دیده‌ام"), if (done) R.drawable.ic_visibility_off else R.drawable.ic_visibility) {
                    menu = false
                    store.setWatched(model.post, episode, !done)
                }
                if (record != null) MenuRow(store.tr("Delete Download", "حذف دانلود"), R.drawable.ic_delete, Theme.red) { menu = false; onDelete(record) }
            }
        }
    }
}

/** What this title is available in. Play itself is not changed: it starts with the quality from Settings. */
@Composable
private fun Qualities(model: DetailModel) {
    val store = LocalStore.current
    val sources = model.episodes.getOrNull(model.resumeIndex)?.sources.orEmpty().filter { !it.local }
    if (sources.isEmpty()) return
    val top = sources.maxOf { it.height }
    Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button) {
        Nav.overlay = Overlay.QualityPicker(model.episodes, model.resumeIndex) { index, source -> model.play(index, source) }
    }.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_high_quality, size = 18.dp)
        Text(store.tr("Quality", "کیفیت") + if (top > 0) store.tr(" · up to ${top}p", " · تا ${top}p") else "", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Glyph(R.drawable.ic_chevron_right, size = 16.dp, tint = Theme.quiet)
    }
}

/** The qualities of a movie or an episode. Choosing one plays it, for this time only. */
@Composable
fun QualityPicker(overlay: Overlay.QualityPicker) {
    val store = LocalStore.current
    val context = LocalContext.current
    val close = { Nav.overlay = null }
    var index by remember { mutableIntStateOf(overlay.index) }
    var sources by remember { mutableStateOf<List<MediaSource>?>(null) }
    BackHandler { close() }
    LaunchedEffect(index) {
        sources = null
        sources = Manifests.inspect(overlay.episodes[index].sources.filter { !it.local }, Device.hdr(context)).filter { it.supported }
    }
    Page(store.tr("Quality", "کیفیت"), onClose = close) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            if (overlay.episodes.size > 1) item {
                Section { Picker(store.tr("Episode", "قسمت"), overlay.episodes.mapIndexed { at, episode -> at to episode.label + " " + episode.title.value(store.fa) }, index) { index = it } }
            }
            val known = sources
            when {
                known == null -> item { Loading() }
                known.isEmpty() -> item { Empty(store.tr("No compatible source is available for this title.", "منبع سازگار برای این عنوان وجود ندارد.")) }
                else -> item {
                    val best = MediaSource.preferred(known, AudioMix.entries.firstOrNull { it.key == Prefs.audioMix })
                    Section(footer = store.tr("Play starts with the quality chosen in Settings. One chosen here is used this time only.",
                        "دکمهٔ پخش با کیفیتی که در تنظیمات انتخاب شده شروع می‌کند. کیفیتی که اینجا انتخاب کنید فقط برای همین بار است.")) {
                        for (source in known) Line(source.label, detail = if (source.id == best?.id) store.tr("Highest", "بالاترین") else null,
                            onClick = { close(); overlay.onPick(index, source) }) { Glyph(R.drawable.ic_play_arrow_fill, size = 20.dp, tint = Theme.quiet) }
                    }
                }
            }
        }
    }
}

/** One compact row: Play with its episode under it, then round icon buttons. On a narrow phone Play shows only its icon. */
@Composable
private fun Actions(model: DetailModel) = BoxWithConstraints {
    val store = LocalStore.current
    val post = model.post
    val wide = maxWidth >= 372.dp
    // What the eye button just did, shown for a moment.
    var wording by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(wording) { if (wording != null) { delay(2000); wording = null } }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        val (verb, next) = model.playWords
        PlayButton(verb, wide, next, !model.waitingToPlay) { model.play() }
        val ready = !model.changing && (!store.signedIn || model.membershipLoaded)
        ActionIcon(if (model.watchlist) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark, store.tr("Watchlist", "لیست تماشا"), model.watchlist, ready) { model.toggleWatchlist() }
        RateButton(model)
        if (store.signedIn || post.freeDownload) ActionIcon(R.drawable.ic_download, store.tr("Download", "دانلود"), false) {
            Nav.overlay = Overlay.DownloadPicker(post, model.episodes.getOrNull(model.resumeIndex)?.id.orEmpty())
        }
        val watched = store.isWatched(post.id)
        Box {
            ActionIcon(if (watched) R.drawable.ic_visibility_fill else R.drawable.ic_visibility, if (watched) store.tr("Watched", "دیده شده") else store.tr("Mark as Watched", "علامت‌گذاری به عنوان دیده شده"), watched) {
                store.setWatched(post, !watched)
                wording = if (!watched) store.tr("Watched", "دیده شده") else store.tr("Not watched", "دیده نشده")
            }
            var last by remember { mutableStateOf("") }
            wording?.let { last = it }
            androidx.compose.animation.AnimatedVisibility(wording != null, Modifier.align(Alignment.TopCenter).offset(y = (-32).dp).wrapContentWidth(unbounded = true), fadeIn(), fadeOut()) {
                Text(last, Modifier.background(Theme.card, CircleShape).padding(horizontal = 9.dp, vertical = 5.dp), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}
/** One button for what you think of a title. It opens three choices; pressing the current one again takes it back. */
@Composable
private fun RateButton(model: DetailModel) = Box {
    val store = LocalStore.current
    val post = model.post
    val opinion = store.opinion(post.id, model.favorite)
    var open by remember { mutableStateOf(false) }
    ActionIcon(opinion?.filled ?: R.drawable.ic_thumb_up, store.tr("Rate", "نظر شما") + if (opinion == null) "" else ": " + opinion.name(store), opinion != null) { open = true }
    DropdownMenu(open, { open = false }, containerColor = Theme.card) {
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
            for (value in Opinion.entries) {
                val on = value == opinion
                Column(Modifier.width(84.dp).clickable(role = Role.Button) {
                    store.rate(post, if (on) null else value)
                    model.favorite = false // from here on this device's own answer counts
                    open = false
                }.semantics { selected = on }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.size(54.dp).background(if (on) Theme.red else Color.White.copy(alpha = 0.12f), CircleShape), Alignment.Center) { Glyph(if (on) value.filled else value.icon, size = 26.dp) }
                    Text(value.name(store), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 2)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
        HideRows(post) { open = false }
    }
}
@Composable
private fun ActionIcon(@DrawableRes icon: Int, label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.size(36.dp).alpha(if (enabled) 1f else 0.5f).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Glyph(icon, label, 19.dp, if (on) Theme.red else Color.White)
    }
