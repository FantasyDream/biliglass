package dev.biliglass.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelinePolicyTest {
    private val loop = PlaybackInterval(4, 2_000, 4_000, true)

    @Test fun loopWrapsAtEndAndIgnoresOtherParts() {
        assertNull(loop.redirect(4, 2_000, false))
        assertNull(loop.redirect(5, 4_000, true))
        assertEquals(2_000L, loop.redirect(4, 4_000, false))
        assertEquals(2_000L, loop.redirect(4, 3_999, true))
    }

    @Test fun skipDoesNotRetriggerAtDestination() {
        val skip = loop.copy(loop = false)
        assertNull(skip.redirect(4, 1_999, false))
        assertEquals(4_000L, skip.redirect(4, 2_000, false))
        assertNull(skip.redirect(4, 4_000, false))
    }

    @Test fun peaksUseDistinctRealBuckets() {
        assertEquals(emptyList<Long>(), heatPeaks(List(8) { .5f }, 12_000, 1500))
        assertEquals(listOf(1000L, 6000L), heatPeaks(listOf(0f,1f,1f,.8f,0f,0f,.9f,0f), 8_000, 1000))
    }

    @Test fun cachedCurveIgnoresOutOfBoundsComments() {
        val heat = cachedHeat(10_000L, List(10) { 3000L } + listOf(-1L, 10_000L))
        assertEquals(1000L, heat.stepMs)
        assertEquals(1f, heat.samples.sum(), .001f)
        assertEquals(listOf(3000L), heatPeaks(heat.samples, 10_000L, heat.stepMs))
    }

    @Test fun fineScrubbingHasStableAnchorAndClamps() {
        assertEquals(25_000L, seekDragPosition(25_000, 0f, 900, 3_600_000, true))
        assertEquals(26_000L, seekDragPosition(25_000, 10f, 900, 3_600_000, true))
        assertEquals(0L, seekDragPosition(25_000, -10f, 900, 3_600_000, false))
        assertEquals(100L, seekDragPosition(99, 20f, 100, 100, false))
    }
}
