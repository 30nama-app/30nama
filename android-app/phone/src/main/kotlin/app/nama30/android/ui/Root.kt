package app.nama30.android.ui

import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.AppLinks
import app.nama30.android.R
import app.nama30.android.ask.AIPage
import app.nama30.android.ask.AskKeyPage
import app.nama30.android.ask.AskPage
import app.nama30.android.core.AppStore
import app.nama30.android.core.Prefs
import app.nama30.android.tv.TVBar
import app.nama30.android.tv.TVLink
import app.nama30.android.tv.TVRemotePage
import app.nama30.android.tv.TVSettingsPage

private val colors = darkColorScheme(primary = Theme.red, onPrimary = Color.White, background = Theme.background, onBackground = Color.White,
    surface = Theme.background, onSurface = Color.White, surfaceVariant = Theme.card, onSurfaceVariant = Theme.quiet, secondaryContainer = Theme.card,
    onSecondaryContainer = Color.White, surfaceContainer = Theme.card, surfaceContainerHigh = Theme.card, surfaceContainerHighest = Theme.card, outline = Color(0xFF55555E))

@Composable
fun Look(store: AppStore, content: @Composable () -> Unit) {
    MaterialTheme(colors) {
        CompositionLocalProvider(LocalStore provides store, LocalContentColor provides Color.White,
            LocalLayoutDirection provides if (store.fa) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content)
    }
}
/** Movement is off in the app's settings, in Android's, or while the screen is read aloud. */
@Composable
fun still(): Boolean {
    val context = LocalContext.current
    val system = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
            (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled
    }
    return Prefs.reduceMotion || system
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Root(store: AppStore) = Look(store) {
    val viewer = remember { arrayOf(store.viewer) }
    LaunchedEffect(store.viewer) { if (viewer[0] != store.viewer) { viewer[0] = store.viewer; Nav.reset() } }
    val rail = LocalConfiguration.current.screenWidthDp >= 600
    // A page asked for from outside. It waits while the app asks who is watching.
    LaunchedEffect(AppLinks.page, store.choosingProfile, store.viewer) {
        val page = AppLinks.page
        if (page != null && !(store.choosingProfile && store.signedIn)) { AppLinks.page = null; Nav.home(Tab.HOME); Nav.open(page) }
    }
    LaunchedEffect(AppLinks.query) { if (AppLinks.query != null) Nav.home(Tab.SEARCH) }
    Box(Modifier.fillMaxSize().background(Theme.background)) {
        val choosing = store.choosingProfile && store.signedIn
        if (choosing) ProfilesPage() else Row(Modifier.fillMaxSize()) {
            if (rail) NavigationRail(containerColor = Theme.background, header = { BrandMark() }) {
                Spacer(Modifier.weight(1f))
                for (tab in Tab.entries) NavigationRailItem(tab == Nav.tab, { Nav.select(tab) }, { TabIcon(tab) }, label = { Text(tab.title(store), fontSize = 12.sp) },
                    colors = NavigationRailItemDefaults.colors(selectedIconColor = Theme.red, selectedTextColor = Theme.red, indicatorColor = Theme.card,
                        unselectedIconColor = Theme.quiet, unselectedTextColor = Theme.quiet))
                Spacer(Modifier.weight(1f))
            }
            Column(Modifier.weight(1f)) {
                Box(Modifier.weight(1f).then(if (rail) Modifier.navigationBarsPadding() else Modifier).imePadding()) { // on a phone the tabs keep the space free
                    val entry = Nav.stack.last()
                    BackHandler(Nav.stack.size > 1 || Nav.tab != Tab.HOME) { if (Nav.stack.size > 1) Nav.back() else Nav.select(Tab.HOME) }
                    key(entry) { CompositionLocalProvider(LocalEntry provides entry) { Shown(entry.screen) } }
                }
                val typing = WindowInsets.isImeVisible
                if (Nav.tab != Tab.TV && !typing) Box(if (rail) Modifier.navigationBarsPadding() else Modifier) { TVBar() }
                if (!rail && !typing) NavigationBar(containerColor = Theme.card) {
                    for (tab in Tab.bar) NavigationBarItem(tab == Nav.tab, { Nav.select(tab) }, { TabIcon(tab) },
                        label = { Text(tab.title(store), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Theme.red, selectedTextColor = Theme.red, indicatorColor = Color.Transparent,
                            unselectedIconColor = Theme.quiet, unselectedTextColor = Theme.quiet))
                }
            }
        }
        if (!choosing) when (val overlay = Nav.overlay) {
            Overlay.TastePicker -> Layer { TastePicker() }
            is Overlay.DownloadPicker -> Layer { DownloadPicker(overlay) }
            is Overlay.QualityPicker -> Layer { QualityPicker(overlay) }
            null -> {}
        }
        if (store.loginPresented) Layer { LoginPage() }
        Outside()
    }
}
/** What comes from outside the pages: a TV that asks to be connected, how a sync went, and a shared title that is looked up. */
@Composable
private fun BoxScope.Outside() {
    val store = LocalStore.current
    val said = TVLink.said
    var last by remember { mutableStateOf("") }
    if (said != null) last = said
    AnimatedVisibility(said != null, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 20.dp, vertical = 58.dp),
        slideInVertically { -it } + fadeIn(), slideOutVertically { -it } + fadeOut()) { Bubble(last, TVLink.pressed, R.drawable.ic_tv) }
    AppLinks.looking?.let { name ->
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 100.dp)) { Bubble(store.tr("Looking for $name…", "جستجوی $name…"), true, R.drawable.ic_search) }
    }
    TVLink.offered?.let { address ->
        Confirm(store.tr("Connect This TV?", "این تلویزیون وصل شود؟"), store.tr("Connect", "وصل کردن"), { TVLink.offered = null },
            store.tr("The 30nama app on the TV at ${address.host}. You can then play titles there, use this device as its remote and keep your history the same on both.",
                "برنامه 30nama در تلویزیون با نشانی ${address.host}. بعد از آن می‌توانید عنوان‌ها را آنجا پخش کنید، از این دستگاه به جای کنترل استفاده کنید و سابقهٔ تماشا در هر دو یکی می‌ماند.")) {
            TVLink.connect(address)
            TVLink.show()
        }
    }
}
@Composable
private fun Bubble(text: String, busy: Boolean, icon: Int) = Row(Modifier.background(Color(0xF22A2A31), RoundedCornerShape(22.dp)).heightIn(min = 44.dp).padding(horizontal = 18.dp, vertical = 10.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    if (busy) Busy(size = 18.dp) else Glyph(icon, size = 20.dp)
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 4, overflow = TextOverflow.Ellipsis)
}
/** Covers the page below and takes its touches. */
@Composable
private fun Layer(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().background(Theme.background).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }.navigationBarsPadding().imePadding()) { content() }

@Composable
private fun TabIcon(tab: Tab) = androidx.compose.material3.Icon(painterResource(if (tab != Nav.tab) tab.icon else when (tab) {
    Tab.HOME -> R.drawable.ic_home_fill
    Tab.TV -> R.drawable.ic_tv_fill
    Tab.LIBRARY -> R.drawable.ic_bookmark_fill
    Tab.SETTINGS -> R.drawable.ic_settings_fill
    else -> tab.icon
}), null, Modifier.size(24.dp))

@Composable
fun Brand(size: Int = 44) = Image(painterResource(R.drawable.brand), "30nama", Modifier.size(size.dp))

/** The logo at the top. A tap syncs with the TV. */
@Composable
fun BrandMark() {
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val size = if (!TVLink.pressed || still()) 1f else rememberInfiniteTransition(label = "sync").animateFloat(1f, 0.84f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "sync").value
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = store.tr("Syncs with the TV", "با تلویزیون همگام می‌کند")) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); TVLink.syncNow() }
        .graphicsLayer { scaleX = size; scaleY = size }, Alignment.Center) { Brand() }
}

/** The bar above every page, with a way back when there is one. */
@Composable
fun Page(title: String, actions: @Composable RowScope.() -> Unit = {}, onClose: (() -> Unit)? = null, brand: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val store = LocalStore.current
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (onClose != null) IconButton(R.drawable.ic_close, store.tr("Close", "بستن"), onClick = onClose)
            else if (Nav.stack.size > 1) IconButton(R.drawable.ic_arrow_back, store.tr("Back", "بازگشت")) { Nav.back() }
            else if (brand) Box(Modifier.padding(start = 6.dp)) { BrandMark() }
            else Spacer(Modifier.width(8.dp))
            Text(title, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        content()
    }
}
@Composable
private fun DownloadsButton() = IconButton(R.drawable.ic_download_for_offline, LocalStore.current.tr("Downloads", "دانلودها")) { Nav.open(Screen.Downloads) }
/** On a phone, where the tabs have no room for it. */
@Composable
private fun SettingsButton() { if (LocalConfiguration.current.screenWidthDp < 600) IconButton(R.drawable.ic_settings, LocalStore.current.tr("Settings", "تنظیمات")) { Nav.open(Screen.Settings) } }

@Composable
private fun Shown(screen: Screen) {
    val store = LocalStore.current
    when (screen) {
        Screen.Root -> when (Nav.tab) {
            Tab.HOME -> Page(Nav.tab.title(store), brand = true, actions = {
                if (!store.signedIn) TextButton({ store.loginPresented = true }) { Text(store.tr("Sign In", "ورود"), color = Theme.red) }
                IconButton(R.drawable.ic_sparkles, store.tr("AI", "هوش مصنوعی")) { Nav.open(Screen.AI) }
                DownloadsButton()
                SettingsButton()
                if (store.signedIn) {
                    val label = store.tr("Profile", "پروفایل") + ": " + store.profile.name
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = label) { store.choosingProfile = true }.semantics { contentDescription = label }, Alignment.Center) { ProfileFace(store.profile, 30.dp) }
                }
            }) { HomePage() }
            Tab.BROWSE -> Page(Nav.tab.title(store), actions = { SettingsButton() }) { BrowsePage() }
            Tab.SEARCH -> Page(Nav.tab.title(store), actions = { SettingsButton() }) { SearchPage() }
            Tab.TV -> Page(Nav.tab.title(store), actions = { if (TVLink.connected) IconButton(R.drawable.ic_settings, store.tr("TV Settings", "تنظیمات تلویزیون")) { Nav.open(Screen.TV) } }) { TVRemotePage() }
            Tab.LIBRARY -> Page(Nav.tab.title(store), actions = { DownloadsButton(); SettingsButton() }) { LibraryPage() }
            Tab.SETTINGS -> Page(Nav.tab.title(store)) { SettingsPage() }
        }
        is Screen.Title -> DetailPage(screen)
        Screen.AdvancedSearch -> Page(store.tr("Advanced Search", "جستجوی پیشرفته")) { AdvancedSearchPage() }
        is Screen.Results -> Page(store.tr("Results", "نتایج")) { ResultsPage(screen.fields) }
        is Screen.Archive -> Page(screen.category.name) { ArchivePage(screen.category.id) }
        is Screen.Shelf -> Page(screen.shelf.name(store.fa)) { ShelfPage(screen.shelf) }
        is Screen.Awards -> AwardsPage(screen)
        Screen.Watched -> Page(store.tr("Watch Again", "تماشای دوباره")) { WatchedPage() }
        Screen.Taste -> Page(store.tr("Your Taste", "سلیقه شما")) { TastePage() }
        Screen.Downloads -> DownloadsPage()
        is Screen.Ask -> Page(store.tr("Ask", "بپرسید")) { AskPage(screen.text) }
        Screen.AI -> Page(store.tr("AI", "هوش مصنوعی") + if (store.profiles.size > 1) " · " + store.profile.name else "") { AIPage() }
        Screen.AskKey -> Page(store.tr("OpenAI Key", "کلید OpenAI")) { AskKeyPage() }
        Screen.TV -> Page(store.tr("TV Settings", "تنظیمات تلویزیون")) { TVSettingsPage() }
        Screen.Settings -> Page(Tab.SETTINGS.title(store)) { SettingsPage() }
    }
}
