package com.example.service

/**
 * Constantes compartilhadas pelo Foreground Service de downloads (Etapa 3).
 */
object DownloadServiceConstants {
    const val NOTIFICATION_CHANNEL_ID = "baixaja_downloads_channel"
    const val ACTION_PAUSE = "com.example.action.PAUSE_DOWNLOAD"
    const val ACTION_RESUME = "com.example.action.RESUME_DOWNLOAD"
    const val ACTION_CANCEL = "com.example.action.CANCEL_DOWNLOAD"
    const val EXTRA_DOWNLOAD_ID = "extra_download_id"
}
