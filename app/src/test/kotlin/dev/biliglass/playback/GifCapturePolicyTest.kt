package dev.biliglass.playback

import dev.biliglass.playback.capture.GifCapturePlan
import dev.biliglass.playback.capture.GifCapturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifCapturePolicyTest {
    @Test
    fun planBoundsFramesIntervalAndDuration() {
        val plan = GifCapturePolicy.plan(durationMs = 2_000L, maxFrames = 12, requestedIntervalMs = 120)
        assertEquals(12, plan.frameCount)
        assertEquals(120, plan.intervalMs)
        val short = GifCapturePolicy.plan(durationMs = 100L, maxFrames = 100, requestedIntervalMs = 1)
        assertEquals(12, short.frameCount)
        assertEquals(40, short.intervalMs)
        val capped = GifCapturePolicy.plan(durationMs = 100_000L, maxFrames = 5, requestedIntervalMs = 500)
        assertEquals(5, capped.frameCount)
    }

    @Test
    fun duplicateAndByteBudgetDetectionUseBoundedSampling() {
        val pixels = IntArray(256) { 0xFF336699.toInt() }
        assertTrue(GifCapturePolicy.isDuplicate(pixels, pixels.copyOf(), tolerance = 0, stride = 64))
        val changed = pixels.copyOf().also { it[0] = 0xFFFFFFFF.toInt() }
        assertFalse(GifCapturePolicy.isDuplicate(pixels, changed, tolerance = 0, stride = 64))
        assertFalse(GifCapturePolicy.isDuplicate(null, pixels))
        val plan = GifCapturePlan(frameCount = 2, intervalMs = 100, maxTotalBytes = 32)
        assertFalse(GifCapturePolicy.exceedsByteBudget(32, plan))
        assertTrue(GifCapturePolicy.exceedsByteBudget(33, plan))
    }
}
