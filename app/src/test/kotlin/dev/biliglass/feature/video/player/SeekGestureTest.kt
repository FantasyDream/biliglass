package dev.biliglass.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekGestureTest {
    @Test fun fixedWidthIsIndependentOfMovieLength() {
        assertEquals(90_000L, dragTarget(60_000L, 7_200_000L, .25f, false, 10, 120))
        assertEquals(30_000L, dragTarget(60_000L, 7_200_000L, -.25f, false, 10, 120))
    }

    @Test fun relativeMovementAndBounds() {
        assertEquals(20_000L, dragTarget(0, 400_000L, .5f, true, 10, 120))
        assertEquals(0L, dragTarget(20, 100, -1f, false, 10, 120))
        assertEquals(100L, dragTarget(20, 100, 1f, false, 10, 120))
        assertEquals(20L, dragTarget(20, 100, Float.NaN, false, 10, 120))
        assertEquals(0L, dragTarget(20, 0, 1f, false, 10, 120))
    }

    @Test fun diagonalMotionDoesNotHijackAControl() {
        assertEquals(null, dominantDragAxis(30f, 20f))
        assertEquals(GestureDragAxis.Vertical, dominantDragAxis(1f, -50f))
        assertEquals(GestureDragAxis.Horizontal, dominantDragAxis(-50f, 0f))
        assertEquals(true, cancelScrubAt(95f, 2f, 100f, 80f))
        assertEquals(true, cancelScrubAt(6f, 7f, 100f, 80f))
        assertEquals(false, cancelScrubAt(50f, 2f, 100f, 80f))
        assertEquals(false, cancelScrubAt(1f, 72f, 100f, 80f))
        assertEquals(false, cancelScrubAt(Float.NaN, 2f, 100f, 80f))
        assertEquals(false, cancelScrubAt(95f, 2f, Float.POSITIVE_INFINITY, 80f))
    }

    @Test fun playbackOrderRoundTripsEveryChoice() {
        for (order in PlaybackOrder.entries) {
            assertEquals(order, PlaybackOrder.resolve(order.repeat, order.advance, order == PlaybackOrder.Continuous))
        }
    }
}
