package com.example.data.engine

import com.example.domain.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

data class DirectStreamTarget(
    val url: String,
    val ext: String,
    val headers: Map<String, String> = emptyMap(),
    val expectedBytes: Long = 0L,
    val formatId: String = "",
    val vcodec: String = "none",
    val acodec: String = "none",
    val height: Int = 0,
    val tbrKbps: Double = 0.0,
    val abrKbps: Double = 0.0,
) {
    val hasVideo: Boolean get() = vcodec.isNotBlank() && !vcodec.equals("none", ignoreCase = true)
    val hasAudio: Boolean get() = acodec.isNotBlank() && !acodec.equals("none", ignoreCase = true)
    val isCombined: Boolean get() = hasVideo && hasAudio
}

sealed interface DirectStreamPlan {
    data class Single(val target: DirectStreamTarget) : DirectStreamPlan
    data class Muxed(
        val video: DirectStreamTarget,
        val audio: DirectStreamTarget,
        val outputExt: String,
        val combinedFallback: DirectStreamTarget? = null,
    ) : DirectStreamPlan

    data class Unsupported(val reason: String) : DirectStreamPlan
}

class HttpExpiredException(val code: Int, message: String) : IOException(message)

object DirectStreamResolver {

    private val UNSUPPORTED_PROTOCOLS = listOf(
        "m3u8", "hls", "dash", "ism", "rtmp", "rtsp", "mms", "f4m", "http_dash_segments",
    )
    private val UNSUPPORTED_EXTENSIONS = listOf(".m3u8", ".mpd", ".f4m", ".ism")
    private val NON_MEDIA_EXTS = setOf("mhtml", "jpg", "jpeg", "png", "webp", "vtt", "srt", "ass", "ttml")
    private val VIDEO_CONTAINERS = setOf("mp4", "webm", "mov", "mkv", "m4v", "flv", "3gp", "ts")
    private val AUDIO_CONTAINERS = setOf("m4a", "mp3", "opus", "ogg", "oga", "aac", "wav", "flac", "weba")

    fun resolve(
        rawJson: String,
        formatSelector: String,
        isAudioOnly: Boolean,
    ): DirectStreamPlan {
        val root = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return DirectStreamPlan.Unsupported("Metadados inválidos para download direto.")

        val rootHeaders = parseHeaders(root.optJSONObject("http_headers"))
        val formatsArray = root.optJSONArray("formats") ?: JSONArray()
        val durationSec = root.optLong("duration", 0L).coerceAtLeast(0L)

        val directFormats = mutableListOf<DirectStreamTarget>()
        var maxAnyVideoHeight = 0
        for (i in 0 until formatsArray.length()) {
            val obj = formatsArray.optJSONObject(i) ?: continue
            val fmtExt = obj.optString("ext", "").trim().lowercase()
            val rawFmtVcodec = optCleanCodec(obj, "vcodec")
            val fmtH = if (obj.isNull("height")) 0 else obj.optInt("height", 0)
            val isVideoCodecOrContainer = !rawFmtVcodec.equals("none", ignoreCase = true) &&
                (rawFmtVcodec.isNotBlank() || fmtExt in VIDEO_CONTAINERS)
            val isMediaVideo = fmtH > 0 &&
                fmtExt !in NON_MEDIA_EXTS &&
                isVideoCodecOrContainer &&
                !obj.optBoolean("has_drm", false)
            if (isMediaVideo && fmtH > maxAnyVideoHeight) {
                maxAnyVideoHeight = fmtH
            }
            parseDirectTarget(obj, rootHeaders, durationSec)?.let { directFormats.add(it) }
        }

        // Single-URL extractor payloads sometimes omit `formats` and keep the stream at the root.
        if (directFormats.isEmpty()) {
            parseDirectTarget(root, rootHeaders, durationSec)?.let { rootTarget ->
                val normalized = if (rootTarget.vcodec == "none" && rootTarget.acodec == "none") {
                    rootTarget.copy(
                        vcodec = if (isAudioOnly) "none" else "unknown",
                        acodec = "unknown",
                    )
                } else {
                    rootTarget
                }
                return DirectStreamPlan.Single(normalized)
            }
            return DirectStreamPlan.Unsupported("Nenhum stream HTTP direto disponível.")
        }

        val combined = directFormats.filter { it.isCombined }
            .ifEmpty {
                // Some extractors leave vcodec/acodec omitted for direct MP4/WEBM streams.
                directFormats.filter {
                    it.vcodec == "none" && it.acodec == "none" && it.ext in setOf("mp4", "webm", "mov", "mkv", "m4v")
                }
            }
        val videoOnly = directFormats.filter { it.hasVideo && !it.hasAudio }
        val audioOnly = directFormats.filter { !it.hasVideo && it.hasAudio }

        val bestCombined = pickBestCombined(combined)
        val selector = formatSelector.trim()

        if (isAudioOnly || selector == "bestaudio/best" || selector.startsWith("bestaudio")) {
            val bestAudio = pickBestAudio(audioOnly, preferredVideoExt = "mp4")
                ?: bestCombined
                ?: return DirectStreamPlan.Unsupported("Nenhum áudio HTTP direto disponível.")
            return DirectStreamPlan.Single(bestAudio)
        }

        if (selector.startsWith("worstvideo+worstaudio") || selector == "worst") {
            val smallestCombined = combined.minByOrNull { sizeOrBitrateScore(it) }
            if (smallestCombined != null) {
                return DirectStreamPlan.Single(smallestCombined)
            }
            val smallestVideo = videoOnly.minByOrNull { sizeOrBitrateScore(it) }
            val smallestAudio = pickBestAudio(audioOnly, preferredVideoExt = smallestVideo?.ext)
            if (smallestVideo != null && smallestAudio != null) {
                return DirectStreamPlan.Muxed(
                    video = smallestVideo,
                    audio = smallestAudio,
                    outputExt = chooseOutputExt(smallestVideo.ext, smallestAudio.ext),
                    combinedFallback = bestCombined,
                )
            }
            return DirectStreamPlan.Unsupported("Nenhum stream pequeno HTTP direto disponível.")
        }

        if (selector.startsWith("bestvideo+bestaudio") || selector == "best") {
            val bestVideo = pickBestVideo(videoOnly)
            val bestMatchingAudio = bestVideo?.let { pickBestAudio(audioOnly, preferredVideoExt = it.ext) }
            val bestDirectHeight = maxOf(
                bestCombined?.height ?: 0,
                if (bestVideo != null && bestMatchingAudio != null) bestVideo.height else 0,
            )
            if (maxAnyVideoHeight > bestDirectHeight) {
                return DirectStreamPlan.Unsupported("Qualidade máxima (${maxAnyVideoHeight}p) requer HLS/DASH ou motor interno.")
            }
            if (bestCombined != null && (bestVideo == null || bestMatchingAudio == null || bestCombined.height >= bestVideo.height)) {
                return DirectStreamPlan.Single(bestCombined)
            }
            if (bestVideo != null && bestMatchingAudio != null) {
                return DirectStreamPlan.Muxed(
                    video = bestVideo,
                    audio = bestMatchingAudio,
                    outputExt = chooseOutputExt(bestVideo.ext, bestMatchingAudio.ext),
                    combinedFallback = bestCombined,
                )
            }
            return DirectStreamPlan.Unsupported("Nenhum vídeo HTTP direto disponível.")
        }

        // Exact format id selectors produced by MetadataParser: "<id>+bestaudio/best" or "<id>/best"
        val primaryId = selector.substringBefore("/").substringBefore("+").trim()
        val exact = directFormats.firstOrNull { it.formatId == primaryId }
        if (exact != null) {
            if (exact.isCombined || (!exact.hasVideo && !exact.hasAudio) || (!selector.contains("+") && exact.hasAudio)) {
                return DirectStreamPlan.Single(exact)
            }
            val matchingAudio = pickBestAudio(audioOnly, preferredVideoExt = exact.ext)
            if (matchingAudio != null) {
                return DirectStreamPlan.Muxed(
                    video = exact,
                    audio = matchingAudio,
                    outputExt = chooseOutputExt(exact.ext, matchingAudio.ext),
                    combinedFallback = bestCombined,
                )
            }
            // Never silently downgrade an explicit HD video selection to 360p combined fallback.
            return DirectStreamPlan.Unsupported("Áudio direto indisponível para combinar com este vídeo.")
        }

        // Format id wasn't direct (likely HLS/DASH): hand off to yt-dlp instead of forcing 360p.
        return DirectStreamPlan.Unsupported("Formato escolhido exige protocolo HLS/DASH.")
    }

    private fun parseDirectTarget(
        obj: JSONObject,
        fallbackHeaders: Map<String, String>,
        durationSec: Long,
    ): DirectStreamTarget? {
        val rawUrl = obj.optString("url", "").trim()
        if (!isSupportedDirectUrl(rawUrl)) return null

        val protocol = obj.optString("protocol", "").trim().lowercase()
        if (protocol.isNotBlank() && UNSUPPORTED_PROTOCOLS.any { it in protocol }) return null

        val ext = obj.optString("ext", "mp4").trim().lowercase().ifBlank { "mp4" }
        if (ext in NON_MEDIA_EXTS) return null

        val drm = obj.optString("drm_note", "")
        if (obj.optBoolean("has_drm", false) || drm.isNotBlank()) return null

        val rawVcodec = optCleanCodec(obj, "vcodec")
        val rawAcodec = optCleanCodec(obj, "acodec")
        val isVideoExt = ext in VIDEO_CONTAINERS
        val vcodec = when {
            rawVcodec.equals("none", ignoreCase = true) -> "none"
            rawVcodec.isNotBlank() -> rawVcodec
            isVideoExt -> "unknown"
            else -> "none"
        }
        val acodec = when {
            rawAcodec.equals("none", ignoreCase = true) -> "none"
            rawAcodec.isNotBlank() -> rawAcodec
            isVideoExt || ext in AUDIO_CONTAINERS -> "unknown"
            else -> "none"
        }
        val height = if (obj.isNull("height")) 0 else obj.optInt("height", 0)
        val filesize = if (obj.isNull("filesize")) 0L else obj.optLong("filesize", 0L)
        val approx = if (obj.isNull("filesize_approx")) 0L else obj.optLong("filesize_approx", 0L)
        val tbr = safeDouble(obj, "tbr")
        val abr = safeDouble(obj, "abr")
        val expected = when {
            filesize > 0L -> filesize
            approx > 0L -> approx
            (tbr > 0.0 || abr > 0.0) && durationSec > 0L -> {
                val kbps = if (tbr > 0.0) tbr else abr
                ((kbps * 1000.0 / 8.0) * durationSec).roundToLong()
            }
            else -> 0L
        }

        val formatHeaders = parseHeaders(obj.optJSONObject("http_headers"))
        val mergedHeaders = if (formatHeaders.isNotEmpty()) {
            fallbackHeaders + formatHeaders
        } else {
            fallbackHeaders
        }

        return DirectStreamTarget(
            url = rawUrl,
            ext = ext,
            headers = mergedHeaders,
            expectedBytes = expected,
            formatId = obj.optString("format_id", "").trim(),
            vcodec = vcodec,
            acodec = acodec,
            height = height,
            tbrKbps = tbr,
            abrKbps = abr,
        )
    }

    private fun isSupportedDirectUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val path = lower.substringBefore("?").substringBefore("#")
        if (UNSUPPORTED_EXTENSIONS.any { path.endsWith(it) }) return false
        return true
    }

    private fun parseHeaders(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next() ?: continue
            val value = obj.optString(key, "").trim()
            if (value.isNotBlank() && !key.equals("Accept-Encoding", ignoreCase = true)) {
                map[key] = value
            }
        }
        return map
    }

    private fun pickBestCombined(list: List<DirectStreamTarget>): DirectStreamTarget? =
        list.maxWithOrNull(
            compareBy<DirectStreamTarget> { it.height }
                .thenBy { it.ext == "mp4" }
                .thenBy { it.tbrKbps }
                .thenBy { it.expectedBytes },
        )

    private fun pickBestVideo(list: List<DirectStreamTarget>): DirectStreamTarget? =
        list.maxWithOrNull(
            compareBy<DirectStreamTarget> { it.height }
                .thenBy { it.ext == "mp4" }
                .thenBy { it.tbrKbps }
                .thenBy { it.expectedBytes },
        )

    private fun pickBestAudio(
        list: List<DirectStreamTarget>,
        preferredVideoExt: String?,
    ): DirectStreamTarget? {
        if (list.isEmpty()) return null
        val preferMp4Audio = preferredVideoExt == null || preferredVideoExt in setOf("mp4", "m4v", "mov")
        val preferWebmAudio = preferredVideoExt == "webm"
        return list.maxWithOrNull(
            compareBy<DirectStreamTarget> {
                when {
                    preferMp4Audio && it.ext in setOf("m4a", "mp4", "aac", "mp3") -> 2
                    preferWebmAudio && it.ext in setOf("webm", "opus", "ogg") -> 2
                    else -> 1
                }
            }.thenBy { it.abrKbps.coerceAtLeast(it.tbrKbps) }
                .thenBy { it.expectedBytes },
        )
    }

    private fun chooseOutputExt(videoExt: String, audioExt: String): String {
        val v = videoExt.lowercase()
        val a = audioExt.lowercase()
        return when {
            v in setOf("mp4", "m4v", "mov") && a in setOf("m4a", "mp4", "aac", "mp3") -> "mp4"
            v == "webm" && a in setOf("webm", "opus", "vorbis", "ogg") -> "webm"
            else -> "mkv"
        }
    }

    private fun sizeOrBitrateScore(t: DirectStreamTarget): Long = when {
        t.expectedBytes > 0L -> t.expectedBytes
        t.tbrKbps > 0.0 -> (t.tbrKbps * 1000.0).roundToLong()
        t.height > 0 -> t.height.toLong() * 1_000_000L
        else -> Long.MAX_VALUE / 2
    }

    private fun safeDouble(obj: JSONObject, key: String): Double {
        if (obj.isNull(key)) return 0.0
        val v = obj.optDouble(key, 0.0)
        return if (v.isNaN() || v.isInfinite()) 0.0 else v
    }

    private fun optCleanCodec(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) return ""
        val value = obj.optString(key, "").trim()
        return if (value.isEmpty() || value.equals("null", ignoreCase = true)) "" else value
    }
}

@Singleton
class DirectStreamDownloader @Inject constructor() {

    suspend fun downloadToFile(
        target: DirectStreamTarget,
        outputFile: File,
        isCancelled: () -> Boolean,
        onByteProgress: (downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long, etaSeconds: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val partFile = File(outputFile.parentFile, "${outputFile.name}.part")
        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }

        var attemptResume = partFile.exists() && partFile.length() > 0L
        var retriedFresh = false

        while (true) {
            if (isCancelled()) {
                return@withContext Result.failure(CancellationException("Download pausado."))
            }

            val existingBytes = if (attemptResume && partFile.exists()) partFile.length() else 0L
            val result = runSingleRequest(
                target = target,
                outputFile = outputFile,
                partFile = partFile,
                existingBytes = existingBytes,
                isCancelled = isCancelled,
                onByteProgress = onByteProgress,
            )

            if (result.isSuccess) return@withContext result

            val err = result.exceptionOrNull()
            // If Range was rejected on a stale .part file, restart cleanly from zero once.
            if (err is RangeResetException && !retriedFresh) {
                retriedFresh = true
                attemptResume = false
                runCatching { partFile.delete() }
                continue
            }
            return@withContext result
        }
        @Suppress("UNREACHABLE_CODE")
        Result.failure(IOException("Falha no download direto."))
    }

    private class RangeResetException : IOException("Reiniciando arquivo parcial.")

    private fun runSingleRequest(
        target: DirectStreamTarget,
        outputFile: File,
        partFile: File,
        existingBytes: Long,
        isCancelled: () -> Boolean,
        onByteProgress: (Long, Long, Long, Long) -> Unit,
    ): Result<File> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openWithRedirects(
                startUrl = target.url,
                headers = target.headers,
                rangeStart = existingBytes,
            )

            val code = conn.responseCode
            when (code) {
                HttpURLConnection.HTTP_UNAUTHORIZED,
                HttpURLConnection.HTTP_FORBIDDEN,
                HttpURLConnection.HTTP_GONE,
                -> throw HttpExpiredException(code, "Link expirado ($code)")

                416 -> {
                    val contentRange = conn.getHeaderField("Content-Range").orEmpty()
                    val remoteTotal = contentRange.substringAfter("/", "").trim().toLongOrNull() ?: -1L
                    if (remoteTotal > 0L && existingBytes >= remoteTotal && partFile.exists()) {
                        if (outputFile.exists()) outputFile.delete()
                        if (partFile.renameTo(outputFile)) {
                            onByteProgress(remoteTotal, remoteTotal, 0L, 0L)
                            return Result.success(outputFile)
                        }
                    }
                    throw RangeResetException()
                }
            }

            if (code !in 200..299) {
                throw IOException("Servidor retornou HTTP $code")
            }

            val isPartial = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                isPartial && contentLength > 0L -> existingBytes + contentLength
                !isPartial && contentLength > 0L -> contentLength
                else -> target.expectedBytes.coerceAtLeast(0L)
            }

            var downloaded = if (isPartial) existingBytes else 0L
            val buffer = ByteArray(BUFFER_SIZE_BYTES)
            val startTimeMs = System.currentTimeMillis()
            val startBytes = downloaded
            var lastEmitMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile, isPartial).use { out ->
                    while (true) {
                        if (isCancelled()) {
                            throw CancellationException("Download pausado.")
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= PROGRESS_INTERVAL_MS) {
                            lastEmitMs = now
                            val elapsedMs = (now - startTimeMs).coerceAtLeast(1L)
                            val speedBps = (((downloaded - startBytes) * 1000.0) / elapsedMs).roundToLong()
                                .coerceAtLeast(0L)
                            val etaSec = if (totalBytes > downloaded && speedBps > 0L) {
                                (totalBytes - downloaded) / speedBps
                            } else {
                                -1L
                            }
                            onByteProgress(downloaded, totalBytes, speedBps, etaSec)
                        }
                    }
                    out.flush()
                }
            }

            if (downloaded <= 0L || !partFile.exists() || partFile.length() == 0L) {
                throw IOException("Arquivo recebido está vazio.")
            }

            if (outputFile.exists()) outputFile.delete()
            if (!partFile.renameTo(outputFile)) {
                partFile.copyTo(outputFile, overwrite = true)
                partFile.delete()
            }

            val finalSize = outputFile.length()
            val elapsedMs = (System.currentTimeMillis() - startTimeMs).coerceAtLeast(1L)
            val finalSpeed = (((finalSize - startBytes).coerceAtLeast(0L) * 1000.0) / elapsedMs).roundToLong()
            onByteProgress(finalSize, finalSize.coerceAtLeast(totalBytes), finalSpeed, 0L)
            Result.success(outputFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    private fun openWithRedirects(
        startUrl: String,
        headers: Map<String, String>,
        rangeStart: Long,
    ): HttpURLConnection {
        var currentUrl = startUrl
        var redirects = 0
        val startHost = runCatching { URI(startUrl).host }.getOrNull()

        while (redirects <= MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Accept-Encoding", "identity")
                headers.forEach { (k, v) ->
                    if (!k.equals("Host", ignoreCase = true) && !k.equals("Range", ignoreCase = true)) {
                        val sameOrigin = runCatching { URI(currentUrl).host }.getOrNull() == startHost
                        if (sameOrigin || (!k.equals("Authorization", ignoreCase = true))) {
                            setRequestProperty(k, v)
                        }
                    }
                }
                if (!headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                    setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                }
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }

            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isBlank()) {
                    throw IOException("Redirecionamento sem destino (HTTP $code)")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                redirects++
                continue
            }
            return conn
        }
        throw IOException("Muitos redirecionamentos ao baixar vídeo.")
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${Formatters.formatBytes(bytesPerSec)}/s"
    }

    companion object {
        private const val BUFFER_SIZE_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 350L
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 25_000
        private const val MAX_REDIRECTS = 6
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        fun isTransientNetworkError(err: Throwable?): Boolean {
            if (err == null) return false
            if (err is java.net.SocketTimeoutException ||
                err is java.net.UnknownHostException ||
                err is java.net.ConnectException ||
                err is java.net.SocketException ||
                err is javax.net.ssl.SSLException ||
                err is java.io.EOFException ||
                err is java.io.InterruptedIOException
            ) {
                return true
            }
            val msg = err.localizedMessage.orEmpty().lowercase()
            return "network" in msg ||
                "timed out" in msg ||
                "timeout" in msg ||
                "unable to resolve" in msg ||
                "no address associated" in msg ||
                "connection reset" in msg ||
                "connection abort" in msg ||
                "broken pipe" in msg ||
                "unexpected end of stream" in msg ||
                "software caused" in msg ||
                "unreachable" in msg ||
                "eof" in msg
        }
    }
}
