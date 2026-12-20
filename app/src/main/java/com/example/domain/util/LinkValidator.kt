package com.example.domain.util

import com.example.domain.model.SupportedPlatform
import java.net.URI

enum class ValidationSeverity {
    EMPTY,
    VALID,
    WARNING,
    MISSING_SCHEME,
    INVALID,
}

data class LinkValidationFeedback(
    val severity: ValidationSeverity,
    val message: String,
    val suggestedFixUrl: String? = null,
    val platformLabel: String? = null,
) {
    companion object {
        fun empty() = LinkValidationFeedback(
            severity = ValidationSeverity.EMPTY,
            message = "",
        )
    }
}

object LinkValidator {

    private val bareDomainRegex = Regex(
        pattern = """^(?:www\.|m\.)?[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+(?:/[^\s]*)?$""",
        option = RegexOption.IGNORE_CASE,
    )

    private val otherSchemeRegex = Regex(
        pattern = """^[a-zA-Z][a-zA-Z0-9+.-]*://""",
    )

    private val drmProneDomains = setOf(
        "netflix.com",
        "primevideo.com",
        "disneyplus.com",
        "open.spotify.com",
        "spotify.com",
        "globoplay.globo.com",
        "max.com",
        "hbomax.com",
        "paramountplus.com",
        "tv.apple.com",
    )

    fun validate(rawText: String): LinkValidationFeedback {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return LinkValidationFeedback.empty()
        }

        val extraction = UrlExtractor.extractFromText(trimmed)
        val links = extraction.links

        if (links.size > 1) {
            val drmCount = links.count { isDrmProneUrl(it.normalizedUrl) }
            val privateTgCount = links.count {
                isTelegramPrivateLink(it.normalizedUrl, it.platform, it.isTelegramPublic)
            }

            val summary = buildString {
                append("${links.size} links válidos prontos para o Coletor")
                if (extraction.ignoredLinesCount > 0) {
                    append(" • ${extraction.ignoredLinesCount} linha(s) ignorada(s)")
                }
            }
            return when {
                drmCount > 0 -> LinkValidationFeedback(
                    severity = ValidationSeverity.WARNING,
                    message = "$summary ($drmCount pode ter proteção DRM)",
                )
                privateTgCount > 0 -> LinkValidationFeedback(
                    severity = ValidationSeverity.WARNING,
                    message = "$summary ($privateTgCount do Telegram parece privado)",
                )
                else -> LinkValidationFeedback(
                    severity = ValidationSeverity.VALID,
                    message = summary,
                )
            }
        }

        if (links.size == 1) {
            val link = links.first()
            val url = link.normalizedUrl
            val platformName = link.platform.displayName

            if (isDrmProneUrl(url)) {
                return LinkValidationFeedback(
                    severity = ValidationSeverity.WARNING,
                    message = "Este site costuma usar proteção DRM. Vídeos protegidos não podem ser baixados.",
                    platformLabel = platformName,
                )
            }

            if (isTelegramPrivateLink(url, link.platform, link.isTelegramPublic)) {
                return LinkValidationFeedback(
                    severity = ValidationSeverity.WARNING,
                    message = "Link privado ou de convite do Telegram. Apenas links públicos (t.me/canal/123) costumam funcionar.",
                    platformLabel = platformName,
                )
            }

            val message = when {
                link.isPlaylistHint -> "Playlist detectada • $platformName"
                extraction.ignoredLinesCount > 0 ->
                    "Link válido • $platformName (${extraction.ignoredLinesCount} linha(s) ignorada(s))"
                else -> "Link válido • $platformName"
            }

            return LinkValidationFeedback(
                severity = ValidationSeverity.VALID,
                message = message,
                platformLabel = platformName,
            )
        }

        val firstLine = trimmed.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: trimmed
        val firstToken = firstLine.split(Regex("""\s+""")).firstOrNull().orEmpty()
            .trimEnd('.', ',', ';', ':', '!', '?', ')')

        if (otherSchemeRegex.containsMatchIn(firstToken) &&
            !firstToken.startsWith("http://", ignoreCase = true) &&
            !firstToken.startsWith("https://", ignoreCase = true)
        ) {
            return LinkValidationFeedback(
                severity = ValidationSeverity.INVALID,
                message = "Use um link HTTP ou HTTPS válido (começando com https://).",
            )
        }

        if (bareDomainRegex.matches(firstToken)) {
            val candidate = "https://$firstToken"
            if (UrlExtractor.isValidHttpUrl(candidate)) {
                val host = extractCleanHost(candidate)
                val platform = UrlExtractor.classifyHost(host)
                val label = if (platform != SupportedPlatform.OTHER) " (${platform.displayName})" else ""
                return LinkValidationFeedback(
                    severity = ValidationSeverity.MISSING_SCHEME,
                    message = "Falta “https://” no início do link$label.",
                    suggestedFixUrl = candidate,
                    platformLabel = platform.displayName,
                )
            }
        }

        return LinkValidationFeedback(
            severity = ValidationSeverity.INVALID,
            message = "Isso não parece um link de vídeo. Cole um endereço como https://youtu.be/...",
        )
    }

    private fun isDrmProneUrl(url: String): Boolean {
        val host = extractCleanHost(url)
        return drmProneDomains.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }

    private fun isTelegramPrivateLink(
        url: String,
        platform: SupportedPlatform,
        isTelegramPublic: Boolean,
    ): Boolean {
        if (platform != SupportedPlatform.TELEGRAM || isTelegramPublic) return false
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
        return path.startsWith("/c/") ||
            path.startsWith("/+") ||
            path.startsWith("/joinchat/") ||
            path.isBlank() ||
            path == "/"
    }

    fun extractAllSavableUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<String>()

        for (line in rawText.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val extracted = UrlExtractor.extractFromText(trimmed).links
            if (extracted.isNotEmpty()) {
                for (link in extracted) {
                    if (seen.add(link.normalizedUrl)) {
                        result.add(link.normalizedUrl)
                    }
                }
                continue
            }

            // Trata múltiplos links na mesma linha sem http(s):// ou domínio simples
            for (rawToken in trimmed.split(Regex("""\s+"""))) {
                val token = rawToken.trimEnd('.', ',', ';', ':', '!', '?', ')')
                if (bareDomainRegex.matches(token)) {
                    val candidate = "https://$token"
                    if (UrlExtractor.isValidHttpUrl(candidate) && seen.add(candidate)) {
                        result.add(candidate)
                    }
                }
            }
        }
        return result
    }

    private fun extractCleanHost(url: String): String {
        return runCatching {
            URI(url).host?.lowercase()?.removePrefix("www.")?.removePrefix("m.").orEmpty()
        }.getOrDefault("")
    }
}
