package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.service.AnalysisStatus
import com.example.service.AnalysisTask

@Composable
fun BackgroundAnalysesTray(
    analyses: List<AnalysisTask>,
    onOpenTask: (AnalysisTask) -> Unit,
    onDismissTask: (String) -> Unit,
    onOpenAllAnalyses: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (analyses.isEmpty()) return

    val activeCount = analyses.count { it.isActive }
    val readyCount = analyses.count { it.status is AnalysisStatus.Ready }
    val stoppedCount = analyses.count { it.isStoppedOrError }
    val previewItems = analyses.take(3)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("background_analyses_tray"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.analysis_tray_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val summary = buildList {
                        if (activeCount > 0) {
                            add(stringResource(R.string.analysis_tray_summary_active, activeCount))
                        }
                        if (readyCount > 0) {
                            add(stringResource(R.string.analysis_tray_summary_ready, readyCount))
                        }
                        if (stoppedCount > 0) {
                            add(stringResource(R.string.analysis_tray_summary_stopped, stoppedCount))
                        }
                    }.joinToString(" • ")
                    if (summary.isNotBlank()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onOpenAllAnalyses,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("analysis_tray_view_all_button"),
                ) {
                    Text(stringResource(R.string.analysis_tray_view_all, analyses.size))
                }
            }

            previewItems.forEach { task ->
                AnalysisTaskRow(
                    task = task,
                    onClick = { onOpenTask(task) },
                    onDismiss = { onDismissTask(task.id) },
                )
            }
        }
    }
}

@Composable
private fun AnalysisTaskRow(
    task: AnalysisTask,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val thumbUrl = task.displayThumb
    val statusText = when (val s = task.status) {
        is AnalysisStatus.Queued -> stringResource(R.string.analysis_status_queued)
        is AnalysisStatus.Analyzing -> stringResource(R.string.analysis_status_analyzing)
        is AnalysisStatus.Ready -> stringResource(R.string.analysis_status_ready)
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
            .clickable(onClick = onClick)
            .testTag("analysis_task_row_${task.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 36.dp)
                    .clip(RoundedCornerShape(8.dp))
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
                            imageVector = Icons.Rounded.HourglassTop,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        is AnalysisStatus.Analyzing -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        is AnalysisStatus.Ready -> Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        is AnalysisStatus.Paused -> Icon(
                            imageVector = Icons.Rounded.PauseCircleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(18.dp),
                        )
                        is AnalysisStatus.Error -> Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = task.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("analysis_dismiss_${task.id}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.remove_link_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
