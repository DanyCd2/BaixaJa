package com.example.ui.whatsapp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.WhatsAppStatusRepository
import com.example.domain.model.WhatsAppStatusItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WhatsAppStatusUiState(
    val treeUri: String = "",
    val items: List<WhatsAppStatusItem> = emptyList(),
    val isLoading: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class WhatsAppStatusViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val statusRepository: WhatsAppStatusRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WhatsAppStatusUiState())
    val uiState: StateFlow<WhatsAppStatusUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val savedUri = preferencesRepository.preferencesFlow.first().whatsAppStatusTreeUri
            if (savedUri.isNotBlank()) {
                loadStatuses(savedUri)
            }
        }
    }

    fun onFolderPicked(uriString: String) {
        viewModelScope.launch {
            preferencesRepository.setWhatsAppStatusTreeUri(uriString)
            loadStatuses(uriString)
        }
    }

    fun reload() {
        val uri = _uiState.value.treeUri
        if (uri.isNotBlank()) loadStatuses(uri)
    }

    private fun loadStatuses(uriString: String) {
        _uiState.update { it.copy(treeUri = uriString, isLoading = true) }
        viewModelScope.launch {
            statusRepository.listStatuses(uriString).fold(
                onSuccess = { list ->
                    _uiState.update { it.copy(items = list, isLoading = false) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            message = error.localizedMessage ?: "Falha ao ler pasta Status",
                        )
                    }
                },
            )
        }
    }

    fun saveToGallery(item: WhatsAppStatusItem) {
        viewModelScope.launch {
            statusRepository.saveStatusToGallery(item).fold(
                onSuccess = {
                    _uiState.update { it.copy(message = "Status salvo na galeria!") }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(message = err.localizedMessage ?: "Erro ao salvar Status")
                    }
                },
            )
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }
}
