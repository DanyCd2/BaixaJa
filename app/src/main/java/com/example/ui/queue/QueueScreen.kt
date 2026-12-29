package com.example.ui.queue

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.DownloadEntity
import com.example.domain.model.DownloadStatus
import com.example.domain.util.Formatters

@Composable
fun QueueScreen(
    items: List<DownloadEntity>,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onClearErrors: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasErrors = items.any { it.status == DownloadStatus.ERROR.name }
    var pendingCancelItem by remember { mutableStateOf<DownloadEntity?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.queue_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (hasErrors) {
                        TextButton(
                            onClick = onClearErrors,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = "Limpar erros",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 64.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp),
                        )
                        Text(
                            text = stringResource(R.string.queue_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.queue_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(items = items, key = { it.id }) { item ->
                    QueueItemCard(
                        item = item,
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onCancel = {
                            val hasStarted = item.status == DownloadStatus.DOWNLOADING.name ||
                                item.status == DownloadStatus.PAUSED.name ||
                                item.progressPercent > 0f ||
                                item.downloadedBytes > 0L
                            if (hasStarted) {
                                pendingCancelItem = item
                            } else {
                                onCancel(item.id)
                            }
                        },
                    )
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    pendingCancelItem?.let { target ->
        val progressText = if (target.progressPercent > 0f) {
            " (${target.progressPercent.toInt()}% baixado)"
        } else {
            ""
        }
        AlertDialog(
            onDismissRequest = { pendingCancelItem = null },
            title = { Text("Apagar download em andamento?") },
            text = {
                Text("Isto vai cancelar \"${target.title}\"$progressText e apagar o arquivo parcial.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onCancel(target.id)
                        pendingCancelItem = null
                    },
                    modifier = Modifier.testTag("queue_confirm_cancel_button"),
                ) {
                    Text("Apagar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCancelItem = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

@Composable
private fun QueueItemCard(
    item: DownloadEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val statusEnum = runCatching { DownloadStatus.valueOf(item.status) }
        .getOrDefault(DownloadStatus.QUEUED)

    val statusText = when (statusEnum) {
        DownloadStatus.QUEUED -> if (item.wifiOnly) {
            stringResource(R.string.queue_status_wifi_waiting)
        } else {
            stringResource(R.string.queue_status_queued)
        }
        DownloadStatus.DOWNLOADING -> stringResource(R.string.queue_status_downloading)
        DownloadStatus.PAUSED -> stringResource(R.string.queue_status_paused)
        DownloadStatus.ERROR -> stringResource(R.string.queue_status_error)
        DownloadStatus.COMPLETED -> "Concluído"
    }

    val statusColor = when (statusEnum) {
        DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        DownloadStatus.PAUSED -> MaterialTheme.colorScheme.tertiary
        DownloadStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queue_item_${item.id}"),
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
                    if (item.thumbnailUrl.isNotBlank()) {
                        val context = LocalContext.current
                        val density = LocalDensity.current
                        val thumbRequest = remember(item.thumbnailUrl, density) {
                            val w = with(density) { 72.dp.roundToPx() }
                            val h = with(density) { 50.dp.roundToPx() }
                            ImageRequest.Builder(context)
                                .data(item.thumbnailUrl)
                                .size(w, h)
                                .crossfade(false)
                                .build()
                        }
                        AsyncImage(
                            model = thumbRequest,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                        )
                        if (item.formatLabel.isNotBlank()) {
                            Text(
                                text = "• ${item.formatLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (item.wifiOnly) {
                            Icon(
                                imageVector = Icons.Outlined.Wifi,
                                contentDescription = "Só Wi-Fi",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }

            if (statusEnum == DownloadStatus.DOWNLOADING || item.progressPercent > 0f) {
                LinearProgressIndicator(
                    progress = { (item.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val stats = buildString {
                    if (item.progressPercent > 0f) append("${item.progressPercent.toInt()}%")
                    if (item.speedText.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(item.speedText)
                    }
                    val eta = Formatters.formatEta(item.etaSeconds)
                    if (eta.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(eta)
                    }
                    if (item.errorMessage != null && isEmpty()) append(item.errorMessage)
                }
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusEnum == DownloadStatus.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = if (statusEnum == DownloadStatus.ERROR) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (statusEnum == DownloadStatus.DOWNLOADING || statusEnum == DownloadStatus.QUEUED) {
                        IconButton(onClick = onPause) {
                            Icon(
                                imageVector = Icons.Outlined.Pause,
                                contentDescription = stringResource(R.string.queue_pause),
                            )
                        }
                    } else if (statusEnum == DownloadStatus.PAUSED) {
                        IconButton(onClick = onResume) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = stringResource(R.string.queue_resume),
                            )
                        }
                    } else if (statusEnum == DownloadStatus.ERROR) {
                        IconButton(onClick = onResume) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.btn_retry),
                            )
                        }
                    }
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.btn_cancel),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
