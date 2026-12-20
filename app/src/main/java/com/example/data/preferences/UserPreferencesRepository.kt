package com.example.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val wifiOnly: Boolean = false,
    val rememberQualityChoice: Boolean = true,
    val defaultQualityMode: DefaultQualityMode = DefaultQualityMode.ALWAYS_ASK,
    val lastSelectedQualityHeight: Int = 0,
    val lastSelectedAudioOnly: Boolean = false,
    val maxConcurrentDownloads: Int = 2,
    val concurrentFragments: Int = 4,
    val lastClipboardDismissedUrl: String = "",
    val whatsAppStatusTreeUri: String = "",
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val REMEMBER_QUALITY = booleanPreferencesKey("remember_quality_choice")
        val DEFAULT_QUALITY_MODE = stringPreferencesKey("default_quality_mode")
        val LAST_QUALITY_HEIGHT = intPreferencesKey("last_quality_height")
        val LAST_AUDIO_ONLY = booleanPreferencesKey("last_audio_only")
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val CONCURRENT_FRAGMENTS = intPreferencesKey("concurrent_fragments")
        val LAST_CLIPBOARD_DISMISSED = stringPreferencesKey("last_clipboard_dismissed_url")
        val WHATSAPP_TREE_URI = stringPreferencesKey("whatsapp_status_tree_uri")
    }

    val preferencesFlow: Flow<UserPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            UserPreferences(
                themeMode = prefs[Keys.THEME_MODE]
                    ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                    ?: ThemeMode.SYSTEM,
                wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
                rememberQualityChoice = prefs[Keys.REMEMBER_QUALITY] ?: true,
                defaultQualityMode = prefs[Keys.DEFAULT_QUALITY_MODE]
                    ?.let { runCatching { DefaultQualityMode.valueOf(it) }.getOrNull() }
                    ?: DefaultQualityMode.ALWAYS_ASK,
                lastSelectedQualityHeight = prefs[Keys.LAST_QUALITY_HEIGHT] ?: 0,
                lastSelectedAudioOnly = prefs[Keys.LAST_AUDIO_ONLY] ?: false,
                maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT_DOWNLOADS] ?: 2).coerceIn(1, 4),
                concurrentFragments = (prefs[Keys.CONCURRENT_FRAGMENTS] ?: 4).coerceIn(1, 8),
                lastClipboardDismissedUrl = prefs[Keys.LAST_CLIPBOARD_DISMISSED] ?: "",
                whatsAppStatusTreeUri = prefs[Keys.WHATSAPP_TREE_URI] ?: "",
            )
        }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setRememberQualityChoice(enabled: Boolean) {
        dataStore.edit { it[Keys.REMEMBER_QUALITY] = enabled }
    }

    suspend fun setDefaultQualityMode(mode: DefaultQualityMode) {
        dataStore.edit { it[Keys.DEFAULT_QUALITY_MODE] = mode.name }
    }

    suspend fun saveLastQualityChoice(height: Int, isAudioOnly: Boolean) {
        dataStore.edit {
            it[Keys.LAST_QUALITY_HEIGHT] = height
            it[Keys.LAST_AUDIO_ONLY] = isAudioOnly
        }
    }

    suspend fun setMaxConcurrentDownloads(count: Int) {
        dataStore.edit { it[Keys.MAX_CONCURRENT_DOWNLOADS] = count.coerceIn(1, 4) }
    }

    suspend fun setConcurrentFragments(count: Int) {
        dataStore.edit { it[Keys.CONCURRENT_FRAGMENTS] = count.coerceIn(1, 8) }
    }

    suspend fun setLastClipboardDismissedUrl(url: String) {
        dataStore.edit { it[Keys.LAST_CLIPBOARD_DISMISSED] = url }
    }

    suspend fun setWhatsAppStatusTreeUri(uriString: String) {
        dataStore.edit { it[Keys.WHATSAPP_TREE_URI] = uriString }
    }
}
