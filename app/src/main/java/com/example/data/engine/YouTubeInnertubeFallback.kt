package com.example.data.engine

import com.example.domain.model.VideoMetadata
import com.example.domain.util.MetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class YouTubeInnertubeFallback @Inject constructor() {

    private data class InnertubeClientSpec(
        val clientName: String,
        val clientVersion: String,
        val clientHeaderId: String,
        val userAgent: String,
        val extraContext: Map<String, Any> = emptyMap(),
        val includeThirdPartyEmbed: Boolean = false,
    )

    private val clientSpecs = listOf(
        InnertubeClientSpec(
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            clientHeaderId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extraContext = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32,
            ),
        ),
        InnertubeClientSpec(
            clientName = "WEB_EMBEDDED_PLAYER",
            clientVersion = "1.20250101.01.00",
            clientHeaderId = "56",
            userAgent = WEB_UA,
            includeThirdPartyEmbed = true,
        ),
        InnertubeClientSpec(
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            clientHeaderId = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            includeThirdPartyEmbed = true,
        ),
        InnertubeClientSpec(
            clientName = "IOS",
            clientVersion = "20.10.4",
            clientHeaderId = "5",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            extraContext = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone16,2",
                "osName" to "iPhone",
                "osVersion" to "18.3.2.22D82",
            ),
        ),
    )

    suspend fun fetchMetadataAndRawJson(url: String): Result<Pair<VideoMetadata, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val videoId = extractVideoId(url)
                    ?: error("Não foi possível identificar o ID do vídeo do YouTube.")
                val visitorData = fetchVisitorData() ?: fetchVisitorDataFromEmbed(videoId)
                val webViewCookie = runCatching {
                    android.webkit.CookieManager.getInstance().getCookie("https://www.youtube.com")
                }.getOrNull()?.takeIf { it.isNotBlank() }
                var lastReason = ""

                val attempts = buildList {
                    clientSpecs.forEach { add(it to null) }
                    if (!webViewCookie.isNullOrBlank()) {
                        add(clientSpecs[1] to webViewCookie)
                        add(clientSpecs[0] to webViewCookie)
                    }
                }

                for ((spec, cookieHeader) in attempts) {
                    val playerJson = requestPlayer(videoId, spec, visitorData, cookieHeader) ?: continue
                    val playability = playerJson.optJSONObject("playabilityStatus")
                    val status = playability?.optString("status", "").orEmpty()
                    if (status != "OK") {
                        lastReason = playability?.optString("reason", "").orEmpty()
                        continue
                    }

                    val normalizedJson = buildYtDlpCompatibleJson(url, videoId, playerJson, spec.userAgent)
                        ?: continue
                    val rawJson = normalizedJson.toString()
                    val metadata = MetadataParser.parseJson(url, rawJson)
                    if (metadata.formatOptions.none { !it.isSpecialPreset }) {
                        continue
                    }
                    return@runCatching metadata to rawJson
                }

                error(lastReason.ifBlank { "O YouTube pediu verificação anti-robô neste vídeo." })
            }
        }

    internal fun buildYtDlpCompatibleJson(
        requestedUrl: String,
        videoId: String,
        playerJson: JSONObject,
        userAgent: String,
    ): JSONObject? {
        val streamingData = playerJson.optJSONObject("streamingData") ?: return null
        val rawFormats = mutableListOf<JSONObject>()
        streamingData.optJSONArray("formats")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { rawFormats.add(it) }
            }
        }
        streamingData.optJSONArray("adaptiveFormats")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { rawFormats.add(it) }
            }
        }

        val mappedFormats = JSONArray()
        for (fmt in rawFormats) {
            val directUrl = fmt.optString("url", "").trim()
            if (directUrl.isBlank()) continue
            val itag = fmt.optInt("itag", 0)
            if (itag <= 0) continue

            val mimeType = fmt.optString("mimeType", "")
            val ext = parseExt(mimeType)
            val codecs = parseCodecs(mimeType)
            val width = fmt.optInt("width", 0)
            val height = fmt.optInt("height", 0)
            val isAudioOnly = mimeType.startsWith("audio/", ignoreCase = true) || (width == 0 && height == 0)

            val vcodec = if (isAudioOnly) "none" else (codecs.firstOrNull() ?: "avc1")
            val acodec = when {
                isAudioOnly -> codecs.firstOrNull() ?: "mp4a.40.2"
                codecs.size >= 2 -> codecs[1]
                mimeType.startsWith("video/", ignoreCase = true) && fmt.has("audioQuality") -> "mp4a.40.2"
                else -> "none"
            }

            val bitrateBps = fmt.optLong("bitrate", 0L)
            val tbrKbps = if (bitrateBps > 0L) bitrateBps / 1000.0 else 0.0
            val contentLength = fmt.optString("contentLength", "").toLongOrNull() ?: 0L
            val fps = fmt.optInt("fps", 0)

            mappedFormats.put(
                JSONObject().apply {
                    put("format_id", itag.toString())
                    put("ext", ext)
                    put("vcodec", vcodec)
                    put("acodec", acodec)
                    if (height > 0) put("height", height)
                    if (width > 0) put("width", width)
                    if (fps > 0) put("fps", fps)
                    if (contentLength > 0L) put("filesize", contentLength)
                    if (tbrKbps > 0.0) {
                        put("tbr", tbrKbps)
                        if (isAudioOnly) put("abr", tbrKbps)
                    }
                    put("url", directUrl)
                    put(
                        "http_headers",
                        JSONObject().apply {
                            put("User-Agent", userAgent)
                        },
                    )
                },
            )
        }

        if (mappedFormats.length() == 0) return null

        val details = playerJson.optJSONObject("videoDetails") ?: JSONObject()
        val thumbs = details.optJSONObject("thumbnail")?.optJSONArray("thumbnails") ?: JSONArray()
        val bestThumb = run {
            var bestUrl = ""
            var bestWidth = -1
            for (i in 0 until thumbs.length()) {
                val t = thumbs.optJSONObject(i) ?: continue
                val u = t.optString("url", "")
                val w = t.optInt("width", 0)
                if (u.startsWith("http") && w >= bestWidth) {
                    bestWidth = w
                    bestUrl = u
                }
            }
            bestUrl.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" }
        }

        return JSONObject().apply {
            put("id", videoId)
            put("title", details.optString("title", "Vídeo do YouTube"))
            put("uploader", details.optString("author", "YouTube"))
            put("channel", details.optString("author", "YouTube"))
            put("extractor", "youtube")
            put("extractor_key", "Youtube")
            put("webpage_url", "https://www.youtube.com/watch?v=$videoId")
            put("duration", details.optString("lengthSeconds", "0").toDoubleOrNull() ?: 0.0)
            details.optString("viewCount", "").toLongOrNull()?.let { put("view_count", it) }
            put("thumbnail", bestThumb)
            put("formats", mappedFormats)
        }
    }

    private fun requestPlayer(
        videoId: String,
        spec: InnertubeClientSpec,
        visitorData: String?,
        cookieHeader: String? = null,
    ): JSONObject? {
        return runCatching {
            val clientObj = JSONObject().apply {
                put("clientName", spec.clientName)
                put("clientVersion", spec.clientVersion)
                put("hl", "pt")
                put("gl", "BR")
                if (!visitorData.isNullOrBlank()) {
                    put("visitorData", visitorData)
                }
                spec.extraContext.forEach { (k, v) -> put(k, v) }
            }
            val contextObj = JSONObject().apply {
                put("client", clientObj)
                if (spec.includeThirdPartyEmbed) {
                    put(
                        "thirdParty",
                        JSONObject().apply {
                            put("embedUrl", "https://www.youtube.com/")
                        },
                    )
                }
            }
            val body = JSONObject().apply {
                put("context", contextObj)
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }

            val conn = (URL(PLAYER_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 14_000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", spec.userAgent)
                setRequestProperty("X-YouTube-Client-Name", spec.clientHeaderId)
                setRequestProperty("X-YouTube-Client-Version", spec.clientVersion)
                setRequestProperty("Origin", "https://www.youtube.com")
                if (!visitorData.isNullOrBlank()) {
                    setRequestProperty("X-Goog-Visitor-Id", visitorData)
                }
                if (!cookieHeader.isNullOrBlank()) {
                    setRequestProperty("Cookie", cookieHeader)
                }
            }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) return@runCatching null
                val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(raw)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun fetchVisitorData(): String? {
        return runCatching {
            val conn = (URL(SW_JS_DATA_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                useCaches = false
                setRequestProperty("User-Agent", WEB_UA)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                VISITOR_REGEX.find(text)?.groupValues?.getOrNull(1)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun fetchVisitorDataFromEmbed(videoId: String): String? {
        return runCatching {
            val conn = (URL("https://www.youtube.com/embed/$videoId").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                useCaches = false
                setRequestProperty("User-Agent", WEB_UA)
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                VISITOR_REGEX.find(text)?.groupValues?.getOrNull(1)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun parseExt(mimeType: String): String {
        val lower = mimeType.lowercase()
        return when {
            "video/mp4" in lower -> "mp4"
            "video/webm" in lower -> "webm"
            "audio/mp4" in lower -> "m4a"
            "audio/webm" in lower -> "webm"
            else -> "mp4"
        }
    }

    private fun parseCodecs(mimeType: String): List<String> {
        val match = CODECS_REGEX.find(mimeType) ?: return emptyList()
        return match.groupValues[1]
            .split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    companion object {
        private const val PLAYER_ENDPOINT = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        private const val SW_JS_DATA_URL = "https://www.youtube.com/sw.js_data"
        private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        private val VISITOR_REGEX = Regex(""""(Cgt[A-Za-z0-9_=-]{10,})"""")
        private val CODECS_REGEX = Regex("""codecs="([^"]+)"""")
        private val YOUTUBE_ID_REGEX = Regex(
            """(?:youtu\.be/|youtube(?:-nocookie)?\.com/(?:watch\?(?:.*&)?v=|shorts/|live/|embed/|v/))([A-Za-z0-9_-]{11})""",
            RegexOption.IGNORE_CASE,
        )

        fun extractVideoId(url: String): String? =
            YOUTUBE_ID_REGEX.find(url.trim())?.groupValues?.getOrNull(1)
    }
}
