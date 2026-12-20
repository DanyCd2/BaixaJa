package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ConsumptionTag(val label: String) {
    DATA_SAVER("Economiza dados"),
    BALANCED("Equilibrado"),
    HIGH_QUALITY("Alta qualidade"),
}

@Serializable
data class VideoFormatOption(
    val id: String,
    val formatSelector: String,
    val resolutionLabel: String,
    val height: Int,
    val fps: Int,
    val ext: String,
    val estimatedBytes: Long,
    val isApproximateSize: Boolean,
    val consumptionTag: ConsumptionTag,
    val isAudioOnly: Boolean = false,
    val isSpecialPreset: Boolean = false,
    val audioFormat: String? = null,
    val subtitleNote: String = "",
)

@Serializable
data class PlaylistEntry(
    val id: String,
    val title: String,
    val url: String,
    val uploader: String,
    val durationSeconds: Long,
    val thumbnailUrl: String,
    val isSelected: Boolean = true,
)

@Serializable
data class VideoMetadata(
    val url: String,
    val title: String,
    val description: String,
    val author: String,
    val sourceSite: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val uploadDate: String,
    val viewCount: Long?,
    val likeCount: Long?,
    val isDrmProtected: Boolean = false,
    val isPlaylist: Boolean = false,
    val playlistEntries: List<PlaylistEntry> = emptyList(),
    val formatOptions: List<VideoFormatOption> = emptyList(),
)

data class WhatsAppStatusItem(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val isVideo: Boolean,
)

data class DataUsageSummary(
    val todayBytes: Long = 0L,
    val weekBytes: Long = 0L,
    val monthBytes: Long = 0L,
)
