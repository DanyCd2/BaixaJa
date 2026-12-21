package com.example.data.engine

import com.example.domain.model.VideoMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Probes exact byte lengths via HTTP HEAD (with Range: bytes=0-0 fallback) for direct
 * progressive streams (e.g., Facebook SD/HD, Instagram, TikTok) whose extractor JSON
 * omits filesize and bitrate metadata.
 */
@Singleton
class FormatSizeProber @Inject constructor() {

    suspend fun enrichMissingSizes(
        metadata: VideoMetadata,
        rawJson: String,
    ): VideoMetadata = withContext(Dispatchers.IO) {
        if (metadata.isPlaylist || rawJson.isBlank()) return@withContext metadata
        val missingTargets = metadata.formatOptions.filter {
            !it.isSpecialPreset && it.estimatedBytes <= 0L
        }
        if (missingTargets.isEmpty()) return@withContext metadata

        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return@withContext metadata
        val rootHeaders = extractHeaders(root.optJSONObject("http_headers"))
        val formatsArray = root.optJSONArray("formats") ?: JSONArray()
        val formatMap = linkedMapOf<String, Pair<String, Map<String, String>>>()

        if (formatsArray.length() > 0) {
            for (i in 0 until formatsArray.length()) {
                val f = formatsArray.optJSONObject(i) ?: continue
                val id = f.optString("format_id", "").trim()
                val url = f.optString("url", "").trim()
                val protocol = f.optString("protocol", "").trim().lowercase()
                if (id.isBlank() || !isProbeableHttpUrl(url, protocol)) continue
                val fmtHeaders = extractHeaders(f.optJSONObject("http_headers"))
                formatMap[id] = url to (rootHeaders + fmtHeaders)
            }
        } else {
            val id = root.optString("format_id", "").trim()
            val url = root.optString("url", "").trim()
            val protocol = root.optString("protocol", "").trim().lowercase()
            if (id.isNotBlank() && isProbeableHttpUrl(url, protocol)) {
                formatMap[id] = url to rootHeaders
            }
        }
        if (formatMap.isEmpty()) return@withContext metadata

        val targetsToProbe = missingTargets
            .filter { formatMap.containsKey(it.id) }
            .take(MAX_PROBED_FORMATS)
        if (targetsToProbe.isEmpty()) return@withContext metadata

        val resolvedSizes = coroutineScope {
            targetsToProbe.map { opt ->
                async {
                    val (url, headers) = formatMap[opt.id] ?: return@async (opt.id to 0L)
                    opt.id to probeContentLength(url, headers)
                }
            }.awaitAll().toMap()
        }

        if (resolvedSizes.values.none { it > 0L }) return@withContext metadata

        val updatedReal = metadata.formatOptions.map { option ->
            val probed = resolvedSizes[option.id] ?: 0L
            if (!option.isSpecialPreset && option.estimatedBytes <= 0L && probed > 0L) {
                option.copy(
                    estimatedBytes = probed,
                    isApproximateSize = false,
                )
            } else {
                option
            }
        }

        val bestVideoSize = updatedReal
            .filter { !it.isSpecialPreset && !it.isAudioOnly }
            .maxOfOrNull { it.estimatedBytes }
            ?: 0L
        val smallestVideoSize = updatedReal
            .filter { !it.isSpecialPreset && !it.isAudioOnly && it.estimatedBytes > 0L }
            .minOfOrNull { it.estimatedBytes }
            ?: 0L

        val finalOptions = updatedReal.map { option ->
            when {
                option.id == "preset_best" && option.estimatedBytes <= 0L && bestVideoSize > 0L ->
                    option.copy(estimatedBytes = bestVideoSize, isApproximateSize = true)
                option.id == "preset_smallest" && option.estimatedBytes <= 0L && smallestVideoSize > 0L ->
                    option.copy(estimatedBytes = smallestVideoSize, isApproximateSize = true)
                else -> option
            }
        }

        metadata.copy(formatOptions = finalOptions)
    }

    private fun probeContentLength(url: String, headers: Map<String, String>): Long {
        val fromHead = runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                applyHeaders(this, headers)
            }
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    parseTotalBytes(
                        contentLengthHeader = conn.getHeaderField("Content-Length"),
                        contentRangeHeader = conn.getHeaderField("Content-Range"),
                    )
                } else {
                    0L
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(0L)

        if (fromHead > 0L) return fromHead

        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                applyHeaders(this, headers)
                setRequestProperty("Range", "bytes=0-0")
            }
            try {
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_PARTIAL || code in 200..299) {
                    parseTotalBytes(
                        contentLengthHeader = if (code == HttpURLConnection.HTTP_PARTIAL) {
                            null
                        } else {
                            conn.getHeaderField("Content-Length")
                        },
                        contentRangeHeader = conn.getHeaderField("Content-Range"),
                    )
                } else {
                    0L
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(0L)
    }

    private fun applyHeaders(conn: HttpURLConnection, headers: Map<String, String>) {
        var hasUa = false
        headers.forEach { (k, v) ->
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            if (!k.equals("Accept-Encoding", ignoreCase = true) &&
                !k.equals("Range", ignoreCase = true)
            ) {
                conn.setRequestProperty(k, v)
            }
        }
        if (!hasUa) {
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
        }
    }

    private fun extractHeaders(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next() ?: continue
            val v = obj.optString(k, "").trim()
            if (v.isNotBlank()) out[k] = v
        }
        return out
    }

    companion object {
        private const val MAX_PROBED_FORMATS = 6
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 3_500

        private val UNSUPPORTED_PROTOCOLS = listOf("m3u8", "hls", "dash", "ism", "rtmp", "rtsp", "http_dash_segments")

        internal fun isProbeableHttpUrl(url: String, protocol: String): Boolean {
            if (url.isBlank()) return false
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
            val path = lower.substringBefore("?").substringBefore("#")
            if (path.endsWith(".m3u8") || path.endsWith(".mpd")) return false
            if (protocol.isNotBlank() && UNSUPPORTED_PROTOCOLS.any { it in protocol }) return false
            return true
        }

        internal fun parseTotalBytes(
            contentLengthHeader: String?,
            contentRangeHeader: String?,
        ): Long {
            val rangeTotal = contentRangeHeader
                ?.substringAfter("/", "")
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "*" }
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
            if (rangeTotal != null) return rangeTotal

            return contentLengthHeader
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: 0L
        }
    }
}
