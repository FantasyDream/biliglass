package dev.biliglass.data.live

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

data class LivePacket(
    val packetLength: Int,
    val headerLength: Int,
    val version: Int,
    val operation: Int,
    val sequence: Int,
    val body: ByteArray,
) {
    fun bodyText(): String = body.decodeToString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LivePacket) return false
        return packetLength == other.packetLength &&
            headerLength == other.headerLength &&
            version == other.version &&
            operation == other.operation &&
            sequence == other.sequence &&
            body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = packetLength
        result = 31 * result + headerLength
        result = 31 * result + version
        result = 31 * result + operation
        result = 31 * result + sequence
        result = 31 * result + body.contentHashCode()
        return result
    }
}

sealed interface LiveDecodeResult {
    data class Success(val packets: List<LivePacket>) : LiveDecodeResult
    data class Failure(val reason: String, val diagnostic: String) : LiveDecodeResult
}

class LiveProtocolException(
    message: String,
    val diagnostic: String,
) : IllegalArgumentException(message)

object LivePacketCodec {
    const val HEADER_BYTES = 16
    const val OP_HEARTBEAT = 2
    const val OP_HEARTBEAT_REPLY = 3
    const val OP_MESSAGE = 5
    const val OP_AUTH = 7
    const val OP_AUTH_REPLY = 8

    const val PROTOCOL_PLAIN = 0
    const val PROTOCOL_JSON = 1
    const val PROTOCOL_ZLIB = 2
    const val PROTOCOL_BROTLI = 3

    const val DEFAULT_MAX_FRAME_BYTES = 8 * 1024 * 1024
    const val DEFAULT_MAX_INFLATED_BYTES = 16 * 1024 * 1024
    private const val MAX_NESTING_DEPTH = 3

    fun encode(
        operation: Int,
        body: ByteArray = ByteArray(0),
        version: Int = PROTOCOL_JSON,
        sequence: Int = 0,
        headerLength: Int = HEADER_BYTES,
    ): ByteArray {
        require(headerLength == HEADER_BYTES) { "live packet header must be 16 bytes" }
        require(version in PROTOCOL_PLAIN..PROTOCOL_BROTLI) { "unsupported live packet version" }
        require(body.size <= DEFAULT_MAX_FRAME_BYTES - HEADER_BYTES) { "live packet is too large" }
        val packet = ByteArray(HEADER_BYTES + body.size)
        writeUInt32(packet, 0, HEADER_BYTES + body.size)
        writeUInt16(packet, 4, HEADER_BYTES)
        writeUInt16(packet, 6, version)
        writeUInt32(packet, 8, operation)
        writeUInt32(packet, 12, sequence)
        body.copyInto(packet, destinationOffset = HEADER_BYTES)
        return packet
    }

    fun encodeAuth(
        roomId: Long,
        uid: Long,
        key: String,
        protover: Int = PROTOCOL_BROTLI,
        platform: String = "web",
        type: Int = 2,
        sequence: Int = 1,
    ): ByteArray {
        val payload = buildJsonObject {
            put("uid", uid)
            put("roomid", roomId)
            put("protover", protover)
            put("platform", platform)
            put("type", type)
            put("key", key)
        }.toString().encodeToByteArray()
        return encode(OP_AUTH, payload, PROTOCOL_JSON, sequence)
    }

    fun encodeHeartbeat(sequence: Int): ByteArray =
        encode(OP_HEARTBEAT, ByteArray(0), PROTOCOL_JSON, sequence)

    fun encodeJsonMessage(payload: String, sequence: Int = 0): ByteArray =
        encode(OP_MESSAGE, payload.encodeToByteArray(), PROTOCOL_JSON, sequence)

    fun decodeFrame(
        frame: ByteArray,
        maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): LiveDecodeResult = try {
        LiveDecodeResult.Success(
            decodeStream(
                data = frame,
                maxFrameBytes = maxFrameBytes,
                maxInflatedBytes = maxInflatedBytes,
                depth = 0,
            ),
        )
    } catch (error: LiveProtocolException) {
        LiveDecodeResult.Failure(error.message ?: "malformed live packet", error.diagnostic)
    } catch (_: Throwable) {
        LiveDecodeResult.Failure("malformed live packet", "live-packet-malformed")
    }

    fun decodeFrameOrThrow(
        frame: ByteArray,
        maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
        maxInflatedBytes: Int = DEFAULT_MAX_INFLATED_BYTES,
    ): List<LivePacket> = when (
        val result = decodeFrame(frame, maxFrameBytes, maxInflatedBytes)
    ) {
        is LiveDecodeResult.Success -> result.packets
        is LiveDecodeResult.Failure -> throw LiveProtocolException(result.reason, result.diagnostic)
    }

    private fun decodeStream(
        data: ByteArray,
        maxFrameBytes: Int,
        maxInflatedBytes: Int,
        depth: Int,
    ): List<LivePacket> {
        if (depth > MAX_NESTING_DEPTH) {
            throw LiveProtocolException("live packet nesting is too deep", "live-packet-depth")
        }
        if (data.isEmpty()) return emptyList()
        if (data.size < HEADER_BYTES) {
            throw LiveProtocolException("live packet header is truncated", "live-packet-short-header")
        }
        val packets = mutableListOf<LivePacket>()
        var offset = 0
        while (offset < data.size) {
            if (data.size - offset < HEADER_BYTES) {
                throw LiveProtocolException("live packet header is truncated", "live-packet-short-header")
            }
            val packetLengthLong = readUInt32(data, offset)
            if (packetLengthLong > Int.MAX_VALUE) {
                throw LiveProtocolException("live packet length is invalid", "live-packet-invalid-length")
            }
            val packetLength = packetLengthLong.toInt()
            val headerLength = readUInt16(data, offset + 4).toInt()
            val version = readUInt16(data, offset + 6).toInt()
            val operationLong = readUInt32(data, offset + 8)
            if (operationLong > Int.MAX_VALUE) {
                throw LiveProtocolException("live packet operation is invalid", "live-packet-invalid-operation")
            }
            val operation = operationLong.toInt()
            val sequence = readUInt32(data, offset + 12).toInt()
            if (packetLength < HEADER_BYTES || headerLength < HEADER_BYTES || headerLength > packetLength) {
                throw LiveProtocolException("live packet header bounds are invalid", "live-packet-bounds")
            }
            if (packetLength > maxFrameBytes) {
                throw LiveProtocolException("live packet exceeds size limit", "live-packet-too-large")
            }
            if (offset + packetLength > data.size) {
                throw LiveProtocolException("live packet body is truncated", "live-packet-truncated")
            }
            val bodyStart = offset + headerLength
            val bodyEnd = offset + packetLength
            val body = data.copyOfRange(bodyStart, bodyEnd)
            when (version) {
                PROTOCOL_PLAIN, PROTOCOL_JSON -> {
                    packets.add(
                        LivePacket(
                            packetLength = packetLength,
                            headerLength = headerLength,
                            version = version,
                            operation = operation,
                            sequence = sequence,
                            body = body,
                        ),
                    )
                }
                PROTOCOL_ZLIB -> {
                    val inflated = inflateZlib(body, maxInflatedBytes)
                    packets.addAll(decodeCompressedPayload(inflated, operation, sequence, version, headerLength, maxFrameBytes, maxInflatedBytes, depth))
                }
                PROTOCOL_BROTLI -> {
                    val inflated = inflateBrotli(body, maxInflatedBytes)
                    packets.addAll(decodeCompressedPayload(inflated, operation, sequence, version, headerLength, maxFrameBytes, maxInflatedBytes, depth))
                }
                else -> throw LiveProtocolException("unsupported live packet version: $version", "live-packet-version")
            }
            offset += packetLength
        }
        return packets
    }

    private fun decodeCompressedPayload(
        inflated: ByteArray,
        wrapperOperation: Int,
        wrapperSequence: Int,
        wrapperVersion: Int,
        wrapperHeaderLength: Int,
        maxFrameBytes: Int,
        maxInflatedBytes: Int,
        depth: Int,
    ): List<LivePacket> {
        if (looksLikePacketStream(inflated)) {
            return decodeStream(inflated, maxFrameBytes, maxInflatedBytes, depth + 1)
        }
        return listOf(
            LivePacket(
                packetLength = wrapperHeaderLength + inflated.size,
                headerLength = wrapperHeaderLength,
                version = PROTOCOL_JSON,
                operation = wrapperOperation,
                sequence = wrapperSequence,
                body = inflated,
            ),
        ).also { if (wrapperVersion !in PROTOCOL_ZLIB..PROTOCOL_BROTLI) error("unreachable") }
    }

    private fun looksLikePacketStream(data: ByteArray): Boolean {
        if (data.size < HEADER_BYTES) return false
        val packetLength = readUInt32(data, 0)
        val headerLength = readUInt16(data, 4).toInt()
        return packetLength >= HEADER_BYTES &&
            packetLength <= data.size.toLong() &&
            headerLength >= HEADER_BYTES &&
            headerLength <= packetLength
    }

    private fun inflateZlib(body: ByteArray, maxInflatedBytes: Int): ByteArray {
        val inflater = Inflater()
        val output = ByteArrayOutputStream(minOf(maxInflatedBytes, maxOf(body.size * 4, 256)))
        val buffer = ByteArray(8 * 1024)
        try {
            inflater.setInput(body)
            while (!inflater.finished()) {
                val count = try {
                    inflater.inflate(buffer)
                } catch (_: java.util.zip.DataFormatException) {
                    throw LiveProtocolException("zlib live packet is malformed", "live-packet-zlib")
                }
                if (count > 0) {
                    if (output.size() + count > maxInflatedBytes) {
                        throw LiveProtocolException("inflated live packet exceeds size limit", "live-packet-inflated-too-large")
                    }
                    output.write(buffer, 0, count)
                } else if (inflater.needsDictionary() || inflater.needsInput()) {
                    throw LiveProtocolException("zlib live packet is truncated", "live-packet-zlib")
                }
            }
            return output.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun inflateBrotli(body: ByteArray, maxInflatedBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxInflatedBytes, maxOf(body.size * 4, 256)))
        val buffer = ByteArray(8 * 1024)
        try {
            BrotliInputStream(ByteArrayInputStream(body)).use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maxInflatedBytes) {
                        throw LiveProtocolException("inflated live packet exceeds size limit", "live-packet-inflated-too-large")
                    }
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray()
        } catch (error: LiveProtocolException) {
            throw error
        } catch (_: Throwable) {
            throw LiveProtocolException("brotli live packet is malformed", "live-packet-brotli")
        }
    }

    private fun readUInt16(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 8) or
            (data[offset + 1].toLong() and 0xFF)

    private fun readUInt32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)

    private fun writeUInt16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeUInt32(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }
}
