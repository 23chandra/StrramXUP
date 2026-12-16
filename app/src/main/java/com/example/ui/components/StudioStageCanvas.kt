package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.MotionEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.chat.LiveChatMessage
import com.example.data.BroadcastScene
import com.example.data.CaptureMode
import com.example.data.OverlayLayer
import com.example.data.OverlayType
import com.example.data.StreamOrientation
import com.example.service.BroadcastLifecycleState
import com.example.streaming.AnnotationStroke
import com.example.telemetry.TelemetrySnapshot
import com.example.telemetry.ThermalLevel
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.ThermalAmber
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Composable
fun StudioStageCanvas(
    scene: BroadcastScene,
    overlays: List<OverlayLayer>,
    pinnedChat: LiveChatMessage?,
    broadcastState: BroadcastLifecycleState,
    elapsedSeconds: Long,
    telemetry: TelemetrySnapshot,
    isRecording: Boolean,
    privacyShield: Boolean,
    privacyBlurPreview: Boolean,
    orientation: StreamOrientation,
    cameraZoom: Float,
    torchEnabled: Boolean,
    annotationEnabled: Boolean,
    annotationColor: Int,
    annotationStrokes: List<AnnotationStroke>,
    onAttachCamera: (androidx.camera.core.Camera?) -> Unit,
    onCameraFrame: (Bitmap) -> Unit,
    onFlipCamera: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onToggleTorch: () -> Unit,
    onToggleOrientation: () -> Unit,
    onUpdatePip: (Float, Float, Float) -> Unit,
    onGoLiveClick: () -> Unit,
    onStopLiveClick: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleRecording: () -> Unit,
    onSaveReplay: () -> Unit,
    onCaptureScreenshot: () -> Unit,
    onTogglePrivacyShield: () -> Unit,
    onToggleAnnotationMode: () -> Unit,
    onAnnotationColor: (Int) -> Unit,
    onAddStroke: (List<Pair<Float, Float>>) -> Unit,
    onUndoStroke: () -> Unit,
    onClearAnnotations: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val hasCameraPermission = remember(context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
    val mode = scene.captureModeEnum()
    val aspect = if (orientation == StreamOrientation.PORTRAIT) 9f / 11f else 16f / 9f
    val currentStrokePoints = remember { mutableStateListOf<Pair<Float, Float>>() }
    var showZoomSlider by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Telemetry HUD Strip
        TelemetryHudStrip(
            broadcastState = broadcastState,
            elapsedSeconds = elapsedSeconds,
            telemetry = telemetry
        )

        // Stage Preview Viewport
        Surface(
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(
                width = if (broadcastState == BroadcastLifecycleState.LIVE) 1.5.dp else 1.dp,
                color = if (broadcastState == BroadcastLifecycleState.LIVE) BroadcastCrimson else MaterialTheme.colorScheme.outline
            ),
            color = Color(0xFF0A0D12),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect.coerceIn(0.75f, 1.8f))
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (privacyBlurPreview) Modifier.blur(18.dp) else Modifier)
            ) {
                val stageW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val stageH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                // Virtual background preview layer
                if (scene.virtualBackgroundId == "minimal_desk") {
                    Image(
                        painter = painterResource(id = R.drawable.img_bg_minimal_desk),
                        contentDescription = "Virtual studio desk background",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (scene.virtualBackgroundId == "cobalt_studio") {
                    Image(
                        painter = painterResource(id = R.drawable.img_bg_cobalt_studio),
                        contentDescription = "Cobalt geometric studio background",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Active capture mode content
                when (mode) {
                    CaptureMode.CAMERA_FRONT, CaptureMode.CAMERA_BACK -> {
                        if (hasCameraPermission) {
                            CameraXStagePreview(
                                useFront = mode == CaptureMode.CAMERA_FRONT,
                                onAttachCamera = onAttachCamera,
                                onFrame = onCameraFrame,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            StagePlaceholderBanner(
                                title = "Camera Permission Required",
                                subtitle = "Tap Go Live or grant Camera permission to preview"
                            )
                        }
                    }
                    CaptureMode.SCREEN_ONLY -> {
                        StagePlaceholderBanner(
                            title = "Mobile Screen / Game Capture",
                            subtitle = if (broadcastState == BroadcastLifecycleState.LIVE) {
                                "Mirroring device display via MediaProjection"
                            } else {
                                "Tap Go Live to share screen or launch gameplay"
                            }
                        )
                    }
                    CaptureMode.SCREEN_PLUS_FACECAM -> {
                        StagePlaceholderBanner(
                            title = "Gameplay + Facecam PiP",
                            subtitle = "Drag the corner facecam window to reposition"
                        )
                        // Draggable Facecam PiP
                        var pipX by remember(scene.id, scene.pipX) { mutableStateOf(scene.pipX.toFloat()) }
                        var pipY by remember(scene.id, scene.pipY) { mutableStateOf(scene.pipY.toFloat()) }
                        val pipW = (maxWidth * scene.pipScale.toFloat().coerceIn(0.18f, 0.45f))
                        val pipH = pipW * 1.25f

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                            color = Color.Black,
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (pipX * (stageW - pipW.toPx())).roundToInt(),
                                        (pipY * (stageH - pipH.toPx())).roundToInt()
                                    )
                                }
                                .size(pipW, pipH)
                                .pointerInput(scene.id) {
                                    detectDragGestures(
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            pipX = (pipX + dragAmount.x / stageW).coerceIn(0f, 1f)
                                            pipY = (pipY + dragAmount.y / stageH).coerceIn(0f, 1f)
                                        },
                                        onDragEnd = {
                                            onUpdatePip(pipX, pipY, scene.pipScale.toFloat())
                                        }
                                    )
                                }
                        ) {
                            if (hasCameraPermission) {
                                CameraXStagePreview(
                                    useFront = true,
                                    onAttachCamera = onAttachCamera,
                                    onFrame = onCameraFrame,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("FACECAM", style = MaterialTheme.typography.labelSmall, color = Color.White)
                                }
                            }
                        }
                    }
                    CaptureMode.GUEST_SPLIT -> {
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                if (hasCameraPermission) {
                                    CameraXStagePreview(
                                        useFront = true,
                                        onAttachCamera = onAttachCamera,
                                        onFrame = onCameraFrame,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    StagePlaceholderBanner("Host Cam", "Grant camera access")
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                                    .background(Color(0xFF141922)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "GUEST SLOT\n(Live Chat > Remote Guest)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFF9BA7B8)
                                )
                            }
                        }
                    }
                }

                // Visible Overlays Preview
                overlays.filter { it.visible }.forEach { layer ->
                    val ox = maxWidth * layer.posX.toFloat().coerceIn(0.02f, 0.72f)
                    val oy = maxHeight * layer.posY.toFloat().coerceIn(0.02f, 0.82f)
                    Surface(
                        color = Color(0xCC0E1116),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                        modifier = Modifier.offset(x = ox, y = oy)
                    ) {
                        Text(
                            text = if (layer.overlayTypeEnum() == OverlayType.TEXT) {
                                layer.textContent.ifBlank { layer.label }
                            } else {
                                "${layer.overlayTypeEnum().label}: ${layer.label}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Pinned Chat Overlay Preview
                if (pinnedChat != null) {
                    Surface(
                        color = Color(0xDD141A24),
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = "PINNED • ${pinnedChat.author}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = pinnedChat.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White
                            )
                        }
                    }
                }

                // Screen Annotation Canvas
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (annotationEnabled) {
                                Modifier.pointerInput(annotationColor) {
                                    detectDragGestures(
                                        onDragStart = { offset ->
                                            currentStrokePoints.clear()
                                            currentStrokePoints.add((offset.x / stageW) to (offset.y / stageH))
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            val pt = change.position
                                            currentStrokePoints.add(
                                                (pt.x / stageW).coerceIn(0f, 1f) to (pt.y / stageH).coerceIn(0f, 1f)
                                            )
                                        },
                                        onDragEnd = {
                                            onAddStroke(currentStrokePoints.toList())
                                            currentStrokePoints.clear()
                                        }
                                    )
                                }
                            } else Modifier
                        )
                ) {
                    val drawStroke: (List<Pair<Float, Float>>, Color) -> Unit = { pts, col ->
                        if (pts.size >= 2) {
                            val path = Path().apply {
                                moveTo(pts[0].first * size.width, pts[0].second * size.height)
                                for (i in 1 until pts.size) {
                                    lineTo(pts[i].first * size.width, pts[i].second * size.height)
                                }
                            }
                            drawPath(
                                path = path,
                                color = col,
                                style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                    annotationStrokes.forEach { s -> drawStroke(s.points, Color(s.colorArgb)) }
                    if (currentStrokePoints.isNotEmpty()) {
                        drawStroke(currentStrokePoints, Color(annotationColor))
                    }
                }

                // Privacy Shield / Live Pause Overlay
                if (privacyShield || broadcastState == BroadcastLifecycleState.PAUSED) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xEE0E1116)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = if (privacyShield) Icons.Outlined.Shield else Icons.Filled.Pause,
                                contentDescription = "Stream Slate",
                                tint = if (privacyShield) BroadcastCrimson else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = if (privacyShield) "PRIVACY SHIELD ACTIVE" else "BROADCAST PAUSED",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            Text(
                                text = if (privacyShield) "Video & mic masked for viewers" else "RTMP connections held open",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF9BA7B8)
                            )
                        }
                    }
                }

                // Top-right Camera & Chroma Chips
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (scene.chromaKeyEnabled) {
                        Surface(
                            color = SignalEmerald.copy(alpha = 0.88f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "CHROMA",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (mode == CaptureMode.CAMERA_FRONT || mode == CaptureMode.CAMERA_BACK || mode == CaptureMode.SCREEN_PLUS_FACECAM) {
                        Surface(
                            color = Color(0xAA0E1116),
                            shape = CircleShape
                        ) {
                            IconButton(onClick = onFlipCamera) {
                                Icon(
                                    imageVector = Icons.Filled.Cameraswitch,
                                    contentDescription = "Flip Camera",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Surface(
                            color = Color(0xAA0E1116),
                            shape = CircleShape
                        ) {
                            IconButton(onClick = onToggleTorch) {
                                Icon(
                                    imageVector = if (torchEnabled) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                                    contentDescription = "Toggle Flash",
                                    tint = if (torchEnabled) ThermalAmber else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Surface(
                            color = Color(0xAA0E1116),
                            shape = CircleShape
                        ) {
                            IconButton(onClick = { showZoomSlider = !showZoomSlider }) {
                                Text(
                                    text = "${String.format("%.1f", cameraZoom)}x",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                // Camera Zoom Slider overlay
                if (showZoomSlider) {
                    Surface(
                        color = Color(0xCC0E1116),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 24.dp, vertical = 12.dp)
                            .fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Text("ZOOM", style = MaterialTheme.typography.labelSmall, color = Color.White)
                            Slider(
                                value = cameraZoom,
                                onValueChange = onZoomChange,
                                valueRange = 1f..6f,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                            Text("${String.format("%.1f", cameraZoom)}x", style = MaterialTheme.typography.labelSmall, color = Color.White)
                        }
                    }
                }
            }
        }

        // Annotation Toolbar when active
        AnimatedVisibility(visible = annotationEnabled) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Annotate:", style = MaterialTheme.typography.labelMedium)
                        listOf(0xFFE11D48.toInt(), 0xFF2563EB.toInt(), 0xFF10B981.toInt(), 0xFFF59E0B.toInt()).forEach { col ->
                            Surface(
                                onClick = { onAnnotationColor(col) },
                                shape = CircleShape,
                                color = Color(col),
                                modifier = Modifier
                                    .size(48.dp)
                                    .padding(12.dp)
                                    .then(
                                        if (annotationColor == col) Modifier.border(2.dp, Color.White, CircleShape)
                                        else Modifier
                                    )
                            ) {}
                        }
                    }
                    Row {
                        IconButton(onClick = onUndoStroke) {
                            Icon(Icons.Outlined.Undo, contentDescription = "Undo annotation")
                        }
                        IconButton(onClick = onClearAnnotations) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Clear annotations")
                        }
                    }
                }
            }
        }

        // Quick Action Dock
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            item {
                if (broadcastState == BroadcastLifecycleState.IDLE) {
                    Button(
                        onClick = onGoLiveClick,
                        colors = ButtonDefaults.buttonColors(containerColor = BroadcastCrimson, contentColor = Color.White),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.height(48.dp).testTag("go_live_button")
                    ) {
                        Icon(Icons.Filled.FiberManualRecord, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Go Live", style = MaterialTheme.typography.titleSmall)
                    }
                } else {
                    Button(
                        onClick = onStopLiveClick,
                        colors = ButtonDefaults.buttonColors(containerColor = BroadcastCrimson, contentColor = Color.White),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.height(48.dp).testTag("stop_live_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("End Stream", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            if (broadcastState != BroadcastLifecycleState.IDLE) {
                item {
                    DockToggleButton(
                        label = if (broadcastState == BroadcastLifecycleState.PAUSED) "Resume" else "Pause",
                        icon = if (broadcastState == BroadcastLifecycleState.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        active = broadcastState == BroadcastLifecycleState.PAUSED,
                        onClick = onTogglePause
                    )
                }
            }
            item {
                DockToggleButton(
                    label = if (isRecording) "Stop Rec" else "Record",
                    icon = Icons.Outlined.RadioButtonChecked,
                    active = isRecording,
                    activeColor = BroadcastCrimson,
                    onClick = onToggleRecording
                )
            }
            item {
                DockToggleButton(
                    label = "Replay 20s",
                    icon = Icons.Outlined.History,
                    active = false,
                    onClick = onSaveReplay
                )
            }
            item {
                DockToggleButton(
                    label = "Shot",
                    icon = Icons.Outlined.CameraAlt,
                    active = false,
                    onClick = onCaptureScreenshot
                )
            }
            item {
                DockToggleButton(
                    label = "Privacy",
                    icon = Icons.Outlined.Shield,
                    active = privacyShield,
                    activeColor = BroadcastCrimson,
                    onClick = onTogglePrivacyShield
                )
            }
            item {
                DockToggleButton(
                    label = "Draw",
                    icon = Icons.Outlined.Draw,
                    active = annotationEnabled,
                    onClick = onToggleAnnotationMode
                )
            }
            item {
                DockToggleButton(
                    label = orientation.label,
                    icon = Icons.Outlined.ScreenRotation,
                    active = orientation == StreamOrientation.LANDSCAPE,
                    onClick = onToggleOrientation
                )
            }
        }
    }
}

@Composable
private fun DockToggleButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (active) activeColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (active) activeColor else MaterialTheme.colorScheme.outline),
        modifier = Modifier.height(48.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) activeColor else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) activeColor else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TelemetryHudStrip(
    broadcastState: BroadcastLifecycleState,
    elapsedSeconds: Long,
    telemetry: TelemetrySnapshot
) {
    val timerText = String.format("%02d:%02d:%02d", elapsedSeconds / 3600, (elapsedSeconds % 3600) / 60, elapsedSeconds % 60)
    val statusColor = when (broadcastState) {
        BroadcastLifecycleState.LIVE -> BroadcastCrimson
        BroadcastLifecycleState.PAUSED -> ThermalAmber
        BroadcastLifecycleState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val thermalColor = when (telemetry.thermalLevel) {
        ThermalLevel.NOMINAL -> SignalEmerald
        ThermalLevel.MODERATE -> ThermalAmber
        ThermalLevel.HIGH, ThermalLevel.CRITICAL -> BroadcastCrimson
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor))
                Text(
                    text = if (broadcastState == BroadcastLifecycleState.LIVE) "LIVE $timerText"
                    else if (broadcastState == BroadcastLifecycleState.PAUSED) "PAUSED $timerText"
                    else "STANDBY",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = "${telemetry.currentFps.roundToInt()} FPS • ${telemetry.liveThroughputKbps} kbps",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "CPU ${telemetry.cpuUsagePercent}% • ${telemetry.batteryPercent}% ${String.format("%.0f", telemetry.batteryTempCelsius)}°C",
                style = MaterialTheme.typography.labelSmall,
                color = thermalColor
            )
        }
    }
}

@Composable
private fun StagePlaceholderBanner(title: String, subtitle: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9BA7B8))
        }
    }
}

@Composable
private fun CameraXStagePreview(
    useFront: Boolean,
    onAttachCamera: (androidx.camera.core.Camera?) -> Unit,
    onFrame: (Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(useFront, lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            val provider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                try {
                    val bmp = imageProxy.toBitmap()
                    val rot = imageProxy.imageInfo.rotationDegrees
                    val finalBmp = if (rot != 0 || useFront) {
                        val m = Matrix().apply {
                            if (rot != 0) postRotate(rot.toFloat())
                            if (useFront) postScale(-1f, 1f)
                        }
                        Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, false)
                    } else bmp
                    onFrame(finalBmp)
                } catch (_: Exception) {
                } finally {
                    imageProxy.close()
                }
            }
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try {
                provider.unbindAll()
                val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                onAttachCamera(cam)
                previewView.setOnTouchListener { v, event ->
                    if (event.action == MotionEvent.ACTION_UP) {
                        val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                        cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                        v.performClick()
                    }
                    true
                }
            } catch (_: Exception) {}
        }
        cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))
        onDispose {
            onAttachCamera(null)
            try {
                cameraProviderFuture.get().unbindAll()
            } catch (_: Exception) {}
        }
    }

    AndroidView(factory = { previewView }, modifier = modifier)
}
