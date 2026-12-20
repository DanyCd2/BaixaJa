package com.example.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.engine.EngineState
import com.example.domain.model.SupportedPlatform
import com.example.domain.model.ThemeMode
import com.example.domain.util.LinkValidationFeedback
import com.example.domain.util.ValidationSeverity
import com.example.service.AnalysisTask
import com.example.ui.components.BackgroundAnalysesTray
import com.example.ui.components.ClipboardSuggestionBanner
import com.example.ui.components.DetectedLinkCard
import com.example.ui.components.accentTint
import com.example.ui.components.iconVector

@Composable
fun PasteLinkScreen(
    uiState: PasteLinkUiState,
    themeMode: ThemeMode,
    savedLinksCount: Int,
    onInputChanged: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onUseSuggestedClipboard: () -> Unit,
    onDismissClipboardSuggestion: () -> Unit,
    onRemoveLink: (String) -> Unit,
    onClearInput: () -> Unit,
    onAnalyzeSingleUrl: (String) -> Unit,
    onSaveMultipleToCollector: () -> Unit,
    onOpenSavedTab: () -> Unit,
    onToggleQuickTheme: (Boolean) -> Unit,
    onUserMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
    onApplySuggestedLinkFix: () -> Unit = {},
    backgroundAnalyses: List<AnalysisTask> = emptyList(),
    onAnalyzeAllParallel: () -> Unit = {},
    onOpenAnalysisTask: (AnalysisTask) -> Unit = { onAnalyzeSingleUrl(it.url) },
    onDismissAnalysisTask: (String) -> Unit = {},
    onOpenAllAnalyses: () -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    LaunchedEffect(uiState.userMessage) {
        val message = uiState.userMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onUserMessageShown()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.14f else 0.08f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    ),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Spacer(modifier = Modifier.height(10.dp))
                HeaderRow(
                    engineState = uiState.engineState,
                    isDark = isDark,
                    analysesCount = backgroundAnalyses.size,
                    onOpenAllAnalyses = onOpenAllAnalyses,
                    onToggleTheme = { onToggleQuickTheme(isDark) },
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.paste_link_hero_title),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.paste_link_hero_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (savedLinksCount > 0) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenSavedTab)
                            .testTag("home_saved_shortcut"),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BookmarkAdded,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.saved_shortcut_title, savedLinksCount),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    text = stringResource(R.string.saved_shortcut_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }

            item {
                AnimatedVisibility(
                    visible = uiState.clipboardSuggestedUrl != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    uiState.clipboardSuggestedUrl?.let { suggested ->
                        ClipboardSuggestionBanner(
                            url = suggested,
                            onUseLink = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUseSuggestedClipboard()
                            },
                            onDismiss = onDismissClipboardSuggestion,
                        )
                    }
                }
            }

            if (backgroundAnalyses.isNotEmpty()) {
                item {
                    BackgroundAnalysesTray(
                        analyses = backgroundAnalyses,
                        onOpenTask = onOpenAnalysisTask,
                        onDismissTask = onDismissAnalysisTask,
                        onOpenAllAnalyses = onOpenAllAnalyses,
                    )
                }
            }

            item {
                val latestLinks = androidx.compose.runtime.rememberUpdatedState(uiState.detectedLinks)
                LinkInputComposerCard(
                    inputText = uiState.inputText,
                    detectedCount = uiState.detectedLinks.size,
                    validationFeedback = uiState.validationFeedback,
                    onInputChanged = onInputChanged,
                    onApplyFixClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onApplySuggestedLinkFix()
                    },
                    onPasteClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPasteFromClipboard()
                    },
                    onClearClick = onClearInput,
                    onAnalyzeAllParallel = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onAnalyzeAllParallel()
                    },
                    onPrimaryAction = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val links = latestLinks.value
                        if (links.size == 1) {
                            onAnalyzeSingleUrl(links.first().normalizedUrl)
                        } else if (links.size > 1) {
                            onSaveMultipleToCollector()
                        }
                    },
                )
            }

            if (uiState.detectedLinks.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(
                            R.string.detected_links_header,
                            uiState.detectedLinks.size,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                items(
                    items = uiState.detectedLinks,
                    key = { it.normalizedUrl },
                ) { link ->
                    DetectedLinkCard(
                        link = link,
                        onRemove = { onRemoveLink(link.normalizedUrl) },
                        modifier = Modifier.clickable { onAnalyzeSingleUrl(link.normalizedUrl) },
                    )
                }
            }

            item {
                SupportedSitesStrip()
            }

            item {
                DrmAndTelegramNoticeCard()
                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
        )
    }
}

@Composable
private fun HeaderRow(
    engineState: EngineState,
    isDark: Boolean,
    analysesCount: Int,
    onOpenAllAnalyses: () -> Unit,
    onToggleTheme: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.secondary,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                EngineStatusChip(engineState = engineState)
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onOpenAllAnalyses,
                modifier = Modifier.testTag("analyses_shortcut_button"),
            ) {
                BadgedBox(
                    badge = {
                        if (analysesCount > 0) {
                            Badge { Text(if (analysesCount > 99) "99+" else "$analysesCount") }
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VideoLibrary,
                        contentDescription = stringResource(R.string.analyses_screen_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier.testTag("theme_toggle_button"),
            ) {
                Icon(
                    imageVector = if (isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                    contentDescription = stringResource(R.string.theme_toggle_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EngineStatusChip(engineState: EngineState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.testTag("engine_status_indicator"),
    ) {
        when (engineState) {
            is EngineState.Ready -> {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(R.string.engine_status_ready, engineState.version),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is EngineState.Error -> {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(R.string.engine_status_error),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            else -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.8.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.engine_status_initializing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LinkInputComposerCard(
    inputText: String,
    detectedCount: Int,
    validationFeedback: LinkValidationFeedback,
    onInputChanged: (String) -> Unit,
    onApplyFixClick: () -> Unit,
    onPasteClick: () -> Unit,
    onClearClick: () -> Unit,
    onAnalyzeAllParallel: () -> Unit,
    onPrimaryAction: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 104.dp, max = 180.dp)
                    .testTag("link_input_field"),
                label = { Text(stringResource(R.string.paste_input_label)) },
                placeholder = { Text(stringResource(R.string.paste_input_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingIcon = {
                    if (inputText.isNotEmpty()) {
                        IconButton(
                            onClick = onClearClick,
                            modifier = Modifier.testTag("clear_links_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.btn_clear_links),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                maxLines = 6,
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )

            AnimatedVisibility(
                visible = validationFeedback.severity != ValidationSeverity.EMPTY &&
                    validationFeedback.message.isNotBlank(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                LinkValidationBanner(
                    feedback = validationFeedback,
                    onApplyFix = onApplyFixClick,
                )
            }

            FilledTonalButton(
                onClick = onPasteClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("paste_clipboard_button"),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentPaste,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.btn_paste_clipboard),
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            if (detectedCount > 1) {
                Button(
                    onClick = onAnalyzeAllParallel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("analyze_all_parallel_button"),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.btn_analyze_all_parallel, detectedCount),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                FilledTonalButton(
                    onClick = onPrimaryAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("analyze_video_button"),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BookmarkAdded,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.btn_analyze_multiple, detectedCount),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                Button(
                    onClick = onPrimaryAction,
                    enabled = detectedCount > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("analyze_video_button"),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.btn_analyze_single),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun SupportedSitesStrip() {
    val platforms = remember {
        listOf(
            SupportedPlatform.INSTAGRAM,
            SupportedPlatform.TIKTOK,
            SupportedPlatform.FACEBOOK,
            SupportedPlatform.X,
            SupportedPlatform.REDDIT,
            SupportedPlatform.VIMEO,
            SupportedPlatform.TELEGRAM,
            SupportedPlatform.YOUTUBE,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.supported_sites_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            platforms.forEach { platform ->
                val accent = platform.accentTint()
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = platform.iconVector(),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = platform.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrmAndTelegramNoticeCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(R.string.notice_drm_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.notice_drm_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LinkValidationBanner(
    feedback: LinkValidationFeedback,
    onApplyFix: () -> Unit,
) {
    val containerColor = when (feedback.severity) {
        ValidationSeverity.VALID -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
        ValidationSeverity.WARNING -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
        ValidationSeverity.MISSING_SCHEME -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        ValidationSeverity.INVALID -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
        ValidationSeverity.EMPTY -> MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = when (feedback.severity) {
        ValidationSeverity.VALID -> MaterialTheme.colorScheme.onSecondaryContainer
        ValidationSeverity.WARNING -> MaterialTheme.colorScheme.onTertiaryContainer
        ValidationSeverity.MISSING_SCHEME -> MaterialTheme.colorScheme.onPrimaryContainer
        ValidationSeverity.INVALID -> MaterialTheme.colorScheme.onErrorContainer
        ValidationSeverity.EMPTY -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (feedback.severity) {
        ValidationSeverity.VALID -> Icons.Rounded.CheckCircle
        ValidationSeverity.WARNING -> Icons.Rounded.WarningAmber
        ValidationSeverity.MISSING_SCHEME -> Icons.Outlined.Link
        ValidationSeverity.INVALID -> Icons.Rounded.ErrorOutline
        ValidationSeverity.EMPTY -> Icons.Outlined.Info
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_validation_banner"),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = feedback.message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            if (feedback.suggestedFixUrl != null) {
                TextButton(
                    onClick = onApplyFix,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("fix_link_scheme_button"),
                ) {
                    Text(
                        text = stringResource(R.string.floating_collector_fix_scheme),
                        color = contentColor,
                    )
                }
            }
        }
    }
}
