package dev.biliglass.data.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow
import kotlin.random.Random

interface LiveSocketConnection {
    fun send(bytes: ByteArray): Boolean
    fun close(code: Int = 1000, reason: String = "")
}

interface LiveSocketListener {
    fun onOpen()
    fun onBytes(bytes: ByteArray)
    fun onClosed(code: Int, reason: String)
    fun onFailure(error: Throwable)
}

fun interface LiveSocketFactory {
    fun open(url: String, listener: LiveSocketListener): LiveSocketConnection
}

class OkHttpLiveSocketFactory(
    private val client: OkHttpClient,
) : LiveSocketFactory {
    private val websocketClient: OkHttpClient = client.newBuilder()
        .callTimeout(0L, TimeUnit.MILLISECONDS)
        .build()

    override fun open(url: String, listener: LiveSocketListener): LiveSocketConnection {
        val request = Request.Builder().url(url).build()
        val socket = websocketClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    listener.onOpen()
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    listener.onBytes(bytes.toByteArray())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    listener.onBytes(text.encodeToByteArray())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    listener.onClosed(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    listener.onFailure(t)
                }
            },
        )
        return object : LiveSocketConnection {
            override fun send(bytes: ByteArray): Boolean = socket.send(bytes.toByteString())

            override fun close(code: Int, reason: String) {
                runCatching { socket.close(code, reason) }
            }
        }
    }
}

data class LiveReconnectPolicy(
    val baseDelayMillis: Long = 1_000L,
    val maxDelayMillis: Long = 30_000L,
    val multiplier: Double = 2.0,
    val jitterRatio: Double = 0.2,
    val maxAttempts: Int = Int.MAX_VALUE,
) {
    init {
        require(baseDelayMillis >= 0L) { "baseDelayMillis must not be negative" }
        require(maxDelayMillis >= baseDelayMillis) { "maxDelayMillis must be >= baseDelayMillis" }
        require(multiplier >= 1.0) { "multiplier must be >= 1.0" }
        require(jitterRatio in 0.0..1.0) { "jitterRatio must be within 0..1" }
        require(maxAttempts >= 0) { "maxAttempts must not be negative" }
    }

    /** [attempt] is one-based, matching the number of consecutive failed attempts. */
    fun delayMillis(attempt: Int, jitter: Double = 0.0): Long {
        val exponent = (attempt.coerceAtLeast(1) - 1).coerceAtMost(30)
        val raw = (baseDelayMillis.toDouble() * multiplier.pow(exponent.toDouble()))
            .coerceAtMost(maxDelayMillis.toDouble())
        val boundedJitter = jitter.coerceIn(-1.0, 1.0) * jitterRatio
        return (raw * (1.0 + boundedJitter)).toLong().coerceIn(0L, maxDelayMillis)
    }

    fun shouldRetry(attempt: Int): Boolean = attempt <= maxAttempts
}

enum class LiveConnectionPhase {
    Idle,
    Connecting,
    Authenticated,
    Reconnecting,
    Closed,
    Failed,
}

data class LiveConnectionStatus(
    val phase: LiveConnectionPhase = LiveConnectionPhase.Idle,
    val roomId: Long = 0L,
    val generation: Long = 0L,
    val attempt: Int = 0,
    val retryDelayMs: Long = 0L,
    val hostUrl: String? = null,
    val lastError: String? = null,
    val authenticatedAtMs: Long = 0L,
    val lastHeartbeatSentAtMs: Long = 0L,
    val lastHeartbeatAckAtMs: Long = 0L,
)

data class LiveHeartbeatState(
    val sentAtMs: Long = 0L,
    val ackAtMs: Long = 0L,
)

/**
 * Bilibili live websocket client. A connection owns one room/account generation; switching rooms
 * or closing invalidates the old generation so late callbacks and timers cannot leak events.
 */
class LiveMessageClient(
    private val socketFactory: LiveSocketFactory,
    private val scope: CoroutineScope? = null,
    private val reconnectPolicy: LiveReconnectPolicy = LiveReconnectPolicy(),
    private val deduper: LiveMessageDeduper = LiveMessageDeduper(),
    private val heartbeatIntervalMillis: Long = 30_000L,
    private val heartbeatTimeoutMillis: Long = 0L,
    private val authTimeoutMillis: Long = 10_000L,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    constructor(
        okHttpClient: OkHttpClient,
        scope: CoroutineScope? = null,
        reconnectPolicy: LiveReconnectPolicy = LiveReconnectPolicy(),
        deduper: LiveMessageDeduper = LiveMessageDeduper(),
        heartbeatIntervalMillis: Long = 30_000L,
        heartbeatTimeoutMillis: Long = 0L,
        authTimeoutMillis: Long = 10_000L,
        clockMillis: () -> Long = System::currentTimeMillis,
    ) : this(
        socketFactory = OkHttpLiveSocketFactory(okHttpClient),
        scope = scope,
        reconnectPolicy = reconnectPolicy,
        deduper = deduper,
        heartbeatIntervalMillis = heartbeatIntervalMillis,
        heartbeatTimeoutMillis = heartbeatTimeoutMillis,
        authTimeoutMillis = authTimeoutMillis,
        clockMillis = clockMillis,
    )

    private val effectiveHeartbeatTimeoutMillis: Long =
        if (heartbeatTimeoutMillis > 0L) heartbeatTimeoutMillis else heartbeatIntervalMillis * 3L

    init {
        require(heartbeatIntervalMillis > 0L) { "heartbeatIntervalMillis must be positive" }
        require(heartbeatTimeoutMillis >= 0L) { "heartbeatTimeoutMillis must not be negative" }
        require(authTimeoutMillis > 0L) { "authTimeoutMillis must be positive" }
    }

    private val ownsScope = scope == null
    private val coroutineScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val _status = MutableStateFlow(LiveConnectionStatus())
    private val _heartbeat = MutableStateFlow(LiveHeartbeatState())
    private val _events = MutableSharedFlow<LiveEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val status: StateFlow<LiveConnectionStatus> = _status.asStateFlow()
    val heartbeat: StateFlow<LiveHeartbeatState> = _heartbeat.asStateFlow()
    val events: SharedFlow<LiveEvent> = _events.asSharedFlow()

    @Volatile private var connectionJob: Job? = null
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var socket: LiveSocketConnection? = null
    @Volatile private var explicitClosed = true
    @Volatile private var sessionRoomId = 0L
    @Volatile private var sessionUid = 0L
    @Volatile private var sessionToken = ""
    @Volatile private var sessionServerUrls: List<String> = emptyList()
    @Volatile private var tokenRefresher: (suspend (Long) -> LiveDanmuInfo?)? = null

    fun connect(
        roomId: Long,
        uid: Long,
        token: String,
        serverUrls: List<String>,
        tokenRefresher: (suspend (Long) -> LiveDanmuInfo?)? = null,
    ) {
        require(roomId > 0L) { "roomId must be positive" }
        val cleanUrls = serverUrls.map { it.trim() }.filter { it.startsWith("ws://") || it.startsWith("wss://") }.distinct()
        val nextGeneration: Long
        synchronized(lock) {
            explicitClosed = false
            nextGeneration = generation.incrementAndGet()
            sessionRoomId = roomId
            sessionUid = uid
            sessionToken = token
            sessionServerUrls = cleanUrls
            this.tokenRefresher = tokenRefresher
            _heartbeat.value = LiveHeartbeatState()
            _status.value = LiveConnectionStatus(
                phase = LiveConnectionPhase.Connecting,
                roomId = roomId,
                generation = nextGeneration,
                hostUrl = cleanUrls.firstOrNull(),
            )
            heartbeatJob?.cancel()
            heartbeatJob = null
            connectionJob?.cancel()
            socket?.close()
            socket = null
        }
        connectionJob = coroutineScope.launch {
            connectionLoop(nextGeneration)
        }
    }

    fun connect(
        roomId: Long,
        uid: Long,
        info: LiveDanmuInfo,
        tokenRefresher: (suspend (Long) -> LiveDanmuInfo?)? = null,
    ) = connect(
        roomId = roomId,
        uid = uid,
        token = info.token,
        serverUrls = info.hosts.mapNotNull { it.webSocketUrl() },
        tokenRefresher = tokenRefresher,
    )

    fun switchRoom(
        roomId: Long,
        uid: Long,
        token: String,
        serverUrls: List<String>,
        tokenRefresher: (suspend (Long) -> LiveDanmuInfo?)? = null,
    ) = connect(roomId, uid, token, serverUrls, tokenRefresher)

    fun switchRoom(
        roomId: Long,
        uid: Long,
        info: LiveDanmuInfo,
        tokenRefresher: (suspend (Long) -> LiveDanmuInfo?)? = null,
    ) = connect(roomId, uid, info, tokenRefresher)

    fun stop() {
        val nextGeneration: Long
        val closedRoom: Long
        synchronized(lock) {
            explicitClosed = true
            nextGeneration = generation.incrementAndGet()
            closedRoom = sessionRoomId
            connectionJob?.cancel()
            connectionJob = null
            heartbeatJob?.cancel()
            heartbeatJob = null
            socket?.close()
            socket = null
            _status.value = LiveConnectionStatus(
                phase = LiveConnectionPhase.Closed,
                roomId = closedRoom,
                generation = nextGeneration,
            )
        }
    }

    fun close() {
        stop()
        if (ownsScope) coroutineScope.cancel()
    }

    private suspend fun connectionLoop(gen: Long) {
        var failureAttempt = 0
        var hostIndex = 0
        var refreshUsed = false
        var lastError: String? = null
        while (coroutineScope.isActive && gen == generation.get() && !explicitClosed) {
            if (failureAttempt > 0) {
                if (!reconnectPolicy.shouldRetry(failureAttempt)) {
                    updateStatus(gen) {
                        it.copy(
                            phase = LiveConnectionPhase.Failed,
                            attempt = failureAttempt,
                            lastError = lastError ?: "重连次数已达上限",
                        )
                    }
                    return
                }
                val jitter = Random((gen * 1_000_003L + failureAttempt).toInt()).nextDouble(-1.0, 1.0)
                val delayMs = reconnectPolicy.delayMillis(failureAttempt, jitter)
                updateStatus(gen) {
                    it.copy(
                        phase = LiveConnectionPhase.Reconnecting,
                        attempt = failureAttempt,
                        retryDelayMs = delayMs,
                        lastError = lastError,
                    )
                }
                delay(delayMs)
                if (gen != generation.get() || explicitClosed) return
            }

            val roomId: Long
            val uid: Long
            val token: String
            val urls: List<String>
            synchronized(lock) {
                if (gen != generation.get() || explicitClosed) return
                roomId = sessionRoomId
                uid = sessionUid
                token = sessionToken
                urls = sessionServerUrls
            }
            if (urls.isEmpty()) {
                lastError = "没有可用的弹幕服务器"
                failureAttempt = (failureAttempt + 1).coerceAtLeast(1)
                refreshUsed = refreshTokenIfNeeded(gen, roomId, refreshUsed)
                continue
            }
            val url = urls[hostIndex % urls.size]
            hostIndex++
            updateStatus(gen) {
                it.copy(
                    phase = LiveConnectionPhase.Connecting,
                    attempt = failureAttempt,
                    retryDelayMs = 0L,
                    hostUrl = url,
                    lastError = lastError,
                )
            }
            val outcome = runSession(gen, roomId, uid, token, url)
            if (gen != generation.get() || explicitClosed) return
            lastError = outcome.error
            if (outcome.authenticated) {
                failureAttempt = 1
                refreshUsed = false
            } else {
                failureAttempt = (failureAttempt + 1).coerceAtLeast(1)
            }
            if (outcome.authRejected || failureAttempt > urls.size) {
                refreshUsed = refreshTokenIfNeeded(gen, roomId, refreshUsed)
            }
        }
    }

    private suspend fun refreshTokenIfNeeded(gen: Long, roomId: Long, alreadyUsed: Boolean): Boolean {
        if (alreadyUsed) return true
        val refresher = tokenRefresher ?: return false
        val refreshed = try {
            refresher(roomId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        } ?: return false
        synchronized(lock) {
            if (gen != generation.get()) return true
            sessionToken = refreshed.token
            val freshUrls = refreshed.hosts.mapNotNull { it.webSocketUrl() }
            if (freshUrls.isNotEmpty()) sessionServerUrls = freshUrls
        }
        return true
    }

    private suspend fun runSession(
        gen: Long,
        roomId: Long,
        uid: Long,
        token: String,
        url: String,
    ): SessionOutcome {
        val runtime = SessionRuntime(gen, roomId)
        val listener = object : LiveSocketListener {
            override fun onOpen() = Unit

            override fun onBytes(bytes: ByteArray) {
                if (gen != generation.get()) return
                handleSessionBytes(runtime, bytes)
            }

            override fun onClosed(code: Int, reason: String) {
                runtime.ended.complete(
                    SessionOutcome(
                        authenticated = runtime.authenticated.get(),
                        authRejected = runtime.authFailed.get(),
                        error = "连接已关闭 ($code${if (reason.isBlank()) "" else " $reason"})",
                    ),
                )
            }

            override fun onFailure(error: Throwable) {
                runtime.ended.complete(
                    SessionOutcome(
                        authenticated = runtime.authenticated.get(),
                        authRejected = runtime.authFailed.get(),
                        error = safeError(error),
                    ),
                )
            }
        }
        val conn = try {
            socketFactory.open(url, listener)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return SessionOutcome(false, false, safeError(error))
        }
        runtime.connection = conn
        synchronized(lock) {
            if (gen != generation.get() || explicitClosed) {
                conn.close()
                return SessionOutcome(false, false, "连接已取消")
            }
            socket = conn
        }
        val authSent = runCatching {
            conn.send(LivePacketCodec.encodeAuth(roomId, uid, token))
        }.getOrDefault(false)
        if (!authSent) {
            conn.close()
            return SessionOutcome(false, false, "认证包发送失败")
        }
        val authTimeoutJob = coroutineScope.launch {
            delay(authTimeoutMillis)
            if (gen == generation.get() && !runtime.authenticated.get() && !runtime.ended.isCompleted) {
                runCatching { conn.close(4000, "auth timeout") }
                runtime.ended.complete(SessionOutcome(false, false, "弹幕认证超时"))
            }
        }
        return try {
            runtime.ended.await()
        } finally {
            authTimeoutJob.cancel()
            val activeHeartbeat = runtime.heartbeatJob
            activeHeartbeat?.cancel()
            runtime.heartbeatJob = null
            runtime.heartbeatTimeoutJob?.cancel()
            runtime.heartbeatTimeoutJob = null
            runCatching { conn.close() }
            synchronized(lock) {
                if (socket === conn) socket = null
                if (heartbeatJob === activeHeartbeat) heartbeatJob = null
            }
        }
    }

    private fun handleSessionBytes(runtime: SessionRuntime, bytes: ByteArray) {
        val decoded = LivePacketCodec.decodeFrame(bytes)
        if (decoded !is LiveDecodeResult.Success) return
        for (packet in decoded.packets) {
            if (runtime.generation != generation.get()) return
            when (packet.operation) {
                LivePacketCodec.OP_AUTH_REPLY -> handleAuthReply(runtime, packet)
                LivePacketCodec.OP_HEARTBEAT_REPLY -> handleHeartbeatReply(runtime)
                LivePacketCodec.OP_MESSAGE -> emitMessage(runtime, packet)
                else -> Unit
            }
        }
    }

    private fun handleAuthReply(runtime: SessionRuntime, packet: LivePacket) {
        val code = parseAuthCode(packet.bodyText())
        if (code != 0) {
            runtime.authFailed.set(true)
            runtime.ended.complete(SessionOutcome(false, true, "弹幕认证失败 ($code)"))
            return
        }
        if (!runtime.authenticated.compareAndSet(false, true)) return
        val now = clockMillis()
        runtime.lastAckAtMillis.set(now)
        updateStatus(runtime.generation) {
            it.copy(
                phase = LiveConnectionPhase.Authenticated,
                attempt = 0,
                retryDelayMs = 0L,
                lastError = null,
                authenticatedAtMs = now,
            )
        }
        startHeartbeat(runtime)
    }

    private fun startHeartbeat(runtime: SessionRuntime) {
        runtime.heartbeatJob?.cancel()
        val job = coroutineScope.launch {
            var sequence = 1
            while (isActive && runtime.generation == generation.get()) {
                delay(heartbeatIntervalMillis)
                val conn = runtime.connection ?: break
                if (runtime.generation != generation.get() || socket !== conn) break
                val nowBefore = clockMillis()
                if (effectiveHeartbeatTimeoutMillis > 0L &&
                    nowBefore - runtime.lastAckAtMillis.get() >= effectiveHeartbeatTimeoutMillis
                ) {
                    runCatching { conn.close(4002, "heartbeat timeout") }
                    runtime.ended.complete(SessionOutcome(runtime.authenticated.get(), false, "心跳超时"))
                    break
                }
                val sent = runCatching { conn.send(LivePacketCodec.encodeHeartbeat(sequence++)) }.getOrDefault(false)
                if (!sent) {
                    runCatching { conn.close(4001, "heartbeat failed") }
                    runtime.ended.complete(SessionOutcome(runtime.authenticated.get(), false, "心跳发送失败"))
                    break
                }
                val now = clockMillis()
                _heartbeat.update { it.copy(sentAtMs = now) }
                updateStatus(runtime.generation) { it.copy(lastHeartbeatSentAtMs = now) }
                if (effectiveHeartbeatTimeoutMillis > 0L && runtime.heartbeatTimeoutJob?.isActive != true) {
                    val remaining = (runtime.lastAckAtMillis.get() + effectiveHeartbeatTimeoutMillis - now)
                        .coerceAtLeast(0L)
                    runtime.heartbeatTimeoutJob = coroutineScope.launch {
                        delay(remaining)
                        val activeConn = runtime.connection ?: return@launch
                        if (runtime.generation == generation.get() &&
                            socket === activeConn &&
                            !runtime.ended.isCompleted &&
                            clockMillis() - runtime.lastAckAtMillis.get() >= effectiveHeartbeatTimeoutMillis
                        ) {
                            runCatching { activeConn.close(4002, "heartbeat timeout") }
                            runtime.ended.complete(SessionOutcome(runtime.authenticated.get(), false, "心跳超时"))
                        }
                    }
                }
            }
        }
        runtime.heartbeatJob = job
        synchronized(lock) { heartbeatJob = job }
    }

    private fun handleHeartbeatReply(runtime: SessionRuntime) {
        val now = clockMillis()
        runtime.lastAckAtMillis.set(now)
        runtime.heartbeatTimeoutJob?.cancel()
        runtime.heartbeatTimeoutJob = null
        _heartbeat.update { it.copy(ackAtMs = now) }
        updateStatus(runtime.generation) { it.copy(lastHeartbeatAckAtMs = now) }
    }

    private fun emitMessage(runtime: SessionRuntime, packet: LivePacket) {
        if (packet.body.isEmpty()) return
        val root = runCatching {
            json.parseToJsonElement(packet.bodyText()) as? JsonObject
        }.getOrNull() ?: return
        val nowSec = clockMillis() / 1000L
        val event = LiveMessageParser.parse(root, runtime.roomId, nowSec) ?: return
        if (!deduper.accept(event, runtime.roomId)) return
        synchronized(lock) {
            if (runtime.generation != generation.get() || explicitClosed) return
            _events.tryEmit(event)
        }
    }

    private fun parseAuthCode(body: String): Int {
        if (body.isBlank()) return 0
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return 1
        return root.intOrNull("code") ?: 0
    }

    private fun updateStatus(gen: Long, transform: (LiveConnectionStatus) -> LiveConnectionStatus) {
        _status.update { current ->
            if (current.generation == gen) transform(current) else current
        }
    }

    private fun safeError(error: Throwable): String = when (error) {
        is IOException -> "网络连接中断"
        else -> error.javaClass.simpleName.ifBlank { "连接失败" }
    }

    private data class SessionOutcome(
        val authenticated: Boolean,
        val authRejected: Boolean,
        val error: String?,
    )

    private class SessionRuntime(
        val generation: Long,
        val roomId: Long,
    ) {
        val ended = CompletableDeferred<SessionOutcome>()
        val authenticated = AtomicBoolean(false)
        val authFailed = AtomicBoolean(false)
        val lastAckAtMillis = AtomicLong(0L)
        @Volatile var connection: LiveSocketConnection? = null
        @Volatile var heartbeatJob: Job? = null
        @Volatile var heartbeatTimeoutJob: Job? = null
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
