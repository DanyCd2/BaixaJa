package com.example.domain.model

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    ERROR,
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class DefaultQualityMode {
    ALWAYS_ASK,
    BEST,
    SMALLEST,
}

enum class SupportedPlatform(val displayName: String) {
    INSTAGRAM("Instagram"),
    TIKTOK("TikTok"),
    FACEBOOK("Facebook"),
    X("X"),
    REDDIT("Reddit"),
    VIMEO("Vimeo"),
    TELEGRAM("Telegram"),
    YOUTUBE("YouTube"),
    OTHER("Site web"),
}

data class VideoLink(
    val rawUrl: String,
    val normalizedUrl: String,
    val platform: SupportedPlatform,
    val isTelegramPublic: Boolean = false,
    val isPlaylistHint: Boolean = false,
)
