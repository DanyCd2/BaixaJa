package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.data.engine.YoutubeDlEngine
import com.example.service.DownloadServiceConstants
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class BaixaJaApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var youtubeDlEngine: YoutubeDlEngine

    @Inject
    lateinit var preferencesRepository: com.example.data.preferences.UserPreferencesRepository

    @Inject
    lateinit var remoteServerClient: com.example.data.engine.RemoteServerClient

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        createDownloadNotificationChannel()
        appScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val remoteBaseUrl = com.example.data.engine.RemoteServerClient.normalizeBaseUrl(prefs.remoteServerUrl)
            val remoteConfigured = prefs.useRemoteServer && remoteBaseUrl != null
            if (remoteConfigured && prefs.remoteServerConnected && remoteBaseUrl != null) {
                launch {
                    // Lightweight wake-up ping in parallel so Render starts waking without blocking yt-dlp init.
                    remoteServerClient.checkHealth(remoteBaseUrl, prefs.remoteServerApiKey)
                }
            }
            // Wait for first frame and initial interaction before unpacking Python/yt-dlp/FFmpeg.
            delay(1_800L)
            youtubeDlEngine.initialize(autoUpdate = false)

            val isRemoteOnly = remoteConfigured &&
                prefs.remoteServerConnected &&
                prefs.remoteServerMode != com.example.domain.model.RemoteServerMode.HYBRID
            if (!isRemoteOnly) {
                val enginePrefs = getSharedPreferences("baixaja_engine_meta", MODE_PRIVATE)
                val lastCheckMs = enginePrefs.getLong("last_ytdlp_auto_update_ms", 0L)
                val nowMs = System.currentTimeMillis()
                val updateIntervalMs = 24L * 60L * 60L * 1000L
                if (nowMs - lastCheckMs >= updateIntervalMs) {
                    delay(4_000L)
                    enginePrefs.edit().putLong("last_ytdlp_auto_update_ms", nowMs).apply()
                    youtubeDlEngine.updateYoutubeDl()
                }
            }
        }
    }

    private fun createDownloadNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DownloadServiceConstants.NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_downloads),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_downloads_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}
