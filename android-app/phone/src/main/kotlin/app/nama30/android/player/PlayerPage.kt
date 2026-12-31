package app.nama30.android.player

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Prefs
import app.nama30.android.home.EpisodeLabel
import app.nama30.android.home.EpisodeStill
import app.nama30.android.home.EpisodeStills
import app.nama30.android.tv.TVLink
import app.nama30.android.ui.Busy
import app.nama30.android.ui.Check
import app.nama30.android.ui.Glyph
import app.nama30.android.ui.IconButton
import app.nama30.android.ui.Line
import app.nama30.android.ui.LocalStore
import app.nama30.android.ui.Section
import app.nama30.android.ui.Stepper
import app.nama30.android.ui.SubtitleStyle
import app.nama30.android.ui.Theme
import app.nama30.android.ui.clock
import app.nama30.media.EngineKind
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.delay

private enum class Panel(@DrawableRes val icon: Int, private val en: String, private val fa: String) {
    QUALITY(R.drawable.ic_high_quality, "Quality", "کیفیت"), SUBTITLES(R.drawable.ic_subtitles, "Subtitles", "زیرنویس"), AUDIO(R.drawable.ic_graphic_eq, "Audio", "صدا"),
    SPEED(R.drawable.ic_speed, "Speed", "سرعت"), EPISODES(R.drawable.ic_list, "Episodes", "قسمت‌ها");
    fun title(store: AppStore) = store.tr(en, fa)
}
private fun times(speed: Float) = (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString()) + "×"
private fun rate(bytes: Double) = "${Math.round(bytes * 8 / 1_000_000)} Mbit/s"
private fun PlayerModel.megabytes() = ready?.let { " (${it.bytes / 1_048_576} MB)" } ?: ""
private fun PlayerModel.readyText(store: AppStore) =
    if (playingDownload || loading || buffered < elapsed + 1) "" else "  ·  " + clock(buffered - elapsed) + " " + store.tr("ready", "آماده") + megabytes()
/** The usual name of a resolution: a wide 1920×800 film is 1080p. */
private fun PlayerModel.resolution() = max(actualHeight, listOf(4320, 2160, 1440, 1080, 720, 576, 480, 360).firstOrNull { actualWidth in (it * 16 / 9 - 16)..(it * 16 / 9 + 16) } ?: 0)

@Composable
fun PlayerPage(model: PlayerModel, activity: PlayerActivity) {
    val store = LocalStore.current
    var chrome by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    var touched by remember { mutableIntStateOf(0) }
    val visible = (chrome || model.loading || model.problem != null) && !activity.small
    val still = app.nama30.android.ui.still()
    val reading = remember { (activity.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager) }
    // Starts again whenever playback resumes, loading ends, a panel closes or a control is used.
    LaunchedEffect(touched, chrome, model.paused, model.loading, model.problem, panel, scrub == null) {
        if (!chrome || model.paused || model.loading || model.problem != null || panel != null || scrub != null || reading.isTouchExplorationEnabled) return@LaunchedEffect
        delay(3500)
        chrome = false
    }
    LaunchedEffect(visible) { activity.bars(visible) }
    LaunchedEffect(panel) { if (panel == Panel.QUALITY) model.loadStreamChoices() }
    LaunchedEffect(panel, scrub == null) { model.busy = panel != null || scrub != null }
    val offers = !visible && !activity.small && !model.loading && model.problem == null && (model.skip != null || model.upNext != null)
    LaunchedEffect(activity.small) { if (activity.small) panel = null }
    BackHandler { if (panel != null) panel = null else activity.leave() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val high = maxHeight
        key(model.kind) {
            AndroidView({ context -> FrameLayout(context).apply {
                keepScreenOn = false
                val view = model.engine.view
                (view.parent as? ViewGroup)?.removeView(view)
                addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            } }, Modifier.fillMaxSize(), onRelease = { it.removeAllViews() })
        }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { chrome = !chrome; touched++ } })
        if (model.subtitleText.isNotEmpty()) {
            val scale = if (activity.small) 0.4f else 1f
            val color = mapOf("yellow" to Color.Yellow, "cyan" to Color.Cyan, "green" to Color.Green)[Prefs.subtitleColor] ?: Color.White
            Text(model.subtitleText, Modifier.align(Alignment.BottomCenter).padding(bottom = if (activity.small) 4.dp else if (visible) min(high * 0.3f, 150.dp) else if (offers) 88.dp else 28.dp, start = 16.dp, end = 16.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 10.dp * scale, vertical = 5.dp * scale),
                color.copy(alpha = Prefs.subtitleBrightness), fontSize = (Prefs.subtitleSize * scale).sp, fontWeight = FontWeight.SemiBold, lineHeight = (Prefs.subtitleSize * scale * 1.3f).sp, textAlign = TextAlign.Center)
        }
        if (still) { if (visible) Controls(model, activity, scrub, { scrub = it; touched++ }, { touched++ }) { panel = it } }
        else AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) { Controls(model, activity, scrub, { scrub = it; touched++ }, { touched++ }) { panel = it } }
        // Skip and Next show by themselves, also without the rest of the controls.
        if (offers) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 24.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) { SkipAndNext(model) {} }
        if (model.loading || model.waiting) Busy(Modifier.align(Alignment.Center), if (activity.small) 24.dp else 48.dp)
        model.goal?.takeIf { !activity.small }?.let { goal ->
            // One longer wait: how far it is, and why it is needed.
            Column(Modifier.align(Alignment.Center).offset(y = (-84).dp).background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val now = clock((model.ready?.seconds ?: 0.0).coerceAtMost(goal))
                Text(store.tr("$now of ${clock(goal)} ready", "$now از ${clock(goal)} آماده"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                model.ready?.takeIf { it.slow }?.let {
                    Text(store.tr("Your download: ${rate(it.speed)}. This film needs ${rate(it.need)}.", "سرعت دانلود: ${rate(it.speed)}، نیاز این فیلم: ${rate(it.need)}"), color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
        }
        val moving = activity.moving
        val refused = activity.movingProblem
        if ((moving || refused != null) && !activity.small) Row(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(start = 20.dp, end = 20.dp, top = 72.dp).background(Color(0xF22A2A31), RoundedCornerShape(22.dp))
            .heightIn(min = 44.dp).padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (moving) Busy(size = 18.dp) else Glyph(R.drawable.ic_error, size = 20.dp)
            Text(if (moving) store.tr("Opening on the TV…", "باز کردن در تلویزیون…") else refused.orEmpty(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        model.problem?.takeIf { !activity.small }?.let { problem ->
            Column(Modifier.align(Alignment.Center).padding(16.dp).widthIn(max = 460.dp).background(Color.Black.copy(alpha = 0.9f), RoundedCornerShape(14.dp)).padding(20.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Text(problem, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({ model.retry() }) { Text(store.tr("Retry", "تلاش دوباره")) }
                    OutlinedButton({ panel = Panel.QUALITY }) { Text(store.tr("Quality", "کیفیت"), color = Color.White) }
                    TextButton({ activity.leave() }) { Text(store.tr("Close Player", "بستن پخش‌کننده"), color = Color.White) }
                }
            }
        }
        panel?.let { open ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).pointerInput(Unit) { detectTapGestures { panel = null; touched++ } })
            Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().widthIn(max = 420.dp).fillMaxWidth().background(Theme.background).pointerInput(Unit) { detectTapGestures {} }
                .windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(open.title(store), Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    IconButton(R.drawable.ic_close, store.tr("Close", "بستن")) { panel = null; touched++ }
                }
                if (open == Panel.EPISODES) Episodes(model, Modifier.weight(1f)) { panel = null; touched++ }
                else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Content(open, model, activity) { panel = null; touched++ } }
            }
        }
    }
}

@Composable
private fun Controls(model: PlayerModel, activity: PlayerActivity, scrub: Float?, onScrub: (Float?) -> Unit, onUse: () -> Unit, onPanel: (Panel) -> Unit) {
    val store = LocalStore.current
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.8f), 0.35f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f)))
        .windowInsetsPadding(WindowInsets.displayCutout).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.65f), CircleShape), Alignment.Center) { IconButton(R.drawable.ic_close, store.tr("Close Player", "بستن پخش‌کننده")) { activity.leave() } }
            Column(Modifier.weight(1f)) {
                Text(model.post.title.value(store.fa), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val notes = listOfNotNull(if (model.post.isSeries) "\u2066" + model.episode.label + "\u2069" + model.episode.title.value(store.fa).let { if (it.isEmpty()) "" else "  $it" } else null, if (model.offline || model.playingDownload) store.tr("Downloaded", "دانلود شده") else null)
                if (notes.isNotEmpty()) Text(notes.joinToString(" · "), color = Theme.quiet, fontSize = 12.sp)
            }
            if (TVLink.connected && model.problem == null) IconButton(R.drawable.ic_tv, store.tr("Play on TV", "پخش در تلویزیون"), enabled = !activity.moving) { activity.moveToTV() }
            if (activity.canShrink) IconButton(R.drawable.ic_picture_in_picture_alt, store.tr("Picture in Picture", "تصویر در تصویر")) { activity.shrink() }
            IconButton(R.drawable.ic_cast, store.tr("Cast Screen", "نمایش روی تلویزیون")) { activity.castScreen() }
        }
        // Time runs left to right in every language.
        if (model.problem == null && !model.loading) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(32.dp), Alignment.CenterVertically) {
                IconButton(R.drawable.ic_replay_10, store.tr("Back 10 seconds", "۱۰ ثانیه عقب"), 32.dp) { model.seek(model.elapsed - 10); onUse() }
                Box(Modifier.size(68.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape), Alignment.Center) {
                    if (!model.waiting) IconButton(if (model.paused) R.drawable.ic_play_arrow_fill else R.drawable.ic_pause_fill, if (model.paused) store.tr("Play", "پخش") else store.tr("Pause", "مکث"), 40.dp) { model.toggle(); onUse() }
                }
                IconButton(R.drawable.ic_forward_10, store.tr("Forward 10 seconds", "۱۰ ثانیه جلو"), 32.dp) { model.seek(model.elapsed + 10); onUse() }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                SkipAndNext(model, onUse)
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val end = max(1f, model.duration.toFloat())
                    val label = store.tr("Playback position", "موقعیت پخش")
                    Text(clock(scrub?.toDouble() ?: model.elapsed), fontSize = 13.sp)
                    Slider((scrub ?: model.elapsed.toFloat()).coerceIn(0f, end), { onScrub(it) }, Modifier.weight(1f).drawBehind {
                        // How far the film is downloaded shows as a lighter part.
                        val height = 16.dp.toPx()
                        drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(0f, (size.height - height) / 2), Size(size.width * (model.buffered.toFloat() / end).coerceIn(0f, 1f), height), CornerRadius(height / 2))
                    }.semantics { contentDescription = label },
                        enabled = model.duration > 0, valueRange = 0f..end, onValueChangeFinished = { scrub?.let { model.seek(it.toDouble()) }; onScrub(null) },
                        colors = SliderDefaults.colors(thumbColor = Theme.red, activeTrackColor = Theme.red, inactiveTrackColor = Color.White.copy(alpha = 0.3f)))
                    Text(clock(model.duration), fontSize = 13.sp)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                Row {
                    if (model.index > 0) IconButton(R.drawable.ic_skip_previous_fill, store.tr("Previous Episode", "قسمت قبل"), 22.dp, enabled = !model.loading) { model.start(model.index - 1); onUse() }
                    IconButton(R.drawable.ic_restart, store.tr("From the Beginning", "از اول"), 22.dp, enabled = !model.loading) { model.restart(); onUse() }
                }
                for (panel in Panel.entries) if (panel != Panel.EPISODES || model.post.isSeries) {
                    val label = if (panel == Panel.QUALITY && model.actualHeight > 0) "${model.resolution()}p" + model.readyText(store) else if (panel == Panel.SPEED) times(model.speed) else panel.title(store)
                    val name = panel.title(store)
                    Row(Modifier.clickable { onPanel(panel) }.heightIn(min = 44.dp).padding(horizontal = 4.dp).semantics { contentDescription = name }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Glyph(panel.icon, size = 20.dp)
                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.SkipAndNext(model: PlayerModel, onUse: () -> Unit) {
    val store = LocalStore.current
    model.skip?.let { (label, end) -> Button({ model.seek(end); onUse() }) { Text(label) } }
    Spacer(Modifier.weight(1f))
    if (model.index + 1 >= model.episodes.size) return
    val since = model.upNext?.since
    if (since != null) TextButton({ model.watchCredits() }) { Text(store.tr("Watch Credits", "تماشای تیتراژ"), color = Color.White) }
    // During the end credits the button fills up with colour, and when it is full the next episode starts.
    val filled = remember { Animatable(0f) }
    LaunchedEffect(since) {
        val gone = if (since == null) 0f else ((System.currentTimeMillis() - since) / NEXT_WAIT.toFloat()).coerceIn(0f, 1f)
        filled.snapTo(gone)
        if (since != null) filled.animateTo(1f, tween((NEXT_WAIT * (1 - gone)).toInt(), easing = LinearEasing))
    }
    val end = store.fa
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x99333338)).drawBehind {
        val width = size.width * filled.value
        drawRect(Theme.red, Offset(if (end) size.width - width else 0f, 0f), Size(width, size.height))
    }.clickable { model.start(model.index + 1); onUse() }.heightIn(min = 48.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_skip_next_fill, size = 22.dp)
        Text(store.tr("Next Episode", "قسمت بعد"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Episodes(model: PlayerModel, modifier: Modifier, close: () -> Unit) {
    var stills by remember { mutableStateOf(emptyMap<Int, EpisodeStill>()) }
    LaunchedEffect(Unit) { stills = EpisodeStills.load(model.post, model.episodes) }
    val store = LocalStore.current
    val mark = store.marks(model.post)
    LazyColumn(modifier, rememberLazyListState((model.index - 1).coerceAtLeast(0))) {
        itemsIndexed(model.episodes) { index, episode ->
            Row(Modifier.fillMaxWidth().background(if (index == model.index) Theme.red.copy(alpha = 0.14f) else Color.Transparent).clickable { model.start(index); close() }.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                EpisodeLabel(episode, stills[index], Modifier.weight(1f), mark(episode), if (index == model.index) store.tr("Now playing", "در حال پخش") else null)
                if (index == model.index) Glyph(R.drawable.ic_play_arrow_fill, null, tint = Theme.red)
            }
        }
    }
}

@Composable
private fun ColumnScope.Content(panel: Panel, model: PlayerModel, activity: PlayerActivity, close: () -> Unit) {
    val store = LocalStore.current
    when (panel) {
        Panel.QUALITY -> {
            Section {
                if (model.actualHeight > 0) Line(store.tr("Currently Playing", "در حال پخش"), value = "${model.resolution()}p")
                if (!model.playingDownload && model.buffered > model.elapsed) Line(store.tr("Ready", "آماده"), value = clock(model.buffered - model.elapsed) + model.megabytes())
                model.ready?.takeIf { it.speed > 0 }?.let {
                    Line(store.tr("Download speed", "سرعت دانلود"), value = rate(it.speed))
                    Line(store.tr("This film needs", "نیاز این فیلم"), value = rate(it.need))
                }
                Line(store.tr("Engine", "پخش‌کننده"), value = model.kind.label)
                val source = model.selected
                if (source != null) {
                    if (model.kind == EngineKind.EXO) Line(store.tr("Play This Source with VLC", "پخش این منبع با VLC"), color = Theme.red, onClick = { model.switchEngine(EngineKind.VLC); close() })
                    else Line(store.tr("Play This Source with ExoPlayer", "پخش این منبع با ExoPlayer"), color = Theme.red, onClick = { model.switchEngine(EngineKind.EXO); close() })
                    if (source.adaptive && !source.request.free) Line(store.tr("Adaptive HLS, kept at its highest quality.", "پخش تطبیقی HLS که روی بالاترین کیفیت نگه داشته می‌شود."), color = Theme.quiet)
                }
                if (model.partial && !model.playingDownload) Line(store.tr("Refresh Sources", "به‌روزرسانی منابع"), color = Theme.red, onClick = { model.retry(); close() })
            }
            Section {
                val highest = model.highest
                for (source in model.sources) Line(source.label, color = if (source.supported) Color.White else Theme.quiet,
                    detail = when {
                        source.local -> store.tr("Downloaded", "دانلود شده")
                        !source.supported -> store.tr("Unavailable", "در دسترس نیست")
                        highest?.id == source.id -> store.tr("Highest", "بالاترین")
                        !source.nativeSupported -> "VLC"
                        source.ceiling > 0 -> store.tr("Adaptive bitrate ceiling", "سقف نرخ بیت تطبیقی")
                        else -> null
                    }, onClick = if (source.supported) ({ model.select(source); close() }) else null) { if (model.selected?.id == source.id) Glyph(R.drawable.ic_check, tint = Theme.red) }
            }
        }
        Panel.EPISODES -> {} // its own list, so only the pictures on screen are loaded
        Panel.SUBTITLES -> {
            Section {
                Check(store.tr("Off", "خاموش"), model.subtitle == "off") { model.chooseSubtitle("off") }
                for (language in model.availableSubtitles.keys.sorted()) Check(if (language == "fa") "فارسی" else "English", model.subtitle == language) { model.chooseSubtitle(language) }
                model.importedSubtitleName?.let { Check(it, model.subtitle == "imported") { model.chooseSubtitle("imported") } }
                for (track in model.embeddedTracks) Check(track.name, model.subtitle == "embedded:" + track.id) { model.chooseSubtitle("embedded:" + track.id) }
                Line(store.tr("Import Subtitle File", "افزودن فایل زیرنویس"), icon = R.drawable.ic_note_add, onClick = { activity.pickSubtitle() })
            }
            Section(store.tr("External Subtitle Style", "ظاهر زیرنویس"), model.subtitleError) {
                Stepper(store.tr("Sync", "هماهنگی") + String.format(Locale.US, " %+.1f s", model.offset), { model.changeOffset((model.offset - 0.5f).coerceAtLeast(-60f)) }) { model.changeOffset((model.offset + 0.5f).coerceAtMost(60f)) }
                SubtitleStyle()
            }
        }
        Panel.AUDIO -> {
            if (model.availableMixes.isNotEmpty()) Section(store.tr("Audio Mix", "میکس صدا")) {
                for (source in model.availableMixes) Check(source.mix?.label.orEmpty(), model.selected?.id == source.id) { model.select(source); close() }
            }
            Section {
                if (model.audioTracks.isEmpty()) Line(store.tr("Default audio", "صدای پیش‌فرض"))
                for (track in model.audioTracks) Check(track.name, model.activeAudio == track.id) { model.selectAudio(track.id); close() }
            }
        }
        Panel.SPEED -> Section { for (speed in listOf(0.75f, 1f, 1.25f, 1.5f, 2f)) Check(times(speed), model.speed == speed) { model.changeSpeed(speed); close() } }
    }
}
