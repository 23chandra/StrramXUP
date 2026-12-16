package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LockReset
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.example.data.ScheduleStatus
import com.example.data.ScheduledStream
import com.example.data.StreamSessionAnalytics
import com.example.data.StudioSettings
import com.example.data.VideoCodecOption
import com.example.data.VideoResolution
import com.example.streaming.LocalMediaItem
import com.example.telemetry.EncoderCapabilityReport
import com.example.telemetry.TelemetrySnapshot
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.SignalEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MoreSection(val label: String) {
    SCHEDULE("Schedule"),
    RECORDINGS("Recordings"),
    ANALYTICS("Analytics"),
    SETTINGS("Encoder & Privacy")
}

@Composable
fun StudioMorePanel(
    schedules: List<ScheduledStream>,
    mediaItems: List<LocalMediaItem>,
    analytics: List<StreamSessionAnalytics>,
    settings: StudioSettings,
    telemetry: TelemetrySnapshot,
    capabilities: EncoderCapabilityReport,
    onCreateSchedule: (String, String, Long, Long) -> Unit,
    onCancelSchedule: (ScheduledStream) -> Unit,
    onDeleteSchedule: (String) -> Unit,
    onExportMedia: (LocalMediaItem) -> Unit,
    onDeleteMedia: (LocalMediaItem) -> Unit,
    onUpdateSettings: ((StudioSettings) -> StudioSettings) -> Unit,
    onWipeKeys: () -> Unit,
    onSignOut: () -> Unit
) {
    var activeSection by remember { mutableStateOf(MoreSection.SETTINGS) }
    var showScheduleDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(MoreSection.entries) { section ->
                FilterChip(
                    selected = activeSection == section,
                    onClick = { activeSection = section },
                    label = { Text(section.label) },
                    modifier = Modifier.height(48.dp)
                )
            }
        }

        when (activeSection) {
            MoreSection.SCHEDULE -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Scheduled Broadcasts", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(onClick = { showScheduleDialog = true }, modifier = Modifier.height(48.dp)) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Schedule")
                    }
                }
                if (schedules.isEmpty()) {
                    EmptySectionCard("No upcoming streams scheduled. Tap Schedule to set a reminder notification.")
                } else {
                    schedules.forEach { sched ->
                        val dateStr = SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault())
                            .format(Date(sched.scheduledEpochMs))
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sched.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "$dateStr • ${sched.platformSummary} • ${sched.status}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    if (sched.statusEnum() == ScheduleStatus.UPCOMING) {
                                        TextButton(onClick = { onCancelSchedule(sched) }) { Text("Cancel") }
                                    }
                                    IconButton(onClick = { onDeleteSchedule(sched.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete schedule")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            MoreSection.RECORDINGS -> {
                Text("Recordings, Replays & Screenshots", style = MaterialTheme.typography.titleMedium)
                if (mediaItems.isEmpty()) {
                    EmptySectionCard("Use Record, Replay 20s, or Shot on the studio dock to capture local MP4 clips and screenshots.")
                } else {
                    mediaItems.forEach { item ->
                        val kb = item.sizeBytes / 1024L
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${item.type.name} • $kb KB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    IconButton(onClick = { onExportMedia(item) }) {
                                        Icon(Icons.Outlined.Download, contentDescription = "Export to Gallery", tint = MaterialTheme.colorScheme.primary)
                                    }
                                    IconButton(onClick = { onDeleteMedia(item) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete clip")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            MoreSection.ANALYTICS -> {
                Text("Stream Analytics", style = MaterialTheme.typography.titleMedium)
                if (analytics.isEmpty()) {
                    EmptySectionCard("Completed live sessions will automatically sync bitrate, FPS, viewer, and thermal analytics here.")
                } else {
                    val primaryColor = MaterialTheme.colorScheme.primary
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Recent Bitrate History (kbps)", style = MaterialTheme.typography.titleSmall)
                            val recent = analytics.takeLast(8)
                            val maxBr = (recent.maxOfOrNull { it.peakBitrateKbps } ?: 6000L).coerceAtLeast(1000L)
                            Canvas(modifier = Modifier.fillMaxWidth().height(90.dp)) {
                                val barW = (size.width / recent.size.coerceAtLeast(1)) * 0.6f
                                val gap = (size.width / recent.size.coerceAtLeast(1))
                                recent.forEachIndexed { idx, sess ->
                                    val h = (sess.peakBitrateKbps.toFloat() / maxBr) * size.height
                                    drawRoundRect(
                                        color = primaryColor,
                                        topLeft = Offset(idx * gap + (gap - barW) / 2f, size.height - h),
                                        size = Size(barW, h.coerceAtLeast(6f)),
                                        cornerRadius = CornerRadius(8f, 8f)
                                    )
                                }
                            }
                        }
                    }
                    analytics.sortedByDescending { it.createdAt?.seconds ?: 0L }.forEach { sess ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(sess.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${sess.durationSeconds}s • ${String.format("%.1f", sess.avgFps)} FPS • ${sess.peakBitrateKbps} kbps • Drops: ${sess.droppedFrames}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SignalEmerald
                                )
                                Text(
                                    "Platforms: ${sess.platforms.joinToString()} • Peak Temp: ${String.format("%.1f", sess.peakTempCelsius)}°C",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            MoreSection.SETTINGS -> {
                // Hardware Telemetry Detail
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Device Health & Network", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "RAM: ${telemetry.ramUsedMb}/${telemetry.ramTotalMb} MB • CPU: ${telemetry.cpuUsagePercent}% • Thermal: ${telemetry.thermalLevel.label}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            "Network: ${telemetry.networkLabel} (${telemetry.uploadBandwidthKbps} kbps link) • Battery: ${telemetry.batteryPercent}% (${String.format("%.1f", telemetry.batteryTempCelsius)}°C)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Video Encoder Settings
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Hardware Video Encoder", style = MaterialTheme.typography.titleSmall)

                        Text("Resolution (Device Supported)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(VideoResolution.entries) { res ->
                                val supported = res in capabilities.supportedResolutions
                                FilterChip(
                                    selected = settings.resolution == res.label,
                                    enabled = supported,
                                    onClick = {
                                        onUpdateSettings {
                                            it.copy(
                                                resolution = res.label,
                                                bitrateKbps = res.recommendedKbps.toLong()
                                            )
                                        }
                                    },
                                    label = { Text(if (supported) res.label else "${res.label} (N/A)") },
                                    modifier = Modifier.height(48.dp)
                                )
                            }
                        }

                        Text("Frame Rate (FPS)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(24L, 30L, 60L).forEach { fpsOpt ->
                                val supported = fpsOpt <= capabilities.maxSupportedFps
                                FilterChip(
                                    selected = settings.fps == fpsOpt,
                                    enabled = supported,
                                    onClick = { onUpdateSettings { it.copy(fps = fpsOpt) } },
                                    label = { Text("${fpsOpt} FPS") },
                                    modifier = Modifier.height(48.dp)
                                )
                            }
                        }

                        Text("Codec", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VideoCodecOption.entries.forEach { codec ->
                                val supported = codec == VideoCodecOption.H264 || capabilities.supportsHevc
                                FilterChip(
                                    selected = settings.videoCodec == codec.name,
                                    enabled = supported,
                                    onClick = { onUpdateSettings { it.copy(videoCodec = codec.name) } },
                                    label = { Text(codec.label) },
                                    modifier = Modifier.height(48.dp)
                                )
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Target Bitrate", style = MaterialTheme.typography.bodyMedium)
                            Text("${settings.bitrateKbps} kbps", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = settings.bitrateKbps.toFloat(),
                            onValueChange = { kbps -> onUpdateSettings { it.copy(bitrateKbps = kbps.toLong()) } },
                            valueRange = 500f..25000f
                        )

                        SettingToggleRow(
                            title = "Automatic Bitrate Adjustment (ABR)",
                            subtitle = "Dynamically scales bitrate on network congestion",
                            checked = settings.abrEnabled,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(abrEnabled = v) } }
                        )
                        SettingToggleRow(
                            title = "Auto Reconnection",
                            subtitle = "Retries dropped RTMP connections automatically",
                            checked = settings.autoReconnect,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(autoReconnect = v) } }
                        )
                    }
                }

                // Privacy & Appearance
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Appearance, Privacy & Security", style = MaterialTheme.typography.titleSmall)
                        SettingToggleRow(
                            title = "Dark Studio Theme",
                            subtitle = "Low-glare broadcast monitoring palette",
                            checked = settings.darkTheme,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(darkTheme = v) } }
                        )
                        SettingToggleRow(
                            title = "Privacy Blur Preview",
                            subtitle = "Blur local stage preview when streaming in public",
                            checked = settings.privacyBlurPreview,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(privacyBlurPreview = v) } }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onWipeKeys,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(Icons.Outlined.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Wipe Keys")
                            }
                            OutlinedButton(
                                onClick = onSignOut,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, tint = BroadcastCrimson, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sign Out", color = BroadcastCrimson)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showScheduleDialog) {
        var title by remember { mutableStateOf("") }
        var platforms by remember { mutableStateOf("YouTube + Twitch") }
        var hoursAhead by remember { mutableStateOf("2") }
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text("Schedule Live Stream") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Stream Title") }, singleLine = true)
                    OutlinedTextField(value = platforms, onValueChange = { platforms = it }, label = { Text("Platforms") }, singleLine = true)
                    OutlinedTextField(value = hoursAhead, onValueChange = { hoursAhead = it.filter(Char::isDigit) }, label = { Text("Hours from now") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val hrs = hoursAhead.toLongOrNull()?.coerceIn(1L, 168L) ?: 2L
                    onCreateSchedule(
                        title.ifBlank { "Scheduled Broadcast" },
                        platforms.ifBlank { "Multi-Platform" },
                        System.currentTimeMillis() + hrs * 3_600_000L,
                        15L
                    )
                    showScheduleDialog = false
                }) { Text("Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showScheduleDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun EmptySectionCard(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}
