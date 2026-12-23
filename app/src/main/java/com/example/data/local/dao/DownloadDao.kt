package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.DataUsageEntity
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.SavedLinkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING', 'PAUSED', 'ERROR') ORDER BY createdAt ASC")
    fun observeQueue(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY updatedAt DESC")
    fun observeHistory(): Flow<List<DownloadEntity>>

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING')")
    fun observeActiveCount(): Flow<Int>

    @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status = 'QUEUED' ORDER BY createdAt ASC")
    suspend fun getQueuedDownloads(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<DownloadEntity>): List<Long>

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query(
        "UPDATE downloads SET progressPercent = :progress, downloadedBytes = :downloadedBytes, " +
            "speedText = :speedText, etaSeconds = :etaSeconds, status = :status, updatedAt = :updatedAt " +
            "WHERE id = :id",
    )
    suspend fun updateProgress(
        id: Long,
        progress: Float,
        downloadedBytes: Long,
        speedText: String,
        etaSeconds: Long,
        status: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE downloads SET status = :status, errorMessage = :errorMessage, " +
            "speedText = '', etaSeconds = -1, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun updateStatus(
        id: Long,
        status: String,
        errorMessage: String? = null,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', progressPercent = 100, speedText = '', " +
            "etaSeconds = 0, outputMediaUri = :mediaUri, downloadedBytes = :finalBytes, " +
            "errorMessage = NULL, tempFilePath = NULL, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun markCompleted(
        id: Long,
        mediaUri: String,
        finalBytes: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status = 'ERROR'")
    suspend fun clearErrors()

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED'")
    suspend fun getHistoryDownloads(): List<DownloadEntity>

    @Query("DELETE FROM downloads WHERE status = 'COMPLETED'")
    suspend fun clearHistory()
}

@Dao
interface SavedLinkDao {
    @Query("SELECT * FROM saved_links ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SavedLinkEntity>>

    @Query("SELECT COUNT(*) FROM saved_links")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM saved_links")
    suspend fun getCountNow(): Int

    @Query("SELECT * FROM saved_links ORDER BY createdAt ASC")
    suspend fun getAllNow(): List<SavedLinkEntity>

    @Query("SELECT * FROM saved_links WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): SavedLinkEntity?

    @Query("SELECT * FROM saved_links WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SavedLinkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SavedLinkEntity): Long

    @Query(
        "UPDATE saved_links SET title = :title, author = :author, thumbnailUrl = :thumb, " +
            "durationSeconds = :duration, isFetchingMetadata = 0, metadataError = NULL WHERE id = :id",
    )
    suspend fun updateMetadata(
        id: Long,
        title: String,
        author: String,
        thumb: String,
        duration: Long,
    )

    @Query("UPDATE saved_links SET isFetchingMetadata = :fetching, metadataError = :error WHERE id = :id")
    suspend fun updateFetchingState(id: Long, fetching: Boolean, error: String?)

    @Query("DELETE FROM saved_links WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM saved_links WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

@Dao
interface DataUsageDao {
    @Query("SELECT * FROM data_usage ORDER BY dateKey DESC LIMIT 35")
    fun observeRecent(): Flow<List<DataUsageEntity>>

    @Query("SELECT bytesDownloaded FROM data_usage WHERE dateKey = :dateKey LIMIT 1")
    suspend fun getBytesForDay(dateKey: String): Long?

    @Query("SELECT * FROM data_usage ORDER BY dateKey DESC")
    suspend fun getAllNow(): List<DataUsageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DataUsageEntity)
}
