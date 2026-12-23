package com.example.data.backup

import android.content.Context
import android.net.Uri
import com.example.data.engine.RemoteServerClient
import com.example.data.local.dao.DataUsageDao
import com.example.data.local.dao.DownloadDao
import com.example.data.local.dao.SavedLinkDao
import com.example.data.local.entity.DataUsageEntity
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.SavedLinkEntity
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.util.CookieStoreHelper
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.DownloadStatus
import com.example.domain.model.RemoteServerMode
import com.example.domain.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val createdAtMs: Long = System.currentTimeMillis(),
    val includesSecrets: Boolean = true,
    val preferences: UserPreferences? = null,
    val cookiesText: String = "",
    val savedLinks: List<SavedLinkEntity> = emptyList(),
    val history: List<DownloadEntity> = emptyList(),
    val dataUsage: List<DataUsageEntity> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class BackupExportSummary(
    val bytesWritten: Int,
    val includesSecrets: Boolean,
    val cookiesCount: Int,
    val savedLinksCount: Int,
    val historyCount: Int,
    val dataUsageCount: Int,
)

data class BackupRestoreSummary(
    val preferencesRestored: Boolean,
    val cookiesImported: Int,
    val savedLinksImported: Int,
    val historyImported: Int,
    val dataUsageImported: Int,
    val wasCookiesOnlyFile: Boolean = false,
)

@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: UserPreferencesRepository,
    private val cookieStoreHelper: CookieStoreHelper,
    private val downloadDao: DownloadDao,
    private val savedLinkDao: SavedLinkDao,
    private val dataUsageDao: DataUsageDao,
) {
    suspend fun exportToUri(
        uri: Uri,
        includeSecrets: Boolean,
    ): Result<BackupExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val prefs = preferencesRepository.preferencesFlow.first()
            val cookiesText = if (includeSecrets) cookieStoreHelper.exportCookiesText() else ""
            val savedLinks = savedLinkDao.getAllNow()
            val history = downloadDao.getHistoryDownloads()
            val dataUsage = dataUsageDao.getAllNow()

            val payload = BackupPayload(
                schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
                createdAtMs = System.currentTimeMillis(),
                includesSecrets = includeSecrets,
                preferences = prefs,
                cookiesText = cookiesText,
                savedLinks = savedLinks,
                history = history,
                dataUsage = dataUsage,
            )

            val jsonBytes = serializePayload(payload).toByteArray(Charsets.UTF_8)
            val stream = context.contentResolver.openOutputStream(uri, "wt")
                ?: error("Não foi possível abrir o arquivo para salvar o backup.")
            stream.use {
                it.write(jsonBytes)
                it.flush()
            }

            val cookiesCount = if (cookiesText.isBlank()) {
                0
            } else {
                CookieStoreHelper.parseNetscapeCookies(cookiesText).size
            }

            BackupExportSummary(
                bytesWritten = jsonBytes.size,
                includesSecrets = includeSecrets,
                cookiesCount = cookiesCount,
                savedLinksCount = savedLinks.size,
                historyCount = history.size,
                dataUsageCount = dataUsage.size,
            )
        }
    }

    suspend fun importFromUri(uri: Uri): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rawText = readLimitedUtf8(uri, MAX_BACKUP_BYTES)
            val trimmed = rawText.trim()
            if (trimmed.isEmpty()) {
                error("O arquivo de backup está vazio.")
            }

            // Also support plain Netscape cookies.txt files directly
            if (!trimmed.startsWith("{")) {
                val parsedCookies = CookieStoreHelper.parseNetscapeCookies(trimmed)
                if (parsedCookies.isEmpty()) {
                    error("Formato inválido. Escolha um arquivo .json do BaixaJá ou cookies.txt.")
                }
                val importedCount = cookieStoreHelper.importCookiesText(trimmed).getOrThrow()
                return@runCatching BackupRestoreSummary(
                    preferencesRestored = false,
                    cookiesImported = importedCount,
                    savedLinksImported = 0,
                    historyImported = 0,
                    dataUsageImported = 0,
                    wasCookiesOnlyFile = true,
                )
            }

            val payload = parsePayload(trimmed)

            var prefsRestored = false
            payload.preferences?.let { incoming ->
                val current = preferencesRepository.preferencesFlow.first()
                // Preserve existing API key/connection state if backup excluded secrets
                val mergedPrefs = if (payload.includesSecrets) {
                    incoming
                } else {
                    incoming.copy(
                        remoteServerApiKey = current.remoteServerApiKey,
                        remoteServerConnected = current.remoteServerConnected && incoming.remoteServerUrl == current.remoteServerUrl,
                    )
                }
                preferencesRepository.restorePreferences(mergedPrefs)
                prefsRestored = true
            }

            val cookiesImported = if (payload.cookiesText.isNotBlank()) {
                cookieStoreHelper.importCookiesText(payload.cookiesText).getOrDefault(0)
            } else {
                0
            }

            var savedLinksImported = 0
            for (link in payload.savedLinks) {
                if (!isHttpUrl(link.url)) continue
                if (savedLinkDao.findByUrl(link.url) != null) continue
                savedLinkDao.insert(
                    link.copy(
                        id = 0L,
                        isFetchingMetadata = false,
                        metadataError = null,
                    ),
                )
                savedLinksImported++
            }

            var historyImported = 0
            val existingHistory = downloadDao.getHistoryDownloads()
            val existingKeys = existingHistory
                .map { "${it.url}|${it.createdAt}" }
                .toHashSet()
            val existingUrlTitles = existingHistory
                .map { "${it.url}|${it.title}" }
                .toHashSet()
            for (item in payload.history) {
                if (!isHttpUrl(item.url)) continue
                val key = "${item.url}|${item.createdAt}"
                val urlTitleKey = "${item.url}|${item.title}"
                if (key in existingKeys || urlTitleKey in existingUrlTitles) continue
                downloadDao.insert(
                    item.copy(
                        id = 0L,
                        status = DownloadStatus.COMPLETED.name,
                        progressPercent = 100f,
                        speedText = "",
                        etaSeconds = 0L,
                        tempFilePath = null,
                        errorMessage = null,
                    ),
                )
                existingKeys.add(key)
                existingUrlTitles.add(urlTitleKey)
                historyImported++
            }

            var dataUsageImported = 0
            for (entry in payload.dataUsage) {
                if (entry.dateKey.isBlank() || entry.bytesDownloaded < 0L) continue
                val currentBytes = dataUsageDao.getBytesForDay(entry.dateKey) ?: 0L
                val mergedBytes = maxOf(currentBytes, entry.bytesDownloaded)
                if (mergedBytes != currentBytes) {
                    dataUsageDao.upsert(DataUsageEntity(entry.dateKey, mergedBytes))
                    dataUsageImported++
                }
            }

            BackupRestoreSummary(
                preferencesRestored = prefsRestored,
                cookiesImported = cookiesImported,
                savedLinksImported = savedLinksImported,
                historyImported = historyImported,
                dataUsageImported = dataUsageImported,
            )
        }
    }

    private fun readLimitedUtf8(uri: Uri, maxBytes: Long): String {
        val stream = context.contentResolver.openInputStream(uri)
            ?: error("Não foi possível abrir o arquivo selecionado.")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    error("Arquivo grande demais (limite de 10 MB).")
                }
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        const val MAX_BACKUP_BYTES = 10L * 1024L * 1024L
        private const val APP_IDENTIFIER = "BaixaJa"

        fun defaultBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMs))
            return "baixaja_backup_$stamp.json"
        }

        internal fun isHttpUrl(raw: String): Boolean {
            val lower = raw.trim().lowercase(Locale.ROOT)
            return lower.startsWith("http://") || lower.startsWith("https://")
        }

        internal fun serializePayload(payload: BackupPayload): String {
            val root = JSONObject()
            root.put("app", APP_IDENTIFIER)
            root.put("schemaVersion", payload.schemaVersion)
            root.put("createdAtMs", payload.createdAtMs)
            root.put("includesSecrets", payload.includesSecrets)

            payload.preferences?.let { prefs ->
                root.put("preferences", JSONObject().apply {
                    put("themeMode", prefs.themeMode.name)
                    put("wifiOnly", prefs.wifiOnly)
                    put("rememberQualityChoice", prefs.rememberQualityChoice)
                    put("defaultQualityMode", prefs.defaultQualityMode.name)
                    put("lastSelectedQualityHeight", prefs.lastSelectedQualityHeight)
                    put("lastSelectedAudioOnly", prefs.lastSelectedAudioOnly)
                    put("maxConcurrentDownloads", prefs.maxConcurrentDownloads.coerceIn(1, 4))
                    put("concurrentFragments", prefs.concurrentFragments.coerceIn(1, 8))
                    put("lastClipboardDismissedUrl", prefs.lastClipboardDismissedUrl)
                    put("whatsAppStatusTreeUri", prefs.whatsAppStatusTreeUri)
                    put("downloadDestinationMode", prefs.downloadDestinationMode.name)
                    put("customDownloadTreeUri", prefs.customDownloadTreeUri)
                    put("customDownloadFolderLabel", prefs.customDownloadFolderLabel)
                    put("useRemoteServer", prefs.useRemoteServer)
                    put("remoteServerUrl", prefs.remoteServerUrl)
                    put("remoteServerApiKey", if (payload.includesSecrets) prefs.remoteServerApiKey else "")
                    put("remoteServerMode", prefs.remoteServerMode.name)
                    put("remoteServerConnected", prefs.remoteServerConnected)
                    put("remoteServerInfo", prefs.remoteServerInfo)
                })
            }

            if (payload.includesSecrets && payload.cookiesText.isNotBlank()) {
                root.put("cookiesText", payload.cookiesText)
            }

            val savedLinksArray = JSONArray()
            for (link in payload.savedLinks) {
                savedLinksArray.put(JSONObject().apply {
                    put("url", link.url)
                    put("platform", link.platform)
                    put("title", link.title)
                    put("author", link.author)
                    put("thumbnailUrl", link.thumbnailUrl)
                    put("durationSeconds", link.durationSeconds)
                    put("createdAt", link.createdAt)
                })
            }
            root.put("savedLinks", savedLinksArray)

            val historyArray = JSONArray()
            for (item in payload.history) {
                historyArray.put(JSONObject().apply {
                    put("url", item.url)
                    put("title", item.title)
                    put("author", item.author)
                    put("sourceSite", item.sourceSite)
                    put("thumbnailUrl", item.thumbnailUrl)
                    put("durationSeconds", item.durationSeconds)
                    put("formatSelector", item.formatSelector)
                    put("formatLabel", item.formatLabel)
                    put("container", item.container)
                    put("isAudioOnly", item.isAudioOnly)
                    put("estimatedBytes", item.estimatedBytes)
                    put("downloadedBytes", item.downloadedBytes)
                    put("outputMediaUri", item.outputMediaUri ?: "")
                    put("wifiOnly", item.wifiOnly)
                    put("destinationMode", item.destinationMode)
                    put("customTreeUri", item.customTreeUri ?: "")
                    put("customFolderLabel", item.customFolderLabel ?: "")
                    put("createdAt", item.createdAt)
                    put("updatedAt", item.updatedAt)
                })
            }
            root.put("history", historyArray)

            val usageArray = JSONArray()
            for (entry in payload.dataUsage) {
                usageArray.put(JSONObject().apply {
                    put("dateKey", entry.dateKey)
                    put("bytesDownloaded", entry.bytesDownloaded)
                })
            }
            root.put("dataUsage", usageArray)

            return root.toString(2)
        }

        internal fun parsePayload(rawJson: String): BackupPayload {
            val root = runCatching { JSONObject(rawJson) }.getOrElse {
                error("O arquivo JSON está corrompido ou inválido.")
            }
            val version = root.optInt("schemaVersion", 0)
            if (version !in 1..BackupPayload.CURRENT_SCHEMA_VERSION) {
                error("Versão de backup não suportada ($version).")
            }
            val appName = root.optString("app", "")
            if (appName.isNotBlank() && !appName.equals(APP_IDENTIFIER, ignoreCase = true) &&
                !appName.equals("BaixaJá", ignoreCase = true)
            ) {
                error("Este backup não pertence ao BaixaJá.")
            }
            val includesSecrets = root.optBoolean("includesSecrets", root.has("cookiesText"))

            val prefsObj = root.optJSONObject("preferences")
            val prefs = prefsObj?.let { o ->
                val rawServerUrl = o.optString("remoteServerUrl", "").trim()
                val safeServerUrl = if (rawServerUrl.isBlank()) {
                    ""
                } else {
                    RemoteServerClient.normalizeBaseUrl(rawServerUrl).orEmpty()
                }
                val hasValidServer = safeServerUrl.isNotBlank()
                UserPreferences(
                    themeMode = safeEnum(o.optString("themeMode"), ThemeMode.SYSTEM),
                    wifiOnly = o.optBoolean("wifiOnly", false),
                    rememberQualityChoice = o.optBoolean("rememberQualityChoice", true),
                    defaultQualityMode = safeEnum(o.optString("defaultQualityMode"), DefaultQualityMode.ALWAYS_ASK),
                    lastSelectedQualityHeight = o.optInt("lastSelectedQualityHeight", 0).coerceAtLeast(0),
                    lastSelectedAudioOnly = o.optBoolean("lastSelectedAudioOnly", false),
                    maxConcurrentDownloads = o.optInt("maxConcurrentDownloads", 2).coerceIn(1, 4),
                    concurrentFragments = o.optInt("concurrentFragments", 6).coerceIn(1, 8),
                    lastClipboardDismissedUrl = o.optString("lastClipboardDismissedUrl", ""),
                    whatsAppStatusTreeUri = o.optString("whatsAppStatusTreeUri", ""),
                    downloadDestinationMode = safeEnum(o.optString("downloadDestinationMode"), DownloadDestinationMode.MOVIES),
                    customDownloadTreeUri = o.optString("customDownloadTreeUri", ""),
                    customDownloadFolderLabel = o.optString("customDownloadFolderLabel", ""),
                    useRemoteServer = o.optBoolean("useRemoteServer", false) && hasValidServer,
                    remoteServerUrl = safeServerUrl,
                    remoteServerApiKey = if (includesSecrets && hasValidServer) {
                        o.optString("remoteServerApiKey", "").trim()
                    } else {
                        ""
                    },
                    remoteServerMode = safeEnum(o.optString("remoteServerMode"), RemoteServerMode.HYBRID),
                    remoteServerConnected = o.optBoolean("remoteServerConnected", false) && hasValidServer,
                    remoteServerInfo = if (hasValidServer) o.optString("remoteServerInfo", "") else "",
                )
            }

            val cookiesText = if (includesSecrets) root.optString("cookiesText", "") else ""

            val savedLinks = mutableListOf<SavedLinkEntity>()
            root.optJSONArray("savedLinks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url", "").trim()
                    if (!isHttpUrl(url)) continue
                    savedLinks.add(
                        SavedLinkEntity(
                            url = url,
                            platform = o.optString("platform", "WEB"),
                            title = o.optString("title", ""),
                            author = o.optString("author", ""),
                            thumbnailUrl = o.optString("thumbnailUrl", ""),
                            durationSeconds = o.optLong("durationSeconds", 0L).coerceAtLeast(0L),
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }

            val history = mutableListOf<DownloadEntity>()
            root.optJSONArray("history")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url", "").trim()
                    if (!isHttpUrl(url)) continue
                    history.add(
                        DownloadEntity(
                            url = url,
                            title = o.optString("title", ""),
                            author = o.optString("author", ""),
                            sourceSite = o.optString("sourceSite", ""),
                            thumbnailUrl = o.optString("thumbnailUrl", ""),
                            durationSeconds = o.optLong("durationSeconds", 0L).coerceAtLeast(0L),
                            formatSelector = o.optString("formatSelector", "bestvideo+bestaudio/best"),
                            formatLabel = o.optString("formatLabel", ""),
                            container = o.optString("container", "mp4"),
                            isAudioOnly = o.optBoolean("isAudioOnly", false),
                            estimatedBytes = o.optLong("estimatedBytes", 0L).coerceAtLeast(0L),
                            downloadedBytes = o.optLong("downloadedBytes", 0L).coerceAtLeast(0L),
                            progressPercent = 100f,
                            status = DownloadStatus.COMPLETED.name,
                            outputMediaUri = o.optString("outputMediaUri", "").ifBlank { null },
                            wifiOnly = o.optBoolean("wifiOnly", false),
                            destinationMode = o.optString("destinationMode", "MOVIES"),
                            customTreeUri = o.optString("customTreeUri", "").ifBlank { null },
                            customFolderLabel = o.optString("customFolderLabel", "").ifBlank { null },
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }

            val dataUsage = mutableListOf<DataUsageEntity>()
            root.optJSONArray("dataUsage")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val dateKey = o.optString("dateKey", "").trim()
                    if (dateKey.isBlank()) continue
                    dataUsage.add(
                        DataUsageEntity(
                            dateKey = dateKey,
                            bytesDownloaded = o.optLong("bytesDownloaded", 0L).coerceAtLeast(0L),
                        ),
                    )
                }
            }

            return BackupPayload(
                schemaVersion = version,
                createdAtMs = root.optLong("createdAtMs", System.currentTimeMillis()),
                includesSecrets = includesSecrets,
                preferences = prefs,
                cookiesText = cookiesText,
                savedLinks = savedLinks,
                history = history,
                dataUsage = dataUsage,
            )
        }

        private inline fun <reified T : Enum<T>> safeEnum(name: String, default: T): T {
            return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
        }
    }
}
