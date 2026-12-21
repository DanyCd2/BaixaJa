package com.example.data.engine

import android.content.Context
import android.util.Log
import com.example.data.util.CookieStoreHelper
import com.example.domain.model.VideoMetadata
import com.example.domain.util.MetadataParser
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

sealed interface EngineState {
    data object Idle : EngineState
    data object Initializing : EngineState
    data class Ready(val version: String, val ffmpegReady: Boolean) : EngineState
    data class Error(val message: String) : EngineState
}

sealed interface EngineUpdateResult {
    data class Updated(val version: String) : EngineUpdateResult
    data class AlreadyUpToDate(val version: String) : EngineUpdateResult
    data class Failed(val reason: String) : EngineUpdateResult
}

data class DownloadProgressSnapshot(
    val percent: Float,
    val etaSeconds: Long,
    val speedText: String,
    val downloadedBytes: Long = -1L,
    val totalBytes: Long = -1L,
)

data class YouTubeAttempt(
    val extractorArgs: String?,
    val useCookies: Boolean,
    val forceIpv4: Boolean = false,
)

class DrmProtectedException(message: String) : IllegalStateException(message)

@Singleton
class YoutubeDlEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cookieStoreHelper: CookieStoreHelper,
    private val metadataInfoCache: MetadataInfoCache,
    private val innertubeFallback: YouTubeInnertubeFallback = YouTubeInnertubeFallback(),
) {
    private val initMutex = Mutex()
    private val _engineState = MutableStateFlow<EngineState>(EngineState.Idle)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    @Volatile
    private var lastWinningYouTubeAttempt: YouTubeAttempt? = null
    private val activeAttemptProcessIds = ConcurrentHashMap<String, String>()

    private val speedRegex = Regex("""at\s+([0-9.]+[KMGTP]?i?B/s)""", RegexOption.IGNORE_CASE)

    fun isFfmpegReady(): Boolean = (_engineState.value as? EngineState.Ready)?.ffmpegReady == true

    fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be/")
    }

    /**
     * Returns true only for dedicated playlist URLs (/playlist?list=... or list= without a video id),
     * so watch?v=ID&list=RD... links don't spend minutes paginating hundreds of mix entries.
     */
    fun isDedicatedPlaylistUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.contains("/playlist")) return true
        val hasList = lower.contains("list=")
        val hasVideo = lower.contains("v=") || lower.contains("youtu.be/") || lower.contains("/shorts/")
        return hasList && !hasVideo
    }

    fun hasSavedCookies(): Boolean = cookieStoreHelper.getCookiesFilePathOrNull() != null

    fun lastWinningYouTubeUsesCookies(): Boolean = lastWinningYouTubeAttempt?.useCookies == true

    /**
     * Ordered chain that favors cookie-less YouTube mobile/TV clients first so users
     * do not need to log in, and never forces IPv4 by default (which traps mobile users
     * behind shared CGNAT IPv4 addresses frequently flagged by YouTube).
     */
    fun buildYouTubeAttemptChain(
        preferredExtractorArgs: String? = null,
        hasCookies: Boolean = hasSavedCookies(),
    ): List<YouTubeAttempt> {
        val chain = mutableListOf<YouTubeAttempt>()
        if (!preferredExtractorArgs.isNullOrBlank()) {
            chain.add(YouTubeAttempt(extractorArgs = preferredExtractorArgs, useCookies = false, forceIpv4 = false))
        }
        lastWinningYouTubeAttempt?.let { chain.add(it) }
        chain.add(YouTubeAttempt(extractorArgs = "youtube:player_client=android_vr", useCookies = false, forceIpv4 = false))
        if (hasCookies) {
            // Cookie-compatible clients right after android_vr so logged-in sessions rescue bot-checked IPs quickly.
            chain.add(YouTubeAttempt(extractorArgs = "youtube:player_client=web_safari,mweb,web", useCookies = true, forceIpv4 = false))
        }
        chain.add(YouTubeAttempt(extractorArgs = null, useCookies = false, forceIpv4 = false))
        chain.add(YouTubeAttempt(extractorArgs = "youtube:player_client=ios", useCookies = false, forceIpv4 = false))
        chain.add(YouTubeAttempt(extractorArgs = "youtube:player_client=tv_embedded", useCookies = false, forceIpv4 = false))
        if (hasCookies) {
            chain.add(YouTubeAttempt(extractorArgs = null, useCookies = true, forceIpv4 = false))
        }
        chain.add(YouTubeAttempt(extractorArgs = "youtube:player_client=android_sdkless", useCookies = false, forceIpv4 = false))
        return chain.distinct()
    }

    fun isNonRetryableError(rawMessage: String?): Boolean {
        val lower = rawMessage.orEmpty().lowercase()
        return "drm" in lower || "widevine" in lower || "fairplay" in lower ||
            "members-only" in lower || "join this channel" in lower ||
            "in your country" in lower || "geo-restricted" in lower ||
            "blocked it in your country" in lower ||
            "unable to resolve" in lower || "name or service not known" in lower ||
            "no address associated" in lower ||
            "video unavailable" in lower || "has been removed" in lower ||
            "deleted" in lower || "does not exist" in lower
    }

    fun isHttp403Error(rawMessage: String?): Boolean {
        val lower = rawMessage.orEmpty().lowercase()
        return "403" in lower || "forbidden" in lower || "http error 403" in lower
    }

    suspend fun initialize(autoUpdate: Boolean = false) {
        initMutex.withLock {
            if (_engineState.value is EngineState.Ready) return
            _engineState.value = EngineState.Initializing
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    YoutubeDL.getInstance().init(context)
                    val ffmpegOk = runCatching {
                        FFmpeg.getInstance().init(context)
                    }.isSuccess
                    val version = YoutubeDL.getInstance().version(context) ?: "yt-dlp"
                    EngineState.Ready(version = version, ffmpegReady = ffmpegOk)
                }
            }
            result.fold(
                onSuccess = { readyState ->
                    _engineState.value = readyState
                    if (autoUpdate) {
                        updateYoutubeDl()
                    }
                },
                onFailure = { error ->
                    Log.e(TAG, "Falha ao inicializar yt-dlp/FFmpeg", error)
                    _engineState.value = EngineState.Error(
                        error.localizedMessage ?: "Falha ao inicializar motor de vídeo",
                    )
                },
            )
        }
    }

    suspend fun updateYoutubeDl(): EngineUpdateResult {
        if (_isUpdating.value) {
            return EngineUpdateResult.AlreadyUpToDate(currentVersion())
        }
        if (_engineState.value !is EngineState.Ready) {
            initialize(autoUpdate = false)
            if (_engineState.value !is EngineState.Ready) {
                val err = (_engineState.value as? EngineState.Error)?.message ?: "Motor indisponível"
                return EngineUpdateResult.Failed(err)
            }
        }

        _isUpdating.value = true
        return try {
            withContext(Dispatchers.IO) {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    context,
                    YoutubeDL.UpdateChannel.STABLE,
                )
                val newVersion = YoutubeDL.getInstance().version(context) ?: "yt-dlp"
                val ffmpegOk = (_engineState.value as? EngineState.Ready)?.ffmpegReady ?: false
                _engineState.value = EngineState.Ready(version = newVersion, ffmpegReady = ffmpegOk)

                when (status) {
                    YoutubeDL.UpdateStatus.DONE -> EngineUpdateResult.Updated(newVersion)
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE, null ->
                        EngineUpdateResult.AlreadyUpToDate(newVersion)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro ao atualizar yt-dlp", e)
            EngineUpdateResult.Failed(e.localizedMessage ?: "Sem conexão")
        } finally {
            _isUpdating.value = false
        }
    }

    suspend fun fetchMetadata(
        url: String,
        processId: String? = null,
    ): Result<VideoMetadata> = withContext(Dispatchers.IO) {
        if (_engineState.value !is EngineState.Ready) {
            initialize(autoUpdate = false)
        }
        if (_engineState.value !is EngineState.Ready) {
            return@withContext Result.failure(
                IllegalStateException("Motor yt-dlp indisponível neste dispositivo/emulador."),
            )
        }

        val isYt = isYouTubeUrl(url)
        val isPlaylistUrl = isDedicatedPlaylistUrl(url)
        val attemptChain: List<YouTubeAttempt> = if (isYt) {
            buildYouTubeAttemptChain()
        } else {
            listOf(YouTubeAttempt(extractorArgs = null, useCookies = true, forceIpv4 = false))
        }

        var lastError: Throwable? = null
        var sawBotCheck = false
        var bestDegraded: Triple<VideoMetadata, String, String?>? = null
        var bestDegradedMaxHeight = -1
        val ytdlpCacheDir = File(context.cacheDir, "ytdlp").apply { if (!exists()) mkdirs() }

        for ((index, spec) in attemptChain.withIndex()) {
            if (isYt && index > 0) {
                delay(350L)
            }
            val attempt = runCatching {
                val request = YoutubeDLRequest(url).apply {
                    addOption("--dump-single-json")
                    addOption("--skip-download")
                    addOption("--no-warnings")
                    addOption("--cache-dir", ytdlpCacheDir.absolutePath)
                    if (isYt) {
                        addOption("--remote-components", "ejs:github")
                    }
                    if (isPlaylistUrl) {
                        addOption("--flat-playlist")
                    } else {
                        addOption("--no-playlist")
                    }
                    if (spec.forceIpv4) {
                        addOption("--force-ipv4")
                    }
                    addOption("--socket-timeout", "10")
                    addOption("--retries", "1")
                    addOption("--extractor-retries", "1")
                    if (spec.extractorArgs != null) {
                        addOption("--extractor-args", spec.extractorArgs)
                    }
                    if (spec.useCookies) {
                        cookieStoreHelper.getCookiesFilePathOrNull()?.let { path ->
                            addOption("--cookies", path)
                        }
                    }
                }
                val attemptProcessId = if (!processId.isNullOrBlank()) {
                    "${processId}_$index"
                } else {
                    "meta_tmp_${System.nanoTime()}"
                }
                if (!processId.isNullOrBlank()) {
                    activeAttemptProcessIds[processId] = attemptProcessId
                }
                val timedOut = AtomicBoolean(false)
                val response = coroutineScope {
                    val watchdog = launch(Dispatchers.IO) {
                        delay(METADATA_ATTEMPT_TIMEOUT_MS)
                        timedOut.set(true)
                        destroyProcess(attemptProcessId)
                    }
                    try {
                        YoutubeDL.getInstance().execute(request, attemptProcessId)
                    } finally {
                        watchdog.cancel()
                        if (!processId.isNullOrBlank()) {
                            activeAttemptProcessIds.remove(processId, attemptProcessId)
                        }
                    }
                }
                if (timedOut.get()) {
                    throw IllegalStateException("Tempo esgotado ao consultar este modo do servidor.")
                }
                val jsonOutput = response.out.trim()
                if (jsonOutput.isBlank()) {
                    val rawErr = response.err.orEmpty()
                    val classified = MetadataParser.classifyError(url, rawErr)
                    if (classified.contains("DRM", ignoreCase = true)) {
                        throw DrmProtectedException(classified)
                    }
                    throw IllegalStateException(rawErr.ifBlank { classified })
                }
                val metadata = MetadataParser.parseJson(url, jsonOutput)
                if (metadata.isDrmProtected) {
                    throw DrmProtectedException(
                        "Este vídeo possui proteção DRM e não pode ser baixado.",
                    )
                }
                metadata to jsonOutput
            }

            if (attempt.isSuccess) {
                val (metadata, rawJson) = attempt.getOrThrow()
                if (isYt && !isPlaylistUrl) {
                    val videoHeights = metadata.formatOptions
                        .filter { !it.isSpecialPreset && !it.isAudioOnly }
                        .map { it.height }
                        .filter { it > 0 }
                        .distinct()
                    val maxH = videoHeights.maxOrNull() ?: 0
                    if (videoHeights.size <= 1 && maxH <= 360) {
                        if (maxH > bestDegradedMaxHeight) {
                            bestDegradedMaxHeight = maxH
                            bestDegraded = Triple(metadata, rawJson, spec.extractorArgs)
                        }
                        continue
                    }
                }
                if (isYt) {
                    lastWinningYouTubeAttempt = spec
                }
                if (!metadata.isPlaylist) {
                    metadataInfoCache.put(
                        url = url,
                        rawJson = rawJson,
                        extractorArgs = spec.extractorArgs,
                    )
                }
                return@withContext Result.success(metadata)
            }
            val err = attempt.exceptionOrNull()
            if (err is DrmProtectedException) {
                return@withContext Result.failure(err)
            }
            if (err is kotlinx.coroutines.CancellationException) {
                throw err
            }
            lastError = err
            val errLower = err?.message.orEmpty().lowercase()
            if ("not a bot" in errLower || "sign in to confirm" in errLower || "anti-robô" in errLower) {
                sawBotCheck = true
            }
            Log.w(TAG, "Tentativa de metadados falhou (client=${spec.extractorArgs}, cookies=${spec.useCookies}): ${err?.message}")
            if (isNonRetryableError(err?.message)) {
                break
            }
        }

        if (isYt && !isPlaylistUrl && (bestDegraded != null || !isNonRetryableError(lastError?.message))) {
            val fallbackRes = innertubeFallback.fetchMetadataAndRawJson(url)
            fallbackRes.onSuccess { (metadata, rawJson) ->
                val fbHeights = metadata.formatOptions
                    .filter { !it.isSpecialPreset && !it.isAudioOnly }
                    .map { it.height }
                    .filter { it > 0 }
                    .distinct()
                val fbMaxH = fbHeights.maxOrNull() ?: 0
                if (bestDegraded == null || fbHeights.size > 1 || fbMaxH > bestDegradedMaxHeight) {
                    metadataInfoCache.put(
                        url = url,
                        rawJson = rawJson,
                        extractorArgs = null,
                    )
                    return@withContext Result.success(metadata)
                }
            }
            val fbErr = fallbackRes.exceptionOrNull()?.message.orEmpty().lowercase()
            if ("not a bot" in fbErr || "sign in to confirm" in fbErr || "anti-robô" in fbErr) {
                sawBotCheck = true
            }
        }

        if (bestDegraded != null) {
            val (metadata, rawJson, extArgs) = bestDegraded
            if (!metadata.isPlaylist) {
                metadataInfoCache.put(
                    url = url,
                    rawJson = rawJson,
                    extractorArgs = extArgs,
                )
            }
            return@withContext Result.success(metadata)
        }

        val finalErrorText = if (sawBotCheck) {
            "Sign in to confirm you're not a bot"
        } else {
            lastError?.message
        }
        Result.failure(
            IllegalStateException(
                MetadataParser.classifyError(url, finalErrorText),
                lastError,
            ),
        )
    }

    suspend fun downloadMedia(
        processId: String,
        url: String,
        outputDir: File,
        formatSelector: String,
        isAudioOnly: Boolean,
        concurrentFragments: Int,
        allowFfmpegPostProcess: Boolean? = null,
        extractorArgs: String? = null,
        infoJsonFile: File? = null,
        useCookies: Boolean = !isYouTubeUrl(url),
        forceIpv4: Boolean = false,
        mergeOutputFormat: String = "mp4",
        disableChunkSize: Boolean = false,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        if (_engineState.value !is EngineState.Ready) {
            initialize(autoUpdate = false)
        }
        if (_engineState.value !is EngineState.Ready) {
            return@withContext Result.failure(
                IllegalStateException("Motor yt-dlp indisponível neste dispositivo."),
            )
        }

        val canUseFfmpeg = allowFfmpegPostProcess ?: run {
            if (!isFfmpegReady()) {
                val retryOk = runCatching { FFmpeg.getInstance().init(context) }.isSuccess
                if (retryOk) {
                    _engineState.value = EngineState.Ready(
                        version = currentVersion(),
                        ffmpegReady = true,
                    )
                }
            }
            isFfmpegReady()
        }

        if (!outputDir.exists()) outputDir.mkdirs()

        val ytdlpCacheDir = File(context.cacheDir, "ytdlp").apply { if (!exists()) mkdirs() }
        val useCachedInfo = infoJsonFile != null && infoJsonFile.exists() && infoJsonFile.length() > 0L

        runCatching {
            val request = if (useCachedInfo) {
                YoutubeDLRequest(emptyList()).apply {
                    addOption("--load-info-json", infoJsonFile!!.absolutePath)
                }
            } else {
                YoutubeDLRequest(url)
            }.apply {
                addOption("--no-mtime")
                addOption("--no-playlist")
                addOption("--continue")
                addOption("--no-warnings")
                addOption("--cache-dir", ytdlpCacheDir.absolutePath)
                if (!useCachedInfo && isYouTubeUrl(url)) {
                    addOption("--remote-components", "ejs:github")
                }
                if (forceIpv4) {
                    addOption("--force-ipv4")
                }
                addOption("--buffer-size", "16K")
                val isYtDownload = isYouTubeUrl(url)
                if (!disableChunkSize && !isYtDownload) {
                    addOption("--http-chunk-size", "10M")
                }
                addOption("--socket-timeout", "20")
                addOption("--retries", "3")
                addOption("--fragment-retries", "5")
                val effectiveFragments = if (disableChunkSize) 1 else concurrentFragments.coerceIn(1, 8)
                addOption("--concurrent-fragments", effectiveFragments.toString())
                addOption("-o", File(outputDir, "%(title).70s [%(id)s].%(ext)s").absolutePath)

                if (!useCachedInfo && extractorArgs != null) {
                    addOption("--extractor-args", extractorArgs)
                }

                if (isAudioOnly) {
                    if (canUseFfmpeg) {
                        addOption("-f", formatSelector.ifBlank { "bestaudio/best" })
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", "0")
                    } else {
                        addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
                    }
                } else {
                    if (canUseFfmpeg) {
                        addOption("-f", formatSelector.ifBlank { "bestvideo+bestaudio/best" })
                        addOption("--merge-output-format", mergeOutputFormat)
                    } else {
                        addOption("-f", "best[ext=mp4]/best")
                    }
                }

                if (useCookies) {
                    cookieStoreHelper.getCookiesFilePathOrNull()?.let { path ->
                        addOption("--cookies", path)
                    }
                }
            }

            YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                val speed = speedRegex.find(line)?.groupValues?.getOrNull(1).orEmpty()
                onProgress(
                    DownloadProgressSnapshot(
                        percent = progress.coerceIn(0f, 100f),
                        etaSeconds = etaInSeconds,
                        speedText = speed,
                    ),
                )
            }

            val completedFile = outputDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.lastModified() }
                ?: error("Arquivo final não encontrado após o download")

            completedFile
        }
    }

    fun destroyProcess(processId: String) {
        val childId = activeAttemptProcessIds.remove(processId)
        if (!childId.isNullOrBlank()) {
            runCatching { YoutubeDL.getInstance().destroyProcessById(childId) }
        }
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }
    }

    /**
     * Lossless video+audio remux using the bundled native libffmpeg.so directly
     * (zero Python, zero re-encoding). Returns failure cleanly if FFmpeg is unavailable
     * so callers can fall back to a combined direct stream or full engine.
     */
    suspend fun remuxVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        val ffmpegAttempt = runFfmpegRemux(videoFile, audioFile, outputFile)
        if (ffmpegAttempt.isSuccess) return@withContext ffmpegAttempt

        if (!outputFile.extension.equals("mkv", ignoreCase = true)) {
            val mkvFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.mkv")
            val mkvAttempt = runFfmpegRemux(videoFile, audioFile, mkvFile)
            if (mkvAttempt.isSuccess) return@withContext mkvAttempt
        }

        if (outputFile.extension.equals("mp4", ignoreCase = true)) {
            val muxerAttempt = runMediaMuxerRemux(videoFile, audioFile, outputFile)
            if (muxerAttempt.isSuccess) return@withContext muxerAttempt
        }

        ffmpegAttempt
    }

    private fun runFfmpegRemux(
        videoFile: File,
        audioFile: File,
        outputFile: File,
    ): Result<File> = runCatching {
        FFmpeg.getInstance().init(context)
        val ffmpegBin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (!ffmpegBin.exists()) {
            error("FFmpeg nativo indisponível neste dispositivo.")
        }
        val pkgRoot = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val libPaths = listOf(
            File(pkgRoot, "ffmpeg/usr/lib").absolutePath,
            File(pkgRoot, "python/usr/lib").absolutePath,
            context.applicationInfo.nativeLibraryDir,
        ).filter { it.isNotBlank() }

        val command = mutableListOf(
            ffmpegBin.absolutePath,
            "-hide_banner",
            "-loglevel", "error",
            "-y",
            "-i", videoFile.absolutePath,
            "-i", audioFile.absolutePath,
            "-map", "0:v:0",
            "-map", "1:a:0",
            "-c", "copy",
        )
        if (outputFile.extension.equals("mp4", ignoreCase = true)) {
            command.add("-movflags")
            command.add("+faststart")
        }
        command.add(outputFile.absolutePath)

        val pb = ProcessBuilder(command).redirectErrorStream(true)
        val env = pb.environment()
        val currentLd = env["LD_LIBRARY_PATH"].orEmpty()
        env["LD_LIBRARY_PATH"] = (libPaths + listOfNotNull(currentLd.takeIf { it.isNotBlank() }))
            .joinToString(":")
        val process = pb.start()
        val errorOutput = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0 || !outputFile.exists() || outputFile.length() == 0L) {
            runCatching { outputFile.delete() }
            error("FFmpeg remux falhou (código $exitCode): ${errorOutput.take(240)}")
        }
        outputFile
    }

    private fun runMediaMuxerRemux(
        videoFile: File,
        audioFile: File,
        outputFile: File,
    ): Result<File> = runCatching {
        val videoExtractor = android.media.MediaExtractor()
        val audioExtractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrack = -1
            var videoFormat: android.media.MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    videoFormat = fmt
                    break
                }
            }

            var audioTrack = -1
            var audioFormat: android.media.MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    audioFormat = fmt
                    break
                }
            }

            if (videoTrack < 0 || videoFormat == null || audioTrack < 0 || audioFormat == null) {
                error("Faixas incompatíveis para MediaMuxer")
            }

            muxer = android.media.MediaMuxer(
                outputFile.absolutePath,
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = java.nio.ByteBuffer.allocate(1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()

            videoExtractor.selectTrack(videoTrack)
            while (true) {
                info.offset = 0
                info.size = videoExtractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = videoExtractor.sampleTime
                info.flags = if ((videoExtractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(outVideoTrack, buffer, info)
                videoExtractor.advance()
            }

            audioExtractor.selectTrack(audioTrack)
            while (true) {
                info.offset = 0
                info.size = audioExtractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = audioExtractor.sampleTime
                info.flags = if ((audioExtractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(outAudioTrack, buffer, info)
                audioExtractor.advance()
            }

            muxer.stop()
            if (!outputFile.exists() || outputFile.length() == 0L) {
                error("MediaMuxer gerou arquivo vazio")
            }
            outputFile
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            throw t
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun currentVersion(): String {
        return (_engineState.value as? EngineState.Ready)?.version ?: "yt-dlp"
    }

    private companion object {
        const val TAG = "YoutubeDlEngine"
        const val METADATA_ATTEMPT_TIMEOUT_MS = 25_000L
    }
}
