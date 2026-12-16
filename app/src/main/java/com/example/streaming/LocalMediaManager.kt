package com.example.streaming

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

enum class LocalMediaType {
    RECORDING, REPLAY, SCREENSHOT
}

data class LocalMediaItem(
    val id: String,
    val name: String,
    val filePath: String,
    val type: LocalMediaType,
    val sizeBytes: Long,
    val createdAtMs: Long
)

data class EncodedSample(
    val isVideo: Boolean,
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int
)

/**
 * Manages parallel local MP4 recording (MediaMuxer), circular instant-replay clips,
 * PNG screenshots, and zero-permission MediaStore / SAF exports.
 */
class LocalMediaManager(context: Context) {
    private val appContext = context.applicationContext
    private val recordingsDir = File(appContext.filesDir, "recordings").apply { mkdirs() }
    private val screenshotsDir = File(appContext.filesDir, "screenshots").apply { mkdirs() }

    private val _mediaItems = MutableStateFlow<List<LocalMediaItem>>(emptyList())
    val mediaItems: StateFlow<List<LocalMediaItem>> = _mediaItems.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    // Rolling 20-second replay buffer
    private val replaySamples = ConcurrentLinkedDeque<EncodedSample>()
    @Volatile private var latestVideoFormat: MediaFormat? = null
    @Volatile private var latestAudioFormat: MediaFormat? = null

    private val muxerLock = Any()
    private var muxer: MediaMuxer? = null
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var activeRecordingFile: File? = null

    init {
        refreshLibrary()
    }

    fun refreshLibrary() {
        val list = mutableListOf<LocalMediaItem>()
        recordingsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.extension.equals("mp4", ignoreCase = true) && file.length() > 0L) {
                val type = if (file.name.startsWith("replay_")) LocalMediaType.REPLAY else LocalMediaType.RECORDING
                list.add(
                    LocalMediaItem(
                        id = file.name,
                        name = file.name,
                        filePath = file.absolutePath,
                        type = type,
                        sizeBytes = file.length(),
                        createdAtMs = file.lastModified()
                    )
                )
            }
        }
        screenshotsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.extension.equals("png", ignoreCase = true) && file.length() > 0L) {
                list.add(
                    LocalMediaItem(
                        id = file.name,
                        name = file.name,
                        filePath = file.absolutePath,
                        type = LocalMediaType.SCREENSHOT,
                        sizeBytes = file.length(),
                        createdAtMs = file.lastModified()
                    )
                )
            }
        }
        _mediaItems.value = list.sortedByDescending { it.createdAtMs }
    }

    fun onVideoFormatReady(format: MediaFormat) {
        latestVideoFormat = format
        synchronized(muxerLock) {
            val m = muxer ?: return
            if (!muxerStarted && videoTrackIndex < 0) {
                videoTrackIndex = m.addTrack(format)
                maybeStartMuxerLocked()
            }
        }
    }

    fun onAudioFormatReady(format: MediaFormat) {
        latestAudioFormat = format
        synchronized(muxerLock) {
            val m = muxer ?: return
            if (!muxerStarted && audioTrackIndex < 0) {
                audioTrackIndex = m.addTrack(format)
                maybeStartMuxerLocked()
            }
        }
    }

    fun onEncodedSample(isVideo: Boolean, data: ByteArray, info: MediaCodec.BufferInfo) {
        if (data.isEmpty() || (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return

        // Push to circular 20-second replay buffer
        val sample = EncodedSample(
            isVideo = isVideo,
            data = data.copyOf(),
            presentationTimeUs = info.presentationTimeUs,
            flags = info.flags
        )
        replaySamples.addLast(sample)
        val cutoffUs = info.presentationTimeUs - 20_000_000L
        while (true) {
            val head = replaySamples.peekFirst() ?: break
            if (head.presentationTimeUs < cutoffUs) {
                replaySamples.pollFirst()
            } else {
                break
            }
        }

        // Write to active MP4 recording if started
        synchronized(muxerLock) {
            val m = muxer ?: return
            if (!muxerStarted) return
            val trackIdx = if (isVideo) videoTrackIndex else audioTrackIndex
            if (trackIdx >= 0) {
                try {
                    val buf = ByteBuffer.wrap(data)
                    val writeInfo = MediaCodec.BufferInfo().apply {
                        set(0, data.size, info.presentationTimeUs, info.flags)
                    }
                    m.writeSampleData(trackIdx, buf, writeInfo)
                } catch (e: Exception) {
                    Log.w("LocalMedia", "Muxer write failed: ${e.message}")
                }
            }
        }
    }

    fun startRecording(): File? {
        synchronized(muxerLock) {
            if (_isRecording.value) return activeRecordingFile
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outFile = File(recordingsDir, "streamxup_$stamp.mp4")
            return try {
                val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = m
                activeRecordingFile = outFile
                videoTrackIndex = latestVideoFormat?.let { m.addTrack(it) } ?: -1
                audioTrackIndex = latestAudioFormat?.let { m.addTrack(it) } ?: -1
                muxerStarted = false
                maybeStartMuxerLocked()
                _isRecording.value = true
                outFile
            } catch (e: Exception) {
                Log.e("LocalMedia", "Failed to start MediaMuxer", e)
                null
            }
        }
    }

    fun stopRecording(): LocalMediaItem? {
        synchronized(muxerLock) {
            val m = muxer
            val file = activeRecordingFile
            muxer = null
            activeRecordingFile = null
            videoTrackIndex = -1
            audioTrackIndex = -1
            val wasStarted = muxerStarted
            muxerStarted = false
            _isRecording.value = false
            if (m != null) {
                try {
                    if (wasStarted) m.stop()
                } catch (_: Exception) {}
                try {
                    m.release()
                } catch (_: Exception) {}
            }
            if (file != null && (!file.exists() || file.length() == 0L)) {
                file.delete()
            }
            refreshLibrary()
            return if (file != null && file.exists()) {
                _mediaItems.value.firstOrNull { it.filePath == file.absolutePath }
            } else null
        }
    }

    fun saveInstantReplayClip(): Result<LocalMediaItem> {
        val vFormat = latestVideoFormat
            ?: return Result.failure(IllegalStateException("Video encoder has not initialized yet."))
        val aFormat = latestAudioFormat
        val snapshot = replaySamples.toList()
        val firstKeyIdx = snapshot.indexOfFirst {
            it.isVideo && (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        }
        if (firstKeyIdx < 0) {
            return Result.failure(IllegalStateException("No replay keyframe buffered yet. Wait 2 seconds and retry."))
        }
        val trimmed = snapshot.drop(firstKeyIdx)
        val basePts = trimmed.first().presentationTimeUs
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(recordingsDir, "replay_$stamp.mp4")

        return try {
            val replayMuxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vIdx = replayMuxer.addTrack(vFormat)
            val aIdx = aFormat?.let { replayMuxer.addTrack(it) } ?: -1
            replayMuxer.start()
            val info = MediaCodec.BufferInfo()
            for (sample in trimmed) {
                val track = if (sample.isVideo) vIdx else aIdx
                if (track < 0) continue
                val pts = (sample.presentationTimeUs - basePts).coerceAtLeast(0L)
                info.set(0, sample.data.size, pts, sample.flags)
                replayMuxer.writeSampleData(track, ByteBuffer.wrap(sample.data), info)
            }
            replayMuxer.stop()
            replayMuxer.release()
            refreshLibrary()
            val item = _mediaItems.value.first { it.filePath == outFile.absolutePath }
            Result.success(item)
        } catch (e: Exception) {
            outFile.delete()
            Result.failure(e)
        }
    }

    fun saveScreenshot(bitmap: Bitmap): Result<LocalMediaItem> {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(screenshotsDir, "shot_$stamp.png")
        return try {
            outFile.outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            refreshLibrary()
            val item = _mediaItems.value.first { it.filePath == outFile.absolutePath }
            Result.success(item)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun exportToGallery(item: LocalMediaItem): Result<Uri> {
        val file = File(item.filePath)
        if (!file.exists()) return Result.failure(IllegalStateException("File missing on disk."))
        return try {
            val resolver = appContext.contentResolver
            val isImage = item.type == LocalMediaType.SCREENSHOT
            val collection = if (isImage) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (isImage) "image/png" else "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        if (isImage) Environment.DIRECTORY_PICTURES + "/StreamXUP"
                        else Environment.DIRECTORY_MOVIES + "/StreamXUP"
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val destUri = resolver.insert(collection, values)
                ?: return Result.failure(IllegalStateException("MediaStore insert returned null."))
            resolver.openOutputStream(destUri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            Result.success(destUri)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun deleteMediaItem(item: LocalMediaItem) {
        File(item.filePath).delete()
        refreshLibrary()
    }

    fun clearReplayBuffer() {
        replaySamples.clear()
    }

    private fun maybeStartMuxerLocked() {
        val m = muxer ?: return
        if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
            m.start()
            muxerStarted = true
        }
    }
}
