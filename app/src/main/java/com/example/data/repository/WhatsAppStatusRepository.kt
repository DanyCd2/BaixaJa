package com.example.data.repository

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.data.util.MediaStoreSaver
import com.example.domain.model.WhatsAppStatusItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WhatsAppStatusRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaStoreSaver: MediaStoreSaver,
) {
    suspend fun listStatuses(treeUriString: String): Result<List<WhatsAppStatusItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (treeUriString.isBlank()) return@runCatching emptyList()
                val treeUri = Uri.parse(treeUriString)
                val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                    ?: error("Não foi possível abrir a pasta selecionada")
                val files = rootDoc.listFiles()
                files
                    .filter { doc ->
                        val name = doc.name.orEmpty().lowercase()
                        doc.isFile && (
                            name.endsWith(".mp4") ||
                                name.endsWith(".jpg") ||
                                name.endsWith(".jpeg") ||
                                name.endsWith(".png") ||
                                name.endsWith(".webp")
                            ) && !name.startsWith(".")
                    }
                    .sortedByDescending { it.lastModified() }
                    .map { doc ->
                        val name = doc.name.orEmpty()
                        val mime = doc.type ?: if (name.endsWith(".mp4", true)) "video/mp4" else "image/jpeg"
                        WhatsAppStatusItem(
                            uriString = doc.uri.toString(),
                            displayName = name,
                            mimeType = mime,
                            sizeBytes = doc.length(),
                            lastModified = doc.lastModified(),
                            isVideo = mime.startsWith("video/") || name.endsWith(".mp4", true),
                        )
                    }
            }
        }

    suspend fun saveStatusToGallery(item: WhatsAppStatusItem): Result<Uri> {
        val uri = Uri.parse(item.uriString)
        return mediaStoreSaver.saveStreamToGallery(
            inputStreamProvider = { context.contentResolver.openInputStream(uri) },
            displayName = "Status_${item.displayName}",
            mimeType = item.mimeType,
            isVideo = item.isVideo,
            subFolder = "BaixaJá/Status",
        )
    }
}
