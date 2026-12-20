package com.example.ui.metadata

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.util.NetworkMonitor
import com.example.data.util.StorageHelper
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.VideoFormatOption
import com.example.domain.model.VideoMetadata
import com.example.service.AnalysisStatus
import com.example.service.DownloadQueueManager
import com.example.service.MetadataAnalysisManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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
    val analysisId: String? = null,
    val isQueuedForAnalysis: Boolean = false,
    val loadState: MetadataLoadState = MetadataLoadState.Loading,
    val showQualitySheet: Boolean = false,
    val rememberChoice: Boolean = true,
    val destinationMode: DownloadDestinationMode = DownloadDestinationMode.MOVIES,
    val customTreeUri: String = "",
    val customFolderLabel: String = "",
    val pendingCheck: PendingDownloadCheck? = null,
    val queuedMessage: String? = null,
    val navigateToQueue: Boolean = false,
)

@HiltViewModel
class MetadataViewModel @Inject constructor(
    private val analysisManager: MetadataAnalysisManager,
    private val queueManager: DownloadQueueManager,
    private val preferencesRepository: UserPreferencesRepository,
    private val networkMonitor: NetworkMonitor,
    private val storageHelper: StorageHelper,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MetadataUiState())
    val uiState: StateFlow<MetadataUiState> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var boundAnalysisId: String? = null

    fun load(url: String, forceReload: Boolean = false) {
        if (url.isBlank()) return
        if (!forceReload && boundAnalysisId != null && _uiState.value.url == url) {
            return
        }

        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            _uiState.update {
                it.copy(
                    rememberChoice = prefs.rememberQualityChoice,
                    destinationMode = prefs.downloadDestinationMode,
                    customTreeUri = prefs.customDownloadTreeUri,
                    customFolderLabel = prefs.customDownloadFolderLabel,
                )
            }
        }

        val id = analysisManager.startAnalysis(url = url, forceReload = forceReload)
        boundAnalysisId = id
        _uiState.update {
            it.copy(
                url = url,
                analysisId = id,
                loadState = MetadataLoadState.Loading,
            )
        }
        observeAnalysis(id)
    }

    fun cancelActiveAnalysis() {
        val id = boundAnalysisId ?: return
        observeJob?.cancel()
        analysisManager.pauseAnalysis(id)
    }

    private fun observeAnalysis(id: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            analysisManager.observeTask(id).collect { task ->
                if (task == null) return@collect
                when (val status = task.status) {
                    is AnalysisStatus.Queued -> {
                        _uiState.update {
                            it.copy(
                                isQueuedForAnalysis = true,
                                loadState = MetadataLoadState.Loading,
                            )
                        }
                    }
                    is AnalysisStatus.Analyzing -> {
                        _uiState.update {
                            it.copy(
                                isQueuedForAnalysis = false,
                                loadState = MetadataLoadState.Loading,
                            )
                        }
                    }
                    is AnalysisStatus.Ready -> {
                        _uiState.update { current ->
                            val existing = (current.loadState as? MetadataLoadState.Success)?.metadata
                            // Preserve user's playlist checkbox selections if already loaded
                            val meta = if (existing != null && existing.url == status.metadata.url && existing.isPlaylist) {
                                existing
                            } else {
                                status.metadata
                            }
                            current.copy(
                                isQueuedForAnalysis = false,
                                loadState = MetadataLoadState.Success(meta),
                            )
                        }
                    }
                    is AnalysisStatus.Paused -> {
                        _uiState.update {
                            it.copy(
                                isQueuedForAnalysis = false,
                                loadState = MetadataLoadState.Error(status.reason),
                            )
                        }
                    }
                    is AnalysisStatus.Error -> {
                        _uiState.update {
                            it.copy(
                                isQueuedForAnalysis = false,
                                loadState = MetadataLoadState.Error(status.message),
                            )
                        }
                    }
                }
            }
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

    fun onDestinationModeSelected(mode: DownloadDestinationMode) {
        _uiState.update { it.copy(destinationMode = mode) }
    }

    fun onCustomFolderSelected(treeUri: String, label: String) {
        _uiState.update {
            it.copy(
                destinationMode = DownloadDestinationMode.CUSTOM_FOLDER,
                customTreeUri = treeUri,
                customFolderLabel = label,
            )
        }
        viewModelScope.launch {
            preferencesRepository.setDownloadDestination(
                mode = DownloadDestinationMode.CUSTOM_FOLDER,
                customTreeUri = treeUri,
                customFolderLabel = label,
            )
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
        val state = _uiState.value
        val meta = (state.loadState as? MetadataLoadState.Success)?.metadata ?: return

        viewModelScope.launch {
            if (meta.isPlaylist) {
                val selected = meta.playlistEntries.filter { it.isSelected }
                if (selected.isEmpty()) return@launch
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
                        destinationModeOverride = state.destinationMode,
                        customTreeUriOverride = state.customTreeUri,
                        customFolderLabelOverride = state.customFolderLabel,
                    )
                }
                removeCurrentAnalysis()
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
                    destinationModeOverride = state.destinationMode,
                    customTreeUriOverride = state.customTreeUri,
                    customFolderLabelOverride = state.customFolderLabel,
                )
                removeCurrentAnalysis()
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

    private fun removeCurrentAnalysis() {
        val id = boundAnalysisId ?: _uiState.value.analysisId ?: return
        observeJob?.cancel()
        boundAnalysisId = null
        analysisManager.removeAnalysis(id)
    }

    fun onNavigatedToQueue() {
        _uiState.update { it.copy(navigateToQueue = false, queuedMessage = null) }
    }
}

