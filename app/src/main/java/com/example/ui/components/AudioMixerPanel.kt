package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.streaming.AudioMeterState
import com.example.streaming.AudioMixConfig
import com.example.telemetry.EncoderCapabilityReport
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.ThermalAmber

@Composable
fun AudioMixerPanel(
    config: AudioMixConfig,
    meters: AudioMeterState,
    capabilities: EncoderCapabilityReport,
    onUpdateConfig: ((AudioMixConfig) -> AudioMixConfig) -> Unit,
    onPersistAudio: () -> Unit,
    onPickBgmUri: (Uri?) -> Unit
) {
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPickBgmUri(uri)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AudioChannelCard(
            title = "Microphone",
            subtitle = "Voice input + hardware DSP",
            icon = if (config.micMuted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
            volume = config.micVolume,
            muted = config.micMuted,
            meterLevel = meters.micLevel,
            onVolumeChange = { v -> onUpdateConfig { it.copy(micVolume = v) } },
            onVolumeFinished = onPersistAudio,
            onToggleMute = { onUpdateConfig { it.copy(micMuted = !it.micMuted) } }
        )

        AudioChannelCard(
            title = "Internal System Audio",
            subtitle = if (capabilities.supportsInternalAudioCapture) {
                if (meters.internalAudioActive) "Capturing game & media playback" else "Active during Screen / Game share"
            } else "Requires Android 10+",
            icon = if (config.systemMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
            volume = config.systemVolume,
            muted = config.systemMuted,
            meterLevel = meters.systemLevel,
            onVolumeChange = { v -> onUpdateConfig { it.copy(systemVolume = v) } },
            onVolumeFinished = onPersistAudio,
            onToggleMute = { onUpdateConfig { it.copy(systemMuted = !it.systemMuted) } }
        )

        AudioChannelCard(
            title = "Background Music",
            subtitle = if (config.bgmUri != null) "Custom audio loop loaded" else "Lo-fi studio pad or pick audio file",
            icon = Icons.Outlined.MusicNote,
            volume = config.bgmVolume,
            muted = config.bgmMuted,
            meterLevel = meters.bgmLevel,
            onVolumeChange = { v -> onUpdateConfig { it.copy(bgmVolume = v) } },
            onVolumeFinished = onPersistAudio,
            onToggleMute = { onUpdateConfig { it.copy(bgmMuted = !it.bgmMuted) } },
            trailingAction = {
                OutlinedButton(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Pick Track")
                }
            }
        )

        AudioChannelCard(
            title = "Master Output",
            subtitle = "Combined RTMP & MP4 audio bus",
            icon = Icons.Outlined.GraphicEq,
            volume = config.masterVolume,
            muted = false,
            meterLevel = meters.masterLevel,
            onVolumeChange = { v -> onUpdateConfig { it.copy(masterVolume = v) } },
            onVolumeFinished = onPersistAudio,
            onToggleMute = null
        )

        // Hardware DSP Controls
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Audio Processing (DSP)", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Noise Cancellation", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (capabilities.supportsNoiseSuppression) "Hardware NoiseSuppressor supported" else "Software fallback",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.noiseCancellation,
                        onCheckedChange = { enabled ->
                            onUpdateConfig { it.copy(noiseCancellation = enabled) }
                            onPersistAudio()
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Echo Cancellation", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (capabilities.supportsEchoCancellation) "Hardware AcousticEchoCanceler supported" else "Unavailable on chipset",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.echoCancellation,
                        onCheckedChange = { enabled ->
                            onUpdateConfig { it.copy(echoCancellation = enabled) }
                            onPersistAudio()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioChannelCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    volume: Float,
    muted: Boolean,
    meterLevel: Float,
    onVolumeChange: (Float) -> Unit,
    onVolumeFinished: () -> Unit,
    onToggleMute: (() -> Unit)?,
    trailingAction: (@Composable () -> Unit)? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (onToggleMute != null) {
                        IconButton(onClick = onToggleMute) {
                            Icon(
                                imageVector = icon,
                                contentDescription = "Toggle $title mute",
                                tint = if (muted) BroadcastCrimson else MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp).size(24.dp)
                        )
                    }
                    Column {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trailingAction != null) trailingAction()
                    Text(
                        text = if (muted) "MUTED" else "${(volume * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (muted) BroadcastCrimson else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Live VU Meter Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                val meterColor = when {
                    meterLevel > 0.85f -> BroadcastCrimson
                    meterLevel > 0.65f -> ThermalAmber
                    else -> SignalEmerald
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth(meterLevel.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(meterColor)
                )
            }

            Slider(
                value = volume,
                onValueChange = onVolumeChange,
                onValueChangeFinished = onVolumeFinished,
                valueRange = 0f..1.5f
            )
        }
    }
}
