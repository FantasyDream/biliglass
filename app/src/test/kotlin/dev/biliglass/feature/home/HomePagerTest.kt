package dev.biliglass.feature.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePagerTest {
    @Test
    fun horizontalPagingStaysActiveThroughOffsetAndSettleFling() {
        assertFalse(isHomeHorizontalPaging(isScrollInProgress = false, pageOffsetFraction = 0f))
        assertTrue(isHomeHorizontalPaging(isScrollInProgress = false, pageOffsetFraction = 0.002f))
        assertTrue(isHomeHorizontalPaging(isScrollInProgress = false, pageOffsetFraction = -0.002f))
        assertTrue(isHomeHorizontalPaging(isScrollInProgress = true, pageOffsetFraction = 0f))
    }
}
