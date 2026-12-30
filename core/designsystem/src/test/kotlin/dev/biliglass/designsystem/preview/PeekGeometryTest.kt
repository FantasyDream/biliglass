package dev.biliglass.designsystem.preview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class PeekGeometryTest {
    private fun input(
        width: Float,
        height: Float = 800f,
        safeTop: Float = 0f,
        safeBottom: Float = 0f,
        press: Offset = Offset(100f, 400f),
        source: Rect = Rect(20f, 300f, 300f, 470f),
        previewNatural: Float = 280f,
        previewMaxWidth: Float = 420f,
        menuNatural: Float = 300f,
        menuPreferredWidth: Float = 240f,
    ) = PeekLayoutInput(
        widthPx = width,
        heightPx = height,
        safeTopPx = safeTop,
        safeBottomPx = safeBottom,
        pressPoint = press,
        sourceRect = source,
        previewNaturalHeightPx = previewNatural,
        previewMaxWidthPx = previewMaxWidth,
        menuNaturalHeightPx = menuNatural,
        menuPreferredWidthPx = menuPreferredWidth,
    )

    @Test
    fun stackedWidthsUseExpectedPreviewWidthAndCentering() {
        listOf(320f, 360f, 411f, 675f).forEach { width ->
            val layout = computePeekLayout(input(width))
            val previewWidth = min(width - 24f, 420f)
            val menuWidth = 240f.coerceIn(180f, min(280f, width - 24f))
            assertTrue("width=$width", layout.stacked)
            assertEquals(previewWidth, layout.previewRect.width, 0.001f)
            assertEquals((width - previewWidth) / 2f, layout.previewRect.left, 0.001f)
            assertEquals(menuWidth, layout.menuRect.width, 0.001f)
            assertEquals(layout.previewRect.left, layout.menuRect.left, 0.001f)
            assertEquals(layout.previewRect.bottom + 12f, layout.menuRect.top, 0.001f)
        }
    }

    @Test
    fun wideWidthsUseSideBySideCenteredGroup() {
        listOf(676f, 840f).forEach { width ->
            val layout = computePeekLayout(input(width, safeTop = 24f, safeBottom = 30f, source = Rect(20f, 420f, 300f, 590f)))
            val previewWidth = min(420f, width - 24f - 12f - 280f)
            val menuWidth = 240f
            val groupWidth = previewWidth + 12f + menuWidth
            val groupLeft = (width - groupWidth) / 2f
            assertFalse("width=$width", layout.stacked)
            assertEquals(previewWidth, layout.previewRect.width, 0.001f)
            assertEquals(groupLeft, layout.previewRect.left, 0.001f)
            assertEquals(groupLeft + previewWidth + 12f, layout.menuRect.left, 0.001f)
            assertEquals(width / 2f, (layout.previewRect.left + layout.menuRect.right) / 2f, 0.001f)
            assertTrue(layout.previewRect.top >= 24f + 12f)
            assertTrue(layout.previewRect.bottom <= 800f - 30f - 12f)
            assertTrue(layout.menuRect.top >= 24f + 12f)
            assertTrue(layout.menuRect.bottom <= 800f - 30f - 12f + 0.001f)
        }
    }

    @Test
    fun wideGroupUsesSafeTopAndBottomForTallMenu() {
        val layout = computePeekLayout(
            input(
                width = 840f,
                height = 800f,
                safeTop = 32f,
                safeBottom = 24f,
                source = Rect(20f, 700f, 300f, 870f),
                previewNatural = 320f,
                menuNatural = 500f,
                menuPreferredWidth = 280f,
            ),
        )
        val topLimit = 32f + 12f
        val bottomLimit = 800f - 24f - 12f
        assertEquals(420f, layout.previewRect.width, 0.001f)
        assertEquals(280f, layout.menuRect.width, 0.001f)
        assertEquals((840f - (420f + 12f + 280f)) / 2f, layout.previewRect.left, 0.001f)
        assertEquals(bottomLimit - 320f, layout.previewRect.top, 0.001f)
        assertEquals(bottomLimit - 500f, layout.menuRect.top, 0.001f)
        assertTrue(layout.previewRect.bottom <= bottomLimit + 0.001f)
        assertTrue(layout.menuRect.bottom <= bottomLimit + 0.001f)
        assertFalse(layout.menuScrollable)
        assertTrue(layout.previewFits)
    }

    @Test
    fun pressSideAlignsStackedMenu() {
        val left = computePeekLayout(input(411f, press = Offset(100f, 400f)))
        assertTrue(left.stacked)
        assertTrue(left.menuAlignStart)
        assertEquals(left.previewRect.left, left.menuRect.left, 0.001f)

        val right = computePeekLayout(input(411f, press = Offset(300f, 400f)))
        assertTrue(right.stacked)
        assertFalse(right.menuAlignStart)
        assertEquals(right.previewRect.right, right.menuRect.right, 0.001f)
    }

    @Test
    fun previewNaturalHeightSmallAndLarge() {
        val small = computePeekLayout(input(360f, previewNatural = 120f))
        assertEquals(120f, small.previewVisibleHeightPx, 0.001f)
        assertEquals(120f, small.previewRect.height, 0.001f)
        assertTrue(small.previewFits)

        val large = computePeekLayout(input(360f, previewNatural = 2000f))
        val room = 800f - 24f
        val expectedVisible = max(room - 12f - 300f, 0.4f * room)
        assertEquals(expectedVisible, large.previewVisibleHeightPx, 0.001f)
        assertEquals(expectedVisible, large.previewRect.height, 0.001f)
        assertFalse(large.previewFits)
        assertEquals(room - expectedVisible - 12f, large.menuRect.height, 0.001f)
    }

    @Test
    fun menuScrollsWhenTallerThanAvailable() {
        val layout = computePeekLayout(input(360f, previewNatural = 200f, menuNatural = 1000f))
        val room = 800f - 24f
        val maxPreview = max(room - 12f - 1000f, 0.4f * room)
        val visible = min(200f, maxPreview)
        assertEquals(visible, layout.previewVisibleHeightPx, 0.001f)
        assertEquals(room - visible - 12f, layout.menuRect.height, 0.001f)
        assertTrue(layout.menuScrollable)
        assertTrue(layout.previewFits)
        assertEquals(12f, layout.previewRect.top, 0.001f)
        assertEquals(800f - 12f, layout.menuRect.bottom, 0.001f)
    }

    @Test
    fun emptyMenuStillLaysOutPreview() {
        val layout = computePeekLayout(input(360f, menuNatural = 0f, previewNatural = 280f))
        assertTrue(layout.stacked)
        assertEquals(280f, layout.previewVisibleHeightPx, 0.001f)
        assertEquals(0f, layout.menuRect.height, 0.001f)
        assertFalse(layout.menuScrollable)
        assertTrue(layout.previewFits)
        assertEquals(layout.previewRect.bottom + 12f, layout.menuRect.top, 0.001f)

        val wide = computePeekLayout(input(840f, menuNatural = 0f, previewNatural = 280f))
        assertFalse(wide.stacked)
        assertEquals(0f, wide.menuRect.height, 0.001f)
        assertFalse(wide.menuScrollable)
        assertTrue(wide.previewFits)
    }

    @Test
    fun shortHeightKeepsBoundsInsideSafeArea() {
        val stacked = computePeekLayout(input(360f, height = 300f, previewNatural = 300f, menuNatural = 200f))
        assertTrue(stacked.menuScrollable)
        assertFalse(stacked.previewFits)
        assertTrue(stacked.previewRect.top >= 12f)
        assertTrue(stacked.menuRect.bottom <= 300f - 12f + 0.001f)
        assertEquals(300f - 24f, stacked.previewRect.height + 12f + stacked.menuRect.height, 0.001f)

        val wide = computePeekLayout(input(840f, height = 40f, previewNatural = 100f, menuNatural = 200f))
        assertFalse(wide.stacked)
        assertFalse(wide.previewFits)
        assertTrue(wide.menuScrollable)
        assertTrue(wide.previewRect.top >= 12f)
        assertTrue(wide.previewRect.bottom <= 40f - 12f + 0.001f)
        assertTrue(wide.menuRect.bottom <= 40f - 12f + 0.001f)
        assertEquals(0f, wide.previewVisibleHeightPx, 0.001f)
    }

    @Test
    fun wideMenuLongerThanHeightScrollsAndFitsSafely() {
        val layout = computePeekLayout(input(840f, height = 400f, previewNatural = 150f, menuNatural = 1000f))
        assertFalse(layout.stacked)
        assertTrue(layout.menuScrollable)
        assertEquals(400f - 24f, layout.menuRect.height, 0.001f)
        assertEquals(12f, layout.menuRect.top, 0.001f)
        assertEquals(400f - 12f, layout.menuRect.bottom, 0.001f)
        assertTrue(layout.previewRect.bottom <= 400f - 12f + 0.001f)
    }

    @Test
    fun menuNaturalHeightCountsCompactRowsPaddingAndDividers() {
        assertEquals(0f, menuNaturalHeightPx(PeekMenuModel(emptyList()), 1f), 0.001f)

        val normal = PeekMenuItem("a", "A")
        val compact = PeekMenuItem("b", "B")
        assertEquals(
            12f + 2 * 48f,
            menuNaturalHeightPx(PeekMenuModel(listOf(PeekMenuSection(listOf(normal, normal)))), 1f),
            0.001f,
        )
        assertEquals(
            12f + 60f,
            menuNaturalHeightPx(PeekMenuModel(listOf(PeekMenuSection(listOf(compact, compact, compact), compact = true))), 1f),
            0.001f,
        )
        assertEquals(
            12f + 60f + 1f + 48f,
            menuNaturalHeightPx(
                PeekMenuModel(
                    listOf(
                        PeekMenuSection(listOf(compact), compact = true),
                        PeekMenuSection(emptyList()),
                        PeekMenuSection(listOf(normal)),
                    ),
                ),
                1f,
            ),
            0.001f,
        )
        val expected = 2f * (12f + 60f + 1f + 48f)
        val measured =
            menuNaturalHeightPx(
                PeekMenuModel(
                    listOf(
                        PeekMenuSection(listOf(compact), compact = true),
                        PeekMenuSection(listOf(normal)),
                    ),
                ),
                2f,
            )
        assertEquals(expected, measured, 0.001f)
    }

    @Test
    fun animationHelpersClampAtThresholds() {
        assertEquals(0f, peekContentAlpha(0f), 0f)
        assertEquals(0f, peekContentAlpha(-1f), 0f)
        assertEquals(1f, peekContentAlpha(0.35f), 0f)
        assertEquals(1f, peekContentAlpha(2f), 0f)

        assertEquals(20f, peekContentBlurDp(0f), 0f)
        assertEquals(20f, peekContentBlurDp(0.35f), 0f)
        assertEquals(0f, peekContentBlurDp(0.85f), 0f)
        assertEquals(0f, peekContentBlurDp(2f), 0f)

        assertEquals(0f, peekMenuContentAlpha(0.2f), 0f)
        assertEquals(0f, peekMenuContentAlpha(-1f), 0f)
        assertEquals(1f, peekMenuContentAlpha(0.5f), 0f)
        assertEquals(1f, peekMenuContentAlpha(2f), 0f)

        assertEquals(20f, peekMenuBlurDp(0.45f), 0f)
        assertEquals(20f, peekMenuBlurDp(0f), 0f)
        assertEquals(0f, peekMenuBlurDp(0.85f), 0f)
        assertEquals(0f, peekMenuBlurDp(2f), 0f)
    }

    @Test
    fun lerpRectAndPivotRectInterpolateEdgesAndClamp() {
        val from = Rect(10f, 20f, 50f, 80f)
        val to = Rect(100f, 120f, 300f, 220f)
        assertEquals(from, lerpRect(from, to, -1f))
        assertEquals(to, lerpRect(from, to, 2f))
        val mid = lerpRect(from, to, 0.5f)
        assertEquals(55f, mid.left, 0.001f)
        assertEquals(70f, mid.top, 0.001f)
        assertEquals(175f, mid.right, 0.001f)
        assertEquals(150f, mid.bottom, 0.001f)

        val pivot = Offset(50f, 10f)
        val target = Rect(20f, 10f, 120f, 80f)
        assertEquals(Rect(50f, 10f, 50f, 10f), pivotRect(pivot, target, 0f))
        val half = pivotRect(pivot, target, 0.5f)
        assertEquals(35f, half.left, 0.001f)
        assertEquals(10f, half.top, 0.001f)
        assertEquals(85f, half.right, 0.001f)
        assertEquals(45f, half.bottom, 0.001f)
        assertEquals(target, pivotRect(pivot, target, 1f))
    }
}
