package com.example.streaming

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class DestinationConnectionState(val label: String) {
    IDLE("Ready"),
    CONNECTING("Connecting"),
    LIVE("Live"),
    RECONNECTING("Reconnecting"),
    ERROR("Error")
}

data class DestinationRuntimeStatus(
    val destinationId: String,
    val label: String,
    val state: DestinationConnectionState,
    val throughputKbps: Int = 0,
    val droppedFrames: Long = 0L,
    val message: String = ""
)

data class TargetEndpoint(
    val id: String,
    val label: String,
    val rtmpBaseUrl: String,
    val streamKey: String
) {
    fun fullUrl(): String {
        val base = rtmpBaseUrl.trim().trimEnd('/')
        val key = streamKey.trim().trimStart('/')
        return "$base/$key"
    }
}

/**
 * Dispatches FLV packets concurrently to multiple RTMP/RTMPS endpoints with
 * configurable stream delay buffering, auto-reconnection, and backpressure reporting.
 */
class MultiRtmpDispatcher {
    private val _statuses = MutableStateFlow<Map<String, DestinationRuntimeStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, DestinationRuntimeStatus>> = _statuses.asStateFlow()

    private val publishers = mutableListOf<EndpointPublisher>()
    @Volatile private var latestVideoHeader: FlvPacket? = null
    @Volatile private var latestAudioHeader: FlvPacket? = null
    @Volatile private var streamDelayMs: Long = 0L
    @Volatile private var autoReconnect: Boolean = true
    private val delayQueue = LinkedBlockingDeque<Pair<Long, FlvPacket>>(4096)
    private var delayJob: Job? = null

    fun start(
        scope: CoroutineScope,
        endpoints: List<TargetEndpoint>,
        width: Int,
        height: Int,
        fps: Int,
        bitrateKbps: Int,
        delaySeconds: Int,
        autoReconnectEnabled: Boolean
    ) {
        stop()
        streamDelayMs = delaySeconds.coerceIn(0, 30) * 1000L
        autoReconnect = autoReconnectEnabled

        val initialMap = endpoints.associate { ep ->
            ep.id to DestinationRuntimeStatus(
                destinationId = ep.id,
                label = ep.label,
                state = DestinationConnectionState.CONNECTING
            )
        }
        _statuses.value = initialMap

        endpoints.forEach { ep ->
            val pub = EndpointPublisher(
                endpoint = ep,
                width = width,
                height = height,
                fps = fps,
                bitrateKbps = bitrateKbps,
                onStatusUpdate = { status ->
                    _statuses.value = _statuses.value.toMutableMap().apply { put(ep.id, status) }
                }
            )
            publishers.add(pub)
            pub.start(scope)
        }

        if (streamDelayMs > 0L) {
            delayJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    val head = delayQueue.peekFirst()
                    if (head == null) {
                        delay(20L)
                        continue
                    }
                    val releaseAt = head.first + streamDelayMs
                    val now = System.currentTimeMillis()
                    if (now >= releaseAt) {
                        delayQueue.pollFirst()
                        fanOut(head.second)
                    } else {
                        delay(minOf(30L, releaseAt - now))
                    }
                }
            }
        }
    }

    fun updateDelaySeconds(seconds: Int) {
        streamDelayMs = seconds.coerceIn(0, 30) * 1000L
    }

    fun submitPacket(packet: FlvPacket) {
        if (packet.isHeader) {
            if (packet.type == FlvMuxer.TYPE_VIDEO) latestVideoHeader = packet
            if (packet.type == FlvMuxer.TYPE_AUDIO) latestAudioHeader = packet
        }
        if (streamDelayMs <= 0L) {
            fanOut(packet)
        } else {
            if (delayQueue.remainingCapacity() == 0) {
                delayQueue.pollFirst()
            }
            delayQueue.offerLast(System.currentTimeMillis() to packet)
        }
    }

    private fun fanOut(packet: FlvPacket) {
        for (pub in publishers) {
            pub.enqueue(packet)
        }
    }

    fun aggregateThroughputKbps(): Int =
        _statuses.value.values.sumOf { it.throughputKbps }

    fun aggregateDroppedFrames(): Long =
        _statuses.value.values.sumOf { it.droppedFrames }

    fun maxQueueBackpressureRatio(): Float =
        publishers.maxOfOrNull { it.queueFillRatio() } ?: 0f

    fun stop() {
        delayJob?.cancel()
        delayJob = null
        delayQueue.clear()
        publishers.forEach { it.stop() }
        publishers.clear()
        latestVideoHeader = null
        latestAudioHeader = null
        _statuses.value = emptyMap()
    }

    private inner class EndpointPublisher(
        private val endpoint: TargetEndpoint,
        private val width: Int,
        private val height: Int,
        private val fps: Int,
        private val bitrateKbps: Int,
        private val onStatusUpdate: (DestinationRuntimeStatus) -> Unit
    ) {
        private val queue = LinkedBlockingDeque<FlvPacket>(240)
        private val dropped = AtomicLong(0L)
        private val client = RtmpClient()
        private var job: Job? = null

        fun queueFillRatio(): Float = queue.size / 240f

        fun enqueue(packet: FlvPacket) {
            if (packet.isHeader) {
                queue.offerFirst(packet)
                return
            }
            if (!queue.offerLast(packet)) {
                // Drop oldest non-header video packet on backpressure
                val removed = queue.pollFirst()
                if (removed?.isHeader == true) {
                    queue.offerFirst(removed)
                }
                dropped.incrementAndGet()
            }
        }

        fun start(scope: CoroutineScope) {
            job = scope.launch(Dispatchers.IO) {
                var backoffMs = 1500L
                while (isActive) {
                    try {
                        onStatusUpdate(
                            DestinationRuntimeStatus(
                                endpoint.id, endpoint.label, DestinationConnectionState.CONNECTING,
                                droppedFrames = dropped.get(), message = "Handshaking RTMP..."
                            )
                        )
                        client.connectAndPublish(
                            fullUrl = endpoint.fullUrl(),
                            width = width,
                            height = height,
                            fps = fps,
                            videoBitrateKbps = bitrateKbps
                        )
                        backoffMs = 1500L
                        latestVideoHeader?.let { client.sendFlvPacket(it) }
                        latestAudioHeader?.let { client.sendFlvPacket(it) }

                        var bytesWindow = 0L
                        var windowStart = System.currentTimeMillis()
                        var lastKbps = 0

                        onStatusUpdate(
                            DestinationRuntimeStatus(
                                endpoint.id, endpoint.label, DestinationConnectionState.LIVE,
                                throughputKbps = 0, droppedFrames = dropped.get(), message = "Streaming"
                            )
                        )

                        while (isActive && client.isConnected()) {
                            val pkt = queue.pollFirst(250, TimeUnit.MILLISECONDS)
                            if (pkt != null) {
                                bytesWindow += client.sendFlvPacket(pkt)
                            }
                            val now = System.currentTimeMillis()
                            if (now - windowStart >= 1000L) {
                                lastKbps = ((bytesWindow * 8) / (now - windowStart).coerceAtLeast(1L)).toInt()
                                bytesWindow = 0L
                                windowStart = now
                                onStatusUpdate(
                                    DestinationRuntimeStatus(
                                        endpoint.id, endpoint.label, DestinationConnectionState.LIVE,
                                        throughputKbps = lastKbps, droppedFrames = dropped.get(), message = "Streaming"
                                    )
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("MultiRtmp", "Endpoint ${endpoint.label} error: ${e.message}")
                        client.close()
                        if (!autoReconnect || !isActive) {
                            onStatusUpdate(
                                DestinationRuntimeStatus(
                                    endpoint.id, endpoint.label, DestinationConnectionState.ERROR,
                                    droppedFrames = dropped.get(), message = e.localizedMessage ?: "Connection failed"
                                )
                            )
                            break
                        }
                        onStatusUpdate(
                            DestinationRuntimeStatus(
                                endpoint.id, endpoint.label, DestinationConnectionState.RECONNECTING,
                                droppedFrames = dropped.get(), message = "Reconnecting in ${backoffMs / 1000}s"
                            )
                        )
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2).coerceAtMost(15000L)
                    }
                }
            }
        }

        fun stop() {
            job?.cancel()
            job = null
            client.close()
            queue.clear()
        }
    }
}
