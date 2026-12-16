package com.example.streaming

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Random
import javax.net.ssl.SSLSocketFactory

/**
 * Pure Kotlin RTMP 1.0 / RTMPS client supporting handshake, AMF0 publish commands,
 * metadata frames, and chunked FLV audio/video transmission.
 */
class RtmpClient {
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    private var chunkSize = 4096
    private var transactionId = 1.0
    private var streamId = 1
    @Volatile private var connected = false

    fun isConnected(): Boolean = connected && socket?.isConnected == true && socket?.isClosed == false

    fun connectAndPublish(
        fullUrl: String,
        width: Int,
        height: Int,
        fps: Int,
        videoBitrateKbps: Int
    ) {
        val parsed = parseRtmpUrl(fullUrl)
        val sock = if (parsed.tls) {
            SSLSocketFactory.getDefault().createSocket().apply {
                connect(InetSocketAddress(parsed.host, parsed.port), 8000)
                soTimeout = 10000
            }
        } else {
            Socket().apply {
                connect(InetSocketAddress(parsed.host, parsed.port), 8000)
                soTimeout = 10000
            }
        }
        sock.tcpNoDelay = true
        sock.sendBufferSize = 256 * 1024
        socket = sock
        input = BufferedInputStream(sock.getInputStream(), 16384)
        output = BufferedOutputStream(sock.getOutputStream(), 32768)

        performHandshake(input!!, output!!)
        sendSetChunkSize(output!!, chunkSize)
        sendConnectCommand(output!!, parsed.app, parsed.tcUrl)
        readResponsesUntilAck(input!!, targetTxn = 1.0)

        sendReleaseStream(output!!, parsed.streamKey)
        sendFcPublish(output!!, parsed.streamKey)
        val createStreamTxn = nextTxn()
        sendCreateStream(output!!, createStreamTxn)
        readResponsesUntilAck(input!!, targetTxn = createStreamTxn)

        sendPublish(output!!, parsed.streamKey)
        sendMetadata(output!!, width, height, fps, videoBitrateKbps)
        output!!.flush()
        connected = true
    }

    fun sendFlvPacket(packet: FlvPacket): Int {
        val out = output ?: throw IllegalStateException("RTMP output not initialized")
        val chunkStreamId = when (packet.type) {
            FlvMuxer.TYPE_AUDIO -> 4
            FlvMuxer.TYPE_VIDEO -> 6
            else -> 5
        }
        writeChunkedMessage(
            out = out,
            csid = chunkStreamId,
            timestampMs = packet.timestampMs,
            messageTypeId = packet.type,
            messageStreamId = streamId,
            payload = packet.payload
        )
        out.flush()
        return packet.payload.size
    }

    fun close() {
        connected = false
        try { output?.flush() } catch (_: Exception) {}
        try { input?.close() } catch (_: Exception) {}
        try { output?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        input = null
        output = null
        socket = null
    }

    private fun performHandshake(ins: InputStream, out: OutputStream) {
        out.write(0x03) // C0
        val c1 = ByteArray(1536)
        Random().nextBytes(c1)
        // Zero timestamp + version
        for (i in 0 until 8) c1[i] = 0
        out.write(c1)
        out.flush()

        val s0 = ins.read()
        if (s0 != 0x03) throw IllegalStateException("Unsupported RTMP server version: $s0")
        val s1 = readExact(ins, 1536)
        // C2 echoes S1
        out.write(s1)
        out.flush()
        // Read S2
        readExact(ins, 1536)
    }

    private fun sendSetChunkSize(out: OutputStream, size: Int) {
        val payload = byteArrayOf(
            ((size shr 24) and 0x7F).toByte(),
            ((size shr 16) and 0xFF).toByte(),
            ((size shr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte()
        )
        writeChunkedMessage(out, csid = 2, timestampMs = 0L, messageTypeId = 1, messageStreamId = 0, payload = payload)
    }

    private fun sendConnectCommand(out: OutputStream, app: String, tcUrl: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "connect")
        writeAmfNumber(amf, nextTxn())
        amf.write(0x03) // Object start
        writeAmfProperty(amf, "app", app)
        writeAmfProperty(amf, "flashVer", "FMLE/3.0 (compatible; StreamXUP)")
        writeAmfProperty(amf, "tcUrl", tcUrl)
        writeAmfPropertyNumber(amf, "fpad", 0.0)
        writeAmfPropertyNumber(amf, "audioCodecs", 1024.0)
        writeAmfPropertyNumber(amf, "videoCodecs", 128.0)
        amf.write(0x00); amf.write(0x00); amf.write(0x09) // Object end
        writeChunkedMessage(out, csid = 3, timestampMs = 0L, messageTypeId = 20, messageStreamId = 0, payload = amf.toByteArray())
        out.flush()
    }

    private fun sendReleaseStream(out: OutputStream, streamKey: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "releaseStream")
        writeAmfNumber(amf, nextTxn())
        amf.write(0x05) // null
        writeAmfString(amf, streamKey)
        writeChunkedMessage(out, csid = 3, timestampMs = 0L, messageTypeId = 20, messageStreamId = 0, payload = amf.toByteArray())
    }

    private fun sendFcPublish(out: OutputStream, streamKey: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "FCPublish")
        writeAmfNumber(amf, nextTxn())
        amf.write(0x05)
        writeAmfString(amf, streamKey)
        writeChunkedMessage(out, csid = 3, timestampMs = 0L, messageTypeId = 20, messageStreamId = 0, payload = amf.toByteArray())
    }

    private fun sendCreateStream(out: OutputStream, txn: Double) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "createStream")
        writeAmfNumber(amf, txn)
        amf.write(0x05)
        writeChunkedMessage(out, csid = 3, timestampMs = 0L, messageTypeId = 20, messageStreamId = 0, payload = amf.toByteArray())
        out.flush()
    }

    private fun sendPublish(out: OutputStream, streamKey: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "publish")
        writeAmfNumber(amf, nextTxn())
        amf.write(0x05)
        writeAmfString(amf, streamKey)
        writeAmfString(amf, "live")
        writeChunkedMessage(out, csid = 4, timestampMs = 0L, messageTypeId = 20, messageStreamId = streamId, payload = amf.toByteArray())
    }

    private fun sendMetadata(out: OutputStream, width: Int, height: Int, fps: Int, videoBitrateKbps: Int) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "@setDataFrame")
        writeAmfString(amf, "onMetaData")
        amf.write(0x08) // ECMA array
        amf.write(0x00); amf.write(0x00); amf.write(0x00); amf.write(0x07)
        writeAmfPropertyNumber(amf, "width", width.toDouble())
        writeAmfPropertyNumber(amf, "height", height.toDouble())
        writeAmfPropertyNumber(amf, "framerate", fps.toDouble())
        writeAmfPropertyNumber(amf, "videocodecid", 7.0)
        writeAmfPropertyNumber(amf, "videodatarate", videoBitrateKbps.toDouble())
        writeAmfPropertyNumber(amf, "audiocodecid", 10.0)
        writeAmfPropertyNumber(amf, "audiodatarate", 128.0)
        amf.write(0x00); amf.write(0x00); amf.write(0x09)
        writeChunkedMessage(out, csid = 4, timestampMs = 0L, messageTypeId = 18, messageStreamId = streamId, payload = amf.toByteArray())
    }

    private fun readResponsesUntilAck(ins: InputStream, targetTxn: Double) {
        // Read server control / command responses safely up to a reasonable packet cap
        for (attempt in 0 until 24) {
            val basicHeader = ins.read()
            if (basicHeader < 0) throw EOFException("RTMP connection closed during handshake")
            val fmt = (basicHeader ushr 6) and 0x03
            val csidRaw = basicHeader and 0x3F
            if (csidRaw == 0) ins.read() else if (csidRaw == 1) { ins.read(); ins.read() }

            val headerSize = when (fmt) {
                0 -> 11
                1 -> 7
                2 -> 3
                else -> 0
            }
            val msgHeader = if (headerSize > 0) readExact(ins, headerSize) else ByteArray(0)
            var msgLength = 0
            var msgType = 0
            if (fmt == 0 || fmt == 1) {
                msgLength = ((msgHeader[3].toInt() and 0xFF) shl 16) or
                    ((msgHeader[4].toInt() and 0xFF) shl 8) or
                    (msgHeader[5].toInt() and 0xFF)
                msgType = msgHeader[6].toInt() and 0xFF
            }
            if (fmt <= 2 && msgHeader.size >= 3) {
                val ts = ((msgHeader[0].toInt() and 0xFF) shl 16) or
                    ((msgHeader[1].toInt() and 0xFF) shl 8) or
                    (msgHeader[2].toInt() and 0xFF)
                if (ts == 0xFFFFFF) readExact(ins, 4)
            }
            if (msgLength > 0 && msgLength < 65536) {
                val body = readExact(ins, minOf(msgLength, chunkSize))
                if (msgType == 1 && body.size >= 4) {
                    // Server chunk size update ignored on read-ack loop; we only send minimal handshake
                }
                if (msgType == 20) {
                    val str = String(body, StandardCharsets.UTF_8)
                    if (str.contains("_result")) return
                    if (str.contains("_error")) throw IllegalStateException("RTMP server rejected command (txn=$targetTxn)")
                }
            } else if (attempt > 6) {
                return
            }
        }
    }

    private fun writeChunkedMessage(
        out: OutputStream,
        csid: Int,
        timestampMs: Long,
        messageTypeId: Int,
        messageStreamId: Int,
        payload: ByteArray
    ) {
        val ts = timestampMs.coerceAtLeast(0L)
        val hasExtendedTs = ts >= 0xFFFFFFL
        val headerTs = if (hasExtendedTs) 0xFFFFFF else ts.toInt()
        val length = payload.size

        // Type 0 chunk header (12 bytes + optional 4 byte extended timestamp)
        out.write(csid and 0x3F) // fmt = 0
        out.write((headerTs shr 16) and 0xFF)
        out.write((headerTs shr 8) and 0xFF)
        out.write(headerTs and 0xFF)
        out.write((length shr 16) and 0xFF)
        out.write((length shr 8) and 0xFF)
        out.write(length and 0xFF)
        out.write(messageTypeId and 0xFF)
        // Little-endian message stream ID
        out.write(messageStreamId and 0xFF)
        out.write((messageStreamId shr 8) and 0xFF)
        out.write((messageStreamId shr 16) and 0xFF)
        out.write((messageStreamId shr 24) and 0xFF)

        if (hasExtendedTs) {
            writeInt32BE(out, ts.toInt())
        }

        var offset = 0
        while (offset < length) {
            val toWrite = minOf(chunkSize, length - offset)
            if (offset > 0) {
                // Type 3 continuation header
                out.write(0xC0 or (csid and 0x3F))
                if (hasExtendedTs) writeInt32BE(out, ts.toInt())
            }
            out.write(payload, offset, toWrite)
            offset += toWrite
        }
    }

    private fun writeInt32BE(out: OutputStream, value: Int) {
        out.write((value shr 24) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun nextTxn(): Double = transactionId++

    private fun writeAmfString(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        out.write(0x02)
        out.write((bytes.size shr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun writeAmfNumber(out: ByteArrayOutputStream, value: Double) {
        out.write(0x00)
        val bits = java.lang.Double.doubleToLongBits(value)
        for (shift in 56 downTo 0 step 8) {
            out.write(((bits ushr shift) and 0xFFL).toInt())
        }
    }

    private fun writeAmfProperty(out: ByteArrayOutputStream, key: String, value: String) {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        out.write((keyBytes.size shr 8) and 0xFF)
        out.write(keyBytes.size and 0xFF)
        out.write(keyBytes)
        writeAmfString(out, value)
    }

    private fun writeAmfPropertyNumber(out: ByteArrayOutputStream, key: String, value: Double) {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        out.write((keyBytes.size shr 8) and 0xFF)
        out.write(keyBytes.size and 0xFF)
        out.write(keyBytes)
        writeAmfNumber(out, value)
    }

    private fun readExact(ins: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = ins.read(buf, read, count - read)
            if (n < 0) throw EOFException("Unexpected EOF reading RTMP stream")
            read += n
        }
        return buf
    }

    private data class ParsedRtmpUrl(
        val tls: Boolean,
        val host: String,
        val port: Int,
        val app: String,
        val streamKey: String,
        val tcUrl: String
    )

    private fun parseRtmpUrl(url: String): ParsedRtmpUrl {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase() ?: "rtmp"
        val tls = scheme == "rtmps"
        val host = uri.host ?: throw IllegalArgumentException("Invalid RTMP host in $url")
        val port = if (uri.port > 0) uri.port else if (tls) 443 else 1935
        val segments = (uri.path ?: "").trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.size < 2) {
            throw IllegalArgumentException("RTMP URL must include app and stream key")
        }
        val streamKey = segments.last()
        val app = segments.dropLast(1).joinToString("/")
        val tcUrl = "$scheme://$host:$port/$app"
        return ParsedRtmpUrl(tls, host, port, app, streamKey, tcUrl)
    }
}
