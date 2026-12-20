package com.example.ui.metadata

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.engine.YoutubeDlEngine
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.util.NetworkMonitor
import com.example.data.util.StorageHelper
import com.example.domain.model.VideoFormatOption
import com.example.domain.model.VideoMetadata
import com.example.service.DownloadQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface MetadataLoadState {
    data object Loading : MetadataLoadState
    data class Success(val metadata: VideoMetadata) : MetadataLoadState
    data class Error(val message: String) : MetadataLoadState
}

data class PendingDownloadCheck(
    val format: VideoFormatOption,
    val isMobileDataWarning: Boolean,
    val isLowStorageWarning: Boolean,
    val freeStorageBytes: Long,
)

data class MetadataUiState(
    val url: String = "",
    val loadState: MetadataLoadState = MetadataLoadState.Loading,
    val showQualitySheet: Boolean = false,
    val rememberChoice: Boolean = true,
    val pendingCheck: PendingDownloadCheck? = null,
    val queuedMessage: String? = null,
    val navigateToQueue: Boolean = false,
)

@HiltViewModel
class MetadataViewModel @Inject constructor(
    private val youtubeDlEngine: YoutubeDlEngine,
    private val queueManager: DownloadQueueManager,
    private val preferencesRepository: UserPreferencesRepository,
    private val networkMonitor: NetworkMonitor,
    private val storageHelper: StorageHelper,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MetadataUiState())
    val uiState: StateFlow<MetadataUiState> = _uiState.asStateFlow()

    private var loadedUrl: String = ""

    fun load(url: String, forceReload: Boolean = false) {
        if (url.isBlank()) return
        if (!forceReload && url == loadedUrl && _uiState.value.loadState is MetadataLoadState.Success) {
            return
        }
        loadedUrl = url
        _uiState.update { it.copy(url = url, loadState = MetadataLoadState.Loading) }

        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            _uiState.update { it.copy(rememberChoice = prefs.rememberQualityChoice) }

            youtubeDlEngine.fetchMetadata(url).fold(
                onSuccess = { metadata ->
                    _uiState.update { it.copy(loadState = MetadataLoadState.Success(metadata)) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            loadState = MetadataLoadState.Error(
                                error.localizedMessage ?: "Falha ao analisar este vídeo.",
                            ),
                        )
                    }
                },
            )
        }
    }

    fun onOpenQualitySheet() {
        _uiState.update { it.copy(showQualitySheet = true) }
    }

    fun onDismissQualitySheet() {
        _uiState.update { it.copy(showQualitySheet = false) }
    }

    fun onRememberChoiceChanged(enabled: Boolean) {
        _uiState.update { it.copy(rememberChoice = enabled) }
        viewModelScope.launch {
            preferencesRepository.setRememberQualityChoice(enabled)
        }
    }

    fun onTogglePlaylistEntry(entryId: String) {
        val current = _uiState.value.loadState as? MetadataLoadState.Success ?: return
        val updatedEntries = current.metadata.playlistEntries.map { entry ->
            if (entry.id == entryId) entry.copy(isSelected = !entry.isSelected) else entry
        }
        _uiState.update {
            it.copy(
                loadState = MetadataLoadState.Success(
                    current.metadata.copy(playlistEntries = updatedEntries),
                ),
            )
        }
    }

    fun onSelectAllPlaylist(selectAll: Boolean) {
        val current = _uiState.value.loadState as? MetadataLoadState.Success ?: return
        val updatedEntries = current.metadata.playlistEntries.map { it.copy(isSelected = selectAll) }
        _uiState.update {
            it.copy(
                loadState = MetadataLoadState.Success(
                    current.metadata.copy(playlistEntries = updatedEntries),
                ),
            )
        }
    }

    fun onFormatChosen(option: VideoFormatOption) {
        _uiState.update { it.copy(showQualitySheet = false) }
        if (_uiState.value.rememberChoice) {
            viewModelScope.launch {
                preferencesRepository.saveLastQualityChoice(option.height, option.isAudioOnly)
            }
        }

        val freeBytes = storageHelper.getAvailableBytes()
        val lowStorage = option.estimatedBytes > 0L && freeBytes > 0L && option.estimatedBytes > freeBytes
        val mobileWarning = networkMonitor.isMobileData() && option.estimatedBytes > 0L

        if (lowStorage || mobileWarning) {
            _uiState.update {
                it.copy(
                    pendingCheck = PendingDownloadCheck(
                        format = option,
                        isMobileDataWarning = mobileWarning,
                        isLowStorageWarning = lowStorage,
                        freeStorageBytes = freeBytes,
                    ),
                )
            }
        } else {
            confirmDownload(option, waitForWifi = false)
        }
    }

    fun onDismissPendingCheck() {
        _uiState.update { it.copy(pendingCheck = null) }
    }

    fun confirmDownload(option: VideoFormatOption, waitForWifi: Boolean) {
        _uiState.update { it.copy(pendingCheck = null) }
        val meta = (_uiState.value.loadState as? MetadataLoadState.Success)?.metadata ?: return

        viewModelScope.launch {
            if (meta.isPlaylist) {
                val selected = meta.playlistEntries.filter { it.isSelected }
                selected.forEach { entry ->
                    queueManager.enqueueDownload(
                        url = entry.url,
                        title = entry.title,
                        author = entry.uploader.ifBlank { meta.author },
                        sourceSite = meta.sourceSite,
                        thumbnailUrl = entry.thumbnailUrl.ifBlank { meta.thumbnailUrl },
                        durationSeconds = entry.durationSeconds,
                        formatSelector = option.formatSelector,
                        formatLabel = option.resolutionLabel,
                        container = option.ext.lowercase(),
                        isAudioOnly = option.isAudioOnly,
                        estimatedBytes = 0L,
                        forceWifiOnly = if (waitForWifi) true else null,
                    )
                }
                _uiState.update {
                    it.copy(
                        queuedMessage = "${selected.size} vídeo(s) adicionado(s) à fila",
                        navigateToQueue = true,
                    )
                }
            } else {
                queueManager.enqueueDownload(
                    url = meta.url,
                    title = meta.title,
                    author = meta.author,
                    sourceSite = meta.sourceSite,
                    thumbnailUrl = meta.thumbnailUrl,
                    durationSeconds = meta.durationSeconds,
                    formatSelector = option.formatSelector,
                    formatLabel = option.resolutionLabel,
                    container = option.ext.lowercase(),
                    isAudioOnly = option.isAudioOnly,
                    estimatedBytes = option.estimatedBytes,
                    forceWifiOnly = if (waitForWifi) true else null,
                )
                _uiState.update {
                    it.copy(
                        queuedMessage = if (waitForWifi) {
                            "Agendado para quando houver Wi-Fi"
                        } else {
                            "Adicionado à fila de downloads"
                        },
                        navigateToQueue = true,
                    )
                }
            }
        }
    }

    fun onNavigatedToQueue() {
        _uiState.update { it.copy(navigateToQueue = false, queuedMessage = null) }
    }
}
