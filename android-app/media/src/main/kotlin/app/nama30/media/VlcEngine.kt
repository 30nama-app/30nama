package app.nama30.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.View
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

/** The second player, for files whose picture or sound the device itself cannot decode. */
class VlcEngine(private val context: Context) : MediaEngine {
    companion object {
        private var shared: LibVLC? = null
        /** One copy of VLC serves the whole app; starting it takes a while. */
        fun library(context: Context): LibVLC = shared ?: LibVLC(context.applicationContext,
            arrayListOf("--quiet", "--no-video-title-show", "--no-metadata-network-access", "--audio-time-stretch")).also { shared = it }
        /** Stopping can wait for the network, so it never runs on the main thread. */
        private val cleaner = Executors.newSingleThreadExecutor()
    }
    override val kind = EngineKind.VLC
    private val library = library(context)
    private val layout = VLCVideoLayout(context).apply { isFocusable = false; setBackgroundColor(android.graphics.Color.BLACK) }
    override val view: View get() = layout
    private var player: MediaPlayer? = null
    private var ahead: ReadAhead? = null
    private var generation = 0
    private var lastDuration = 0.0
    private var lastPosition = 0.0
    private var lastRaw = 0L
    private var lastAdvance = 0L
    private var seekTarget: Double? = null
    private var seekDeadline = 0L
    private var started = false
    private var shouldPlay = false
    private var stopped = false
    private var broken = false
    private var pictures = 0
    private var progress = 0f
    private fun now() = SystemClock.elapsedRealtime()

    /** Reads VLC's clock once and keeps the last useful position across seeks and stops. */
    private fun sample() {
        val raw = player?.time ?: return
        if (raw != lastRaw) { lastRaw = raw; lastAdvance = now() }
        val seconds = raw / 1000.0
        seekTarget?.let { if (abs(seconds - it) < 4 || now() > seekDeadline) seekTarget = null }
        if (seekTarget == null && raw > 0) lastPosition = seconds
    }
    override val time: Double
        get() {
            sample()
            return (seekTarget ?: if (ended && lastDuration > 0) lastDuration else lastPosition).also { if (started) ahead?.update(it, duration) }
        }
    override val duration: Double
        get() {
            val length = player?.length ?: 0
            if (length > 0) lastDuration = length / 1000.0
            return lastDuration
        }
    override val film get() = if (started) ahead?.ready(duration) else null
    override val buffered get() = lastPosition + (film?.seconds ?: 0.0)
    /** VLC can keep reporting its "buffering" state while the picture is moving, so this means that its clock stopped. */
    override val buffering: Boolean
        get() {
            sample()
            return shouldPlay && !finished && now() - lastAdvance > 1000
        }
    override val playing get() = player?.isPlaying == true
    private val finished get() = started && stopped
    /** VLC also reports a dropped connection as the end of the file. */
    private val reachedEnd get() = lastDuration <= 0 || lastPosition >= lastDuration - max(20.0, lastDuration * 0.02)
    override val failure get() = broken || (finished && !reachedEnd)
    override val ended get() = finished && !broken && reachedEnd
    override val width get() = if (pictures > 0) player?.currentVideoTrack?.width ?: 0 else 0
    override val height get() = if (pictures > 0) player?.currentVideoTrack?.height ?: 0 else 0
    private fun tracks(list: Array<MediaPlayer.TrackDescription>?) = list.orEmpty().filter { it.id >= 0 }.map { MediaTrack(it.id.toString(), it.name ?: "Track ${it.id}") }
    override val audio get() = tracks(player?.audioTracks)
    override val subtitles get() = tracks(player?.spuTracks)
    override val selectedAudio get() = player?.audioTrack?.toString().orEmpty()

    override suspend fun load(request: MediaRequest, position: Double) {
        if (ahead?.broken == true) ReadAhead.misses++
        stop()
        val current = ++generation
        if (!request.hls && !request.local) {
            val film = ReadAhead.open(context, request.url)
            val address = film?.serve()
            if (current != generation) { film?.stop(); throw MediaFailure("Replaced") }
            if (address == null) film?.stop() else {
                ahead = film
                try { return open(request, address, position, 30_000, current) } catch (problem: Exception) {
                    if (current != generation || problem is CancellationException) throw problem
                    ReadAhead.misses++
                    stop()
                    generation = current
                }
            }
        }
        open(request, request.url, position, 45_000, current)
    }
    private suspend fun open(request: MediaRequest, address: String, position: Double, limit: Long, current: Int) {
        started = false
        stopped = false
        broken = false
        pictures = 0
        shouldPlay = true
        lastDuration = 0.0
        lastRaw = 0
        lastPosition = max(0.0, position)
        lastAdvance = now()
        seekTarget = null
        // The surface must be on the screen before VLC can draw.
        for (turn in 0 until 60) { if (layout.isAttachedToWindow && layout.width > 0) break; delay(50) }
        if (current != generation) throw MediaFailure("Replaced")
        val media = Media(library, Uri.parse(address))
        media.setHWDecoderEnabled(true, false)
        if (request.local) media.addOption(":file-caching=300") else {
            media.addOption(":network-caching=3000")
            media.addOption(":http-reconnect")
        }
        // Open at the resume point instead of buffering the beginning and seeking afterwards.
        if (position > 1) media.addOption(":start-time=" + position.toInt())
        if (request.hls && request.adaptive) {
            if (!request.free) media.addOption(":adaptive-logic=highest")
            if (request.ceiling > 0 && request.height > 0) media.addOption(":adaptive-maxheight=" + request.height)
        }
        val player = MediaPlayer(library)
        this.player = player
        player.setEventListener { event ->
            if (this.player === player) when (event.type) {
                MediaPlayer.Event.EndReached, MediaPlayer.Event.Stopped -> stopped = true
                MediaPlayer.Event.EncounteredError -> broken = true
                MediaPlayer.Event.Vout -> pictures = event.voutCount
                MediaPlayer.Event.Buffering -> progress = event.buffering
            }
        }
        player.attachViews(layout, null, true, false)
        player.media = media
        media.release()
        player.play()
        val deadline = now() + limit
        while (now() < deadline) {
            delay(100)
            if (current != generation) throw MediaFailure("Replaced")
            if (broken || stopped) throw MediaFailure("VLC could not open this source")
            if (player.isPlaying && (pictures > 0 || player.videoTracksCount > 1)) {
                started = true
                lastAdvance = now()
                if (position > 1 && player.time > 0 && player.time / 1000.0 < position - 15) seek(position)
                player.spuTrack = -1
                return
            }
        }
        throw MediaFailure("Timed out")
    }
    override fun play(speed: Float) {
        shouldPlay = true
        lastAdvance = now()
        val player = player ?: return
        // Reapplying an unchanged rate can disturb VLC's audio clock.
        if (abs(player.rate - speed) > 0.01f) player.rate = speed
        if (!player.isPlaying) player.play()
    }
    override fun pause() {
        shouldPlay = false
        player?.let { if (it.isPlaying) it.pause() }
    }
    override fun seek(seconds: Double) {
        val player = player ?: return
        if (!player.isSeekable || !seconds.isFinite()) return
        val end = duration
        val target = max(0.0, if (end > 0) seconds.coerceAtMost(end) else seconds)
        player.time = (target * 1000).toLong()
        seekTarget = target
        seekDeadline = now() + 4000
        lastPosition = target
        lastAdvance = now()
    }
    override fun selectAudio(id: String) {
        // Selecting the current track again would restart its decoder and drop the sound.
        val track = id.toIntOrNull() ?: return
        player?.let { if (it.audioTrack != track) it.audioTrack = track }
    }
    override fun selectSubtitle(id: String) { player?.spuTrack = id.toIntOrNull() ?: -1 }
    override fun stop() {
        generation++
        started = false
        shouldPlay = false
        seekTarget = null
        ahead?.stop()
        ahead = null
        val old = player ?: return
        player = null
        old.setEventListener(null)
        old.detachViews()
        cleaner.execute { old.stop(); old.release() }
    }
    override fun release() = stop()
}
