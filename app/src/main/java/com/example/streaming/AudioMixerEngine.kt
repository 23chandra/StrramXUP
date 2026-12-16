package com.example.streaming

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

data class AudioMeterState(
    val micLevel: Float = 0f,
    val systemLevel: Float = 0f,
    val bgmLevel: Float = 0f,
    val masterLevel: Float = 0f,
    val noiseSuppressorActive: Boolean = false,
    val echoCancelerActive: Boolean = false,
    val internalAudioActive: Boolean = false
)

data class AudioMixConfig(
    val micVolume: Float = 0.9f,
    val systemVolume: Float = 0.85f,
    val bgmVolume: Float = 0.25f,
    val masterVolume: Float = 1.0f,
    val micMuted: Boolean = false,
    val systemMuted: Boolean = false,
    val bgmMuted: Boolean = true,
    val bgmUri: Uri? = null,
    val noiseCancellation: Boolean = true,
    val echoCancellation: Boolean = true
)

class AudioMixerEngine(
    private val context: Context,
    private val onAacFormatReady: (MediaFormat) -> Unit,
    private val onAacPacket: (FlvPacket, ByteArray, MediaCodec.BufferInfo) -> Unit
) {
    private val _meters = MutableStateFlow(AudioMeterState())
    val meters: StateFlow<AudioMeterState> = _meters.asStateFlow()

    @Volatile var config = AudioMixConfig()
    @Volatile var privacyMuted = false

    private var mixerJob: Job? = null
    private var bgmDecoderJob: Job? = null
    private var micRecord: AudioRecord? = null
    private var sysRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var aacEncoder: MediaCodec? = null

    private val bgmPcmLock = Any()
    private var bgmPcmBuffer = ShortArray(0)
    private var bgmCursor = 0

    @Volatile private var startTimeNs = 0L

    fun loadBackgroundMusic(scope: CoroutineScope, uri: Uri?) {
        bgmDecoderJob?.cancel()
        if (uri == null) {
            synchronized(bgmPcmLock) {
                bgmPcmBuffer = ShortArray(0)
                bgmCursor = 0
            }
            return
        }
        bgmDecoderJob = scope.launch(Dispatchers.IO) {
            val decoded = decodeUriToMono44100Pcm(uri)
            synchronized(bgmPcmLock) {
                bgmPcmBuffer = decoded
                bgmCursor = 0
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        mediaProjection: MediaProjection?,
        baseStartTimeNs: Long
    ) {
        stop()
        startTimeNs = baseStartTimeNs
        val sampleRate = SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_SAMPLES * 4)

        var nsActive = false
        var aecActive = false
        try {
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                micRecord = rec
                if (config.noiseCancellation && NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)?.apply {
                        enabled = true
                        nsActive = enabled
                    }
                }
                if (config.echoCancellation && AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)?.apply {
                        enabled = true
                        aecActive = enabled
                    }
                }
                rec.startRecording()
            } else {
                rec.release()
            }
        } catch (e: Exception) {
            Log.w("AudioMixer", "Mic AudioRecord unavailable: ${e.message}")
        }

        var internalActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaProjection != null) {
            try {
                val playbackCfg = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
                val sysRec = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setAudioPlaybackCaptureConfig(playbackCfg)
                    .build()
                if (sysRec.state == AudioRecord.STATE_INITIALIZED) {
                    sysRecord = sysRec
                    sysRec.startRecording()
                    internalActive = true
                } else {
                    sysRec.release()
                }
            } catch (e: Exception) {
                Log.w("AudioMixer", "Internal audio capture init failed: ${e.message}")
            }
        }

        val aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        aacEncoder = encoder

        _meters.value = AudioMeterState(
            noiseSuppressorActive = nsActive,
            echoCancelerActive = aecActive,
            internalAudioActive = internalActive
        )

        mixerJob = scope.launch(Dispatchers.Default) {
            val micSamples = ShortArray(FRAME_SAMPLES)
            val sysSamples = ShortArray(FRAME_SAMPLES)
            val mixedBytes = ByteArray(FRAME_SAMPLES * 2)
            val bufferInfo = MediaCodec.BufferInfo()
            var synthPhase = 0.0
            var csdSent = false

            while (isActive) {
                val cfg = config
                noiseSuppressor?.enabled = cfg.noiseCancellation
                echoCanceler?.enabled = cfg.echoCancellation

                val micRead = micRecord?.read(micSamples, 0, FRAME_SAMPLES) ?: 0
                val sysRead = sysRecord?.read(sysSamples, 0, FRAME_SAMPLES) ?: 0

                if (micRead <= 0 && sysRead <= 0) {
                    Thread.sleep(20)
                }

                var micPeak = 0
                var sysPeak = 0
                var bgmPeak = 0
                var masterPeak = 0

                val micGain = if (cfg.micMuted || privacyMuted) 0f else cfg.micVolume
                val sysGain = if (cfg.systemMuted || privacyMuted) 0f else cfg.systemVolume
                val bgmGain = if (cfg.bgmMuted || privacyMuted) 0f else cfg.bgmVolume
                val masterGain = if (privacyMuted) 0f else cfg.masterVolume

                for (i in 0 until FRAME_SAMPLES) {
                    val m = if (i < micRead) micSamples[i].toInt() else 0
                    val s = if (i < sysRead) sysSamples[i].toInt() else 0
                    val b = if (bgmGain > 0.01f) {
                        val custom = nextBgmSample()
                        if (custom != null) custom.toInt() else {
                            // Gentle lo-fi warm pad fallback if BGM enabled without custom track
                            synthPhase += 2.0 * Math.PI * 220.0 / sampleRate
                            (sin(synthPhase) * 1800.0).toInt()
                        }
                    } else 0

                    micPeak = maxOf(micPeak, abs((m * micGain).toInt()))
                    sysPeak = maxOf(sysPeak, abs((s * sysGain).toInt()))
                    bgmPeak = maxOf(bgmPeak, abs((b * bgmGain).toInt()))

                    val sum = ((m * micGain) + (s * sysGain) + (b * bgmGain)) * masterGain
                    val clamped = sum.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    masterPeak = maxOf(masterPeak, abs(clamped))

                    mixedBytes[i * 2] = (clamped and 0xFF).toByte()
                    mixedBytes[i * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
                }

                _meters.value = AudioMeterState(
                    micLevel = (micPeak / 32767f).coerceIn(0f, 1f),
                    systemLevel = (sysPeak / 32767f).coerceIn(0f, 1f),
                    bgmLevel = (bgmPeak / 32767f).coerceIn(0f, 1f),
                    masterLevel = (masterPeak / 32767f).coerceIn(0f, 1f),
                    noiseSuppressorActive = noiseSuppressor?.enabled == true,
                    echoCancelerActive = echoCanceler?.enabled == true,
                    internalAudioActive = internalActive
                )

                val inIdx = encoder.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val inBuf = encoder.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        inBuf.put(mixedBytes, 0, mixedBytes.size)
                        val ptsUs = (System.nanoTime() - startTimeNs).coerceAtLeast(0L) / 1000L
                        encoder.queueInputBuffer(inIdx, 0, mixedBytes.size, ptsUs, 0)
                    }
                }

                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 0)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val fmt = encoder.outputFormat
                            onAacFormatReady(fmt)
                            val csd = fmt.getByteBuffer("csd-0")
                            if (csd != null && !csdSent) {
                                val bytes = ByteArray(csd.remaining())
                                csd.duplicate().get(bytes)
                                val headerPkt = FlvMuxer.createAacSequenceHeader(bytes, 0L)
                                onAacPacket(headerPkt, bytes, bufferInfo)
                                csdSent = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                val tsMs = bufferInfo.presentationTimeUs / 1000L
                                if (isConfig && !csdSent) {
                                    val csd = ByteArray(bufferInfo.size)
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.get(csd)
                                    val headerPkt = FlvMuxer.createAacSequenceHeader(csd, tsMs)
                                    onAacPacket(headerPkt, csd, bufferInfo)
                                    csdSent = true
                                } else if (!isConfig) {
                                    val raw = ByteArray(bufferInfo.size)
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.get(raw)
                                    val pkt = FlvMuxer.createAacFramePacket(
                                        ByteBuffer.wrap(raw),
                                        raw.size,
                                        0,
                                        tsMs
                                    )
                                    onAacPacket(pkt, raw, bufferInfo)
                                }
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                        }
                        else -> break
                    }
                }
            }
        }
    }

    private fun nextBgmSample(): Short? {
        synchronized(bgmPcmLock) {
            if (bgmPcmBuffer.isEmpty()) return null
            val sample = bgmPcmBuffer[bgmCursor]
            bgmCursor = (bgmCursor + 1) % bgmPcmBuffer.size
            return sample
        }
    }

    private fun decodeUriToMono44100Pcm(uri: Uri): ShortArray {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = fmt
                    break
                }
            }
            if (trackIndex < 0 || trackFormat == null) return ShortArray(0)
            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return ShortArray(0)
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            val maxSamples = SAMPLE_RATE * 45 // Cap preloaded loop at 45s to keep memory safe
            val outSamples = ArrayList<Short>(SAMPLE_RATE * 10)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            while (!outputDone && outSamples.size < maxSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val temp = ShortArray(shortBuf.remaining())
                        shortBuf.get(temp)
                        var idx = 0
                        while (idx < temp.size && outSamples.size < maxSamples) {
                            outSamples.add(temp[idx])
                            idx += channels
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }
            codec.stop()
            codec.release()
            outSamples.toShortArray()
        } catch (e: Exception) {
            Log.w("AudioMixer", "Failed to decode BGM track: ${e.message}")
            ShortArray(0)
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    fun stop() {
        mixerJob?.cancel()
        mixerJob = null
        try { noiseSuppressor?.release() } catch (_: Exception) {}
        try { echoCanceler?.release() } catch (_: Exception) {}
        noiseSuppressor = null
        echoCanceler = null
        try { micRecord?.stop() } catch (_: Exception) {}
        try { micRecord?.release() } catch (_: Exception) {}
        micRecord = null
        try { sysRecord?.stop() } catch (_: Exception) {}
        try { sysRecord?.release() } catch (_: Exception) {}
        sysRecord = null
        try { aacEncoder?.stop() } catch (_: Exception) {}
        try { aacEncoder?.release() } catch (_: Exception) {}
        aacEncoder = null
        _meters.value = AudioMeterState()
    }

    companion object {
        const val SAMPLE_RATE = 44100
        const val FRAME_SAMPLES = 1024
    }
}
