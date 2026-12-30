package dev.biliglass.playback.capture

import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

data class GifFrame(
    val argb: IntArray,
    val delayMs: Int = 100,
)

object GifEncoder {
    const val MaxDimension = 640
    const val MaxPixels = 640 * 480
    const val MaxFrames = 120

    /**
     * Pure Kotlin GIF89a encoder using a deterministic global palette and LZW compression.
     * Frames must have the same width/height; dimensions and frame count are bounded.
     */
    fun encode(
        width: Int,
        height: Int,
        frames: List<GifFrame>,
        loopCount: Int = 0,
    ): ByteArray {
        require(width in 1..MaxDimension && height in 1..MaxDimension) { "GIF 尺寸超出限制" }
        require(width * height <= MaxPixels) { "GIF 像素数超出限制" }
        require(frames.isNotEmpty()) { "GIF 至少需要一帧" }
        require(frames.size <= MaxFrames) { "GIF 帧数超出限制" }
        frames.forEach { frame ->
            require(frame.argb.size == width * height) { "GIF 帧像素尺寸不一致" }
            require(frame.delayMs in 0..60_000) { "GIF 帧延迟无效" }
        }
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(out, width)
        writeShort(out, height)
        out.write(0xF7) // global color table, 256 entries
        out.write(0)
        out.write(0)
        out.write(globalPalette())
        writeLoopExtension(out, loopCount)
        for (frame in frames) {
            writeGraphicControl(out, frame.delayMs)
            out.write(0x2C)
            writeShort(out, 0)
            writeShort(out, 0)
            writeShort(out, width)
            writeShort(out, height)
            out.write(0)
            val indices = ByteArray(width * height)
            for (index in indices.indices) indices[index] = quantize(frame.argb[index]).toByte()
            writeLzw(out, indices)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun globalPalette(): ByteArray {
        val palette = ByteArray(256 * 3)
        var offset = 0
        val levels = intArrayOf(0, 51, 102, 153, 204, 255)
        for (r in levels) {
            for (g in levels) {
                for (b in levels) {
                    palette[offset++] = r.toByte()
                    palette[offset++] = g.toByte()
                    palette[offset++] = b.toByte()
                }
            }
        }
        // 40 greys keep text and UI overlays readable within the same 256-color table.
        for (step in 0 until 40) {
            val value = (step * 255 / 39).coerceIn(0, 255)
            palette[offset++] = value.toByte()
            palette[offset++] = value.toByte()
            palette[offset++] = value.toByte()
        }
        return palette
    }

    private fun quantize(argb: Int): Int {
        val alpha = (argb ushr 24) and 0xFF
        if (alpha < 16) return 0
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val rLevel = (r / 51f).roundToInt().coerceIn(0, 5)
        val gLevel = (g / 51f).roundToInt().coerceIn(0, 5)
        val bLevel = (b / 51f).roundToInt().coerceIn(0, 5)
        return (rLevel * 36) + (gLevel * 6) + bLevel
    }

    private fun writeLoopExtension(out: ByteArrayOutputStream, loopCount: Int) {
        if (loopCount < 0) return
        out.write(0x21)
        out.write(0xFF)
        out.write(0x0B)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(0x03)
        out.write(0x01)
        writeShort(out, loopCount.coerceIn(0, 65_535))
        out.write(0)
    }

    private fun writeGraphicControl(out: ByteArrayOutputStream, delayMs: Int) {
        out.write(0x21)
        out.write(0xF9)
        out.write(0x04)
        out.write(0x04) // disposal=1, no transparency
        writeShort(out, (delayMs + 5) / 10)
        out.write(0)
        out.write(0)
    }

    private fun writeLzw(out: ByteArrayOutputStream, indices: ByteArray) {
        val minCodeSize = 8
        out.write(minCodeSize)
        val clearCode = 1 shl minCodeSize
        val endCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var nextCode = endCode + 1
        val dictionary = HashMap<Int, Int>(512)
        val blocks = ByteArrayOutputStream()
        val block = ByteArray(255)
        var blockSize = 0
        var bitBuffer = 0
        var bitCount = 0

        fun flushBlock() {
            if (blockSize > 0) {
                blocks.write(blockSize)
                blocks.write(block, 0, blockSize)
                blockSize = 0
            }
        }

        fun emitByte(value: Int) {
            block[blockSize++] = value.toByte()
            if (blockSize == 255) flushBlock()
        }

        fun writeCode(code: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                emitByte(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }

        writeCode(clearCode)
        if (indices.isNotEmpty()) {
            var prefix = indices[0].toInt() and 0xFF
            for (index in 1 until indices.size) {
                val k = indices[index].toInt() and 0xFF
                val key = (prefix shl 8) or k
                val found = dictionary[key]
                if (found != null) {
                    prefix = found
                } else {
                    writeCode(prefix)
                    if (nextCode < 4096) {
                        dictionary[key] = nextCode++
                        if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                    } else {
                        writeCode(clearCode)
                        dictionary.clear()
                        codeSize = minCodeSize + 1
                        nextCode = endCode + 1
                    }
                    prefix = k
                }
            }
            writeCode(prefix)
        }
        writeCode(endCode)
        if (bitCount > 0) emitByte(bitBuffer and 0xFF)
        flushBlock()
        out.write(blocks.toByteArray())
        out.write(0)
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }
}
