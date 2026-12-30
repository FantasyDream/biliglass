package dev.biliglass.feature.dynamics

import dev.biliglass.data.dynamics.DynamicsFeedTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicsInteractionTest {
    @Test
    fun tabTapSelectsDifferentTabAndSnapsWhilePagerIsMoving() {
        assertEquals(
            DynamicsTabTapAction.SelectTab,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.Video,
                current = DynamicsFeedTab.All,
                currentPage = 0,
                isScrollInProgress = false,
                scrolledPx = 0f,
            ),
        )
        assertEquals(
            DynamicsTabTapAction.SnapCurrentTab,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.All,
                current = DynamicsFeedTab.All,
                currentPage = 1,
                isScrollInProgress = false,
                scrolledPx = 0f,
            ),
        )
        assertEquals(
            DynamicsTabTapAction.SnapCurrentTab,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.All,
                current = DynamicsFeedTab.All,
                currentPage = 0,
                isScrollInProgress = true,
                scrolledPx = 0f,
            ),
        )
    }

    @Test
    fun reselectingTabScrollsToTopBeforeRefreshing() {
        assertEquals(
            DynamicsTabTapAction.ScrollToTop,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.All,
                current = DynamicsFeedTab.All,
                currentPage = 0,
                isScrollInProgress = false,
                scrolledPx = 24f,
            ),
        )
        assertEquals(
            DynamicsTabTapAction.Refresh,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.All,
                current = DynamicsFeedTab.All,
                currentPage = 0,
                isScrollInProgress = false,
                scrolledPx = 0f,
            ),
        )
        assertEquals(
            DynamicsTabTapAction.Refresh,
            dynamicsTabTapAction(
                requested = DynamicsFeedTab.All,
                current = DynamicsFeedTab.All,
                currentPage = 0,
                isScrollInProgress = false,
                scrolledPx = null,
            ),
        )
    }

    @Test
    fun articleListInputOnlyStaysVisibleOnArticleTab() {
        assertTrue(dynamicsArticleListInputVisible(DynamicsFeedTab.Article, requested = true))
        assertFalse(dynamicsArticleListInputVisible(DynamicsFeedTab.Video, requested = true))
        assertFalse(dynamicsArticleListInputVisible(DynamicsFeedTab.Article, requested = false))
    }
}
