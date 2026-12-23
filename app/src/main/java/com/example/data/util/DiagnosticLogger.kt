package com.example.data.util

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import com.example.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight, privacy-safe rolling diagnostic logger for troubleshooting analysis
 * and download errors without impacting low-RAM devices or leaking credentials.
 */
@Singleton
class DiagnosticLogger @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val logFile: File
        get() = File(context.filesDir, LOG_FILE_NAME)

    @Volatile
    private var loadedFromDisk = false

    @Volatile
    private var flushPending = false

    fun log(tag: String, message: String) {
        val timestamp = formatTimestamp(System.currentTimeMillis())
        val safeTag = tag.trim().take(20).ifEmpty { "APP" }
        val safeMessage = redactSensitive(message).take(MAX_LINE_LENGTH)
        val line = "[$timestamp] [$safeTag] $safeMessage"

        synchronized(lock) {
            ensureLoadedLocked()
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(line)
            if (!flushPending) {
                flushPending = true
                scope.launch { flushToDisk() }
            }
        }
    }

    fun getEntryCount(): Int = synchronized(lock) {
        ensureLoadedLocked()
        entries.size
    }

    fun getRecentText(maxLines: Int = MAX_ENTRIES): String = synchronized(lock) {
        ensureLoadedLocked()
        if (entries.isEmpty()) return ""
        val start = (entries.size - maxLines).coerceAtLeast(0)
        entries.toList().subList(start, entries.size).joinToString("\n")
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            loadedFromDisk = true
        }
        scope.launch {
            runCatching {
                if (logFile.exists()) logFile.delete()
            }
        }
    }

    suspend fun exportReportToUri(
        uri: Uri,
        engineVersion: String,
        cookiesCount: Int,
        remoteEnabled: Boolean,
        remoteUrl: String,
        remoteMode: String,
        networkLabel: String,
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val report = buildReportText(
                engineVersion = engineVersion,
                cookiesCount = cookiesCount,
                remoteEnabled = remoteEnabled,
                remoteUrl = remoteUrl,
                remoteMode = remoteMode,
                networkLabel = networkLabel,
            )
            val bytes = report.toByteArray(Charsets.UTF_8)
            val out = context.contentResolver.openOutputStream(uri, "wt")
                ?: error("Não foi possível abrir o arquivo para salvar o relatório.")
            out.use {
                it.write(bytes)
                it.flush()
            }
            bytes.size
        }
    }

    fun buildReportText(
        engineVersion: String,
        cookiesCount: Int,
        remoteEnabled: Boolean,
        remoteUrl: String,
        remoteMode: String,
        networkLabel: String,
    ): String {
        val ramInfo = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val totalMb = mi.totalMem / (1024 * 1024)
            val availMb = mi.availMem / (1024 * 1024)
            val lowRam = am?.isLowRamDevice == true
            "${totalMb} MB total (${availMb} MB livre, lowRam=$lowRam)"
        }.getOrDefault("desconhecido")

        val remoteHost = runCatching {
            if (remoteUrl.isBlank()) "não configurado" else URI(remoteUrl.trim()).host ?: "inválido"
        }.getOrDefault("inválido")

        val logs = getRecentText().ifBlank { "(nenhum evento registrado ainda)" }

        return buildString {
            appendLine("=== Relatório de Diagnóstico BaixaJá ===")
            appendLine("Data: ${formatFullDate(System.currentTimeMillis())}")
            appendLine("Versão do app: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("RAM: $ramInfo")
            appendLine("Rede: $networkLabel")
            appendLine("Motor yt-dlp: ${engineVersion.ifBlank { "desconhecido" }}")
            appendLine("Cookies salvos: $cookiesCount (valores omitidos por segurança)")
            appendLine("Servidor Render: ativo=$remoteEnabled, modo=$remoteMode, host=$remoteHost (API Key omitida)")
            appendLine("-----------------------------------------")
            appendLine(logs)
            appendLine("=========================================")
        }
    }

    private fun ensureLoadedLocked() {
        if (loadedFromDisk) return
        loadedFromDisk = true
        runCatching {
            val file = logFile
            if (!file.exists()) return
            val lines = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
            val start = (lines.size - MAX_ENTRIES).coerceAtLeast(0)
            for (i in start until lines.size) {
                entries.addLast(lines[i].take(MAX_LINE_LENGTH))
            }
        }
    }

    private fun flushToDisk() {
        val snapshot: String
        synchronized(lock) {
            flushPending = false
            snapshot = entries.joinToString("\n")
        }
        runCatching {
            val tmp = File(context.filesDir, "$LOG_FILE_NAME.tmp")
            val content = if (snapshot.length > MAX_FILE_CHARS) {
                snapshot.takeLast(MAX_FILE_CHARS)
            } else {
                snapshot
            }
            tmp.writeText(content, Charsets.UTF_8)
            if (logFile.exists()) logFile.delete()
            tmp.renameTo(logFile)
        }
    }

    private fun formatTimestamp(ms: Long): String {
        return SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(ms))
    }

    private fun formatFullDate(ms: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    }

    companion object {
        private const val LOG_FILE_NAME = "diagnostic_log.txt"
        private const val MAX_ENTRIES = 250
        private const val MAX_LINE_LENGTH = 360
        private const val MAX_FILE_CHARS = 80_000

        private val HEADER_SECRET_REGEX = Regex(
            """(?i)\b(cookie|set-cookie|authorization|x-api-key|api[_-]?key|token|password|passwd|session(?:id)?)\s*[:=]\s*[^\s,;'"}\]]+""",
        )
        private val QUERY_SECRET_REGEX = Regex(
            """(?i)([?&](?:sig|signature|token|key|api_key|apikey|auth|pass|password|cookie|session)=)[^&\s]+""",
        )

        fun defaultReportFileName(nowMs: Long = System.currentTimeMillis()): String {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMs))
            return "baixaja_relatorio_$stamp.txt"
        }

        internal fun redactSensitive(raw: String): String {
            return raw
                .replace("\r", " ")
                .replace("\n", " ")
                .replace(HEADER_SECRET_REGEX) { m -> "${m.groupValues[1]}=[ocultado]" }
                .replace(QUERY_SECRET_REGEX) { m -> "${m.groupValues[1]}[ocultado]" }
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
    }
}
