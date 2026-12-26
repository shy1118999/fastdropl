package xin.shaohang.fastdrop.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import xin.shaohang.fastdrop.FastDropApp
import xin.shaohang.fastdrop.MainActivity
import xin.shaohang.fastdrop.R

/**
 * Keeps the process, CPU and Wi-Fi awake while [xin.shaohang.fastdrop.session.SessionManager]
 * reports a status. It stops itself, so callers never race `stopService` against startup.
 */
class TransferService : Service() {
    private val scope: CoroutineScope = MainScope()
    private var observer: Job? = null
    private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val sessions get() = (application as FastDropApp).sessions

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // startForeground must happen even if the work already ended.
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(sessions.status.value ?: getString(R.string.app_name)),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        if (intent?.action == ACTION_CANCEL) sessions.end()
        acquireLocks()
        observer?.cancel()
        observer = scope.launch(Dispatchers.Main) {
            sessions.status.collect { status ->
                if (status == null) {
                    ServiceCompat.stopForeground(this@TransferService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf(lastStartId)
                } else {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(status))
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        sessions.end()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock?.isHeld == true) return
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fastdrop:transfer")
            .apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L)
            }
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fastdrop:transfer")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this,
            1,
            Intent(this, TransferService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .addAction(0, getString(R.string.notification_cancel), cancel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "fastdrop_transfer"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_CANCEL = "xin.shaohang.fastdrop.CANCEL"

        fun start(context: Context) {
            // Refused if the app is in the background; the transfer still runs while the process lives.
            runCatching { context.startForegroundService(Intent(context, TransferService::class.java)) }
        }
    }
}
