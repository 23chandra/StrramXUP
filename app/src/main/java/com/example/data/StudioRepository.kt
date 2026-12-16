package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class StudioRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun <T> observeUserCollection(
        uid: String,
        collectionName: String,
        clazz: Class<T>
    ): Flow<List<T>> = flow {
        val activeUid = requireUserId()
        check(activeUid == uid) { "Signed-in user mismatch." }
        val path = "users/$uid/$collectionName"
        emitAll(
            db.collection("users").document(uid).collection(collectionName)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeDestinations(uid: String): Flow<List<StreamDestination>> =
        observeUserCollection(uid, "destinations", StreamDestination::class.java)

    fun observeScenes(uid: String): Flow<List<BroadcastScene>> =
        observeUserCollection(uid, "scenes", BroadcastScene::class.java)

    fun observeOverlays(uid: String): Flow<List<OverlayLayer>> =
        observeUserCollection(uid, "overlays", OverlayLayer::class.java)

    fun observeSchedules(uid: String): Flow<List<ScheduledStream>> =
        observeUserCollection(uid, "schedules", ScheduledStream::class.java)

    fun observeAnalytics(uid: String): Flow<List<StreamSessionAnalytics>> =
        observeUserCollection(uid, "analytics", StreamSessionAnalytics::class.java)

    fun observeSettings(uid: String): Flow<StudioSettings> = flow {
        val activeUid = requireUserId()
        check(activeUid == uid) { "Signed-in user mismatch." }
        val docRef = db.collection("users").document(uid)
            .collection("studio_settings").document("default")
        val path = docRef.path
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            StudioSettings::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: StudioSettings(userId = uid)
                    } else {
                        StudioSettings(userId = uid)
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeHostGuestRooms(uid: String): Flow<List<GuestRoom>> = flow {
        val activeUid = requireUserId()
        check(activeUid == uid) { "Signed-in user mismatch." }
        val path = "guest_rooms"
        emitAll(
            db.collection("guest_rooms")
                .whereEqualTo("hostUid", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        GuestRoom::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureStarterStudioSeeded(uid: String): Result<Unit> {
        var path = "users/$uid"
        return try {
            val activeUid = requireUserId()
            check(activeUid == uid) { "Signed-in user mismatch." }
            val userDoc = db.collection("users").document(uid)

            // Seed default settings if absent
            val settingsRef = userDoc.collection("studio_settings").document("default")
            path = settingsRef.path
            if (!settingsRef.get().await().exists()) {
                val settingsMap = mapOf(
                    "userId" to uid,
                    "resolution" to VideoResolution.RES_1080P.label,
                    "fps" to 30L,
                    "videoCodec" to VideoCodecOption.H264.name,
                    "bitrateKbps" to 6000L,
                    "abrEnabled" to true,
                    "autoReconnect" to true,
                    "streamDelaySec" to 0L,
                    "orientation" to StreamOrientation.PORTRAIT.name,
                    "micVolume" to 0.90,
                    "systemAudioVolume" to 0.85,
                    "bgmVolume" to 0.25,
                    "masterVolume" to 1.0,
                    "noiseCancellation" to true,
                    "echoCancellation" to true,
                    "darkTheme" to true,
                    "privacyBlurPreview" to false,
                    "twitchChannel" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                settingsRef.set(settingsMap).await()
            }

            // Seed default destinations if empty
            val destCol = userDoc.collection("destinations")
            path = destCol.path
            if (destCol.limit(1).get().await().isEmpty) {
                val starterDestinations = listOf(
                    "dest_youtube" to Triple(StreamPlatform.YOUTUBE, "YouTube Live", StreamPlatform.YOUTUBE.defaultRtmpUrl),
                    "dest_twitch" to Triple(StreamPlatform.TWITCH, "Twitch Channel", StreamPlatform.TWITCH.defaultRtmpUrl),
                    "dest_facebook" to Triple(StreamPlatform.FACEBOOK, "Facebook Live", StreamPlatform.FACEBOOK.defaultRtmpUrl)
                )
                starterDestinations.forEach { (docId, triple) ->
                    destCol.document(docId).set(
                        mapOf(
                            "userId" to uid,
                            "platform" to triple.first.name,
                            "label" to triple.second,
                            "rtmpUrl" to triple.third,
                            "enabled" to (triple.first == StreamPlatform.YOUTUBE),
                            "streamKeyAlias" to docId,
                            "hasStoredKey" to false,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            // Seed default scenes if empty
            val scenesCol = userDoc.collection("scenes")
            path = scenesCol.path
            if (scenesCol.limit(1).get().await().isEmpty) {
                val starterScenes = listOf(
                    Triple("scene_main_cam", "Main Camera", CaptureMode.CAMERA_FRONT),
                    Triple("scene_game_pip", "Gameplay + Facecam", CaptureMode.SCREEN_PLUS_FACECAM),
                    Triple("scene_screen_only", "Screen Share", CaptureMode.SCREEN_ONLY),
                    Triple("scene_guest_split", "Remote Guest", CaptureMode.GUEST_SPLIT)
                )
                starterScenes.forEach { (docId, name, mode) ->
                    scenesCol.document(docId).set(
                        mapOf(
                            "userId" to uid,
                            "name" to name,
                            "captureMode" to mode.name,
                            "pipX" to 0.70,
                            "pipY" to 0.12,
                            "pipScale" to 0.26,
                            "chromaKeyEnabled" to false,
                            "chromaColorHex" to "#00C853",
                            "chromaSimilarity" to 0.35,
                            "chromaSmoothness" to 0.15,
                            "virtualBackgroundId" to "none",
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveDestination(destination: StreamDestination): Result<String> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanId = destination.id.ifBlank { "dest_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val docRef = db.collection("users").document(uid).collection("destinations").document(cleanId)
        val label = destination.label.trim().take(60).ifBlank { destination.platformEnum().displayName }
        val url = destination.rtmpUrl.trim().take(300)
        require(url.length >= 5) { "RTMP URL must be at least 5 characters." }
        val alias = destination.streamKeyAlias.ifBlank { cleanId }.take(80)

        return try {
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(
                    mapOf(
                        "platform" to destination.platformEnum().name,
                        "label" to label,
                        "rtmpUrl" to url,
                        "enabled" to destination.enabled,
                        "streamKeyAlias" to alias,
                        "hasStoredKey" to destination.hasStoredKey,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "platform" to destination.platformEnum().name,
                        "label" to label,
                        "rtmpUrl" to url,
                        "enabled" to destination.enabled,
                        "streamKeyAlias" to alias,
                        "hasStoredKey" to destination.hasStoredKey,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(cleanId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteDestination(destId: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("users").document(uid).collection("destinations").document(destId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun saveScene(scene: BroadcastScene): Result<String> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanId = scene.id.ifBlank { "scene_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val docRef = db.collection("users").document(uid).collection("scenes").document(cleanId)
        val name = scene.name.trim().take(50).ifBlank { "Custom Scene" }
        return try {
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "name" to name,
                        "captureMode" to scene.captureModeEnum().name,
                        "pipX" to scene.pipX.coerceIn(0.0, 1.0),
                        "pipY" to scene.pipY.coerceIn(0.0, 1.0),
                        "pipScale" to scene.pipScale.coerceIn(0.1, 0.6),
                        "chromaKeyEnabled" to scene.chromaKeyEnabled,
                        "chromaColorHex" to scene.chromaColorHex.take(10),
                        "chromaSimilarity" to scene.chromaSimilarity.coerceIn(0.0, 1.0),
                        "chromaSmoothness" to scene.chromaSmoothness.coerceIn(0.0, 1.0),
                        "virtualBackgroundId" to scene.virtualBackgroundId.take(80),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "name" to name,
                        "captureMode" to scene.captureModeEnum().name,
                        "pipX" to scene.pipX.coerceIn(0.0, 1.0),
                        "pipY" to scene.pipY.coerceIn(0.0, 1.0),
                        "pipScale" to scene.pipScale.coerceIn(0.1, 0.6),
                        "chromaKeyEnabled" to scene.chromaKeyEnabled,
                        "chromaColorHex" to scene.chromaColorHex.take(10),
                        "chromaSimilarity" to scene.chromaSimilarity.coerceIn(0.0, 1.0),
                        "chromaSmoothness" to scene.chromaSmoothness.coerceIn(0.0, 1.0),
                        "virtualBackgroundId" to scene.virtualBackgroundId.take(80),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(cleanId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteScene(sceneId: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("users").document(uid).collection("scenes").document(sceneId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun saveOverlay(overlay: OverlayLayer): Result<String> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanId = overlay.id.ifBlank { "ovr_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val docRef = db.collection("users").document(uid).collection("overlays").document(cleanId)
        val label = overlay.label.trim().take(60).ifBlank { overlay.overlayTypeEnum().label }
        return try {
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "sceneId" to overlay.sceneId.take(128).ifBlank { "global" },
                        "overlayType" to overlay.overlayTypeEnum().name,
                        "label" to label,
                        "textContent" to overlay.textContent.take(200),
                        "mediaUri" to overlay.mediaUri.take(500),
                        "posX" to overlay.posX.coerceIn(0.0, 1.0),
                        "posY" to overlay.posY.coerceIn(0.0, 1.0),
                        "scale" to overlay.scale.coerceIn(0.1, 1.0),
                        "opacity" to overlay.opacity.coerceIn(0.0, 1.0),
                        "visible" to overlay.visible,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "sceneId" to overlay.sceneId.take(128).ifBlank { "global" },
                        "overlayType" to overlay.overlayTypeEnum().name,
                        "label" to label,
                        "textContent" to overlay.textContent.take(200),
                        "mediaUri" to overlay.mediaUri.take(500),
                        "posX" to overlay.posX.coerceIn(0.0, 1.0),
                        "posY" to overlay.posY.coerceIn(0.0, 1.0),
                        "scale" to overlay.scale.coerceIn(0.1, 1.0),
                        "opacity" to overlay.opacity.coerceIn(0.0, 1.0),
                        "visible" to overlay.visible,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(cleanId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteOverlay(overlayId: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("users").document(uid).collection("overlays").document(overlayId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun saveSchedule(schedule: ScheduledStream): Result<String> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanId = schedule.id.ifBlank { "sched_${UUID.randomUUID().toString().replace("-", "").take(12)}" }
        val docRef = db.collection("users").document(uid).collection("schedules").document(cleanId)
        val title = schedule.title.trim().take(100).ifBlank { "Scheduled Broadcast" }
        val platformSummary = schedule.platformSummary.trim().take(100).ifBlank { "Multi-Platform" }
        return try {
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "title" to title,
                        "platformSummary" to platformSummary,
                        "scheduledEpochMs" to schedule.scheduledEpochMs.coerceAtLeast(1L),
                        "notifyMinutesBefore" to schedule.notifyMinutesBefore.coerceIn(0L, 1440L),
                        "status" to schedule.statusEnum().name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "title" to title,
                        "platformSummary" to platformSummary,
                        "scheduledEpochMs" to schedule.scheduledEpochMs.coerceAtLeast(1L),
                        "notifyMinutesBefore" to schedule.notifyMinutesBefore.coerceIn(0L, 1440L),
                        "status" to schedule.statusEnum().name,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(cleanId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun deleteSchedule(scheduleId: String): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("users").document(uid).collection("schedules").document(scheduleId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun recordSessionAnalytics(session: StreamSessionAnalytics): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanId = "sess_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val docRef = db.collection("users").document(uid).collection("analytics").document(cleanId)
        return try {
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "title" to session.title.trim().take(100).ifBlank { "Live Broadcast" },
                    "platforms" to session.platforms.take(10),
                    "durationSeconds" to session.durationSeconds.coerceAtLeast(0L),
                    "avgFps" to session.avgFps.coerceIn(0.0, 120.0),
                    "peakBitrateKbps" to session.peakBitrateKbps.coerceAtLeast(0L),
                    "droppedFrames" to session.droppedFrames.coerceAtLeast(0L),
                    "peakViewers" to session.peakViewers.coerceAtLeast(0L),
                    "peakTempCelsius" to session.peakTempCelsius.coerceIn(0.0, 120.0),
                    "batteryDeltaPercent" to session.batteryDeltaPercent.coerceIn(-100L, 100L),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun saveSettings(settings: StudioSettings): Result<Unit> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("users").document(uid).collection("studio_settings").document("default")
        val validFps = if (settings.fps in listOf(24L, 30L, 60L)) settings.fps else 30L
        return try {
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "resolution" to settings.resolutionEnum().label,
                        "fps" to validFps,
                        "videoCodec" to settings.codecEnum().name,
                        "bitrateKbps" to settings.bitrateKbps.coerceIn(500L, 35000L),
                        "abrEnabled" to settings.abrEnabled,
                        "autoReconnect" to settings.autoReconnect,
                        "streamDelaySec" to settings.streamDelaySec.coerceIn(0L, 30L),
                        "orientation" to settings.orientationEnum().name,
                        "micVolume" to settings.micVolume.coerceIn(0.0, 1.5),
                        "systemAudioVolume" to settings.systemAudioVolume.coerceIn(0.0, 1.5),
                        "bgmVolume" to settings.bgmVolume.coerceIn(0.0, 1.5),
                        "masterVolume" to settings.masterVolume.coerceIn(0.0, 1.5),
                        "noiseCancellation" to settings.noiseCancellation,
                        "echoCancellation" to settings.echoCancellation,
                        "darkTheme" to settings.darkTheme,
                        "privacyBlurPreview" to settings.privacyBlurPreview,
                        "twitchChannel" to settings.twitchChannel.trim().take(64),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "resolution" to settings.resolutionEnum().label,
                        "fps" to validFps,
                        "videoCodec" to settings.codecEnum().name,
                        "bitrateKbps" to settings.bitrateKbps.coerceIn(500L, 35000L),
                        "abrEnabled" to settings.abrEnabled,
                        "autoReconnect" to settings.autoReconnect,
                        "streamDelaySec" to settings.streamDelaySec.coerceIn(0L, 30L),
                        "orientation" to settings.orientationEnum().name,
                        "micVolume" to settings.micVolume.coerceIn(0.0, 1.5),
                        "systemAudioVolume" to settings.systemAudioVolume.coerceIn(0.0, 1.5),
                        "bgmVolume" to settings.bgmVolume.coerceIn(0.0, 1.5),
                        "masterVolume" to settings.masterVolume.coerceIn(0.0, 1.5),
                        "noiseCancellation" to settings.noiseCancellation,
                        "echoCancellation" to settings.echoCancellation,
                        "darkTheme" to settings.darkTheme,
                        "privacyBlurPreview" to settings.privacyBlurPreview,
                        "twitchChannel" to settings.twitchChannel.trim().take(64),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun createGuestRoom(hostName: String): Result<GuestRoom> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val code = "SX" + (1..4).map { chars.random() }.joinToString("")
        val docRef = db.collection("guest_rooms").document(code)
        val cleanHost = hostName.trim().take(60).ifBlank { "Host" }
        return try {
            docRef.set(
                mapOf(
                    "hostUid" to uid,
                    "hostName" to cleanHost,
                    "roomCode" to code,
                    "status" to GuestRoomStatus.OPEN.name,
                    "guestAudioMuted" to false,
                    "guestVideoEnabled" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(GuestRoom(id = code, hostUid = uid, hostName = cleanHost, roomCode = code))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun joinGuestRoom(roomCode: String, guestName: String): Result<GuestRoom> {
        val uid = try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val cleanCode = roomCode.trim().uppercase().filter { it.isLetterOrDigit() }
        if (cleanCode.length < 4) return Result.failure(IllegalArgumentException("Enter a valid room code."))
        val docRef = db.collection("guest_rooms").document(cleanCode)
        return try {
            val snap = docRef.get().await()
            if (!snap.exists()) return Result.failure(IllegalStateException("Room $cleanCode not found."))
            val room = snap.toObject(GuestRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Invalid room data."))
            if (room.statusEnum() == GuestRoomStatus.ENDED) {
                return Result.failure(IllegalStateException("Room $cleanCode has ended."))
            }
            val cleanGuest = guestName.trim().take(60).ifBlank { "Guest" }
            docRef.update(
                mapOf(
                    "guestUid" to uid,
                    "guestName" to cleanGuest,
                    "status" to GuestRoomStatus.ACTIVE.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(room.copy(guestUid = uid, guestName = cleanGuest, status = GuestRoomStatus.ACTIVE.name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateGuestRoomControls(
        roomCode: String,
        status: GuestRoomStatus,
        guestAudioMuted: Boolean,
        guestVideoEnabled: Boolean
    ): Result<Unit> {
        try { requireUserId() } catch (e: Exception) { return Result.failure(e) }
        val docRef = db.collection("guest_rooms").document(roomCode)
        return try {
            docRef.update(
                mapOf(
                    "status" to status.name,
                    "guestAudioMuted" to guestAudioMuted,
                    "guestVideoEnabled" to guestVideoEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }
}
