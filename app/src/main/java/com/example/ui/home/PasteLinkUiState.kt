package com.example.ui.home

import com.example.data.engine.EngineState
import com.example.domain.model.VideoLink
import com.example.domain.util.LinkValidationFeedback

data class PasteLinkUiState(
    val inputText: String = "",
    val detectedLinks: List<VideoLink> = emptyList(),
    val ignoredLinesCount: Int = 0,
    val validationFeedback: LinkValidationFeedback = LinkValidationFeedback.empty(),
    val clipboardSuggestedUrl: String? = null,
    val engineState: EngineState = EngineState.Idle,
    val isUpdatingEngine: Boolean = false,
    val showReadyDialog: Boolean = false,
    val userMessage: String? = null,
)
