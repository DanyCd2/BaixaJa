package com.example.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.RemoteServerMode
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
    val concurrentFragments: Int = 6,
    val lastClipboardDismissedUrl: String = "",
    val whatsAppStatusTreeUri: String = "",
    val downloadDestinationMode: DownloadDestinationMode = DownloadDestinationMode.MOVIES,
    val customDownloadTreeUri: String = "",
    val customDownloadFolderLabel: String = "",
    val useRemoteServer: Boolean = false,
    val remoteServerUrl: String = "",
    val remoteServerApiKey: String = "",
    val remoteServerMode: RemoteServerMode = RemoteServerMode.HYBRID,
    val remoteServerConnected: Boolean = false,
    val remoteServerInfo: String = "",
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
        val DOWNLOAD_DEST_MODE = stringPreferencesKey("download_destination_mode")
        val CUSTOM_DOWNLOAD_TREE_URI = stringPreferencesKey("custom_download_tree_uri")
        val CUSTOM_DOWNLOAD_FOLDER_LABEL = stringPreferencesKey("custom_download_folder_label")
        val USE_REMOTE_SERVER = booleanPreferencesKey("use_remote_server")
        val REMOTE_SERVER_URL = stringPreferencesKey("remote_server_url")
        val REMOTE_SERVER_API_KEY = stringPreferencesKey("remote_server_api_key")
        val REMOTE_SERVER_MODE = stringPreferencesKey("remote_server_mode")
        val REMOTE_SERVER_CONNECTED = booleanPreferencesKey("remote_server_connected")
        val REMOTE_SERVER_INFO = stringPreferencesKey("remote_server_info")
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
                concurrentFragments = (prefs[Keys.CONCURRENT_FRAGMENTS] ?: 6).coerceIn(1, 8),
                lastClipboardDismissedUrl = prefs[Keys.LAST_CLIPBOARD_DISMISSED] ?: "",
                whatsAppStatusTreeUri = prefs[Keys.WHATSAPP_TREE_URI] ?: "",
                downloadDestinationMode = prefs[Keys.DOWNLOAD_DEST_MODE]
                    ?.let { runCatching { DownloadDestinationMode.valueOf(it) }.getOrNull() }
                    ?: DownloadDestinationMode.MOVIES,
                customDownloadTreeUri = prefs[Keys.CUSTOM_DOWNLOAD_TREE_URI] ?: "",
                customDownloadFolderLabel = prefs[Keys.CUSTOM_DOWNLOAD_FOLDER_LABEL] ?: "",
                useRemoteServer = prefs[Keys.USE_REMOTE_SERVER] ?: false,
                remoteServerUrl = prefs[Keys.REMOTE_SERVER_URL] ?: "",
                remoteServerApiKey = prefs[Keys.REMOTE_SERVER_API_KEY] ?: "",
                remoteServerMode = prefs[Keys.REMOTE_SERVER_MODE]
                    ?.let { runCatching { RemoteServerMode.valueOf(it) }.getOrNull() }
                    ?: RemoteServerMode.HYBRID,
                remoteServerConnected = prefs[Keys.REMOTE_SERVER_CONNECTED] ?: false,
                remoteServerInfo = prefs[Keys.REMOTE_SERVER_INFO] ?: "",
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

    suspend fun setDownloadDestination(
        mode: DownloadDestinationMode,
        customTreeUri: String = "",
        customFolderLabel: String = "",
    ) {
        dataStore.edit {
            it[Keys.DOWNLOAD_DEST_MODE] = mode.name
            if (mode == DownloadDestinationMode.CUSTOM_FOLDER) {
                it[Keys.CUSTOM_DOWNLOAD_TREE_URI] = customTreeUri
                it[Keys.CUSTOM_DOWNLOAD_FOLDER_LABEL] = customFolderLabel
            }
        }
    }

    suspend fun setUseRemoteServer(enabled: Boolean) {
        dataStore.edit { it[Keys.USE_REMOTE_SERVER] = enabled }
    }

    suspend fun setRemoteServerConfig(url: String, apiKey: String) {
        dataStore.edit {
            it[Keys.REMOTE_SERVER_URL] = url.trim()
            it[Keys.REMOTE_SERVER_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setRemoteServerMode(mode: RemoteServerMode) {
        dataStore.edit { it[Keys.REMOTE_SERVER_MODE] = mode.name }
    }

    suspend fun saveRemoteServerConnected(url: String, apiKey: String, info: String) {
        dataStore.edit {
            it[Keys.USE_REMOTE_SERVER] = true
            it[Keys.REMOTE_SERVER_CONNECTED] = true
            it[Keys.REMOTE_SERVER_URL] = url.trim()
            it[Keys.REMOTE_SERVER_API_KEY] = apiKey.trim()
            it[Keys.REMOTE_SERVER_INFO] = info.trim()
        }
    }

    suspend fun disconnectRemoteServer() {
        dataStore.edit {
            it[Keys.USE_REMOTE_SERVER] = false
            it[Keys.REMOTE_SERVER_CONNECTED] = false
            it[Keys.REMOTE_SERVER_INFO] = ""
        }
    }

    suspend fun restorePreferences(prefs: UserPreferences) {
        dataStore.edit {
            it[Keys.THEME_MODE] = prefs.themeMode.name
            it[Keys.WIFI_ONLY] = prefs.wifiOnly
            it[Keys.REMEMBER_QUALITY] = prefs.rememberQualityChoice
            it[Keys.DEFAULT_QUALITY_MODE] = prefs.defaultQualityMode.name
            it[Keys.LAST_QUALITY_HEIGHT] = prefs.lastSelectedQualityHeight.coerceAtLeast(0)
            it[Keys.LAST_AUDIO_ONLY] = prefs.lastSelectedAudioOnly
            it[Keys.MAX_CONCURRENT_DOWNLOADS] = prefs.maxConcurrentDownloads.coerceIn(1, 4)
            it[Keys.CONCURRENT_FRAGMENTS] = prefs.concurrentFragments.coerceIn(1, 8)
            it[Keys.LAST_CLIPBOARD_DISMISSED] = prefs.lastClipboardDismissedUrl
            it[Keys.WHATSAPP_TREE_URI] = prefs.whatsAppStatusTreeUri
            it[Keys.DOWNLOAD_DEST_MODE] = prefs.downloadDestinationMode.name
            it[Keys.CUSTOM_DOWNLOAD_TREE_URI] = prefs.customDownloadTreeUri
            it[Keys.CUSTOM_DOWNLOAD_FOLDER_LABEL] = prefs.customDownloadFolderLabel
            it[Keys.USE_REMOTE_SERVER] = prefs.useRemoteServer
            it[Keys.REMOTE_SERVER_URL] = prefs.remoteServerUrl.trim()
            it[Keys.REMOTE_SERVER_API_KEY] = prefs.remoteServerApiKey.trim()
            it[Keys.REMOTE_SERVER_MODE] = prefs.remoteServerMode.name
            it[Keys.REMOTE_SERVER_CONNECTED] = prefs.remoteServerConnected
            it[Keys.REMOTE_SERVER_INFO] = prefs.remoteServerInfo.trim()
        }
    }
}
