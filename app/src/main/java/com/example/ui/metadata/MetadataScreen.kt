package com.example.ui.metadata

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Minimize
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.VideoMetadata
import com.example.domain.util.Formatters

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MetadataScreen(
    url: String,
    uiState: MetadataUiState,
    onLoad: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    onCancelAnalysis: () -> Unit = onBack,
    onOpenQualitySheet: () -> Unit,
    onDismissQualitySheet: () -> Unit,
    onRememberChoiceChanged: (Boolean) -> Unit,
    onDestinationModeSelected: (DownloadDestinationMode) -> Unit = {},
    onCustomFolderSelected: (String, String) -> Unit = { _, _ -> },
    onFormatChosen: (com.example.domain.model.VideoFormatOption) -> Unit,
    onTogglePlaylistEntry: (String) -> Unit,
    onSelectAllPlaylist: (Boolean) -> Unit,
    onDismissPendingCheck: () -> Unit,
    onConfirmDownload: (com.example.domain.model.VideoFormatOption, Boolean) -> Unit,
    onNavigateToQueue: () -> Unit,
) {
    val context = LocalContext.current
    var expandDescription by remember { mutableStateOf(false) }

    LaunchedEffect(url) {
        onLoad(url, false)
    }

    LaunchedEffect(uiState.navigateToQueue) {
        if (uiState.navigateToQueue) onNavigateToQueue()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.metadata_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("metadata_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.btn_back),
                        )
                    }
                },
                actions = {
                    if (uiState.loadState is MetadataLoadState.Loading) {
                        TextButton(
                            onClick = onBack,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("metadata_minimize_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Minimize,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(stringResource(R.string.analysis_btn_minimize))
                        }
                    } else if (uiState.loadState is MetadataLoadState.Success) {
                        IconButton(
                            onClick = { onLoad(url, true) },
                            modifier = Modifier.testTag("metadata_refresh_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.metadata_refresh_qualities),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val state = uiState.loadState) {
                is MetadataLoadState.Loading -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(max = 420.dp)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = if (uiState.isQueuedForAnalysis) {
                                stringResource(R.string.analysis_status_queued)
                            } else {
                                stringResource(R.string.metadata_loading)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FilledTonalButton(
                            onClick = onBack,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("metadata_minimize_cta"),
                        ) {
                            Icon(Icons.Rounded.Minimize, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.analysis_btn_minimize_hint))
                        }
                        TextButton(
                            onClick = onCancelAnalysis,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("metadata_cancel_analysis_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = stringResource(R.string.analysis_btn_cancel),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                is MetadataLoadState.Error -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(max = 420.dp)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Button(
                            onClick = { onLoad(url, true) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("metadata_retry_button"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.btn_retry))
                        }
                    }
                }

                is MetadataLoadState.Success -> {
                    val meta = state.metadata
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item {
                            ThumbnailHero(meta = meta)
                        }

                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = meta.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    InfoChip(Icons.Outlined.Person, meta.author)
                                    InfoChip(null, meta.sourceSite)
                                    if (meta.durationSeconds > 0) {
                                        InfoChip(Icons.Outlined.Schedule, Formatters.formatDuration(meta.durationSeconds))
                                    }
                                    if (meta.uploadDate.isNotBlank()) {
                                        InfoChip(Icons.Outlined.CalendarToday, meta.uploadDate)
                                    }
                                    Formatters.formatCount(meta.viewCount)?.let {
                                        InfoChip(Icons.Outlined.Visibility, it)
                                    }
                                    Formatters.formatCount(meta.likeCount)?.let {
                                        InfoChip(Icons.Outlined.ThumbUp, it)
                                    }
                                }
                            }
                        }

                        item {
                            val selectedCount = if (meta.isPlaylist) {
                                meta.playlistEntries.count { it.isSelected }
                            } else {
                                1
                            }
                            Button(
                                onClick = onOpenQualitySheet,
                                enabled = selectedCount > 0,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 54.dp)
                                    .testTag("metadata_download_button"),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null)
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(
                                    text = if (meta.isPlaylist) {
                                        stringResource(R.string.metadata_download_selected, selectedCount)
                                    } else {
                                        stringResource(R.string.btn_download)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }

                        if (meta.isPlaylist) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.metadata_playlist_title,
                                            meta.playlistEntries.size,
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Row {
                                        TextButton(onClick = { onSelectAllPlaylist(true) }) {
                                            Text(stringResource(R.string.metadata_select_all))
                                        }
                                        TextButton(onClick = { onSelectAllPlaylist(false) }) {
                                            Text(stringResource(R.string.metadata_select_none))
                                        }
                                    }
                                }
                            }

                            items(items = meta.playlistEntries, key = { it.id }) { entry ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onTogglePlaylistEntry(entry.id) },
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Checkbox(
                                            checked = entry.isSelected,
                                            onCheckedChange = { onTogglePlaylistEntry(entry.id) },
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (entry.durationSeconds > 0L) {
                                                Text(
                                                    text = Formatters.formatDuration(entry.durationSeconds),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (meta.description.isNotBlank()) {
                            item {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandDescription = !expandDescription },
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.metadata_description),
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        Text(
                                            text = meta.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = if (expandDescription) Int.MAX_VALUE else 4,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.metadata_original_link),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = meta.url,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("url", meta.url))
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = stringResource(R.string.metadata_copy_link),
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                        }
                    }

                    if (uiState.showQualitySheet) {
                        QualityBottomSheet(
                            formats = meta.formatOptions,
                            rememberChoice = uiState.rememberChoice,
                            destinationMode = uiState.destinationMode,
                            customFolderLabel = uiState.customFolderLabel,
                            onRememberChoiceChanged = onRememberChoiceChanged,
                            onDestinationModeSelected = onDestinationModeSelected,
                            onCustomFolderSelected = onCustomFolderSelected,
                            onFormatSelected = onFormatChosen,
                            onDismiss = onDismissQualitySheet,
                        )
                    }
                }
            }
        }
    }

    uiState.pendingCheck?.let { check ->
        if (check.isLowStorageWarning) {
            AlertDialog(
                onDismissRequest = onDismissPendingCheck,
                title = { Text(stringResource(R.string.low_storage_warning_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.low_storage_warning_body,
                            Formatters.formatBytes(check.format.estimatedBytes),
                            Formatters.formatBytes(check.freeStorageBytes),
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { onConfirmDownload(check.format, false) }) {
                        Text(stringResource(R.string.mobile_data_download_now))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissPendingCheck) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                },
            )
        } else if (check.isMobileDataWarning) {
            AlertDialog(
                onDismissRequest = onDismissPendingCheck,
                title = { Text(stringResource(R.string.mobile_data_warning_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.mobile_data_warning_body,
                            Formatters.formatBytes(check.format.estimatedBytes),
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { onConfirmDownload(check.format, false) }) {
                        Text(stringResource(R.string.mobile_data_download_now))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onConfirmDownload(check.format, true) }) {
                        Text(stringResource(R.string.mobile_data_wait_wifi))
                    }
                },
            )
        }
    }
}

@Composable
private fun ThumbnailHero(meta: VideoMetadata) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (meta.thumbnailUrl.isNotBlank()) {
            AsyncImage(
                model = meta.thumbnailUrl,
                contentDescription = meta.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (meta.durationSeconds > 0L) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.78f),
            ) {
                Text(
                    text = Formatters.formatDuration(meta.durationSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun InfoChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    label: String,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}
