package com.example.ui.queue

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
class QueueViewModel @Inject constructor(
    downloadDao: DownloadDao,
    private val queueManager: DownloadQueueManager,
) : ViewModel() {

    val queueItems: StateFlow<List<DownloadEntity>> = downloadDao.observeQueue()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    fun pause(id: Long) {
        viewModelScope.launch { queueManager.pauseDownload(id) }
    }

    fun resume(id: Long) {
        viewModelScope.launch { queueManager.resumeDownload(id) }
    }

    fun cancel(id: Long) {
        viewModelScope.launch { queueManager.cancelAndDeleteDownload(id) }
    }

    fun clearErrors() {
        viewModelScope.launch { queueManager.clearErrors() }
    }
}
