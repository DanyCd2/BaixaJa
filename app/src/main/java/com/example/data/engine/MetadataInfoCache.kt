package com.example.data.engine

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class CachedInfoEntry(
    val infoJsonFile: File,
    val extractorArgs: String?,
)

@Singleton
class MetadataInfoCache @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val cacheDir: File
        get() = File(context.cacheDir, CACHE_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }

    fun put(url: String, rawJson: String, extractorArgs: String?) {
        if (url.isBlank() || rawJson.isBlank()) return
        runCatching {
            val dir = cacheDir
            pruneExpiredLocked(dir)
            val key = keyFor(url)
            val jsonFile = File(dir, "$key.json")
            val tmpFile = File(dir, "$key.json.tmp")
            tmpFile.writeText(rawJson, Charsets.UTF_8)
            if (jsonFile.exists()) jsonFile.delete()
            tmpFile.renameTo(jsonFile)

            val metaFile = File(dir, "$key.client")
            if (!extractorArgs.isNullOrBlank()) {
                metaFile.writeText(extractorArgs, Charsets.UTF_8)
            } else if (metaFile.exists()) {
                metaFile.delete()
            }
        }
    }

    fun getFresh(url: String): CachedInfoEntry? {
        if (url.isBlank()) return null
        return runCatching {
            val dir = cacheDir
            val key = keyFor(url)
            val jsonFile = File(dir, "$key.json")
            if (!jsonFile.exists() || jsonFile.length() == 0L) return null
            val ageMs = System.currentTimeMillis() - jsonFile.lastModified()
            if (ageMs > TTL_MS) {
                jsonFile.delete()
                File(dir, "$key.client").delete()
                return null
            }
            val metaFile = File(dir, "$key.client")
            val extractorArgs = if (metaFile.exists()) {
                metaFile.readText(Charsets.UTF_8).trim().ifBlank { null }
            } else {
                null
            }
            CachedInfoEntry(infoJsonFile = jsonFile, extractorArgs = extractorArgs)
        }.getOrNull()
    }

    fun getWinningClient(url: String): String? {
        return getFresh(url)?.extractorArgs
    }

    fun invalidate(url: String) {
        if (url.isBlank()) return
        runCatching {
            val key = keyFor(url)
            File(cacheDir, "$key.json").delete()
            File(cacheDir, "$key.client").delete()
        }
    }

    private fun pruneExpiredLocked(dir: File) {
        val now = System.currentTimeMillis()
        val files = dir.listFiles().orEmpty()
        files.filter { it.isFile && (now - it.lastModified()) > TTL_MS }
            .forEach { it.delete() }

        val jsonFiles = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        if (jsonFiles.size > MAX_ENTRIES) {
            jsonFiles.drop(MAX_ENTRIES).forEach { old ->
                val base = old.name.removeSuffix(".json")
                old.delete()
                File(dir, "$base.client").delete()
            }
        }
    }

    private fun keyFor(url: String): String {
        val normalized = url.trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val CACHE_DIR_NAME = "info_cache"
        private const val TTL_MS = 45L * 60L * 1000L // 45 minutes
        private const val MAX_ENTRIES = 40
    }
}
