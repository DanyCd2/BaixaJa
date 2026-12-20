package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.model.DownloadStatus

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val title: String,
    val author: String = "",
    val sourceSite: String = "",
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val formatSelector: String = "bestvideo+bestaudio/best",
    val formatLabel: String = "",
    val container: String = "mp4",
    val isAudioOnly: Boolean = false,
    val estimatedBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val progressPercent: Float = 0f,
    val speedText: String = "",
    val etaSeconds: Long = -1L,
    val status: String = DownloadStatus.QUEUED.name,
    val outputMediaUri: String? = null,
    val tempFilePath: String? = null,
    val errorMessage: String? = null,
    val wifiOnly: Boolean = false,
    val destinationMode: String = "MOVIES",
    val customTreeUri: String? = null,
    val customFolderLabel: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "saved_links")
data class SavedLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val platform: String,
    val title: String = "",
    val author: String = "",
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val isFetchingMetadata: Boolean = false,
    val metadataError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "data_usage")
data class DataUsageEntity(
    @PrimaryKey val dateKey: String,
    val bytesDownloaded: Long = 0L,
)
