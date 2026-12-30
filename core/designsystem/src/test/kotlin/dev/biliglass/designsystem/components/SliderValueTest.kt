package dev.biliglass.designsystem.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SliderValueTest {
    @Test
    fun continuousAndSteppedRangesUseTheSameEndpoints() {
        val range = 0.5f..2.5f
        assertEquals(0.5f, sliderValue(-1f, range, 3), 0f)
        assertEquals(2.5f, sliderValue(1.1f, range, 3), 0f)
        assertEquals(1f, sliderValue(.3f, range, 3), 0f)
        assertEquals(1.1f, sliderValue(.3f, range, 0), .001f)
        assertEquals(2f, sliderValue(.7f, 2f..2f, 0), 0f)
    }
}
