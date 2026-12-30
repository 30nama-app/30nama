package app.nama30.media

import android.view.View

enum class EngineKind(val label: String) { EXO("ExoPlayer"), VLC("VLC") }

data class MediaTrack(val id: String, val name: String, val language: String = "", val codec: String = "")

/** One thing to play. `ceiling` limits an adaptive stream, in bits per second; 0 means its best quality. `free` lets the player follow the connection. */
data class MediaRequest(val url: String, val hls: Boolean, val adaptive: Boolean = false, val ceiling: Int = 0, val height: Int = 0, val free: Boolean = false) {
    val local get() = !url.startsWith("http")
}

/** The file opened, but this engine cannot decode its picture or sound. */
class UnplayableTracks(val audio: Boolean) : Exception(if (audio) "No playable audio" else "No playable video")
class MediaFailure(message: String) : Exception(message)

/** What both players can do. Everything is called on the main thread; times are in seconds. */
interface MediaEngine {
    val kind: EngineKind
    /** The picture. Put it in the page once; it stays the same for the life of the engine. */
    val view: View
    val time: Double
    val duration: Double
    /** Seconds loaded, counted from the start. */
    val buffered: Double
    /** What is downloaded ahead; null when the player opened the file itself. */
    val film: Ready?
    val buffering: Boolean
    val playing: Boolean
    val failure: Boolean
    val ended: Boolean
    val width: Int
    val height: Int
    val audio: List<MediaTrack>
    val selectedAudio: String
    val subtitles: List<MediaTrack>
    /** Returns when the first picture can be shown, or throws. */
    suspend fun load(request: MediaRequest, position: Double)
    fun play(speed: Float)
    fun pause()
    fun seek(seconds: Double)
    fun selectAudio(id: String)
    /** An empty identifier turns embedded subtitles off. */
    fun selectSubtitle(id: String)
    fun stop()
    fun release()
}
