package dev.biliglass.data.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

class LiveProtocolTest {
    @Test
    fun encodeAndDecodeHeaderAndJsonBody() {
        val body = """{"cmd":"DANMU_MSG"}""".encodeToByteArray()
        val frame = LivePacketCodec.encode(
            operation = LivePacketCodec.OP_MESSAGE,
            body = body,
            version = LivePacketCodec.PROTOCOL_JSON,
            sequence = 7,
        )
        assertEquals(16 + body.size, frame.size)
        assertEquals((16 + body.size).toByte(), frame[3])
        val packets = LivePacketCodec.decodeFrameOrThrow(frame)
        assertEquals(1, packets.size)
        val packet = packets.single()
        assertEquals(16 + body.size, packet.packetLength)
        assertEquals(16, packet.headerLength)
        assertEquals(LivePacketCodec.PROTOCOL_JSON, packet.version)
        assertEquals(LivePacketCodec.OP_MESSAGE, packet.operation)
        assertEquals(7, packet.sequence)
        assertArrayEquals(body, packet.body)
    }

    @Test
    fun authAndHeartbeatPacketsAreStable() {
        val auth = LivePacketCodec.decodeFrameOrThrow(
            LivePacketCodec.encodeAuth(roomId = 21_452_505L, uid = 434_334_701L, key = "token-值"),
        ).single()
        assertEquals(LivePacketCodec.OP_AUTH, auth.operation)
        assertEquals(LivePacketCodec.PROTOCOL_JSON, auth.version)
        val json = Json.parseToJsonElement(auth.bodyText()).jsonObject
        assertEquals(21452505L, json["roomid"]!!.jsonPrimitive.long)
        assertEquals(434334701L, json["uid"]!!.jsonPrimitive.long)
        assertEquals(3, json["protover"]!!.jsonPrimitive.int)
        assertEquals("token-值", json["key"]!!.jsonPrimitive.content)

        val heartbeat = LivePacketCodec.decodeFrameOrThrow(LivePacketCodec.encodeHeartbeat(sequence = 9)).single()
        assertEquals(16, heartbeat.packetLength)
        assertEquals(LivePacketCodec.OP_HEARTBEAT, heartbeat.operation)
        assertEquals(9, heartbeat.sequence)
        assertTrue(heartbeat.body.isEmpty())
    }

    @Test
    fun decodesConcatenatedPacketsAndZlib() {
        val first = LivePacketCodec.encodeJsonMessage("""{"cmd":"PREPARING"}""", 1)
        val second = LivePacketCodec.encodeJsonMessage("""{"cmd":"LIVE"}""", 2)
        val packets = LivePacketCodec.decodeFrameOrThrow(first + second)
        assertEquals(2, packets.size)
        assertEquals("""{"cmd":"PREPARING"}""", packets[0].bodyText())
        assertEquals("""{"cmd":"LIVE"}""", packets[1].bodyText())

        val inner = LivePacketCodec.encodeJsonMessage("""{"cmd":"ROOM_REAL_TIME_MESSAGE_UPDATE"}""", 3)
        val deflater = Deflater()
        deflater.setInput(inner)
        deflater.finish()
        val compressed = ByteArrayOutputStream().use { output ->
            val buffer = ByteArray(256)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        deflater.end()
        val wrapper = LivePacketCodec.encode(
            operation = LivePacketCodec.OP_MESSAGE,
            body = compressed,
            version = LivePacketCodec.PROTOCOL_ZLIB,
            sequence = 4,
        )
        val decoded = LivePacketCodec.decodeFrameOrThrow(wrapper).single()
        assertEquals(LivePacketCodec.OP_MESSAGE, decoded.operation)
        assertEquals("""{"cmd":"ROOM_REAL_TIME_MESSAGE_UPDATE"}""", decoded.bodyText())
    }

    @Test
    fun decodesBrotliWrapperFixture() {
        val compressed = Base64.getDecoder().decode("HyIA+IcgbyfoQn6laYJuQqUKyZQiGgVPh6pIyPBi3xMt5hqzj64P")
        val wrapper = LivePacketCodec.encode(
            operation = LivePacketCodec.OP_MESSAGE,
            body = compressed,
            version = LivePacketCodec.PROTOCOL_BROTLI,
            sequence = 5,
        )
        val packets = LivePacketCodec.decodeFrameOrThrow(wrapper)
        assertEquals(1, packets.size)
        assertEquals("""{"cmd":"PREPARING"}""", packets.single().bodyText())
        assertEquals(LivePacketCodec.PROTOCOL_JSON, packets.single().version)
    }

    @Test
    fun malformedFramesFailWithoutThrowing() {
        assertTrue(LivePacketCodec.decodeFrame(ByteArray(4)) is LiveDecodeResult.Failure)
        val hugeLength = ByteArray(20)
        hugeLength[0] = 0x7F
        hugeLength[4] = 0
        hugeLength[5] = 16
        assertTrue(LivePacketCodec.decodeFrame(hugeLength) is LiveDecodeResult.Failure)

        val truncated = LivePacketCodec.encodeJsonMessage("""{"cmd":"PREPARING"}""").copyOf(20)
        val truncatedResult = LivePacketCodec.decodeFrame(truncated)
        assertTrue(truncatedResult is LiveDecodeResult.Failure)
        assertEquals("live-packet-truncated", (truncatedResult as LiveDecodeResult.Failure).diagnostic)

        val badZlib = LivePacketCodec.encode(
            LivePacketCodec.OP_MESSAGE,
            byteArrayOf(1, 2, 3, 4),
            LivePacketCodec.PROTOCOL_ZLIB,
        )
        val zlibResult = LivePacketCodec.decodeFrame(badZlib)
        assertTrue(zlibResult is LiveDecodeResult.Failure)
        assertEquals("live-packet-zlib", (zlibResult as LiveDecodeResult.Failure).diagnostic)

        val badBrotli = LivePacketCodec.encode(
            LivePacketCodec.OP_MESSAGE,
            byteArrayOf(9, 8, 7),
            LivePacketCodec.PROTOCOL_BROTLI,
        )
        assertTrue(LivePacketCodec.decodeFrame(badBrotli) is LiveDecodeResult.Failure)
    }

    @Test
    fun reconnectPolicyIsExponentialAndBounded() {
        val policy = LiveReconnectPolicy(
            baseDelayMillis = 100L,
            maxDelayMillis = 500L,
            multiplier = 2.0,
            jitterRatio = 0.0,
            maxAttempts = 4,
        )
        assertEquals(100L, policy.delayMillis(1))
        assertEquals(200L, policy.delayMillis(2))
        assertEquals(400L, policy.delayMillis(3))
        assertEquals(500L, policy.delayMillis(4))
        assertEquals(500L, policy.delayMillis(20))
        assertTrue(policy.shouldRetry(4))
        assertFalse(policy.shouldRetry(5))
    }
}
