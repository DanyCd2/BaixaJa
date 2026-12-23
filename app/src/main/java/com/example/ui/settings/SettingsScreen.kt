package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PermMedia
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.engine.EngineState
import com.example.data.preferences.UserPreferences
import com.example.domain.model.DataUsageSummary
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.ThemeMode
import com.example.domain.util.Formatters
import kotlin.math.roundToInt

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Description
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import com.example.data.backup.BackupManager
import com.example.data.util.DiagnosticLogger
import com.example.data.util.SafFolderHelper
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.RemoteServerMode

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    dataUsage: DataUsageSummary,
    engineState: EngineState,
    isUpdatingEngine: Boolean,
    feedback: SettingsFeedback,
    onOpenWhatsAppStatus: () -> Unit,
    onOpenBrowser: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onSetRememberQuality: (Boolean) -> Unit,
    onSetDefaultQuality: (DefaultQualityMode) -> Unit,
    onSetMaxConcurrentDownloads: (Int) -> Unit,
    onSetConcurrentFragments: (Int) -> Unit,
    onSetDestinationMode: (DownloadDestinationMode) -> Unit = {},
    onSetCustomFolder: (String, String) -> Unit = { _, _ -> },
    onSetUseRemoteServer: (Boolean) -> Unit = {},
    onSetRemoteServerMode: (RemoteServerMode) -> Unit = {},
    onSaveAndTestRemoteServer: (String, String) -> Unit = { _, _ -> },
    onDisconnectRemoteServer: () -> Unit = {},
    onExportBackup: (Uri, Boolean) -> Unit = { _, _ -> },
    onImportBackup: (Uri) -> Unit = {},
    onExportReport: (Uri) -> Unit = {},
    onClearLogs: () -> Unit = {},
    onUpdateEngineClicked: () -> Unit,
    onRefreshStorage: () -> Unit,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showExportDialog by remember { mutableStateOf(false) }
    var includeSecretsInExport by remember { mutableStateOf(true) }
    var showLogDialog by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            val label = SafFolderHelper.persistAndLabelFolder(context, uri)
            onSetCustomFolder(uri.toString(), label)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri != null) {
            onExportBackup(uri, includeSecretsInExport)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            onImportBackup(uri)
        }
    }

    val exportReportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri: Uri? ->
        if (uri != null) {
            onExportReport(uri)
        }
    }

    LaunchedEffect(Unit) { onRefreshStorage() }

    LaunchedEffect(feedback.message) {
        val msg = feedback.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onMessageShown()
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp)
                .testTag("settings_list"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.example.ui.components.FloatingCollectorCard()
                    ShortcutActionCard(
                        icon = Icons.Outlined.PermMedia,
                        title = stringResource(R.string.extras_whatsapp_title),
                        subtitle = stringResource(R.string.extras_whatsapp_desc),
                        onClick = onOpenWhatsAppStatus,
                        testTag = "open_whatsapp_status_card",
                    )
                    ShortcutActionCard(
                        icon = Icons.Outlined.Language,
                        title = stringResource(R.string.extras_browser_title),
                        subtitle = stringResource(R.string.extras_browser_desc),
                        onClick = onOpenBrowser,
                        testTag = "open_browser_card",
                    )
                }
            }

            item {
                SettingsSectionCard(title = stringResource(R.string.data_usage_title)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        UsageStat(
                            label = stringResource(R.string.data_usage_today),
                            value = Formatters.formatBytesShort(dataUsage.todayBytes),
                        )
                        UsageStat(
                            label = stringResource(R.string.data_usage_week),
                            value = Formatters.formatBytesShort(dataUsage.weekBytes),
                        )
                        UsageStat(
                            label = stringResource(R.string.data_usage_month),
                            value = Formatters.formatBytesShort(dataUsage.monthBytes),
                        )
                    }
                }
            }

            item {
                SettingsSectionCard(title = stringResource(R.string.settings_appearance_section)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options = listOf(
                            ThemeMode.SYSTEM to R.string.settings_theme_system,
                            ThemeMode.LIGHT to R.string.settings_theme_light,
                            ThemeMode.DARK to R.string.settings_theme_dark,
                        )
                        options.forEach { (mode, labelRes) ->
                            FilterChip(
                                selected = preferences.themeMode == mode,
                                onClick = { onSetThemeMode(mode) },
                                label = { Text(stringResource(labelRes)) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("theme_chip_${mode.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            item {
                SettingsSectionCard(title = stringResource(R.string.settings_downloads_section)) {
                    ToggleRow(
                        icon = Icons.Outlined.Wifi,
                        title = stringResource(R.string.settings_wifi_only),
                        subtitle = stringResource(R.string.settings_wifi_only_desc),
                        checked = preferences.wifiOnly,
                        onCheckedChange = onSetWifiOnly,
                        testTag = "wifi_only_switch",
                    )

                    ToggleRow(
                        icon = Icons.Outlined.BookmarkBorder,
                        title = stringResource(R.string.settings_remember_quality),
                        subtitle = stringResource(R.string.settings_remember_quality_desc),
                        checked = preferences.rememberQualityChoice,
                        onCheckedChange = onSetRememberQuality,
                        testTag = "remember_quality_switch",
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_default_quality),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val modes = listOf(
                                DefaultQualityMode.ALWAYS_ASK to R.string.quality_always_ask,
                                DefaultQualityMode.BEST to R.string.quality_best,
                                DefaultQualityMode.SMALLEST to R.string.quality_smallest,
                            )
                            modes.forEach { (mode, labelRes) ->
                                FilterChip(
                                    selected = preferences.defaultQualityMode == mode,
                                    onClick = { onSetDefaultQuality(mode) },
                                    label = { Text(stringResource(labelRes), maxLines = 1) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                )
                            }
                        }
                    }

                    Column {
                        Text(
                            text = stringResource(
                                R.string.settings_concurrent_downloads,
                                preferences.maxConcurrentDownloads,
                            ),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Slider(
                            value = preferences.maxConcurrentDownloads.toFloat(),
                            onValueChange = { onSetMaxConcurrentDownloads(it.roundToInt()) },
                            valueRange = 1f..4f,
                            steps = 2,
                        )
                    }

                    Column {
                        Text(
                            text = stringResource(
                                R.string.settings_concurrent_fragments,
                                preferences.concurrentFragments,
                            ),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Slider(
                            value = preferences.concurrentFragments.toFloat(),
                            onValueChange = { onSetConcurrentFragments(it.roundToInt()) },
                            valueRange = 1f..8f,
                            steps = 6,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.dest_section_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = SafFolderHelper.destinationDisplayName(
                                        mode = preferences.downloadDestinationMode,
                                        customFolderLabel = preferences.customDownloadFolderLabel,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (feedback.freeStorageLabel.isNotBlank()) {
                                    Text(
                                        text = stringResource(
                                            R.string.settings_storage_free,
                                            feedback.freeStorageLabel,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = preferences.downloadDestinationMode == DownloadDestinationMode.MOVIES,
                                onClick = { onSetDestinationMode(DownloadDestinationMode.MOVIES) },
                                label = { Text(stringResource(R.string.dest_mode_movies), maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("dest_chip_movies"),
                            )
                            FilterChip(
                                selected = preferences.downloadDestinationMode == DownloadDestinationMode.DOWNLOADS,
                                onClick = { onSetDestinationMode(DownloadDestinationMode.DOWNLOADS) },
                                label = { Text(stringResource(R.string.dest_mode_downloads), maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("dest_chip_downloads"),
                            )
                            FilterChip(
                                selected = preferences.downloadDestinationMode == DownloadDestinationMode.CUSTOM_FOLDER,
                                onClick = { folderPickerLauncher.launch(null) },
                                label = { Text(stringResource(R.string.dest_mode_custom), maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("dest_chip_custom"),
                            )
                        }
                    }

                    val ignoringBatteryOpt = remember(context) {
                        runCatching {
                            val pm = context.getSystemService(PowerManager::class.java)
                            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                        }.getOrDefault(false)
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val opened = runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        },
                                    )
                                    true
                                }.getOrDefault(false)
                                if (!opened) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${context.packageName}"),
                                            ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
                                        )
                                    }
                                }
                            }
                            .testTag("battery_optimization_card"),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BatteryChargingFull,
                                contentDescription = null,
                                tint = if (ignoringBatteryOpt) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_battery_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = if (ignoringBatteryOpt) {
                                        stringResource(R.string.settings_battery_unrestricted)
                                    } else {
                                        stringResource(R.string.settings_battery_restricted)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ignoringBatteryOpt) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item(key = "remote_server_section") {
                var serverUrlInput by remember(preferences.remoteServerUrl) {
                    mutableStateOf(preferences.remoteServerUrl)
                }
                var apiKeyInput by remember(preferences.remoteServerApiKey) {
                    mutableStateOf(preferences.remoteServerApiKey)
                }
                SettingsSectionCard(title = stringResource(R.string.remote_server_section_title)) {
                    if (preferences.remoteServerConnected && preferences.remoteServerUrl.isNotBlank()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_server_connected_card"),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudQueue,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                    )
                                    Text(
                                        text = stringResource(R.string.remote_server_connected_badge),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                                Text(
                                    text = preferences.remoteServerUrl,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (preferences.remoteServerInfo.isNotBlank()) {
                                    Text(
                                        text = preferences.remoteServerInfo,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        ToggleRow(
                            icon = Icons.Outlined.CloudQueue,
                            title = stringResource(R.string.remote_server_toggle_title),
                            subtitle = stringResource(R.string.remote_server_toggle_desc),
                            checked = preferences.useRemoteServer,
                            onCheckedChange = onSetUseRemoteServer,
                            testTag = "remote_server_switch",
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.remote_server_mode_label),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = preferences.remoteServerMode == RemoteServerMode.HYBRID,
                                    onClick = { onSetRemoteServerMode(RemoteServerMode.HYBRID) },
                                    label = {
                                        Text(
                                            text = stringResource(R.string.remote_server_mode_hybrid),
                                            maxLines = 1,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_mode_chip_hybrid"),
                                )
                                FilterChip(
                                    selected = preferences.remoteServerMode == RemoteServerMode.FULL_REMOTE,
                                    onClick = { onSetRemoteServerMode(RemoteServerMode.FULL_REMOTE) },
                                    label = {
                                        Text(
                                            text = stringResource(R.string.remote_server_mode_full),
                                            maxLines = 1,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("remote_mode_chip_full"),
                                )
                            }
                            Text(
                                text = if (preferences.remoteServerMode == RemoteServerMode.HYBRID) {
                                    stringResource(R.string.remote_server_mode_hybrid_desc)
                                } else {
                                    stringResource(R.string.remote_server_mode_full_desc)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (feedback.remoteServerStatus.isNotBlank() && !feedback.remoteServerStatus.startsWith("Online")) {
                            Text(
                                text = feedback.remoteServerStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (feedback.remoteServerStatus.startsWith("Conectando")) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                modifier = Modifier.testTag("remote_server_status_text"),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            androidx.compose.material3.OutlinedButton(
                                onClick = {
                                    onSaveAndTestRemoteServer(
                                        preferences.remoteServerUrl,
                                        preferences.remoteServerApiKey,
                                    )
                                },
                                enabled = !feedback.isTestingRemoteServer,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("remote_server_retest_button"),
                            ) {
                                if (feedback.isTestingRemoteServer) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Text(stringResource(R.string.remote_server_retest_btn))
                                }
                            }
                            androidx.compose.material3.OutlinedButton(
                                onClick = onDisconnectRemoteServer,
                                enabled = !feedback.isTestingRemoteServer,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("remote_server_disconnect_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.remote_server_disconnect_btn),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = { serverUrlInput = it },
                            label = { Text(stringResource(R.string.remote_server_url_label)) },
                            placeholder = { Text(stringResource(R.string.remote_server_url_placeholder)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_server_url_field"),
                        )

                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = { Text(stringResource(R.string.remote_server_apikey_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remote_server_apikey_field"),
                        )

                        if (feedback.remoteServerStatus.isNotBlank()) {
                            Text(
                                text = feedback.remoteServerStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (feedback.remoteServerStatus.startsWith("Online")) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                modifier = Modifier.testTag("remote_server_status_text"),
                            )
                        }

                        Button(
                            onClick = { onSaveAndTestRemoteServer(serverUrlInput, apiKeyInput) },
                            enabled = !feedback.isTestingRemoteServer && serverUrlInput.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("remote_server_test_button"),
                        ) {
                            if (feedback.isTestingRemoteServer) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(stringResource(R.string.remote_server_testing))
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.CloudQueue,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(stringResource(R.string.remote_server_connect_btn))
                            }
                        }
                    }
                }
            }

            item(key = "backup_restore_section") {
                SettingsSectionCard(title = stringResource(R.string.backup_section_title)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SaveAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.backup_section_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    R.string.backup_cookies_count,
                                    feedback.storedCookiesCount,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { showExportDialog = true },
                            enabled = !feedback.isProcessingBackup,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("backup_export_button"),
                        ) {
                            if (feedback.isProcessingBackup) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.UploadFile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(
                                    text = stringResource(R.string.backup_export_btn),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                importBackupLauncher.launch(
                                    arrayOf("application/json", "text/plain", "*/*"),
                                )
                            },
                            enabled = !feedback.isProcessingBackup,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("backup_import_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = stringResource(R.string.backup_import_btn),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            item {
                SettingsSectionCard(title = stringResource(R.string.settings_engine_section)) {
                    val statusText = when (engineState) {
                        is EngineState.Ready ->
                            stringResource(R.string.engine_status_ready, engineState.version)
                        is EngineState.Error ->
                            stringResource(R.string.engine_status_error)
                        else -> stringResource(R.string.engine_status_initializing)
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onUpdateEngineClicked,
                        enabled = !isUpdatingEngine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("update_ytdlp_button"),
                    ) {
                        if (isUpdatingEngine) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.engine_updating))
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.engine_update_btn))
                        }
                    }
                }
            }

            item(key = "diagnostic_report_section") {
                SettingsSectionCard(title = stringResource(R.string.diag_section_title)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.diag_events_count, feedback.logEntryCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                exportReportLauncher.launch(DiagnosticLogger.defaultReportFileName())
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_diagnostic_report_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.diag_save_btn),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onRefreshStorage()
                                showLogDialog = true
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("view_diagnostic_log_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.diag_view_btn),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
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

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text(text = stringResource(R.string.backup_export_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { includeSecretsInExport = !includeSecretsInExport },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = includeSecretsInExport,
                            onCheckedChange = { includeSecretsInExport = it },
                            modifier = Modifier.testTag("backup_include_secrets_checkbox"),
                        )
                        Text(
                            text = stringResource(R.string.backup_export_include_secrets),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (includeSecretsInExport) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                        ) {
                            Text(
                                text = stringResource(R.string.backup_export_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExportDialog = false
                        exportBackupLauncher.launch(BackupManager.defaultBackupFileName())
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("backup_export_confirm_button"),
                ) {
                    Text(text = stringResource(R.string.backup_export_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showExportDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    if (showLogDialog) {
        val logText = feedback.recentLogText.ifBlank { stringResource(R.string.diag_empty) }
        AlertDialog(
            onDismissRequest = { showLogDialog = false },
            title = { Text(text = stringResource(R.string.diag_section_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                ) {
                    Text(
                        text = logText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showLogDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(text = stringResource(R.string.btn_ok))
                }
            },
            dismissButton = {
                if (feedback.logEntryCount > 0) {
                    TextButton(
                        onClick = {
                            onClearLogs()
                            showLogDialog = false
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clear_diagnostic_log_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.diag_clear_btn),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun ShortcutActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UsageStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(testTag))
    }
}
