package com.example.data.engine

import com.example.domain.util.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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

class RemoteUnreachableException(message: String, cause: Throwable? = null) : IOException(message, cause)
class RemoteNxDomainException(val host: String) : UnknownHostException("NXDOMAIN: $host")

@Singleton
class RemoteServerClient @Inject constructor() {

    private val dohCache = ConcurrentHashMap<String, Pair<Long, List<InetAddress>>>()

    private val dohBootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val fallbackDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            return try {
                Dns.SYSTEM.lookup(hostname)
            } catch (sysErr: UnknownHostException) {
                val resolved = resolveViaDoh(hostname)
                if (resolved.isNotEmpty()) {
                    resolved
                } else {
                    throw sysErr
                }
            }
        }
    }

    private val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(fallbackDns)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun resolveViaDoh(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim().lowercase()
        dohCache[cleanHost]?.let { (cachedAt, addrs) ->
            if (System.currentTimeMillis() - cachedAt < 300_000L && addrs.isNotEmpty()) {
                return addrs
            }
        }
        val encoded = URLEncoder.encode(cleanHost, "UTF-8")
        val endpoints = listOf(
            "https://8.8.8.8/resolve?name=$encoded&type=A",
            "https://1.1.1.1/dns-query?name=$encoded&type=A",
        )
        var sawNxDomain = false
        for (url in endpoints) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "application/dns-json")
                    .build()
                dohBootstrapClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val status = runCatching { JSONObject(body).optInt("Status", -1) }.getOrDefault(-1)
                    if (status == 3) {
                        sawNxDomain = true
                    }
                    parseDohIpv4Addresses(cleanHost, body)
                }
            }.getOrNull()
            if (!res.isNullOrEmpty()) {
                dohCache[cleanHost] = System.currentTimeMillis() to res
                return res
            }
        }
        if (sawNxDomain) {
            throw RemoteNxDomainException(cleanHost)
        }
        return emptyList()
    }

    suspend fun checkHealth(
        baseUrl: String,
        apiKey: String = "",
    ): Result<RemoteHealthInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida. Use https://seu-servidor.onrender.com")
            val req = newRequest("$normalized/health", apiKey)
                .get()
                .build()
            clientWithReadTimeout(60).newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(body, "Servidor respondeu HTTP ${resp.code}")
                    if (resp.code >= 500) throw RemoteUnreachableException(msg)
                    error(msg)
                }
                val obj = JSONObject(body)
                RemoteHealthInfo(
                    ok = obj.optBoolean("ok", false),
                    ytDlpVersion = obj.optString("yt_dlp_version", "yt-dlp"),
                    hasFfmpeg = obj.optBoolean("ffmpeg", false),
                    authRequired = obj.optBoolean("auth_required", false),
                )
            }
        }.recoverCatching { throw mapConnectionError(baseUrl, it) }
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
            val req = newRequest("$normalized/analyze", apiKey)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            clientWithReadTimeout(110).newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(body, "Falha no servidor (HTTP ${resp.code})")
                    if (resp.code in listOf(500, 502, 503, 504)) {
                        throw RemoteUnreachableException(msg)
                    }
                    error(msg)
                }
                val obj = JSONObject(body)
                val rawJson = obj.optString("raw_json", "")
                if (rawJson.isBlank()) {
                    error("O servidor não retornou os dados do vídeo.")
                }
                rawJson
            }
        }.recoverCatching { throw mapConnectionError(baseUrl, it) }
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
            val req = newRequest("$normalized/download", apiKey)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            clientWithReadTimeout(60).newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(body, "Falha ao iniciar no servidor (HTTP ${resp.code})")
                    if (resp.code in listOf(500, 502, 503, 504)) throw RemoteUnreachableException(msg)
                    error(msg)
                }
                val jobId = JSONObject(body).optString("job_id", "")
                if (jobId.isBlank()) error("Resposta inválida do servidor (sem job_id).")
                jobId
            }
        }.recoverCatching { throw mapConnectionError(baseUrl, it) }
    }

    suspend fun getDownloadStatus(
        baseUrl: String,
        apiKey: String,
        jobId: String,
    ): Result<RemoteDownloadStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            val req = newRequest("$normalized/download/$jobId/status", apiKey)
                .get()
                .build()
            clientWithReadTimeout(30).newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = extractErrorMessage(body, "Erro ao consultar progresso (HTTP ${resp.code})")
                    if (resp.code in listOf(500, 502, 503, 504)) throw RemoteUnreachableException(msg)
                    error(msg)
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
            }
        }.recoverCatching { throw mapConnectionError(baseUrl, it) }
    }

    suspend fun downloadResultFile(
        baseUrl: String,
        apiKey: String,
        jobId: String,
        outputDir: File,
        fallbackFilename: String,
        expectedBytes: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val normalized = normalizeBaseUrl(baseUrl)
                ?: error("URL do servidor inválida.")
            if (!outputDir.exists()) outputDir.mkdirs()

            val req = newRequest("$normalized/download/$jobId/file", apiKey)
                .get()
                .build()
            clientWithReadTimeout(120).newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val msg = extractErrorMessage(errBody, "Erro ao transferir arquivo (HTTP ${resp.code})")
                    if (resp.code in listOf(500, 502, 503, 504)) throw RemoteUnreachableException(msg)
                    error(msg)
                }
                val body = resp.body ?: error("Servidor enviou resposta vazia.")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedBytes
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

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        while (true) {
                            if (isCancelled()) {
                                throw kotlinx.coroutines.CancellationException("Download pausado.")
                            }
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
            }
        }.recoverCatching { throw mapConnectionError(baseUrl, it) }
    }

    suspend fun cancelJob(
        baseUrl: String,
        apiKey: String,
        jobId: String,
    ) = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl) ?: return@withContext
        runCatching {
            val req = newRequest("$normalized/download/$jobId", apiKey)
                .delete()
                .build()
            clientWithReadTimeout(15).newCall(req).execute().close()
        }
    }

    private fun clientWithReadTimeout(readTimeoutSeconds: Long): OkHttpClient {
        return baseClient.newBuilder()
            .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
            .build()
    }

    private fun newRequest(url: String, apiKey: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .apply {
                if (apiKey.isNotBlank()) {
                    header("X-Api-Key", apiKey.trim())
                }
            }
    }

    private fun extractErrorMessage(body: String, fallback: String): String {
        if (body.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(body)
            obj.optString("detail").ifBlank { obj.optString("error").ifBlank { fallback } }
        }.getOrDefault(fallback)
    }

    private fun mapConnectionError(baseUrl: String, error: Throwable): Throwable {
        if (error is RemoteUnreachableException) return error
        val host = normalizeBaseUrl(baseUrl)?.let { runCatching { URI(it).host }.getOrNull() }
            ?: baseUrl.trim()
        return when (error) {
            is RemoteNxDomainException -> RemoteUnreachableException(
                "O endereço \"${error.host}\" não existe no DNS público (NXDOMAIN). Copie a URL exata do painel do Render.",
                error,
            )
            is UnknownHostException -> RemoteUnreachableException(
                "Servidor \"$host\" não encontrado. Confira a URL no painel do Render ou sua internet.",
                error,
            )
            is SocketTimeoutException -> RemoteUnreachableException(
                "O servidor \"$host\" demorou para responder (pode estar acordando). Tente novamente.",
                error,
            )
            is ConnectException -> RemoteUnreachableException(
                "Não foi possível conectar ao servidor \"$host\".",
                error,
            )
            else -> error
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()
        private val IPV4_REGEX = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")

        internal fun parseDohIpv4Addresses(hostname: String, jsonBody: String): List<InetAddress> {
            if (jsonBody.isBlank()) return emptyList()
            return runCatching {
                val obj = JSONObject(jsonBody)
                val answers = obj.optJSONArray("Answer") ?: return emptyList()
                val out = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val item = answers.optJSONObject(i) ?: continue
                    if (item.optInt("type", -1) != 1) continue
                    val ipStr = item.optString("data", "").trim()
                    if (!IPV4_REGEX.matches(ipStr)) continue
                    val parts = ipStr.split('.')
                    val bytes = ByteArray(4)
                    var valid = true
                    for (idx in 0..3) {
                        val v = parts[idx].toIntOrNull()
                        if (v == null || v !in 0..255) {
                            valid = false
                            break
                        }
                        bytes[idx] = v.toByte()
                    }
                    if (valid) {
                        out.add(InetAddress.getByAddress(hostname, bytes))
                    }
                }
                out
            }.getOrDefault(emptyList())
        }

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
