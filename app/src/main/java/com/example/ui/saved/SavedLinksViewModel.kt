package com.example.ui.saved

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.entity.SavedLinkEntity
import com.example.data.repository.SavedLinksRepository
import com.example.service.DownloadQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SavedLinksViewModel @Inject constructor(
    private val savedLinksRepository: SavedLinksRepository,
    private val queueManager: DownloadQueueManager,
) : ViewModel() {

    val savedLinks: StateFlow<List<SavedLinkEntity>> = savedLinksRepository.savedLinksFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    fun toggleSelection(id: Long) {
        _selectedIds.update { current ->
            if (current.contains(id)) current - id else current + id
        }
    }

    fun selectAll(items: List<SavedLinkEntity>) {
        _selectedIds.value = items.map { it.id }.toSet()
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
    }

    fun refreshMetadata(item: SavedLinkEntity) {
        savedLinksRepository.refreshMetadata(item.id, item.url)
    }

    fun refreshAllMissing() {
        savedLinks.value
            .filter { it.title.isBlank() && !it.isFetchingMetadata }
            .forEach { savedLinksRepository.refreshMetadata(it.id, it.url) }
    }

    fun downloadItems(items: List<SavedLinkEntity>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            items.forEach { item ->
                queueManager.enqueueDownload(
                    url = item.url,
                    title = item.title.ifBlank { item.platform },
                    author = item.author,
                    sourceSite = item.platform,
                    thumbnailUrl = item.thumbnailUrl,
                    durationSeconds = item.durationSeconds,
                    formatSelector = "bestvideo+bestaudio/best",
                    formatLabel = "Melhor disponível",
                    container = "mp4",
                    isAudioOnly = false,
                    estimatedBytes = 0L,
                )
            }
            savedLinksRepository.deleteByIds(items.map { it.id })
            _selectedIds.value = emptySet()
            _feedback.value = "${items.size} vídeo(s) enviado(s) para a fila!"
        }
    }

    fun deleteItem(id: Long) {
        viewModelScope.launch {
            savedLinksRepository.deleteById(id)
            _selectedIds.update { it - id }
        }
    }

    fun clearFeedback() {
        _feedback.value = null
    }
}
