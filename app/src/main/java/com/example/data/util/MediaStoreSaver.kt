package com.example.data.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.example.domain.model.DownloadDestinationMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

data class SavedMediaResult(
    val uri: Uri,
    val bytes: Long,
    val usedFallbackToDefault: Boolean = false,
)

@Singleton
class MediaStoreSaver @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun saveFileToDestination(
        sourceFile: File,
        desiredTitle: String,
        isAudioOnly: Boolean,
        destinationMode: DownloadDestinationMode,
        customTreeUri: String?,
        subFolder: String = "BaixaJá",
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        if (destinationMode == DownloadDestinationMode.CUSTOM_FOLDER && !customTreeUri.isNullOrBlank()) {
            val safResult = saveToSafTree(
                sourceFile = sourceFile,
                desiredTitle = desiredTitle,
                isAudioOnly = isAudioOnly,
                treeUriString = customTreeUri,
            )
            if (safResult.isSuccess) {
                return@withContext safResult
            }
        }

        val fallbackUsed = destinationMode == DownloadDestinationMode.CUSTOM_FOLDER
        val mediaRes = when (destinationMode) {
            DownloadDestinationMode.DOWNLOADS -> saveFileToDownloads(sourceFile, desiredTitle, isAudioOnly, subFolder)
            else -> saveFileToGallery(sourceFile, desiredTitle, isAudioOnly, subFolder)
        }
        mediaRes.map { (uri, bytes) ->
            SavedMediaResult(uri = uri, bytes = bytes, usedFallbackToDefault = fallbackUsed)
        }
    }

    private fun saveToSafTree(
        sourceFile: File,
        desiredTitle: String,
        isAudioOnly: Boolean,
        treeUriString: String,
    ): Result<SavedMediaResult> = runCatching {
        val treeUri = Uri.parse(treeUriString)
        val treeDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Pasta personalizada indisponível")
        if (!treeDoc.canWrite()) {
            error("Sem permissão de escrita na pasta selecionada")
        }

        val ext = sourceFile.extension.lowercase().ifBlank { if (isAudioOnly) "mp3" else "mp4" }
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (isAudioOnly) "audio/mpeg" else "video/mp4"
        val baseName = sanitizeFileName(desiredTitle)
        var targetName = "$baseName.$ext"
        var counter = 2
        while (treeDoc.findFile(targetName) != null && counter <= 50) {
            targetName = "${baseName}_($counter).$ext"
            counter++
        }

        val docFile = treeDoc.createFile(mimeType, targetName)
            ?: error("Falha ao criar arquivo na pasta escolhida")

        try {
            context.contentResolver.openOutputStream(docFile.uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: error("Falha ao gravar arquivo na pasta escolhida")

            SavedMediaResult(uri = docFile.uri, bytes = sourceFile.length())
        } catch (e: Exception) {
            runCatching { docFile.delete() }
            throw e
        }
    }

    suspend fun saveFileToDownloads(
        sourceFile: File,
        desiredTitle: String,
        isAudioOnly: Boolean,
        subFolder: String = "BaixaJá",
    ): Result<Pair<Uri, Long>> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext saveFileToGallery(sourceFile, desiredTitle, isAudioOnly, subFolder)
        }
        runCatching {
            val ext = sourceFile.extension.lowercase().ifBlank { if (isAudioOnly) "mp3" else "mp4" }
            val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: if (isAudioOnly) "audio/mpeg" else "video/mp4"
            val cleanName = sanitizeFileName(desiredTitle) + ".$ext"

            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativeDir = "${Environment.DIRECTORY_DOWNLOADS}/$subFolder"

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val targetUri = resolver.insert(collection, values)
                ?: error("Não foi possível criar arquivo na pasta Downloads")

            try {
                resolver.openOutputStream(targetUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("Falha ao abrir saída do MediaStore (Downloads)")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(targetUri, values, null, null)
                targetUri to sourceFile.length()
            } catch (e: Exception) {
                resolver.delete(targetUri, null, null)
                throw e
            }
        }
    }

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
            val uri = Uri.parse(uriString)
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentFile.fromSingleUri(context, uri)?.delete()
                    ?: DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null)
            }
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

