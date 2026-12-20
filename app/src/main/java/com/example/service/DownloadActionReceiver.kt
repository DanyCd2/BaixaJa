package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DownloadActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiverEntryPoint {
        fun queueManager(): DownloadQueueManager
    }

    override fun onReceive(context: Context, intent: Intent) {
        val downloadId = intent.getLongExtra(DownloadServiceConstants.EXTRA_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return

        val pendingResult = goAsync()
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReceiverEntryPoint::class.java,
        )
        val queueManager = entryPoint.queueManager()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                when (intent.action) {
                    DownloadServiceConstants.ACTION_PAUSE -> queueManager.pauseDownload(downloadId)
                    DownloadServiceConstants.ACTION_RESUME -> queueManager.resumeDownload(downloadId)
                    DownloadServiceConstants.ACTION_CANCEL -> queueManager.cancelAndDeleteDownload(downloadId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
