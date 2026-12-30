package dev.biliglass.feature.home

import dev.biliglass.data.discovery.DiscoveryFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStateTest {
    @Test
    fun channelsKeepIndependentAnchorsAndRefreshRequests() {
        val state = HomeState()
        val recommend = state.anchorFor(HomeTab.Recommend.id)
        val hot = state.anchorFor(HomeTab.Hot.id)
        assertNotSame(recommend, hot)
        recommend.index = 12
        recommend.id = "occ:12"
        hot.index = 4
        assertEquals(12, state.anchorFor(HomeTab.Recommend.id).index)
        assertEquals(4, state.anchorFor(HomeTab.Hot.id).index)

        state.requestRefresh(HomeTab.Hot.id)
        assertTrue(state.refreshRequested(HomeTab.Hot.id))
        assertFalse(state.refreshRequested(HomeTab.Recommend.id))
        state.consumeRefresh(HomeTab.Hot.id)
        assertFalse(state.refreshRequested(HomeTab.Hot.id))
    }

    @Test
    fun onlyConnectedHomeTabsAreVisible() {
        assertEquals(
            listOf(
                HomeTab.Recommend,
                HomeTab.Hot,
                HomeTab.Category,
                HomeTab.Bangumi,
                HomeTab.Cinema,
            ),
            HomeTab.visible,
        )
    }

    @Test
    fun selectedTabAndAnchorsSurviveStateRoundTrip() {
        val state = HomeState().apply {
            selectedTabIndex = 3
            selectedTabId = HomeTab.Bangumi.id
            anchorFor(HomeTab.Bangumi.id).apply {
                index = 8
                id = "ss:123"
                offset = 42
            }
            anchorFor(HomeTab.Cinema.id).apply {
                index = 2
                id = "ss:456"
                offset = 7
            }
        }
        val restored = HomeState().restoreFromSave(state.encodeForSave())
        assertEquals(3, restored.selectedTabIndex)
        assertEquals(HomeTab.Bangumi.id, restored.selectedTabId)
        assertEquals(8, restored.anchorFor(HomeTab.Bangumi.id).index)
        assertEquals("ss:123", restored.anchorFor(HomeTab.Bangumi.id).id)
        assertEquals(42, restored.anchorFor(HomeTab.Bangumi.id).offset)
        assertEquals("ss:456", restored.anchorFor(HomeTab.Cinema.id).id)
        assertFalse(restored.anchorFor(HomeTab.Cinema.id).restored)
    }

    @Test
    fun embeddedChannelReselectIsOneShotPerTab() {
        val state = HomeState()
        state.requestReselect(HomeTab.Category.id)
        assertEquals(1, state.reselectRequested(HomeTab.Category.id))
        assertEquals(0, state.reselectRequested(HomeTab.Cinema.id))
        state.consumeReselect(HomeTab.Category.id)
        assertEquals(0, state.reselectRequested(HomeTab.Category.id))
        state.requestReselect(HomeTab.Category.id)
        assertEquals(1, state.reselectRequested(HomeTab.Category.id))
    }

    @Test
    fun firstFilterRecordingDoesNotCountAsAChange() {
        val state = HomeState()
        val filter = DiscoveryFilter()
        assertFalse(state.recordFilter(HomeTab.Recommend.id, filter))
        assertFalse(state.recordFilter(HomeTab.Recommend.id, filter))
        assertTrue(state.recordFilter(HomeTab.Recommend.id, filter.copy(enabled = false)))
        assertFalse(state.recordFilter(HomeTab.Hot.id, filter.copy(enabled = false)))
    }

    @Test
    fun doubleReselectRequiresTwoTapsWithinFiveHundredMillis() {
        assertFalse(isHomeDoubleReselect(nowMillis = 1_000L, lastReselectMillis = 0L))
        assertFalse(isHomeDoubleReselect(nowMillis = 1_500L, lastReselectMillis = 999L))
        assertTrue(isHomeDoubleReselect(nowMillis = 1_500L, lastReselectMillis = 1_000L))
        assertTrue(isHomeDoubleReselect(nowMillis = 1_200L, lastReselectMillis = 1_001L))
        assertFalse(isHomeDoubleReselect(nowMillis = 1_000L, lastReselectMillis = 1_200L))
    }
}
