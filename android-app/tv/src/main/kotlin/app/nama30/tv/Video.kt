package app.nama30.tv

import android.app.Activity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import app.nama30.media.AudioGuard
import app.nama30.media.EngineKind
import app.nama30.media.ExoEngine
import app.nama30.media.MediaEngine
import app.nama30.media.MediaFailure
import app.nama30.media.MediaRequest
import app.nama30.media.VlcEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Plays under the page, which shows the controls and the subtitles. Everything runs on the main thread. */
class Video(private val activity: Activity, private val stage: FrameLayout, private val scope: CoroutineScope,
    private val awake: (Boolean) -> Unit, private val tell: (String, JSONObject) -> Unit) {
    private class Session(val id: Int, val request: MediaRequest, val start: Double, val mode: String)

    private val engines = mutableMapOf<EngineKind, MediaEngine>()
    private var engine: MediaEngine? = null
    private var session: Session? = null
    private var job: Job? = null
    private var opening = 0.0
    private var loaded = false
    private var announced = false
    private var wanted = false
    private var speed = 1f
    private var tracks = ""
    /** Where VLC goes on after a visit to the home screen, which takes its picture away. */
    private var parked: Double? = null
    private var resumeLater = false
    private var hidden = false
    private val guard = AudioGuard(activity, { later ->
        if (wanted) { resumeLater = later; tell("hold", JSONObject().put("pause", true)) }
    }, { if (resumeLater) { resumeLater = false; tell("hold", JSONObject().put("pause", false)) } })

    fun open(message: JSONObject) {
        stop()
        val hls = message.getBoolean("hls")
        session = Session(message.getInt("id"), MediaRequest(message.getString("url"), hls, adaptive = hls,
            ceiling = if (hls) message.optInt("ceiling") else 0, height = message.optInt("height"), free = hls && message.optBoolean("free")), message.getDouble("start"), message.getString("mode"))
        speed = 1f
    }
    fun prepare(id: Int) {
        val session = session?.takeIf { it.id == id } ?: return
        run(session, when (session.mode) {
            "avplay" -> listOf(EngineKind.EXO)
            "vlc" -> listOf(EngineKind.VLC)
            else -> listOf(EngineKind.EXO, EngineKind.VLC)
        }, session.start)
    }

    private fun run(session: Session, kinds: List<EngineKind>, position: Double) {
        job?.cancel()
        job = scope.launch {
            var next = kinds
            var from = position
            try {
                while (true) {
                    val current = load(session, next, from)
                    if (announced) {
                        say("tracks", session, details(current))
                        if (wanted) current.play(speed) else current.pause()
                    } else {
                        announced = true
                        say("ready", session, details(current))
                    }
                    if (!watch(session, current)) return@launch
                    if (session.mode != "any" || current.kind == EngineKind.VLC) throw MediaFailure("Playback stopped")
                    say("switching", session)
                    from = current.time
                    next = listOf(EngineKind.VLC)
                }
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                loaded = false
                awake(false)
                say("failed", session, JSONObject().put("reason", error.message ?: "error"))
            }
        }
    }
    private suspend fun load(session: Session, kinds: List<EngineKind>, position: Double): MediaEngine {
        loaded = false
        opening = position
        for ((index, kind) in kinds.withIndex()) {
            val current = use(kind)
            try {
                current.load(session.request, position)
                loaded = true
                return current
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                // A slow server is as slow for the other player.
                if (index == kinds.lastIndex || error.message == "Timed out") throw error
                say("switching", session)
            }
        }
        throw MediaFailure("No player")
    }
    private fun use(kind: EngineKind): MediaEngine {
        engine?.let { if (it.kind == kind) return it else it.stop() }
        val next = engines.getOrPut(kind) { if (kind == EngineKind.EXO) ExoEngine(activity) else VlcEngine(activity) }
        stage.removeAllViews()
        stage.addView(next.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        engine = next
        return next
    }
    /** Reports the position until playback ends (false) or fails (true). */
    private suspend fun watch(session: Session, current: MediaEngine): Boolean {
        var turn = 0
        while (true) {
            delay(250)
            if (current.failure) return true
            val message = if (turn++ % 4 == 0) details(current, onlyNew = true) else JSONObject()
            say("time", session, message.put("time", current.time).put("buffered", current.buffered).put("wait", current.buffering))
            if (current.ended) {
                say("ended", session)
                return false
            }
        }
    }
    private fun details(current: MediaEngine, onlyNew: Boolean = false): JSONObject {
        val message = JSONObject().put("duration", current.duration)
        val list = JSONArray()
        current.audio.forEach { list.put(JSONObject().put("id", it.id).put("name", it.name)) }
        val text = list.toString() + current.selectedAudio
        if (!onlyNew || text != tracks) message.put("tracks", list).put("audio", current.selectedAudio)
        tracks = text
        return message
    }
    private fun say(type: String, session: Session, message: JSONObject = JSONObject()) = tell(type, message.put("id", session.id))

    fun play() {
        if (session == null) return
        resumeLater = false
        // It became ready while another app is on the screen.
        if (hidden) return tell("hold", JSONObject().put("pause", true))
        wanted = true
        guard.take()
        awake(true)
        if (loaded) engine?.play(speed)
    }
    fun pause() {
        wanted = false
        awake(false)
        if (loaded) engine?.pause()
    }
    fun seek(seconds: Double) {
        if (loaded) engine?.seek(seconds) else if (parked != null) parked = seconds
    }
    fun audio(id: String) { if (loaded) engine?.selectAudio(id) }
    fun speed(value: Double) {
        speed = value.toFloat()
        if (loaded && wanted) engine?.play(speed)
    }
    fun stop() {
        job?.cancel()
        job = null
        session = null
        loaded = false
        announced = false
        wanted = false
        parked = null
        resumeLater = false
        engine?.stop()
        engine = null
        stage.removeAllViews()
        guard.leave()
        awake(false)
    }

    fun background() {
        hidden = true
        val current = engine ?: return
        if (current.kind == EngineKind.VLC && job?.isActive == true) {
            parked = if (loaded) current.time else opening
            job?.cancel()
            loaded = false
            current.stop()
        } else if (loaded) current.pause()
    }
    fun foreground() {
        hidden = false
        val session = session ?: return
        val position = parked ?: return
        parked = null
        run(session, listOf(EngineKind.VLC), position)
    }
    fun release() {
        stop()
        engines.values.forEach { it.release() }
        engines.clear()
    }
}
