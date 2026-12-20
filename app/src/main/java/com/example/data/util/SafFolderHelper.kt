package com.example.data.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.domain.model.DownloadDestinationMode

object SafFolderHelper {

    fun persistAndLabelFolder(context: Context, treeUri: Uri): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        return formatFolderLabel(context, treeUri)
    }

    fun formatFolderLabel(context: Context, treeUri: Uri): String {
        val docName = runCatching {
            DocumentFile.fromTreeUri(context, treeUri)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() }

        val pathPart = treeUri.lastPathSegment
            ?.substringAfter(':', missingDelimiterValue = "")
            ?.trim('/')
            ?.takeIf { it.isNotBlank() }

        return pathPart ?: docName ?: "Pasta escolhida"
    }

    fun destinationDisplayName(
        mode: DownloadDestinationMode,
        customFolderLabel: String,
    ): String {
        return when (mode) {
            DownloadDestinationMode.MOVIES -> "Movies/BaixaJá"
            DownloadDestinationMode.DOWNLOADS -> "Download/BaixaJá"
            DownloadDestinationMode.CUSTOM_FOLDER -> customFolderLabel.ifBlank { "Pasta personalizada" }
        }
    }
}
