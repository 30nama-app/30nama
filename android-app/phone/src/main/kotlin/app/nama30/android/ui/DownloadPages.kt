package app.nama30.android.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nama30.android.R
import app.nama30.android.core.AppStore
import app.nama30.android.core.Prefs
import app.nama30.android.core.readable
import app.nama30.android.downloads.DownloadRecord
import app.nama30.android.downloads.DownloadStatus
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.EpisodeStills
import app.nama30.android.player.Episode
import app.nama30.android.player.Manifests
import app.nama30.android.player.MediaSource
import app.nama30.android.player.PlayerActivity
import app.nama30.android.player.readableSize
import app.nama30.media.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DownloadPicker(overlay: Overlay.DownloadPicker) {
    val store = LocalStore.current
    val context = LocalContext.current
    val close = { Nav.overlay = null }
    var episodes by remember { mutableStateOf(emptyList<Episode>()) }
    var selected by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf(emptyList<MediaSource>()) }
    var source by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var partial by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableIntStateOf(0) } // a refresh can give the same episode, which must be read again
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val episode = episodes.firstOrNull { it.id == selected }
    BackHandler { close() }
    LaunchedEffect(refresh) {
        loading = true
        problem = null
        choices = emptyList()
        try {
            val catalogue = store.playback(overlay.post)
            episodes = catalogue.episodes
            partial = catalogue.partial
            if (episodes.none { it.id == selected }) selected = (episodes.firstOrNull { it.id == overlay.episode } ?: episodes.firstOrNull())?.id.orEmpty()
            if (selected.isEmpty()) loading = false
            loaded++
            episodes = EpisodeStills.named(episodes, EpisodeStills.load(overlay.post, episodes)) // the download keeps the name
        } catch (error: CancellationException) { throw error } catch (error: Exception) { loading = false; problem = error.readable }
    }
    LaunchedEffect(episode?.id, loaded) {
        if (episode == null) return@LaunchedEffect
        loading = true
        choices = emptyList()
        source = ""
        choices = Manifests.inspect(Downloads.choices(episode), Device.hdr(context)).filter { it.supported }
        source = choices.firstOrNull()?.id.orEmpty()
        loading = false
    }
    Page(store.tr("Download", "دانلود"), onClose = close) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            if (episodes.size > 1) item {
                Section { Picker(store.tr("Episode", "قسمت"), episodes.map { it.id to it.label + " " + it.title.value(store.fa) }, selected) { selected = it } }
            }
            if (partial && !loading) item {
                TextButton({ refresh++ }) { Text(store.tr("Some sources are unavailable. Refresh", "برخی منابع در دسترس نیستند. به‌روزرسانی"), color = Theme.red) }
            }
            val existing = episode?.let { Downloads.existing(store.scope, overlay.post, it) }
            when {
                existing != null -> item {
                    Section {
                        Line(if (existing.available) store.tr("Already downloaded", "دانلود شده") else store.tr("Already in Downloads", "در فهرست دانلودها"), icon = R.drawable.ic_check_circle_fill)
                        Line(if (existing.available) store.tr("Delete Download", "حذف دانلود") else store.tr("Cancel and Delete", "لغو و حذف"), icon = R.drawable.ic_delete, color = Theme.red,
                            onClick = { Downloads.remove(listOf(existing)) })
                    }
                }
                loading -> item { Loading() }
                problem != null -> item { Retry(problem.orEmpty()) { refresh++ } }
                choices.isEmpty() -> item { Empty(store.tr("No compatible offline source is available for this title.", "منبع سازگار برای دانلود این عنوان وجود ندارد.")) }
                else -> {
                    item {
                        Section(store.tr("Download quality", "کیفیت دانلود")) {
                            choices.forEachIndexed { index, choice ->
                                Line(choice.label, detail = if (index == 0) store.tr("Highest", "بالاترین") else null, onClick = { source = choice.id }) {
                                    if (choice.id == source) Glyph(R.drawable.ic_check, tint = Theme.red)
                                }
                            }
                        }
                    }
                    item {
                        Section { Toggle(store.tr("Wi-Fi only", "فقط وای‌فای"), Prefs.wifiOnly) { Prefs.wifiOnly = it } }
                        Button({
                            val choice = choices.firstOrNull { it.id == source }
                            if (episode != null && choice != null) {
                                // The notification shows how far downloads are; they also run without it.
                                if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                Downloads.enqueue(store.scope, overlay.post, episode, choice, episodes, Prefs.wifiOnly)
                                close()
                            }
                        }, Modifier.fillMaxWidth().padding(16.dp)) { Text(store.tr("Download", "دانلود")) }
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsPage() {
    val store = LocalStore.current
    val context = LocalContext.current
    val records = Downloads.forScope(store.scope)
    var removing by remember { mutableStateOf(emptyList<DownloadRecord>()) }
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(emptySet<String>()) }
    var sizes by remember { mutableStateOf(emptyMap<String, Long>()) }
    var menu by remember { mutableStateOf(false) }
    val selected = records.filter { it.id in selection }
    fun size(items: List<DownloadRecord>) = items.sumOf { sizes[it.id] ?: 0 }.takeIf { it > 0 }?.let { readableSize(it.toDouble()) }
    val finished = records.filter { it.available }
    LaunchedEffect(finished.map { it.id }) { sizes = withContext(Dispatchers.IO) { finished.associate { it.id to Downloads.size(it) } } }
    fun stop() { selecting = false; selection = emptySet() }
    BackHandler(selecting) { stop() }
    if (removing.isNotEmpty()) {
        val size = size(removing)?.let { " ($it)" }.orEmpty()
        Confirm((if (removing.size == 1) store.tr("Delete this download?", "این دانلود حذف شود؟") else store.tr("Delete ${removing.size} downloads?", "${removing.size} دانلود حذف شود؟")) + size,
            store.tr("Delete", "حذف"), { removing = emptyList() }) { Downloads.remove(removing); stop() }
    }
    Page(store.tr("Downloads", "دانلودها"), actions = {
        if (selecting) TextButton({ stop() }) { Text(store.tr("Done", "تمام"), color = Theme.red) }
        else if (records.isNotEmpty()) Box {
            IconButton(R.drawable.ic_more_vert, store.tr("Manage Downloads", "مدیریت دانلودها")) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = Theme.card) {
                MenuRow(store.tr("Select", "انتخاب"), R.drawable.ic_check) { menu = false; selecting = true }
                MenuRow(store.tr("Delete All", "حذف همه"), R.drawable.ic_delete, Theme.red) { menu = false; removing = records }
            }
        }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
            size(records)?.let { item { Line(store.tr("Storage Used", "فضای استفاده شده"), value = it) } }
            if (records.isEmpty()) item {
                Empty(store.tr("No downloads yet", "هنوز دانلودی وجود ندارد"), R.drawable.ic_download_for_offline)
                Text(store.tr("Open a movie or episode and select Download to save it for offline viewing.", "یک فیلم یا قسمت را باز کنید و برای تماشای آفلاین دانلود کنید."), Modifier.padding(horizontal = 24.dp), Theme.quiet, fontSize = 15.sp)
            }
            Downloads.error?.let { item { Text(it, Modifier.padding(16.dp), Theme.quiet) } }
            items(records, { it.id }) { record ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) Checkbox(record.id in selection, { on -> selection = if (on) selection + record.id else selection - record.id })
                        Artwork(record.post.poster, "", Modifier.size(56.dp, 84.dp).clip(RoundedCornerShape(7.dp)))
                        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                            Text(record.post.title.value(store.fa), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            if (record.post.isSeries) Text("\u2066" + Episode.label(record.season, record.episode) + "\u2069" + record.title.value(store.fa).let { if (it.isEmpty()) "" else "  $it" }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(record.quality, if (record.available) size(listOf(record)) else null).joinToString(" · "), color = Theme.quiet, fontSize = 12.sp)
                            Text(status(record, store), color = if (record.available) Theme.green else Theme.quiet, fontSize = 12.sp)
                        }
                        if (!selecting) {
                            when {
                                record.available -> IconButton(R.drawable.ic_play_circle_fill, store.tr("Play Offline", "پخش آفلاین"), 30.dp) { Downloads.playback(record)?.let { PlayerActivity.open(context, it) } }
                                record.status == DownloadStatus.DOWNLOADING -> IconButton(R.drawable.ic_pause_circle, store.tr("Pause Download", "مکث دانلود"), 28.dp) { Downloads.pause(record.id) }
                                record.status == DownloadStatus.PAUSED -> IconButton(R.drawable.ic_download_for_offline, store.tr("Resume Download", "ادامه دانلود"), 28.dp) { Downloads.resume(record.id) }
                                record.status == DownloadStatus.FAILED || record.status == DownloadStatus.READY ->
                                    IconButton(R.drawable.ic_refresh, store.tr("Retry Download", "تلاش دوباره"), 28.dp) { Downloads.retry(record, Prefs.wifiOnly) }
                                else -> Box(Modifier.size(48.dp), Alignment.Center) { Busy(size = 24.dp) }
                            }
                            IconButton(R.drawable.ic_delete, store.tr("Delete Download", "حذف دانلود"), tint = Theme.red) { removing = listOf(record) }
                        }
                    }
                    if (record.status == DownloadStatus.DOWNLOADING || record.status == DownloadStatus.PAUSED) Progress(record.progress)
                    record.error?.let { Text(it, color = Theme.quiet, fontSize = 13.sp) }
                }
            }
        }
        if (selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val all = selected.size == records.size
            TextButton({ selection = if (all) emptySet() else records.map { it.id }.toSet() }) { Text(if (all) store.tr("Deselect All", "لغو انتخاب") else store.tr("Select All", "انتخاب همه"), color = Color.White) }
            TextButton({ removing = selected }, enabled = selected.isNotEmpty()) { Text(store.tr("Delete", "حذف") + " (${selected.size})", color = if (selected.isEmpty()) Theme.quiet else Theme.red) }
        }
    }
}
private fun status(record: DownloadRecord, store: AppStore): String {
    val percent = " ${(record.progress * 100).toInt()}%"
    return when (record.status) {
        DownloadStatus.READY -> if (record.available) store.tr("Available offline", "آماده پخش آفلاین") else store.tr("File missing", "فایل موجود نیست")
        DownloadStatus.PREPARING -> store.tr("Preparing…", "در حال آماده‌سازی…")
        DownloadStatus.VALIDATING -> store.tr("Checking saved video…", "بررسی ویدیو…")
        DownloadStatus.DOWNLOADING -> if (Downloads.waitingForWifi(record)) store.tr("Waiting for Wi-Fi", "در انتظار وای‌فای") + percent else store.tr("Downloading", "در حال دانلود") + percent
        DownloadStatus.PAUSED -> store.tr("Paused", "متوقف شده") + percent
        DownloadStatus.FAILED -> store.tr("Download unavailable", "دانلود در دسترس نیست")
    }
}
