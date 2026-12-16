package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.GoogleAuthManager
import com.example.auth.authStateFlow
import com.example.auth.findActivity
import com.example.chat.LiveChatManager
import com.example.data.BroadcastScene
import com.example.data.CaptureMode
import com.example.data.StreamOrientation
import com.example.data.StudioRepository
import com.example.security.EncryptedKeyVault
import com.example.ui.StudioTab
import com.example.ui.StudioViewModel
import com.example.ui.UiState
import com.example.ui.components.AudioMixerPanel
import com.example.ui.components.DestinationsPanel
import com.example.ui.components.LiveChatAndGuestPanel
import com.example.ui.components.ScenesAndOverlaysPanel
import com.example.ui.components.StudioMorePanel
import com.example.ui.components.StudioStageCanvas
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.StreamXupTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StreamXupApp()
        }
    }
}

@Composable
fun StreamXupApp() {
    val auth = remember { Firebase.auth }
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        StreamXupTheme(darkTheme = true) {
            AuthScreen(onAuthSuccess = {})
        }
    } else {
        key(user.uid) {
            StudioWorkspaceRoot(
                currentUserId = user.uid,
                userDisplayName = user.displayName ?: "Creator"
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioWorkspaceRoot(
    currentUserId: String,
    userDisplayName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: StudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                StudioViewModel(
                    appContext = app,
                    repository = StudioRepository(db),
                    keyVault = EncryptedKeyVault(app),
                    chatManager = LiveChatManager(),
                    currentUserId = currentUserId,
                    userDisplayName = userDisplayName
                )
            }
        }
    )

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val destinationsState by viewModel.destinationsState.collectAsStateWithLifecycle()
    val scenesState by viewModel.scenesState.collectAsStateWithLifecycle()
    val overlaysState by viewModel.overlaysState.collectAsStateWithLifecycle()
    val schedulesState by viewModel.schedulesState.collectAsStateWithLifecycle()
    val analyticsState by viewModel.analyticsState.collectAsStateWithLifecycle()
    val guestRooms by viewModel.guestRooms.collectAsStateWithLifecycle()
    val activeSceneId by viewModel.activeSceneId.collectAsStateWithLifecycle()
    val broadcastState by viewModel.broadcastState.collectAsStateWithLifecycle()
    val elapsedSeconds by viewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val audioMeters by viewModel.audioMeters.collectAsStateWithLifecycle()
    val audioConfig by viewModel.audioConfig.collectAsStateWithLifecycle()
    val runtimeStatuses by viewModel.destinationStatuses.collectAsStateWithLifecycle()
    val localMedia by viewModel.localMedia.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val privacyShield by viewModel.privacyShield.collectAsStateWithLifecycle()
    val cameraZoom by viewModel.cameraZoom.collectAsStateWithLifecycle()
    val torchEnabled by viewModel.torchEnabled.collectAsStateWithLifecycle()
    val annotationEnabled by viewModel.annotationEnabled.collectAsStateWithLifecycle()
    val annotationColor by viewModel.annotationColor.collectAsStateWithLifecycle()
    val annotationStrokes by viewModel.annotationStrokes.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val maskedKeys by viewModel.maskedKeys.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val pinnedChat by viewModel.pinnedChat.collectAsStateWithLifecycle()
    val viewerCount by viewModel.viewerCount.collectAsStateWithLifecycle()
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    // Apply Portrait / Landscape preference
    LaunchedEffect(settings.orientation) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        activity.requestedOrientation = when (settings.orientationEnum()) {
            StreamOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            StreamOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            StreamOrientation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    var pendingStartRecordingOnly by remember { mutableStateOf(false) }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            viewModel.goLive(res.resultCode, res.data, pendingStartRecordingOnly)
        } else {
            viewModel.goLive(null, null, pendingStartRecordingOnly)
        }
    }

    val launchBroadcastWithPermissions = remember(context) {
        { recordOnly: Boolean ->
            pendingStartRecordingOnly = recordOnly
            val scenes = (scenesState as? UiState.Success)?.data.orEmpty()
            val active = scenes.firstOrNull { it.id == activeSceneId } ?: scenes.firstOrNull()
            val needsProjection = active?.captureModeEnum() == CaptureMode.SCREEN_ONLY ||
                active?.captureModeEnum() == CaptureMode.SCREEN_PLUS_FACECAM
            if (needsProjection) {
                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
            } else {
                viewModel.goLive(null, null, recordOnly)
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camOrMicGranted = grants[Manifest.permission.CAMERA] == true ||
            grants[Manifest.permission.RECORD_AUDIO] == true
        if (camOrMicGranted) {
            launchBroadcastWithPermissions(false)
        }
    }

    // Request camera/mic on first workspace entry if missing so live preview starts cleanly
    LaunchedEffect(Unit) {
        val required = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.CAMERA)
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (required.isNotEmpty()) {
            permissionLauncher.launch(required.toTypedArray())
        }
    }

    val scenes = (scenesState as? UiState.Success)?.data.orEmpty()
    val activeScene = scenes.firstOrNull { it.id == activeSceneId } ?: scenes.firstOrNull() ?: BroadcastScene()
    val overlays = (overlaysState as? UiState.Success)?.data.orEmpty()
    val destinations = (destinationsState as? UiState.Success)?.data.orEmpty()
    val schedules = (schedulesState as? UiState.Success)?.data.orEmpty()
    val analytics = (analyticsState as? UiState.Success)?.data.orEmpty()

    StreamXupTheme(darkTheme = settings.darkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWide = maxWidth >= 720.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text("StreamXUP", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = "${settings.resolution} • ${settings.fps} FPS • ${settings.codecEnum().label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                },
                bottomBar = {
                    if (!isWide) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            StudioTab.entries.forEach { tab ->
                                val selected = selectedTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isWide) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            StudioTab.entries.forEach { tab ->
                                val selected = selectedTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = { Icon(tabIcon(tab, selected), contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }

                    val stageContent: @Composable (Modifier) -> Unit = { mod ->
                        StudioStageCanvas(
                            scene = activeScene,
                            overlays = overlays.filter { it.sceneId == activeScene.id || it.sceneId == "global" },
                            pinnedChat = pinnedChat,
                            broadcastState = broadcastState,
                            elapsedSeconds = elapsedSeconds,
                            telemetry = telemetry,
                            isRecording = isRecording,
                            privacyShield = privacyShield,
                            privacyBlurPreview = settings.privacyBlurPreview,
                            orientation = settings.orientationEnum(),
                            cameraZoom = cameraZoom,
                            torchEnabled = torchEnabled,
                            annotationEnabled = annotationEnabled,
                            annotationColor = annotationColor,
                            annotationStrokes = annotationStrokes,
                            onAttachCamera = viewModel::attachCamera,
                            onCameraFrame = viewModel::updateLatestCameraFrame,
                            onFlipCamera = {
                                val nextMode = if (activeScene.captureModeEnum() == CaptureMode.CAMERA_FRONT) {
                                    CaptureMode.CAMERA_BACK
                                } else CaptureMode.CAMERA_FRONT
                                viewModel.updateActiveSceneMode(nextMode)
                            },
                            onZoomChange = viewModel::setCameraZoom,
                            onToggleTorch = viewModel::toggleTorch,
                            onToggleOrientation = {
                                val next = if (settings.orientationEnum() == StreamOrientation.PORTRAIT) {
                                    StreamOrientation.LANDSCAPE
                                } else StreamOrientation.PORTRAIT
                                viewModel.updateSettings { it.copy(orientation = next.name) }
                            },
                            onUpdatePip = viewModel::updateActiveScenePip,
                            onGoLiveClick = {
                                val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                                val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (!camOk || !micOk) {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                                } else {
                                    launchBroadcastWithPermissions(false)
                                }
                            },
                            onStopLiveClick = viewModel::stopLive,
                            onTogglePause = viewModel::togglePause,
                            onToggleRecording = viewModel::toggleLocalRecording,
                            onSaveReplay = viewModel::saveInstantReplay,
                            onCaptureScreenshot = viewModel::captureScreenshot,
                            onTogglePrivacyShield = viewModel::togglePrivacyShield,
                            onToggleAnnotationMode = viewModel::toggleAnnotationMode,
                            onAnnotationColor = viewModel::setAnnotationColor,
                            onAddStroke = viewModel::addAnnotationStroke,
                            onUndoStroke = viewModel::undoAnnotationStroke,
                            onClearAnnotations = viewModel::clearAnnotations,
                            modifier = mod
                        )
                    }

                    val deckContent: @Composable (Modifier) -> Unit = { mod ->
                        Column(modifier = mod) {
                            when (selectedTab) {
                                StudioTab.SCENES -> ScenesAndOverlaysPanel(
                                    scenes = scenes,
                                    activeScene = activeScene,
                                    overlays = overlays,
                                    onSelectScene = viewModel::selectScene,
                                    onCreateScene = { name, mode ->
                                        viewModel.saveScene(BroadcastScene(userId = currentUserId, name = name, captureMode = mode.name))
                                    },
                                    onUpdateMode = viewModel::updateActiveSceneMode,
                                    onUpdateChroma = viewModel::updateActiveSceneChroma,
                                    onSaveOverlay = viewModel::saveOverlay,
                                    onDeleteOverlay = viewModel::deleteOverlay
                                )
                                StudioTab.AUDIO -> AudioMixerPanel(
                                    config = audioConfig,
                                    meters = audioMeters,
                                    capabilities = viewModel.capabilityReport,
                                    onUpdateConfig = viewModel::updateAudioConfig,
                                    onPersistAudio = viewModel::persistAudioSettings,
                                    onPickBgmUri = viewModel::selectBackgroundMusicUri
                                )
                                StudioTab.TARGETS -> DestinationsPanel(
                                    destinations = destinations,
                                    maskedKeys = maskedKeys,
                                    runtimeStatuses = runtimeStatuses,
                                    streamDelaySec = settings.streamDelaySec,
                                    onToggleDestination = viewModel::toggleDestinationEnabled,
                                    onSaveDestination = viewModel::saveDestinationWithKey,
                                    onDeleteDestination = viewModel::deleteDestination,
                                    onUpdateDelaySec = { sec -> viewModel.updateSettings { it.copy(streamDelaySec = sec) } }
                                )
                                StudioTab.CHAT -> LiveChatAndGuestPanel(
                                    twitchChannel = settings.twitchChannel,
                                    chatState = chatState,
                                    messages = chatMessages,
                                    pinnedMessage = pinnedChat,
                                    viewerCount = viewerCount,
                                    guestRooms = guestRooms,
                                    onConnectTwitch = viewModel::connectTwitchChat,
                                    onDisconnectChat = viewModel::disconnectChat,
                                    onSendMessage = viewModel::sendStudioChatMessage,
                                    onPinMessage = viewModel::togglePinChatMessage,
                                    onCreateGuestRoom = viewModel::createGuestRoom,
                                    onJoinGuestRoom = viewModel::joinGuestRoom,
                                    onUpdateGuestControls = viewModel::updateGuestControls
                                )
                                StudioTab.MORE -> StudioMorePanel(
                                    schedules = schedules,
                                    mediaItems = localMedia,
                                    analytics = analytics,
                                    settings = settings,
                                    telemetry = telemetry,
                                    capabilities = viewModel.capabilityReport,
                                    onCreateSchedule = viewModel::createSchedule,
                                    onCancelSchedule = viewModel::cancelSchedule,
                                    onDeleteSchedule = viewModel::deleteSchedule,
                                    onExportMedia = viewModel::exportMediaToGallery,
                                    onDeleteMedia = viewModel::deleteMedia,
                                    onUpdateSettings = viewModel::updateSettings,
                                    onWipeKeys = viewModel::wipeAllEncryptedKeys,
                                    onSignOut = {
                                        viewModel.stopLive()
                                        GoogleAuthManager.signOut(credentialManager, scope)
                                    }
                                )
                            }
                        }
                    }

                    if (isWide) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            stageContent(
                                Modifier
                                    .weight(1.1f)
                                    .verticalScroll(rememberScrollState())
                            )
                            deckContent(
                                Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(bottom = 16.dp)
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            stageContent(Modifier.fillMaxWidth())
                            deckContent(Modifier.fillMaxWidth().padding(bottom = 16.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun tabIcon(tab: StudioTab, selected: Boolean) = when (tab) {
    StudioTab.SCENES -> if (selected) Icons.Filled.Layers else Icons.Outlined.Layers
    StudioTab.AUDIO -> if (selected) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq
    StudioTab.TARGETS -> if (selected) Icons.Filled.Podcasts else Icons.Outlined.Podcasts
    StudioTab.CHAT -> if (selected) Icons.Filled.Forum else Icons.Outlined.Forum
    StudioTab.MORE -> if (selected) Icons.Filled.Tune else Icons.Outlined.Tune
}
