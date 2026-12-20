package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.AnalyzedVideoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AnalyzedVideoDao {
    @Query("SELECT * FROM analyzed_videos ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<AnalyzedVideoEntity>>

    @Query("SELECT * FROM analyzed_videos WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<AnalyzedVideoEntity?>

    @Query("SELECT * FROM analyzed_videos WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AnalyzedVideoEntity?

    @Query("SELECT * FROM analyzed_videos WHERE url = :url ORDER BY updatedAtMs DESC LIMIT 1")
    suspend fun findLatestByUrl(url: String): AnalyzedVideoEntity?

    @Query("SELECT * FROM analyzed_videos WHERE status IN ('PAUSED', 'ERROR') ORDER BY updatedAtMs DESC")
    suspend fun getStoppedOrFailed(): List<AnalyzedVideoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AnalyzedVideoEntity)

    @Query("UPDATE analyzed_videos SET status = :status, errorMessage = :errorMessage, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateStatus(
        id: String,
        status: String,
        errorMessage: String? = null,
        updatedAtMs: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE analyzed_videos SET status = 'READY', title = :title, author = :author, " +
            "sourceSite = :sourceSite, thumbnailUrl = :thumbnailUrl, durationSeconds = :durationSeconds, " +
            "formatCount = :formatCount, metadataJson = :metadataJson, errorMessage = NULL, " +
            "updatedAtMs = :updatedAtMs WHERE id = :id",
    )
    suspend fun markReady(
        id: String,
        title: String,
        author: String,
        sourceSite: String,
        thumbnailUrl: String,
        durationSeconds: Long,
        formatCount: Int,
        metadataJson: String,
        updatedAtMs: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE analyzed_videos SET status = 'PAUSED', errorMessage = :message, updatedAtMs = :updatedAtMs " +
            "WHERE status IN ('QUEUED', 'ANALYZING')",
    )
    suspend fun markInterruptedAsPaused(
        message: String,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): Int

    @Query("DELETE FROM analyzed_videos WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM analyzed_videos WHERE status = 'ERROR'")
    suspend fun clearErrors()
}
