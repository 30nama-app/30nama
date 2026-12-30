package app.nama30.media

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.max

/** The main player: uses the device's own video chip. */
@OptIn(UnstableApi::class)
class ExoEngine(private val context: Context) : MediaEngine {
    /** Loads up to five minutes of a stream, but one at most right after a jump. A direct file waits in [ReadAhead] instead. */
    private class Ahead(private val long: () -> Boolean) : DefaultLoadControl(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
        60_000, 60_000, 300_000, 300_000, 1_500, 1_500, 3_000, 3_000, MOST, false, false, 0, false) {
        override fun shouldContinueLoading(parameters: LoadControl.Parameters) =
            super.shouldContinueLoading(parameters) && (parameters.bufferedDurationUs < 60_000_000 || long())
    }
    private companion object {
        /** Bytes, out of the app's own small memory limit. */
        val MOST = (Runtime.getRuntime().maxMemory() / 3).coerceIn(48L shl 20, 200L shl 20).toInt()
    }
    override val kind = EngineKind.EXO
    private var ahead: ReadAhead? = null
    @Volatile private var jumped = 0L
    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context,
            DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000))))
        .setLoadControl(Ahead { ahead == null && SystemClock.elapsedRealtime() - jumped > 20_000 })
        .build()
    override val view = PlayerView(context).apply {
        useController = false
        setShutterBackgroundColor(android.graphics.Color.BLACK)
        player = this@ExoEngine.player
        isFocusable = false
        isClickable = false
        descendantFocusability = PlayerView.FOCUS_BLOCK_DESCENDANTS
    }
    private var ready: CompletableDeferred<Unit>? = null
    private var error: PlaybackException? = null
    private var size = VideoSize.UNKNOWN
    private var loaded = false
    private var generation = 0

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY || state == Player.STATE_ENDED) ready?.complete(Unit)
            }
            override fun onPlayerError(problem: PlaybackException) {
                error = problem
                ready?.completeExceptionally(MediaFailure(problem.errorCodeName))
            }
            override fun onVideoSizeChanged(value: VideoSize) { size = value }
        })
    }

    override val time: Double
        get() = (if (loaded) player.currentPosition.coerceAtLeast(0) / 1000.0 else 0.0).also { ahead?.update(it, duration) }
    override val duration get() = if (!loaded || player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0
    override val film get() = if (loaded) ahead?.ready(duration) else null
    override val buffered get() = if (loaded) max(player.bufferedPosition / 1000.0, film?.let { time + it.seconds } ?: 0.0) else 0.0
    override val buffering get() = player.playbackState == Player.STATE_BUFFERING
    override val playing get() = player.isPlaying
    override val failure get() = error != null
    override val ended get() = loaded && player.playbackState == Player.STATE_ENDED
    override val width get() = size.width
    override val height get() = size.height

    private fun groups(type: Int): List<Tracks.Group> = player.currentTracks.groups.filter { it.type == type }
    private fun tracks(type: Int): List<Pair<MediaTrack, TrackSelectionOverride>> = groups(type).flatMapIndexed { group, tracks ->
        (0 until tracks.length).filter { tracks.isTrackSupported(it) }.map { index ->
            val format = tracks.getTrackFormat(index)
            MediaTrack("$group:$index", name(format, group), format.language.orEmpty(), format.codecs ?: format.sampleMimeType.orEmpty()) to
                TrackSelectionOverride(tracks.mediaTrackGroup, index)
        }
    }
    private fun name(format: Format, index: Int): String {
        val language = format.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }
        val channels = when (format.channelCount) { 1 -> "Mono"; 2 -> "2.0"; 6 -> "5.1"; 8 -> "7.1"; else -> null }
        return listOfNotNull(language ?: format.label ?: "Track ${index + 1}", format.label?.takeIf { language != null && it != language }, channels)
            .joinToString(" · ")
    }
    override val audio get() = tracks(C.TRACK_TYPE_AUDIO).map { it.first }
    override val subtitles get() = tracks(C.TRACK_TYPE_TEXT).map { it.first }
    override val selectedAudio: String
        get() {
            groups(C.TRACK_TYPE_AUDIO).forEachIndexed { group, tracks ->
                for (index in 0 until tracks.length) if (tracks.isTrackSelected(index)) return "$group:$index"
            }
            return ""
        }

    override suspend fun load(request: MediaRequest, position: Double) {
        if (ahead?.broken == true) ReadAhead.misses++
        stop()
        val current = ++generation
        if (!request.hls && !request.local) {
            val film = ReadAhead.open(context, request.url)
            if (current != generation) { film?.stop(); throw MediaFailure("Replaced") }
            if (film != null) {
                ahead = film
                try { return open(request, position, 30_000) } catch (problem: Exception) {
                    if (current != generation || problem is CancellationException || problem is UnplayableTracks) throw problem
                    ReadAhead.misses++
                    stop()
                    generation = current
                }
            }
        }
        open(request, position, 45_000)
    }
    private suspend fun open(request: MediaRequest, position: Double, limit: Long) {
        val waiting = CompletableDeferred<Unit>()
        ready = waiting
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            // The best quality, also on a slow connection; it is lowered only by choice, or by the player when Settings says Auto.
            .setForceHighestSupportedBitrate(!request.free)
            .setMaxVideoBitrate(if (request.ceiling > 0) request.ceiling else Int.MAX_VALUE).build()
        player.setSeekParameters(SeekParameters.EXACT)
        val item = MediaItem.Builder().setUri(request.url)
        if (request.hls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        val start = (position * 1000).toLong().coerceAtLeast(0)
        jumped = SystemClock.elapsedRealtime()
        val film = ahead
        if (film == null) player.setMediaItem(item.build(), start)
        else player.setMediaSource(DefaultMediaSourceFactory { AheadSource(film) }.createMediaSource(item.build()), start)
        player.playWhenReady = false
        loaded = true
        player.prepare()
        withTimeoutOrNull(limit) { waiting.await() } ?: throw MediaFailure("Timed out")
        fun missing(type: Int) = groups(type).let { all -> all.isNotEmpty() && all.none { it.isSupported } }
        if (missing(C.TRACK_TYPE_VIDEO)) throw UnplayableTracks(audio = false)
        if (missing(C.TRACK_TYPE_AUDIO)) throw UnplayableTracks(audio = true)
    }
    override fun play(speed: Float) {
        if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
        player.play()
    }
    override fun pause() = player.pause()
    override fun seek(seconds: Double) {
        val end = duration
        jumped = SystemClock.elapsedRealtime()
        player.seekTo(((if (end > 0) seconds.coerceAtMost(end) else seconds).coerceAtLeast(0.0) * 1000).toLong())
    }
    override fun selectAudio(id: String) {
        val choice = tracks(C.TRACK_TYPE_AUDIO).firstOrNull { it.first.id == id }?.second ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(choice).build()
    }
    override fun selectSubtitle(id: String) {
        val choice = tracks(C.TRACK_TYPE_TEXT).firstOrNull { it.first.id == id }?.second
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, choice == null).apply { choice?.let { setOverrideForType(it) } }.build()
    }
    override fun stop() {
        generation++
        ready?.cancel()
        ready = null
        error = null
        loaded = false
        size = VideoSize.UNKNOWN
        player.stop()
        player.clearMediaItems()
        ahead?.stop()
        ahead = null
    }
    override fun release() {
        stop()
        view.player = null
        // Lets the page close first; releasing a decoder can take a moment.
        Handler(Looper.getMainLooper()).post { player.release() }
    }
}
