package com.example.service

import android.app.Notification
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
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.dao.DownloadDao
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Dedicated Foreground Service (type=dataSync) that keeps downloads alive in the background
 * on Xiaomi/Redmi (HyperOS/MIUI) and Android 12–15 devices even when the optional floating
 * collector bubble is turned off. Automatically stops once no queued/active downloads remain.
 */
@AndroidEntryPoint
class DownloadKeepAliveService : Service() {

    @Inject
    lateinit var downloadDao: DownloadDao

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopGracefully()
            return START_NOT_STICKY
        }

        startForegroundCompat(activeCount = 1)
        ensureObservingQueue()
        return START_STICKY
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureObservingQueue() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            downloadDao.observeActiveCount()
                .distinctUntilChanged()
                .collect { activeCount ->
                    if (activeCount > 0) {
                        startForegroundCompat(activeCount)
                    } else {
                        delay(IDLE_STOP_DELAY_MS)
                        if (downloadDao.getQueuedDownloads().isEmpty()) {
                            stopGracefully()
                        }
                    }
                }
        }
    }

    private fun startForegroundCompat(activeCount: Int) {
        val notification = buildNotification(activeCount)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun buildNotification(activeCount: Int): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val text = if (activeCount == 1) {
            getString(R.string.download_keepalive_text_single)
        } else {
            getString(R.string.download_keepalive_text_multi, activeCount)
        }

        return NotificationCompat.Builder(this, DownloadServiceConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.download_keepalive_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .build()
    }

    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BaixaJa:QueueKeepAliveLock")?.apply {
                setReferenceCounted(false)
                acquire(MAX_LOCK_DURATION_MS)
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "BaixaJa:QueueWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun stopGracefully() {
        releaseLocks()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    companion object {
        private const val ACTION_START = "com.example.baixaja.ACTION_START_DOWNLOAD_KEEPALIVE"
        private const val ACTION_STOP = "com.example.baixaja.ACTION_STOP_DOWNLOAD_KEEPALIVE"
        private const val NOTIFICATION_ID = 19_900
        private const val IDLE_STOP_DELAY_MS = 1_500L
        private const val MAX_LOCK_DURATION_MS = 60L * 60L * 1000L

        fun startSafely(context: Context) {
            runCatching {
                val intent = Intent(context, DownloadKeepAliveService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
