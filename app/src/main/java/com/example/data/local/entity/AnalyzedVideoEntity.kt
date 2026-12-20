package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "analyzed_videos")
data class AnalyzedVideoEntity(
    @PrimaryKey val id: String,
    val url: String,
    val status: String, // QUEUED, ANALYZING, READY, PAUSED, ERROR
    val title: String = "",
    val author: String = "",
    val sourceSite: String = "",
    val thumbnailUrl: String = "",
    val durationSeconds: Long = 0L,
    val formatCount: Int = 0,
    val metadataJson: String? = null,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)
