package com.example.data.util

import android.content.Context
import android.os.Environment
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StorageHelper @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun getAvailableBytes(): Long {
        return runCatching {
            val target = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: Environment.getDataDirectory()
            val stat = StatFs(target.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.forLanguageTag("pt-BR"), "%.1f GB", mb / 1024.0)
        } else {
            String.format(Locale.forLanguageTag("pt-BR"), "%.0f MB", mb)
        }
    }
}
