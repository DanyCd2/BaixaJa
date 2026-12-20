package com.example.data.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaStoreSaver @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun saveFileToGallery(
        sourceFile: File,
        desiredTitle: String,
        isAudioOnly: Boolean,
        subFolder: String = "BaixaJá",
    ): Result<Pair<Uri, Long>> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = sourceFile.extension.lowercase().ifBlank { if (isAudioOnly) "mp3" else "mp4" }
            val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: if (isAudioOnly) "audio/mpeg" else "video/mp4"
            val cleanName = sanitizeFileName(desiredTitle) + ".$ext"

            val collection = if (isAudioOnly) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
            }

            val relativeDir = if (isAudioOnly) {
                "${Environment.DIRECTORY_MUSIC}/$subFolder"
            } else {
                "${Environment.DIRECTORY_MOVIES}/$subFolder"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val resolver = context.contentResolver
            val targetUri = resolver.insert(collection, values)
                ?: error("Não foi possível criar arquivo na galeria")

            try {
                resolver.openOutputStream(targetUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("Falha ao abrir saída do MediaStore")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(targetUri, values, null, null)
                }
                targetUri to sourceFile.length()
            } catch (e: Exception) {
                resolver.delete(targetUri, null, null)
                throw e
            }
        }
    }

    suspend fun saveStreamToGallery(
        inputStreamProvider: () -> InputStream?,
        displayName: String,
        mimeType: String,
        isVideo: Boolean,
        subFolder: String = "BaixaJá/Status",
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val collection = when {
                isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val relativeDir = if (isVideo) {
                "${Environment.DIRECTORY_MOVIES}/$subFolder"
            } else {
                "${Environment.DIRECTORY_PICTURES}/$subFolder"
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val targetUri = resolver.insert(collection, values)
                ?: error("Falha ao salvar Status na galeria")

            try {
                val input = inputStreamProvider() ?: error("Não foi possível ler o arquivo de status")
                input.use { stream ->
                    resolver.openOutputStream(targetUri)?.use { out ->
                        stream.copyTo(out)
                    } ?: error("Falha ao gravar arquivo de status")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(targetUri, values, null, null)
                }
                targetUri
            } catch (e: Exception) {
                resolver.delete(targetUri, null, null)
                throw e
            }
        }
    }

    suspend fun deleteMediaUri(uriString: String?) = withContext(Dispatchers.IO) {
        if (uriString.isNullOrBlank()) return@withContext
        runCatching {
            context.contentResolver.delete(Uri.parse(uriString), null, null)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_")
            .trim()
            .take(80)
        return cleaned.ifBlank { "video_${System.currentTimeMillis()}" }
    }
}
