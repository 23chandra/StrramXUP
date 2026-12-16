package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.StudioSettings
import com.example.streaming.AudioMixerEngine
import com.example.streaming.LocalMediaManager
import com.example.streaming.MultiRtmpDispatcher
import com.example.streaming.TargetEndpoint
import com.example.streaming.VideoBroadcastEngine
import com.example.telemetry.SystemTelemetryMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class BroadcastLifecycleState {
    IDLE, LIVE, PAUSED
}

/**
 * Foreground service hosting MediaProjection, Camera/Screen compositing,
 * Audio mixing, Multi-RTMP dispatch, and local MP4 recording so gameplay
 * and background streaming remain uninterrupted.
 */
class BroadcastForegroundService : Service() {
    inner class LocalBinder : Binder() {
        fun getService(): BroadcastForegroundService = this@BroadcastForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var localMediaManager: LocalMediaManager
        private set
    lateinit var telemetryMonitor: SystemTelemetryMonitor
        private set
    lateinit var rtmpDispatcher: MultiRtmpDispatcher
        private set
    lateinit var videoEngine: VideoBroadcastEngine
        private set
    lateinit var audioEngine: AudioMixerEngine
        private set

    private val _broadcastState = MutableStateFlow(BroadcastLifecycleState.IDLE)
    val broadcastState: StateFlow<BroadcastLifecycleState> = _broadcastState.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private var mediaProjection: MediaProjection? = null
    private var timerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        localMediaManager = LocalMediaManager(this)
        telemetryMonitor = SystemTelemetryMonitor(this)
        rtmpDispatcher = MultiRtmpDispatcher()

        videoEngine = VideoBroadcastEngine(
            context = this,
            onVideoFormatReady = { fmt -> localMediaManager.onVideoFormatReady(fmt) },
            onVideoFlvPacket = { pkt, raw, info ->
                rtmpDispatcher.submitPacket(pkt)
                if (raw.isNotEmpty()) {
                    localMediaManager.onEncodedSample(isVideo = true, data = raw, info = info)
                }
            }
        )

        audioEngine = AudioMixerEngine(
            context = this,
            onAacFormatReady = { fmt -> localMediaManager.onAudioFormatReady(fmt) },
            onAacPacket = { pkt, raw, info ->
                rtmpDispatcher.submitPacket(pkt)
                if (!pkt.isHeader && raw.isNotEmpty()) {
                    localMediaManager.onEncodedSample(isVideo = false, data = raw, info = info)
                }
            }
        )

        telemetryMonitor.start(serviceScope)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopBroadcastAndForeground()
            ACTION_TOGGLE_PAUSE -> togglePause()
        }
        return START_NOT_STICKY
    }

    fun startBroadcast(
        settings: StudioSettings,
        endpoints: List<TargetEndpoint>,
        projectionResultCode: Int?,
        projectionData: Intent?,
        startRecording: Boolean
    ) {
        val hasProjection = projectionResultCode != null && projectionData != null
        val notif = buildNotification("Starting live broadcast...", isPaused = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (hasProjection) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIFICATION_ID, notif, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }

        if (hasProjection && mediaProjection == null) {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(projectionResultCode!!, projectionData!!)
        }

        val res = settings.resolutionEnum()
        val fps = settings.fps.toInt().coerceIn(24, 60)
        val bitrateKbps = settings.bitrateKbps.toInt().coerceIn(500, 35000)
        val baseTimeNs = System.nanoTime()

        if (endpoints.isNotEmpty()) {
            rtmpDispatcher.start(
                scope = serviceScope,
                endpoints = endpoints,
                width = res.width,
                height = res.height,
                fps = fps,
                bitrateKbps = bitrateKbps,
                delaySeconds = settings.streamDelaySec.toInt(),
                autoReconnectEnabled = settings.autoReconnect
            )
        }

        videoEngine.start(
            scope = serviceScope,
            resolution = res,
            orientation = settings.orientationEnum(),
            fps = fps,
            bitrateKbps = bitrateKbps,
            codecOption = settings.codecEnum(),
            mediaProjection = mediaProjection,
            baseStartTimeNs = baseTimeNs,
            onBackpressureCheck = { rtmpDispatcher.maxQueueBackpressureRatio() },
            abrEnabled = settings.abrEnabled,
            onFpsBitrateSample = { actualFps, activeKbps ->
                telemetryMonitor.updateEncoderMetrics(
                    fps = actualFps,
                    bitrateKbps = activeKbps,
                    droppedFrames = rtmpDispatcher.aggregateDroppedFrames(),
                    throughputKbps = rtmpDispatcher.aggregateThroughputKbps()
                )
            }
        )

        audioEngine.start(
            scope = serviceScope,
            mediaProjection = mediaProjection,
            baseStartTimeNs = baseTimeNs
        )

        if (startRecording) {
            localMediaManager.startRecording()
        }

        _broadcastState.value = BroadcastLifecycleState.LIVE
        _elapsedSeconds.value = 0L
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive) {
                delay(1000L)
                if (_broadcastState.value == BroadcastLifecycleState.LIVE) {
                    _elapsedSeconds.value += 1L
                }
                val sec = _elapsedSeconds.value
                val formatted = String.format("%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
                val statusText = if (_broadcastState.value == BroadcastLifecycleState.PAUSED) {
                    "Paused • $formatted"
                } else {
                    "LIVE • $formatted • ${rtmpDispatcher.aggregateThroughputKbps()} kbps"
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(statusText, _broadcastState.value == BroadcastLifecycleState.PAUSED))
            }
        }
    }

    fun togglePause() {
        val nextPaused = _broadcastState.value != BroadcastLifecycleState.PAUSED
        videoEngine.renderState = videoEngine.renderState.copy(isPaused = nextPaused)
        audioEngine.privacyMuted = nextPaused || videoEngine.renderState.privacyShieldActive
        _broadcastState.value = if (nextPaused) BroadcastLifecycleState.PAUSED else BroadcastLifecycleState.LIVE
    }

    fun setPrivacyShield(active: Boolean) {
        videoEngine.renderState = videoEngine.renderState.copy(privacyShieldActive = active)
        audioEngine.privacyMuted = active || _broadcastState.value == BroadcastLifecycleState.PAUSED
    }

    fun stopBroadcastAndForeground() {
        timerJob?.cancel()
        timerJob = null
        localMediaManager.stopRecording()
        audioEngine.stop()
        videoEngine.stop()
        rtmpDispatcher.stop()
        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null
        _broadcastState.value = BroadcastLifecycleState.IDLE
        _elapsedSeconds.value = 0L
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Live Broadcast Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing StreamXUP broadcast & screen capture notification"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, isPaused: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BroadcastForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BroadcastForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("StreamXUP Studio")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, if (isPaused) "Resume" else "Pause", pauseIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopBroadcastAndForeground()
        telemetryMonitor.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "streamxup_broadcast_channel"
        const val NOTIFICATION_ID = 4041
        const val ACTION_STOP = "com.example.ACTION_STOP_BROADCAST"
        const val ACTION_TOGGLE_PAUSE = "com.example.ACTION_TOGGLE_PAUSE_BROADCAST"
    }
}
