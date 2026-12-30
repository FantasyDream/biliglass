package dev.biliglass.designsystem.scaffold

import dev.biliglass.designsystem.glass.browsingFadeStart
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.roundToInt

class BrowsingMaterialTest {
    @Test
    fun browsingTopBarTransitionsFromNakedToGlassWithScrollProgress() {
        val page = PageScrollState()
        assertEquals(0f, page.browsingGlass(32f, 1f), 0f)
        var offset = 128
        page.add(PageScrollState.Source({ offset }, null, null))
        assertEquals(1f, page.browsingGlass(32f, 0f), 0.001f)
        assertEquals(1f, page.browsingGlass(32f, 1f), 0.001f)
        offset = 16
        assertEquals(0.5f, page.browsingGlass(32f, 1f), 0.001f)
        assertEquals(0.5f, page.browsingGlass(32f, 0.5f), 0.001f)
        offset = 0
        assertEquals(0f, page.browsingGlass(32f, 1f), 0f)
    }

    @Test
    fun collapsedBlurStartsInsideStatusBarAndKeepsTheEightDpTail() {
        assertEquals(0f, browsingFadeStart(0f, 8f), 0f)
        assertEquals(0f, browsingFadeStart(8f, 8f), 0f)
        assertEquals(0.2f, browsingFadeStart(42f, 8f), 0.001f)
        assertEquals(20f, 56f * browsingFadeStart(56f, 8f), 0.001f)
        assertEquals(62f, 98f * browsingFadeStart(98f, 8f), 0.001f)
    }

    @Test
    fun browsingTopBarShrinksInsideProgressiveBlurInsteadOfHiding() {
        val expanded = computeBrowsingTopBarCompactLayout(
            statusBarTop = 40,
            rowHeight = 56,
            pinnedHeight = 0,
            shrinkFraction = 0f,
            expandedExtendPx = 8f,
            compactExtendPx = 12f,
        )
        assertEquals(1f, expanded.scale, 0.001f)
        assertEquals(56f, expanded.visibleRowHeight, 0.001f)
        assertEquals(0f, expanded.translationY, 0.001f)
        assertEquals(104, expanded.backgroundHeight)

        val compact = computeBrowsingTopBarCompactLayout(
            statusBarTop = 40,
            rowHeight = 56,
            pinnedHeight = 0,
            shrinkFraction = 1f,
            expandedExtendPx = 8f,
            compactExtendPx = 12f,
        )
        assertEquals(TopBarCompactScale, compact.scale, 0.001f)
        assertEquals(56f * TopBarCompactHeightFraction, compact.visibleRowHeight, 0.001f)
        assertEquals(-(56f - compact.visibleRowHeight) / 2f, compact.translationY, 0.001f)
        assertEquals((40f + compact.visibleRowHeight + 12f).roundToInt(), compact.backgroundHeight)
    }
}
