package com.example.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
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

enum class ThermalLevel(val label: String) {
    NOMINAL("Nominal"),
    MODERATE("Warm"),
    HIGH("Hot"),
    CRITICAL("Throttling")
}

data class EncoderCapabilityReport(
    val supportedResolutions: List<VideoResolution>,
    val supportsHevc: Boolean,
    val maxSupportedFps: Int,
    val supportsNoiseSuppression: Boolean,
    val supportsEchoCancellation: Boolean,
    val supportsInternalAudioCapture: Boolean
)

data class TelemetrySnapshot(
    val currentFps: Float = 0f,
    val currentBitrateKbps: Int = 0,
    val cpuUsagePercent: Int = 0,
    val ramUsedMb: Int = 0,
    val ramTotalMb: Int = 0,
    val batteryPercent: Int = 100,
    val batteryTempCelsius: Float = 28.0f,
    val charging: Boolean = false,
    val thermalLevel: ThermalLevel = ThermalLevel.NOMINAL,
    val uploadBandwidthKbps: Int = 0,
    val networkLabel: String = "Wi-Fi",
    val networkConnected: Boolean = true,
    val droppedFrames: Long = 0L,
    val liveThroughputKbps: Int = 0
)

class SystemTelemetryMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val _snapshot = MutableStateFlow(TelemetrySnapshot())
    val snapshot: StateFlow<TelemetrySnapshot> = _snapshot.asStateFlow()

    private var monitorJob: Job? = null
    private var lastCpuTimeMs: Long = Process.getElapsedCpuTime()
    private var lastWallTimeMs: Long = SystemClock.elapsedRealtime()

    @Volatile private var reportedFps: Float = 0f
    @Volatile private var reportedBitrateKbps: Int = 0
    @Volatile private var reportedDroppedFrames: Long = 0L
    @Volatile private var reportedThroughputKbps: Int = 0

    fun updateEncoderMetrics(
        fps: Float,
        bitrateKbps: Int,
        droppedFrames: Long,
        throughputKbps: Int
    ) {
        reportedFps = fps
        reportedBitrateKbps = bitrateKbps
        reportedDroppedFrames = droppedFrames
        reportedThroughputKbps = throughputKbps
    }

    fun start(scope: CoroutineScope) {
        if (monitorJob?.isActive == true) return
        lastCpuTimeMs = Process.getElapsedCpuTime()
        lastWallTimeMs = SystemClock.elapsedRealtime()
        monitorJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                _snapshot.value = sampleNow()
                delay(1000L)
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun inspectDeviceCapabilities(): EncoderCapabilityReport {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        var supportsHevc = false
        var maxWidth = 1280
        var maxHeight = 720
        var maxFps = 30

        for (info in codecs) {
            if (!info.isEncoder) continue
            for (type in info.supportedTypes) {
                if (type.equals(VideoCodecOption.HEVC.mimeType, ignoreCase = true)) {
                    supportsHevc = true
                }
                if (type.equals(VideoCodecOption.H264.mimeType, ignoreCase = true)) {
                    val caps = info.getCapabilitiesForType(type).videoCapabilities ?: continue
                    maxWidth = maxOf(maxWidth, caps.supportedWidths.upper)
                    maxHeight = maxOf(maxHeight, caps.supportedHeights.upper)
                    if (caps.isSizeSupported(1920, 1080)) {
                        val range = caps.getSupportedFrameRatesFor(1920, 1080)
                        maxFps = maxOf(maxFps, range.upper.toInt())
                    }
                }
            }
        }

        val supportedResolutions = VideoResolution.entries.filter { res ->
            res.width <= maxWidth && res.height <= maxHeight
        }.ifEmpty { listOf(VideoResolution.RES_360P, VideoResolution.RES_720P) }

        return EncoderCapabilityReport(
            supportedResolutions = supportedResolutions,
            supportsHevc = supportsHevc,
            maxSupportedFps = maxFps.coerceIn(24, 60),
            supportsNoiseSuppression = NoiseSuppressor.isAvailable(),
            supportsEchoCancellation = AcousticEchoCanceler.isAvailable(),
            supportsInternalAudioCapture = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )
    }

    private fun sampleNow(): TelemetrySnapshot {
        // CPU calculation using process CPU time vs wall clock across cores
        val nowCpu = Process.getElapsedCpuTime()
        val nowWall = SystemClock.elapsedRealtime()
        val wallDelta = (nowWall - lastWallTimeMs).coerceAtLeast(1L)
        val cpuDelta = (nowCpu - lastCpuTimeMs).coerceAtLeast(0L)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuPct = ((cpuDelta.toFloat() / (wallDelta * cores)) * 100f).toInt().coerceIn(1, 100)
        lastCpuTimeMs = nowCpu
        lastWallTimeMs = nowWall

        // RAM
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).toInt()
        val availMb = (memInfo.availMem / (1024L * 1024L)).toInt()
        val usedMb = (totalMb - availMb).coerceAtLeast(0)

        // Battery & Temperature
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val batteryPct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 280) ?: 280
        val tempC = tempTenths / 10f
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        // Thermal
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.NOMINAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.HIGH
                else -> ThermalLevel.CRITICAL
            }
        } else {
            when {
                tempC >= 45f -> ThermalLevel.CRITICAL
                tempC >= 41f -> ThermalLevel.HIGH
                tempC >= 37f -> ThermalLevel.MODERATE
                else -> ThermalLevel.NOMINAL
            }
        }

        // Network
        val activeNetwork = connectivityManager.activeNetwork
        val netCaps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
        val connected = netCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val upKbps = netCaps?.linkUpstreamBandwidthKbps?.coerceAtLeast(0) ?: 0
        val netLabel = when {
            !connected -> "Offline"
            netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "5G/LTE"
            netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            else -> "Network"
        }

        return TelemetrySnapshot(
            currentFps = reportedFps,
            currentBitrateKbps = reportedBitrateKbps,
            cpuUsagePercent = cpuPct,
            ramUsedMb = usedMb,
            ramTotalMb = totalMb,
            batteryPercent = batteryPct,
            batteryTempCelsius = tempC,
            charging = charging,
            thermalLevel = thermal,
            uploadBandwidthKbps = upKbps,
            networkLabel = netLabel,
            networkConnected = connected,
            droppedFrames = reportedDroppedFrames,
            liveThroughputKbps = reportedThroughputKbps
        )
    }
}
