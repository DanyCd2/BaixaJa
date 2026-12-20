package com.example.domain.util

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {
    private val ptBr = Locale.forLanguageTag("pt-BR")

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "--:--"
        val hrs = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hrs > 0) {
            String.format(ptBr, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(ptBr, "%02d:%02d", mins, secs)
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return ""
        return when {
            seconds < 60 -> "${seconds}s restantes"
            seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
            else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Desconhecido"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(ptBr, "%.2f GB", gb)
            mb >= 1.0 -> String.format(ptBr, "%.1f MB", mb)
            else -> String.format(ptBr, "%.0f KB", kb)
        }
    }

    fun formatBytesShort(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        return formatBytes(bytes)
    }

    fun formatCount(count: Long?): String? {
        if (count == null || count < 0) return null
        return when {
            count >= 1_000_000_000 -> String.format(ptBr, "%.1f bi", count / 1_000_000_000.0)
            count >= 1_000_000 -> String.format(ptBr, "%.1f mi", count / 1_000_000.0)
            count >= 1_000 -> String.format(ptBr, "%.1f mil", count / 1_000.0)
            else -> count.toString()
        }
    }

    fun formatUploadDate(rawDate: String): String {
        if (rawDate.length != 8 || !rawDate.all { it.isDigit() }) return rawDate
        return runCatching {
            val parsed = LocalDate.parse(rawDate, DateTimeFormatter.BASIC_ISO_DATE)
            parsed.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", ptBr))
        }.getOrDefault(rawDate)
    }

    fun todayKey(): String = LocalDate.now().toString()
}
