package com.example.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.engine.EngineState
import com.example.data.engine.YoutubeDlEngine
import com.example.data.local.dao.DownloadDao
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.SavedLinksRepository
import com.example.data.util.ClipboardHelper
import com.example.domain.model.ThemeMode
import com.example.domain.util.LinkValidationFeedback
import com.example.domain.util.LinkValidator
import com.example.domain.util.UrlExtractor
import com.example.service.AnalysisTask
import com.example.service.MetadataAnalysisManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PasteLinkViewModel @Inject constructor(
    private val clipboardHelper: ClipboardHelper,
    private val preferencesRepository: UserPreferencesRepository,
    private val youtubeDlEngine: YoutubeDlEngine,
    private val savedLinksRepository: SavedLinksRepository,
    private val analysisManager: MetadataAnalysisManager,
    downloadDao: DownloadDao,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PasteLinkUiState())
    val uiState: StateFlow<PasteLinkUiState> = _uiState.asStateFlow()

    val backgroundAnalyses: StateFlow<List<AnalysisTask>> = analysisManager.analyses

    val themeMode: StateFlow<ThemeMode> = preferencesRepository.preferencesFlow
        .map { it.themeMode }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ThemeMode.SYSTEM,
        )

    val savedLinksCount: StateFlow<Int> = savedLinksRepository.savedCountFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0,
        )

    val activeQueueCount: StateFlow<Int> = downloadDao.observeActiveCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0,
        )

    init {
        viewModelScope.launch {
            youtubeDlEngine.engineState.collect { engine ->
                _uiState.update { it.copy(engineState = engine) }
            }
        }
        viewModelScope.launch {
            youtubeDlEngine.isUpdating.collect { updating ->
                _uiState.update { it.copy(isUpdatingEngine = updating) }
            }
        }
    }

    fun onInputChanged(newText: String) {
        val parsed = UrlExtractor.extractFromText(newText)
        val feedback = LinkValidator.validate(newText)
        _uiState.update { state ->
            state.copy(
                inputText = newText,
                detectedLinks = parsed.links,
                ignoredLinesCount = parsed.ignoredLinesCount,
                validationFeedback = feedback,
            )
        }
    }

    fun onApplySuggestedLinkFix() {
        val fixUrl = _uiState.value.validationFeedback.suggestedFixUrl ?: return
        onInputChanged(fixUrl)
    }

    fun onClipboardCheckRequested() {
        viewModelScope.launch {
            val clipboardUrl = clipboardHelper.readFirstValidUrl() ?: return@launch
            val dismissedUrl = preferencesRepository.preferencesFlow.first().lastClipboardDismissedUrl
            val alreadyInList = _uiState.value.detectedLinks.any {
                it.normalizedUrl == clipboardUrl
            }
            if (clipboardUrl != dismissedUrl && !alreadyInList) {
                _uiState.update { it.copy(clipboardSuggestedUrl = clipboardUrl) }
            }
        }
    }

    fun onPasteFromClipboardClicked() {
        val raw = clipboardHelper.readText()
        val parsed = UrlExtractor.extractFromText(raw.orEmpty())
        if (parsed.links.isEmpty()) {
            _uiState.update {
                it.copy(userMessage = "Nenhum link válido encontrado na área de transferência")
            }
            return
        }
        appendLinks(parsed.links.map { it.normalizedUrl })
        _uiState.update { it.copy(clipboardSuggestedUrl = null) }
    }

    fun onUseSuggestedClipboardLink() {
        val url = _uiState.value.clipboardSuggestedUrl ?: return
        appendLinks(listOf(url))
        _uiState.update { it.copy(clipboardSuggestedUrl = null) }
    }

    fun onDismissClipboardSuggestion() {
        val url = _uiState.value.clipboardSuggestedUrl
        _uiState.update { it.copy(clipboardSuggestedUrl = null) }
        if (!url.isNullOrBlank()) {
            viewModelScope.launch {
                preferencesRepository.setLastClipboardDismissedUrl(url)
            }
        }
    }

    fun onSharedTextReceived(sharedText: String) {
        val parsed = UrlExtractor.extractFromText(sharedText)
        if (parsed.links.isEmpty()) return
        appendLinks(parsed.links.map { it.normalizedUrl })
        _uiState.update { it.copy(userMessage = "Link recebido pelo menu Partilhar") }
    }

    fun onRemoveLink(normalizedUrl: String) {
        val remaining = _uiState.value.detectedLinks
            .filterNot { it.normalizedUrl == normalizedUrl }
            .map { it.normalizedUrl }
        onInputChanged(remaining.joinToString("\n"))
    }

    fun onClearInput() {
        _uiState.update {
            it.copy(
                inputText = "",
                detectedLinks = emptyList(),
                ignoredLinesCount = 0,
                validationFeedback = LinkValidationFeedback.empty(),
            )
        }
    }

    fun onSaveMultipleToCollector(onSaved: () -> Unit) {
        val urls = _uiState.value.detectedLinks.map { it.normalizedUrl }
        if (urls.isEmpty()) return
        viewModelScope.launch {
            savedLinksRepository.saveLinks(urls, fetchMetadataAsync = true)
            onClearInput()
            _uiState.update {
                it.copy(userMessage = "${urls.size} link(s) salvo(s) no Coletor")
            }
            onSaved()
        }
    }

    fun onAnalyzeAllDetected() {
        val urls = _uiState.value.detectedLinks.map { it.normalizedUrl }
        if (urls.isEmpty()) return
        analysisManager.startBatchAnalysis(urls)
        onClearInput()
        _uiState.update {
            it.copy(userMessage = "${urls.size} vídeo(s) em análise simultânea")
        }
    }

    fun onDismissBackgroundAnalysis(id: String) {
        analysisManager.dismissAnalysis(id)
    }

    fun onClearFinishedAnalyses() {
        analysisManager.clearFinished()
    }

    fun onToggleQuickTheme(currentlyDark: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setThemeMode(
                if (currentlyDark) ThemeMode.LIGHT else ThemeMode.DARK,
            )
        }
    }

    fun onUserMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    private fun appendLinks(newUrls: List<String>) {
        val existing = _uiState.value.detectedLinks.map { it.normalizedUrl }
        val merged = (existing + newUrls).distinct()
        onInputChanged(merged.joinToString("\n"))
    }
}
