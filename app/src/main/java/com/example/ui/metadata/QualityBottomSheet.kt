package com.example.ui.metadata

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.util.SafFolderHelper
import com.example.domain.model.ConsumptionTag
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.VideoFormatOption
import com.example.domain.util.Formatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualityBottomSheet(
    formats: List<VideoFormatOption>,
    rememberChoice: Boolean,
    destinationMode: DownloadDestinationMode = DownloadDestinationMode.MOVIES,
    customFolderLabel: String = "",
    onRememberChoiceChanged: (Boolean) -> Unit,
    onDestinationModeSelected: (DownloadDestinationMode) -> Unit = {},
    onCustomFolderSelected: (String, String) -> Unit = { _, _ -> },
    onFormatSelected: (VideoFormatOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val realFormats = formats.filterNot { it.isSpecialPreset }
    val presetFormats = formats.filter { it.isSpecialPreset }
    var showDestOptions by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            val label = SafFolderHelper.persistAndLabelFolder(context, uri)
            onCustomFolderSelected(uri.toString(), label)
            showDestOptions = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.quality_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.quality_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Per-video destination selector
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDestOptions = !showDestOptions }
                    .testTag("quality_destination_row"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                R.string.dest_save_in_label,
                                SafFolderHelper.destinationDisplayName(destinationMode, customFolderLabel),
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { showDestOptions = !showDestOptions },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.dest_change_short))
                        }
                    }

                    if (showDestOptions) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = destinationMode == DownloadDestinationMode.MOVIES,
                                onClick = {
                                    onDestinationModeSelected(DownloadDestinationMode.MOVIES)
                                    showDestOptions = false
                                },
                                label = { Text(stringResource(R.string.dest_mode_movies), maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            )
                            FilterChip(
                                selected = destinationMode == DownloadDestinationMode.DOWNLOADS,
                                onClick = {
                                    onDestinationModeSelected(DownloadDestinationMode.DOWNLOADS)
                                    showDestOptions = false
                                },
                                label = { Text(stringResource(R.string.dest_mode_downloads), maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            )
                            FilterChip(
                                selected = destinationMode == DownloadDestinationMode.CUSTOM_FOLDER,
                                onClick = { folderPicker.launch(null) },
                                label = { Text(stringResource(R.string.dest_mode_custom), maxLines = 1) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = realFormats, key = { it.id }) { option ->
                    FormatOptionRow(
                        option = option,
                        onClick = { onFormatSelected(option) },
                    )
                }

                if (realFormats.isNotEmpty() && presetFormats.isNotEmpty()) {
                    item {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }

                items(items = presetFormats, key = { it.id }) { option ->
                    FormatOptionRow(
                        option = option,
                        onClick = { onFormatSelected(option) },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.quality_remember_choice),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Switch(
                    checked = rememberChoice,
                    onCheckedChange = onRememberChoiceChanged,
                    modifier = Modifier.testTag("quality_remember_switch"),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun FormatOptionRow(
    option: VideoFormatOption,
    onClick: () -> Unit,
) {
    val badgeColors = when (option.consumptionTag) {
        ConsumptionTag.DATA_SAVER ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ConsumptionTag.BALANCED ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ConsumptionTag.HIGH_QUALITY ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }

    val icon = when {
        option.isAudioOnly -> Icons.Outlined.AudioFile
        option.id == "preset_best" -> Icons.Outlined.AutoAwesome
        option.id == "preset_smallest" -> Icons.Outlined.Compress
        else -> Icons.Outlined.VideoFile
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("format_option_${option.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = badgeColors.second,
                modifier = Modifier.size(22.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = option.resolutionLabel,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = option.ext,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeColors.first,
                    ) {
                        Text(
                            text = option.consumptionTag.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColors.second,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (option.subtitleNote.isNotBlank()) {
                        Text(
                            text = option.subtitleNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                val sizeLabel = if (option.estimatedBytes > 0L) {
                    Formatters.formatBytes(option.estimatedBytes)
                } else {
                    "—"
                }
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (option.isApproximateSize && option.estimatedBytes > 0L) {
                    Text(
                        text = stringResource(R.string.quality_approx_suffix),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
