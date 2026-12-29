package com.example.worker

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.engine.DirectStreamDownloader
import com.example.data.engine.DirectStreamPlan
import com.example.data.engine.DirectStreamResolver
import com.example.data.engine.HttpExpiredException
import com.example.data.engine.MetadataInfoCache
import com.example.data.engine.RemoteServerClient
import com.example.data.engine.RemoteUnreachableException
import com.example.data.engine.SocialDirectFallback
import com.example.data.engine.YouTubeInnertubeFallback
import com.example.data.engine.YoutubeDlEngine
import com.example.data.local.dao.DownloadDao
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.DataUsageRepository
import com.example.data.util.CookieStoreHelper
import com.example.data.util.MediaStoreSaver
import com.example.data.util.NetworkMonitor
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.DownloadStatus
import com.example.domain.model.RemoteServerMode
import com.example.domain.util.Formatters
import com.example.domain.util.MetadataParser
import com.example.service.DownloadActionReceiver
import com.example.service.DownloadServiceConstants
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToLong

@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val downloadDao: DownloadDao,
    private val youtubeDlEngine: YoutubeDlEngine,
    private val remoteServerClient: RemoteServerClient,
    private val directStreamDownloader: DirectStreamDownloader,
    private val innertubeFallback: YouTubeInnertubeFallback,
    private val socialDirectFallback: SocialDirectFallback,
    private val cookieStoreHelper: CookieStoreHelper,
    private val metadataInfoCache: MetadataInfoCache,
    private val mediaStoreSaver: MediaStoreSaver,
    private val dataUsageRepository: DataUsageRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val networkMonitor: NetworkMonitor,
    private val diagnosticLogger: com.example.data.util.DiagnosticLogger,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val downloadId = inputData.getLong(DownloadWorkConstants.KEY_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return Result.failure()

        val entity = downloadDao.getById(downloadId) ?: return Result.success()
        if (entity.status == DownloadStatus.PAUSED.name || entity.status == DownloadStatus.COMPLETED.name) {
            return Result.success()
        }

        val prefs = preferencesRepository.preferencesFlow.first()
        val requireWifi = entity.wifiOnly || prefs.wifiOnly
        if (!networkMonitor.isConnected() || (requireWifi && !networkMonitor.isWifi())) {
            diagnosticLogger.log("DOWNLOAD", "Aguardando rede: ${entity.url}")
            downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED.name, "Aguardando rede")
            return Result.retry()
        }
        diagnosticLogger.log("DOWNLOAD", "Iniciado (#$downloadId, ${entity.formatLabel.ifBlank { entity.formatSelector }}): ${entity.url}")

        val processId = "dl_$downloadId"
        val tempDir = File(appContext.filesDir, "downloads/$downloadId")
        val notifId = notificationIdFor(downloadId)
        val remoteBaseUrl = if (prefs.useRemoteServer) {
            RemoteServerClient.normalizeBaseUrl(prefs.remoteServerUrl)
        } else {
            null
        }
        val cachedInfo = if (remoteBaseUrl == null) metadataInfoCache.getFresh(entity.url) else null

        val startupLabel = when {
            remoteBaseUrl != null && prefs.remoteServerMode == RemoteServerMode.HYBRID -> "A preparar download direto…"
            remoteBaseUrl != null -> "A ligar ao servidor…"
            cachedInfo != null -> "A iniciar rápido…"
            else -> "A ligar ao servidor…"
        }
        downloadDao.updateProgress(
            id = downloadId,
            progress = entity.progressPercent,
            downloadedBytes = entity.downloadedBytes,
            speedText = startupLabel,
            etaSeconds = -1L,
            status = DownloadStatus.DOWNLOADING.name,
        )
        val initialProgressInt = entity.progressPercent.toInt().coerceIn(0, 100)
        val foregroundOk = runCatching {
            setForeground(createForegroundInfo(notifId, downloadId, entity.title, initialProgressInt, startupLabel))
        }.isSuccess
        if (!foregroundOk) {
            updateProgressNotification(notifId, downloadId, entity.title, initialProgressInt, startupLabel)
        }

        var lastDbUpdate = 0L
        val dbScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
        )

        val progressHandler: (com.example.data.engine.DownloadProgressSnapshot) -> Unit = { snapshot ->
            val now = System.currentTimeMillis()
            lastDbProgress = snapshot
            if (now - lastDbUpdate >= 900L || snapshot.percent >= 99.9f) {
                lastDbUpdate = now
                val estBytes = when {
                    snapshot.downloadedBytes >= 0L -> snapshot.downloadedBytes
                    entity.estimatedBytes > 0L ->
                        ((snapshot.percent / 100f) * entity.estimatedBytes).roundToLong()
                    else -> 0L
                }
                val detail = buildString {
                    if (snapshot.speedText.isNotBlank()) append(snapshot.speedText)
                    val eta = Formatters.formatEta(snapshot.etaSeconds)
                    if (eta.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(eta)
                    }
                }.ifBlank { "Baixando…" }

                updateProgressNotification(
                    notifId = notifId,
                    downloadId = downloadId,
                    title = entity.title,
                    progress = snapshot.percent.toInt(),
                    detail = detail,
                )
                dbScope.launch {
                    downloadDao.updateProgress(
                        id = downloadId,
                        progress = snapshot.percent,
                        downloadedBytes = estBytes,
                        speedText = snapshot.speedText,
                        etaSeconds = snapshot.etaSeconds,
                        status = DownloadStatus.DOWNLOADING.name,
                    )
                }
            }
        }

        val wakeLock = runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BaixaJa:WorkerLock_$downloadId")?.apply {
                setReferenceCounted(false)
                acquire(60L * 60L * 1000L)
            }
        }.getOrNull()
        val wifiLock = runCatching {
            val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wm?.createWifiLock(mode, "BaixaJa:WorkerWifi_$downloadId")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val isYt = youtubeDlEngine.isYouTubeUrl(entity.url)
        val useHybrid = remoteBaseUrl != null && prefs.remoteServerMode == RemoteServerMode.HYBRID
        val downloadResult: kotlin.Result<File> = try {
            when {
                useHybrid -> runHybridDownload(
                    baseUrl = remoteBaseUrl!!,
                    apiKey = prefs.remoteServerApiKey,
                    processId = processId,
                    entity = entity,
                    outputDir = tempDir,
                    isYouTube = isYt,
                    concurrentFragments = prefs.concurrentFragments,
                    onProgress = progressHandler,
                )
                remoteBaseUrl != null -> runRemoteDownload(
                    baseUrl = remoteBaseUrl,
                    apiKey = prefs.remoteServerApiKey,
                    processId = processId,
                    entity = entity,
                    outputDir = tempDir,
                    isYouTube = isYt,
                    concurrentFragments = prefs.concurrentFragments,
                    onProgress = progressHandler,
                )
                else -> runLocalDownload(
                    processId = processId,
                    entity = entity,
                    outputDir = tempDir,
                    isYouTube = isYt,
                    concurrentFragments = prefs.concurrentFragments,
                    cachedInfo = cachedInfo,
                    onProgress = progressHandler,
                )
            }
        } finally {
            dbScope.cancel()
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            runCatching { if (wifiLock?.isHeld == true) wifiLock.release() }
        }

        if (isStopped) {
            youtubeDlEngine.destroyProcess(processId)
            val latest = downloadDao.getById(downloadId)
            if (latest?.status == DownloadStatus.PAUSED.name) {
                lastDbProgress?.let { snap ->
                    val est = when {
                        snap.downloadedBytes >= 0L -> snap.downloadedBytes
                        entity.estimatedBytes > 0L ->
                            ((snap.percent / 100f) * entity.estimatedBytes).roundToLong()
                        else -> latest.downloadedBytes
                    }
                    downloadDao.updateProgress(
                        id = downloadId,
                        progress = maxOf(snap.percent, latest.progressPercent),
                        downloadedBytes = maxOf(est, latest.downloadedBytes),
                        speedText = "",
                        etaSeconds = -1L,
                        status = DownloadStatus.PAUSED.name,
                    )
                }
                showPausedNotification(notifId, downloadId, entity.title)
            }
            return Result.success()
        }

        // Persist final progress snapshot
        lastDbProgress?.let { snap ->
            val est = when {
                snap.downloadedBytes >= 0L -> snap.downloadedBytes
                entity.estimatedBytes > 0L ->
                    ((snap.percent / 100f) * entity.estimatedBytes).roundToLong()
                else -> 0L
            }
            downloadDao.updateProgress(
                id = downloadId,
                progress = snap.percent,
                downloadedBytes = est,
                speedText = snap.speedText,
                etaSeconds = snap.etaSeconds,
                status = DownloadStatus.DOWNLOADING.name,
            )
        }

        return downloadResult.fold(
            onSuccess = { downloadedFile ->
                val destinationMode = runCatching {
                    DownloadDestinationMode.valueOf(entity.destinationMode)
                }.getOrDefault(prefs.downloadDestinationMode)
                val targetTreeUri = entity.customTreeUri ?: prefs.customDownloadTreeUri.ifBlank { null }

                val saveRes = mediaStoreSaver.saveFileToDestination(
                    sourceFile = downloadedFile,
                    desiredTitle = entity.title,
                    isAudioOnly = entity.isAudioOnly,
                    destinationMode = destinationMode,
                    customTreeUri = targetTreeUri,
                )
                saveRes.fold(
                    onSuccess = { saved ->
                        tempDir.deleteRecursively()
                        dataUsageRepository.addDownloadedBytes(saved.bytes)
                        diagnosticLogger.log("DOWNLOAD", "Concluído (#$downloadId, ${saved.bytes} bytes)")
                        downloadDao.markCompleted(
                            id = downloadId,
                            mediaUri = saved.uri.toString(),
                            finalBytes = saved.bytes,
                        )
                        showCompletedNotification(
                            notifId = notifId,
                            title = entity.title,
                            fallbackUsed = saved.usedFallbackToDefault,
                        )
                        Result.success()
                    },
                    onFailure = { err ->
                        diagnosticLogger.log("DOWNLOAD_ERRO", "Salvar arquivo (#$downloadId): ${err.localizedMessage.orEmpty()}")
                        downloadDao.updateStatus(
                            downloadId,
                            DownloadStatus.ERROR.name,
                            err.localizedMessage ?: "Erro ao salvar arquivo",
                        )
                        Result.failure()
                    },
                )
            },
            onFailure = { err ->
                val current = downloadDao.getById(downloadId)
                if (current == null) {
                    tempDir.deleteRecursively()
                    return Result.success()
                }
                if (current.status == DownloadStatus.PAUSED.name) {
                    showPausedNotification(notifId, downloadId, entity.title)
                    return Result.success()
                }
                val rawMsg = err.localizedMessage.orEmpty()
                val isNetworkIssue = err !is RemoteUnreachableException && (
                    !networkMonitor.isConnected() ||
                        com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(err) ||
                        rawMsg.contains("network", true) ||
                        rawMsg.contains("timed out", true) ||
                        rawMsg.contains("unable to resolve", true) ||
                        rawMsg.contains("connection reset", true)
                    )

                if (isNetworkIssue) {
                    diagnosticLogger.log("DOWNLOAD_AVISO", "Pausado por rede instável (#$downloadId): $rawMsg")
                    val snap = lastDbProgress
                    if (snap != null) {
                        val est = when {
                            snap.downloadedBytes >= 0L -> snap.downloadedBytes
                            entity.estimatedBytes > 0L ->
                                ((snap.percent / 100f) * entity.estimatedBytes).roundToLong()
                            else -> current.downloadedBytes
                        }
                        downloadDao.updateProgress(
                            id = downloadId,
                            progress = maxOf(snap.percent, current.progressPercent),
                            downloadedBytes = maxOf(est, current.downloadedBytes),
                            speedText = "",
                            etaSeconds = -1L,
                            status = DownloadStatus.PAUSED.name,
                        )
                    }
                    downloadDao.updateStatus(
                        downloadId,
                        DownloadStatus.PAUSED.name,
                        "Pausado: rede instável ou sem internet. Toque em retomar para continuar.",
                    )
                    showPausedNotification(notifId, downloadId, entity.title)
                    Result.success()
                } else {
                    diagnosticLogger.log("DOWNLOAD_ERRO", "#$downloadId (${entity.url}) -> $rawMsg")
                    val humanMsg = if (err is RemoteUnreachableException) {
                        err.localizedMessage ?: "Servidor externo indisponível."
                    } else {
                        MetadataParser.classifyError(entity.url, rawMsg)
                    }
                    downloadDao.updateStatus(
                        downloadId,
                        DownloadStatus.ERROR.name,
                        humanMsg.take(220),
                    )
                    showErrorNotification(notifId, entity.title)
                    Result.failure()
                }
            },
        )
    }

    @Volatile
    private var lastDbProgress: com.example.data.engine.DownloadProgressSnapshot? = null

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val downloadId = inputData.getLong(DownloadWorkConstants.KEY_DOWNLOAD_ID, -1L)
            .coerceAtLeast(1L)
        return createForegroundInfo(
            notifId = notificationIdFor(downloadId),
            downloadId = downloadId,
            title = "Baixando vídeo…",
            progress = 0,
            detail = "Em segundo plano",
        )
    }

    private fun createForegroundInfo(
        notifId: Int,
        downloadId: Long,
        title: String,
        progress: Int,
        detail: String,
    ): ForegroundInfo {
        val notification = buildActiveNotification(downloadId, title, progress, detail)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    private fun updateProgressNotification(
        notifId: Int,
        downloadId: Long,
        title: String,
        progress: Int,
        detail: String,
    ) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.notify(notifId, buildActiveNotification(downloadId, title, progress, detail))
        }
    }

    private fun buildActiveNotification(
        downloadId: Long,
        title: String,
        progress: Int,
        detail: String,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            appContext,
            downloadId.toInt(),
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = actionPendingIntent(DownloadServiceConstants.ACTION_PAUSE, downloadId, 1)
        val cancelIntent = actionPendingIntent(DownloadServiceConstants.ACTION_CANCEL, downloadId, 2)

        return NotificationCompat.Builder(appContext, DownloadServiceConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { "Baixando vídeo…" })
            .setContentText(detail)
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, appContext.getString(R.string.queue_pause), pauseIntent)
            .addAction(0, appContext.getString(R.string.btn_cancel), cancelIntent)
            .build()
    }

    private fun showPausedNotification(notifId: Int, downloadId: Long, title: String) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val resumeIntent = actionPendingIntent(DownloadServiceConstants.ACTION_RESUME, downloadId, 3)
        val cancelIntent = actionPendingIntent(DownloadServiceConstants.ACTION_CANCEL, downloadId, 4)

        val notif = NotificationCompat.Builder(appContext, DownloadServiceConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle(title)
            .setContentText("Download pausado • toque em Retomar")
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .addAction(0, appContext.getString(R.string.queue_resume), resumeIntent)
            .addAction(0, appContext.getString(R.string.btn_cancel), cancelIntent)
            .build()
        manager.notify(notifId, notif)
    }

    private fun showCompletedNotification(
        notifId: Int,
        title: String,
        fallbackUsed: Boolean = false,
    ) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val contentText = if (fallbackUsed) {
            "$title (salvo em Movies/BaixaJá — pasta personalizada indisponível)"
        } else {
            title
        }
        val notif = NotificationCompat.Builder(appContext, DownloadServiceConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Concluído")
            .setContentText(contentText)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        manager.notify(notifId, notif)
    }

    private fun showErrorNotification(notifId: Int, title: String) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val notif = NotificationCompat.Builder(appContext, DownloadServiceConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Falha no download")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        manager.notify(notifId, notif)
    }

    private fun actionPendingIntent(action: String, downloadId: Long, salt: Int): PendingIntent {
        val intent = Intent(appContext, DownloadActionReceiver::class.java).apply {
            this.action = action
            putExtra(DownloadServiceConstants.EXTRA_DOWNLOAD_ID, downloadId)
        }
        val reqCode = ((downloadId * 10) + salt).toInt()
        return PendingIntent.getBroadcast(
            appContext,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private suspend fun runRemoteDownload(
        baseUrl: String,
        apiKey: String,
        processId: String,
        entity: com.example.data.local.entity.DownloadEntity,
        outputDir: File,
        isYouTube: Boolean,
        concurrentFragments: Int,
        allowLocalFallback: Boolean = true,
        onProgress: (com.example.data.engine.DownloadProgressSnapshot) -> Unit,
    ): kotlin.Result<File> {
        val cookiesText = cookieStoreHelper.getCookiesFilePathOrNull()?.let { path ->
            runCatching { File(path).readText(Charsets.UTF_8) }.getOrNull()
        }
        val startRes = remoteServerClient.startDownload(
            baseUrl = baseUrl,
            apiKey = apiKey,
            videoUrl = entity.url,
            formatSelector = entity.formatSelector,
            isAudioOnly = entity.isAudioOnly,
            title = entity.title,
            cookiesText = cookiesText,
        )
        val jobId = startRes.getOrElse { err ->
            if (allowLocalFallback && networkMonitor.isConnected() && !isStopped && !youtubeDlEngine.isNonRetryableError(err.message)) {
                return runLocalFallback(processId, entity, outputDir, isYouTube, concurrentFragments, onProgress)
            }
            return kotlin.Result.failure(err)
        }

        try {
            while (!isStopped) {
                val status = remoteServerClient.getDownloadStatus(baseUrl, apiKey, jobId)
                    .getOrElse { return kotlin.Result.failure(it) }
                when (status.status) {
                    "ready" -> {
                        val fallbackExt = if (entity.isAudioOnly) "mp3" else "mp4"
                        val fallbackName = status.filename.ifBlank {
                            "${entity.title.ifBlank { "video" }}.$fallbackExt"
                        }
                        onProgress(
                            com.example.data.engine.DownloadProgressSnapshot(
                                percent = 0f,
                                etaSeconds = -1L,
                                speedText = "Transferindo para o celular…",
                            ),
                        )
                        val fileRes = remoteServerClient.downloadResultFile(
                            baseUrl = baseUrl,
                            apiKey = apiKey,
                            jobId = jobId,
                            outputDir = outputDir,
                            fallbackFilename = fallbackName,
                            expectedBytes = status.filesize,
                            isCancelled = { isStopped },
                            onProgress = onProgress,
                        )
                        remoteServerClient.cancelJob(baseUrl, apiKey, jobId)
                        return fileRes
                    }
                    "error" -> {
                        remoteServerClient.cancelJob(baseUrl, apiKey, jobId)
                        if (allowLocalFallback && networkMonitor.isConnected() && !isStopped && !youtubeDlEngine.isNonRetryableError(status.error)) {
                            return runLocalFallback(processId, entity, outputDir, isYouTube, concurrentFragments, onProgress)
                        }
                        return kotlin.Result.failure(
                            IllegalStateException(status.error.ifBlank { "Falha ao baixar no servidor." }),
                        )
                    }
                    "processing" -> {
                        onProgress(
                            com.example.data.engine.DownloadProgressSnapshot(
                                percent = 99f,
                                etaSeconds = -1L,
                                speedText = "Servidor processando…",
                            ),
                        )
                    }
                    else -> {
                        val speedLabel = status.speed.ifBlank { "Servidor preparando…" }
                        onProgress(
                            com.example.data.engine.DownloadProgressSnapshot(
                                percent = status.progress,
                                etaSeconds = status.etaSeconds,
                                speedText = "Servidor: $speedLabel",
                            ),
                        )
                    }
                }
                kotlinx.coroutines.delay(1_200L)
            }
            remoteServerClient.cancelJob(baseUrl, apiKey, jobId)
            return kotlin.Result.failure(IllegalStateException("Download interrompido."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            remoteServerClient.cancelJob(baseUrl, apiKey, jobId)
            throw e
        }
    }

    private suspend fun runHybridDownload(
        baseUrl: String,
        apiKey: String,
        processId: String,
        entity: com.example.data.local.entity.DownloadEntity,
        outputDir: File,
        isYouTube: Boolean,
        concurrentFragments: Int,
        onProgress: (com.example.data.engine.DownloadProgressSnapshot) -> Unit,
    ): kotlin.Result<File> {
        var refreshedOnce = false
        var previousPlanSignature: String? = null
        var cachedRawJson: String? = metadataInfoCache.getFresh(entity.url)?.infoJsonFile?.let { file ->
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
        }

        val cookiesText = cookieStoreHelper.getCookiesFilePathOrNull()?.let { path ->
            runCatching { File(path).readText(Charsets.UTF_8) }.getOrNull()
        }

        suspend fun fetchFreshMetadataJson(): kotlin.Result<String> {
            val savedPct = entity.progressPercent.coerceIn(0f, 99f)
            onProgress(
                com.example.data.engine.DownloadProgressSnapshot(
                    percent = savedPct,
                    etaSeconds = -1L,
                    speedText = if (isYouTube) "Atualizando link do vídeo…" else "Analisando link no servidor…",
                    downloadedBytes = entity.downloadedBytes,
                    totalBytes = entity.estimatedBytes,
                ),
            )
            if (isYouTube) {
                val fastRes = innertubeFallback.fetchMetadataAndRawJson(url = entity.url, fastMode = true)
                    .map { it.second }
                if (fastRes.isSuccess) {
                    fastRes.onSuccess { rawJson ->
                        metadataInfoCache.put(url = entity.url, rawJson = rawJson, extractorArgs = null)
                    }
                    return fastRes
                }
            } else if (socialDirectFallback.isPublicTelegramPostUrl(entity.url)) {
                val tgRes = socialDirectFallback.fetchTelegramMetadataAndRawJson(entity.url)
                    .map { it.second }
                if (tgRes.isSuccess) {
                    tgRes.onSuccess { rawJson ->
                        metadataInfoCache.put(url = entity.url, rawJson = rawJson, extractorArgs = null)
                    }
                    return tgRes
                }
            } else if (socialDirectFallback.isTikTokUrl(entity.url)) {
                val ttRes = socialDirectFallback.fetchTikTokMetadataAndRawJson(entity.url)
                    .map { it.second }
                if (ttRes.isSuccess) {
                    ttRes.onSuccess { rawJson ->
                        metadataInfoCache.put(url = entity.url, rawJson = rawJson, extractorArgs = null)
                    }
                    return ttRes
                }
            }
            val res = remoteServerClient.analyze(
                baseUrl = baseUrl,
                apiKey = apiKey,
                videoUrl = entity.url,
                cookiesText = cookiesText,
            )
            res.onSuccess { rawJson ->
                metadataInfoCache.put(url = entity.url, rawJson = rawJson, extractorArgs = null)
            }
            return res
        }

        while (true) {
            val rawJson = cachedRawJson ?: fetchFreshMetadataJson().getOrElse { err ->
                if (!networkMonitor.isConnected() || isStopped) {
                    return kotlin.Result.failure(err)
                }
                // Server unreachable/sleeping/errored — fall back cleanly to local engine.
                return runLocalFallback(processId, entity, outputDir, isYouTube, concurrentFragments, onProgress)
            }

            val plan = DirectStreamResolver.resolve(
                rawJson = rawJson,
                formatSelector = entity.formatSelector,
                isAudioOnly = entity.isAudioOnly,
            )
            val currentPlanSignature = when (plan) {
                is DirectStreamPlan.Single -> "single:${plan.target.formatId}:${plan.target.ext}"
                is DirectStreamPlan.Muxed ->
                    "mux:${plan.video.formatId}:${plan.video.ext}+${plan.audio.formatId}:${plan.audio.ext}"
                is DirectStreamPlan.Unsupported -> null
            }
            if (previousPlanSignature != null && currentPlanSignature != null && currentPlanSignature != previousPlanSignature) {
                // Format changed after link refresh: avoid appending incompatible bytes to old .part files.
                clearDirectTempFiles(outputDir, entity.id)
            }
            previousPlanSignature = currentPlanSignature

            val directRes: kotlin.Result<File> = when (plan) {
                is DirectStreamPlan.Single -> {
                    val outExt = plan.target.ext.lowercase().ifBlank { if (entity.isAudioOnly) "m4a" else "mp4" }
                    val targetFile = File(outputDir, "direct_${entity.id}.$outExt")
                    directStreamDownloader.downloadToFile(
                        target = plan.target,
                        outputFile = targetFile,
                        isCancelled = { isStopped },
                        onByteProgress = { downloaded, total, speedBps, etaSec ->
                            val pct = if (total > 0L) ((downloaded * 100f) / total).coerceIn(0f, 100f) else 0f
                            val speedLabel = directStreamDownloader.formatSpeed(speedBps)
                            onProgress(
                                com.example.data.engine.DownloadProgressSnapshot(
                                    percent = pct,
                                    etaSeconds = etaSec,
                                    speedText = if (speedLabel.isNotBlank()) "Direto • $speedLabel" else "Download direto…",
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                ),
                            )
                        },
                    )
                }
                is DirectStreamPlan.Muxed -> {
                    val videoFile = File(outputDir, "direct_${entity.id}_v.${plan.video.ext}")
                    val audioFile = File(outputDir, "direct_${entity.id}_a.${plan.audio.ext}")
                    val mergedFile = File(outputDir, "direct_${entity.id}_merged.${plan.outputExt}")
                    val videoExpected = plan.video.expectedBytes.coerceAtLeast(0L)
                    val audioExpected = plan.audio.expectedBytes.coerceAtLeast(0L)
                    val combinedExpected = (videoExpected + audioExpected).coerceAtLeast(0L)

                    val videoAlreadyComplete = videoFile.exists() &&
                        videoFile.length() > 0L &&
                        !File(outputDir, "${videoFile.name}.part").exists()
                    val videoRes = if (videoAlreadyComplete) {
                        kotlin.Result.success(videoFile)
                    } else {
                        directStreamDownloader.downloadToFile(
                            target = plan.video,
                            outputFile = videoFile,
                            isCancelled = { isStopped },
                            onByteProgress = { downloaded, total, speedBps, etaSec ->
                                val vTotal = total.coerceAtLeast(videoExpected)
                                val overallTotal = if (combinedExpected > 0L) maxOf(combinedExpected, vTotal) else vTotal
                                val pct = if (overallTotal > 0L) {
                                    ((downloaded * 96f) / overallTotal).coerceIn(0f, 78f)
                                } else {
                                    0f
                                }
                                val speedLabel = directStreamDownloader.formatSpeed(speedBps)
                                onProgress(
                                    com.example.data.engine.DownloadProgressSnapshot(
                                        percent = pct,
                                        etaSeconds = etaSec,
                                        speedText = if (speedLabel.isNotBlank()) "Vídeo • $speedLabel" else "Baixando vídeo…",
                                        downloadedBytes = downloaded,
                                        totalBytes = overallTotal,
                                    ),
                                )
                            },
                        )
                    }
                    if (videoRes.isFailure) {
                        videoRes
                    } else {
                        val vDoneBytes = videoFile.length()
                        val audioRes = directStreamDownloader.downloadToFile(
                            target = plan.audio,
                            outputFile = audioFile,
                            isCancelled = { isStopped },
                            onByteProgress = { downloaded, total, speedBps, etaSec ->
                                val grandTotal = vDoneBytes + total.coerceAtLeast(audioExpected)
                                val grandDone = vDoneBytes + downloaded
                                val pct = if (grandTotal > 0L) {
                                    ((grandDone * 96f) / grandTotal).coerceIn(0f, 96f)
                                } else {
                                    80f
                                }
                                val speedLabel = directStreamDownloader.formatSpeed(speedBps)
                                onProgress(
                                    com.example.data.engine.DownloadProgressSnapshot(
                                        percent = pct,
                                        etaSeconds = etaSec,
                                        speedText = if (speedLabel.isNotBlank()) "Áudio • $speedLabel" else "Baixando áudio…",
                                        downloadedBytes = grandDone,
                                        totalBytes = grandTotal,
                                    ),
                                )
                            },
                        )
                        if (audioRes.isFailure) {
                            audioRes
                        } else {
                            onProgress(
                                com.example.data.engine.DownloadProgressSnapshot(
                                    percent = 97f,
                                    etaSeconds = -1L,
                                    speedText = "Unindo vídeo e áudio (sem perder qualidade)…",
                                    downloadedBytes = videoFile.length() + audioFile.length(),
                                    totalBytes = videoFile.length() + audioFile.length(),
                                ),
                            )
                            val remuxRes = youtubeDlEngine.remuxVideoAndAudio(videoFile, audioFile, mergedFile)
                            if (remuxRes.isSuccess) {
                                runCatching { videoFile.delete() }
                                runCatching { audioFile.delete() }
                                remuxRes
                            } else {
                                // Remux failed (never silently downgrade HD to 360p combinedFallback):
                                // clean temp parts and let Hybrid fall through cleanly to yt-dlp local merge.
                                runCatching { videoFile.delete() }
                                runCatching { audioFile.delete() }
                                val fallback = plan.combinedFallback
                                if (fallback != null && fallback.height >= plan.video.height && !isStopped) {
                                    val fbFile = File(outputDir, "direct_${entity.id}_fb.${fallback.ext}")
                                    directStreamDownloader.downloadToFile(
                                        target = fallback,
                                        outputFile = fbFile,
                                        isCancelled = { isStopped },
                                        onByteProgress = { downloaded, total, speedBps, etaSec ->
                                            val pct = if (total > 0L) ((downloaded * 100f) / total).coerceIn(0f, 100f) else 0f
                                            val speedLabel = directStreamDownloader.formatSpeed(speedBps)
                                            onProgress(
                                                com.example.data.engine.DownloadProgressSnapshot(
                                                    percent = pct,
                                                    etaSeconds = etaSec,
                                                    speedText = if (speedLabel.isNotBlank()) "Direto • $speedLabel" else "Baixando stream direto…",
                                                    downloadedBytes = downloaded,
                                                    totalBytes = total,
                                                ),
                                            )
                                        },
                                    )
                                } else {
                                    remuxRes
                                }
                            }
                        }
                    }
                }
                is DirectStreamPlan.Unsupported -> {
                    kotlin.Result.failure(IllegalStateException(plan.reason))
                }
            }

            if (directRes.isSuccess) return directRes

            val err = directRes.exceptionOrNull()
            if (isStopped || err is kotlinx.coroutines.CancellationException) {
                return directRes
            }
            if (!networkMonitor.isConnected() || com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(err)) {
                return directRes
            }
            if (err is HttpExpiredException && !refreshedOnce) {
                refreshedOnce = true
                metadataInfoCache.invalidate(entity.url)
                cachedRawJson = null
                // Preserve .part files so the refreshed URL resumes via HTTP Range from the saved byte offset.
                continue
            }
            // Stream may be IP-locked to the server (common on YouTube 403), HLS/DASH, or require yt-dlp.
            clearDirectTempFiles(outputDir, entity.id)
            val localRes = runLocalFallback(processId, entity, outputDir, isYouTube, concurrentFragments, onProgress)
            if (localRes.isSuccess || isStopped || !networkMonitor.isConnected() ||
                com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(localRes.exceptionOrNull())
            ) {
                return localRes
            }
            val localErr = localRes.exceptionOrNull()
            if (isYouTube && !youtubeDlEngine.isNonRetryableError(localErr?.message)) {
                onProgress(
                    com.example.data.engine.DownloadProgressSnapshot(
                        percent = entity.progressPercent.coerceIn(0f, 99f),
                        etaSeconds = -1L,
                        speedText = "Alternando para download pelo servidor…",
                        downloadedBytes = entity.downloadedBytes,
                        totalBytes = entity.estimatedBytes,
                    ),
                )
                val remoteRes = runRemoteDownload(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    processId = processId,
                    entity = entity,
                    outputDir = outputDir,
                    isYouTube = true,
                    concurrentFragments = concurrentFragments,
                    allowLocalFallback = false,
                    onProgress = onProgress,
                )
                return if (remoteRes.isSuccess) remoteRes else localRes
            }
            return localRes
        }
    }

    private suspend fun runLocalFallback(
        processId: String,
        entity: com.example.data.local.entity.DownloadEntity,
        outputDir: File,
        isYouTube: Boolean,
        concurrentFragments: Int,
        onProgress: (com.example.data.engine.DownloadProgressSnapshot) -> Unit,
    ): kotlin.Result<File> {
        onProgress(
            com.example.data.engine.DownloadProgressSnapshot(
                percent = entity.progressPercent.coerceIn(0f, 99f),
                etaSeconds = -1L,
                speedText = "Alternando para motor interno…",
                downloadedBytes = entity.downloadedBytes,
                totalBytes = entity.estimatedBytes,
            ),
        )
        return runLocalDownload(
            processId = processId,
            entity = entity,
            outputDir = outputDir,
            isYouTube = isYouTube,
            concurrentFragments = concurrentFragments,
            cachedInfo = null,
            onProgress = onProgress,
        )
    }

    private suspend fun runLocalDownload(
        processId: String,
        entity: com.example.data.local.entity.DownloadEntity,
        outputDir: File,
        isYouTube: Boolean,
        concurrentFragments: Int,
        cachedInfo: com.example.data.engine.CachedInfoEntry?,
        onProgress: (com.example.data.engine.DownloadProgressSnapshot) -> Unit,
    ): kotlin.Result<File> {
        val initialAttempt = youtubeDlEngine.downloadMedia(
            processId = processId,
            url = entity.url,
            outputDir = outputDir,
            formatSelector = entity.formatSelector,
            isAudioOnly = entity.isAudioOnly,
            concurrentFragments = concurrentFragments,
            allowFfmpegPostProcess = null,
            extractorArgs = cachedInfo?.extractorArgs,
            infoJsonFile = cachedInfo?.infoJsonFile,
            useCookies = if (isYouTube) {
                cachedInfo == null &&
                    youtubeDlEngine.hasSavedCookies() &&
                    youtubeDlEngine.lastWinningYouTubeUsesCookies()
            } else {
                true
            },
            forceIpv4 = false,
            onProgress = onProgress,
        )

        if (initialAttempt.isFailure && !isStopped) {
            val errMsg = initialAttempt.exceptionOrNull()?.message.orEmpty().lowercase()
            val usedCache = cachedInfo != null
            val isFfmpegIssue = "ffmpeg" in errMsg || "ffprobe" in errMsg ||
                "postprocessing" in errMsg || "audio conversion" in errMsg

            return when {
                isFfmpegIssue -> {
                    // First retry preserving the exact HD format into MKV (handles VP9/AV1+Opus merges).
                    val mkvRetry = if (!entity.isAudioOnly && youtubeDlEngine.isFfmpegReady()) {
                        youtubeDlEngine.downloadMedia(
                            processId = processId,
                            url = entity.url,
                            outputDir = outputDir,
                            formatSelector = entity.formatSelector,
                            isAudioOnly = false,
                            concurrentFragments = concurrentFragments,
                            allowFfmpegPostProcess = true,
                            extractorArgs = cachedInfo?.extractorArgs,
                            infoJsonFile = null,
                            useCookies = !isYouTube || youtubeDlEngine.lastWinningYouTubeUsesCookies(),
                            forceIpv4 = false,
                            mergeOutputFormat = "mkv",
                            onProgress = onProgress,
                        )
                    } else {
                        null
                    }
                    if (mkvRetry != null && mkvRetry.isSuccess) {
                        mkvRetry
                    } else {
                        youtubeDlEngine.downloadMedia(
                            processId = processId,
                            url = entity.url,
                            outputDir = outputDir,
                            formatSelector = if (entity.isAudioOnly) "bestaudio[ext=m4a]/bestaudio/best" else "best[ext=mp4]/best",
                            isAudioOnly = entity.isAudioOnly,
                            concurrentFragments = concurrentFragments,
                            allowFfmpegPostProcess = false,
                            extractorArgs = cachedInfo?.extractorArgs,
                            infoJsonFile = null,
                            useCookies = !isYouTube,
                            forceIpv4 = false,
                            onProgress = onProgress,
                        )
                    }
                }
                isYouTube && !youtubeDlEngine.isNonRetryableError(errMsg) -> {
                    if (usedCache) {
                        metadataInfoCache.invalidate(entity.url)
                    }
                    var saw403 = youtubeDlEngine.isHttp403Error(errMsg)
                    var sawFormatMissing = "requested format" in errMsg || "format is not available" in errMsg
                    if (saw403 || sawFormatMissing) {
                        clearPartialFiles(outputDir)
                    }
                    val heightMatch = Regex("""(\d{3,4})p""").find(entity.formatLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    val adaptiveSelector = when {
                        entity.isAudioOnly -> "bestaudio/best"
                        heightMatch != null && heightMatch in 144..4320 ->
                            "bestvideo[height<=$heightMatch]+bestaudio/best[height<=$heightMatch]/best"
                        else -> "bestvideo+bestaudio/best"
                    }
                    val chain = youtubeDlEngine.buildYouTubeAttemptChain(
                        preferredExtractorArgs = cachedInfo?.extractorArgs,
                    )
                    var lastAttemptResult: kotlin.Result<File> = initialAttempt
                    for (spec in chain) {
                        if (isStopped) break
                        val selectorToUse = if (sawFormatMissing && !entity.isAudioOnly) {
                            adaptiveSelector
                        } else {
                            entity.formatSelector
                        }
                        val attemptRes = youtubeDlEngine.downloadMedia(
                            processId = processId,
                            url = entity.url,
                            outputDir = outputDir,
                            formatSelector = selectorToUse,
                            isAudioOnly = entity.isAudioOnly,
                            concurrentFragments = concurrentFragments,
                            allowFfmpegPostProcess = null,
                            extractorArgs = spec.extractorArgs,
                            infoJsonFile = null,
                            useCookies = spec.useCookies,
                            forceIpv4 = spec.forceIpv4,
                            disableChunkSize = saw403,
                            onProgress = onProgress,
                        )
                        lastAttemptResult = attemptRes
                        if (attemptRes.isSuccess) break
                        val nextErr = attemptRes.exceptionOrNull()?.message.orEmpty()
                        val nextLower = nextErr.lowercase()
                        if (youtubeDlEngine.isHttp403Error(nextErr)) {
                            saw403 = true
                            clearPartialFiles(outputDir)
                        }
                        if ("requested format" in nextLower || "format is not available" in nextLower) {
                            sawFormatMissing = true
                            clearPartialFiles(outputDir)
                        }
                        if (youtubeDlEngine.isNonRetryableError(nextErr)) break
                    }
                    // Final retry with resolution-matched selector + chunk-free single connection when 403/format mismatch persisted on explicit format_id.
                    if (lastAttemptResult.isFailure && !isStopped && !entity.isAudioOnly &&
                        entity.formatSelector != adaptiveSelector &&
                        (saw403 || sawFormatMissing)
                    ) {
                        val fallbackClients = buildList {
                            add("youtube:player_client=android_vr" to false)
                            add("youtube:player_client=ios" to false)
                            if (youtubeDlEngine.hasSavedCookies()) {
                                add("youtube:player_client=web_safari,mweb,web" to true)
                            }
                        }
                        for ((fbArgs, fbCookies) in fallbackClients) {
                            if (isStopped) break
                            clearPartialFiles(outputDir)
                            val adaptiveRetry = youtubeDlEngine.downloadMedia(
                                processId = processId,
                                url = entity.url,
                                outputDir = outputDir,
                                formatSelector = adaptiveSelector,
                                isAudioOnly = false,
                                concurrentFragments = 1,
                                allowFfmpegPostProcess = null,
                                extractorArgs = fbArgs,
                                infoJsonFile = null,
                                useCookies = fbCookies,
                                forceIpv4 = false,
                                disableChunkSize = true,
                                onProgress = onProgress,
                            )
                            lastAttemptResult = adaptiveRetry
                            if (adaptiveRetry.isSuccess) break
                            if (youtubeDlEngine.isNonRetryableError(adaptiveRetry.exceptionOrNull()?.message)) break
                        }
                    }
                    lastAttemptResult
                }
                usedCache -> {
                    metadataInfoCache.invalidate(entity.url)
                    youtubeDlEngine.downloadMedia(
                        processId = processId,
                        url = entity.url,
                        outputDir = outputDir,
                        formatSelector = entity.formatSelector,
                        isAudioOnly = entity.isAudioOnly,
                        concurrentFragments = concurrentFragments,
                        allowFfmpegPostProcess = null,
                        extractorArgs = cachedInfo?.extractorArgs,
                        infoJsonFile = null,
                        useCookies = !isYouTube,
                        forceIpv4 = false,
                        onProgress = onProgress,
                    )
                }
                else -> initialAttempt
            }
        }
        return initialAttempt
    }

    private fun clearPartialFiles(outputDir: File) {
        outputDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".part") || file.name.endsWith(".ytdl"))) {
                runCatching { file.delete() }
            }
        }
    }

    private fun clearDirectTempFiles(outputDir: File, downloadId: Long) {
        val prefix = "direct_${downloadId}"
        outputDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        fun notificationIdFor(downloadId: Long): Int = (20_000L + downloadId).toInt()
    }
}
