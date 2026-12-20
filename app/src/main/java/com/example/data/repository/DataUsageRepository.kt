package com.example.data.repository

import com.example.data.local.dao.DataUsageDao
import com.example.data.local.entity.DataUsageEntity
import com.example.domain.model.DataUsageSummary
import com.example.domain.util.Formatters
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DataUsageRepository @Inject constructor(
    private val dataUsageDao: DataUsageDao,
) {
    val summaryFlow: Flow<DataUsageSummary> = dataUsageDao.observeRecent().map { entries ->
        val today = LocalDate.now()
        val weekStart = today.minusDays(6)
        val monthStart = today.minusDays(29)

        var todayBytes = 0L
        var weekBytes = 0L
        var monthBytes = 0L

        for (entry in entries) {
            val date = runCatching { LocalDate.parse(entry.dateKey) }.getOrNull() ?: continue
            if (date == today) todayBytes += entry.bytesDownloaded
            if (!date.isBefore(weekStart)) weekBytes += entry.bytesDownloaded
            if (!date.isBefore(monthStart)) monthBytes += entry.bytesDownloaded
        }
        DataUsageSummary(
            todayBytes = todayBytes,
            weekBytes = weekBytes,
            monthBytes = monthBytes,
        )
    }

    suspend fun addDownloadedBytes(bytes: Long) {
        if (bytes <= 0L) return
        val key = Formatters.todayKey()
        val existing = dataUsageDao.getBytesForDay(key) ?: 0L
        dataUsageDao.upsert(DataUsageEntity(dateKey = key, bytesDownloaded = existing + bytes))
    }
}
