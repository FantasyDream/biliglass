package dev.biliglass.platform.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayRefreshModeTest {
    private val modes = listOf(
        DisplayRefreshMode.Mode(id = 1, refreshRate = 60f),
        DisplayRefreshMode.Mode(id = 2, refreshRate = 90f),
        DisplayRefreshMode.Mode(id = 3, refreshRate = 120f),
        DisplayRefreshMode.Mode(id = 4, refreshRate = 48f),
    )

    @Test
    fun systemReturnsNullAndDefaultModeId() {
        assertNull(DisplayRefreshMode.selectMode("system", modes))
        assertEquals(0, DisplayRefreshMode.preferredDisplayModeId("system", modes))
    }

    @Test
    fun highSelectsHighestRefreshRate() {
        assertEquals(3, DisplayRefreshMode.selectMode("high", modes)?.id)
        assertEquals(3, DisplayRefreshMode.preferredDisplayModeId("high", modes))
    }

    @Test
    fun standardSelectsClosestTo60Hz() {
        assertEquals(1, DisplayRefreshMode.selectMode("standard", modes)?.id)
        val below = listOf(
            DisplayRefreshMode.Mode(id = 10, refreshRate = 50f),
            DisplayRefreshMode.Mode(id = 11, refreshRate = 59.94f),
            DisplayRefreshMode.Mode(id = 12, refreshRate = 120f),
        )
        assertEquals(11, DisplayRefreshMode.selectMode("standard", below)?.id)
        val above = listOf(
            DisplayRefreshMode.Mode(id = 20, refreshRate = 90f),
            DisplayRefreshMode.Mode(id = 21, refreshRate = 62f),
            DisplayRefreshMode.Mode(id = 22, refreshRate = 120f),
        )
        assertEquals(21, DisplayRefreshMode.selectMode("standard", above)?.id)
    }

    @Test
    fun emptyModesReturnNullAndDefaultModeId() {
        assertNull(DisplayRefreshMode.selectMode("high", emptyList()))
        assertNull(DisplayRefreshMode.selectMode("standard", emptyList()))
        assertNull(DisplayRefreshMode.selectMode("system", emptyList()))
        assertEquals(0, DisplayRefreshMode.preferredDisplayModeId("high", emptyList()))
        assertEquals(0, DisplayRefreshMode.preferredDisplayModeId("standard", emptyList()))
    }

    @Test
    fun unknownOrCaseVariedModesFallBackSafely() {
        assertNull(DisplayRefreshMode.selectMode("unknown", modes))
        assertEquals(0, DisplayRefreshMode.preferredDisplayModeId("unknown", modes))
        assertEquals(3, DisplayRefreshMode.selectMode(" HIGH ", modes)?.id)
        assertEquals(1, DisplayRefreshMode.selectMode("Standard", modes)?.id)
    }
}
