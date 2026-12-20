package com.example.data.engine

import com.example.domain.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

data class RemoteHealthInfo(
    val ok: Boolean,
    val ytDlpVersion: String,
    val hasFfmpeg: Boolean,
    val authRequired: Boolean,
)

data class RemoteDownloadStatus(
    val jobId: String,
    val status: String,
    val progress: Float,
    val speed: String,
    val etaSeconds: Long,
    val filename: String,
    val filesize: Long,
    val error: String,
)

@Singleton
class RemoteServerClient @Inject constructor() {

    suspend fun checkHealth(
        baseUrl: String,
        apiKey: String = "",
    ): Result<RemoteHealthInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida. Use https://seu-servidor.onrender.com")
            val conn = openConnection("$normalized/health", method = "GET", apiKey = apiKey, readTimeoutMs = 60_000)
            try {
                val code = conn.responseCode
                val body = readBody(conn, isError = code >= 400)
                if (code !in 200..299) {
                    error(extractErrorMessage(body, "Servidor respondeu HTTP $code"))
                }
                val obj = JSONObject(body)
                RemoteHealthInfo(
                    ok = obj.optBoolean("ok", false),
                    ytDlpVersion = obj.optString("yt_dlp_version", "yt-dlp"),
                    hasFfmpeg = obj.optBoolean("ffmpeg", false),
                    authRequired = obj.optBoolean("auth_required", false),
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun analyze(
        baseUrl: String,
        apiKey: String,
        videoUrl: String,
        cookiesText: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            val payload = JSONObject().apply {
                put("url", videoUrl.trim())
                if (!cookiesText.isNullOrBlank()) {
                    put("cookies_text", cookiesText)
                }
            }
            val conn = openConnection(
                urlString = "$normalized/analyze",
                method = "POST",
                apiKey = apiKey,
                readTimeoutMs = 110_000,
                isJson = true,
            )
            try {
                conn.outputStream.use { out ->
                    out.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val body = readBody(conn, isError = code >= 400)
                if (code !in 200..299) {
                    error(extractErrorMessage(body, "Falha no servidor (HTTP $code)"))
                }
                val obj = JSONObject(body)
                val rawJson = obj.optString("raw_json", "")
                if (rawJson.isBlank()) {
                    error("O servidor não retornou os dados do vídeo.")
                }
                rawJson
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun startDownload(
        baseUrl: String,
        apiKey: String,
        videoUrl: String,
        formatSelector: String,
        isAudioOnly: Boolean,
        title: String,
        cookiesText: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            val payload = JSONObject().apply {
                put("url", videoUrl.trim())
                put("format_selector", formatSelector.ifBlank { "bestvideo+bestaudio/best" })
                put("is_audio_only", isAudioOnly)
                put("title", title.trim())
                if (!cookiesText.isNullOrBlank()) {
                    put("cookies_text", cookiesText)
                }
            }
            val conn = openConnection(
                urlString = "$normalized/download",
                method = "POST",
                apiKey = apiKey,
                readTimeoutMs = 60_000,
                isJson = true,
            )
            try {
                conn.outputStream.use { out ->
                    out.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                val code = conn.responseCode
                val body = readBody(conn, isError = code >= 400)
                if (code !in 200..299) {
                    error(extractErrorMessage(body, "Falha ao iniciar no servidor (HTTP $code)"))
                }
                val jobId = JSONObject(body).optString("job_id", "")
                if (jobId.isBlank()) error("Resposta inválida do servidor (sem job_id).")
                jobId
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun getDownloadStatus(
        baseUrl: String,
        apiKey: String,
        jobId: String,
    ): Result<RemoteDownloadStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            val conn = openConnection(
                urlString = "$normalized/download/$jobId/status",
                method = "GET",
                apiKey = apiKey,
                readTimeoutMs = 30_000,
            )
            try {
                val code = conn.responseCode
                val body = readBody(conn, isError = code >= 400)
                if (code !in 200..299) {
                    error(extractErrorMessage(body, "Erro ao consultar progresso (HTTP $code)"))
                }
                val obj = JSONObject(body)
                RemoteDownloadStatus(
                    jobId = obj.optString("job_id", jobId),
                    status = obj.optString("status", "error"),
                    progress = obj.optDouble("progress", 0.0).toFloat().coerceIn(0f, 100f),
                    speed = obj.optString("speed", ""),
                    etaSeconds = obj.optLong("eta_seconds", -1L),
                    filename = obj.optString("filename", ""),
                    filesize = obj.optLong("filesize", 0L),
                    error = obj.optString("error", ""),
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadResultFile(
        baseUrl: String,
        apiKey: String,
        jobId: String,
        outputDir: File,
        fallbackFilename: String,
        expectedBytes: Long,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            if (!outputDir.exists()) outputDir.mkdirs()

            val conn = openConnection(
                urlString = "$normalized/download/$jobId/file",
                method = "GET",
                apiKey = apiKey,
                readTimeoutMs = 120_000,
            )
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errBody = readBody(conn, isError = true)
                    error(extractErrorMessage(errBody, "Erro ao transferir arquivo (HTTP $code)"))
                }
                val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
                val safeName = fallbackFilename
                    .replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_")
                    .trim()
                    .ifBlank { "video_${System.currentTimeMillis()}.mp4" }
                val targetFile = File(outputDir, safeName)
                val tmpFile = File(outputDir, "$safeName.part")

                val startNs = System.nanoTime()
                var readTotal = 0L
                var lastReportMs = 0L
                val buffer = ByteArray(64 * 1024)

                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count <= 0) break
                            output.write(buffer, 0, count)
                            readTotal += count
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastReportMs >= 350L) {
                                lastReportMs = nowMs
                                val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                                val bytesPerSec = readTotal / elapsedSec
                                val percent = if (totalBytes > 0L) {
                                    ((readTotal * 100f) / totalBytes).coerceIn(0f, 100f)
                                } else {
                                    0f
                                }
                                val eta = if (totalBytes > readTotal && bytesPerSec > 100.0) {
                                    ((totalBytes - readTotal) / bytesPerSec).toLong()
                                } else {
                                    -1L
                                }
                                onProgress(
                                    DownloadProgressSnapshot(
                                        percent = percent,
                                        etaSeconds = eta,
                                        speedText = "${Formatters.formatBytesShort(bytesPerSec.toLong())}/s",
                                    ),
                                )
                            }
                        }
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                targetFile
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun cancelJob(
        baseUrl: String,
        apiKey: String,
        jobId: String,
    ) = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl) ?: return@withContext
        runCatching {
            val conn = openConnection(
                urlString = "$normalized/download/$jobId",
                method = "DELETE",
                apiKey = apiKey,
                readTimeoutMs = 15_000,
            )
            try {
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun openConnection(
        urlString: String,
        method: String,
        apiKey: String,
        readTimeoutMs: Int,
        isJson: Boolean = false,
    ): HttpURLConnection {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = readTimeoutMs
        conn.useCaches = false
        conn.setRequestProperty("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            conn.setRequestProperty("X-Api-Key", apiKey.trim())
        }
        if (isJson) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        return conn
    }

    private fun readBody(conn: HttpURLConnection, isError: Boolean): String {
        val stream = (if (isError) conn.errorStream else conn.inputStream) ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun extractErrorMessage(body: String, fallback: String): String {
        if (body.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(body)
            obj.optString("detail").ifBlank { obj.optString("error").ifBlank { fallback } }
        }.getOrDefault(fallback)
    }

    companion object {
        fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return null
            val candidate = when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.contains("://") -> return null
                else -> "https://$trimmed"
            }
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return candidate
        }
    }
}
