package app.nama30.android.downloads

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.App
import app.nama30.android.core.Files
import app.nama30.android.core.Http
import app.nama30.android.core.Localized
import app.nama30.android.core.Post
import app.nama30.android.core.ProviderError
import app.nama30.android.core.attempt
import app.nama30.android.core.send
import app.nama30.android.home.SkipTimes
import app.nama30.android.player.AudioMix
import app.nama30.android.player.Episode
import app.nama30.android.player.EpisodeFiles
import app.nama30.android.player.Manifests
import app.nama30.android.player.MediaSource
import app.nama30.android.player.PlaybackCatalogue
import app.nama30.android.player.PlaybackRequest
import app.nama30.android.player.SubtitleCue
import app.nama30.android.player.natural
import app.nama30.media.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
enum class DownloadStatus { PREPARING, DOWNLOADING, PAUSED, VALIDATING, READY, FAILED }

/** One saved title. Links are never kept: they carry the account's access. */
@Serializable
data class DownloadRecord(
    val id: String, val scope: String, val post: Post,
    val episodeID: String, val fileID: String, val season: String, val episode: String, val title: Localized,
    val introStart: Double, val introEnd: Double, val recapStart: Double, val recapEnd: Double, val credits: Double,
    val container: String, val height: Int, val bandwidth: Int, val hdr: Boolean, val release: String, val codec: String, val mix: AudioMix?,
    val downloadID: String, val quality: String, val wifiOnly: Boolean, val incompatible: Boolean = false,
    val status: DownloadStatus = DownloadStatus.PREPARING, val progress: Double = 0.0,
    /** The video's name inside the download's own folder, once it is complete. */
    val file: String? = null,
    /** Name and length of the file on the server, so an interrupted download continues only with the same file. */
    val remoteName: String = "", val remoteSize: Long = 0,
    val subtitles: Map<String, String> = emptyMap(), val error: String? = null, val created: Long = System.currentTimeMillis(),
) {
    val folder get() = File(Downloads.root, id)
    val available get() = status == DownloadStatus.READY && file != null && File(folder, file).exists()
    val active get() = status == DownloadStatus.PREPARING || status == DownloadStatus.DOWNLOADING || status == DownloadStatus.VALIDATING

    fun matches(source: MediaSource) = source.supported && source.container == container && source.height == height && source.hdr == hdr &&
        source.release == release && source.mix == mix && (downloadID.isEmpty() || source.downloadID == downloadID)
    val localSource: MediaSource?
        get() = if (!available) null else MediaSource(Uri.fromFile(File(folder, file!!)).toString(), height, bandwidth, hdr, codec, release,
            container = container, mix = mix, matchedSubtitles = subtitles.mapValues { Uri.fromFile(File(folder, it.value)).toString() },
            downloadID = downloadID, knownIncompatible = incompatible)
    val localEpisode: Episode?
        get() = localSource?.let { Episode(fileID, post.id, season, episode, title, "", listOf(it), it.matchedSubtitles, introStart, introEnd, recapStart, recapEnd, credits) }
    /** 30nama can return another file identifier for the same episode, so the episode number also identifies it. */
    fun covers(item: Episode, only: Boolean): Boolean {
        if (episodeID == item.id || fileID.isNotEmpty() && fileID == item.fileID) return true
        if (episode.isEmpty() || item.number.isEmpty()) return only && !post.isSeries
        return season == item.season && Episode.sameNumber(episode, item.number)
    }
}

/** The server no longer accepts this link. */
class LinkRefused : Exception()
class NoSpace : Exception()

@SuppressLint("StaticFieldLeak") // the application, not a page
object Downloads {
    private enum class Net { NONE, MOBILE, WIFI }
    private lateinit var app: Context
    lateinit var root: File
        private set
    var records by mutableStateOf(emptyList<DownloadRecord>())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    private val links = mutableMapOf<String, Pair<MediaSource, Map<String, String>>>()
    private val savedProgress = mutableMapOf<String, Double>()
    private val network = MutableStateFlow(Net.NONE)
    private val places = Semaphore(2)
    private val client = Http.open.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val manifest get() = File(root, "records.json")
    private val serializer = ListSerializer(DownloadRecord.serializer())
    val running get() = jobs.isNotEmpty()
    /** For the notification. */
    val current get() = records.filter { it.id in jobs }

    fun open(context: Context) {
        app = context.applicationContext
        root = File(app.filesDir, "Nama/Downloads")
        records = Files.read(manifest, serializer).orEmpty()
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(id: Network, able: NetworkCapabilities) {
                val wifi = able.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || able.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    able.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                network.value = if (wifi) Net.WIFI else Net.MOBILE
            }
            override fun onLost(id: Network) { network.value = Net.NONE }
        })
    }
    private fun allowed(net: Net, wifiOnly: Boolean) = net == Net.WIFI || net == Net.MOBILE && !wifiOnly
    fun waitingForWifi(record: DownloadRecord) = record.wifiOnly && network.value == Net.MOBILE

    // Records

    private fun save() = Files.write(manifest, serializer, records) { error = "Could not save download information." }
    private fun find(id: String) = records.firstOrNull { it.id == id }
    private fun update(id: String, keep: Boolean = true, change: (DownloadRecord) -> DownloadRecord) {
        if (records.none { it.id == id }) return
        records = records.map { if (it.id == id) change(it) else it }
        if (keep) save()
    }
    private fun fail(id: String, message: String) = update(id) { it.copy(status = DownloadStatus.FAILED, error = message) }
    fun forScope(scope: String) = records.filter { it.scope == scope }.sortedByDescending { it.created }
    fun existing(scope: String, post: Post, episode: Episode) = records.firstOrNull { it.scope == scope && it.post.id == post.id && it.episodeID == episode.id }
    fun saved(scope: String, post: Post, episode: Episode, only: Boolean) =
        records.firstOrNull { it.scope == scope && it.post.id == post.id && it.available && it.covers(episode, only) }
    /** Finished downloads of one title, in episode order. */
    fun saved(scope: String, post: Post) = records.filter { it.scope == scope && it.post.id == post.id && it.available }
        .sortedWith(compareBy(natural, DownloadRecord::season).thenBy(natural, DownloadRecord::episode))
    fun choices(episode: Episode) = if (episode.sources.none { it.fromDownload }) emptyList()
        else episode.sources.filter { it.supported && (!it.direct || it.fromDownload) }
    fun migrateScope(old: String, new: String) {
        records = records.map { if (it.scope == old) it.copy(scope = new) else it }
        save()
    }
    fun size(record: DownloadRecord): Long = record.folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // Starting and stopping

    fun enqueue(scope: String, post: Post, episode: Episode, source: MediaSource, all: List<Episode>, wifiOnly: Boolean) {
        if (!source.supported || source.local || existing(scope, post, episode) != null) return
        val record = DownloadRecord(UUID.randomUUID().toString(), scope, post, episode.id, episode.fileID, episode.season, episode.number, episode.title,
            episode.introStart, episode.introEnd, episode.recapStart, episode.recapEnd, episode.credits, source.container, source.height, source.bandwidth,
            source.hdr, source.release, source.codec, source.mix, source.downloadID, source.label, wifiOnly, source.knownIncompatible)
        records = records + record
        save()
        begin(record.id) {
            val right = EpisodeFiles.resolve(source, episode, all) ?: throw ProviderError.Unavailable()
            right to episode.subtitles(right)
        }
        val index = all.indexOfFirst { it.id == episode.id }
        if ((episode.introEnd <= 0 || episode.credits <= 0) && index >= 0) this.scope.launch { // kept with the file, for watching without internet
            val times = SkipTimes.find(post, all, index) ?: return@launch
            if (times.intro == null && times.recap == null && times.credits == null) return@launch
            update(record.id) {
                val recap = times.recap.takeIf { _ -> it.recapEnd <= 0 }
                val intro = times.intro.takeIf { _ -> it.introEnd <= 0 }
                val credits = times.credits?.takeIf { c -> c.end <= 0 && !c.more && it.credits <= 0 }
                it.copy(introStart = intro?.first ?: it.introStart, introEnd = intro?.second ?: it.introEnd, credits = credits?.start ?: it.credits,
                    recapStart = recap?.first ?: it.recapStart, recapEnd = recap?.second ?: it.recapEnd)
            }
        }
    }
    private fun begin(id: String, first: (suspend () -> Pair<MediaSource, Map<String, String>>)? = null) {
        if (jobs[id]?.isActive == true) return
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                if (first != null) links[id] = first()
                places.withPermit { run(id) }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { fail(id, "This video is unavailable for offline saving. Retry or choose a different quality.") }
        }
        jobs[id] = job
        job.invokeOnCompletion { scope.launch { if (jobs[id] === job) jobs.remove(id); DownloadService.refresh(app) } }
        DownloadService.refresh(app)
        job.start()
    }
    /** Continues what was interrupted when the app closed. */
    fun resumeInterrupted(scope: String) {
        for (record in records) when {
            record.scope != scope || record.id in jobs -> {}
            record.active -> begin(record.id)
            record.status == DownloadStatus.READY && !record.available -> fail(record.id, "The saved video is no longer on this device.")
        }
    }
    fun resumeAfterSignIn(scope: String) = resumeInterrupted(scope)
    fun pause(id: String) {
        jobs.remove(id)?.cancel()
        update(id) { if (it.active) it.copy(status = DownloadStatus.PAUSED) else it }
        DownloadService.refresh(app)
    }
    fun pauseAll(scope: String) = records.filter { it.scope == scope && it.active }.forEach { pause(it.id) }
    /** Android ended the background time. The downloads continue when the app is opened again. */
    fun suspendAll() {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
    }
    fun resume(id: String) {
        update(id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
        begin(id)
    }
    fun retry(record: DownloadRecord, wifiOnly: Boolean) {
        val current = find(record.id) ?: return
        if (current.available || current.active) return
        links.remove(record.id)
        update(record.id) { it.copy(status = DownloadStatus.PREPARING, error = null, wifiOnly = wifiOnly) }
        begin(record.id)
    }
    fun remove(selected: List<DownloadRecord>) {
        error = null
        for (record in selected) {
            val job = jobs.remove(record.id)
            job?.cancel()
            links.remove(record.id)
            records = records.filter { it.id != record.id }
            scope.launch {
                job?.join() // nothing may write into the folder any more
                if (!withContext(Dispatchers.IO) { record.folder.deleteRecursively() }) error = "Could not remove the saved video."
            }
        }
        save()
        DownloadService.refresh(app)
    }

    // Working

    /** Asks 30nama for a new link to the same file. */
    private suspend fun renew(record: DownloadRecord): Pair<MediaSource, Map<String, String>> {
        val store = App.store
        if (record.scope != store.scope) throw ProviderError.SessionChanged()
        val catalogue = store.playback(record.post)
        val episode = catalogue.episodes.firstOrNull { it.id == record.episodeID || it.season == record.season && it.number == record.episode } ?: throw ProviderError.NoPlaybackSources()
        val source = Manifests.inspect(choices(episode), Device.hdr(app)).firstOrNull(record::matches) ?: throw ProviderError.NoPlaybackSources()
        val right = EpisodeFiles.resolve(source, episode, catalogue.episodes) ?: throw ProviderError.NoPlaybackSources()
        return right to episode.subtitles(right)
    }
    private suspend fun run(id: String) {
        var failures = 0
        var renewed = links[id] == null
        var before = -1.0
        while (true) {
            val record = find(id) ?: return
            if (!allowed(network.value, record.wifiOnly)) {
                update(id) { it.copy(status = DownloadStatus.DOWNLOADING) }
                network.first { allowed(it, record.wifiOnly) }
            }
            try {
                val link = links[id] ?: renew(record).also { links[id] = it }
                update(id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
                saveSubtitles(record, link.second)
                val file = if (link.first.direct) saveFile(id, link.first) else HlsSaver(client, record.folder, { step(id, it) }, { check(record) }).save(link.first)
                update(id) { it.copy(status = DownloadStatus.VALIDATING, file = file.name) }
                val playable = if (link.first.direct) Device.verify(app, file) else true
                if (playable) update(id) { it.copy(status = DownloadStatus.READY, progress = 1.0, error = null) }
                else {
                    withContext(Dispatchers.IO) { file.delete() }
                    update(id) { it.copy(file = null, progress = 0.0) }
                    fail(id, "The downloaded video could not be verified for offline playback.")
                }
                links.remove(id)
                return
            } catch (error: CancellationException) { throw error }
            catch (_: NoSpace) { return fail(id, "There is not enough free space for this video.") }
            catch (_: LinkRefused) {
                links.remove(id)
                if (renewed) return fail(id, "This video is unavailable for offline saving. Retry or choose a different quality.")
                renewed = true // links expire; ask for a new one once
            } catch (error: Exception) {
                val passing = error is IOException || error is ProviderError.Unavailable || error is ProviderError.Server || error is ProviderError.RateLimited
                if (!passing) return fail(id, "Could not refresh this download. Check your connection and account.")
                val now = find(id)?.progress ?: return
                if (now > before + 0.001) { failures = 0; renewed = false }
                before = now
                if (++failures > 5) return fail(id, "Download interrupted. Retry when connected.")
                delay(2000L * failures)
            }
        }
    }
    private fun check(record: DownloadRecord) { if (!allowed(network.value, record.wifiOnly)) throw IOException("The network changed") }
    private suspend fun step(id: String, progress: Double) = withContext(Dispatchers.Main) {
        val keep = Math.abs(progress - (savedProgress[id] ?: 0.0)) >= 0.05
        if (keep) savedProgress[id] = progress
        update(id, keep) { it.copy(progress = progress.coerceIn(0.0, 1.0)) }
        DownloadService.refresh(app)
    }

    private suspend fun saveFile(id: String, source: MediaSource): File {
        val record = find(id) ?: throw CancellationException()
        val done = File(record.folder, "video." + source.container.lowercase())
        val part = File(record.folder, done.name + ".part")
        val same = record.remoteName == source.name && record.remoteSize > 0
        return withContext(Dispatchers.IO) {
            record.folder.mkdirs()
            if (done.exists() && same && done.length() == record.remoteSize) return@withContext done
            if (!same) part.delete()
            val start = part.length()
            val request = Request.Builder().url(source.url)
            if (start > 0) request.header("Range", "bytes=$start-")
            client.send(request.build()).use { response ->
                val type = response.header("Content-Type").orEmpty()
                if (response.code == 416) { part.delete(); throw IOException("Start again") }
                if (response.code >= 500 || response.code == 429) throw IOException("HTTP ${response.code}")
                if (response.code !in 200..299 || "text/html" in type) throw LinkRefused()
                var position = if (response.code == 206) start else 0
                val length = response.body.contentLength()
                val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: if (length > 0) position + length else 0
                if (response.code == 206 && start > 0 && total != record.remoteSize) { part.delete(); throw IOException("Another file") }
                if (total - position > record.folder.usableSpace - 50_000_000) throw NoSpace()
                withContext(Dispatchers.Main) { update(id) { it.copy(remoteName = source.name, remoteSize = total) } }
                var shown = 0L
                FileOutputStream(part, position > 0).use { output ->
                    val input = response.body.byteStream()
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        position += count
                        val now = System.currentTimeMillis()
                        if (now - shown > 700) {
                            shown = now
                            check(record)
                            if (total > 0) step(id, position.toDouble() / total)
                        }
                    }
                }
                if (total > 0 && position < total || position < 100_000) throw IOException("Incomplete")
            }
            done.delete()
            if (!part.renameTo(done)) throw IOException("Could not finish the file")
            done
        }
    }
    private fun saveSubtitles(record: DownloadRecord, urls: Map<String, String>) {
        for ((language, url) in urls) {
            if (language !in setOf("en", "fa") || language in record.subtitles) continue
            scope.launch {
                val text = attempt { SubtitleCue.text(Manifests.bytes(url, 4_194_304)) } ?: return@launch
                if (SubtitleCue.parse(text).isEmpty() || find(record.id) == null) return@launch
                val written = attempt { withContext(Dispatchers.IO) { record.folder.mkdirs(); File(record.folder, "$language.vtt").writeText(text) } }
                if (written != null) update(record.id) { it.copy(subtitles = it.subtitles + (language to "$language.vtt")) }
            }
        }
    }

    fun playback(record: DownloadRecord): PlaybackRequest? {
        val store = App.store
        if (record.scope != store.scope || !record.available) return null
        val episodes = saved(record.scope, record.post).mapNotNull { it.localEpisode }
        val index = episodes.indexOfFirst { it.id == record.episodeID || it.number == record.episode && it.season == record.season }
        if (index < 0) return null
        val position = store.place(record.post, episodes[index])
        return PlaybackRequest(record.post, PlaybackCatalogue(episodes), index, position, offline = true)
    }
}
