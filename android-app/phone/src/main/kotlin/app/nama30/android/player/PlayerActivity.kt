package app.nama30.android.player

import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import app.nama30.android.App
import app.nama30.android.core.readable
import app.nama30.android.tv.TVLink
import app.nama30.android.ui.Look
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Plays one request in its own window, so it can shrink into picture in picture while the app stays usable. */
class PlayerActivity : ComponentActivity() {
    companion object {
        /** Handed over in memory: links carry the account's access and never leave the app. */
        private var next: PlaybackRequest? = null
        fun open(context: Context, request: PlaybackRequest) {
            next = request
            context.startActivity(Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    private var model by mutableStateOf<PlayerModel?>(null)
    var small by mutableStateOf(false)
        private set
    private var wasSmall = false
    private var picking = false
    private lateinit var session: MediaSession
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> picking = false; if (uri != null) model?.importSubtitle(uri) }
    val canShrink get() = Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        if (resources.configuration.smallestScreenWidthDp < 600) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        session = MediaSession(this, "30nama").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { model?.let { if (it.paused) it.toggle() } }
                override fun onPause() { model?.setPlaying(false) }
                override fun onSeekTo(pos: Long) { model?.seek(pos / 1000.0) }
                override fun onFastForward() { model?.let { it.seek(it.elapsed + 10) } }
                override fun onRewind() { model?.let { it.seek(it.elapsed - 10) } }
                override fun onSkipToNext() { model?.let { if (it.index + 1 < it.episodes.size) it.start(it.index + 1) } }
            })
            isActive = true
        }
        if (!take()) return finish()
        setContent { model?.let { current -> key(current) { Look(App.store) { PlayerPage(current, this) } } } }
        lifecycleScope.launch { snapshotFlow { model?.let { listOf(it.paused, it.loading || it.waiting, it.index, it.speed, it.duration, it.actualHeight, it.problem) } }.collect { publish() } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take()
    }
    private fun take(): Boolean {
        val request = next ?: return model != null
        next = null
        model?.close()
        model = PlayerModel(applicationContext, request, App.store).also { it.begin() }
        return true
    }
    /** Keeps the lock screen, headset buttons, picture in picture and the screen's own sleep in step with the player. */
    private fun publish() {
        val model = model ?: return
        val running = !model.paused && model.problem == null
        if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val more = model.index + 1 < model.episodes.size
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or if (more) PlaybackState.ACTION_SKIP_TO_NEXT else 0L)
            .setState(if (!running) PlaybackState.STATE_PAUSED else if (model.loading || model.waiting) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PLAYING,
                (model.elapsed * 1000).toLong(), if (running && !model.loading && !model.waiting) model.speed else 0f).build())
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, model.post.title.value(App.store.fa))
            .putString(MediaMetadata.METADATA_KEY_ARTIST, if (model.post.isSeries) model.episode.label else "30nama")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (model.duration * 1000).toLong()).build())
        if (canShrink && Build.VERSION.SDK_INT >= 26) try { setPictureInPictureParams(shape()) } catch (_: Exception) {}
    }
    private val playing get() = model?.let { !it.paused && !it.loading && it.problem == null } == true
    @androidx.annotation.RequiresApi(26)
    private fun shape(): PictureInPictureParams {
        val width = model?.actualWidth ?: 0
        val height = model?.actualHeight ?: 0
        val ratio = if (width > 0 && height > 0) width.toDouble() / height else 16.0 / 9
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational((ratio.coerceIn(0.45, 2.35) * 1000).toInt(), 1000))
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(playing && !picking).setSeamlessResizeEnabled(true)
        return builder.build()
    }
    fun shrink() { if (canShrink && Build.VERSION.SDK_INT >= 26) try { enterPictureInPictureMode(shape()) } catch (_: IllegalStateException) {} }
    fun pickSubtitle() {
        picking = true
        publish()
        try { picker.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { picking = false }
    }
    /** Android's own page for showing the whole screen on a TV. */
    fun castScreen() {
        for (action in listOf("android.settings.CAST_SETTINGS", android.provider.Settings.ACTION_WIRELESS_SETTINGS))
            try { return startActivity(Intent(action)) } catch (_: ActivityNotFoundException) {}
    }
    fun bars(visible: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }
    var moving by mutableStateOf(false)
        private set
    var movingProblem by mutableStateOf<String?>(null)
        private set
    /** The film goes on on the TV, at the same second. */
    fun moveToTV() {
        val model = model ?: return
        if (moving) return
        moving = true
        movingProblem = null
        model.setPlaying(false)
        val series = model.post.isSeries
        lifecycleScope.launch {
            try {
                TVLink.play(model.post.id, if (series) model.episode.season else "", if (series) model.episode.number else "", model.elapsed.takeIf { it > 0 })
                moving = false
                leave()
                TVLink.show()
            } catch (error: CancellationException) { throw error } catch (error: Exception) {
                moving = false
                movingProblem = error.readable
                delay(5000)
                movingProblem = null
            }
        }
    }
    fun leave() {
        model?.close()
        // After picture in picture this window is a task of its own, so bring the app back explicitly.
        if (wasSmall) packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
        finish()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && playing && !picking) shrink()
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        small = isInPictureInPictureMode
        if (small) wasSmall = true
        else if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) finish() // The small window was closed.
    }
    override fun onStart() {
        super.onStart()
        model?.enteredForeground()
    }
    override fun onPause() {
        model?.report(final = true)
        super.onPause()
    }
    override fun onStop() {
        model?.enteredBackground()
        super.onStop()
    }
    override fun onDestroy() {
        model?.close()
        session.release()
        super.onDestroy()
    }
}
