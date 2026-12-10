package com.signa.device

import com.signa.camera.AppClock
import com.signa.protocol.DecodeResult
import com.signa.protocol.MessageType
import com.signa.protocol.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** What the glasses said about themselves in HELLO. */
data class GlassesInfo(val deviceId: String, val fwVersion: String, val board: String, val remote: String)

sealed interface GlassesLinkState {
    /** Server listening, no glasses. The app works normally without them (AGENTS.md rule 3). */
    data class Waiting(val port: Int) : GlassesLinkState
    data class Connected(val info: GlassesInfo, val synced: Boolean) : GlassesLinkState
    data class Failed(val reason: String) : GlassesLinkState
    data object Stopped : GlassesLinkState
}

/** A FRAME as received: JPEG bytes and its capture time already on the app timeline. */
class GlassesFrame(
    val index: Long,
    val captureTimeUs: Long,
    val receivedUs: Long,
    val width: Int,
    val height: Int,
    val jpeg: ByteArray,
)

data class GlassesStats(
    val framesReceived: Long = 0,
    val framesBeforeSync: Long = 0,
    val captureToReceived: LatencyStats.Summary? = null,
    val sync: TimeSync.Estimate? = null,
    /** Latest STATUS payload from the glasses (rssi_dbm, fps_actual, frames_dropped, temp_c…). */
    val status: Map<String, Any?> = emptyMap(),
)

/** Stream settings sent in CONFIG (protocol §4, defaults §7). */
data class GlassesStreamConfig(
    val resolution: String = "VGA",
    val fpsTarget: Int = 15,
    val jpegQuality: Int = 12,
    val statusIntervalMs: Int = 1000,
)

/**
 * App side of protocol v1: WebSocket server on [port], path `/signa`. One pair of glasses at a time;
 * a new connection replaces the old one (fast recovery after a glasses reboot).
 *
 * Lifecycle per connection (spec §5): HELLO → HELLO_ACK → CONFIG(stream) → time sync bursts every 5 s.
 * Heartbeat both ways every 1 s; 3 s of silence closes the connection.
 */
class GlassesServer(
    private val port: Int = 8765,
    initialConfig: GlassesStreamConfig = GlassesStreamConfig(),
    private val appVersion: String = "0.1.0",
) {
    private val _state = MutableStateFlow<GlassesLinkState>(GlassesLinkState.Stopped)
    val state: StateFlow<GlassesLinkState> = _state

    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<GlassesStreamConfig> = _config

    private val _stats = MutableStateFlow(GlassesStats())
    val stats: StateFlow<GlassesStats> = _stats

    /** Newest frame only: a slow collector never makes frames queue (protocol §7). */
    private val _frames = MutableSharedFlow<GlassesFrame>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val frames: SharedFlow<GlassesFrame> = _frames

    private val timeSync = TimeSync()
    private val latency = LatencyStats()
    private val seq = AtomicLong(0)
    private val framesReceived = AtomicLong(0)
    private val framesBeforeSync = AtomicLong(0)

    @Volatile private var current: WebSocket? = null
    @Volatile private var info: GlassesInfo? = null
    @Volatile private var lastRxUs = 0L
    private var scope: CoroutineScope? = null
    private var linkJob: Job? = null
    private var server: Server? = null

    fun start() {
        if (server != null) return
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server = Server(InetSocketAddress(port)).apply {
            isReuseAddr = true
            isTcpNoDelay = true
            connectionLostTimeout = 0 // we run the protocol heartbeat ourselves
            start()
        }
    }

    fun stop() {
        server?.let { runCatching { it.stop(500) } }
        server = null
        scope?.cancel()
        scope = null
        current = null
        _state.value = GlassesLinkState.Stopped
    }

    private fun send(conn: WebSocket, type: Int, payload: ByteArray = ByteArray(0)) {
        if (conn.isOpen) conn.send(Protocol.encodeHeader(type, seq.getAndIncrement() and 0xFFFF_FFFFL, AppClock.nowUs(), payload))
    }

    private fun sendJson(conn: WebSocket, type: Int, json: JSONObject) = send(conn, type, json.toString().toByteArray())

    private fun onHello(conn: WebSocket, json: JSONObject) {
        val version = json.optInt("protocol_version", -1)
        if (version != Protocol.VERSION) {
            sendJson(conn, MessageType.HELLO_ACK, JSONObject().put("accepted", false).put("reason", "protocol_version $version not supported").put("app_version", appVersion))
            conn.close(1002, "protocol version")
            return
        }
        val i = GlassesInfo(json.optString("device_id"), json.optString("fw_version"), json.optString("board"), conn.remoteSocketAddress?.address?.hostAddress ?: "?")
        info = i
        sendJson(conn, MessageType.HELLO_ACK, JSONObject().put("accepted", true).put("reason", "").put("app_version", appVersion))
        sendConfig(conn)
        _state.value = GlassesLinkState.Connected(i, synced = false)
        startLinkLoop(conn)
    }

    /** Changes stream settings; applied immediately if glasses are connected (CONFIG, spec §4). */
    fun updateConfig(newConfig: GlassesStreamConfig) {
        _config.value = newConfig
        latency.clear()
        current?.takeIf { info != null }?.let { sendConfig(it) }
    }

    private fun sendConfig(conn: WebSocket) {
        val c = _config.value
        sendJson(
            conn, MessageType.CONFIG,
            JSONObject().put("stream", true).put("resolution", c.resolution).put("fps_target", c.fpsTarget)
                .put("jpeg_quality", c.jpegQuality).put("status_interval_ms", c.statusIntervalMs),
        )
    }

    /** Heartbeat, timeout and time-sync bursts for one connection. */
    private fun startLinkLoop(conn: WebSocket) {
        linkJob?.cancel()
        linkJob = scope?.launch {
            var nextSyncUs = 0L
            var nextHeartbeatUs = 0L
            while (isActive && conn.isOpen) {
                val now = AppClock.nowUs()
                if (now - lastRxUs > LINK_TIMEOUT_US) {
                    conn.close(1001, "no message for 3 s")
                    break
                }
                if (now >= nextHeartbeatUs) {
                    send(conn, MessageType.HEARTBEAT)
                    nextHeartbeatUs = now + HEARTBEAT_US
                }
                if (now >= nextSyncUs) {
                    repeat(SYNC_BURST) {
                        send(conn, MessageType.TIME_SYNC_REQ, Protocol.encodeTimeSyncReq(AppClock.nowUs()))
                        delay(SYNC_SPACING_MS)
                    }
                    delay(SYNC_SETTLE_MS)
                    if (timeSync.finishBurst()) {
                        _stats.value = _stats.value.copy(sync = timeSync.estimate)
                        info?.let { _state.value = GlassesLinkState.Connected(it, synced = true) }
                    }
                    nextSyncUs = AppClock.nowUs() + SYNC_INTERVAL_US
                }
                delay(100)
            }
        }
    }

    private fun onFrame(tUs: Long, payload: ByteArray) {
        val fi = (Protocol.decodeFrameInfo(payload) as? DecodeResult.Ok)?.value ?: return
        if (fi.format != Protocol.FORMAT_JPEG) return
        val received = AppClock.nowUs()
        val capture = timeSync.toAppUs(tUs)
        if (capture == null) {
            framesBeforeSync.incrementAndGet() // never stamp with arrival time (protocol §6, AGENTS.md §6)
            return
        }
        val index = framesReceived.getAndIncrement()
        latency.add(received - capture)
        _frames.tryEmit(GlassesFrame(index, capture, received, fi.width, fi.height, payload.copyOfRange(fi.imageOffset, payload.size)))
        if (index % 10 == 0L) publishStats()
    }

    private fun publishStats() {
        _stats.value = _stats.value.copy(
            framesReceived = framesReceived.get(),
            framesBeforeSync = framesBeforeSync.get(),
            captureToReceived = latency.snapshot(),
            sync = timeSync.estimate,
        )
    }

    private fun onMessage(conn: WebSocket, bytes: ByteArray) {
        if (conn !== current) return
        val h = (Protocol.decodeHeader(bytes) as? DecodeResult.Ok)?.value ?: return
        lastRxUs = AppClock.nowUs()
        when (h.type) {
            MessageType.HELLO -> runCatching { JSONObject(String(h.payload)) }.onSuccess { onHello(conn, it) }
            MessageType.FRAME -> onFrame(h.tUs, h.payload)
            MessageType.TIME_SYNC_RESP -> (Protocol.decodeTimeSyncResp(h.payload) as? DecodeResult.Ok)?.value?.let {
                timeSync.add(TimeSync.Sample(it.appTUs, it.devTUs, AppClock.nowUs()))
            }
            MessageType.STATUS -> runCatching { JSONObject(String(h.payload)) }.onSuccess { j ->
                _stats.value = _stats.value.copy(status = j.keys().asSequence().associateWith { k -> j.opt(k).takeUnless { it == JSONObject.NULL } })
                publishStats()
            }
            MessageType.HEARTBEAT, MessageType.CONFIG_ACK, MessageType.ERROR -> Unit
            else -> Unit // unknown types are ignored, not fatal (spec §4)
        }
    }

    private inner class Server(address: InetSocketAddress) : WebSocketServer(address) {
        override fun onStart() {
            _state.value = GlassesLinkState.Waiting(port)
        }

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            if (handshake.resourceDescriptor != "/signa") {
                conn.close(1008, "wrong path")
                return
            }
            current?.takeIf { it !== conn }?.close(1001, "replaced by a new connection")
            current = conn
            lastRxUs = AppClock.nowUs()
            timeSync.reset()
            latency.clear()
            framesReceived.set(0)
            framesBeforeSync.set(0)
            _stats.value = GlassesStats()
        }

        override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
            if (conn === current) {
                current = null
                info = null
                linkJob?.cancel()
                _state.value = GlassesLinkState.Waiting(port)
            }
        }

        override fun onMessage(conn: WebSocket, message: String) = Unit // protocol v1 is binary only

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            val bytes = ByteArray(message.remaining()).also { message.get(it) }
            this@GlassesServer.onMessage(conn, bytes)
        }

        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn == null) _state.value = GlassesLinkState.Failed("server: ${ex.message ?: ex.javaClass.simpleName}")
        }
    }

    private companion object {
        const val HEARTBEAT_US = 1_000_000L
        const val LINK_TIMEOUT_US = 3_000_000L
        const val SYNC_INTERVAL_US = 5_000_000L
        const val SYNC_BURST = 8
        const val SYNC_SPACING_MS = 30L
        const val SYNC_SETTLE_MS = 300L
    }
}
