package app.nama30.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import app.nama30.android.ask.AskOpenAI
import app.nama30.android.core.AppStore
import app.nama30.android.core.Prefs
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.Catalogue
import app.nama30.android.home.Discover
import app.nama30.android.home.News
import app.nama30.android.tv.TVLink
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath

class App : Application(), SingletonImageLoader.Factory {
    companion object {
        lateinit var store: AppStore
            private set
    }
    override fun onCreate() {
        super.onCreate()
        Prefs.open(this)
        Catalogue.open(this)
        News.open(this)
        Discover.open(this)
        Downloads.open(this)
        store = AppStore(this)
        AskOpenAI.open(this)
        TVLink.open()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var shown = 0
            // The pages and the player are two windows: the TV is watched while either is on the screen.
            override fun onActivityStarted(activity: Activity) { if (++shown == 1) TVLink.watch(true) }
            override fun onActivityStopped(activity: Activity) { if (--shown == 0) TVLink.watch(false) }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context).crossfade(true)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(100L * 1024 * 1024).build() }.build()
}
