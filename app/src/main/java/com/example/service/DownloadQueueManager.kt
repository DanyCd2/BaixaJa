package com.example.service

import android.app.NotificationManager
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.data.engine.YoutubeDlEngine
import com.example.data.local.dao.DownloadDao
import com.example.data.local.entity.DownloadEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.util.MediaStoreSaver
import com.example.domain.model.DownloadStatus
import com.example.worker.DownloadWorkConstants
import com.example.worker.DownloadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadQueueManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val workManager: WorkManager,
    private val youtubeDlEngine: YoutubeDlEngine,
    private val preferencesRepository: UserPreferencesRepository,
    private val mediaStoreSaver: MediaStoreSaver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun enqueueDownload(
        url: String,
        title: String,
        author: String,
        sourceSite: String,
        thumbnailUrl: String,
        durationSeconds: Long,
        formatSelector: String,
        formatLabel: String,
        container: String,
        isAudioOnly: Boolean,
        estimatedBytes: Long,
        forceWifiOnly: Boolean? = null,
        destinationModeOverride: com.example.domain.model.DownloadDestinationMode? = null,
        customTreeUriOverride: String? = null,
        customFolderLabelOverride: String? = null,
    ): Long {
        val prefs = preferencesRepository.preferencesFlow.first()
        val wifiOnly = forceWifiOnly ?: prefs.wifiOnly
        val destMode = destinationModeOverride ?: prefs.downloadDestinationMode
        val treeUri = if (destMode == com.example.domain.model.DownloadDestinationMode.CUSTOM_FOLDER) {
            customTreeUriOverride?.ifBlank { null } ?: prefs.customDownloadTreeUri.ifBlank { null }
        } else {
            null
        }
        val folderLabel = if (destMode == com.example.domain.model.DownloadDestinationMode.CUSTOM_FOLDER) {
            customFolderLabelOverride?.ifBlank { null } ?: prefs.customDownloadFolderLabel.ifBlank { null }
        } else {
            null
        }

        val id = downloadDao.insert(
            DownloadEntity(
                url = url,
                title = title.ifBlank { "Vídeo" },
                author = author,
                sourceSite = sourceSite,
                thumbnailUrl = thumbnailUrl,
                durationSeconds = durationSeconds,
                formatSelector = formatSelector,
                formatLabel = formatLabel,
                container = container,
                isAudioOnly = isAudioOnly,
                estimatedBytes = estimatedBytes,
                status = DownloadStatus.QUEUED.name,
                wifiOnly = wifiOnly,
                destinationMode = destMode.name,
                customTreeUri = treeUri,
                customFolderLabel = folderLabel,
            ),
        )
        scheduleWorker(id, wifiOnly)
        return id
    }

    suspend fun pauseDownload(downloadId: Long) {
        downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED.name, null)
        youtubeDlEngine.destroyProcess("dl_$downloadId")
        workManager.cancelUniqueWork("${DownloadWorkConstants.UNIQUE_WORK_PREFIX}$downloadId")
    }

    suspend fun resumeDownload(downloadId: Long) {
        val entity = downloadDao.getById(downloadId) ?: return
        val prefs = preferencesRepository.preferencesFlow.first()
        val wifiOnly = entity.wifiOnly || prefs.wifiOnly
        downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, null)
        scheduleWorker(downloadId, wifiOnly)
    }

    suspend fun cancelAndDeleteDownload(downloadId: Long) {
        youtubeDlEngine.destroyProcess("dl_$downloadId")
        workManager.cancelUniqueWork("${DownloadWorkConstants.UNIQUE_WORK_PREFIX}$downloadId")
        val tempDir = File(context.filesDir, "downloads/$downloadId")
        tempDir.deleteRecursively()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.cancel(DownloadWorker.notificationIdFor(downloadId))
        downloadDao.deleteById(downloadId)
    }

    suspend fun deleteHistoryItem(downloadId: Long, deleteFromGallery: Boolean) {
        val entity = downloadDao.getById(downloadId) ?: return
        if (deleteFromGallery) {
            mediaStoreSaver.deleteMediaUri(entity.outputMediaUri)
        }
        downloadDao.deleteById(downloadId)
    }

    suspend fun clearAllHistory(deleteFromGallery: Boolean) {
        if (deleteFromGallery) {
            val items = downloadDao.getHistoryDownloads()
            items.forEach { entity ->
                mediaStoreSaver.deleteMediaUri(entity.outputMediaUri)
            }
        }
        downloadDao.clearHistory()
    }

    suspend fun redownloadFromHistory(downloadId: Long) {
        val entity = downloadDao.getById(downloadId) ?: return
        val destMode = runCatching {
            com.example.domain.model.DownloadDestinationMode.valueOf(entity.destinationMode)
        }.getOrDefault(com.example.domain.model.DownloadDestinationMode.MOVIES)

        enqueueDownload(
            url = entity.url,
            title = entity.title,
            author = entity.author,
            sourceSite = entity.sourceSite,
            thumbnailUrl = entity.thumbnailUrl,
            durationSeconds = entity.durationSeconds,
            formatSelector = entity.formatSelector,
            formatLabel = entity.formatLabel,
            container = entity.container,
            isAudioOnly = entity.isAudioOnly,
            estimatedBytes = entity.estimatedBytes,
            forceWifiOnly = entity.wifiOnly,
            destinationModeOverride = destMode,
            customTreeUriOverride = entity.customTreeUri,
            customFolderLabelOverride = entity.customFolderLabel,
        )
    }

    fun restorePendingDownloadsOnLaunch() {
        scope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            val queued = downloadDao.getQueuedDownloads()
            queued.forEach { entity ->
                scheduleWorker(entity.id, entity.wifiOnly || prefs.wifiOnly)
            }
        }
    }

    suspend fun clearErrors() {
        downloadDao.clearErrors()
    }

    private fun scheduleWorker(downloadId: Long, wifiOnly: Boolean) {
        DownloadKeepAliveService.startSafely(context)

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(DownloadWorkConstants.KEY_DOWNLOAD_ID to downloadId))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(DownloadWorkConstants.TAG_DOWNLOAD_WORK)
            .build()

        workManager.enqueueUniqueWork(
            "${DownloadWorkConstants.UNIQUE_WORK_PREFIX}$downloadId",
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}
