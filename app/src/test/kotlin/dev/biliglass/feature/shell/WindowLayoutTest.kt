package dev.biliglass.feature.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLayoutTest {
    @Test
    fun breakpointsMatch599600839840() {
        val at599 = WindowLayout.forSize(599f, 800f)
        assertEquals(WidthClass.Compact, at599.widthClass)
        assertTrue(at599.showBottomBar)
        assertFalse(at599.showRail)
        assertFalse(at599.twoPane)

        val at600 = WindowLayout.forSize(600f, 800f)
        assertEquals(WidthClass.Medium, at600.widthClass)
        assertFalse(at600.showBottomBar)
        assertTrue(at600.showRail)
        assertFalse(at600.twoPane)

        val at839 = WindowLayout.forSize(839f, 1100f)
        assertEquals(WidthClass.Medium, at839.widthClass)
        assertFalse(at839.twoPane)

        val at840 = WindowLayout.forSize(840f, 1100f)
        assertEquals(WidthClass.Expanded, at840.widthClass)
        assertTrue(at840.showRail)
        assertTrue(at840.twoPane)
    }

    @Test
    fun shortLandscapeKeepsSinglePane() {
        val short = WindowLayout.forSize(840f, 360f)
        assertTrue(short.showRail)
        assertFalse(short.twoPane)
    }
}
