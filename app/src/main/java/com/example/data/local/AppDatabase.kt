package com.example.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.example.data.local.dao.AnalyzedVideoDao
import com.example.data.local.dao.DataUsageDao
import com.example.data.local.dao.DownloadDao
import com.example.data.local.dao.SavedLinkDao
import com.example.data.local.entity.AnalyzedVideoEntity
import com.example.data.local.entity.DataUsageEntity
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.SavedLinkEntity

@Database(
    entities = [
        DownloadEntity::class,
        SavedLinkEntity::class,
        DataUsageEntity::class,
        AnalyzedVideoEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun savedLinkDao(): SavedLinkDao
    abstract fun dataUsageDao(): DataUsageDao
    abstract fun analyzedVideoDao(): AnalyzedVideoDao
}
