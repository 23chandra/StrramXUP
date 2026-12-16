package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class StreamPlatform(val displayName: String, val defaultRtmpUrl: String) {
    YOUTUBE("YouTube Live", "rtmp://a.rtmp.youtube.com/live2"),
    FACEBOOK("Facebook Live", "rtmps://live-api-s.facebook.com:443/rtmp/"),
    TWITCH("Twitch", "rtmp://live.twitch.tv/app/"),
    CUSTOM_RTMP("Custom RTMP", "rtmp://")
}

enum class CaptureMode(val label: String) {
    CAMERA_FRONT("Front Cam"),
    CAMERA_BACK("Back Cam"),
    SCREEN_ONLY("Screen / Game"),
    SCREEN_PLUS_FACECAM("Screen + Facecam PiP"),
    GUEST_SPLIT("Remote Guest Split")
}

enum class OverlayType(val label: String) {
    LOGO("Logo Watermark"),
    TEXT("Text Banner"),
    IMAGE("Image Overlay"),
    VIDEO("Video Loop"),
    PINNED_CHAT("Pinned Chat")
}

enum class ScheduleStatus {
    UPCOMING, LIVE, COMPLETED, CANCELLED
}

enum class VideoResolution(val label: String, val width: Int, val height: Int, val recommendedKbps: Int) {
    RES_360P("360p", 640, 360, 1000),
    RES_480P("480p", 854, 480, 1800),
    RES_720P("720p", 1280, 720, 3500),
    RES_1080P("1080p", 1920, 1080, 6000),
    RES_4K("4K", 3840, 2160, 18000);

    companion object {
        fun fromLabel(raw: String): VideoResolution =
            entries.firstOrNull { it.label == raw } ?: RES_1080P
    }
}

enum class VideoCodecOption(val mimeType: String, val label: String) {
    H264("video/avc", "H.264 (AVC)"),
    HEVC("video/hevc", "H.265 (HEVC)")
}

enum class StreamOrientation(val label: String) {
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
    AUTO("Auto")
}

enum class GuestRoomStatus {
    OPEN, ACTIVE, ENDED
}

@Keep
@IgnoreExtraProperties
data class StreamDestination(
    @DocumentId val id: String = "",
    val userId: String = "",
    val platform: String = StreamPlatform.YOUTUBE.name,
    val label: String = "YouTube Live",
    val rtmpUrl: String = StreamPlatform.YOUTUBE.defaultRtmpUrl,
    val enabled: Boolean = false,
    val streamKeyAlias: String = "",
    val hasStoredKey: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun platformEnum(): StreamPlatform =
        StreamPlatform.entries.firstOrNull { it.name == platform } ?: StreamPlatform.CUSTOM_RTMP
}

@Keep
@IgnoreExtraProperties
data class BroadcastScene(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "Main Camera",
    val captureMode: String = CaptureMode.CAMERA_FRONT.name,
    val pipX: Double = 0.70,
    val pipY: Double = 0.12,
    val pipScale: Double = 0.26,
    val chromaKeyEnabled: Boolean = false,
    val chromaColorHex: String = "#00C853",
    val chromaSimilarity: Double = 0.35,
    val chromaSmoothness: Double = 0.15,
    val virtualBackgroundId: String = "none",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun captureModeEnum(): CaptureMode =
        CaptureMode.entries.firstOrNull { it.name == captureMode } ?: CaptureMode.CAMERA_FRONT
}

@Keep
@IgnoreExtraProperties
data class OverlayLayer(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sceneId: String = "",
    val overlayType: String = OverlayType.LOGO.name,
    val label: String = "Studio Watermark",
    val textContent: String = "",
    val mediaUri: String = "",
    val posX: Double = 0.08,
    val posY: Double = 0.08,
    val scale: Double = 0.28,
    val opacity: Double = 0.92,
    val visible: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun overlayTypeEnum(): OverlayType =
        OverlayType.entries.firstOrNull { it.name == overlayType } ?: OverlayType.LOGO
}

@Keep
@IgnoreExtraProperties
data class ScheduledStream(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val platformSummary: String = "YouTube",
    val scheduledEpochMs: Long = 0L,
    val notifyMinutesBefore: Long = 15L,
    val status: String = ScheduleStatus.UPCOMING.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun statusEnum(): ScheduleStatus =
        ScheduleStatus.entries.firstOrNull { it.name == status } ?: ScheduleStatus.UPCOMING
}

@Keep
@IgnoreExtraProperties
data class StreamSessionAnalytics(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "Live Broadcast",
    val platforms: List<String> = emptyList(),
    val durationSeconds: Long = 0L,
    val avgFps: Double = 0.0,
    val peakBitrateKbps: Long = 0L,
    val droppedFrames: Long = 0L,
    val peakViewers: Long = 0L,
    val peakTempCelsius: Double = 0.0,
    val batteryDeltaPercent: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StudioSettings(
    @DocumentId val id: String = "default",
    val userId: String = "",
    val resolution: String = VideoResolution.RES_1080P.label,
    val fps: Long = 30L,
    val videoCodec: String = VideoCodecOption.H264.name,
    val bitrateKbps: Long = 6000L,
    val abrEnabled: Boolean = true,
    val autoReconnect: Boolean = true,
    val streamDelaySec: Long = 0L,
    val orientation: String = StreamOrientation.PORTRAIT.name,
    val micVolume: Double = 0.90,
    val systemAudioVolume: Double = 0.85,
    val bgmVolume: Double = 0.25,
    val masterVolume: Double = 1.0,
    val noiseCancellation: Boolean = true,
    val echoCancellation: Boolean = true,
    val darkTheme: Boolean = true,
    val privacyBlurPreview: Boolean = false,
    val twitchChannel: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolutionEnum(): VideoResolution = VideoResolution.fromLabel(resolution)
    fun codecEnum(): VideoCodecOption =
        VideoCodecOption.entries.firstOrNull { it.name == videoCodec } ?: VideoCodecOption.H264
    fun orientationEnum(): StreamOrientation =
        StreamOrientation.entries.firstOrNull { it.name == orientation } ?: StreamOrientation.PORTRAIT
}

@Keep
@IgnoreExtraProperties
data class GuestRoom(
    @DocumentId val id: String = "",
    val hostUid: String = "",
    val hostName: String = "",
    val roomCode: String = "",
    val status: String = GuestRoomStatus.OPEN.name,
    val guestUid: String? = null,
    val guestName: String? = null,
    val guestAudioMuted: Boolean = false,
    val guestVideoEnabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun statusEnum(): GuestRoomStatus =
        GuestRoomStatus.entries.firstOrNull { it.name == status } ?: GuestRoomStatus.OPEN
}
