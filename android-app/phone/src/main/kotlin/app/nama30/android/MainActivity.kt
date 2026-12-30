package app.nama30.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.nama30.android.downloads.Downloads
import app.nama30.android.ui.Nav
import app.nama30.android.ui.Root
import app.nama30.android.ui.Screen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        setContent { Root(App.store) }
        if (savedInstanceState == null) follow(intent)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }
    /** The download notification opens the Downloads page; the TV's code and shared titles lead to their own. */
    private fun follow(intent: Intent) {
        AppLinks.follow(intent)
        if (intent.getBooleanExtra("downloads", false) && Nav.stack.last().screen != Screen.Downloads) Nav.open(Screen.Downloads)
    }
    override fun onStart() {
        super.onStart()
        App.store.validateAccount()
        Downloads.resumeInterrupted(App.store.scope)
    }
}
