package dev.biliglass.data.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LiveMessageClientTest {
    private class FakeSocket : LiveSocketConnection {
        val sent = mutableListOf<ByteArray>()
        var closed = false
        var closeCode: Int? = null

        override fun send(bytes: ByteArray): Boolean {
            sent.add(bytes)
            return true
        }

        override fun close(code: Int, reason: String) {
            closed = true
            closeCode = code
        }
    }

    private class FakeFactory : LiveSocketFactory {
        val opened = mutableListOf<FakeSocket>()
        val listeners = mutableListOf<LiveSocketListener>()
        var failNext = 0

        override fun open(url: String, listener: LiveSocketListener): LiveSocketConnection {
            if (failNext > 0) {
                failNext--
                throw IOException("fake connect failure")
            }
            val socket = FakeSocket()
            opened.add(socket)
            listeners.add(listener)
            return socket
        }
    }

    private fun policy(maxAttempts: Int = 4) = LiveReconnectPolicy(
        baseDelayMillis = 100L,
        maxDelayMillis = 400L,
        multiplier = 2.0,
        jitterRatio = 0.0,
        maxAttempts = maxAttempts,
    )

    @Test
    fun authenticatesHeartbeatsAndDeduplicatesMessages() = runTest {
        val factory = FakeFactory()
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(),
            heartbeatIntervalMillis = 1_000L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        val events = mutableListOf<LiveEvent>()
        val collectJob = backgroundScope.launch { client.events.collect { events.add(it) } }
        runCurrent()

        client.connect(
            roomId = 123L,
            uid = 456L,
            token = "tok-1",
            serverUrls = listOf("wss://danmu.test/sub"),
        )
        runCurrent()
        assertEquals(1, factory.opened.size)
        val socket = factory.opened.single()
        val listener = factory.listeners.single()
        val auth = LivePacketCodec.decodeFrameOrThrow(socket.sent.single()).single()
        assertEquals(LivePacketCodec.OP_AUTH, auth.operation)
        val authJson = Json.parseToJsonElement(auth.bodyText()).jsonObject
        assertEquals(123L, authJson["roomid"]!!.jsonPrimitive.long)
        assertEquals(456L, authJson["uid"]!!.jsonPrimitive.long)
        assertEquals("tok-1", authJson["key"]!!.jsonPrimitive.content)
        assertEquals(LiveConnectionPhase.Connecting, client.status.value.phase)

        listener.onBytes(
            LivePacketCodec.encode(
                LivePacketCodec.OP_AUTH_REPLY,
                """{"code":0}""".encodeToByteArray(),
            ),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        advanceTimeBy(1_000L)
        runCurrent()
        val heartbeat = socket.sent
            .drop(1)
            .map { LivePacketCodec.decodeFrameOrThrow(it).single() }
            .firstOrNull { it.operation == LivePacketCodec.OP_HEARTBEAT }
        assertNotNull(heartbeat)
        assertEquals(LivePacketCodec.OP_HEARTBEAT, heartbeat!!.operation)
        assertTrue(client.heartbeat.value.sentAtMs > 0L)

        listener.onBytes(
            LivePacketCodec.encode(
                LivePacketCodec.OP_HEARTBEAT_REPLY,
                byteArrayOf(0, 0, 0, 1),
            ),
        )
        runCurrent()
        assertEquals(1_000L, client.heartbeat.value.ackAtMs)
        assertEquals(1_000L, client.status.value.lastHeartbeatAckAtMs)

        val danmu = LivePacketCodec.encodeJsonMessage(
            """{"cmd":"DANMU_MSG","info":[[],"hello",[1,"u"]]}""",
        )
        listener.onBytes(danmu)
        listener.onBytes(danmu)
        runCurrent()
        assertEquals(1, events.size)
        val message = events.single() as LiveEvent.Danmaku
        assertEquals("hello", message.text)
        assertEquals(1L, message.uid)

        client.stop()
        runCurrent()
        assertEquals(LiveConnectionPhase.Closed, client.status.value.phase)
        assertTrue(socket.closed)
        collectJob.cancel()
    }

    @Test
    fun retriesWithExponentialBackoffAndRotatesHosts() = runTest {
        val factory = FakeFactory().apply { failNext = 2 }
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(maxAttempts = 5),
            heartbeatIntervalMillis = 30_000L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        val retryDelays = mutableListOf<Long>()
        val statusJob = backgroundScope.launch {
            client.status.collect { status ->
                if (status.phase == LiveConnectionPhase.Reconnecting) retryDelays.add(status.retryDelayMs)
            }
        }
        runCurrent()

        client.connect(
            roomId = 1L,
            uid = 2L,
            token = "t",
            serverUrls = listOf("wss://a.test/sub", "wss://b.test/sub"),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        assertEquals(100L, client.status.value.retryDelayMs)
        assertEquals(1, client.status.value.attempt)

        advanceTimeBy(100L)
        runCurrent()
        // Second attempt fails too; the next delay doubles.
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        assertEquals(200L, client.status.value.retryDelayMs)
        assertEquals(2, client.status.value.attempt)
        assertEquals(listOf(100L, 200L), retryDelays)

        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, factory.opened.size)
        assertEquals(LiveConnectionPhase.Connecting, client.status.value.phase)
        assertEquals("wss://a.test/sub", client.status.value.hostUrl)
        factory.listeners.last().onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        // A disconnect after authentication restarts backoff from the base delay.
        factory.listeners.last().onClosed(1006, "dropped")
        runCurrent()
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        assertEquals(100L, client.status.value.retryDelayMs)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, factory.opened.size)
        assertEquals("wss://b.test/sub", client.status.value.hostUrl)

        client.stop()
        runCurrent()
        statusJob.cancel()
    }

    @Test
    fun authRejectionTriggersTokenRefreshAndRecovers() = runTest {
        val factory = FakeFactory()
        val refreshCalls = mutableListOf<Long>()
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(maxAttempts = 5),
            heartbeatIntervalMillis = 30_000L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        runCurrent()
        client.connect(
            roomId = 77L,
            uid = 88L,
            token = "stale",
            serverUrls = listOf("wss://a.test/sub"),
            tokenRefresher = { id ->
                refreshCalls.add(id)
                LiveDanmuInfo(token = "fresh", hosts = listOf(LiveDanmuHost("b.test", wssPort = 443)))
            },
        )
        runCurrent()
        factory.listeners.last().onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":-101}""".encodeToByteArray()),
        )
        runCurrent()
        assertEquals(listOf(77L), refreshCalls)
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, factory.opened.size)
        val auth = LivePacketCodec.decodeFrameOrThrow(factory.opened.last().sent.first()).single()
        val authJson = Json.parseToJsonElement(auth.bodyText()).jsonObject
        assertEquals("fresh", authJson["key"]!!.jsonPrimitive.content)
        assertEquals("wss://b.test:443/sub", client.status.value.hostUrl)
        client.stop()
    }

    @Test
    fun switchRoomClosesOldSocketAndDropsOldGenerationMessages() = runTest {
        val factory = FakeFactory()
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(),
            heartbeatIntervalMillis = 30_000L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        val events = mutableListOf<LiveEvent>()
        val collectJob = backgroundScope.launch { client.events.collect { events.add(it) } }
        runCurrent()

        client.connect(roomId = 1L, uid = 2L, token = "one", serverUrls = listOf("wss://a.test/sub"))
        runCurrent()
        val oldSocket = factory.opened.single()
        val oldListener = factory.listeners.single()
        oldListener.onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        client.switchRoom(roomId = 2L, uid = 2L, token = "two", serverUrls = listOf("wss://b.test/sub"))
        runCurrent()
        assertTrue(oldSocket.closed)
        assertEquals(2, factory.opened.size)
        assertEquals(2L, client.status.value.roomId)
        val newListener = factory.listeners.last()
        newListener.onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        val danmu = LivePacketCodec.encodeJsonMessage(
            """{"cmd":"DANMU_MSG","info":[[],"from-old",[3,"old"]]}""",
        )
        oldListener.onBytes(danmu)
        runCurrent()
        assertTrue(events.isEmpty())
        assertFalse(oldListener === newListener)

        newListener.onBytes(danmu)
        runCurrent()
        assertEquals(1, events.size)
        assertEquals("from-old", (events.single() as LiveEvent.Danmaku).text)

        client.stop()
        runCurrent()
        collectJob.cancel()
    }

    @Test
    fun reconnectSuppressesReplayedDanmakuWithSameStableKey() = runTest {
        val factory = FakeFactory()
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(maxAttempts = 5),
            heartbeatIntervalMillis = 30_000L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        val events = mutableListOf<LiveEvent>()
        val collectJob = backgroundScope.launch { client.events.collect { events.add(it) } }
        runCurrent()

        client.connect(roomId = 8L, uid = 2L, token = "t", serverUrls = listOf("wss://a.test/sub"))
        runCurrent()
        val first = factory.listeners.last()
        first.onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        val danmu = LivePacketCodec.encodeJsonMessage(
            """{"cmd":"DANMU_MSG","info":[[],"replayed",[3,"u"]]}""",
        )
        first.onBytes(danmu)
        runCurrent()
        assertEquals(1, events.size)

        first.onClosed(1006, "dropped")
        runCurrent()
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, factory.opened.size)
        val second = factory.listeners.last()
        second.onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        second.onBytes(danmu)
        runCurrent()
        assertEquals(1, events.size)

        client.stop()
        runCurrent()
        collectJob.cancel()
    }

    @Test
    fun missingHeartbeatAckTriggersReconnectAfterTimeout() = runTest {
        val factory = FakeFactory()
        val client = LiveMessageClient(
            socketFactory = factory,
            scope = backgroundScope,
            reconnectPolicy = policy(maxAttempts = 5),
            heartbeatIntervalMillis = 1_000L,
            heartbeatTimeoutMillis = 1_500L,
            authTimeoutMillis = 5_000L,
            clockMillis = { testScheduler.currentTime },
        )
        client.connect(roomId = 3L, uid = 2L, token = "t", serverUrls = listOf("wss://a.test/sub"))
        runCurrent()
        factory.listeners.last().onBytes(
            LivePacketCodec.encode(LivePacketCodec.OP_AUTH_REPLY, """{"code":0}""".encodeToByteArray()),
        )
        runCurrent()
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(factory.opened.last().sent.any { frame ->
            LivePacketCodec.decodeFrameOrThrow(frame).firstOrNull()?.operation == LivePacketCodec.OP_HEARTBEAT
        })
        assertEquals(LiveConnectionPhase.Authenticated, client.status.value.phase)

        advanceTimeBy(500L)
        runCurrent()
        assertEquals(LiveConnectionPhase.Reconnecting, client.status.value.phase)
        assertTrue(client.status.value.lastError.orEmpty().contains("心跳超时"))
        assertTrue(factory.opened.last().closed)

        client.stop()
        runCurrent()
    }
}
