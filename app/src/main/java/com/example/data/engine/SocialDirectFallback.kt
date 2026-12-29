package com.example.data.engine

import com.example.domain.model.VideoMetadata
import com.example.domain.util.MetadataParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Direct zero-login extractors for public Telegram channel posts (via ?embed=1 / /s/ HTML)
 * and TikTok videos (via TikWM public API + direct webpage rehydration fallback).
 * Returns standard yt-dlp-compatible JSON so MetadataParser, FormatSizeProber, and
 * DirectStreamDownloader handle them natively without extra Python/yt-dlp failures.
 */
@Singleton
class SocialDirectFallback @Inject constructor() {

    fun isPublicTelegramPostUrl(url: String): Boolean = parseTelegramPostRef(url) != null

    fun isTikTokUrl(url: String): Boolean {
        val host = runCatching {
            URI(url.trim()).host?.lowercase()?.removePrefix("www.")?.removePrefix("m.").orEmpty()
        }.getOrDefault("")
        return host == "tiktok.com" ||
            host.endsWith(".tiktok.com") ||
            host == "vm.tiktok.com" ||
            host == "vt.tiktok.com"
    }

    suspend fun fetchTelegramMetadataAndRawJson(url: String): Result<Pair<VideoMetadata, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val ref = parseTelegramPostRef(url)
                    ?: error("Apenas publicações de canais públicos do Telegram (t.me/canal/123) são compatíveis.")
                val embedUrl = "https://t.me/${ref.channel}/${ref.postId}?embed=1&mode=tme"
                val embedHtml = httpGetText(
                    url = embedUrl,
                    referer = "https://t.me/",
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                ).orEmpty()

                var parsedJson = if (embedHtml.isNotBlank()) {
                    parseTelegramEmbedHtml(url, ref.channel, ref.postId, embedHtml)
                } else {
                    null
                }

                if (parsedJson == null) {
                    val previewUrl = "https://t.me/s/${ref.channel}/${ref.postId}"
                    val previewHtml = httpGetText(
                        url = previewUrl,
                        referer = "https://t.me/",
                        connectTimeoutMs = CONNECT_TIMEOUT_MS,
                        readTimeoutMs = READ_TIMEOUT_MS,
                    ).orEmpty()
                    if (previewHtml.isNotBlank()) {
                        parsedJson = parseTelegramEmbedHtml(
                            requestedUrl = url,
                            channel = ref.channel,
                            postId = ref.postId,
                            html = sliceTelegramPostBlock(previewHtml, ref.channel, ref.postId),
                        )
                    }
                }

                if (parsedJson == null) {
                    val combinedLower = embedHtml.lowercase()
                    val tooLargeForWeb = "media is too big" in combinedLower ||
                        "not_supported" in combinedLower ||
                        "not supported in your browser" in combinedLower ||
                        "tgme_widget_message_video_player" in combinedLower
                    if (tooLargeForWeb) {
                        val durText = TG_DURATION_REGEX.find(embedHtml)?.groupValues?.getOrNull(1)?.trim()
                        val durSuffix = if (!durText.isNullOrBlank()) " (duração: $durText)" else ""
                        error("O Telegram bloqueia na web vídeos grandes (>20 MB), mesmo em canais públicos$durSuffix. Sites que baixam esse arquivo usam a API oficial do Telegram (MTProto).")
                    }
                    error("Não foi possível extrair o vídeo deste link do Telegram. Confira se o canal é público (t.me/canal/123).")
                }

                val rawJson = parsedJson.toString()
                val metadata = MetadataParser.parseJson(url, rawJson)
                if (metadata.formatOptions.none { !it.isSpecialPreset }) {
                    error("Nenhum vídeo encontrado nesta publicação do Telegram.")
                }
                metadata to rawJson
            }
        }

    suspend fun fetchTikTokMetadataAndRawJson(url: String): Result<Pair<VideoMetadata, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolvedUrl = url.trim()
                val tikwmJson = fetchTikWmJson(resolvedUrl)

                val pageHtml = httpGetText(
                    url = resolvedUrl,
                    referer = "https://www.tiktok.com/",
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                ).orEmpty()

                val rehydrationJson = if (pageHtml.isNotBlank()) {
                    parseTikTokRehydrationHtml(resolvedUrl, pageHtml)
                } else {
                    null
                }

                if (tikwmJson != null && rehydrationJson != null) {
                    mergeSmallerRehydrationVariants(tikwmJson, rehydrationJson)
                }

                if (tikwmJson != null) {
                    val rawJson = tikwmJson.toString()
                    val metadata = MetadataParser.parseJson(resolvedUrl, rawJson)
                    if (metadata.formatOptions.any { !it.isSpecialPreset }) {
                        return@runCatching metadata to rawJson
                    }
                }
                if (rehydrationJson != null) {
                    val rawJson = rehydrationJson.toString()
                    val metadata = MetadataParser.parseJson(resolvedUrl, rawJson)
                    if (metadata.formatOptions.any { !it.isSpecialPreset }) {
                        return@runCatching metadata to rawJson
                    }
                }

                error("Não foi possível extrair este vídeo do TikTok. Verifique se o vídeo é público.")
            }
        }

    private fun mergeSmallerRehydrationVariants(tikwmJson: JSONObject, rehydrationJson: JSONObject) {
        val targetFormats = tikwmJson.optJSONArray("formats") ?: return
        val sourceFormats = rehydrationJson.optJSONArray("formats") ?: return

        var smallestVideoBytes = Long.MAX_VALUE
        val existingSizes = mutableSetOf<Long>()
        for (i in 0 until targetFormats.length()) {
            val f = targetFormats.optJSONObject(i) ?: continue
            if (f.optString("vcodec", "none") == "none") continue
            val size = f.optLong("filesize", 0L)
            if (size > 0L) {
                existingSizes.add(size)
                if (size < smallestVideoBytes) smallestVideoBytes = size
            }
        }

        for (i in 0 until sourceFormats.length()) {
            val src = sourceFormats.optJSONObject(i) ?: continue
            val size = src.optLong("filesize", 0L)
            if (size <= 0L) continue
            val isDuplicateSize = existingSizes.any { existing ->
                kotlin.math.abs(existing - size) <= (existing * 0.05).toLong().coerceAtLeast(100_000L)
            }
            val isClearlySmaller = smallestVideoBytes == Long.MAX_VALUE || size < (smallestVideoBytes * 0.85).toLong()
            if (!isDuplicateSize && isClearlySmaller) {
                targetFormats.put(src)
                existingSizes.add(size)
                if (size < smallestVideoBytes) smallestVideoBytes = size
            }
        }
    }

    private fun fetchTikWmJson(videoUrl: String): JSONObject? {
        return runCatching {
            val encoded = URLEncoder.encode(videoUrl, "UTF-8")
            val apiUrl = "https://www.tikwm.com/api/?url=$encoded&hd=1"
            val body = httpGetText(
                url = apiUrl,
                referer = "https://www.tikwm.com/",
                accept = "application/json",
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ) ?: return@runCatching null
            parseTikWmResponse(videoUrl, body)
        }.getOrNull()
    }

    internal fun parseTikWmResponse(requestedUrl: String, responseBody: String): JSONObject? {
        val root = runCatching { JSONObject(responseBody) }.getOrNull() ?: return null
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data") ?: return null

        val hdUrl = data.optString("hdplay", "").trim()
        val playUrl = data.optString("play", "").trim()
        val wmUrl = data.optString("wmplay", "").trim()
        val musicUrl = data.optString("music", "").trim()

        val formats = JSONArray()
        val headersObj = JSONObject().apply {
            put("User-Agent", WEB_UA)
            put("Referer", "https://www.tikwm.com/")
        }

        fun absUrl(raw: String): String {
            return when {
                raw.startsWith("http://") || raw.startsWith("https://") -> raw
                raw.startsWith("/") -> "https://www.tikwm.com$raw"
                else -> ""
            }
        }

        val resolvedHd = absUrl(hdUrl)
        val resolvedPlay = absUrl(playUrl)
        val resolvedWm = absUrl(wmUrl)
        val resolvedMusic = absUrl(musicUrl)

        val hdSize = data.optLong("hd_size", 0L)
        val sdSize = data.optLong("size", 0L)
        val wmSize = data.optLong("wm_size", 0L)
        val hdIsSameSizeAsSd = hdSize > 0L && sdSize > 0L && hdSize == sdSize

        if (resolvedHd.isNotBlank() && resolvedHd != resolvedPlay && !hdIsSameSizeAsSd) {
            formats.put(
                JSONObject().apply {
                    put("format_id", "hd")
                    put("format_note", "HD sem marca")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    if (hdSize > 0L) put("filesize", hdSize)
                    put("url", resolvedHd)
                    put("http_headers", headersObj)
                },
            )
        }
        if (resolvedPlay.isNotBlank()) {
            formats.put(
                JSONObject().apply {
                    put("format_id", "sd")
                    put("format_note", "Padrão sem marca")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    if (sdSize > 0L) put("filesize", sdSize)
                    put("url", resolvedPlay)
                    put("http_headers", headersObj)
                },
            )
        } else if (resolvedHd.isNotBlank() && formats.length() == 0) {
            formats.put(
                JSONObject().apply {
                    put("format_id", "hd")
                    put("format_note", "HD sem marca")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    if (hdSize > 0L) put("filesize", hdSize)
                    put("url", resolvedHd)
                    put("http_headers", headersObj)
                },
            )
        }
        if (resolvedWm.isNotBlank() && resolvedWm != resolvedPlay && resolvedWm != resolvedHd) {
            formats.put(
                JSONObject().apply {
                    put("format_id", "wm")
                    put("format_note", "Com marca d'água")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    if (wmSize > 0L) put("filesize", wmSize)
                    put("url", resolvedWm)
                    put("http_headers", headersObj)
                },
            )
        }
        if (resolvedMusic.isNotBlank()) {
            formats.put(
                JSONObject().apply {
                    put("format_id", "music")
                    put("format_note", "Áudio original")
                    put("ext", "mp3")
                    put("protocol", "https")
                    put("vcodec", "none")
                    put("acodec", "mp3")
                    put("url", resolvedMusic)
                    put("http_headers", headersObj)
                },
            )
        }

        if (formats.length() == 0) return null

        val authorObj = data.optJSONObject("author")
        val authorName = authorObj?.optString("nickname", "").orEmpty()
            .ifBlank { authorObj?.optString("unique_id", "").orEmpty() }
            .ifBlank { "TikTok" }
        val title = data.optString("title", "").trim().ifBlank { "Vídeo do TikTok - $authorName" }
        val thumb = absUrl(data.optString("origin_cover", "").ifBlank { data.optString("cover", "") })
        val duration = data.optDouble("duration", 0.0).coerceAtLeast(0.0)
        val id = data.optString("id", "").ifBlank { "tiktok_${System.currentTimeMillis()}" }

        return JSONObject().apply {
            put("id", id)
            put("title", title.take(120))
            put("uploader", authorName)
            put("channel", authorName)
            put("extractor", "TikTok")
            put("extractor_key", "TikTok")
            put("webpage_url", requestedUrl)
            put("duration", duration)
            if (thumb.isNotBlank()) put("thumbnail", thumb)
            put("formats", formats)
        }
    }

    internal fun parseTikTokRehydrationHtml(requestedUrl: String, html: String): JSONObject? {
        val scriptMatch = TIKTOK_REHYDRATION_REGEX.find(html) ?: return null
        val jsonText = scriptMatch.groupValues.getOrNull(1)?.trim().orEmpty()
        if (jsonText.isBlank()) return null

        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val itemStruct = root
            .optJSONObject("__DEFAULT_SCOPE__")
            ?.optJSONObject("webapp.video-detail")
            ?.optJSONObject("itemInfo")
            ?.optJSONObject("itemStruct")
            ?: return null

        val video = itemStruct.optJSONObject("video") ?: return null
        val playAddr = video.optString("playAddr", "").trim()
        val downloadAddr = video.optString("downloadAddr", "").trim()
        val bestUrl = playAddr.ifBlank { downloadAddr }
        if (!bestUrl.startsWith("http")) return null

        val headersObj = JSONObject().apply {
            put("User-Agent", WEB_UA)
            put("Referer", "https://www.tiktok.com/")
        }

        val formats = JSONArray()
        val bitrateInfo = video.optJSONArray("bitrateInfo")
        if (bitrateInfo != null) {
            for (i in 0 until bitrateInfo.length()) {
                val br = bitrateInfo.optJSONObject(i) ?: continue
                val pAddr = br.optJSONObject("PlayAddr") ?: continue
                val urlList = pAddr.optJSONArray("UrlList") ?: continue
                val candidateUrl = (0 until urlList.length())
                    .mapNotNull { urlList.optString(it).takeIf { u -> u.startsWith("http") } }
                    .firstOrNull()
                    ?: continue
                val width = pAddr.optInt("Width", 0)
                val height = pAddr.optInt("Height", 0)
                val shortSide = if (width > 0 && height > 0) minOf(width, height) else height
                val dataSize = pAddr.optLong("DataSize", 0L)
                val gear = br.optString("GearName", "tt_$i").ifBlank { "tt_$i" }
                val gearLower = gear.lowercase()
                val gearHeight = Regex("""_(\d{3,4})_""").find(gearLower)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?.takeIf { it in 144..2160 }
                    ?: video.optString("ratio", "").removeSuffix("p").toIntOrNull()?.takeIf { it in 144..2160 }
                    ?: shortSide
                val label = when {
                    gearHeight > 0 && ("lowest" in gearLower || "lower" in gearLower || "adapt" in gearLower) ->
                        "${gearHeight}p Econômica"
                    gearHeight > 0 && "normal" in gearLower ->
                        "${gearHeight}p Normal"
                    gearHeight > 0 -> "${gearHeight}p"
                    "lowest" in gearLower -> "Econômica"
                    else -> "Padrão"
                }
                formats.put(
                    JSONObject().apply {
                        put("format_id", gear)
                        put("format_note", label)
                        put("ext", "mp4")
                        put("protocol", "https")
                        put("vcodec", "h264")
                        put("acodec", "aac")
                        if (width > 0) put("width", width)
                        if (shortSide > 0) put("height", shortSide)
                        if (dataSize > 0L) put("filesize", dataSize)
                        put("url", candidateUrl)
                        put("http_headers", headersObj)
                    },
                )
            }
        }
        if (formats.length() == 0) {
            val h = video.optInt("height", 0)
            val w = video.optInt("width", 0)
            formats.put(
                JSONObject().apply {
                    put("format_id", "play")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    if (w > 0) put("width", w)
                    if (h > 0) put("height", h)
                    put("url", bestUrl)
                    put("http_headers", headersObj)
                },
            )
        }

        val authorObj = itemStruct.optJSONObject("author")
        val author = authorObj?.optString("nickname", "").orEmpty()
            .ifBlank { authorObj?.optString("uniqueId", "").orEmpty() }
            .ifBlank { "TikTok" }
        val desc = itemStruct.optString("desc", "").trim().ifBlank { "Vídeo do TikTok - $author" }
        val thumb = video.optString("originCover", "").ifBlank { video.optString("cover", "") }
        val duration = video.optDouble("duration", 0.0).coerceAtLeast(0.0)
        val id = itemStruct.optString("id", "").ifBlank { "tiktok_${System.currentTimeMillis()}" }

        return JSONObject().apply {
            put("id", id)
            put("title", desc.take(120))
            put("uploader", author)
            put("channel", author)
            put("extractor", "TikTok")
            put("extractor_key", "TikTok")
            put("webpage_url", requestedUrl)
            put("duration", duration)
            if (thumb.startsWith("http")) put("thumbnail", thumb)
            put("formats", formats)
        }
    }

    internal fun parseTelegramEmbedHtml(
        requestedUrl: String,
        channel: String,
        postId: String,
        html: String,
    ): JSONObject? {
        val rawVideoUrls = linkedSetOf<String>()
        VIDEO_SRC_REGEX.findAll(html).forEach { match ->
            val candidate = htmlUnescape(match.groupValues[1].trim())
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                rawVideoUrls.add(candidate)
            }
        }
        SOURCE_SRC_REGEX.findAll(html).forEach { match ->
            val candidate = htmlUnescape(match.groupValues[1].trim())
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                rawVideoUrls.add(candidate)
            }
        }
        if (rawVideoUrls.isEmpty()) return null

        val orderedUrls = rawVideoUrls.sortedByDescending { u ->
            when {
                "telesco.pe" in u.lowercase() -> 3
                ".mp4" in u.lowercase() -> 2
                else -> 1
            }
        }

        val ownerName = TG_OWNER_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::stripHtmlAndUnescape)
            ?.takeIf { it.isNotBlank() }
            ?: channel

        val caption = TG_TEXT_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::stripHtmlAndUnescape)
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            ?.take(100)
            ?.takeIf { it.isNotBlank() }
            ?: "Vídeo de $ownerName #$postId"

        val thumb = TG_THUMB_BG_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::htmlUnescape)
            ?.takeIf { it.startsWith("http") }
            ?: TG_OG_IMAGE_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?.let(::htmlUnescape)
                ?.takeIf { it.startsWith("http") }
            ?: ""

        val durationSec = TG_DURATION_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?.let(::parseDurationSeconds)
            ?: 0.0

        val headersObj = JSONObject().apply {
            put("User-Agent", WEB_UA)
            put("Referer", "https://t.me/")
        }

        val formats = JSONArray()
        orderedUrls.forEachIndexed { idx, videoUrl ->
            formats.put(
                JSONObject().apply {
                    put("format_id", if (idx == 0) "tg_video" else "tg_video_$idx")
                    put("format_note", "Telegram MP4")
                    put("ext", "mp4")
                    put("protocol", "https")
                    put("vcodec", "h264")
                    put("acodec", "aac")
                    put("url", videoUrl)
                    put("http_headers", headersObj)
                },
            )
        }

        return JSONObject().apply {
            put("id", "${channel}_$postId")
            put("title", caption)
            put("uploader", ownerName)
            put("channel", ownerName)
            put("extractor", "Telegram")
            put("extractor_key", "Telegram")
            put("webpage_url", requestedUrl)
            put("duration", durationSec)
            if (thumb.isNotBlank()) put("thumbnail", thumb)
            put("formats", formats)
        }
    }

    private fun sliceTelegramPostBlock(html: String, channel: String, postId: String): String {
        val marker = """data-post="$channel/$postId""""
        val idx = html.indexOf(marker, ignoreCase = true)
        if (idx < 0) return html
        val nextPostIdx = html.indexOf("""data-post="""", idx + marker.length, ignoreCase = true)
        return if (nextPostIdx > idx) html.substring(idx, nextPostIdx) else html.substring(idx)
    }

    private fun httpGetText(
        url: String,
        referer: String,
        cookieHeader: String? = null,
        accept: String = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): String? {
        return runCatching {
            var currentUrl = url
            var redirects = 0
            while (redirects <= 5) {
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    useCaches = false
                    setRequestProperty("User-Agent", WEB_UA)
                    setRequestProperty("Accept", accept)
                    setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")
                    setRequestProperty("Referer", referer)
                    if (!cookieHeader.isNullOrBlank()) {
                        setRequestProperty("Cookie", cookieHeader)
                    }
                }
                try {
                    val code = conn.responseCode
                    if (code in REDIRECT_CODES) {
                        val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                        if (loc.isBlank()) return@runCatching null
                        currentUrl = URI(currentUrl).resolve(loc).toString()
                        redirects++
                        continue
                    }
                    if (code !in 200..299) return@runCatching null
                    return@runCatching conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }
            null
        }.getOrNull()
    }

    private fun parseDurationSeconds(text: String): Double {
        val parts = text.trim().split(':').mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]).toDouble()
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]).toDouble()
            else -> 0.0
        }
    }

    private fun stripHtmlAndUnescape(raw: String): String {
        val withoutTags = raw
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""<[^>]+>"""), "")
        return htmlUnescape(withoutTags)
    }

    private fun htmlUnescape(raw: String): String {
        return raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("""&#(\d+);""")) { m ->
                m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
            }
            .replace(Regex("""&#x([0-9a-fA-F]+);""")) { m ->
                m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
            }
    }

    data class TelegramPostRef(val channel: String, val postId: String)

    companion object {
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 10_000
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        private val TELEGRAM_PUBLIC_POST_REGEX = Regex(
            """^/(?:s/)?([a-zA-Z0-9_]{3,})(?:/\d+)?/(\d+)/?$""",
        )
        private val VIDEO_SRC_REGEX = Regex(
            """<video\b[^>]*\bsrc=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val SOURCE_SRC_REGEX = Regex(
            """<source\b[^>]*\bsrc=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val TG_OWNER_REGEX = Regex(
            """class=["'][^"']*tgme_widget_message_owner_name[^"']*["'][^>]*>([\s\S]*?)</a>""",
            RegexOption.IGNORE_CASE,
        )
        private val TG_TEXT_REGEX = Regex(
            """class=["'][^"']*tgme_widget_message_text[^"']*["'][^>]*>([\s\S]*?)</div>""",
            RegexOption.IGNORE_CASE,
        )
        private val TG_THUMB_BG_REGEX = Regex(
            """tgme_widget_message_video_thumb[^>]*style=["'][^"']*background-image:url\(['"]?([^'")]+)['"]?\)""",
            RegexOption.IGNORE_CASE,
        )
        private val TG_OG_IMAGE_REGEX = Regex(
            """<meta[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val TG_DURATION_REGEX = Regex(
            """class=["'][^"']*message_video_duration[^"']*["'][^>]*>\s*([0-9:]+)\s*</""",
            RegexOption.IGNORE_CASE,
        )
        private val TIKTOK_REHYDRATION_REGEX = Regex(
            """<script[^>]*id=["']__UNIVERSAL_DATA_FOR_REHYDRATION__["'][^>]*>([\s\S]*?)</script>""",
            RegexOption.IGNORE_CASE,
        )

        internal fun parseTelegramPostRef(url: String): TelegramPostRef? {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
            if (host != "t.me" && host != "telegram.me" && host != "telegram.org") return null
            val path = uri.path.orEmpty()
            if (path.startsWith("/c/") || path.startsWith("/+") || path.startsWith("/joinchat/")) {
                return null
            }
            val match = TELEGRAM_PUBLIC_POST_REGEX.matchEntire(path) ?: return null
            val channel = match.groupValues[1]
            val postId = match.groupValues[2]
            if (channel.equals("c", ignoreCase = true) || channel.equals("s", ignoreCase = true)) {
                return null
            }
            return TelegramPostRef(channel = channel, postId = postId)
        }
    }
}
