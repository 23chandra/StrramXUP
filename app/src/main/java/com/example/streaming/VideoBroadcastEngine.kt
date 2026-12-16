package com.example.streaming

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Surface
import com.example.R
import com.example.data.BroadcastScene
import com.example.data.CaptureMode
import com.example.data.OverlayLayer
import com.example.data.OverlayType
import com.example.data.StreamOrientation
import com.example.data.VideoCodecOption
import com.example.data.VideoResolution
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import kotlin.math.abs

data class AnnotationStroke(
    val points: List<Pair<Float, Float>>, // normalized 0..1 coordinates
    val colorArgb: Int,
    val widthDp: Float = 4f
)

data class CompositorRenderState(
    val scene: BroadcastScene = BroadcastScene(),
    val overlays: List<OverlayLayer> = emptyList(),
    val pinnedChatAuthor: String? = null,
    val pinnedChatText: String? = null,
    val guestConnected: Boolean = false,
    val guestName: String = "Guest",
    val annotationStrokes: List<AnnotationStroke> = emptyList(),
    val isPaused: Boolean = false,
    val privacyShieldActive: Boolean = false
)

/**
 * Hardware-accelerated Surface compositor + MediaCodec H.264/HEVC video encoder.
 * Composes CameraX frames, MediaProjection VirtualDisplay screen frames, PiP facecam,
 * Chroma Key green screen replacement, virtual backgrounds, overlays, annotations,
 * pinned chat cards, and pause/privacy slates into a unified hardware-encoded stream.
 */
class VideoBroadcastEngine(
    private val context: Context,
    private val onVideoFormatReady: (MediaFormat) -> Unit,
    private val onVideoFlvPacket: (FlvPacket, ByteArray, MediaCodec.BufferInfo) -> Unit
) {
    @Volatile var renderState = CompositorRenderState()

    private val _currentEncoderFps = MutableStateFlow(0f)
    val currentEncoderFps: StateFlow<Float> = _currentEncoderFps.asStateFlow()

    private val _currentBitrateKbps = MutableStateFlow(0)
    val currentBitrateKbps: StateFlow<Int> = _currentBitrateKbps.asStateFlow()

    @Volatile private var latestCameraBitmap: Bitmap? = null
    @Volatile private var latestScreenBitmap: Bitmap? = null
    @Volatile private var latestComposedBitmap: Bitmap? = null

    private val mediaBitmapCache = HashMap<String, Bitmap>()
    private val bgCache = HashMap<String, Bitmap>()

    private var videoEncoder: MediaCodec? = null
    private var encoderInputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var screenImageReader: ImageReader? = null

    private var renderJob: Job? = null
    private var drainJob: Job? = null

    private var targetWidth = 1280
    private var targetHeight = 720
    private var baseBitrateKbps = 4500
    @Volatile private var activeBitrateKbps = 4500
    @Volatile private var startTimeNs = 0L

    fun updateCameraFrame(bitmap: Bitmap) {
        latestCameraBitmap = bitmap
    }

    fun captureCurrentCompositeBitmap(): Bitmap? {
        val current = latestComposedBitmap ?: latestCameraBitmap ?: latestScreenBitmap ?: return null
        return current.copy(Bitmap.Config.ARGB_8888, false)
    }

    fun start(
        scope: CoroutineScope,
        resolution: VideoResolution,
        orientation: StreamOrientation,
        fps: Int,
        bitrateKbps: Int,
        codecOption: VideoCodecOption,
        mediaProjection: MediaProjection?,
        baseStartTimeNs: Long,
        onBackpressureCheck: () -> Float,
        abrEnabled: Boolean,
        onFpsBitrateSample: (Float, Int) -> Unit
    ) {
        stop()
        startTimeNs = baseStartTimeNs
        val isPortrait = orientation == StreamOrientation.PORTRAIT
        val rawW = if (isPortrait) resolution.height else resolution.width
        val rawH = if (isPortrait) resolution.width else resolution.height
        // Align dimensions to multiples of 16 for hardware MediaCodec compatibility
        targetWidth = (rawW / 16) * 16
        targetHeight = (rawH / 16) * 16
        baseBitrateKbps = bitrateKbps
        activeBitrateKbps = bitrateKbps
        _currentBitrateKbps.value = bitrateKbps

        val mime = selectSupportedMime(codecOption)
        val format = MediaFormat.createVideoFormat(mime, targetWidth, targetHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }

        val codec = MediaCodec.createEncoderByType(mime)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = codec.createInputSurface()
        codec.start()
        videoEncoder = codec
        encoderInputSurface = inputSurface

        // Setup VirtualDisplay -> ImageReader when MediaProjection is available
        if (mediaProjection != null) {
            setupScreenReader(mediaProjection, targetWidth, targetHeight)
        }

        // Drain encoded output buffers
        drainJob = scope.launch(Dispatchers.Default) {
            val info = MediaCodec.BufferInfo()
            var sps: ByteArray? = null
            var pps: ByteArray? = null
            var sequenceSent = false

            while (isActive) {
                val idx = try {
                    codec.dequeueOutputBuffer(info, 15_000)
                } catch (_: Exception) {
                    break
                }
                when {
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        onVideoFormatReady(outFmt)
                        val csd0 = outFmt.getByteBuffer("csd-0")
                        val csd1 = outFmt.getByteBuffer("csd-1")
                        if (csd0 != null && csd1 != null && !sequenceSent) {
                            sps = ByteArray(csd0.remaining()).also { csd0.duplicate().get(it) }
                            pps = ByteArray(csd1.remaining()).also { csd1.duplicate().get(it) }
                            val header = FlvMuxer.createAvcSequenceHeader(sps!!, pps!!, 0L)
                            onVideoFlvPacket(header, ByteArray(0), info)
                            sequenceSent = true
                        }
                    }
                    idx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(idx)
                        if (outBuf != null && info.size > 0) {
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val tsMs = info.presentationTimeUs / 1000L

                            if (isConfig && !sequenceSent) {
                                val cfg = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.get(cfg)
                                // Fallback: parse SPS/PPS if packed in csd-0
                                val parsed = splitSpsPps(cfg)
                                if (parsed != null) {
                                    val header = FlvMuxer.createAvcSequenceHeader(parsed.first, parsed.second, tsMs)
                                    onVideoFlvPacket(header, cfg, info)
                                    sequenceSent = true
                                }
                            } else if (!isConfig) {
                                val raw = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.get(raw)
                                val pkt = FlvMuxer.createAvcFramePacket(
                                    ByteBuffer.wrap(raw),
                                    raw.size,
                                    0,
                                    tsMs,
                                    isKey
                                )
                                onVideoFlvPacket(pkt, raw, info)
                            }
                        }
                        codec.releaseOutputBuffer(idx, false)
                    }
                }
            }
        }

        // Compose loop onto encoderInputSurface + ABR adjustment
        renderJob = scope.launch(Dispatchers.Default) {
            val frameIntervalMs = (1000L / fps.coerceIn(15, 60)).coerceAtLeast(16L)
            var frameCount = 0
            var fpsWindowStart = System.currentTimeMillis()
            var abrLastCheck = System.currentTimeMillis()
            val previewSnapshotBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            val previewCanvas = Canvas(previewSnapshotBitmap)

            while (isActive) {
                val frameStart = System.currentTimeMillis()
                try {
                    drawCompositeFrame(previewCanvas, targetWidth, targetHeight)
                    latestComposedBitmap = previewSnapshotBitmap

                    val canvas = inputSurface.lockHardwareCanvas()
                    try {
                        canvas.drawBitmap(previewSnapshotBitmap, 0f, 0f, null)
                    } finally {
                        inputSurface.unlockCanvasAndPost(canvas)
                    }
                } catch (e: Exception) {
                    Log.w("VideoEngine", "Frame compose error: ${e.message}")
                }

                frameCount++
                val now = System.currentTimeMillis()
                if (now - fpsWindowStart >= 1000L) {
                    val actualFps = (frameCount * 1000f) / (now - fpsWindowStart).coerceAtLeast(1L)
                    _currentEncoderFps.value = actualFps
                    frameCount = 0
                    fpsWindowStart = now
                    onFpsBitrateSample(actualFps, activeBitrateKbps)
                }

                if (abrEnabled && now - abrLastCheck >= 2000L) {
                    abrLastCheck = now
                    adjustBitrateForBackpressure(codec, onBackpressureCheck())
                }

                val elapsed = System.currentTimeMillis() - frameStart
                val sleepMs = (frameIntervalMs - elapsed).coerceAtLeast(2L)
                delay(sleepMs)
            }
        }
    }

    private fun adjustBitrateForBackpressure(codec: MediaCodec, backpressure: Float) {
        val nextKbps = when {
            backpressure > 0.65f -> (activeBitrateKbps * 0.78f).toInt().coerceAtLeast(600)
            backpressure < 0.15f && activeBitrateKbps < baseBitrateKbps ->
                (activeBitrateKbps * 1.12f).toInt().coerceAtMost(baseBitrateKbps)
            else -> activeBitrateKbps
        }
        if (nextKbps != activeBitrateKbps) {
            activeBitrateKbps = nextKbps
            _currentBitrateKbps.value = nextKbps
            try {
                codec.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, nextKbps * 1000)
                })
            } catch (_: Exception) {}
        }
    }

    private fun setupScreenReader(projection: MediaProjection, width: Int, height: Int) {
        try {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader.setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                try {
                    val plane = img.planes[0]
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val bmp = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    bmp.copyPixelsFromBuffer(plane.buffer)
                    latestScreenBitmap = if (rowPadding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, width, height)
                } catch (_: Exception) {
                } finally {
                    img.close()
                }
            }, null)
            screenImageReader = reader
            virtualDisplay = projection.createVirtualDisplay(
                "StreamXUP_Display",
                width,
                height,
                context.resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
        } catch (e: Exception) {
            Log.w("VideoEngine", "VirtualDisplay setup failed: ${e.message}")
        }
    }

    private fun drawCompositeFrame(canvas: Canvas, width: Int, height: Int) {
        val state = renderState
        val scene = state.scene
        val mode = scene.captureModeEnum()

        // Privacy Shield or Live Pause Slate
        if (state.privacyShieldActive || state.isPaused) {
            drawSlate(
                canvas,
                width,
                height,
                title = if (state.privacyShieldActive) "PRIVACY SHIELD ACTIVE" else "STREAM PAUSED",
                subtitle = if (state.privacyShieldActive) "Video & audio temporarily masked" else "Broadcast will resume shortly",
                accentColor = if (state.privacyShieldActive) Color.parseColor("#E11D48") else Color.parseColor("#2563EB")
            )
            return
        }

        // Background / Virtual Background
        canvas.drawColor(Color.parseColor("#0E1116"))
        val bgBitmap = resolveVirtualBackground(scene.virtualBackgroundId)
        if (bgBitmap != null) {
            drawBitmapCenterCrop(canvas, bgBitmap, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        }

        val camBmp = latestCameraBitmap
        val scrBmp = latestScreenBitmap

        when (mode) {
            CaptureMode.CAMERA_FRONT, CaptureMode.CAMERA_BACK -> {
                if (camBmp != null) {
                    val processed = if (scene.chromaKeyEnabled && bgBitmap != null) {
                        applyChromaKey(camBmp, scene.chromaColorHex, scene.chromaSimilarity.toFloat())
                    } else camBmp
                    drawBitmapCenterCrop(canvas, processed, RectF(0f, 0f, width.toFloat(), height.toFloat()))
                } else {
                    drawSlate(canvas, width, height, "CAMERA STANDBY", "Waiting for camera surface", Color.parseColor("#2563EB"))
                }
            }
            CaptureMode.SCREEN_ONLY -> {
                if (scrBmp != null) {
                    drawBitmapCenterFit(canvas, scrBmp, RectF(0f, 0f, width.toFloat(), height.toFloat()))
                } else {
                    drawSlate(canvas, width, height, "SCREEN CAPTURE READY", "Grant screen share to mirror gameplay", Color.parseColor("#10B981"))
                }
            }
            CaptureMode.SCREEN_PLUS_FACECAM -> {
                if (scrBmp != null) {
                    drawBitmapCenterFit(canvas, scrBmp, RectF(0f, 0f, width.toFloat(), height.toFloat()))
                } else {
                    drawSlate(canvas, width, height, "GAMEPLAY + FACECAM", "Screen layer ready", Color.parseColor("#2563EB"))
                }
                if (camBmp != null) {
                    val pipW = (width * scene.pipScale.toFloat()).coerceIn(96f, width * 0.55f)
                    val pipH = pipW * 1.25f
                    val left = (scene.pipX.toFloat() * (width - pipW)).coerceIn(0f, width - pipW)
                    val top = (scene.pipY.toFloat() * (height - pipH)).coerceIn(0f, height - pipH)
                    val pipRect = RectF(left, top, left + pipW, top + pipH)
                    val processed = if (scene.chromaKeyEnabled) {
                        applyChromaKey(camBmp, scene.chromaColorHex, scene.chromaSimilarity.toFloat())
                    } else camBmp
                    drawRoundedPip(canvas, processed, pipRect)
                }
            }
            CaptureMode.GUEST_SPLIT -> {
                val leftRect = RectF(0f, 0f, width / 2f - 4f, height.toFloat())
                val rightRect = RectF(width / 2f + 4f, 0f, width.toFloat(), height.toFloat())
                if (camBmp != null) {
                    drawBitmapCenterCrop(canvas, camBmp, leftRect)
                } else {
                    drawRegionLabel(canvas, leftRect, "HOST CAM")
                }
                if (state.guestConnected) {
                    drawRegionLabel(canvas, rightRect, "${state.guestName.uppercase()}\nCONNECTED")
                } else {
                    drawRegionLabel(canvas, rightRect, "WAITING FOR\nREMOTE GUEST")
                }
            }
        }

        // Screen Annotations
        if (state.annotationStrokes.isNotEmpty()) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (stroke in state.annotationStrokes) {
                if (stroke.points.size < 2) continue
                strokePaint.color = stroke.colorArgb
                strokePaint.strokeWidth = stroke.widthDp * (width / 420f).coerceAtLeast(1.5f)
                val path = Path()
                path.moveTo(stroke.points[0].first * width, stroke.points[0].second * height)
                for (i in 1 until stroke.points.size) {
                    path.lineTo(stroke.points[i].first * width, stroke.points[i].second * height)
                }
                canvas.drawPath(path, strokePaint)
            }
        }

        // Overlays (Logo Watermark, Text, Image, Video, Pinned Chat)
        for (layer in state.overlays) {
            if (!layer.visible) continue
            drawOverlayLayer(canvas, width, height, layer)
        }

        // Pinned Chat Overlay Card
        val pinnedText = state.pinnedChatText
        if (!pinnedText.isNullOrBlank()) {
            drawPinnedChatCard(canvas, width, height, state.pinnedChatAuthor ?: "Viewer", pinnedText)
        }
    }

    private fun drawOverlayLayer(canvas: Canvas, width: Int, height: Int, layer: OverlayLayer) {
        val alpha = (layer.opacity * 255).toInt().coerceIn(0, 255)
        val x = (layer.posX.toFloat() * width).coerceIn(16f, width - 64f)
        val y = (layer.posY.toFloat() * height).coerceIn(16f, height - 48f)

        when (layer.overlayTypeEnum()) {
            OverlayType.TEXT -> {
                val text = layer.textContent.ifBlank { layer.label }
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb((alpha * 0.78f).toInt(), 14, 17, 22)
                }
                val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(alpha, 243, 246, 250)
                    textSize = (width * 0.036f * layer.scale.toFloat() * 2.2f).coerceIn(20f, 64f)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val textW = txtPaint.measureText(text)
                val box = RectF(x, y, (x + textW + 32f).coerceAtMost(width - 16f), y + txtPaint.textSize + 24f)
                canvas.drawRoundRect(box, 12f, 12f, bgPaint)
                canvas.drawText(text, x + 16f, y + txtPaint.textSize + 6f, txtPaint)
            }
            OverlayType.LOGO, OverlayType.IMAGE, OverlayType.VIDEO -> {
                val bmp = resolveOverlayMediaBitmap(layer)
                if (bmp != null) {
                    val targetW = (width * layer.scale.toFloat()).coerceIn(64f, width * 0.6f)
                    val targetH = targetW * (bmp.height.toFloat() / bmp.width.coerceAtLeast(1))
                    val dest = RectF(x, y, (x + targetW).coerceAtMost(width.toFloat()), (y + targetH).coerceAtMost(height.toFloat()))
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.alpha = alpha }
                    canvas.drawBitmap(bmp, null, dest, paint)
                } else {
                    val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(alpha, 37, 99, 235)
                    }
                    val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.WHITE
                        textSize = 24f
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    val badge = "STREAMXUP • ${layer.label}"
                    val w = txtPaint.measureText(badge) + 28f
                    canvas.drawRoundRect(RectF(x, y, x + w, y + 42f), 10f, 10f, pillPaint)
                    canvas.drawText(badge, x + 14f, y + 29f, txtPaint)
                }
            }
            OverlayType.PINNED_CHAT -> Unit
        }
    }

    private fun drawPinnedChatCard(canvas: Canvas, width: Int, height: Int, author: String, message: String) {
        val margin = width * 0.05f
        val boxTop = height * 0.78f
        val box = RectF(margin, boxTop, width - margin, boxTop + height * 0.14f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 18, 24, 34) }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#2563EB")
        }
        canvas.drawRoundRect(box, 18f, 18f, bg)
        canvas.drawRoundRect(box, 18f, 18f, border)

        val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#60A5FA")
            textSize = (height * 0.024f).coerceIn(18f, 34f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val msgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (height * 0.026f).coerceIn(20f, 38f)
        }
        canvas.drawText("PINNED • $author", box.left + 22f, box.top + authorPaint.textSize + 14f, authorPaint)
        canvas.drawText(message.take(64), box.left + 22f, box.top + authorPaint.textSize + msgPaint.textSize + 24f, msgPaint)
    }

    private fun drawSlate(canvas: Canvas, width: Int, height: Int, title: String, subtitle: String, accentColor: Int) {
        canvas.drawColor(Color.parseColor("#0E1116"))
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        canvas.drawCircle(width / 2f, height / 2f - 48f, 14f, accentPaint)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (width * 0.042f).coerceIn(26f, 56f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9BA7B8")
            textSize = (width * 0.026f).coerceIn(18f, 36f)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(title, width / 2f, height / 2f + 12f, titlePaint)
        canvas.drawText(subtitle, width / 2f, height / 2f + 56f, subPaint)
    }

    private fun drawRegionLabel(canvas: Canvas, rect: RectF, text: String) {
        val bg = Paint().apply { color = Color.parseColor("#161B22") }
        canvas.drawRect(rect, bg)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9BA7B8")
            textSize = 26f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val lines = text.split("\n")
        var y = rect.centerY() - ((lines.size - 1) * 18f)
        for (line in lines) {
            canvas.drawText(line, rect.centerX(), y, p)
            y += 36f
        }
    }

    private fun drawRoundedPip(canvas: Canvas, bitmap: Bitmap, rect: RectF) {
        val save = canvas.save()
        val path = Path().apply { addRoundRect(rect, 22f, 22f, Path.Direction.CW) }
        canvas.clipPath(path)
        drawBitmapCenterCrop(canvas, bitmap, rect)
        canvas.restoreToCount(save)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#60A5FA")
        }
        canvas.drawRoundRect(rect, 22f, 22f, border)
    }

    private fun drawBitmapCenterCrop(canvas: Canvas, src: Bitmap, dst: RectF) {
        val scale = maxOf(dst.width() / src.width.coerceAtLeast(1), dst.height() / src.height.coerceAtLeast(1))
        val dx = dst.centerX() - (src.width * scale) / 2f
        val dy = dst.centerY() - (src.height * scale) / 2f
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate(dx, dy)
        }
        val save = canvas.save()
        canvas.clipRect(dst)
        canvas.drawBitmap(src, matrix, null)
        canvas.restoreToCount(save)
    }

    private fun drawBitmapCenterFit(canvas: Canvas, src: Bitmap, dst: RectF) {
        val scale = minOf(dst.width() / src.width.coerceAtLeast(1), dst.height() / src.height.coerceAtLeast(1))
        val dx = dst.centerX() - (src.width * scale) / 2f
        val dy = dst.centerY() - (src.height * scale) / 2f
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate(dx, dy)
        }
        canvas.drawBitmap(src, matrix, null)
    }

    private fun applyChromaKey(src: Bitmap, keyHex: String, similarity: Float): Bitmap {
        val targetColor = try { Color.parseColor(keyHex) } catch (_: Exception) { Color.GREEN }
        val tr = Color.red(targetColor)
        val tg = Color.green(targetColor)
        val tb = Color.blue(targetColor)
        val threshold = (similarity.coerceIn(0.05f, 0.9f) * 255f * 1.4f).toInt()
        // Downscale fast for real-time CPU fallback chroma keying
        val w = (src.width / 2).coerceAtLeast(64)
        val h = (src.height / 2).coerceAtLeast(64)
        val scaled = Bitmap.createScaledBitmap(src, w, h, false)
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val dist = (abs(Color.red(c) - tr) + abs(Color.green(c) - tg) + abs(Color.blue(c) - tb)) / 3
            if (dist < threshold) {
                pixels[i] = Color.TRANSPARENT
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun resolveVirtualBackground(id: String): Bitmap? {
        if (id == "none" || id.isBlank()) return null
        bgCache[id]?.let { return it }
        val bmp = when (id) {
            "minimal_desk" -> BitmapFactory.decodeResource(context.resources, R.drawable.img_bg_minimal_desk)
            "cobalt_studio" -> BitmapFactory.decodeResource(context.resources, R.drawable.img_bg_cobalt_studio)
            else -> try {
                context.contentResolver.openInputStream(Uri.parse(id))?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null }
        }
        if (bmp != null) bgCache[id] = bmp
        return bmp
    }

    private fun resolveOverlayMediaBitmap(layer: OverlayLayer): Bitmap? {
        val uriStr = layer.mediaUri
        if (uriStr.isBlank()) return null
        mediaBitmapCache[uriStr]?.let { return it }
        val bmp = try {
            val uri = Uri.parse(uriStr)
            if (layer.overlayTypeEnum() == OverlayType.VIDEO) {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(context, uri)
                val frame = retriever.getFrameAtTime(0)
                retriever.release()
                frame
            } else {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
        } catch (_: Exception) { null }
        if (bmp != null) mediaBitmapCache[uriStr] = bmp
        return bmp
    }

    private fun selectSupportedMime(option: VideoCodecOption): String =
        option.mimeType

    private fun splitSpsPps(csd: ByteArray): Pair<ByteArray, ByteArray>? {
        // Basic Annex-B split for 2 NALUs (SPS + PPS)
        val markers = mutableListOf<Int>()
        var i = 0
        while (i + 3 < csd.size) {
            if (csd[i] == 0.toByte() && csd[i + 1] == 0.toByte() &&
                ((csd[i + 2] == 0.toByte() && csd[i + 3] == 1.toByte()) || csd[i + 2] == 1.toByte())
            ) {
                markers.add(i)
                i += 3
            } else i++
        }
        return if (markers.size >= 2) {
            val sps = csd.copyOfRange(markers[0], markers[1])
            val pps = csd.copyOfRange(markers[1], csd.size)
            sps to pps
        } else null
    }

    fun stop() {
        renderJob?.cancel()
        renderJob = null
        drainJob?.cancel()
        drainJob = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { screenImageReader?.close() } catch (_: Exception) {}
        screenImageReader = null
        try { encoderInputSurface?.release() } catch (_: Exception) {}
        encoderInputSurface = null
        try { videoEncoder?.stop() } catch (_: Exception) {}
        try { videoEncoder?.release() } catch (_: Exception) {}
        videoEncoder = null
        _currentEncoderFps.value = 0f
    }
}
