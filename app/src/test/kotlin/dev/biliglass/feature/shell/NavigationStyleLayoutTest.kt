package dev.biliglass.feature.shell

import dev.biliglass.data.storage.AppNavigationStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationStyleLayoutTest {
    @Test
    fun autoKeepsBreakpointNavigationBehavior() {
        val compact = WindowLayout.forSize(360f, 800f)
        assertTrue(compact.showBottomBar)
        assertFalse(compact.showRail)
        val expanded = WindowLayout.forSize(900f, 900f)
        assertTrue(expanded.showRail)
        assertFalse(expanded.showBottomBar)
    }

    @Test
    fun preferenceCanForceRailOnCompactAndBottomBarOnExpanded() {
        val rail = WindowLayout.forSize(360f, 800f, AppNavigationStyle.Rail)
        assertTrue(rail.showRail)
        assertFalse(rail.showBottomBar)
        assertFalse(rail.twoPane)

        val bottom = WindowLayout.forSize(900f, 900f, AppNavigationStyle.BottomBar)
        assertTrue(bottom.showBottomBar)
        assertFalse(bottom.showRail)
        // Navigation style only changes bar/rail, not the expanded list/detail breakpoint.
        assertTrue(bottom.twoPane)
        assertEquals(WidthClass.Expanded, bottom.widthClass)
    }
}
