package app.nama30.android

import android.app.Application
import app.nama30.android.core.AppStore
import app.nama30.android.core.Prefs
import app.nama30.android.downloads.Downloads
import app.nama30.android.home.Catalogue
import app.nama30.android.home.Discover
import app.nama30.android.home.News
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
    }
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context).crossfade(true)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("pictures").toOkioPath()).maxSizeBytes(100L * 1024 * 1024).build() }.build()
}
