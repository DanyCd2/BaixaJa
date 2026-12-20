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
            if (!remoteConfigured) {
                delay(1_200L)
                youtubeDlEngine.initialize(autoUpdate = true)
            } else {
                if (prefs.remoteServerConnected && remoteBaseUrl != null) {
                    // Lightweight wake-up ping so Render's free container starts waking before the user pastes a link.
                    remoteServerClient.checkHealth(remoteBaseUrl, prefs.remoteServerApiKey)
                }
                delay(3_000L)
                youtubeDlEngine.initialize(autoUpdate = true)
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
