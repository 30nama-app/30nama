package app.nama30.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Opinion
import app.nama30.android.core.Post
import app.nama30.android.core.Prefs
import app.nama30.android.core.TasteMark
import app.nama30.android.player.AudioMix
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

fun subtitleColors(store: AppStore) = listOf("white" to store.tr("White", "سفید"), "yellow" to store.tr("Yellow", "زرد"), "cyan" to store.tr("Cyan", "فیروزه‌ای"), "green" to store.tr("Green", "سبز"))

/** Shared by Settings and the player's subtitle panel. */
@Composable
fun SubtitleStyle() {
    val store = LocalStore.current
    Picker(store.tr("Color", "رنگ"), subtitleColors(store), Prefs.subtitleColor) { Prefs.subtitleColor = it }
    Stepper(store.tr("Size", "اندازه") + " ${Prefs.subtitleSize}", { Prefs.subtitleSize = (Prefs.subtitleSize - 2).coerceAtLeast(14) }) { Prefs.subtitleSize = (Prefs.subtitleSize + 2).coerceAtMost(40) }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(store.tr("Brightness", "روشنایی"), fontSize = 16.sp)
        Slider(Prefs.subtitleBrightness, { Prefs.subtitleBrightness = (it * 10).roundToInt() / 10f }, valueRange = 0.1f..1f, steps = 8)
    }
}

@Composable
fun SettingsPage() {
    val store = LocalStore.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    if (leaving) Confirm(store.tr("Sign out of 30nama?", "از حساب خارج شوید؟"), store.tr("Sign Out", "خروج"), { leaving = false }) { store.logout() }
    LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp)) {
        item {
            Section(store.tr("Account", "حساب کاربری")) {
                val account = store.session?.account
                if (account == null) Line(store.tr("Sign In", "ورود"), color = Theme.red, onClick = { store.loginPresented = true })
                else {
                    if (account.name.isNotEmpty() || account.email.isNotEmpty()) Line(account.name.ifEmpty { account.email }, detail = account.email.takeIf { account.name.isNotEmpty() && it.isNotEmpty() })
                    if (account.type.isNotEmpty()) Line(store.tr("Account", "حساب"), value = account.type)
                    if (account.expires.isNotEmpty()) Line(store.tr("Expires", "انقضا"), value = account.expires)
                    Line(store.tr("Switch Profile", "تغییر پروفایل"), value = store.profile.name, onClick = { store.choosingProfile = true })
                    store.accountError?.let { Line(it, color = Theme.quiet); Line(store.tr("Retry", "تلاش دوباره"), onClick = { store.validateAccount() }) }
                    Line(store.tr("Sign Out", "خروج"), color = Theme.red, onClick = { leaving = true })
                }
            }
        }
        item { Section(store.tr("Suggestions", "پیشنهادها")) { Opens(store.tr("Your Taste", "سلیقه شما"), R.drawable.ic_thumb_up, Screen.Taste); Opens(store.tr("AI", "هوش مصنوعی"), R.drawable.ic_sparkles, Screen.AI) } }
        item { Section(store.tr("TV", "تلویزیون")) { Opens(store.tr("TV Connection and Sync", "اتصال و همگام‌سازی تلویزیون"), R.drawable.ic_tv, Screen.TV) } }
        item {
            Section(store.tr("Appearance", "نمایش")) {
                Picker(store.tr("Language", "زبان"), listOf("en" to "English", "fa" to "فارسی"), store.language) { store.language = it }
                Toggle(store.tr("Reduce Motion", "کاهش حرکت"), Prefs.reduceMotion) { Prefs.reduceMotion = it }
            }
        }
        item {
            Section(store.tr("Playback", "پخش"), store.tr("Every title starts with this quality. Auto lets a stream follow your internet speed. You can still change it while watching.",
                "همهٔ عنوان‌ها با این کیفیت شروع می‌شوند. «خودکار» کیفیت پخش آنلاین را با سرعت اینترنت هماهنگ می‌کند. هنگام تماشا هم می‌توانید عوضش کنید.")) {
                Picker(store.tr("Player", "پخش‌کننده"), listOf("auto" to store.tr("Auto (ExoPlayer / VLC)", "خودکار (ExoPlayer / VLC)"), "exo" to store.tr("Prefer ExoPlayer", "ترجیح ExoPlayer"),
                    "vlc" to store.tr("Prefer VLC", "ترجیح VLC")), Prefs.engine) { Prefs.engine = it }
                Toggle(store.tr("Next Episode Autoplay", "پخش خودکار قسمت بعد"), Prefs.autoplay) { Prefs.autoplay = it }
                Toggle(store.tr("Automatically Skip Intro and Recap", "رد کردن خودکار مقدمه و خلاصه"), Prefs.autoSkip) { Prefs.autoSkip = it }
                Picker(store.tr("Preferred Audio Mix", "میکس صدای دلخواه"), listOf("" to store.tr("Auto", "خودکار")) + AudioMix.entries.map { it.key to it.label }, Prefs.audioMix) { Prefs.audioMix = it }
                Picker(store.tr("Starting Quality", "کیفیت شروع پخش"), listOf("highest" to store.tr("Highest", "بالاترین"), "auto" to store.tr("Auto", "خودکار")) +
                    listOf("1080", "720", "480").map { it to store.tr("Up to ${it}p", "تا ${it}p") }, Prefs.startQuality) { Prefs.startQuality = it }
            }
        }
        item {
            Section(store.tr("Subtitles", "زیرنویس")) {
                Picker(store.tr("Default Language", "زبان پیش‌فرض"), listOf("off" to store.tr("Off", "خاموش"), "en" to "English", "fa" to "فارسی"), Prefs.subtitleLanguage) { Prefs.subtitleLanguage = it }
                SubtitleStyle()
            }
        }
        item {
            Section(store.tr("Downloads", "دانلودها")) {
                Opens(store.tr("Manage Downloads", "مدیریت دانلودها"), R.drawable.ic_download_for_offline, Screen.Downloads)
                Toggle(store.tr("Wi-Fi only", "فقط وای‌فای"), Prefs.wifiOnly) { Prefs.wifiOnly = it }
            }
        }
        item {
            Section(store.tr("Storage", "ذخیره‌سازی")) {
                Line(store.tr("Clear Response & Image Cache", "پاک کردن حافظه موقت"), onClick = {
                    store.provider.clearCache()
                    val images = SingletonImageLoader.get(context)
                    images.memoryCache?.clear()
                    scope.launch { withContext(Dispatchers.IO) { images.diskCache?.clear() } }
                })
                Line(store.tr("Clear Recent Searches", "پاک کردن جستجوهای اخیر"), onClick = { store.clearSearches() })
                store.persistenceError?.let { Line(it, color = Theme.quiet) }
            }
        }
        item {
            Section(store.tr("About", "درباره"), store.tr("Based on 30nama-tizenos by Rebin Sharifi and 30nama-apps by thesaikodelik (MIT). Plays with ExoPlayer and VLC (libVLC, LGPL 2.1). Icons: Material Symbols by Google (Apache 2.0). Skip Intro contains data from IntroDB (introdb.app), and uses TheIntroDB.",
                "بر اساس 30nama-tizenos و 30nama-apps (MIT). پخش با ExoPlayer و VLC (libVLC، LGPL 2.1). نمادها: Material Symbols از گوگل (Apache 2.0). زمان تیتراژها شامل داده‌های IntroDB (introdb.app) و TheIntroDB است.")) {
                Line("30nama", value = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() })
            }
        }
    }
}

/** Everything the suggestions are based on. */
@Composable
fun TastePage() {
    val store = LocalStore.current
    var confirming by remember { mutableStateOf(false) }
    if (confirming) Confirm(store.tr("Reset your taste?", "سلیقه بازنشانی شود؟"), store.tr("Reset Taste", "بازنشانی سلیقه"), { confirming = false }) { store.resetTaste() }
    val marks = store.taste.marks.values.sortedByDescending { it.date }
    @Composable
    fun list(title: String, marks: List<TasteMark>, remove: (Post) -> Unit) {
        if (marks.isNotEmpty()) Section(title) {
            for (mark in marks) Line(mark.post.title.value(store.fa), onClick = { Nav.open(Screen.Title(mark.post)) }) {
                IconButton(R.drawable.ic_close, store.tr("Remove", "حذف"), 20.dp, Theme.quiet) { remove(mark.post) }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), held("list") { LazyListState() }, PaddingValues(bottom = 24.dp)) {
        item {
            Section(footer = store.tr("Suggestions also use your 30nama favorites and what you watch in this app.", "پیشنهادها از علاقه‌مندی‌های ۳۰نما و تماشای شما در این برنامه هم استفاده می‌کنند.")) {
                Line(store.tr("Choose Titles You Like", "انتخاب عنوان‌های محبوب"), icon = R.drawable.ic_add_circle, onClick = { Nav.overlay = Overlay.TastePicker })
            }
        }
        item { list(store.tr("You Love", "عاشقشان هستید"), marks.filter { it.opinion == Opinion.LOVE }) { store.rate(it, null) } }
        item { list(store.tr("You Like", "دوست دارید"), marks.filter { it.opinion == Opinion.LIKE }) { store.rate(it, null) } }
        item { list(store.tr("You Don’t Like", "دوست ندارید"), marks.filter { it.opinion == Opinion.DISLIKE }) { store.rate(it, null) } }
        if (store.taste.titles.isNotEmpty()) item {
            Section(store.tr("Hidden Titles", "عنوان‌های پنهان")) {
                for (hidden in store.taste.titles.values.sortedByDescending { it.date }) Line(hidden.post.title.value(store.fa)) {
                    QuietButton(store.tr("Show Again", "نمایش دوباره")) { store.hideTitle(hidden.post, false) }
                }
            }
        }
        if (store.taste.hide.isNotEmpty()) item {
            Section(store.tr("Hidden Genres", "ژانرهای پنهان")) {
                store.taste.hide.entries.sortedByDescending { it.value.date }.forEach { (slug, genre) ->
                    Line(genre.name) { QuietButton(store.tr("Show Again", "نمایش دوباره")) { store.hideGenre(slug, genre.name, false) } }
                }
            }
        }
        item { list(store.tr("Watched", "دیده شده"), marks.filter { it.watched }) { store.setWatched(it, false) } }
        item {
            Section(footer = store.tr("Clears what you like and love. Watched marks, dislikes and hidden titles stay.", "عنوان‌هایی که دوست دارید پاک می‌شوند. علامت‌های دیده شده، عنوان‌هایی که دوست ندارید و عنوان‌های پنهان می‌مانند.")) {
                Line(store.tr("Reset Taste", "بازنشانی سلیقه"), color = Theme.red, onClick = { confirming = true })
            }
        }
    }
}
