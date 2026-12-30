package dev.biliglass.feature.live

import dev.biliglass.data.live.LiveRoomCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveDiscoveryPullRefreshTest {
    @Test
    fun belowThresholdReleaseDoesNotRefreshAndResetsDistance() {
        val pull = LiveDiscoveryPullUpState(thresholdPx = 100f)

        pull.pull(60f)

        assertTrue(pull.isPulling)
        assertEquals(0.6f, pull.progress, 0.0001f)
        assertFalse(pull.isReady)
        assertFalse(pull.takeRelease())
        assertEquals(0f, pull.pullDistance, 0f)
        assertFalse(pull.takeRelease())
    }

    @Test
    fun releaseAfterThresholdRefreshesOnlyOnce() {
        val pull = LiveDiscoveryPullUpState(thresholdPx = 100f)

        pull.pull(70f)
        pull.pull(30f)

        assertTrue(pull.isReady)
        assertEquals(1f, pull.progress, 0f)
        assertTrue(pull.takeRelease())
        assertFalse(pull.isPulling)
        assertFalse(pull.takeRelease())
    }

    @Test
    fun reverseScrollResetCancelsArmedRefresh() {
        val pull = LiveDiscoveryPullUpState(thresholdPx = 100f)

        pull.pull(120f)
        assertTrue(pull.isReady)
        pull.reset()

        assertFalse(pull.isPulling)
        assertFalse(pull.isReady)
        assertFalse(pull.takeRelease())
    }

    @Test
    fun pullDistanceIsCappedWithoutDisarmingRefresh() {
        val pull = LiveDiscoveryPullUpState(thresholdPx = 100f)

        pull.pull(10_000f)

        assertEquals(150f, pull.pullDistance, 0f)
        assertTrue(pull.isReady)
        assertEquals(1f, pull.progress, 0f)
        assertTrue(pull.takeRelease())
    }

    @Test
    fun invalidDeltaIsIgnored() {
        val pull = LiveDiscoveryPullUpState(thresholdPx = 100f)

        pull.pull(Float.NaN)
        pull.pull(Float.POSITIVE_INFINITY)
        pull.pull(0f)
        pull.pull(-20f)

        assertEquals(0f, pull.pullDistance, 0f)
    }

    @Test
    fun thresholdMustBePositive() {
        assertFailsWith<IllegalArgumentException> {
            LiveDiscoveryPullUpState(thresholdPx = 0f)
        }
    }

    @Test
    fun shortPageCanRefreshEvenWhenPaginationIsAvailable() {
        val state = discoveredState(hasMore = true)

        assertTrue(state.canStartRefresh)
        assertTrue(state.canLoadNextPage)
    }

    @Test
    fun lastPageAndEmptyStateCanRefreshButCannotPaginate() {
        val state = discoveredState(hasMore = false)

        assertTrue(state.canStartRefresh)

        assertFalse(state.copy(loading = true).canStartRefresh)
        assertFalse(state.copy(refreshing = true).canStartRefresh)
        assertFalse(state.copy(loadingMore = true).canStartRefresh)
        assertTrue(state.copy(cards = emptyList()).canStartRefresh)
        assertFalse(state.canLoadNextPage)
    }

    @Test
    fun refreshAndPaginationAreMutuallyBlockedWhileBusy() {
        val state = discoveredState(hasMore = true)

        assertTrue(state.canStartRefresh)
        assertTrue(state.canLoadNextPage)

        assertFalse(state.copy(loading = true).canStartRefresh)
        assertFalse(state.copy(loading = true).canLoadNextPage)
        assertFalse(state.copy(refreshing = true).canStartRefresh)
        assertFalse(state.copy(refreshing = true).canLoadNextPage)
        assertFalse(state.copy(loadingMore = true).canStartRefresh)
        assertFalse(state.copy(loadingMore = true).canLoadNextPage)
    }

    @Test
    fun prefetchUsesThreeRowsAndIgnoresStaleKeys() {
        val room = discoveredState(true).cards.single()
        val cards = (1L..20L).map { room.copy(roomId = it) }
        assertFalse(nearLiveGridEnd(cards, null, 2))
        assertFalse(nearLiveGridEnd(cards, 50, 2))
        assertFalse(nearLiveGridEnd(cards, 13, 2))
        assertTrue(nearLiveGridEnd(cards, 14, 2))
        assertTrue(nearLiveGridEnd(cards, 8, 4))
        assertTrue(nearLiveGridEnd(listOf(room), 1, 2))
    }

    @Test
    fun bottomRefreshAndPrefetchNeverCompeteAndFailuresWaitForRetry() {
        val state = discoveredState(true)
        assertTrue(state.canPrefetch)
        assertFalse(state.canRefreshFromBottom)
        assertFalse(state.copy(loadingMore = true).canPrefetch)
        assertFalse(state.copy(error = "offline").canPrefetch)
        assertTrue(state.copy(error = "offline").canLoadNextPage)
        assertTrue(state.copy(hasMore = false).canRefreshFromBottom)
        assertFalse(state.copy(hasMore = false).canPrefetch)
    }

    private fun discoveredState(hasMore: Boolean) = LiveDiscoveryUiState(
        cards = listOf(
            LiveRoomCard(
                roomId = 1L,
                title = "测试直播",
                uname = "主播",
            ),
        ),
        hasMore = hasMore,
    )
}
