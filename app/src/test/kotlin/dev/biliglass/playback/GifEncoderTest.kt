package dev.biliglass.playback

import dev.biliglass.playback.capture.GifEncoder
import dev.biliglass.playback.capture.GifFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {
    @Test
    fun encodesGif89aHeaderLoopTableFramesAndTrailer() {
        val red = IntArray(4 * 3) { 0xFFFF0000.toInt() }
        val green = IntArray(4 * 3) { 0xFF00FF00.toInt() }
        val bytes = GifEncoder.encode(4, 3, listOf(GifFrame(red, 120), GifFrame(green, 80)), loopCount = 2)
        assertEquals("GIF89a", bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII))
        assertEquals(4, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        assertEquals(3, (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8))
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        val parsed = parseFrames(bytes)
        assertEquals(2, parsed.size)
        assertEquals(12, red.size)
        val firstPixels = decodeLzw(parsed[0], 8, 4 * 3)
        assertEquals(4 * 3, firstPixels.size)
        // Pure red quantizes to the 5/5/5 cube index 180 in this encoder's palette.
        assertTrue(firstPixels.all { it == 180 })
        assertTrue(firstPixels.contentEquals(IntArray(4 * 3) { 180 }))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedDimensions() {
        GifEncoder.encode(2048, 1, listOf(GifFrame(IntArray(2048))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedFrameBuffer() {
        GifEncoder.encode(2, 2, listOf(GifFrame(IntArray(3))))
    }

    private fun parseFrames(bytes: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var pos = 13 + 768
        while (pos < bytes.size) {
            when (val marker = bytes[pos].toInt() and 0xFF) {
                0x21 -> {
                    pos += 2
                    while (true) {
                        val size = bytes[pos++].toInt() and 0xFF
                        if (size == 0) break
                        pos += size
                    }
                }
                0x2C -> {
                    pos += 10
                    val minCodeSize = bytes[pos++].toInt() and 0xFF
                    val payload = java.io.ByteArrayOutputStream()
                    while (true) {
                        val size = bytes[pos++].toInt() and 0xFF
                        if (size == 0) break
                        payload.write(bytes, pos, size)
                        pos += size
                    }
                    val frame = ByteArray(payload.size() + 1)
                    frame[0] = minCodeSize.toByte()
                    payload.toByteArray().copyInto(frame, 1)
                    result.add(frame)
                }
                0x3B -> break
                else -> error("unexpected GIF marker $marker at $pos")
            }
        }
        return result
    }

    private fun decodeLzw(frame: ByteArray, minCodeSize: Int, expectedSize: Int): IntArray {
        val data = frame.copyOfRange(1, frame.size)
        val clear = 1 shl minCodeSize
        val end = clear + 1
        var codeSize = minCodeSize + 1
        var nextCode = end + 1
        var bitPos = 0
        val dictionary = HashMap<Int, IntArray>()
        fun reset() {
            dictionary.clear()
            for (i in 0 until clear) dictionary[i] = intArrayOf(i)
            codeSize = minCodeSize + 1
            nextCode = end + 1
        }
        fun readCode(): Int {
            var code = 0
            for (bit in 0 until codeSize) {
                val byteIndex = bitPos / 8
                if (byteIndex >= data.size) return end
                val value = (data[byteIndex].toInt() ushr (bitPos % 8)) and 1
                code = code or (value shl bit)
                bitPos++
            }
            return code
        }
        reset()
        val output = ArrayList<Int>()
        var previous: IntArray? = null
        while (output.size < expectedSize) {
            val code = readCode()
            if (code == clear) {
                reset()
                previous = null
                continue
            }
            if (code == end) break
            val entry = when {
                dictionary.containsKey(code) -> dictionary.getValue(code)
                code == nextCode && previous != null -> previous + previous[0]
                else -> error("bad LZW code $code at next $nextCode")
            }
            entry.forEach(output::add)
            if (previous != null && nextCode < 4096) {
                dictionary[nextCode++] = previous + entry[0]
                if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            previous = entry
        }
        return output.toIntArray()
    }
}
