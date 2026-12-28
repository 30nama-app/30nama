package app.nama30.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.view.Display
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.videolan.libvlc.Media
import java.io.File

object Device {
    private fun hardware(info: MediaCodecInfo) = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
    private fun decodes(type: String) = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { !it.isEncoder && hardware(it) && it.supportedTypes.any { name -> name.equals(type, true) } }
    } catch (_: Exception) { false }
    val av1 by lazy { decodes("video/av01") }
    val hevc by lazy { decodes("video/hevc") }
    @Suppress("DEPRECATION")
    fun hdr(context: Context): Boolean = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
        .getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true

    /** Whether a saved file is complete enough to play: it has a picture and a length. */
    suspend fun verify(context: Context, file: File): Boolean = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        val known = try {
            extractor.setDataSource(file.path)
            (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        } catch (_: Exception) { false } finally { extractor.release() }
        known || try {
            val media = Media(VlcEngine.library(context), Uri.fromFile(file))
            try { media.parse(); media.trackCount > 0 && media.duration > 0 } finally { media.release() }
        } catch (_: Exception) { false }
    }
}

/** Calls, other players and unplugged headphones pause playback. */
class AudioGuard(private val context: Context, private val onPause: (resumeLater: Boolean) -> Unit, private val onResume: () -> Unit) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val changes = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onResume()
            AudioManager.AUDIOFOCUS_LOSS -> { held = false; onPause(false) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onPause(true)
        }
    }
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onPause(false)
    }
    private var held = false
    private var listening = false
    private val request = if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener(changes).build() else null

    @Suppress("DEPRECATION")
    fun take() {
        if (!listening) {
            listening = true
            ContextCompat.registerReceiver(context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        if (held) return
        val answer = if (Build.VERSION.SDK_INT >= 26 && request != null) manager.requestAudioFocus(request)
            else manager.requestAudioFocus(changes, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        held = answer == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }
    @Suppress("DEPRECATION")
    fun leave() {
        if (listening) { listening = false; context.unregisterReceiver(unplugged) }
        if (!held) return
        held = false
        if (Build.VERSION.SDK_INT >= 26 && request != null) manager.abandonAudioFocusRequest(request) else manager.abandonAudioFocus(changes)
    }
}
