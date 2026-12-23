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
                val tempFile = File(context.filesDir, "cookies.txt.tmp")
                val content = buildString {
                    appendLine("# Netscape HTTP Cookie File")
                    appendLine("# Exported by BaixaJa")
                    dedup.values.forEach { appendLine(it) }
                }
                tempFile.writeText(content)
                if (cookiesFile.exists()) cookiesFile.delete()
                tempFile.renameTo(cookiesFile)
            }
            dedup.size
        }
    }

    suspend fun clearCookies() = withContext(Dispatchers.IO) {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            if (cookiesFile.exists()) cookiesFile.delete()
        }
    }

    private fun normalizeDomain(host: String): String {
        val stripped = host
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
        return stripped.ifBlank { host }
    }
}
