package com.example.streaming

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

data class FlvPacket(
    val type: Int, // 8 = audio, 9 = video, 18 = script
    val timestampMs: Long,
    val payload: ByteArray,
    val isKeyFrame: Boolean = false,
    val isHeader: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FlvPacket) return false
        return type == other.type && timestampMs == other.timestampMs && isKeyFrame == other.isKeyFrame && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * type + timestampMs.hashCode()
}

/**
 * Converts raw MediaCodec H.264/AVC and AAC output buffers into RTMP-ready FLV payloads.
 */
object FlvMuxer {
    const val TYPE_AUDIO = 8
    const val TYPE_VIDEO = 9
    const val TYPE_SCRIPT = 18

    fun createAvcSequenceHeader(sps: ByteArray, pps: ByteArray, timestampMs: Long): FlvPacket {
        val cleanSps = stripStartCode(sps)
        val cleanPps = stripStartCode(pps)
        val out = ByteArrayOutputStream(32 + cleanSps.size + cleanPps.size)
        // VideoTagHeader: FrameType=1 (keyframe), CodecID=7 (AVC) -> 0x17
        out.write(0x17)
        // AVCPacketType = 0 (AVC sequence header)
        out.write(0x00)
        // CompositionTime = 0
        out.write(0x00); out.write(0x00); out.write(0x00)
        // AVCDecoderConfigurationRecord
        out.write(0x01) // configurationVersion
        out.write(if (cleanSps.size > 1) cleanSps[1].toInt() else 0x42) // AVCProfileIndication
        out.write(if (cleanSps.size > 2) cleanSps[2].toInt() else 0x00) // profile_compatibility
        out.write(if (cleanSps.size > 3) cleanSps[3].toInt() else 0x1F) // AVCLevelIndication
        out.write(0xFF) // lengthSizeMinusOne = 3 (4 bytes)
        out.write(0xE1) // numOfSequenceParameterSets = 1
        out.write((cleanSps.size shr 8) and 0xFF)
        out.write(cleanSps.size and 0xFF)
        out.write(cleanSps)
        out.write(0x01) // numOfPictureParameterSets = 1
        out.write((cleanPps.size shr 8) and 0xFF)
        out.write(cleanPps.size and 0xFF)
        out.write(cleanPps)

        return FlvPacket(
            type = TYPE_VIDEO,
            timestampMs = timestampMs,
            payload = out.toByteArray(),
            isKeyFrame = true,
            isHeader = true
        )
    }

    fun createAvcFramePacket(
        buffer: ByteBuffer,
        size: Int,
        offset: Int,
        timestampMs: Long,
        isKeyFrame: Boolean
    ): FlvPacket {
        val raw = ByteArray(size)
        val dup = buffer.duplicate()
        dup.position(offset)
        dup.get(raw, 0, size)

        val nalus = splitAnnexBNalus(raw)
        val out = ByteArrayOutputStream(size + 16)
        out.write(if (isKeyFrame) 0x17 else 0x27)
        out.write(0x01) // AVCPacketType = 1 (AVC NALU)
        out.write(0x00); out.write(0x00); out.write(0x00) // CompositionTime = 0

        for (nalu in nalus) {
            if (nalu.isEmpty()) continue
            val len = nalu.size
            out.write((len shr 24) and 0xFF)
            out.write((len shr 16) and 0xFF)
            out.write((len shr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write(nalu)
        }

        return FlvPacket(
            type = TYPE_VIDEO,
            timestampMs = timestampMs,
            payload = out.toByteArray(),
            isKeyFrame = isKeyFrame,
            isHeader = false
        )
    }

    fun createAacSequenceHeader(csd0: ByteArray, timestampMs: Long): FlvPacket {
        val out = ByteArrayOutputStream(2 + csd0.size)
        // SoundFormat=10 (AAC), SoundRate=3 (44kHz), SoundSize=1 (16-bit), SoundType=1 (stereo) -> 0xAF
        out.write(0xAF)
        out.write(0x00) // AACPacketType = 0 (sequence header)
        out.write(csd0)
        return FlvPacket(
            type = TYPE_AUDIO,
            timestampMs = timestampMs,
            payload = out.toByteArray(),
            isKeyFrame = false,
            isHeader = true
        )
    }

    fun createAacFramePacket(
        buffer: ByteBuffer,
        size: Int,
        offset: Int,
        timestampMs: Long
    ): FlvPacket {
        val payload = ByteArray(2 + size)
        payload[0] = 0xAF.toByte()
        payload[1] = 0x01 // AACPacketType = 1 (raw)
        val dup = buffer.duplicate()
        dup.position(offset)
        dup.get(payload, 2, size)
        return FlvPacket(
            type = TYPE_AUDIO,
            timestampMs = timestampMs,
            payload = payload,
            isKeyFrame = false,
            isHeader = false
        )
    }

    private fun stripStartCode(data: ByteArray): ByteArray {
        var idx = 0
        if (data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 1.toByte()) {
            idx = 4
        } else if (data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte()) {
            idx = 3
        }
        return if (idx == 0) data else data.copyOfRange(idx, data.size)
    }

    private fun splitAnnexBNalus(data: ByteArray): List<ByteArray> {
        val result = ArrayList<ByteArray>(2)
        var i = 0
        var naluStart = -1
        while (i < data.size) {
            val is4Byte = i + 3 < data.size && data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()
            val is3Byte = !is4Byte && i + 2 < data.size && data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 1.toByte()
            if (is4Byte || is3Byte) {
                if (naluStart >= 0 && i > naluStart) {
                    result.add(data.copyOfRange(naluStart, i))
                }
                i += if (is4Byte) 4 else 3
                naluStart = i
            } else {
                i++
            }
        }
        if (naluStart in 0 until data.size) {
            result.add(data.copyOfRange(naluStart, data.size))
        } else if (naluStart == -1 && data.isNotEmpty()) {
            result.add(data)
        }
        return result
    }
}
