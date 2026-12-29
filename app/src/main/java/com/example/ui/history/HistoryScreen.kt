package com.example.ui.history

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.example.domain.util.Formatters

@Composable
fun HistoryScreen(
    items: List<DownloadEntity>,
    onPlayInternal: (String, String) -> Unit,
    onRedownload: (Long) -> Unit,
    onDelete: (Long, Boolean) -> Unit,
    onDeleteAll: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    var confirmDeleteFileItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var confirmDeleteAllFiles by remember { mutableStateOf(false) }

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
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.history_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (items.isNotEmpty()) {
                        TextButton(
                            onClick = { showDeleteAllDialog = true },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("history_delete_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = stringResource(R.string.history_delete_all),
                                color = MaterialTheme.colorScheme.error,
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
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp),
                        )
                        Text(
                            text = stringResource(R.string.history_empty_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = stringResource(R.string.history_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(items = items, key = { it.id }) { item ->
                    HistoryItemCard(
                        item = item,
                        onPlay = {
                            item.outputMediaUri?.let { uri -> onPlayInternal(uri, item.title) }
                        },
                        onOpenExternal = {
                            item.outputMediaUri?.let { uriStr ->
                                runCatching {
                                    val mime = if (item.isAudioOnly) "audio/*" else "video/*"
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(uriStr), mime)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(intent)
                                }
                            }
                        },
                        onShare = {
                            item.outputMediaUri?.let { uriStr ->
                                runCatching {
                                    val mime = if (item.isAudioOnly) "audio/*" else "video/*"
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = mime
                                        putExtra(Intent.EXTRA_STREAM, Uri.parse(uriStr))
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(intent, item.title))
                                }
                            }
                        },
                        onRedownload = { onRedownload(item.id) },
                        onDelete = { pendingDelete = item },
                    )
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Apagar do histórico") },
            text = { Text("Deseja remover só da lista ou apagar também o arquivo do aparelho?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteFileItem = target
                        pendingDelete = null
                    },
                    modifier = Modifier.testTag("history_delete_item_with_file"),
                ) {
                    Text("Apagar arquivo", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onDelete(target.id, false)
                        pendingDelete = null
                    },
                    modifier = Modifier.testTag("history_delete_item_only_list"),
                ) {
                    Text("Só do histórico")
                }
            },
        )
    }

    confirmDeleteFileItem?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteFileItem = null },
            title = { Text("Confirmar exclusão do arquivo") },
            text = {
                Text("Isto vai apagar definitivamente \"${target.title}\" do teu aparelho. Não dá para desfazer.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(target.id, true)
                        confirmDeleteFileItem = null
                    },
                    modifier = Modifier.testTag("history_confirm_delete_item_file"),
                ) {
                    Text("Confirmar e apagar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteFileItem = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text(stringResource(R.string.history_delete_all_title)) },
            text = { Text(stringResource(R.string.history_delete_all_body, items.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllDialog = false
                        confirmDeleteAllFiles = true
                    },
                    modifier = Modifier.testTag("history_delete_all_with_files"),
                ) {
                    Text(
                        stringResource(R.string.history_delete_all_with_files),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { showDeleteAllDialog = false },
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    TextButton(
                        onClick = {
                            onDeleteAll(false)
                            showDeleteAllDialog = false
                        },
                        modifier = Modifier.testTag("history_delete_all_only_list"),
                    ) {
                        Text(stringResource(R.string.history_delete_all_only_list))
                    }
                }
            },
        )
    }

    if (confirmDeleteAllFiles) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAllFiles = false },
            title = { Text("Confirmar exclusão dos arquivos") },
            text = {
                Text("Isto vai apagar definitivamente os arquivos de ${items.size} itens do teu aparelho. Não dá para desfazer.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAll(true)
                        confirmDeleteAllFiles = false
                    },
                    modifier = Modifier.testTag("history_confirm_delete_all_files"),
                ) {
                    Text("Apagar arquivos", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAllFiles = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

@Composable
private fun HistoryItemCard(
    item: DownloadEntity,
    onPlay: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onRedownload: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 80.dp, height = 54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (item.thumbnailUrl.isNotBlank()) {
                        val context = LocalContext.current
                        val density = LocalDensity.current
                        val thumbRequest = remember(item.thumbnailUrl, density) {
                            val w = with(density) { 80.dp.roundToPx() }
                            val h = with(density) { 54.dp.roundToPx() }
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
                            imageVector = if (item.isAudioOnly) {
                                Icons.Outlined.AudioFile
                            } else {
                                Icons.Outlined.PlayCircle
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        if (item.formatLabel.isNotBlank()) append(item.formatLabel)
                        if (item.downloadedBytes > 0L) {
                            if (isNotEmpty()) append(" • ")
                            append(Formatters.formatBytes(item.downloadedBytes))
                        }
                        if (item.sourceSite.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(item.sourceSite)
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = onPlay) {
                    Icon(Icons.Outlined.PlayCircle, contentDescription = stringResource(R.string.history_play))
                }
                IconButton(onClick = onShare) {
                    Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.btn_share))
                }
                IconButton(onClick = onOpenExternal) {
                    Icon(
                        Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = stringResource(R.string.history_open_external),
                    )
                }
                IconButton(onClick = onRedownload) {
                    Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.history_redownload))
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.btn_delete),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
