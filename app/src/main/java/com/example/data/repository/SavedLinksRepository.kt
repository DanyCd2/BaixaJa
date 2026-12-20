package com.example.data.repository

import com.example.data.engine.YoutubeDlEngine
import com.example.data.local.dao.SavedLinkDao
import com.example.data.local.entity.SavedLinkEntity
import com.example.domain.util.LinkValidator
import com.example.domain.util.UrlExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class SaveLinksResult(
    val insertedIds: List<Long>,
    val addedCount: Int,
    val duplicateCount: Int,
    val totalSavedCount: Int,
)

@Singleton
class SavedLinksRepository @Inject constructor(
    private val savedLinkDao: SavedLinkDao,
    private val youtubeDlEngine: YoutubeDlEngine,
) {
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val savedLinksFlow: Flow<List<SavedLinkEntity>> = savedLinkDao.observeAll()
    val savedCountFlow: Flow<Int> = savedLinkDao.observeCount()

    suspend fun saveLinks(rawUrls: List<String>, fetchMetadataAsync: Boolean = true): List<Long> {
        return saveLinksDetailed(rawUrls, fetchMetadataAsync).insertedIds
    }

    suspend fun saveLinksDetailed(
        rawUrls: List<String>,
        fetchMetadataAsync: Boolean = true,
    ): SaveLinksResult {
        val allNormalized = LinkedHashSet<String>()
        for (raw in rawUrls) {
            LinkValidator.extractAllSavableUrls(raw).forEach { allNormalized.add(it) }
        }

        val insertedIds = mutableListOf<Long>()
        var addedCount = 0
        var duplicateCount = 0

        for (normalizedUrl in allNormalized) {
            val existing = savedLinkDao.findByUrl(normalizedUrl)
            if (existing != null) {
                insertedIds.add(existing.id)
                duplicateCount++
                continue
            }
            val extracted = UrlExtractor.extractFromText(normalizedUrl).links.firstOrNull()
            val platform = extracted?.platform?.displayName ?: "Web"
            val newId = savedLinkDao.insert(
                SavedLinkEntity(
                    id = 0L,
                    url = normalizedUrl,
                    platform = platform,
                    isFetchingMetadata = fetchMetadataAsync,
                ),
            )
            insertedIds.add(newId)
            addedCount++
            if (fetchMetadataAsync) {
                fetchMetadataInBackground(newId, normalizedUrl)
            }
        }

        val totalCount = savedLinkDao.getCountNow()
        return SaveLinksResult(
            insertedIds = insertedIds,
            addedCount = addedCount,
            duplicateCount = duplicateCount,
            totalSavedCount = totalCount,
        )
    }

    fun refreshMetadata(id: Long, url: String) {
        fetchMetadataInBackground(id, url)
    }

    private fun fetchMetadataInBackground(id: Long, url: String) {
        bgScope.launch {
            savedLinkDao.updateFetchingState(id, fetching = true, error = null)
            youtubeDlEngine.fetchMetadata(url).fold(
                onSuccess = { meta ->
                    savedLinkDao.updateMetadata(
                        id = id,
                        title = meta.title,
                        author = meta.author,
                        thumb = meta.thumbnailUrl,
                        duration = meta.durationSeconds,
                    )
                },
                onFailure = { error ->
                    savedLinkDao.updateFetchingState(
                        id = id,
                        fetching = false,
                        error = error.localizedMessage ?: "Prévia indisponível",
                    )
                },
            )
        }
    }

    suspend fun deleteById(id: Long) = savedLinkDao.deleteById(id)

    suspend fun deleteByIds(ids: List<Long>) {
        if (ids.isNotEmpty()) savedLinkDao.deleteByIds(ids)
    }
}
