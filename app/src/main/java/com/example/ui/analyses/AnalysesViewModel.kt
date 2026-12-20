package com.example.ui.analyses

import androidx.lifecycle.ViewModel
import com.example.service.AnalysisTask
import com.example.service.MetadataAnalysisManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class AnalysesViewModel @Inject constructor(
    private val analysisManager: MetadataAnalysisManager,
) : ViewModel() {

    val analyses: StateFlow<List<AnalysisTask>> = analysisManager.analyses

    fun analyzeUrl(url: String) {
        if (url.isNotBlank()) {
            analysisManager.startAnalysis(url.trim(), forceReload = false)
        }
    }

    fun retry(id: String) {
        analysisManager.retryAnalysis(id)
    }

    fun pause(id: String) {
        analysisManager.pauseAnalysis(id)
    }

    fun resumeAllStopped() {
        analysisManager.resumeAllStopped()
    }

    fun remove(id: String) {
        analysisManager.removeAnalysis(id)
    }

    fun clearErrors() {
        analysisManager.clearErrors()
    }
}
