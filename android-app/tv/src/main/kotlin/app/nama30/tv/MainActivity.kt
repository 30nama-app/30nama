package app.nama30.tv

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.SecureRandom

/**
 * Shows the Samsung TV app's own screens in a web view, with the video under it. The page talks to this class through
 * assets/host/before.js.
 */
class MainActivity : ComponentActivity() {
    private companion object {
        const val HOST = "appassets.androidplatform.net"
        const val TRAILER_HOST = "trailer.$HOST"
        const val PAGE = "https://$HOST/assets/www/index.html"
        const val BACK = 10009
        /** The numbers a Samsung remote sends, which the page understands. */
        val KEYS = mapOf(
            KeyEvent.KEYCODE_DPAD_LEFT to 37, KeyEvent.KEYCODE_DPAD_UP to 38, KeyEvent.KEYCODE_DPAD_RIGHT to 39, KeyEvent.KEYCODE_DPAD_DOWN to 40,
            KeyEvent.KEYCODE_DPAD_CENTER to 13, KeyEvent.KEYCODE_ENTER to 13, KeyEvent.KEYCODE_NUMPAD_ENTER to 13, KeyEvent.KEYCODE_BUTTON_A to 13,
            KeyEvent.KEYCODE_ESCAPE to 27, KeyEvent.KEYCODE_BUTTON_B to 27, KeyEvent.KEYCODE_DEL to 8, KeyEvent.KEYCODE_TAB to 9,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to 10252, KeyEvent.KEYCODE_HEADSETHOOK to 10252, KeyEvent.KEYCODE_MEDIA_PLAY to 415,
            KeyEvent.KEYCODE_MEDIA_PAUSE to 19, KeyEvent.KEYCODE_MEDIA_STOP to 413, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to 417,
            KeyEvent.KEYCODE_MEDIA_REWIND to 412, KeyEvent.KEYCODE_PROG_RED to 403)
    }
    private val scope = MainScope()
    /** Only the page itself knows it, so a frame inside the page (a YouTube trailer) cannot give orders. */
    private val secret = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private lateinit var root: FrameLayout
    private lateinit var net: Net
    private lateinit var video: Video
    private val door = Door(::tell)
    private var web: WebView? = null
    private var typing: Dialog? = null
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        setContentView(root)
        hideBars()
        val stage = FrameLayout(this)
        root.addView(stage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        video = Video(this, stage, scope, ::stayAwake, ::tell)
        val view = try { WebView(this) } catch (_: Exception) { return explain() }
        web = view
        net = Net(view.settings.userAgentString, ::tell)
        prepare(view)
        root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!ready) return finish()
                key(BACK)
                key(BACK, up = true)
            }
        })
        view.requestFocus()
        view.loadUrl(PAGE)
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun prepare(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // the sign-in, history and settings
            mediaPlaybackRequiresUserGesture = false // a trailer starts by itself
            // The page is drawn for 1920 points across and made to fit.
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.setBackgroundColor(Color.TRANSPARENT) // the video is under it
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.addJavascriptInterface(Host(), "NamaHost")
        WebView.setWebContentsDebuggingEnabled(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        val assets = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        view.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val path = request.url.path.orEmpty()
                return when (request.url.host) {
                    TRAILER_HOST -> trailer(path)
                    HOST -> when {
                        request.url.toString() == PAGE -> page()
                        path.startsWith("/net/") -> net.content(path.removePrefix("/net/"))
                            ?.let { WebResourceResponse("application/octet-stream", null, 200, "OK", mapOf("Cache-Control" to "no-store"), it) } ?: missing()
                        else -> assets.shouldInterceptRequest(request.url) ?: missing()
                    }
                    else -> null
                }
            }
            // The page never leaves itself; only a trailer's own frame may load something else.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
            override fun onPageFinished(view: WebView, url: String) { ready = true }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                root.removeView(view)
                view.destroy()
                web = null
                recreate()
                return true
            }
        }
    }
    private fun html(text: String, headers: Map<String, String> = emptyMap()) =
        WebResourceResponse("text/html", "utf-8", 200, "OK", headers + ("Cache-Control" to "no-store"), ByteArrayInputStream(text.toByteArray()))
    private fun missing() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    private fun asset(name: String) = assets.open(name).bufferedReader().use { it.readText() }
    private fun page(): WebResourceResponse {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        return html(asset("www/index.html").replace("__BOOT__", JSONObject().put("key", secret).put("version", version).toString()))
    }
    /** YouTube plays only inside a page that has a web address. */
    private fun trailer(path: String): WebResourceResponse {
        val id = Regex("/t/([\\w-]{11}(?:,[\\w-]{11}){0,3})").matchEntire(path)?.groupValues?.get(1) ?: return missing()
        return html(asset("host/trailer.html").replace("__IDS__", id), mapOf("Referrer-Policy" to "strict-origin-when-cross-origin"))
    }

    private inner class Host {
        @JavascriptInterface
        fun post(key: String, text: String) {
            if (key != secret) return
            val message = JSONObject(text)
            // Requests need no turn on the main thread.
            when (message.getString("type")) {
                "fetch" -> net.start(message)
                "cancel" -> net.cancel(message.getString("id"))
                "doorAnswer" -> door.answer(message)
                else -> runOnUiThread { if (!isDestroyed) handle(message) }
            }
        }
        /** What the page needs at once: this TV's addresses at home, and the check that belongs to a locked key. */
        @JavascriptInterface
        fun addresses(key: String): String = if (key == secret) Door.addresses() else "{}"
        @JavascriptInterface
        fun mac(key: String, with: String, text: String): String = if (key == secret) Door.mac(with, text) else ""
    }
    private fun handle(message: JSONObject) {
        when (message.getString("type")) {
            "open" -> video.open(message)
            "prepare" -> video.prepare(message.getInt("id"))
            "play" -> video.play()
            "pause" -> video.pause()
            "seek" -> video.seek(message.getDouble("to"))
            "audio" -> video.audio(message.getString("track"))
            "speed" -> video.speed(message.getDouble("value"))
            "stop" -> video.stop()
            "awake" -> stayAwake(message.getBoolean("on"))
            "type" -> if (typing?.isShowing != true && !isFinishing) typing = askText(this, message.getString("value")) { text, end ->
                tell("typed", JSONObject().put("value", text).put("end", end))
            }
            "door" -> door.handle(message)
            "exit" -> finish()
        }
    }
    private fun tell(type: String, message: JSONObject) {
        // Two line separators are fine in JSON but not in older JavaScript.
        val data = message.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        runOnUiThread { web?.evaluateJavascript("window.__nama&&window.__nama('$type',$data)", null) }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = KEYS[event.keyCode]
        val letter = event.unicodeChar.takeIf { it > 32 }?.toChar()?.toString()
        if (web == null || code == null && letter == null) return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> key(code ?: 0, repeat = event.repeatCount > 0, letter = letter.takeIf { code == null })
            KeyEvent.ACTION_UP -> key(code ?: 0, up = true)
        }
        return true
    }
    private fun key(code: Int, up: Boolean = false, repeat: Boolean = false, letter: String? = null) =
        tell("key", JSONObject().put("code", code).put("up", up).put("repeat", repeat).put("key", letter ?: ""))

    private fun stayAwake(on: Boolean) = if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    private fun hideBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    private fun explain() {
        root.addView(TextView(this).apply {
            setText(R.string.no_webview)
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    override fun onStart() {
        super.onStart()
        video.foreground()
        door.show(true)
    }
    override fun onStop() {
        tell("background", JSONObject())
        video.background()
        door.show(false)
        super.onStop()
    }
    override fun onDestroy() {
        typing?.dismiss()
        video.release()
        door.close()
        if (::net.isInitialized) net.close()
        web?.let { root.removeView(it); it.destroy() }
        web = null
        scope.cancel()
        super.onDestroy()
    }
}
