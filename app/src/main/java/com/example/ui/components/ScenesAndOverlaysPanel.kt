package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.BroadcastScene
import com.example.data.CaptureMode
import com.example.data.OverlayLayer
import com.example.data.OverlayType

@Composable
fun ScenesAndOverlaysPanel(
    scenes: List<BroadcastScene>,
    activeScene: BroadcastScene,
    overlays: List<OverlayLayer>,
    onSelectScene: (String) -> Unit,
    onCreateScene: (String, CaptureMode) -> Unit,
    onUpdateMode: (CaptureMode) -> Unit,
    onUpdateChroma: (Boolean, String, Float, Float, String) -> Unit,
    onSaveOverlay: (OverlayLayer) -> Unit,
    onDeleteOverlay: (String) -> Unit
) {
    var showAddSceneDialog by remember { mutableStateOf(false) }
    var showAddTextOverlayDialog by remember { mutableStateOf(false) }
    var pendingMediaOverlayType by remember { mutableStateOf<OverlayType?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val type = pendingMediaOverlayType ?: OverlayType.IMAGE
            onSaveOverlay(
                OverlayLayer(
                    sceneId = activeScene.id.ifBlank { "global" },
                    overlayType = type.name,
                    label = type.label,
                    mediaUri = uri.toString(),
                    posX = if (type == OverlayType.LOGO) 0.06 else 0.15,
                    posY = if (type == OverlayType.LOGO) 0.06 else 0.25,
                    scale = if (type == OverlayType.LOGO) 0.22 else 0.45
                )
            )
        }
        pendingMediaOverlayType = null
    }

    val bgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onUpdateChroma(
                activeScene.chromaKeyEnabled,
                activeScene.chromaColorHex,
                activeScene.chromaSimilarity.toFloat(),
                activeScene.chromaSmoothness.toFloat(),
                uri.toString()
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Scene Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Scenes", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(
                onClick = { showAddSceneDialog = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.height(48.dp)
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("New Scene")
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(scenes, key = { it.id }) { scene ->
                val selected = scene.id == activeScene.id
                Surface(
                    onClick = { onSelectScene(scene.id) },
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    modifier = Modifier.height(56.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = scene.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = scene.captureModeEnum().label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Capture Source for Active Scene
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Capture Source", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CaptureMode.entries) { mode ->
                        FilterChip(
                            selected = activeScene.captureModeEnum() == mode,
                            onClick = { onUpdateMode(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.height(48.dp)
                        )
                    }
                }
            }
        }

        // Green Screen (Chroma Key) & Virtual Background
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Green Screen & Virtual Background", style = MaterialTheme.typography.titleSmall)
                        Text("Chroma key color cutout + studio backdrop", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = activeScene.chromaKeyEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateChroma(
                                enabled,
                                activeScene.chromaColorHex,
                                activeScene.chromaSimilarity.toFloat(),
                                activeScene.chromaSmoothness.toFloat(),
                                activeScene.virtualBackgroundId
                            )
                        }
                    )
                }

                if (activeScene.chromaKeyEnabled) {
                    Text(
                        "Sensitivity: ${(activeScene.chromaSimilarity * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = activeScene.chromaSimilarity.toFloat(),
                        onValueChange = { sim ->
                            onUpdateChroma(
                                true,
                                activeScene.chromaColorHex,
                                sim,
                                activeScene.chromaSmoothness.toFloat(),
                                activeScene.virtualBackgroundId
                            )
                        },
                        valueRange = 0.05f..0.85f
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val bgs = listOf("none" to "None", "minimal_desk" to "Minimal Desk", "cobalt_studio" to "Cobalt Grid")
                    items(bgs) { (id, label) ->
                        FilterChip(
                            selected = activeScene.virtualBackgroundId == id,
                            onClick = {
                                onUpdateChroma(
                                    activeScene.chromaKeyEnabled,
                                    activeScene.chromaColorHex,
                                    activeScene.chromaSimilarity.toFloat(),
                                    activeScene.chromaSmoothness.toFloat(),
                                    id
                                )
                            },
                            label = { Text(label) },
                            modifier = Modifier.height(48.dp)
                        )
                    }
                    item {
                        OutlinedButton(
                            onClick = {
                                bgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Custom BG")
                        }
                    }
                }
            }
        }

        // Custom Overlays (Watermark, Text, Image, Video)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Scene Overlays", style = MaterialTheme.typography.titleSmall)
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        OutlinedButton(onClick = { showAddTextOverlayDialog = true }, modifier = Modifier.height(48.dp)) {
                            Icon(Icons.Outlined.TextFields, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Text")
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = {
                                pendingMediaOverlayType = OverlayType.LOGO
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Watermark")
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = {
                                pendingMediaOverlayType = OverlayType.IMAGE
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Image")
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = {
                                pendingMediaOverlayType = OverlayType.VIDEO
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Outlined.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Video")
                        }
                    }
                }

                val sceneOverlays = overlays.filter { it.sceneId == activeScene.id || it.sceneId == "global" }
                if (sceneOverlays.isEmpty()) {
                    Text(
                        "No overlays on this scene yet. Add a watermark, text banner, image, or video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    sceneOverlays.forEach { layer ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(layer.label, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        if (layer.overlayTypeEnum() == OverlayType.TEXT) layer.textContent else layer.overlayTypeEnum().label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row {
                                    IconButton(onClick = { onSaveOverlay(layer.copy(visible = !layer.visible)) }) {
                                        Icon(
                                            imageVector = if (layer.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                            contentDescription = "Toggle overlay visibility",
                                            tint = if (layer.visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onDeleteOverlay(layer.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete overlay")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSceneDialog) {
        var name by remember { mutableStateOf("") }
        var mode by remember { mutableStateOf(CaptureMode.CAMERA_FRONT) }
        AlertDialog(
            onDismissRequest = { showAddSceneDialog = false },
            title = { Text("Create Studio Scene") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Scene Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CaptureMode.entries) { m ->
                            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onCreateScene(name.ifBlank { "Custom Scene" }, mode)
                    showAddSceneDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showAddSceneDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddTextOverlayDialog) {
        var label by remember { mutableStateOf("Lower Third") }
        var text by remember { mutableStateOf("LIVE NOW • FOLLOW & SUBSCRIBE") }
        AlertDialog(
            onDismissRequest = { showAddTextOverlayDialog = false },
            title = { Text("Add Text Overlay") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Label") }, singleLine = true)
                    OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Banner Text") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSaveOverlay(
                        OverlayLayer(
                            sceneId = activeScene.id.ifBlank { "global" },
                            overlayType = OverlayType.TEXT.name,
                            label = label,
                            textContent = text,
                            posX = 0.06,
                            posY = 0.80,
                            scale = 0.35
                        )
                    )
                    showAddTextOverlayDialog = false
                }) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddTextOverlayDialog = false }) { Text("Cancel") }
            }
        )
    }
}
