package app.nama30.android.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.nama30.android.App
import app.nama30.android.MainActivity
import app.nama30.android.R

/** Keeps downloads running while the app is in the background, with a notification that shows how far they are. */
class DownloadService : Service() {
    companion object {
        private const val CHANNEL = "downloads"
        private const val NUMBER = 1
        private var running: DownloadService? = null
        private var starting = false

        fun refresh(context: Context) {
            val service = running
            when {
                Downloads.running && service == null && !starting -> try {
                    ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
                    starting = true
                } catch (_: IllegalStateException) {} // The app is in the background; the download continues while Android lets it.
                service != null && !Downloads.running -> service.finish()
                service != null -> service.show()
            }
        }
        private fun notification(context: Context): Notification {
            val store = App.store
            val current = Downloads.current
            val title = current.singleOrNull()?.post?.title?.value(store.fa) ?: store.tr("Downloading ${current.size} titles", "در حال دانلود ${current.size} عنوان")
            val percent = if (current.isEmpty()) 0 else (current.sumOf { it.progress } / current.size * 100).toInt()
            val waiting = current.isNotEmpty() && current.all(Downloads::waitingForWifi)
            return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_download).setContentTitle(title)
                .setContentText(if (waiting) store.tr("Waiting for Wi-Fi", "در انتظار وای‌فای") else "$percent%")
                .setProgress(100, percent, percent == 0).setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).putExtra("downloads", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = this
        starting = false
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, App.store.tr("Downloads", "دانلودها"), NotificationManager.IMPORTANCE_LOW))
        // Android requires the notification first, even when there is nothing left to do.
        ServiceCompat.startForeground(this, NUMBER, notification(this), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (!Downloads.running) finish()
        return START_NOT_STICKY
    }
    private fun show() = getSystemService(NotificationManager::class.java).notify(NUMBER, notification(this))
    private fun finish() {
        running = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.suspendAll()
        finish()
    }
    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }
}
