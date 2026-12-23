package com.example.domain.util

import com.example.domain.model.SupportedPlatform
import com.example.domain.model.VideoLink
import java.net.URI

data class LinkExtractionResult(
    val links: List<VideoLink>,
    val ignoredLinesCount: Int,
)

object UrlExtractor {

    private val urlRegex = Regex(
        pattern = """https?://[^\s<>"'()\[\]{}]+""",
        option = RegexOption.IGNORE_CASE,
    )

    private val trailingPunctuation = charArrayOf('.', ',', ';', ':', '!', '?', ')')

    internal val telegramPublicRegex = Regex(
        pattern = """^/(?:s/)?[a-zA-Z0-9_]{3,}(?:/\d+)?/\d+/?$""",
    )

    fun extractFromText(rawText: String): LinkExtractionResult {
        if (rawText.isBlank()) {
            return LinkExtractionResult(links = emptyList(), ignoredLinesCount = 0)
        }

        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val seen = LinkedHashSet<String>()
        val extracted = mutableListOf<VideoLink>()
        var ignoredLines = 0

        for (line in lines) {
            val matches = urlRegex.findAll(line).toList()
            if (matches.isEmpty()) {
                ignoredLines++
                continue
            }
            for (match in matches) {
                val cleaned = match.value.trimEnd(*trailingPunctuation)
                if (!isValidHttpUrl(cleaned)) {
                    continue
                }
                val normalized = cleaned.trim()
                if (seen.add(normalized)) {
                    extracted.add(buildVideoLink(normalized))
                }
            }
        }

        return LinkExtractionResult(
            links = extracted,
            ignoredLinesCount = ignoredLines,
        )
    }

    fun extractFirstValidUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        return extractFromText(rawText).links.firstOrNull()?.normalizedUrl
    }

    fun isValidHttpUrl(candidate: String): Boolean {
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            (scheme == "http" || scheme == "https") && !host.isNullOrBlank() && host.contains('.')
        } catch (_: Exception) {
            false
        }
    }

    private fun buildVideoLink(url: String): VideoLink {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: ""
        val path = uri?.path ?: ""
        val query = uri?.query?.lowercase() ?: ""

        val platform = classifyHost(host)
        val isTelegramPublic = platform == SupportedPlatform.TELEGRAM &&
            telegramPublicRegex.matches(path)
        val isPlaylist = path.contains("playlist", ignoreCase = true) ||
            query.contains("list=")

        return VideoLink(
            rawUrl = url,
            normalizedUrl = url,
            platform = platform,
            isTelegramPublic = isTelegramPublic,
            isPlaylistHint = isPlaylist,
        )
    }

    internal fun classifyHost(host: String): SupportedPlatform {
        return when {
            host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am" ->
                SupportedPlatform.INSTAGRAM
            host == "tiktok.com" || host.endsWith(".tiktok.com") ||
                host == "vm.tiktok.com" || host == "vt.tiktok.com" ->
                SupportedPlatform.TIKTOK
            host == "facebook.com" || host.endsWith(".facebook.com") ||
                host == "fb.watch" || host == "fb.com" ->
                SupportedPlatform.FACEBOOK
            host == "x.com" || host.endsWith(".x.com") ||
                host == "twitter.com" || host.endsWith(".twitter.com") || host == "t.co" ->
                SupportedPlatform.X
            host == "reddit.com" || host.endsWith(".reddit.com") || host == "v.redd.it" ->
                SupportedPlatform.REDDIT
            host == "vimeo.com" || host.endsWith(".vimeo.com") ->
                SupportedPlatform.VIMEO
            host == "t.me" || host == "telegram.me" || host == "telegram.org" ->
                SupportedPlatform.TELEGRAM
            host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtu.be" || host == "music.youtube.com" ->
                SupportedPlatform.YOUTUBE
            else -> SupportedPlatform.OTHER
        }
    }
}
