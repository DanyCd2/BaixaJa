package com.example.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.dao.DownloadDao
import com.example.data.local.entity.DownloadEntity
import com.example.service.DownloadQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(
    downloadDao: DownloadDao,
    private val queueManager: DownloadQueueManager,
) : ViewModel() {

    val historyItems: StateFlow<List<DownloadEntity>> = downloadDao.observeHistory()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun redownload(id: Long) {
        viewModelScope.launch { queueManager.redownloadFromHistory(id) }
    }

    fun delete(id: Long, deleteFromGallery: Boolean) {
        viewModelScope.launch { queueManager.deleteHistoryItem(id, deleteFromGallery) }
    }

    fun deleteAll(deleteFromGallery: Boolean) {
        viewModelScope.launch { queueManager.clearAllHistory(deleteFromGallery) }
    }
}
