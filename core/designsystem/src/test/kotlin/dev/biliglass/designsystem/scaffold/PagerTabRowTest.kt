package dev.biliglass.designsystem.scaffold

import org.junit.Assert.assertEquals
import org.junit.Test

class PagerTabRowTest {
    @Test
    fun indicatorPositionTracksPagerOffsetsAndClampsAtEnds() {
        assertEquals(0f, pagerTabPosition(currentPage = 0, offsetFraction = -0.4f, pageCount = 5), 0f)
        assertEquals(1.25f, pagerTabPosition(currentPage = 1, offsetFraction = 0.25f, pageCount = 5), 0f)
        assertEquals(4f, pagerTabPosition(currentPage = 4, offsetFraction = 0.4f, pageCount = 5), 0f)
        assertEquals(0f, pagerTabPosition(currentPage = 0, offsetFraction = 0f, pageCount = 0), 0f)
    }

    @Test
    fun indicatorBoundsInterpolateBetweenUnevenTabs() {
        val spans = PagerTabSpans()
        assertEquals(PagerTabSpan(0f, 0f), spans.at(0.5f))

        spans.update(index = 0, start = 0, width = 80)
        spans.update(index = 1, start = 80, width = 120)
        assertEquals(PagerTabSpan(40f, 100f), spans.at(0.5f))
        assertEquals(PagerTabSpan(80f, 120f), spans.at(1f))
        assertEquals(PagerTabSpan(80f, 120f), spans.at(2f))
        assertEquals(PagerTabSpan(0f, 80f), spans.at(-1f))
    }

    @Test
    fun textEmphasisFollowsGestureContinuouslyBetweenTabs() {
        assertEquals(1f, pagerTabEmphasis(index = 0, position = 0f, pageCount = 5), 0f)
        assertEquals(0.75f, pagerTabEmphasis(index = 0, position = 0.25f, pageCount = 5), 0f)
        assertEquals(0.25f, pagerTabEmphasis(index = 1, position = 0.25f, pageCount = 5), 0f)
        assertEquals(0f, pagerTabEmphasis(index = 2, position = 0.25f, pageCount = 5), 0f)
        assertEquals(1f, pagerTabEmphasis(index = 4, position = 4f, pageCount = 5), 0f)
        assertEquals(0f, pagerTabEmphasis(index = 1, position = 0f, pageCount = 0), 0f)
    }

    @Test
    fun remeasuringOneTabKeepsTheOtherTabBounds() {
        val spans = PagerTabSpans()
        spans.update(index = 0, start = 0, width = 80)
        spans.update(index = 1, start = 80, width = 120)
        spans.update(index = 1, start = 80, width = 132)
        assertEquals(PagerTabSpan(0f, 80f), spans.at(0f))
        assertEquals(PagerTabSpan(80f, 132f), spans.at(1f))
    }
}
