package com.example.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.camera.core.Camera
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chat.ChatConnectionState
import com.example.chat.LiveChatManager
import com.example.chat.LiveChatMessage
import com.example.data.BroadcastScene
import com.example.data.CaptureMode
import com.example.data.GuestRoom
import com.example.data.GuestRoomStatus
import com.example.data.OverlayLayer
import com.example.data.OverlayType
import com.example.data.ScheduleStatus
import com.example.data.ScheduledStream
import com.example.data.StreamDestination
import com.example.data.StreamOrientation
import com.example.data.StreamPlatform
import com.example.data.StreamSessionAnalytics
import com.example.data.StudioRepository
import com.example.data.StudioSettings
import com.example.data.VideoCodecOption
import com.example.data.VideoResolution
import com.example.notifications.ScheduleReminderScheduler
import com.example.security.EncryptedKeyVault
import com.example.service.BroadcastForegroundService
import com.example.service.BroadcastLifecycleState
import com.example.streaming.AnnotationStroke
import com.example.streaming.AudioMeterState
import com.example.streaming.AudioMixConfig
import com.example.streaming.CompositorRenderState
import com.example.streaming.DestinationRuntimeStatus
import com.example.streaming.LocalMediaItem
import com.example.streaming.LocalMediaManager
import com.example.streaming.TargetEndpoint
import com.example.telemetry.EncoderCapabilityReport
import com.example.telemetry.SystemTelemetryMonitor
import com.example.telemetry.TelemetrySnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class StudioTab(val label: String) {
    SCENES("Scenes"),
    AUDIO("Audio"),
    TARGETS("Targets"),
    CHAT("Live Chat"),
    MORE("More")
}

class StudioViewModel(
    private val appContext: Context,
    private val repository: StudioRepository,
    private val keyVault: EncryptedKeyVault,
    private val chatManager: LiveChatManager,
    val currentUserId: String,
    val userDisplayName: String
) : ViewModel() {

    private val standaloneTelemetry = SystemTelemetryMonitor(appContext)
    private val standaloneMedia = LocalMediaManager(appContext)
    val capabilityReport: EncoderCapabilityReport = standaloneTelemetry.inspectDeviceCapabilities()

    val destinationsState: StateFlow<UiState<List<StreamDestination>>> =
        repository.observeDestinations(currentUserId)
            .map<List<StreamDestination>, UiState<List<StreamDestination>>> { UiState.Success(it) }
            .catch { error -> handleFlowError(error, "Failed to load destinations") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val scenesState: StateFlow<UiState<List<BroadcastScene>>> =
        repository.observeScenes(currentUserId)
            .map<List<BroadcastScene>, UiState<List<BroadcastScene>>> { UiState.Success(it) }
            .catch { error -> handleFlowError(error, "Failed to load scenes") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val overlaysState: StateFlow<UiState<List<OverlayLayer>>> =
        repository.observeOverlays(currentUserId)
            .map<List<OverlayLayer>, UiState<List<OverlayLayer>>> { UiState.Success(it) }
            .catch { error -> handleFlowError(error, "Failed to load overlays") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val schedulesState: StateFlow<UiState<List<ScheduledStream>>> =
        repository.observeSchedules(currentUserId)
            .map<List<ScheduledStream>, UiState<List<ScheduledStream>>> { UiState.Success(it) }
            .catch { error -> handleFlowError(error, "Failed to load schedules") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val analyticsState: StateFlow<UiState<List<StreamSessionAnalytics>>> =
        repository.observeAnalytics(currentUserId)
            .map<List<StreamSessionAnalytics>, UiState<List<StreamSessionAnalytics>>> { UiState.Success(it) }
            .catch { error -> handleFlowError(error, "Failed to load analytics") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val settings: StateFlow<StudioSettings> =
        repository.observeSettings(currentUserId)
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StudioSettings(userId = currentUserId))

    val guestRooms: StateFlow<List<GuestRoom>> =
        repository.observeHostGuestRooms(currentUserId)
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _selectedTab = MutableStateFlow(StudioTab.SCENES)
    val selectedTab: StateFlow<StudioTab> = _selectedTab.asStateFlow()

    private val _activeSceneId = MutableStateFlow("scene_main_cam")
    val activeSceneId: StateFlow<String> = _activeSceneId.asStateFlow()

    private val _broadcastState = MutableStateFlow(BroadcastLifecycleState.IDLE)
    val broadcastState: StateFlow<BroadcastLifecycleState> = _broadcastState.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _telemetry = MutableStateFlow(TelemetrySnapshot())
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private val _audioMeters = MutableStateFlow(AudioMeterState())
    val audioMeters: StateFlow<AudioMeterState> = _audioMeters.asStateFlow()

    private val _audioConfig = MutableStateFlow(AudioMixConfig())
    val audioConfig: StateFlow<AudioMixConfig> = _audioConfig.asStateFlow()

    private val _destinationStatuses = MutableStateFlow<Map<String, DestinationRuntimeStatus>>(emptyMap())
    val destinationStatuses: StateFlow<Map<String, DestinationRuntimeStatus>> = _destinationStatuses.asStateFlow()

    private val _localMedia = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val localMedia: StateFlow<List<LocalMediaItem>> = _localMedia.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _privacyShield = MutableStateFlow(false)
    val privacyShield: StateFlow<Boolean> = _privacyShield.asStateFlow()

    private val _cameraZoom = MutableStateFlow(1.0f)
    val cameraZoom: StateFlow<Float> = _cameraZoom.asStateFlow()

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val _annotationEnabled = MutableStateFlow(false)
    val annotationEnabled: StateFlow<Boolean> = _annotationEnabled.asStateFlow()

    private val _annotationColor = MutableStateFlow(0xFFE11D48.toInt())
    val annotationColor: StateFlow<Int> = _annotationColor.asStateFlow()

    private val _annotationStrokes = MutableStateFlow<List<AnnotationStroke>>(emptyList())
    val annotationStrokes: StateFlow<List<AnnotationStroke>> = _annotationStrokes.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _maskedKeys = MutableStateFlow<Map<String, String>>(emptyMap())
    val maskedKeys: StateFlow<Map<String, String>> = _maskedKeys.asStateFlow()

    val chatMessages: StateFlow<List<LiveChatMessage>> = chatManager.messages
    val pinnedChat: StateFlow<LiveChatMessage?> = chatManager.pinnedMessage
    val viewerCount: StateFlow<Int> = chatManager.viewerCount
    val chatState: StateFlow<ChatConnectionState> = chatManager.connectionState
    val connectedTwitchChannel: StateFlow<String> = chatManager.connectedChannel

    private var boundService: BroadcastForegroundService? = null
    private var serviceCollectorsJob: Job? = null
    private var activeCamera: Camera? = null
    private var sessionStartBattery = 100
    private var sessionPeakTemp = 0f
    private var sessionPeakBitrate = 0L
    private var sessionFpsSamples = mutableListOf<Float>()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? BroadcastForegroundService.LocalBinder ?: return
            val svc = binder.getService()
            boundService = svc
            attachServiceCollectors(svc)
            syncCompositorRenderState()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService = null
            serviceCollectorsJob?.cancel()
        }
    }

    init {
        standaloneTelemetry.start(viewModelScope)
        viewModelScope.launch {
            standaloneTelemetry.snapshot.collect { snap ->
                if (boundService == null) {
                    _telemetry.value = snap
                }
            }
        }
        viewModelScope.launch {
            standaloneMedia.mediaItems.collect { items ->
                if (boundService == null) _localMedia.value = items
            }
        }
        viewModelScope.launch {
            repository.ensureStarterStudioSeeded(currentUserId)
        }
        viewModelScope.launch {
            destinationsState.collect { state ->
                if (state is UiState.Success) {
                    val masked = mutableMapOf<String, String>()
                    for (d in state.data) {
                        val raw = keyVault.getStreamKey(d.streamKeyAlias)
                        masked[d.id] = keyVault.maskKey(raw)
                    }
                    _maskedKeys.value = masked
                }
            }
        }
        viewModelScope.launch {
            combine(scenesState, overlaysState, _activeSceneId, pinnedChat, guestRooms) { sState, oState, activeId, pinned, rooms ->
                val scenes = (sState as? UiState.Success)?.data.orEmpty()
                val activeScene = scenes.firstOrNull { it.id == activeId } ?: scenes.firstOrNull() ?: BroadcastScene()
                if (activeScene.id.isNotBlank() && activeScene.id != _activeSceneId.value) {
                    _activeSceneId.value = activeScene.id
                }
                val overlays = (oState as? UiState.Success)?.data.orEmpty()
                    .filter { it.sceneId == activeScene.id || it.sceneId == "global" }
                val activeGuest = rooms.firstOrNull { it.statusEnum() == GuestRoomStatus.ACTIVE }
                CompositorRenderState(
                    scene = activeScene,
                    overlays = overlays,
                    pinnedChatAuthor = pinned?.author,
                    pinnedChatText = pinned?.text,
                    guestConnected = activeGuest != null,
                    guestName = activeGuest?.guestName ?: "Guest",
                    annotationStrokes = _annotationStrokes.value,
                    isPaused = _broadcastState.value == BroadcastLifecycleState.PAUSED,
                    privacyShieldActive = _privacyShield.value
                )
            }.collect { render ->
                boundService?.videoEngine?.renderState = render
            }
        }
        viewModelScope.launch {
            settings.collect { s ->
                val updated = _audioConfig.value.copy(
                    micVolume = s.micVolume.toFloat(),
                    systemVolume = s.systemAudioVolume.toFloat(),
                    bgmVolume = s.bgmVolume.toFloat(),
                    masterVolume = s.masterVolume.toFloat(),
                    noiseCancellation = s.noiseCancellation,
                    echoCancellation = s.echoCancellation
                )
                _audioConfig.value = updated
                boundService?.audioEngine?.config = updated
            }
        }
        bindBroadcastService()
    }

    private fun bindBroadcastService() {
        val intent = Intent(appContext, BroadcastForegroundService::class.java)
        appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun attachServiceCollectors(svc: BroadcastForegroundService) {
        serviceCollectorsJob?.cancel()
        serviceCollectorsJob = viewModelScope.launch {
            launch { svc.broadcastState.collect { _broadcastState.value = it } }
            launch { svc.elapsedSeconds.collect { _elapsedSeconds.value = it } }
            launch {
                svc.telemetryMonitor.snapshot.collect { snap ->
                    _telemetry.value = snap
                    if (_broadcastState.value != BroadcastLifecycleState.IDLE) {
                        sessionPeakTemp = maxOf(sessionPeakTemp, snap.batteryTempCelsius)
                        sessionPeakBitrate = maxOf(sessionPeakBitrate, snap.currentBitrateKbps.toLong())
                        if (snap.currentFps > 0f) sessionFpsSamples.add(snap.currentFps)
                    }
                }
            }
            launch { svc.audioEngine.meters.collect { _audioMeters.value = it } }
            launch { svc.rtmpDispatcher.statuses.collect { _destinationStatuses.value = it } }
            launch { svc.localMediaManager.mediaItems.collect { _localMedia.value = it } }
            launch { svc.localMediaManager.isRecording.collect { _isRecording.value = it } }
        }
    }

    fun selectTab(tab: StudioTab) {
        _selectedTab.value = tab
    }

    fun selectScene(sceneId: String) {
        _activeSceneId.value = sceneId
        syncCompositorRenderState()
    }

    fun currentScene(): BroadcastScene {
        val list = (scenesState.value as? UiState.Success)?.data.orEmpty()
        return list.firstOrNull { it.id == _activeSceneId.value } ?: list.firstOrNull() ?: BroadcastScene()
    }

    fun attachCamera(camera: Camera?) {
        activeCamera = camera
        camera?.cameraControl?.setZoomRatio(_cameraZoom.value)
        camera?.cameraControl?.enableTorch(_torchEnabled.value)
    }

    fun setCameraZoom(zoom: Float) {
        val clamped = zoom.coerceIn(1f, 8f)
        _cameraZoom.value = clamped
        activeCamera?.cameraControl?.setZoomRatio(clamped)
    }

    fun toggleTorch() {
        val next = !_torchEnabled.value
        _torchEnabled.value = next
        activeCamera?.cameraControl?.enableTorch(next)
    }

    fun updateLatestCameraFrame(bitmap: Bitmap) {
        boundService?.videoEngine?.updateCameraFrame(bitmap)
    }

    fun goLive(
        projectionResultCode: Int?,
        projectionData: Intent?,
        alsoRecordLocally: Boolean = false
    ) {
        viewModelScope.launch {
            val dests = (destinationsState.value as? UiState.Success)?.data.orEmpty().filter { it.enabled }
            val endpoints = mutableListOf<TargetEndpoint>()
            for (d in dests) {
                val decryptedKey = keyVault.getStreamKey(d.streamKeyAlias)
                if (!decryptedKey.isNullOrBlank()) {
                    endpoints.add(TargetEndpoint(d.id, d.label, d.rtmpUrl, decryptedKey))
                }
            }
            if (endpoints.isEmpty() && !alsoRecordLocally) {
                _statusBanner.value = "Add and enable at least one destination stream key, or toggle Record Only."
                return@launch
            }
            val svc = boundService ?: run {
                _statusBanner.value = "Broadcast service is initializing, please try again."
                return@launch
            }
            val intent = Intent(appContext, BroadcastForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
            sessionStartBattery = _telemetry.value.batteryPercent
            sessionPeakTemp = _telemetry.value.batteryTempCelsius
            sessionPeakBitrate = 0L
            sessionFpsSamples.clear()
            syncCompositorRenderState()
            svc.startBroadcast(
                settings = settings.value,
                endpoints = endpoints,
                projectionResultCode = projectionResultCode,
                projectionData = projectionData,
                startRecording = alsoRecordLocally
            )
            val twitchChannel = settings.value.twitchChannel
            if (twitchChannel.isNotBlank()) {
                chatManager.connectTwitchChannel(twitchChannel)
            }
        }
    }

    fun stopLive() {
        val svc = boundService ?: return
        val duration = _elapsedSeconds.value
        val activePlatforms = (destinationsState.value as? UiState.Success)?.data.orEmpty()
            .filter { it.enabled }.map { it.platform }
        val dropped = _telemetry.value.droppedFrames
        val avgFps = if (sessionFpsSamples.isNotEmpty()) sessionFpsSamples.average() else settings.value.fps.toDouble()
        val deltaBattery = _telemetry.value.batteryPercent - sessionStartBattery

        svc.stopBroadcastAndForeground()
        if (duration >= 2L) {
            viewModelScope.launch {
                repository.recordSessionAnalytics(
                    StreamSessionAnalytics(
                        userId = currentUserId,
                        title = "${currentScene().name} Session",
                        platforms = activePlatforms.ifEmpty { listOf("LOCAL") },
                        durationSeconds = duration,
                        avgFps = avgFps,
                        peakBitrateKbps = sessionPeakBitrate.coerceAtLeast(settings.value.bitrateKbps),
                        droppedFrames = dropped,
                        peakViewers = viewerCount.value.toLong(),
                        peakTempCelsius = sessionPeakTemp.toDouble(),
                        batteryDeltaPercent = deltaBattery.toLong()
                    )
                )
            }
        }
    }

    fun togglePause() {
        boundService?.togglePause()
    }

    fun togglePrivacyShield() {
        val next = !_privacyShield.value
        _privacyShield.value = next
        boundService?.setPrivacyShield(next)
        syncCompositorRenderState()
    }

    fun toggleLocalRecording() {
        val mgr = boundService?.localMediaManager ?: standaloneMedia
        if (_isRecording.value) {
            val saved = mgr.stopRecording()
            _statusBanner.value = if (saved != null) "Saved recording: ${saved.name}" else "Recording stopped"
        } else {
            if (_broadcastState.value == BroadcastLifecycleState.IDLE) {
                goLive(projectionResultCode = null, projectionData = null, alsoRecordLocally = true)
                _statusBanner.value = "Local studio recording started"
            } else {
                mgr.startRecording()
                _statusBanner.value = "Recording parallel MP4 copy"
            }
        }
    }

    fun captureScreenshot() {
        val mgr = boundService?.localMediaManager ?: standaloneMedia
        val bmp = boundService?.videoEngine?.captureCurrentCompositeBitmap()
            ?: Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xFF0E1116.toInt())
            }
        mgr.saveScreenshot(bmp).fold(
            onSuccess = { _statusBanner.value = "Screenshot saved: ${it.name}" },
            onFailure = { _statusBanner.value = it.localizedMessage ?: "Screenshot failed" }
        )
    }

    fun saveInstantReplay() {
        val mgr = boundService?.localMediaManager ?: standaloneMedia
        mgr.saveInstantReplayClip().fold(
            onSuccess = { _statusBanner.value = "20s Replay saved: ${it.name}" },
            onFailure = { _statusBanner.value = it.localizedMessage ?: "Start stream/record first to buffer replay" }
        )
    }

    fun exportMediaToGallery(item: LocalMediaItem) {
        val mgr = boundService?.localMediaManager ?: standaloneMedia
        mgr.exportToGallery(item).fold(
            onSuccess = { _statusBanner.value = "Exported ${item.name} to Gallery" },
            onFailure = { _statusBanner.value = it.localizedMessage ?: "Export failed" }
        )
    }

    fun deleteMedia(item: LocalMediaItem) {
        (boundService?.localMediaManager ?: standaloneMedia).deleteMediaItem(item)
    }

    // Scene & Overlay mutations
    fun saveScene(scene: BroadcastScene) {
        viewModelScope.launch {
            repository.saveScene(scene).onSuccess { savedId ->
                _activeSceneId.value = savedId
            }.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to save scene"
            }
        }
    }

    fun deleteScene(sceneId: String) {
        viewModelScope.launch {
            repository.deleteScene(sceneId)
        }
    }

    fun updateActiveSceneMode(mode: CaptureMode) {
        val scene = currentScene()
        saveScene(scene.copy(captureMode = mode.name))
    }

    fun updateActiveScenePip(x: Float, y: Float, scale: Float) {
        val scene = currentScene()
        saveScene(scene.copy(pipX = x.toDouble(), pipY = y.toDouble(), pipScale = scale.toDouble()))
    }

    fun updateActiveSceneChroma(enabled: Boolean, colorHex: String, similarity: Float, smoothness: Float, virtualBgId: String) {
        val scene = currentScene()
        saveScene(
            scene.copy(
                chromaKeyEnabled = enabled,
                chromaColorHex = colorHex,
                chromaSimilarity = similarity.toDouble(),
                chromaSmoothness = smoothness.toDouble(),
                virtualBackgroundId = virtualBgId
            )
        )
    }

    fun saveOverlay(overlay: OverlayLayer) {
        viewModelScope.launch {
            repository.saveOverlay(overlay).onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to save overlay"
            }
        }
    }

    fun deleteOverlay(overlayId: String) {
        viewModelScope.launch {
            repository.deleteOverlay(overlayId)
        }
    }

    // Screen Annotations
    fun toggleAnnotationMode() {
        _annotationEnabled.value = !_annotationEnabled.value
    }

    fun setAnnotationColor(colorArgb: Int) {
        _annotationColor.value = colorArgb
    }

    fun addAnnotationStroke(points: List<Pair<Float, Float>>) {
        if (points.size < 2) return
        _annotationStrokes.value = _annotationStrokes.value + AnnotationStroke(points, _annotationColor.value)
        syncCompositorRenderState()
    }

    fun undoAnnotationStroke() {
        _annotationStrokes.value = _annotationStrokes.value.dropLast(1)
        syncCompositorRenderState()
    }

    fun clearAnnotations() {
        _annotationStrokes.value = emptyList()
        syncCompositorRenderState()
    }

    // Destinations & Encrypted Stream Keys
    fun saveDestinationWithKey(
        existing: StreamDestination?,
        platform: StreamPlatform,
        label: String,
        rtmpUrl: String,
        plainStreamKey: String,
        enabled: Boolean
    ) {
        viewModelScope.launch {
            val alias = existing?.streamKeyAlias?.ifBlank { null }
                ?: "key_${platform.name.lowercase()}_${System.currentTimeMillis()}"
            if (plainStreamKey.isNotBlank()) {
                keyVault.saveStreamKey(alias, plainStreamKey.trim())
            }
            val stored = keyVault.getStreamKey(alias)
            val model = (existing ?: StreamDestination()).copy(
                userId = currentUserId,
                platform = platform.name,
                label = label,
                rtmpUrl = rtmpUrl,
                enabled = enabled,
                streamKeyAlias = alias,
                hasStoredKey = !stored.isNullOrBlank()
            )
            repository.saveDestination(model).onSuccess { destId ->
                _maskedKeys.value = _maskedKeys.value.toMutableMap().apply {
                    put(destId, keyVault.maskKey(stored))
                }
                _statusBanner.value = "Destination saved securely"
            }.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to save destination"
            }
        }
    }

    fun toggleDestinationEnabled(dest: StreamDestination) {
        viewModelScope.launch {
            repository.saveDestination(dest.copy(enabled = !dest.enabled))
        }
    }

    fun deleteDestination(dest: StreamDestination) {
        viewModelScope.launch {
            keyVault.deleteStreamKey(dest.streamKeyAlias)
            repository.deleteDestination(dest.id)
        }
    }

    fun wipeAllEncryptedKeys() {
        viewModelScope.launch {
            keyVault.wipeAllKeys()
            val list = (destinationsState.value as? UiState.Success)?.data.orEmpty()
            list.forEach { d ->
                repository.saveDestination(d.copy(hasStoredKey = false, enabled = false))
            }
            _maskedKeys.value = emptyMap()
            _statusBanner.value = "All local encrypted stream keys wiped"
        }
    }

    // Audio Mixer
    fun updateAudioConfig(transform: (AudioMixConfig) -> AudioMixConfig) {
        val next = transform(_audioConfig.value)
        _audioConfig.value = next
        boundService?.audioEngine?.config = next
    }

    fun persistAudioSettings() {
        val cfg = _audioConfig.value
        updateSettings {
            it.copy(
                micVolume = cfg.micVolume.toDouble(),
                systemAudioVolume = cfg.systemVolume.toDouble(),
                bgmVolume = cfg.bgmVolume.toDouble(),
                masterVolume = cfg.masterVolume.toDouble(),
                noiseCancellation = cfg.noiseCancellation,
                echoCancellation = cfg.echoCancellation
            )
        }
    }

    fun selectBackgroundMusicUri(uri: Uri?) {
        updateAudioConfig { it.copy(bgmUri = uri, bgmMuted = uri == null) }
        boundService?.audioEngine?.loadBackgroundMusic(viewModelScope, uri)
        if (uri != null) _statusBanner.value = "Background music loaded into mixer"
    }

    // Settings
    fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        val updated = transform(settings.value).copy(userId = currentUserId)
        boundService?.rtmpDispatcher?.updateDelaySeconds(updated.streamDelaySec.toInt())
        viewModelScope.launch {
            repository.saveSettings(updated).onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to sync studio settings"
            }
        }
    }

    // Live Chat & Remote Guest
    fun connectTwitchChat(channel: String) {
        updateSettings { it.copy(twitchChannel = channel.trim()) }
        chatManager.connectTwitchChannel(channel)
    }

    fun disconnectChat() {
        chatManager.disconnect()
    }

    fun sendStudioChatMessage(text: String) {
        chatManager.postStudioMessage(userDisplayName, text)
    }

    fun togglePinChatMessage(msg: LiveChatMessage) {
        chatManager.pinMessage(msg)
        syncCompositorRenderState()
    }

    fun createGuestRoom() {
        viewModelScope.launch {
            repository.createGuestRoom(userDisplayName).onSuccess { room ->
                _statusBanner.value = "Guest room ${room.roomCode} created"
            }.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to create guest room"
            }
        }
    }

    fun joinGuestRoom(code: String) {
        viewModelScope.launch {
            repository.joinGuestRoom(code, userDisplayName).onSuccess { room ->
                _statusBanner.value = "Joined guest room ${room.roomCode}"
            }.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Unable to join room"
            }
        }
    }

    fun updateGuestControls(room: GuestRoom, status: GuestRoomStatus, muted: Boolean, videoEnabled: Boolean) {
        viewModelScope.launch {
            repository.updateGuestRoomControls(room.roomCode, status, muted, videoEnabled)
        }
    }

    // Schedules
    fun createSchedule(title: String, platforms: String, scheduledEpochMs: Long, notifyMinutesBefore: Long) {
        viewModelScope.launch {
            val sched = ScheduledStream(
                userId = currentUserId,
                title = title,
                platformSummary = platforms,
                scheduledEpochMs = scheduledEpochMs,
                notifyMinutesBefore = notifyMinutesBefore,
                status = ScheduleStatus.UPCOMING.name
            )
            repository.saveSchedule(sched).onSuccess { id ->
                val triggerAt = scheduledEpochMs - (notifyMinutesBefore * 60_000L)
                ScheduleReminderScheduler.scheduleReminder(appContext, id, title, platforms, triggerAt)
                _statusBanner.value = "Stream scheduled & reminder set"
            }.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Failed to schedule stream"
            }
        }
    }

    fun cancelSchedule(schedule: ScheduledStream) {
        viewModelScope.launch {
            ScheduleReminderScheduler.cancelReminder(appContext, schedule.id)
            repository.saveSchedule(schedule.copy(status = ScheduleStatus.CANCELLED.name))
        }
    }

    fun deleteSchedule(scheduleId: String) {
        viewModelScope.launch {
            ScheduleReminderScheduler.cancelReminder(appContext, scheduleId)
            repository.deleteSchedule(scheduleId)
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    private fun syncCompositorRenderState() {
        val activeGuest = guestRooms.value.firstOrNull { it.statusEnum() == GuestRoomStatus.ACTIVE }
        boundService?.videoEngine?.renderState = CompositorRenderState(
            scene = currentScene(),
            overlays = (overlaysState.value as? UiState.Success)?.data.orEmpty()
                .filter { it.sceneId == _activeSceneId.value || it.sceneId == "global" },
            pinnedChatAuthor = pinnedChat.value?.author,
            pinnedChatText = pinnedChat.value?.text,
            guestConnected = activeGuest != null,
            guestName = activeGuest?.guestName ?: "Guest",
            annotationStrokes = _annotationStrokes.value,
            isPaused = _broadcastState.value == BroadcastLifecycleState.PAUSED,
            privacyShieldActive = _privacyShield.value
        )
    }

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<UiState<T>>.handleFlowError(
        error: Throwable,
        fallbackMsg: String
    ) {
        val fsError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsError == null && error is CancellationException) throw error
        emit(UiState.Error((fsError ?: error).localizedMessage ?: fallbackMsg))
    }

    override fun onCleared() {
        super.onCleared()
        standaloneTelemetry.stop()
        chatManager.disconnect()
        try {
            appContext.unbindService(serviceConnection)
        } catch (_: Exception) {}
    }
}
