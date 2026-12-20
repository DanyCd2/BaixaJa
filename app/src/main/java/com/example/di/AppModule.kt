package com.example.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import androidx.work.WorkManager
import com.example.data.local.AppDatabase
import com.example.data.local.dao.AnalyzedVideoDao
import com.example.data.local.dao.DataUsageDao
import com.example.data.local.dao.DownloadDao
import com.example.data.local.dao.SavedLinkDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "baixaja_preferences",
)

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "baixaja.db",
        )
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN destinationMode TEXT NOT NULL DEFAULT 'MOVIES'")
            db.execSQL("ALTER TABLE downloads ADD COLUMN customTreeUri TEXT")
            db.execSQL("ALTER TABLE downloads ADD COLUMN customFolderLabel TEXT")
        }
    }

    private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS analyzed_videos (
                    id TEXT NOT NULL PRIMARY KEY,
                    url TEXT NOT NULL,
                    status TEXT NOT NULL,
                    title TEXT NOT NULL DEFAULT '',
                    author TEXT NOT NULL DEFAULT '',
                    sourceSite TEXT NOT NULL DEFAULT '',
                    thumbnailUrl TEXT NOT NULL DEFAULT '',
                    durationSeconds INTEGER NOT NULL DEFAULT 0,
                    formatCount INTEGER NOT NULL DEFAULT 0,
                    metadataJson TEXT,
                    errorMessage TEXT,
                    createdAtMs INTEGER NOT NULL DEFAULT 0,
                    updatedAtMs INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
        }
    }

    @Provides
    @Singleton
    fun provideDownloadDao(database: AppDatabase): DownloadDao = database.downloadDao()

    @Provides
    @Singleton
    fun provideSavedLinkDao(database: AppDatabase): SavedLinkDao = database.savedLinkDao()

    @Provides
    @Singleton
    fun provideDataUsageDao(database: AppDatabase): DataUsageDao = database.dataUsageDao()

    @Provides
    @Singleton
    fun provideAnalyzedVideoDao(database: AppDatabase): AnalyzedVideoDao = database.analyzedVideoDao()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> {
        return context.userPreferencesDataStore
    }

    @Provides
    @Singleton
    fun provideWorkManager(@ApplicationContext context: Context): WorkManager {
        return WorkManager.getInstance(context)
    }
}
