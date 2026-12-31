package app.nama30.android.tv

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.ask.AskKey
import app.nama30.android.ask.AskModel
import app.nama30.android.ask.AskPanel
import app.nama30.android.core.AppStore
import app.nama30.android.core.Post
import app.nama30.android.core.Profile
import app.nama30.android.core.ProgressRecord
import app.nama30.android.core.ProviderError
import app.nama30.android.core.attempt
import app.nama30.android.core.readable
import app.nama30.android.home.Discover
import app.nama30.android.player.Episode
import app.nama30.android.player.PlaybackRequest
import app.nama30.android.player.PlayerActivity
import app.nama30.android.ui.Artwork
import app.nama30.android.ui.Busy
import app.nama30.android.ui.Card
import app.nama30.android.ui.Confirm
import app.nama30.android.ui.Glyph
import app.nama30.android.ui.IconButton
import app.nama30.android.ui.Line
import app.nama30.android.ui.LocalStore
import app.nama30.android.ui.MenuRow
import app.nama30.android.ui.Nav
import app.nama30.android.ui.Note
import app.nama30.android.ui.Pill
import app.nama30.android.ui.PosterCard
import app.nama30.android.ui.ProfileFace
import app.nama30.android.ui.Screen
import app.nama30.android.ui.SearchField
import app.nama30.android.ui.Section
import app.nama30.android.ui.Segments
import app.nama30.android.ui.Theme
import app.nama30.android.ui.Waiting
import app.nama30.android.ui.clock
import app.nama30.android.ui.fieldColors
import app.nama30.android.ui.held
import app.nama30.android.ui.tint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private val side = Modifier.padding(horizontal = 16.dp)
private val narrow = side.widthIn(max = 560.dp)
@Composable
private fun LeftToRight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** The TV on the phone, all in one place: turning it on and off, what it plays, titles to play there, and the buttons of its own remote. */
@Composable
fun TVRemotePage() {
    val store = LocalStore.current
    val tv = TVLink
    val buttons = held("buttons") { mutableStateOf(false) }
    val finder = held("finder") { TVFinder() }
    DisposableEffect(Unit) { tv.remote(true); onDispose { tv.remote(false) } }
    Column(Modifier.fillMaxSize().verticalScroll(held("scroll") { ScrollState(0) }).padding(vertical = 12.dp), Arrangement.spacedBy(22.dp), Alignment.CenterHorizontally) {
        if (!tv.connected) return@Column ConnectTV(narrow)
        Column(narrow, Arrangement.spacedBy(14.dp)) {
            PowerCard()
            Status()
            if (tv.power == true && tv.samsung && tv.state?.open == true) Segments(listOf(false to if (tv.state?.play == null) store.tr("Titles", "عنوان‌ها") else store.tr("Playing", "در حال پخش"),
                true to store.tr("Buttons", "دکمه‌ها")), buttons.value) { buttons.value = it }
        }
        val state = tv.state
        val open = { tv.run(store.tr("Opening 30nama on the TV", "باز کردن 30nama در تلویزیون")) { tv.bring() } }
        if (state != null && state.open) {
            if (buttons.value && tv.samsung) TVButtons(side)
            else if (state.who.isNotEmpty()) People(state.who)
            else {
                val film = state.play
                if (film != null) Playing(film, state) else state.last?.let { Resume(it) }
                TVTitles(finder, film != null)
            }
        } else if (tv.power == true) {
            if (tv.step == null) Pill(store.tr("Open 30nama", "باز کردن 30nama"), R.drawable.ic_smart_display_fill, narrow.fillMaxWidth(), red = true, onClick = open)
            if (tv.samsung) TVButtons(side)
        } else if (tv.power == false && tv.step == null) {
            Column(Modifier.padding(top = 30.dp).clickable(role = Role.Button, onClick = open).padding(8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Box(Modifier.size(118.dp).background(Theme.red, CircleShape), Alignment.Center) { Glyph(R.drawable.ic_power, size = 54.dp) }
                Text(store.tr("Turn On and Open 30nama", "روشن کردن و باز کردن 30nama"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            // Without the TV's permission it can only be woken, which works for a while after it was turned off.
            if (tv.samsung && !tv.allowed) Text(store.tr("The TV has not allowed this phone yet. Turn it on with its own remote and open this page: you can allow it here.",
                "تلویزیون هنوز به این گوشی اجازه نداده است. با کنترل خودش روشنش کنید و همین صفحه را باز کنید تا بتوانید اجازه بگیرید."), Modifier.padding(horizontal = 36.dp), Theme.quiet, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}
@Composable
private fun Status() {
    val step = TVLink.step
    val problem = TVLink.problem
    if (step != null) Card { Waiting("$step…") } else if (problem != null) Card { Note(problem) }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun People(people: List<TVState.Person>) = Column(side, Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
    Text(LocalStore.current.tr("Who Is Watching?", "چه کسی تماشا می‌کند؟"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        for (person in people) Column(Modifier.width(100.dp).clickable(role = Role.Button) { TVLink.press("who", id = person.id) }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            ProfileFace(Profile(person.id, person.name, person.color), 88.dp)
            Text(person.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
@Composable
private fun Resume(last: TVState.Last) {
    val store = LocalStore.current
    Row(narrow.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.card)
        .clickable(TVLink.step == null, role = Role.Button) { TVLink.run(store.tr("Continuing on the TV", "ادامه در تلویزیون")) { TVLink.resumeLast() } }.padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Artwork(last.picture, "", Modifier.size(64.dp, 96.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(store.tr("Continue on the TV", "ادامه در تلویزیون"), color = Theme.red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(last.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(last.sub, if (last.left > 0) store.tr("${last.left} min left", "${last.left} دقیقه مانده") else "").filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.quiet, fontSize = 14.sp)
        }
        Box(Modifier.size(48.dp).background(Theme.red, CircleShape), Alignment.Center) { Glyph(R.drawable.ic_play_arrow_fill, size = 26.dp) }
    }
}
@Composable
private fun Playing(film: TVState.Film, state: TVState) = Column(narrow, Arrangement.spacedBy(20.dp)) {
    val store = LocalStore.current
    val context = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(film.picture, "", Modifier.size(92.dp, 138.dp).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Text(film.name, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (film.sub.isNotEmpty() && film.broken.isEmpty()) Text(film.sub, color = Theme.quiet, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (film.loading) Note(store.tr("Loading on the TV", "در حال بارگیری در تلویزیون"), R.drawable.ic_schedule)
        }
    }
    if (film.broken.isEmpty()) Controls(film, state)
    // None of its files plays on the TV. This phone can often play them, because it does not depend on the TV's hardware.
    else Card {
        Note(film.broken, R.drawable.ic_warning)
        Pill(store.tr("Try Again", "دوباره"), R.drawable.ic_refresh, Modifier.fillMaxWidth(), red = true) { TVLink.press("toggle") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (film.next.isNotEmpty()) Tall(store.tr("Next Episode", "قسمت بعد"), R.drawable.ic_skip_next_fill) { TVLink.press("next") }
        Tall(store.tr("Watch Here", "تماشا اینجا"), R.drawable.ic_phone, TVLink.step == null && !film.loading) { watchHere(film, state, store, context) }
        Tall(store.tr("Stop", "پایان"), R.drawable.ic_stop_fill) { TVLink.press("stop") }
    }
    if (TVLink.samsung) VolumeRow()
    if (film.subtitles.isNotEmpty() && film.broken.isEmpty()) {
        Segments(listOf("off" to store.tr("Subtitles Off", "بدون زیرنویس")) + film.subtitles.map { it to if (it == "fa") "فارسی" else "English" }, film.subtitle) { TVLink.press("sub", id = it) }
        if (film.subtitle != "off" && film.look != null) SubtitleLook(film.look)
    }
}
@Composable
private fun Controls(film: TVState.Film, state: TVState) {
    val store = LocalStore.current
    var time by remember { mutableStateOf(state.time()) }
    LaunchedEffect(state) { while (true) { time = state.time(); delay(500) } }
    SeekBar(time, film.duration) { TVLink.press("seek", Math.rint(it)) }
    LeftToRight {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(34.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Hold(store.tr("Back 10 seconds", "۱۰ ثانیه عقب"), Modifier.size(60.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), { TVLink.skip(-10.0) }) { Glyph(R.drawable.ic_replay_10, size = 28.dp) }
            Box(Modifier.size(78.dp).clip(CircleShape).background(Color.White).clickable(!film.loading, role = Role.Button) { TVLink.press("toggle") }, Alignment.Center) {
                if (film.loading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(30.dp), color = Color.Black, strokeWidth = 3.dp)
                else Glyph(if (film.paused) R.drawable.ic_play_arrow_fill else R.drawable.ic_pause_fill, if (film.paused) store.tr("Play", "پخش") else store.tr("Pause", "مکث"), 42.dp, Color.Black)
            }
            Hold(store.tr("Forward 10 seconds", "۱۰ ثانیه جلو"), Modifier.size(60.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), { TVLink.skip(10.0) }) { Glyph(R.drawable.ic_forward_10, size = 28.dp) }
        }
    }
    if (film.skip.isNotEmpty()) Box(Modifier.fillMaxWidth(), Alignment.Center) { Pill(film.skip, red = true) { TVLink.press("skip") } }
}
/** The other way round: the film goes on here, at the same second, and stops on the TV. */
private fun watchHere(film: TVState.Film, state: TVState, store: AppStore, context: Context) = TVLink.run(store.tr("Bringing it to this device", "آوردن به این دستگاه")) {
    val post = Post.from(store.request("single", mapOf("post_id" to film.id), ttl = 600)) ?: throw ProviderError.Unavailable()
    val catalogue = store.playback(post)
    val index = if (film.episode.isEmpty()) 0 else catalogue.episodes.indexOfFirst { Episode.sameNumber(it.number, film.episode) && it.season == Episode.seasonNumber(film.season) }
    if (index !in catalogue.episodes.indices) throw ProviderError.NoPlaybackSources()
    // A film that never opened on the TV has no second there; then this device's own place counts.
    val time = if (film.duration > 0) (TVLink.state ?: state).time() else store.place(post, catalogue.episodes[index])
    attempt { TVLink.send("do" to "stop") }
    PlayerActivity.open(context, PlaybackRequest(post, catalogue, index, time))
}

/** A button that goes on for as long as it is held down. */
@Composable
private fun Hold(label: String, modifier: Modifier, action: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val act by rememberUpdatedState(action)
    var down by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    Box(modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            down = true
            var went = false
            val again = scope.launch { delay(450); while (true) { went = true; act(); delay(130) } }
            val up = try { waitForUpOrCancellation() } finally { again.cancel(); down = false }
            if (up != null) { up.consume(); if (!went) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); act() } }
        }
    }.alpha(if (down) 0.55f else 1f).clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { act(); true } }, Alignment.Center, content = content)
}
@Composable
private fun RowScope.Tall(title: String, @DrawableRes icon: Int, enabled: Boolean = true, onClick: () -> Unit) =
    Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.12f)).clickable(enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Glyph(icon, size = 20.dp)
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** What the TV is doing, and its power button. */
@Composable
private fun PowerCard() = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.card).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    val store = LocalStore.current
    val tv = TVLink
    val on = tv.power == true
    val state = tv.state
    val film = state?.play
    Glyph(if (on) R.drawable.ic_tv_fill else R.drawable.ic_tv, size = 30.dp, tint = if (on) Theme.red else Theme.quiet)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(store.tr("Your TV", "تلویزیون شما"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(when {
            tv.power == null -> store.tr("Looking for it…", "در حال جستجو…")
            !on -> store.tr("Off, or not on this Wi-Fi", "خاموش است یا در این وای‌فای نیست")
            state == null || !state.open -> store.tr("On · 30nama is closed", "روشن · 30nama بسته است")
            film == null -> store.tr("On · 30nama is open", "روشن · 30nama باز است")
            film.broken.isNotEmpty() -> store.tr("This title did not open", "این عنوان باز نشد")
            film.paused -> store.tr("Paused", "مکث شده")
            else -> store.tr("Playing", "در حال پخش")
        }, color = Theme.quiet, fontSize = 14.sp)
    }
    if (on && tv.samsung) Box(Modifier.size(46.dp).alpha(if (tv.step == null) 1f else 0.5f).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable(tv.step == null, role = Role.Button) {
        if (tv.allowed) tv.run(store.tr("Turning off the TV", "خاموش کردن تلویزیون")) { tv.turnOff() } else askTV(store)
    }, Alignment.Center) { Glyph(R.drawable.ic_power, store.tr("Turn Off the TV", "خاموش کردن تلویزیون"), 24.dp, Theme.red) }
}
private fun askTV(store: AppStore) = TVLink.run(store.tr("Choose Allow on the TV", "در تلویزیون «اجازه» را بزنید")) { TVLink.allowPower() }

@Composable
private fun VolumeRow() {
    val store = LocalStore.current
    // Shown instead of the TV's own buttons until the TV has allowed this phone.
    if (!TVLink.allowed) return Card {
        Text(store.tr("Volume, arrows and power need the TV's permission, once.", "صدا، جهت‌ها و خاموش و روشن کردن، یک بار اجازهٔ تلویزیون را لازم دارند."), fontSize = 15.sp)
        Pill(store.tr("Allow This Phone", "اجازه گرفتن از تلویزیون"), modifier = Modifier.fillMaxWidth(), red = true, enabled = TVLink.step == null) { askTV(store) }
    }
    LeftToRight {
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), verticalAlignment = Alignment.CenterVertically) {
            val part = Modifier.weight(1f).height(52.dp)
            Box(part.clickable(role = Role.Button) { TVLink.button("KEY_MUTE") }, Alignment.Center) { Glyph(R.drawable.ic_volume_off, store.tr("Mute", "بی‌صدا")) }
            Between()
            Hold(store.tr("Volume Down", "کم کردن صدا"), part, { TVLink.button("KEY_VOLDOWN") }) { Glyph(R.drawable.ic_volume_down) }
            Between()
            Hold(store.tr("Volume Up", "زیاد کردن صدا"), part, { TVLink.button("KEY_VOLUP") }) { Glyph(R.drawable.ic_volume_up) }
        }
    }
}
@Composable
private fun Between() = Box(Modifier.size(1.dp, 26.dp).background(Color.White.copy(alpha = 0.2f)))

private fun near(value: Double) = Math.round(value * 10) / 10.0
/** Timing, size, color and brightness of the subtitles on the TV. Folded away until it is asked for. */
@Composable
private fun SubtitleLook(look: TVState.Look) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.card)) {
    val store = LocalStore.current
    val open = held("subtitles") { mutableStateOf(false) }
    @Composable
    fun row(name: String, control: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(name, Modifier.width(84.dp), Theme.quiet, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f)) { control() }
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open.value = !open.value }.semantics { stateDescription = if (open.value) store.tr("Open", "باز") else store.tr("Closed", "بسته") }
        .heightIn(min = 50.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_text_size, size = 20.dp)
        Text(store.tr("Subtitle Options", "تنظیم زیرنویس"), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Glyph(R.drawable.ic_chevron_down, size = 20.dp, tint = Theme.quiet, modifier = Modifier.rotate(if (open.value) 180f else 0f))
    }
    AnimatedVisibility(open.value) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), Arrangement.spacedBy(16.dp)) {
            row(store.tr("Timing", "زمان")) {
                LeftToRight {
                    Row(Modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(alpha = 0.1f)), verticalAlignment = Alignment.CenterVertically) {
                        Hold(store.tr("Subtitles Sooner", "زیرنویس زودتر"), Modifier.size(52.dp, 44.dp), { TVLink.dress { it.copy(later = near(it.later - 0.5)) } }) { Glyph(R.drawable.ic_remove, size = 20.dp) }
                        Box(Modifier.weight(1f).height(44.dp).clickable(onClickLabel = store.tr("Back to the original timing", "بازگشت به زمان اصلی")) { TVLink.dress { it.copy(later = 0.0) } }, Alignment.Center) {
                            Text((if (look.later > 0) "+" else "") + String.format(Locale.US, "%.1f s", look.later), fontSize = 15.sp)
                        }
                        Hold(store.tr("Subtitles Later", "زیرنویس دیرتر"), Modifier.size(52.dp, 44.dp), { TVLink.dress { it.copy(later = near(it.later + 0.5)) } }) { Glyph(R.drawable.ic_add, size = 20.dp) }
                    }
                }
            }
            row(store.tr("Size", "اندازه")) {
                Segments(listOf(38 to store.tr("Small", "کوچک"), 46 to store.tr("Medium", "متوسط"), 54 to store.tr("Large", "بزرگ")), look.size) { size -> TVLink.dress { it.copy(size = size) } }
            }
            row(store.tr("Color", "رنگ")) {
                Row {
                    for ((color, name) in listOf("#ffffff" to store.tr("White", "سفید"), "#ffeb3b" to store.tr("Yellow", "زرد"), "#4dd0e1" to store.tr("Cyan", "فیروزه‌ای"), "#81c784" to store.tr("Green", "سبز"))) {
                        val on = look.color == color
                        Box(Modifier.weight(1f).height(44.dp).clickable(role = Role.Button) { TVLink.dress { it.copy(color = color) } }.semantics { contentDescription = name; selected = on }, Alignment.Center) {
                            Box(Modifier.size(36.dp).border(2.dp, if (on) Color.White else Color.Transparent, CircleShape).padding(5.dp).background(tint(color), CircleShape))
                        }
                    }
                }
            }
            row(store.tr("Brightness", "روشنایی")) {
                Slider(look.light.toFloat(), { value -> TVLink.dress { it.copy(light = near(value.toDouble())) } }, Modifier.semantics { contentDescription = store.tr("Brightness", "روشنایی") }, valueRange = 0.1f..1f, steps = 8)
            }
        }
    }
}

/** The TV's own remote: arrows, OK, Back, Home and volume. Works in every app on the TV. */
@Composable
private fun TVButtons(modifier: Modifier) = Column(modifier.widthIn(max = 420.dp), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally) {
    val store = LocalStore.current
    if (TVLink.allowed) {
        LeftToRight {
            Box(Modifier.size(272.dp).background(Theme.card, CircleShape), Alignment.Center) {
                @Composable
                fun arrow(icon: Int, label: String, name: String, x: Dp, y: Dp) = Hold(label, Modifier.offset(x, y).size(78.dp), { TVLink.button(name) }) { Glyph(icon, size = 34.dp) }
                arrow(R.drawable.ic_chevron_up, store.tr("Up", "بالا"), "KEY_UP", 0.dp, (-94).dp)
                arrow(R.drawable.ic_chevron_down, store.tr("Down", "پایین"), "KEY_DOWN", 0.dp, 94.dp)
                arrow(R.drawable.ic_arrow_left, store.tr("Left", "چپ"), "KEY_LEFT", (-94).dp, 0.dp)
                arrow(R.drawable.ic_arrow_right, store.tr("Right", "راست"), "KEY_RIGHT", 94.dp, 0.dp)
                Box(Modifier.size(96.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(role = Role.Button) { TVLink.button("KEY_ENTER") }, Alignment.Center) { Text("OK", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            Pill(store.tr("Back", "برگشت"), R.drawable.ic_undo, Modifier.weight(1f).height(50.dp)) { TVLink.button("KEY_RETURN") }
            Pill(store.tr("TV Home", "خانهٔ تلویزیون"), R.drawable.ic_home_fill, Modifier.weight(1f).height(50.dp)) { TVLink.button("KEY_HOME") }
        }
    }
    VolumeRow()
}

/** A line that can be touched anywhere and pulled to any second. Sliding the finger away from it makes the steps finer. */
@Composable
private fun SeekBar(time: Double, length: Double, done: (Double) -> Unit) {
    val store = LocalStore.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var scrub by remember { mutableStateOf<Double?>(null) }
    var fine by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(1f) }
    val now by rememberUpdatedState(time)
    val end by rememberUpdatedState(done)
    val full by rememberUpdatedState(length) // the TV may correct it while the finger is down
    val at = (scrub ?: time).coerceIn(0.0, max(1.0, length))
    val held = scrub != null
    LeftToRight {
        Column(Modifier.fillMaxWidth().alpha(if (length > 0) 1f else 0.4f)) {
            Box(Modifier.fillMaxWidth().height(44.dp).onSizeChanged { width = max(1, it.width).toFloat() }
                .semantics {
                    contentDescription = store.tr("Playback position", "موقعیت پخش"); stateDescription = clock(at)
                    progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..max(1.0, length).toFloat())
                    setProgress { if (length <= 0) false else { end(it.toDouble().coerceIn(0.0, max(0.0, length - 2))); true } }
                }
                .pointerInput(length > 0) {
                    if (full <= 0) return@pointerInput
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false)
                        first.consume()
                        // The knob is taken where it is; anywhere else the line jumps to the finger.
                        val knob = width * (now / full).toFloat()
                        var value = if (abs(first.position.x - knob) < 26.dp.toPx()) now else first.position.x / width * full
                        var last = first.position
                        scrub = value.coerceIn(0.0, full)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        var lifted = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                            val away = abs(change.position.y - first.position.y)
                            val speed = if (away > 130.dp.toPx()) 0.1 else if (away > 60.dp.toPx()) 0.3 else 1.0
                            fine = speed < 1
                            value = (value + (change.position.x - last.x) / width * speed * full).coerceIn(0.0, full)
                            scrub = value
                            last = change.position
                            if (!change.pressed) { lifted = true; break }
                            change.consume()
                        }
                        // A finger that only passed over the line to scroll the page has not chosen anything.
                        val scrolled = abs(last.y - first.position.y) > 40.dp.toPx() && abs(last.x - first.position.x) < 12.dp.toPx()
                        if (lifted && !scrolled) end(value.coerceAtMost(max(0.0, full - 2)))
                        scrub = null
                        fine = false
                    }
                }, Alignment.CenterStart) {
                val x = with(density) { (width * (at / max(1.0, length))).toFloat().toDp() }
                val total = with(density) { width.toDp() }
                val thick = if (held) 12.dp else 7.dp
                val knob = if (held) 28.dp else 18.dp
                Box(Modifier.fillMaxWidth().height(thick).background(Color.White.copy(alpha = 0.2f), CircleShape))
                Box(Modifier.width(x.coerceAtLeast(thick)).height(thick).background(Theme.red, CircleShape))
                Box(Modifier.offset(x - knob / 2).size(knob).background(Color.White, CircleShape))
                if (held) Box(Modifier.offset((x - 60.dp).coerceIn(0.dp, (total - 120.dp).coerceAtLeast(0.dp)), (-44).dp).width(120.dp), Alignment.Center) {
                    Text(clock(at), Modifier.background(Color.White, CircleShape).padding(horizontal = 14.dp, vertical = 5.dp), Color.Black, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(clock(at), color = Theme.quiet, fontSize = 12.sp)
                if (held) Text(if (fine) store.tr("Fine steps", "گام‌های ریز") else store.tr("Slide away for finer steps", "برای گام ریزتر انگشت را دور کنید"), color = Theme.quiet, fontSize = 12.sp)
                Text("-" + clock(max(0.0, length - at)), color = Theme.quiet, fontSize = 12.sp)
            }
        }
    }
}

/** What was found to play on the TV. It stays while a title's page is open. */
private class TVFinder {
    /** Titles are described to AI instead of searched by name. */
    var asking by mutableStateOf(false)
    var text by mutableStateOf("")
    var found by mutableStateOf(emptyList<Post>())
    var looking by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    var records by mutableStateOf(emptyList<ProgressRecord>())
    private var shown = ""
    val wanted get() = text.trim()
    suspend fun search(store: AppStore) {
        val term = wanted
        if (term == shown && problem == null) return
        problem = null
        shown = ""
        if (term.isEmpty()) { found = emptyList(); looking = false; return }
        looking = true
        try {
            delay(350)
            val posts = store.request("search", mapOf("query" to term.replace('ي', 'ی').replace('ك', 'ک'), "streamonly" to "false", "page" to "1"), ttl = 600).posts
            found = posts.filter { !it.comingSoon }.distinctBy { it.id }.take(12)
            shown = term
        } catch (error: CancellationException) { throw error } catch (error: Exception) { found = emptyList(); problem = error.readable }
        looking = false
    }
    suspend fun load(store: AppStore) {
        val progress = if (store.signedIn) attempt { store.request("continue_watching", ttl = 90, retry = false) } else null
        records = progress?.let(store::continueWatching) ?: store.data.history.values.filter { !it.finished && it.id !in store.data.dismissed }.sortedByDescending { it.updated }
    }
}
/** Something to play on the TV: a search by name, a description for AI, and the lists the viewer is most likely to choose from. */
@Composable
private fun TVTitles(finder: TVFinder, playing: Boolean) {
    val store = LocalStore.current
    val focus = LocalFocusManager.current
    LaunchedEffect(finder.wanted, finder.asking, store.viewer) { if (!finder.asking) finder.search(store) }
    LaunchedEffect(store.viewer) { finder.load(store) }
    val before = remember { mutableStateOf(playing) }
    LaunchedEffect(playing) { if (playing && !before.value) { focus.clearFocus(); if (!finder.asking) finder.text = "" }; before.value = playing } // found and started
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
        Row(side, Arrangement.spacedBy(8.dp)) {
            Way(store.tr("By Title", "با نام"), R.drawable.ic_search, !finder.asking) { finder.asking = false }
            Way(store.tr("Ask AI", "از هوش مصنوعی"), R.drawable.ic_sparkles, finder.asking) { finder.asking = true }
        }
        if (finder.asking) return@Column Box(side) { AskPanel(finder.text, { finder.text = it }, remote = true) }
        SearchField(finder.text, if (playing) store.tr("Play something else on the TV", "پخش چیز دیگری در تلویزیون") else store.tr("Find something to play on the TV", "پیدا کردن عنوانی برای پخش در تلویزیون"), side) { finder.text = it }
        if (finder.wanted.isNotEmpty()) Column(side, Arrangement.spacedBy(14.dp)) {
            for (post in finder.found) Found(post)
            val problem = finder.problem
            if (finder.looking) Box(Modifier.fillMaxWidth(), Alignment.Center) { Busy() }
            else if (problem != null) Text(problem, color = Theme.quiet)
            else if (finder.found.isEmpty()) Text(store.tr("No matching titles", "عنوانی یافت نشد"), color = Theme.quiet)
            // What was typed is a description rather than a name.
            if (!finder.looking) Line(store.tr("Ask AI for “${finder.wanted}”", "از هوش مصنوعی بپرسید: «${finder.wanted}»"), Modifier.clip(RoundedCornerShape(12.dp)).background(Theme.card), icon = R.drawable.ic_sparkles, onClick = {
                val question = finder.wanted
                focus.clearFocus()
                finder.asking = true
                if (AskKey.saved) { finder.text = ""; AskModel.restart(store); AskModel.ask(question, store) } // else the words wait while the key is added
            })
        } else {
            val records = finder.records.filter { !it.finished && it.id !in store.data.dismissed }
            Rail(store.tr("Continue Watching", "ادامه تماشا"), records.map { it.post }, own = true, records.associate { it.id to it.fraction })
            Rail(store.tr("Picked by AI", "انتخاب هوش مصنوعی"), store.picks?.items?.map { it.post }.orEmpty())
            val own = store.taste.marks.values.filter { it.watchlist }.sortedByDescending { it.date }.map { it.post }
            Rail(store.tr("Watchlist", "فهرست تماشا"), (own + Discover.saved(store)).filter { !store.isWatched(it.id) }, own = true)
            for (row in Discover.rows.take(2)) Rail(row.title.value(store.fa), row.posts)
        }
    }
}
/** One of the two ways to find something. */
@Composable
private fun Way(name: String, @DrawableRes icon: Int, on: Boolean, choose: () -> Unit) =
    Row(Modifier.clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.1f)).clickable(role = Role.Tab, onClick = choose).semantics { selected = on }.height(40.dp).padding(horizontal = 14.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        val color = if (on) Color.Black else Color.White
        Glyph(icon, size = 18.dp, tint = color)
        Text(name, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
@Composable
private fun Found(post: Post) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    val store = LocalStore.current
    Row(Modifier.weight(1f).clickable(role = Role.Button) { Nav.open(Screen.Title(post)) }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Artwork(post.poster, "", Modifier.size(54.dp, 81.dp).clip(RoundedCornerShape(7.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(if (store.fa) post.title.value(true) else post.bareTitle, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(post.year.take(9), if (post.isSeries) store.tr("Series", "سریال") else store.tr("Movie", "فیلم")).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.quiet, fontSize = 14.sp)
        }
    }
    PlayBadge(post, 44.dp)
}
@Composable
private fun Rail(title: String, posts: List<Post>, own: Boolean = false, progress: Map<String, Double> = emptyMap()) {
    val store = LocalStore.current
    val shown = posts.filter { !it.comingSoon && (own || store.hidden(it) == null) }.distinctBy { it.id }.take(20)
    if (shown.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, side, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, { it.id }) { post ->
                Box {
                    PosterCard(post, Modifier.width(112.dp), progress[post.id], own)
                    Box(Modifier.size(112.dp, 168.dp).padding(start = 6.dp, bottom = if (post.id in progress) 16.dp else 6.dp), Alignment.BottomStart) { PlayBadge(post, 40.dp) }
                }
            }
        }
    }
}

/** Plays a title on the TV at once. */
@Composable
fun PlayBadge(post: Post, size: Dp) {
    val store = LocalStore.current
    val title = post.title.value(store.fa)
    Box(Modifier.size(size).clip(CircleShape).background(Theme.red).clickable(role = Role.Button) { TVLink.playTitle(post) }, Alignment.Center) {
        Glyph(R.drawable.ic_play_arrow_fill, store.tr("Play $title on the TV", "پخش «$title» در تلویزیون"), size * 0.55f)
    }
}

/** How to connect a TV: scanning its code, or typing the address below it. */
@Composable
private fun ConnectTV(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(22.dp)) {
    val store = LocalStore.current
    val text = held("address") { mutableStateOf("") }
    val connect = { TVAddress.from(text.value)?.let { TVLink.connect(it) } ?: Unit }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Glyph(R.drawable.ic_tv, size = 64.dp, tint = Theme.red)
        Text(store.tr("Connect Your TV", "تلویزیون را وصل کنید"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
    listOf(store.tr("On the TV, open 30nama and choose Phone in the side menu.", "در تلویزیون 30nama را باز کنید و از منوی کنار «گوشی» را بزنید."),
        store.tr("Scan the code with this phone's camera.", "کد را با دوربین همین گوشی اسکن کنید."),
        store.tr("On the page that opens, tap Connect the 30nama app.", "در صفحه‌ای که باز می‌شود، وصل کردن برنامه 30nama را بزنید.")).forEachIndexed { index, step ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(26.dp).background(Color.White.copy(alpha = 0.14f), CircleShape), Alignment.Center) { Text("${index + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            Text(step, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 23.sp)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(store.tr("Or type the address under the code", "یا نشانی زیر کد را بنویسید"), color = Theme.quiet, fontSize = 13.sp)
        LeftToRight {
            OutlinedTextField(text.value, { text.value = it.take(80) }, Modifier.fillMaxWidth(), placeholder = { Text("192.168.1.20:8131/abcd2345", color = Theme.quiet) }, singleLine = true, shape = RoundedCornerShape(10.dp), colors = fieldColors(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { connect() }))
        }
        Pill(store.tr("Connect", "وصل کردن"), red = true, enabled = TVAddress.from(text.value) != null, onClick = connect)
    }
    Text(store.tr("The phone and the TV must be on the same Wi-Fi. Only titles, positions and remote buttons pass between them, never your account.",
        "گوشی و تلویزیون باید به یک وای‌فای وصل باشند. فقط نام عنوان‌ها، زمان‌ها و دکمه‌های کنترل رد و بدل می‌شود، نه حساب شما."), color = Theme.quiet, fontSize = 13.sp, lineHeight = 18.sp)
}

@Composable
fun TVSettingsPage() {
    val store = LocalStore.current
    val context = LocalContext.current
    val tv = TVLink
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val address = tv.address
    fun act(words: String, work: suspend () -> String) {
        if (working != null) return
        working = words
        result = null
        scope.launch {
            result = try { work() } catch (error: CancellationException) { throw error } catch (error: Exception) { error.readable }
            working = null
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(held("scroll") { ScrollState(0) }).padding(bottom = 24.dp)) {
        if (address == null) return@Column Section { Line(store.tr("Connect a TV", "وصل کردن تلویزیون"), color = Theme.red, onClick = { tv.show() }) }
        Section {
            Line(store.tr("TV", "تلویزیون"), value = tv.state?.let { if (it.open) store.tr("Connected", "وصل است") else store.tr("30nama is closed there", "30nama در آن بسته است") } ?: store.tr("Off, or 30nama is closed", "خاموش است یا 30nama بسته است"))
            Line(store.tr("Address", "نشانی"), value = address.host)
        }
        Section(footer = store.tr("Where you left each title, ratings, lists, hidden titles, recent searches and everything AI has for you become the same on both, for every profile. Profiles made, renamed or deleted on one follow on the other. Only the OpenAI key stays on each device. It happens by itself whenever both apps are open. Sync Now does it at once.",
            "جای هر عنوان، نظرها، فهرست‌ها، پنهان‌ها، جستجوهای اخیر و هر چه هوش مصنوعی برای شما دارد، برای همهٔ پروفایل‌ها در هر دو یکی می‌شوند. ساختن، تغییر نام یا حذف پروفایل در یکی، در دیگری هم انجام می‌شود. فقط کلید OpenAI در هر دستگاه جدا می‌ماند. هر وقت هر دو برنامه باز باشند خودکار انجام می‌شود. این دکمه همان لحظه انجامش می‌دهد.")) {
            Line(store.tr("Sync Now", "همگام‌سازی"), icon = R.drawable.ic_sync, onClick = {
                act(store.tr("Syncing", "همگام‌سازی")) {
                    val count = tv.sync(tap = true)
                    if (count == 0) store.tr("Both are already the same.", "هر دو یکی هستند.") else store.tr("Done. $count things brought up to date.", "انجام شد. $count مورد به‌روز شد.")
                }
            })
            val synced = tv.synced
            val problem = tv.syncProblem
            if (synced != null) Line(store.tr("Last Sync", "آخرین همگام‌سازی"), value = DateFormat.getTimeFormat(context).format(Date(synced)))
            else if (problem != null && result == null) Text(problem, Modifier.padding(14.dp), Theme.quiet, fontSize = 13.sp)
        }
        Section(footer = store.tr("For power, volume and arrows on a Samsung TV. Do this once while the TV is on: it asks there whether to allow 30nama.", "برای خاموش و روشن کردن، صدا و جهت‌ها در تلویزیون سامسونگ. یک بار وقتی تلویزیون روشن است انجام دهید؛ تلویزیون برای 30nama اجازه می‌خواهد.")) {
            if (tv.allowed) Line(store.tr("The TV allowed this device", "تلویزیون به این دستگاه اجازه داده است"), icon = R.drawable.ic_check_circle_fill, color = Theme.green)
            Line(if (tv.allowed) store.tr("Ask the TV Again", "اجازه گرفتن دوباره") else store.tr("Allow This Phone", "اجازه گرفتن از تلویزیون"), icon = R.drawable.ic_power, onClick = {
                act(store.tr("Choose Allow on the TV", "در تلویزیون «اجازه» را بزنید")) {
                    tv.allowPower()
                    store.tr("Done. Power, volume and arrows work from here now.", "انجام شد. از این به بعد روشن و خاموش کردن، صدا و جهت‌ها از اینجا کار می‌کنند.")
                }
            })
        }
        val words = working
        val said = result
        if (words != null) Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) { Waiting("$words…") } else if (said != null) Text(said, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Theme.quiet)
        Section { Line(store.tr("Disconnect", "قطع اتصال"), color = Theme.red, onClick = { confirm = true }) }
    }
    if (confirm) Confirm(store.tr("Disconnect this TV?", "اتصال این تلویزیون قطع شود؟"), store.tr("Disconnect", "قطع اتصال"), { confirm = false }) { tv.disconnect() }
}

/** A line above the tab bar while the TV plays; a tap opens the remote. */
@Composable
fun TVBar() {
    val store = LocalStore.current
    val film = TVLink.state?.play ?: return
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF2A2A31)).clickable(onClickLabel = store.tr("Opens the remote", "کنترل را باز می‌کند")) { TVLink.show() }
        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Artwork(film.picture, "", Modifier.size(32.dp, 46.dp).clip(RoundedCornerShape(5.dp)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(film.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(store.tr("On the TV", "در تلویزیون") + if (film.sub.isEmpty()) "" else " · " + film.sub, color = Theme.quiet, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(if (film.paused) R.drawable.ic_play_arrow_fill else R.drawable.ic_pause_fill, if (film.paused) store.tr("Play", "پخش") else store.tr("Pause", "مکث")) { TVLink.press("toggle") }
    }
}

// "Play on TV": only there when a TV is connected

@Composable
private fun words() = LocalStore.current.tr("Play on TV", "پخش در تلویزیون")
/** A line in a menu. */
@Composable
fun PlayOnTVRow(post: Post, episode: Episode? = null, close: () -> Unit) {
    if (TVLink.connected && !post.comingSoon) MenuRow(words(), R.drawable.ic_tv) { close(); TVLink.playTitle(post, episode) }
}
/** On the title's page. */
@Composable
fun PlayOnTVPill(post: Post) { if (TVLink.connected && !post.comingSoon) Pill(words(), R.drawable.ic_tv, small = true) { TVLink.playTitle(post) } }
@Composable
fun PlayOnTVIcon(post: Post) {
    if (TVLink.connected && !post.comingSoon) Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button) { TVLink.playTitle(post) }, Alignment.Center) { Glyph(R.drawable.ic_tv, words(), 20.dp) }
}
