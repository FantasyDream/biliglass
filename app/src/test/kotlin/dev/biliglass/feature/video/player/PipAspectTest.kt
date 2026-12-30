package dev.biliglass.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PipAspectTest {
    @Test fun handlesPortraitLandscapeAndInvalidSources() {
        assertEquals(562, pipAspectMilli(9f / 16))
        assertEquals(1777, pipAspectMilli(16f / 9))
        assertEquals(419, pipAspectMilli(0.15f))
        assertEquals(2390, pipAspectMilli(3.5f))
        assertEquals(1778, pipAspectMilli(Float.NaN))
    }
}
