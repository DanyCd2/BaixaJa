package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.FloatingCollectorService

@Composable
fun FloatingCollectorCard(
    modifier: Modifier = Modifier,
    showShareTip: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isRunning by FloatingCollectorService.isRunning.collectAsStateWithLifecycle()
    var hasPermission by remember { mutableStateOf(FloatingCollectorService.canDrawOverlays(context)) }
    var showPermissionDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = FloatingCollectorService.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestToggle(enable: Boolean) {
        if (!enable) {
            FloatingCollectorService.stop(context)
            return
        }
        val granted = FloatingCollectorService.canDrawOverlays(context)
        hasPermission = granted
        if (!granted) {
            showPermissionDialog = true
        } else {
            FloatingCollectorService.start(context, expandImmediately = false)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("floating_collector_card"),
        shape = MaterialTheme.shapes.large,
        color = if (isRunning) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isRunning) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        tonalElevation = 1.dp,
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PictureInPictureAlt,
                    contentDescription = null,
                    tint = if (isRunning) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(26.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.floating_collector_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isRunning) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ) {
                            Text(
                                text = stringResource(
                                    if (isRunning) R.string.floating_collector_active
                                    else R.string.floating_collector_inactive,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isRunning) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.floating_collector_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = isRunning,
                    onCheckedChange = ::requestToggle,
                    modifier = Modifier.testTag("floating_collector_switch"),
                )
            }

            if (showShareTip) {
                Text(
                    text = stringResource(R.string.collector_tip_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!hasPermission && !isRunning) {
                FilledTonalButton(
                    onClick = { showPermissionDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("floating_collector_permission_button"),
                ) {
                    Text(stringResource(R.string.floating_collector_enable))
                }
            } else if (isRunning) {
                FilledTonalButton(
                    onClick = { FloatingCollectorService.start(context, expandImmediately = true) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("floating_collector_expand_button"),
                ) {
                    Text("Abrir Janelinha agora")
                }
            }
        }
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionDialog = false },
            title = { Text(stringResource(R.string.floating_collector_perm_title)) },
            text = { Text(stringResource(R.string.floating_collector_perm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showPermissionDialog = false
                        runCatching {
                            context.startActivity(
                                FloatingCollectorService.createOverlayPermissionIntent(context),
                            )
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.floating_collector_perm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPermissionDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}
