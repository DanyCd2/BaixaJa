package com.example.data.util

import android.content.Context
import android.webkit.CookieManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

data class ParsedNetscapeCookie(
    val domain: String,
    val includeSubdomains: Boolean,
    val path: String,
    val secure: Boolean,
    val expiryEpochSeconds: Long,
    val name: String,
    val value: String,
) {
    fun toNetscapeLine(): String {
        val incFlag = if (includeSubdomains) "TRUE" else "FALSE"
        val secFlag = if (secure) "TRUE" else "FALSE"
        return "$domain\t$incFlag\t$path\t$secFlag\t$expiryEpochSeconds\t$name\t$value"
    }

    fun toKey(): String = "$domain|$path|$name"
}

@Singleton
class CookieStoreHelper @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val cookiesFile: File
        get() = File(context.filesDir, "cookies.txt")

    private val defaultDomains = listOf(
        "https://www.youtube.com",
        "https://m.youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://m.facebook.com",
        "https://www.facebook.com",
        "https://www.instagram.com",
        "https://www.tiktok.com",
        "https://m.tiktok.com",
        "https://vm.tiktok.com",
        "https://vt.tiktok.com",
        "https://x.com",
        "https://twitter.com",
        "https://www.reddit.com",
    )

    fun getCookiesFilePathOrNull(): String? {
        val file = cookiesFile
        return if (file.exists() && file.length() > 0L) file.absolutePath else null
    }

    fun getStoredCookiesCount(): Int {
        val file = cookiesFile
        if (!file.exists()) return 0
        return runCatching {
            file.readLines().count { it.isNotBlank() && !it.startsWith("#") }
        }.getOrDefault(0)
    }

    suspend fun exportCookiesForUrl(urls: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.flush()
            val allTargets = (defaultDomains + urls).distinct()
            val dedup = linkedMapOf<String, String>()
            val expiry = (System.currentTimeMillis() / 1000L) + 60L * 60L * 24L * 30L

            for (rawUrl in allTargets) {
                val uri = runCatching { URI(rawUrl) }.getOrNull() ?: continue
                val host = uri.host?.lowercase() ?: continue
                val isSecure = uri.scheme.equals("https", ignoreCase = true)
                val rawCookie = cookieManager.getCookie(rawUrl).orEmpty()
                if (rawCookie.isBlank()) continue
                val rootDomain = normalizeDomain(host)
                val domain = ".$rootDomain"
                val pairs = rawCookie.split(';')
                for (pair in pairs) {
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val name = pair.substring(0, idx).trim()
                        .replace("\r", "").replace("\n", "").replace("\t", "")
                    val value = pair.substring(idx + 1).trim()
                        .replace("\r", "").replace("\n", "").replace("\t", "")
                    if (name.isEmpty()) continue
                    val key = "$domain|$name"
                    val secureFlag = if (isSecure) "TRUE" else "FALSE"
                    dedup[key] = "$domain\tTRUE\t/\t$secureFlag\t$expiry\t$name\t$value"
                }
            }

            if (dedup.isNotEmpty()) {
                writeCookiesLines(dedup.values)
            }
            dedup.size
        }
    }

    /**
     * Reads all current cookies (refreshing from WebView CookieManager when available)
     * in standard Netscape cookies.txt format for local backup export.
     */
    suspend fun exportCookiesText(): String = withContext(Dispatchers.IO) {
        runCatching { exportCookiesForUrl(defaultDomains) }
        val file = cookiesFile
        if (!file.exists()) return@withContext ""
        runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    /**
     * Imports Netscape-format cookies into cookies.txt and injects them back into
     * Android WebView's CookieManager so in-app browser logins stay active too.
     */
    suspend fun importCookiesText(
        rawText: String,
        replaceExisting: Boolean = false,
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val imported = parseNetscapeCookies(rawText)
            if (imported.isEmpty()) {
                return@runCatching 0
            }
            val merged = linkedMapOf<String, ParsedNetscapeCookie>()
            if (!replaceExisting && cookiesFile.exists()) {
                val existingText = runCatching { cookiesFile.readText(Charsets.UTF_8) }.getOrDefault("")
                parseNetscapeCookies(existingText).forEach { merged[it.toKey()] = it }
            }
            imported.forEach { merged[it.toKey()] = it }

            writeCookiesLines(merged.values.map { it.toNetscapeLine() })

            // Best-effort injection back into WebView CookieManager
            runCatching {
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                val nowSec = System.currentTimeMillis() / 1000L
                val defaultMaxAge = 60L * 60L * 24L * 30L
                for (cookie in imported) {
                    val cleanHost = cookie.domain.trimStart('.').lowercase()
                    if (cleanHost.isBlank() || !cleanHost.contains('.')) continue
                    val targetUrl = "https://$cleanHost"
                    val maxAge = if (cookie.expiryEpochSeconds > nowSec) {
                        cookie.expiryEpochSeconds - nowSec
                    } else {
                        defaultMaxAge
                    }
                    val header = buildString {
                        append(cookie.name)
                        append('=')
                        append(cookie.value)
                        append("; Path=")
                        append(cookie.path.ifBlank { "/" })
                        if (cookie.domain.startsWith('.')) {
                            append("; Domain=")
                            append(cookie.domain)
                        }
                        append("; Max-Age=")
                        append(maxAge)
                        if (cookie.secure) {
                            append("; Secure")
                        }
                    }
                    cookieManager.setCookie(targetUrl, header)
                }
                cookieManager.flush()
            }

            imported.size
        }
    }

    suspend fun clearCookies() = withContext(Dispatchers.IO) {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            if (cookiesFile.exists()) cookiesFile.delete()
        }
    }

    private fun writeCookiesLines(lines: Collection<String>) {
        val tempFile = File(context.filesDir, "cookies.txt.tmp")
        val content = buildString {
            appendLine("# Netscape HTTP Cookie File")
            appendLine("# Exported by BaixaJa")
            lines.forEach { appendLine(it) }
        }
        tempFile.writeText(content, Charsets.UTF_8)
        if (cookiesFile.exists()) cookiesFile.delete()
        tempFile.renameTo(cookiesFile)
    }

    private fun normalizeDomain(host: String): String {
        val stripped = host
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
        return stripped.ifBlank { host }
    }

    companion object {
        private val DOMAIN_REGEX = Regex("^\\.?[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")

        fun parseNetscapeCookies(rawText: String): List<ParsedNetscapeCookie> {
            val result = ArrayList<ParsedNetscapeCookie>()
            val fallbackExpiry = (System.currentTimeMillis() / 1000L) + 60L * 60L * 24L * 30L
            for (rawLine in rawText.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split('\t')
                if (parts.size < 7) continue
                val domain = parts[0].trim().lowercase()
                if (!DOMAIN_REGEX.matches(domain)) continue
                val includeSubdomains = parts[1].trim().equals("TRUE", ignoreCase = true)
                val path = parts[2].trim().ifEmpty { "/" }
                    .replace("\r", "").replace("\n", "").replace(";", "")
                val secure = parts[3].trim().equals("TRUE", ignoreCase = true)
                val expiry = parts[4].trim().toLongOrNull()?.takeIf { it > 0L } ?: fallbackExpiry
                val name = parts[5].trim()
                    .replace("\r", "").replace("\n", "").replace("\t", "").replace(";", "")
                val value = parts[6].trim()
                    .replace("\r", "").replace("\n", "").replace("\t", "")
                if (name.isEmpty()) continue
                result.add(
                    ParsedNetscapeCookie(
                        domain = domain,
                        includeSubdomains = includeSubdomains,
                        path = path,
                        secure = secure,
                        expiryEpochSeconds = expiry,
                        name = name,
                        value = value,
                    ),
                )
            }
            return result
        }
    }
}
