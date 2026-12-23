package com.example.service

import android.app.ActivityManager
import android.content.Context
import com.example.data.engine.FormatSizeProber
import com.example.data.engine.MetadataInfoCache
import com.example.data.engine.RemoteServerClient
import com.example.data.engine.RemoteUnreachableException
import com.example.data.engine.SocialDirectFallback
import com.example.data.engine.YouTubeInnertubeFallback
import com.example.data.engine.YoutubeDlEngine
import com.example.data.local.dao.AnalyzedVideoDao
import com.example.data.local.entity.AnalyzedVideoEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.util.CookieStoreHelper
import com.example.data.util.NetworkMonitor
import com.example.domain.model.VideoMetadata
import com.example.domain.util.MetadataParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AnalysisStatus {
    data object Queued : AnalysisStatus
    data object Analyzing : AnalysisStatus
    data class Ready(val metadata: VideoMetadata) : AnalysisStatus
    data class Paused(val reason: String) : AnalysisStatus
    data class Error(val message: String) : AnalysisStatus
}

data class AnalysisTask(
    val id: String,
    val url: String,
    val status: AnalysisStatus = AnalysisStatus.Queued,
    val titleHint: String = "",
    val authorHint: String = "",
    val sourceSiteHint: String = "",
    val thumbnailHint: String = "",
    val durationSecondsHint: Long = 0L,
    val formatCountHint: Int = 0,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null,
) {
    val isActive: Boolean
        get() = status is AnalysisStatus.Queued || status is AnalysisStatus.Analyzing

    val isStoppedOrError: Boolean
        get() = status is AnalysisStatus.Paused || status is AnalysisStatus.Error

    val isFinished: Boolean
        get() = status is AnalysisStatus.Ready || status is AnalysisStatus.Error || status is AnalysisStatus.Paused

    val displayTitle: String
        get() = when (val s = status) {
            is AnalysisStatus.Ready -> s.metadata.title.ifBlank { titleHint.ifBlank { shortUrl(url) } }
            else -> titleHint.ifBlank { shortUrl(url) }
        }

    val displayThumb: String
        get() = when (val s = status) {
            is AnalysisStatus.Ready -> s.metadata.thumbnailUrl.ifBlank { thumbnailHint }
            else -> thumbnailHint
        }

    private fun shortUrl(raw: String): String =
        raw.removePrefix("https://").removePrefix("http://").removePrefix("www.")
}

@Singleton
class MetadataAnalysisManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val analyzedVideoDao: AnalyzedVideoDao,
    private val youtubeDlEngine: YoutubeDlEngine,
    private val remoteServerClient: RemoteServerClient,
    private val metadataInfoCache: MetadataInfoCache,
    private val formatSizeProber: FormatSizeProber,
    private val innertubeFallback: YouTubeInnertubeFallback,
    private val socialDirectFallback: SocialDirectFallback,
    private val preferencesRepository: UserPreferencesRepository,
    private val cookieStoreHelper: CookieStoreHelper,
    private val networkMonitor: NetworkMonitor,
    private val diagnosticLogger: com.example.data.util.DiagnosticLogger,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Automatically tune concurrency for low-RAM devices (e.g. Redmi A5) to avoid OS process kills.
    private val maxParallelAnalyses: Int = computeSafeParallelLimit(context)
    private val concurrencySemaphore = Semaphore(permits = maxParallelAnalyses)
    // Pace YouTube requests to 1 at a time with a brief gap so batch analyses don't trigger IP bot checks.
    private val youtubeSemaphore = Semaphore(permits = 1)
    @Volatile
    private var lastYouTubeRequestMs: Long = 0L
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val recoveredOnce = AtomicBoolean(false)

    val analyses: StateFlow<List<AnalysisTask>> = analyzedVideoDao.observeAll()
        .map { entities -> entities.map { it.toTask() } }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList(),
        )

    fun recoverInterruptedOnLaunch() {
        if (!recoveredOnce.compareAndSet(false, true)) return
        scope.launch {
            analyzedVideoDao.markInterruptedAsPaused(
                message = INTERRUPTED_MESSAGE,
            )
        }
    }

    fun startAnalysis(url: String, forceReload: Boolean = false): String {
        val cleanUrl = url.trim()
        require(cleanUrl.isNotBlank()) { "URL vazia" }

        val existingSameUrl = analyses.value.firstOrNull {
            it.url == cleanUrl && (it.isActive || it.status is AnalysisStatus.Ready)
        }
        if (existingSameUrl != null) {
            val cachedMeta = (existingSameUrl.status as? AnalysisStatus.Ready)?.metadata
            val maxCachedHeight = cachedMeta?.formatOptions
                ?.filter { !it.isSpecialPreset && !it.isAudioOnly }
                ?.maxOfOrNull { it.height }
                ?: 0
            val isStaleLowResYouTube = cachedMeta != null &&
                youtubeDlEngine.isYouTubeUrl(cleanUrl) &&
                !cachedMeta.isPlaylist &&
                maxCachedHeight <= 360
            if ((forceReload || isStaleLowResYouTube) && !existingSameUrl.isActive) {
                retryAnalysis(existingSameUrl.id)
            }
            return existingSameUrl.id
        }

        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        scope.launch {
            analyzedVideoDao.upsert(
                AnalyzedVideoEntity(
                    id = id,
                    url = cleanUrl,
                    status = STATUS_QUEUED,
                    createdAtMs = now,
                    updatedAtMs = now,
                ),
            )
            launchTask(id, cleanUrl)
        }
        return id
    }

    fun startBatchAnalysis(urls: List<String>): List<String> {
        return urls
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .map { startAnalysis(it, forceReload = false) }
    }

    fun retryAnalysis(id: String) {
        scope.launch {
            val existing = analyzedVideoDao.getById(id) ?: return@launch
            cancelJobOnly(id)
            analyzedVideoDao.updateStatus(
                id = id,
                status = STATUS_QUEUED,
                errorMessage = null,
            )
            launchTask(id, existing.url)
        }
    }

    fun resumeAllStopped() {
        scope.launch {
            val stopped = analyzedVideoDao.getStoppedOrFailed()
            stopped.forEach { entity ->
                if (!activeJobs.containsKey(entity.id)) {
                    analyzedVideoDao.updateStatus(
                        id = entity.id,
                        status = STATUS_QUEUED,
                        errorMessage = null,
                    )
                    launchTask(entity.id, entity.url)
                }
            }
        }
    }

    fun pauseAnalysis(id: String) {
        cancelJobOnly(id)
        scope.launch {
            analyzedVideoDao.updateStatus(
                id = id,
                status = STATUS_PAUSED,
                errorMessage = PAUSED_BY_USER_MESSAGE,
            )
        }
    }

    fun removeAnalysis(id: String) {
        cancelJobOnly(id)
        scope.launch {
            analyzedVideoDao.deleteById(id)
        }
    }

    fun clearErrors() {
        scope.launch {
            analyzedVideoDao.clearErrors()
        }
    }

    fun getTask(id: String): AnalysisTask? = analyses.value.firstOrNull { it.id == id }

    fun observeTask(id: String): Flow<AnalysisTask?> = analyzedVideoDao.observeById(id)
        .map { it?.toTask() }
        .distinctUntilChanged()

    private fun launchTask(id: String, url: String) {
        val processId = processIdFor(id)
        val isYouTube = youtubeDlEngine.isYouTubeUrl(url)
        val job = scope.launch {
            suspend fun runAnalysis() {
                concurrencySemaphore.withPermit {
                    if (isYouTube) {
                        val elapsed = System.currentTimeMillis() - lastYouTubeRequestMs
                        if (elapsed in 0 until YOUTUBE_COOLDOWN_MS) {
                            delay(YOUTUBE_COOLDOWN_MS - elapsed)
                        }
                    }
                    analyzedVideoDao.updateStatus(id = id, status = STATUS_ANALYZING, errorMessage = null)
                    diagnosticLogger.log("ANALISE", "Iniciada: $url")
                    val prefs = preferencesRepository.preferencesFlow.first()
                    val remoteBaseUrl = if (prefs.useRemoteServer) {
                        RemoteServerClient.normalizeBaseUrl(prefs.remoteServerUrl)
                    } else {
                        null
                    }
                    val isDedicatedPlaylist = youtubeDlEngine.isDedicatedPlaylistUrl(url)
                    val isPublicTelegram = socialDirectFallback.isPublicTelegramPostUrl(url)
                    val isTikTok = socialDirectFallback.isTikTokUrl(url)
                    // Fast direct paths:
                    // - Single YouTube videos: cookieless Innertube (1–3s, phone IP, strict HD guard).
                    // - Public Telegram posts: direct ?embed=1 / /s/ HTML (zero login, direct telesco.pe MP4).
                    // - TikTok videos: TikWM public API + rehydration HTML (no watermark HD + MP3).
                    val fastDirectResult: Result<VideoMetadata>? = when {
                        !networkMonitor.isConnected() -> null
                        isYouTube && !isDedicatedPlaylist -> {
                            innertubeFallback.fetchMetadataAndRawJson(url = url, fastMode = true)
                                .mapCatching { (metadata, rawJson) ->
                                    if (metadata.isDrmProtected) {
                                        throw IllegalStateException("Este vídeo possui proteção DRM e não pode ser baixado.")
                                    }
                                    metadataInfoCache.put(
                                        url = url,
                                        rawJson = rawJson,
                                        extractorArgs = null,
                                    )
                                    metadata
                                }
                        }
                        isPublicTelegram -> {
                            socialDirectFallback.fetchTelegramMetadataAndRawJson(url)
                                .map { (metadata, rawJson) ->
                                    metadataInfoCache.put(
                                        url = url,
                                        rawJson = rawJson,
                                        extractorArgs = null,
                                    )
                                    metadata
                                }
                        }
                        isTikTok -> {
                            socialDirectFallback.fetchTikTokMetadataAndRawJson(url)
                                .map { (metadata, rawJson) ->
                                    metadataInfoCache.put(
                                        url = url,
                                        rawJson = rawJson,
                                        extractorArgs = null,
                                    )
                                    metadata
                                }
                        }
                        else -> null
                    }
                    currentCoroutineContext().ensureActive()
                    val fastErrMsg = fastDirectResult?.exceptionOrNull()?.message.orEmpty().lowercase()
                    fastDirectResult?.exceptionOrNull()?.let { fastErr ->
                        diagnosticLogger.log("ANALISE", "Via direta falhou ($url): ${fastErr.message.orEmpty()}")
                    }
                    val fastConfirmedDrm = isYouTube && (
                        "drm" in fastErrMsg || "widevine" in fastErrMsg || "fairplay" in fastErrMsg
                        )
                    val result: Result<VideoMetadata> = if (
                        fastDirectResult != null && (fastDirectResult.isSuccess || fastConfirmedDrm)
                    ) {
                        fastDirectResult
                    } else if (remoteBaseUrl != null) {
                        val cookiesText = cookieStoreHelper.getCookiesFilePathOrNull()?.let { path ->
                            runCatching { java.io.File(path).readText(Charsets.UTF_8) }.getOrNull()
                        }
                        val remoteRes = remoteServerClient.analyze(
                            baseUrl = remoteBaseUrl,
                            apiKey = prefs.remoteServerApiKey,
                            videoUrl = url,
                            cookiesText = cookiesText,
                        ).mapCatching { rawJson ->
                            val metadata = MetadataParser.parseJson(url, rawJson)
                            if (metadata.isDrmProtected) {
                                throw IllegalStateException("Este vídeo possui proteção DRM e não pode ser baixado.")
                            }
                            if (!metadata.isPlaylist) {
                                metadataInfoCache.put(
                                    url = url,
                                    rawJson = rawJson,
                                    extractorArgs = null,
                                )
                            }
                            metadata
                        }
                        val remoteErr = remoteRes.exceptionOrNull()
                        val shouldFallbackLocally = remoteErr != null &&
                            networkMonitor.isConnected() &&
                            !youtubeDlEngine.isNonRetryableError(remoteErr.message)
                        if (shouldFallbackLocally) {
                            // Server unreachable or blocked by datacenter bot check: fall back cleanly to phone's IP & engine.
                            val localFallback = youtubeDlEngine.fetchMetadata(url = url, processId = processId)
                            if (localFallback.isSuccess) {
                                localFallback
                            } else if (isPublicTelegram && fastDirectResult?.exceptionOrNull() != null) {
                                fastDirectResult
                            } else if (remoteErr is RemoteUnreachableException) {
                                localFallback
                            } else {
                                remoteRes
                            }
                        } else if (remoteRes.isFailure && isPublicTelegram && fastDirectResult?.exceptionOrNull() != null) {
                            fastDirectResult
                        } else {
                            remoteRes
                        }
                    } else {
                        val localRes = youtubeDlEngine.fetchMetadata(url = url, processId = processId)
                        if (localRes.isFailure && isPublicTelegram && fastDirectResult?.exceptionOrNull() != null) {
                            fastDirectResult
                        } else {
                            localRes
                        }
                    }
                    if (isYouTube) {
                        lastYouTubeRequestMs = System.currentTimeMillis()
                    }
                    val finalResult: Result<VideoMetadata> = result.map { metadata ->
                        if (!isYouTube && !metadata.isPlaylist && metadata.formatOptions.any { !it.isSpecialPreset && it.estimatedBytes <= 0L }) {
                            val cachedJson = metadataInfoCache.getFresh(url)?.infoJsonFile?.let { f ->
                                runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                            }
                            if (!cachedJson.isNullOrBlank()) {
                                formatSizeProber.enrichMissingSizes(metadata, cachedJson)
                            } else {
                                metadata
                            }
                        } else {
                            metadata
                        }
                    }
                    finalResult.fold(
                        onSuccess = { metadata ->
                            val formatCount = metadata.formatOptions.count { !it.isSpecialPreset }
                            diagnosticLogger.log("ANALISE", "OK (${metadata.sourceSite}, $formatCount formatos): $url")
                            val encoded = runCatching { json.encodeToString(metadata) }.getOrNull()
                            analyzedVideoDao.markReady(
                                id = id,
                                title = metadata.title,
                                author = metadata.author,
                                sourceSite = metadata.sourceSite,
                                thumbnailUrl = metadata.thumbnailUrl,
                                durationSeconds = metadata.durationSeconds,
                                formatCount = formatCount,
                                metadataJson = encoded.orEmpty(),
                            )
                        },
                        onFailure = { err ->
                            // Do not overwrite user-initiated pause
                            val latest = analyzedVideoDao.getById(id)
                            if (latest != null && latest.status != STATUS_PAUSED) {
                                val rawCause = err.localizedMessage.orEmpty()
                                diagnosticLogger.log("ANALISE_ERRO", "$url -> $rawCause")
                                val friendly = if (err is RemoteUnreachableException) {
                                    err.localizedMessage ?: "Servidor externo indisponível."
                                } else {
                                    MetadataParser.classifyError(url, rawCause)
                                }
                                analyzedVideoDao.updateStatus(
                                    id = id,
                                    status = STATUS_ERROR,
                                    errorMessage = friendly,
                                )
                            }
                        },
                    )
                }
            }

            try {
                if (isYouTube) {
                    youtubeSemaphore.withPermit { runAnalysis() }
                } else {
                    runAnalysis()
                }
            } catch (_: CancellationException) {
                youtubeDlEngine.destroyProcess(processId)
            } finally {
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
    }

    private fun cancelJobOnly(id: String) {
        activeJobs.remove(id)?.cancel()
        youtubeDlEngine.destroyProcess(processIdFor(id))
    }

    private fun AnalyzedVideoEntity.toTask(): AnalysisTask {
        val parsedStatus: AnalysisStatus = when (status) {
            STATUS_QUEUED -> AnalysisStatus.Queued
            STATUS_ANALYZING -> AnalysisStatus.Analyzing
            STATUS_READY -> {
                val decoded = metadataJson?.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching { json.decodeFromString<VideoMetadata>(raw) }.getOrNull()
                }
                if (decoded != null) {
                    AnalysisStatus.Ready(decoded)
                } else {
                    AnalysisStatus.Paused("Dados salvos incompletos — toque em Retomar")
                }
            }
            STATUS_PAUSED -> AnalysisStatus.Paused(
                errorMessage?.takeIf { it.isNotBlank() } ?: INTERRUPTED_MESSAGE,
            )
            else -> AnalysisStatus.Error(
                errorMessage?.takeIf { it.isNotBlank() } ?: "Falha ao analisar este vídeo.",
            )
        }
        return AnalysisTask(
            id = id,
            url = url,
            status = parsedStatus,
            titleHint = title,
            authorHint = author,
            sourceSiteHint = sourceSite,
            thumbnailHint = thumbnailUrl,
            durationSecondsHint = durationSeconds,
            formatCountHint = formatCount,
            startedAtMs = createdAtMs,
            finishedAtMs = if (parsedStatus is AnalysisStatus.Ready || parsedStatus is AnalysisStatus.Error) {
                updatedAtMs
            } else {
                null
            },
        )
    }

    private fun processIdFor(id: String): String = "meta_$id"

    companion object {
        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_ANALYZING = "ANALYZING"
        const val STATUS_READY = "READY"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_ERROR = "ERROR"

        const val INTERRUPTED_MESSAGE = "Análise interrompida ao sair — toque em Retomar"
        const val PAUSED_BY_USER_MESSAGE = "Análise pausada — toque em Retomar"
        private const val YOUTUBE_COOLDOWN_MS = 700L

        fun computeSafeParallelLimit(context: Context): Int {
            return runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(memInfo)
                val totalGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
                if (am?.isLowRamDevice == true || (totalGb > 0.0 && totalGb <= 4.5)) 1 else 3
            }.getOrDefault(1)
        }
    }
}
