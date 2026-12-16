package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.StreamDestination
import com.example.data.StreamPlatform
import com.example.streaming.DestinationConnectionState
import com.example.streaming.DestinationRuntimeStatus
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.ThermalAmber

@Composable
fun DestinationsPanel(
    destinations: List<StreamDestination>,
    maskedKeys: Map<String, String>,
    runtimeStatuses: Map<String, DestinationRuntimeStatus>,
    streamDelaySec: Long,
    onToggleDestination: (StreamDestination) -> Unit,
    onSaveDestination: (StreamDestination?, StreamPlatform, String, String, String, Boolean) -> Unit,
    onDeleteDestination: (StreamDestination) -> Unit,
    onUpdateDelaySec: (Long) -> Unit
) {
    var editingDestination by remember { mutableStateOf<StreamDestination?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Multi-Platform Destinations", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Enable multiple platforms to simulcast simultaneously",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = {
                    editingDestination = null
                    showDialog = true
                },
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Custom RTMP")
            }
        }

        destinations.forEach { dest ->
            val runtime = runtimeStatuses[dest.id]
            val masked = maskedKeys[dest.id] ?: if (dest.hasStoredKey) "••••••••" else "Key missing"
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(
                    1.dp,
                    if (dest.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(dest.label, style = MaterialTheme.typography.titleSmall)
                                if (runtime != null) {
                                    val badgeColor = when (runtime.state) {
                                        DestinationConnectionState.LIVE -> SignalEmerald
                                        DestinationConnectionState.CONNECTING,
                                        DestinationConnectionState.RECONNECTING -> ThermalAmber
                                        DestinationConnectionState.ERROR -> BroadcastCrimson
                                        DestinationConnectionState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Surface(
                                        color = badgeColor.copy(alpha = 0.16f),
                                        shape = MaterialTheme.shapes.extraSmall
                                    ) {
                                        Text(
                                            text = if (runtime.state == DestinationConnectionState.LIVE) {
                                                "LIVE ${runtime.throughputKbps} kbps"
                                            } else runtime.state.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = dest.rtmpUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = dest.enabled,
                            onCheckedChange = { onToggleDestination(dest) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = "Encrypted key",
                                tint = if (dest.hasStoredKey) SignalEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Key: $masked",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (dest.hasStoredKey) MaterialTheme.colorScheme.onSurface else ThermalAmber
                            )
                        }
                        Row {
                            IconButton(onClick = {
                                editingDestination = dest
                                showDialog = true
                            }) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit ${dest.label}")
                            }
                            IconButton(onClick = { onDeleteDestination(dest) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${dest.label}")
                            }
                        }
                    }
                }
            }
        }

        // Stream Delay Control
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Stream Delay Buffer", style = MaterialTheme.typography.titleSmall)
                    Text("${streamDelaySec}s", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    "Buffer outbound RTMP frames (0–30s) for competitive gaming anti-snipe protection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = streamDelaySec.toFloat(),
                    onValueChange = { onUpdateDelaySec(it.toLong()) },
                    valueRange = 0f..30f,
                    steps = 5
                )
            }
        }
    }

    if (showDialog) {
        DestinationEditorDialog(
            existing = editingDestination,
            onDismiss = { showDialog = false },
            onSave = { platform, label, url, key, enabled ->
                onSaveDestination(editingDestination, platform, label, url, key, enabled)
                showDialog = false
            }
        )
    }
}

@Composable
private fun DestinationEditorDialog(
    existing: StreamDestination?,
    onDismiss: () -> Unit,
    onSave: (StreamPlatform, String, String, String, Boolean) -> Unit
) {
    var platform by remember(existing) { mutableStateOf(existing?.platformEnum() ?: StreamPlatform.CUSTOM_RTMP) }
    var label by remember(existing) { mutableStateOf(existing?.label ?: StreamPlatform.CUSTOM_RTMP.displayName) }
    var rtmpUrl by remember(existing) { mutableStateOf(existing?.rtmpUrl ?: StreamPlatform.CUSTOM_RTMP.defaultRtmpUrl) }
    var streamKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Broadcast Target" else "Configure ${existing.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(StreamPlatform.entries) { p ->
                        FilterChip(
                            selected = platform == p,
                            onClick = {
                                platform = p
                                if (existing == null) {
                                    label = p.displayName
                                    rtmpUrl = p.defaultRtmpUrl
                                }
                            },
                            label = { Text(p.displayName) }
                        )
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rtmpUrl,
                    onValueChange = { rtmpUrl = it },
                    label = { Text("RTMP / RTMPS Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = streamKey,
                    onValueChange = { streamKey = it },
                    label = { Text(if (existing?.hasStoredKey == true) "New Stream Key (leave blank to keep)" else "Stream Key (stored AES-256 encrypted)") },
                    leadingIcon = { Icon(Icons.Outlined.Key, contentDescription = null) },
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "Hide" else "Show")
                        }
                    },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(platform, label, rtmpUrl, streamKey, existing?.enabled ?: true)
                },
                enabled = rtmpUrl.trim().length >= 5
            ) {
                Text("Save Securely")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
