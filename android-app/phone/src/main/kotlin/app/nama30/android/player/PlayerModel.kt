package app.nama30.android.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nama30.android.core.AppStore
import app.nama30.android.core.Post
import app.nama30.android.core.Prefs
import app.nama30.android.core.ProviderError
import app.nama30.android.core.attempt
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.SkipTimes
import app.nama30.media.AudioGuard
import app.nama30.media.Device
import app.nama30.media.EngineKind
import app.nama30.media.ExoEngine
import app.nama30.media.MediaEngine
import app.nama30.media.MediaTrack
import app.nama30.media.Ready
import app.nama30.media.UnplayableTracks
import app.nama30.media.VlcEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** `source` is a quality chosen on the title page, for this playback only. */
class PlaybackRequest(val post: Post, val catalogue: PlaybackCatalogue, val index: Int, val position: Double, val offline: Boolean = false, val source: MediaSource? = null)

/** Everything the player does: which source, which engine, what to try next, subtitles and watch reports. */
/** Milliseconds from the start of the credits until the next episode starts. */
const val NEXT_WAIT = 5000L

class PlayerModel(private val context: Context, request: PlaybackRequest, private val store: AppStore) {
    val post = request.post
    val offline = request.offline
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var exo: ExoEngine? = null
    private var vlc: VlcEngine? = null
    var kind by mutableStateOf(EngineKind.EXO)
        private set
    val engine: MediaEngine
        get() = if (kind == EngineKind.EXO) exo ?: ExoEngine(context).also { exo = it } else vlc ?: VlcEngine(context).also { vlc = it }
    var episodes by mutableStateOf(request.catalogue.episodes)
        private set
    var index by mutableIntStateOf(request.index)
        private set
    var sources by mutableStateOf(emptyList<MediaSource>())
        private set
    var selected by mutableStateOf<MediaSource?>(null)
        private set
    var elapsed by mutableDoubleStateOf(0.0)
        private set
    var duration by mutableDoubleStateOf(0.0)
        private set
    var actualHeight by mutableIntStateOf(0)
        private set
    /** The second up to which the film is downloaded. */
    var buffered by mutableDoubleStateOf(0.0)
    var ready by mutableStateOf<Ready?>(null)
        private set
    /** Set while the film waits until this many seconds are ready. */
    var goal by mutableStateOf<Double?>(null)
        private set
    private var goalEnds = 0L
    private var goalLast = 0L
    private var goalNext = 20.0
    private var calm = 0L
        private set
    var actualWidth = 0
        private set
    var loading by mutableStateOf(true)
        private set
    var waiting by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var subtitleText by mutableStateOf("")
        private set
    var subtitleError by mutableStateOf<String?>(null)
        private set
    var importedSubtitleName by mutableStateOf<String?>(null)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var subtitle by mutableStateOf(Prefs.subtitleLanguage)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    var audioTracks by mutableStateOf(emptyList<MediaTrack>())
        private set
    var embeddedTracks by mutableStateOf(emptyList<MediaTrack>())
        private set
    var activeAudio by mutableStateOf("")
        private set
    var partial by mutableStateOf(request.catalogue.partial)
        private set
    private var track = SubtitleTrack()
    private var importedTrack: SubtitleTrack? = null
    private val skippedSegments = mutableSetOf<Double>()
    private var loadTask: Job? = null
    private var subtitleTask: Job? = null
    private var ticker: Job? = null
    private var checkTask: Job? = null
    private var choicesTask: Job? = null
    private var lastReport = 0L
    private var generation = 0
    private var ended = false
    private val initialPosition = request.position
    private var pendingPosition = 0.0
    private var wantPlaying = true
    private var closed = false
    private val attempted = mutableSetOf<String>()
    private var automaticSource = true
    private var wanted = request.source
    private var fetched = request.catalogue.fetched
    private var autoRefreshed = false
    /** Direct files whose embedded episode was already checked, by source. */
    private val verified = mutableMapOf<String, MediaSource>()
    private val brokenDownloads = mutableSetOf<String>()
    private var opened = 0L
    private var resumeAfterInterruption = false
    private var suspended = false
    private var ticks = 0
    private var movedAt = 0L
    private val hdr = Device.hdr(context)
    private val guard = AudioGuard(context, onPause = { later -> resumeAfterInterruption = later && wantPlaying; setPlaying(false) },
        onResume = { if (resumeAfterInterruption) { resumeAfterInterruption = false; setPlaying(true) } })
    private fun now() = System.currentTimeMillis()

    val episode get() = episodes[index]
    val playingDownload get() = selected?.local == true
    /** The copy saved on this device, which is always played before any stream. */
    private val savedSource get() = if (episode.id in brokenDownloads) null
        else Downloads.saved(store.scope, post, episode, only = episodes.size == 1)?.localSource
    val highest get() = best(sources)
    /** What a title starts with: the highest, unless Settings says otherwise. */
    private val starting get() = best(MediaSource.ordered(sources, Prefs.startQuality))
    private fun best(sources: List<MediaSource>): MediaSource? {
        val best = MediaSource.preferred(sources, AudioMix.entries.firstOrNull { it.key == Prefs.audioMix }) ?: return null
        return sources.firstOrNull { it.id == selected?.id && it.supported && it.sameRendition(best) } ?: best
    }
    val availableSubtitles get() = episode.subtitles(selected)
    val availableMixes: List<MediaSource>
        get() = selected?.let { current -> sources.filter { it.supported && it.mix != null && it.sameRendition(current) }.distinctBy { it.mix } }.orEmpty()
    private val baseOffsetKey get() = "subtitle-offset:${post.id}:${episode.id}"
    private val offsetKey get() = selected?.takeIf { it.direct }?.let { baseOffsetKey + ":file:" + it.downloadID.ifEmpty { it.name } } ?: baseOffsetKey
    /** From `SkipTimes`, when 30nama has none for this episode. */
    private var skipTimes: SkipTimes? = null

    /** The end credits run and there is a next episode: its button shows by itself. `since` is set while it fills up. */
    data class UpNext(val since: Long?)
    var upNext by mutableStateOf<UpNext?>(null)
        private set
    /** A list is open or the time bar is held: nothing starts by itself then. */
    var busy = false
    private var creditsKept = false
    /** 30nama's own time, else the one from outside when it fits this file, else the last seconds. True: a scene follows the credits. */
    private val creditsStart: Pair<Double, Boolean>?
        get() {
            if (episode.credits > 0) return episode.credits to false
            skipTimes?.credits?.let { if (it.start > duration * 0.6 && it.start < duration - 6) return it.start to (it.more || it.end > 0 && duration - it.end > 30) }
            return if (duration > 120) duration - NEXT_WAIT / 1000.0 - 1 to false else null
        }
    private fun countNext() {
        val credits = creditsStart
        if (index + 1 >= episodes.size || credits == null || elapsed < credits.first) {
            upNext = null
            if (credits != null && elapsed < credits.first - 3) creditsKept = false
            return
        }
        if (creditsKept) return
        val counts = !credits.second && !busy && wantPlaying && !waiting && Prefs.autoplay
        if (upNext == null || (upNext?.since != null) != counts) upNext = UpNext(if (counts) now() else null)
        upNext?.since?.let { if (now() - it >= NEXT_WAIT) start(index + 1) }
    }
    fun watchCredits() { creditsKept = true; upNext = null }
    fun restart() { if (!loading) { seek(0.0); setPlaying(true) } }
    val skip: Pair<String, Double>?
        get() {
            // What 30nama says about its own file comes first.
            val intro = if (episode.introEnd > 0) episode.introStart to episode.introEnd else skipTimes?.intro
            val recap = if (episode.recapEnd > 0) episode.recapStart to episode.recapEnd else skipTimes?.recap
            fun inside(part: Pair<Double, Double>?) = part != null && elapsed >= part.first && elapsed < part.second - 1
            return when {
                inside(intro) -> store.tr("Skip Intro", "رد کردن مقدمه") to intro!!.second
                inside(recap) -> store.tr("Skip Recap", "رد کردن خلاصه") to recap!!.second
                else -> null
            }
        }

    fun begin() {
        if (ticker != null || closed) return
        start(index, initialPosition, refresh = false)
        ticker = scope.launch { while (true) { delay(250); tick() } }
    }
    fun setPlaying(value: Boolean) {
        if (closed || wantPlaying == value) return
        wantPlaying = value
        paused = !value
        movedAt = now()
        goal = null // pausing, and playing again, ends the wait
        if (loading || problem != null) return
        if (value) { guard.take(); engine.play(speed) } else { engine.pause(); report(final = true) }
    }
    /** VLC loses its picture in the background, so it opens the source again on return. */
    fun enteredBackground() {
        report(final = true)
        setPlaying(false)
        if (kind == EngineKind.VLC && !loading && problem == null) {
            pendingPosition = engine.time
            loading = true
            suspended = true
            engine.stop()
        }
    }
    fun enteredForeground() {
        val source = selected
        if (!suspended || closed || source == null) return
        suspended = false
        reopen(source, pendingPosition, kind)
    }

    /** Without a position, another episode goes on where it was left, and the same one starts again. One left near its end starts again too: its credits would jump on to the next. */
    fun start(next: Int, wantedPosition: Double? = null, refresh: Boolean = true) {
        if (next !in episodes.indices || closed) return
        // On to the next one during the credits: this one was seen.
        if (!loading) report(final = true, at = duration.takeIf { next == index + 1 && it > 0 && creditsStart?.let { c -> elapsed >= c.first } == true })
        val position = wantedPosition ?: if (next == index || (store.marks(post)(episodes[next])?.part ?: 0.0) > 0.9) 0.0 else store.place(post, episodes[next])
        listOf(loadTask, subtitleTask, checkTask, choicesTask).forEach { it?.cancel() }
        choicesTask = null
        val current = ++generation
        engine.stop()
        index = next
        selected = null
        sources = emptyList()
        attempted.clear()
        automaticSource = true
        autoRefreshed = false
        suspended = false
        problem = null
        loading = true
        elapsed = position
        buffered = 0.0
        ready = null
        goalNext = 20.0
        pendingPosition = position
        duration = 0.0
        ended = false
        upNext = null
        creditsKept = false
        movedAt = now()
        wantPlaying = true
        paused = false
        track = SubtitleTrack()
        subtitleText = ""
        importedTrack = null
        importedSubtitleName = null
        skippedSegments.clear()
        skipTimes = null
        if (episode.introEnd <= 0 || episode.credits <= 0) episodes.let { all ->
            scope.launch { SkipTimes.find(post, all, next)?.let { if (generation == current) skipTimes = it } }
        }
        if (subtitle == "imported") subtitle = Prefs.subtitleLanguage
        offset = Prefs.offset(baseOffsetKey) ?: 0f
        val wanted = wanted
        this.wanted = null
        loadTask = scope.launch {
            if (wanted == null) savedSource?.let { saved ->
                sources = listOf(saved)
                open(saved, position, current)
                return@launch
            }
            if (refresh && !offline && (partial || now() - fetched >= 300_000)) {
                val requested = episode
                val fresh = attempt { store.playback(post) }
                val match = fresh?.episodes?.indexOfFirst { it.sameEpisode(requested) } ?: -1
                if (generation == current && fresh != null && match >= 0) adopt(fresh, match)
            }
            if (generation != current || closed) return@launch
            val choices = Manifests.inspect(episode.sources, hdr)
            if (generation != current) return@launch
            sources = choices
            val chosen = wanted?.let { choices.firstOrNull { source -> source.supported && source.id == it.id } ?: choices.firstOrNull { source -> source.supported && source.sameKind(it) } }
            automaticSource = chosen == null
            val best = chosen ?: starting
            if (best == null) {
                problem = store.tr("30nama returned no compatible playback sources for this episode.", "منبع سازگار برای پخش این قسمت موجود نیست.")
                loading = false
            } else open(best, position, current)
        }
    }
    private fun adopt(fresh: PlaybackCatalogue, at: Int) {
        episodes = fresh.named(episodes).episodes
        index = at
        partial = fresh.partial
        fetched = fresh.fetched
    }
    /** A downloaded title plays without contacting 30nama. Its stream choices load only when Quality is opened. */
    fun loadStreamChoices() {
        val saved = selected
        if (closed || offline || !playingDownload || choicesTask != null || saved == null) return
        val id = episode.id
        choicesTask = scope.launch {
            val choices = Manifests.inspect(episode.sources.filter { !it.local }, hdr)
            if (!closed && episode.id == id) sources = listOf(saved) + choices
        }
    }
    private fun key(source: MediaSource, kind: EngineKind) = source.id + "|" + kind.name
    private fun preferred(source: MediaSource) = source.engine(Prefs.engine)

    private suspend fun open(source: MediaSource, position: Double, current: Int, forced: EngineKind? = null) {
        if (closed || generation != current) return
        val kind = forced ?: preferred(source)
        attempted += key(source, kind)
        val priorAudio = audioTracks.firstOrNull { it.id == activeAudio }?.name
        val priorSubtitle = embeddedTracks.firstOrNull { "embedded:" + it.id == subtitle }?.name
        checkTask?.cancel()
        if (kind != this.kind) { engine.stop(); this.kind = kind }
        guard.take()
        val engine = engine
        selected = source
        offset = Prefs.offset(offsetKey) ?: Prefs.offset(baseOffsetKey) ?: 0f
        loading = true
        waiting = false
        goal = null
        pendingPosition = position
        problem = null
        try {
            // Check the file's embedded episode while it opens, so the check never delays playback.
            if (source.id !in verified && source.direct && !source.local) {
                val item = episode
                val all = episodes
                checkTask = scope.launch { checked(source, EpisodeFiles.resolve(source, item, all), position, current) }
            }
            engine.load((verified[source.id] ?: source).request, position)
            if (generation != current || closed) return
            audioTracks = engine.audio
            embeddedTracks = engine.subtitles
            audioTracks.firstOrNull { it.name == priorAudio }?.let { engine.selectAudio(it.id) }
            activeAudio = engine.selectedAudio
            embeddedTracks.firstOrNull { it.name == priorSubtitle }?.let { subtitle = "embedded:" + it.id }
            loading = false
            opened = now()
            calm = now() + 4000
            lastReport = now()
            if (wantPlaying) engine.play(speed) else engine.pause()
            paused = !wantPlaying
            chooseSubtitle(subtitle)
        } catch (error: CancellationException) { throw error } catch (error: Exception) {
            if (generation != current || closed) return
            val silent = error is UnplayableTracks && error.audio
            val stereo = if (silent && source.mix != AudioMix.STEREO) sources.firstOrNull {
                it.supported && it.sameRendition(source) && it.mix == AudioMix.STEREO && key(it, preferred(it)) !in attempted
            } else null
            if (stereo != null) open(stereo, position, current)
            else recover(source, position, current, if (silent) store.tr("This source has no playable audio.", "صدای این منبع قابل پخش نیست.")
                else store.tr("The selected source could not play.", "پخش این منبع ممکن نیست."))
        }
    }
    private fun checked(source: MediaSource, result: MediaSource?, position: Double, current: Int) {
        if (generation != current || closed || selected?.id != source.id) return
        if (result?.url == source.url) { verified[source.id] = result; return }
        // 30nama linked a different episode under this name.
        loadTask?.cancel()
        val next = ++generation
        engine.stop()
        loading = true
        waiting = false
        if (result != null) {
            verified[source.id] = result
            loadTask = scope.launch { open(source, position, next) }
        } else {
            EngineKind.entries.forEach { attempted += key(source, it) }
            pendingPosition = position
            loadTask = scope.launch { recover(source, position, next, store.tr("This source contains a different episode.", "این منبع قسمت دیگری است.")) }
        }
    }
    private suspend fun recover(source: MediaSource, position: Double, current: Int, message: String) {
        if (generation != current || closed) return
        val other = if (kind == EngineKind.EXO) EngineKind.VLC else EngineKind.EXO
        if (key(source, other) !in attempted) return open(source, position, current, other)
        if (source.local && !offline) {
            // The saved copy is unreadable, so fall back to streaming this episode.
            brokenDownloads += episode.id
            return start(index, position)
        }
        // Try others of the same or a higher resolution. A slow connection must never quietly reduce quality.
        if (automaticSource && attempted.size < 6) MediaSource.ordered(sources, Prefs.startQuality).firstOrNull { it.supported && it.height >= source.height && key(it, preferred(it)) !in attempted }?.let {
            return open(it, position, current)
        }
        // Stream links expire. Ask for new ones once before showing an error.
        if (!offline && !autoRefreshed && now() - fetched > 60_000) {
            autoRefreshed = true
            pendingPosition = position
            loading = true
            return retry()
        }
        loading = false
        waiting = false
        problem = message + " " + store.tr("Retry or select a different quality.", "دوباره تلاش کنید یا کیفیت دیگری انتخاب کنید.")
    }
    private fun reopen(source: MediaSource, position: Double, forced: EngineKind? = null) {
        loadTask?.cancel()
        val current = ++generation
        attempted.clear()
        loadTask = scope.launch { open(source, position, current, forced) }
    }
    fun select(source: MediaSource) {
        if (closed || !source.supported || source.id == selected?.id && problem == null) return
        val position = if (loading || problem != null) pendingPosition else engine.time
        if (!loading && problem == null) report(final = true)
        automaticSource = false
        reopen(source, position)
    }
    fun switchEngine(wanted: EngineKind) {
        val source = selected ?: return
        if (wanted == kind) return
        automaticSource = false
        reopen(source, if (problem == null && !loading) engine.time else pendingPosition, wanted)
    }
    fun retry() {
        if (closed) return
        val previous = selected
        val position = if (problem == null && !loading) elapsed else pendingPosition
        val old = episode
        loadTask?.cancel()
        attempted.clear()
        val current = ++generation
        loading = true
        waiting = false
        problem = null
        if (offline || previous?.local == true) {
            val source = previous ?: starting
            if (source != null) loadTask = scope.launch { open(source, position, current) }
            else { loading = false; problem = store.tr("The downloaded file is unavailable.", "فایل دانلود شده در دسترس نیست.") }
            return
        }
        loadTask = scope.launch {
            try {
                val fresh = store.playback(post)
                if (generation != current || closed) return@launch
                val at = fresh.episodes.indexOfFirst { it.sameEpisode(old) }
                if (at < 0) {
                    loading = false
                    problem = store.tr("30nama no longer returned this episode. Choose an episode again.", "این قسمت دیگر در پاسخ موجود نیست. قسمت دیگری انتخاب کنید.")
                    return@launch
                }
                adopt(fresh, at)
                verified.clear()
                val inspected = Manifests.inspect(episode.sources, hdr)
                if (generation != current || closed) return@launch
                sources = inspected
                val match = if (automaticSource || previous == null) null else inspected.firstOrNull { it.supported && it.sameKind(previous) }
                val source = match ?: starting
                if (source == null) {
                    loading = false
                    problem = store.tr("30nama returned sources that neither player can open.", "منابع موجود با پخش‌کننده‌ها سازگار نیستند.")
                } else open(source, position, current)
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                if (generation != current || closed) return@launch
                problem = (error as? ProviderError)?.message ?: store.tr("Could not contact 30nama to refresh these sources.", "دسترسی به ۳۰نما برای به‌روزرسانی منابع ممکن نیست.")
                loading = false
            }
        }
    }
    fun selectAudio(id: String) {
        engine.selectAudio(id)
        activeAudio = id
    }

    // Subtitles

    fun chooseSubtitle(id: String) {
        subtitleTask?.cancel()
        subtitle = id
        track = SubtitleTrack()
        subtitleText = ""
        subtitleError = null
        if (id.startsWith("embedded:")) return engine.selectSubtitle(id.removePrefix("embedded:"))
        engine.selectSubtitle("")
        if (id == "imported") { track = importedTrack ?: SubtitleTrack(); return }
        if (id in setOf("off", "fa", "en")) Prefs.subtitleLanguage = id
        val url = availableSubtitles[id] ?: return
        subtitleTask = scope.launch {
            val cues = attempt {
                val data = if (url.startsWith("file:")) withContext(Dispatchers.IO) { File(Uri.parse(url).path!!).readBytes() } else Manifests.bytes(url, 4_194_304)
                withContext(Dispatchers.Default) { SubtitleCue.text(data)?.let(SubtitleCue::parse) }
            }
            if (cues == null) subtitleError = store.tr("Subtitle unavailable", "زیرنویس در دسترس نیست")
            else {
                track = SubtitleTrack(cues)
                if (track.isEmpty) subtitleError = store.tr("No subtitle cues found", "زیرنویس خالی است")
            }
        }
    }
    fun importSubtitle(uri: Uri) {
        scope.launch {
            val parsed = attempt {
                withContext(Dispatchers.IO) {
                    val data = context.contentResolver.openInputStream(uri)?.use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        while (buffer.size() <= 4_194_304) { val count = input.read(chunk); if (count < 0) break; buffer.write(chunk, 0, count) }
                        buffer.toByteArray()
                    }
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                    if (data == null || data.size > 4_194_304) null else SubtitleCue.text(data)?.let { SubtitleTrack(SubtitleCue.parse(it)) to (name ?: "Subtitle") }
                }
            }
            if (parsed == null || parsed.first.isEmpty) subtitleError = store.tr("Could not read this subtitle file.", "خواندن فایل زیرنویس ممکن نیست.")
            else {
                importedTrack = parsed.first
                importedSubtitleName = parsed.second
                chooseSubtitle("imported")
            }
        }
    }
    fun changeOffset(value: Float) {
        offset = value
        Prefs.setOffset(offsetKey, value)
    }

    // Controls

    fun toggle() {
        if (loading) return
        if (ended) start(index) else setPlaying(!wantPlaying)
    }
    fun changeSpeed(value: Float) {
        speed = value
        if (wantPlaying && !loading && problem == null) engine.play(value)
    }
    fun seek(to: Double) {
        if (loading || problem != null) return
        val value = max(0.0, if (duration > 0) to.coerceAtMost(duration) else to)
        if (ended) return start(index, value)
        elapsed = value
        movedAt = now()
        if (goal != null) release()
        calm = now() + 4000
        goalNext = 20.0
        engine.seek(value)
        report(final = true, at = value)
    }
    /** The download is slower than the film. One longer wait is better than a stop every few seconds, and each further one is longer. Same as on iPhone. */
    private fun hold(film: Ready) {
        if (now() < calm || film.bytes > max(8_388_608.0, film.need * 2) || elapsed + film.seconds >= duration - 1) return
        if (now() - goalLast > 300_000) goalNext = 20.0
        goal = minOf(goalNext, film.limit * 0.8 / film.need, duration - elapsed) // not more than fits, and not beyond the end
        goalNext = (goalNext + 20).coerceAtMost(60.0)
        goalEnds = now() + 90_000
        engine.pause()
    }
    private fun release() {
        goal = null
        goalLast = now()
        calm = now() + 8000
        if (wantPlaying) engine.play(speed)
    }
    private fun tick() {
        if (closed || loading || problem != null) return
        val engine = engine
        val current = selected
        if (!ended && atEnd()) {
            ended = true
            report(final = true, at = duration.takeIf { it > 0 })
            if (Prefs.autoplay && index + 1 < episodes.size) start(index + 1)
            else { paused = true; wantPlaying = false; engine.pause() }
            return
        }
        if (ended) return
        if (engine.failure) {
            pendingPosition = elapsed
            loading = true
            if (current == null) return
            if (now() - opened > 10_000) reopen(current, pendingPosition, kind) // It was playing, so the connection dropped.
            else { val at = generation; loadTask = scope.launch { recover(current, pendingPosition, at, store.tr("Playback stopped.", "پخش متوقف شد.")) } }
            return
        }
        // Publish only real changes, so the page is not redrawn four times a second.
        val time = engine.time
        if (abs(elapsed - time) >= 0.05) { elapsed = time; movedAt = now() }
        duration = engine.duration
        actualHeight = engine.height
        actualWidth = engine.width
        val stalled = !paused && goal == null && engine.buffering
        waiting = stalled || goal != null
        if (++ticks % 4 == 0) {
            engine.buffered.let { if (abs(it - buffered) >= 1) buffered = it }
            val film = engine.film
            ready = film
            val goal = goal
            if (goal != null) { if (film == null || film.seconds >= goal || elapsed + film.seconds >= duration - 1 || now() > goalEnds) release() }
            else if (stalled && film != null) hold(film)
        }
        if (ticks % 8 == 0) {
            if (audioTracks != engine.audio) audioTracks = engine.audio
            activeAudio = engine.selectedAudio
            if (embeddedTracks != engine.subtitles) embeddedTracks = engine.subtitles
        }
        subtitleText = track.textAt(elapsed - offset)
        if (Prefs.autoSkip && engine.playing) skip?.let { if (skippedSegments.add(it.second)) seek(it.second) }
        if (now() - lastReport >= 10_000 && !paused) report(final = false)
        countNext()
    }
    /** The end, also when the file or stream stops a few seconds before the length it gave, or breaks off there. */
    private fun atEnd(): Boolean = engine.ended || duration > 0 && elapsed >= duration - 5 &&
        (elapsed >= duration - 0.5 || engine.failure || wantPlaying && goal == null && now() - movedAt > 2500)
    fun report(final: Boolean, at: Double? = null) {
        if (loading || problem != null || engine.duration <= 0) return
        lastReport = now()
        // A series counts as watched after its last episode; a download or a partial list cannot tell which one that is.
        val last = !post.isSeries || !offline && !partial && index == episodes.size - 1
        store.report(post, episode, at ?: engine.time, engine.duration, final, offline, last)
    }
    fun close() {
        if (closed) return
        report(final = true)
        // Left during the credits of the last episode: the series is done.
        if (post.isSeries && !loading && !offline && !partial && index == episodes.lastIndex && engine.duration > 0 && engine.time / engine.duration >= 0.9 && !store.isWatched(post.id)) store.setWatched(post, true)
        closed = true
        generation++
        scope.cancel()
        guard.leave()
        exo?.release()
        vlc?.release()
    }
}
