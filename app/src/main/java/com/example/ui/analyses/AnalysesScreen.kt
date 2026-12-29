package com.example.ui.analyses

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.util.Formatters
import com.example.domain.util.UrlExtractor
import com.example.service.AnalysisStatus
import com.example.service.AnalysisTask

enum class AnalysesFilter {
    ALL,
    ACTIVE,
    READY,
    STOPPED_OR_ERROR,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysesScreen(
    analyses: List<AnalysisTask>,
    onBack: () -> Unit,
    onOpenTask: (AnalysisTask) -> Unit,
    onAnalyzeUrl: (String) -> Unit,
    onPauseTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onResumeAllStopped: () -> Unit,
    onRemoveTask: (String) -> Unit,
    onClearErrors: () -> Unit,
) {
    var selectedFilter by remember { mutableStateOf(AnalysesFilter.ALL) }
    var showAddDialog by remember { mutableStateOf(false) }
    var newUrlInput by remember { mutableStateOf("") }
    var pendingRemoveTask by remember { mutableStateOf<AnalysisTask?>(null) }

    val activeCount = analyses.count { it.isActive }
    val readyCount = analyses.count { it.status is AnalysisStatus.Ready }
    val stoppedCount = analyses.count { it.isStoppedOrError }
    val errorCount = analyses.count { it.status is AnalysisStatus.Error }

    val filtered = remember(analyses, selectedFilter) {
        when (selectedFilter) {
            AnalysesFilter.ALL -> analyses
            AnalysesFilter.ACTIVE -> analyses.filter { it.isActive }
            AnalysesFilter.READY -> analyses.filter { it.status is AnalysisStatus.Ready }
            AnalysesFilter.STOPPED_OR_ERROR -> analyses.filter { it.isStoppedOrError }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.analyses_screen_title))
                        if (analyses.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.analyses_screen_subtitle,
                                    analyses.size,
                                    readyCount,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("analyses_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.btn_back),
                        )
                    }
                },
                actions = {
                    if (errorCount > 0) {
                        TextButton(
                            onClick = onClearErrors,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.analyses_clear_errors))
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.testTag("analyses_add_fab"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.analyses_add_link),
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedFilter == AnalysesFilter.ALL,
                            onClick = { selectedFilter = AnalysesFilter.ALL },
                            label = { Text(stringResource(R.string.analyses_filter_all, analyses.size)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_all"),
                        )
                        FilterChip(
                            selected = selectedFilter == AnalysesFilter.ACTIVE,
                            onClick = { selectedFilter = AnalysesFilter.ACTIVE },
                            label = { Text(stringResource(R.string.analyses_filter_active, activeCount)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_active"),
                        )
                        FilterChip(
                            selected = selectedFilter == AnalysesFilter.READY,
                            onClick = { selectedFilter = AnalysesFilter.READY },
                            label = { Text(stringResource(R.string.analyses_filter_ready, readyCount)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_ready"),
                        )
                        FilterChip(
                            selected = selectedFilter == AnalysesFilter.STOPPED_OR_ERROR,
                            onClick = { selectedFilter = AnalysesFilter.STOPPED_OR_ERROR },
                            label = { Text(stringResource(R.string.analyses_filter_stopped, stoppedCount)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("filter_stopped"),
                        )
                    }
                }

                if (stoppedCount > 0) {
                    item {
                        FilledTonalButton(
                            onClick = onResumeAllStopped,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("analyses_resume_all_button"),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.analyses_resume_all, stoppedCount))
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 64.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VideoLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                modifier = Modifier.size(56.dp),
                            )
                            Text(
                                text = stringResource(R.string.analyses_empty_title),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = stringResource(R.string.analyses_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(items = filtered, key = { it.id }) { task ->
                        UnifiedAnalysisCard(
                            task = task,
                            onOpen = { onOpenTask(task) },
                            onPause = { onPauseTask(task.id) },
                            onRetry = { onRetryTask(task.id) },
                            onRemove = {
                                if (task.status is AnalysisStatus.Ready) {
                                    pendingRemoveTask = task
                                } else {
                                    onRemoveTask(task.id)
                                }
                            },
                        )
                    }
                    item { Spacer(modifier = Modifier.height(84.dp)) }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(stringResource(R.string.analyses_add_link)) },
            text = {
                OutlinedTextField(
                    value = newUrlInput,
                    onValueChange = { newUrlInput = it },
                    placeholder = { Text(stringResource(R.string.paste_input_placeholder)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analyses_add_url_field"),
                    maxLines = 4,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val links = UrlExtractor.extractFromText(newUrlInput).links
                        links.forEach { onAnalyzeUrl(it.normalizedUrl) }
                        if (links.isEmpty() && newUrlInput.isNotBlank()) {
                            onAnalyzeUrl(newUrlInput.trim())
                        }
                        newUrlInput = ""
                        showAddDialog = false
                    },
                    enabled = newUrlInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.btn_analyze_single))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    pendingRemoveTask?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemoveTask = null },
            title = { Text("Remover análise concluída?") },
            text = {
                Text("A análise de \"${target.displayTitle}\" já está pronta. Queres mesmo remover?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveTask(target.id)
                        pendingRemoveTask = null
                    },
                    modifier = Modifier.testTag("analyses_confirm_remove_button"),
                ) {
                    Text("Remover", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveTask = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

@Composable
private fun UnifiedAnalysisCard(
    task: AnalysisTask,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    val thumbUrl = task.displayThumb
    val statusText = when (val s = task.status) {
        is AnalysisStatus.Queued -> stringResource(R.string.analysis_status_queued)
        is AnalysisStatus.Analyzing -> stringResource(R.string.analysis_status_analyzing)
        is AnalysisStatus.Ready -> buildString {
            append(stringResource(R.string.analysis_status_ready_short))
            val site = s.metadata.sourceSite
            if (site.isNotBlank()) append(" • $site")
            if (s.metadata.durationSeconds > 0L) {
                append(" • ${Formatters.formatDuration(s.metadata.durationSeconds)}")
            }
            val fmts = s.metadata.formatOptions.count { !it.isSpecialPreset }
            if (fmts > 0) append(" • $fmts qualidades")
        }
        is AnalysisStatus.Paused -> s.reason
        is AnalysisStatus.Error -> s.message
    }
    val statusColor = when (task.status) {
        is AnalysisStatus.Ready -> MaterialTheme.colorScheme.secondary
        is AnalysisStatus.Paused -> MaterialTheme.colorScheme.tertiary
        is AnalysisStatus.Error -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("unified_analysis_card_${task.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 72.dp, height = 50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumbUrl.isNotBlank()) {
                        AsyncImage(
                            model = thumbUrl,
                            contentDescription = task.displayTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        when (task.status) {
                            is AnalysisStatus.Queued -> Icon(
                                Icons.Rounded.HourglassTop,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            is AnalysisStatus.Analyzing -> CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            is AnalysisStatus.Ready -> Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                            is AnalysisStatus.Paused -> Icon(
                                Icons.Rounded.PauseCircleOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                            is AnalysisStatus.Error -> Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = task.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (task.status) {
                    is AnalysisStatus.Queued, is AnalysisStatus.Analyzing -> {
                        TextButton(
                            onClick = onPause,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(stringResource(R.string.queue_pause))
                        }
                    }
                    is AnalysisStatus.Paused -> {
                        FilledTonalButton(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(stringResource(R.string.queue_resume))
                        }
                    }
                    is AnalysisStatus.Error -> {
                        FilledTonalButton(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(stringResource(R.string.btn_retry))
                        }
                    }
                    is AnalysisStatus.Ready -> {
                        FilledTonalButton(
                            onClick = onOpen,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.btn_download))
                        }
                    }
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("unified_analysis_remove_${task.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.remove_link_desc),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
