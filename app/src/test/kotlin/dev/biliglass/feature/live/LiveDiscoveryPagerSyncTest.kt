package dev.biliglass.feature.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveDiscoveryPagerSyncTest {
    @Test
    fun rapidRequestsKeepOnlyTheLatestTabPending() {
        val first = LiveDiscoveryPagerSync().request(LiveDiscoveryMode.Following)
        val second = first.request(LiveDiscoveryMode.Area)
        val latest = second.request(LiveDiscoveryMode.Recommend)

        assertEquals(3L, latest.requestGeneration)
        assertEquals(LiveDiscoveryMode.Recommend, latest.pendingMode)
    }

    @Test
    fun staleAnimationCompletionCannotClearANewerTabRequest() {
        val first = LiveDiscoveryPagerSync().request(LiveDiscoveryMode.Following)
        val latest = first.request(LiveDiscoveryMode.Area)

        val afterStaleCompletion = latest.finish(
            generation = first.requestGeneration,
            requestedMode = LiveDiscoveryMode.Following,
            currentMode = LiveDiscoveryMode.Area,
        )

        assertEquals(latest, afterStaleCompletion)
        assertEquals(LiveDiscoveryMode.Area, afterStaleCompletion.pendingMode)
    }

    @Test
    fun onlyTheLatestAnimationCompletionReleasesPagerSync() {
        val first = LiveDiscoveryPagerSync().request(LiveDiscoveryMode.Following)
        val latest = first.request(LiveDiscoveryMode.Area)

        val finished = latest.finish(
            generation = latest.requestGeneration,
            requestedMode = LiveDiscoveryMode.Area,
            currentMode = LiveDiscoveryMode.Area,
        )

        assertNull(finished.pendingMode)
    }

    @Test
    fun pagerSettlementCannotOverridePendingTabAnimation() {
        val sync = LiveDiscoveryPagerSync().request(LiveDiscoveryMode.Area)

        val modeToApply = sync.modeToApply(
            currentMode = LiveDiscoveryMode.Area,
            settledMode = LiveDiscoveryMode.Following,
            isScrollInProgress = false,
        )

        assertNull(modeToApply)
    }

    @Test
    fun interruptedAnimationWaitsForDragToSettleThenUsesActualPage() {
        val active = LiveDiscoveryPagerSync().request(LiveDiscoveryMode.Area)
        val interrupted = active.finish(
            generation = active.requestGeneration,
            requestedMode = LiveDiscoveryMode.Area,
            currentMode = LiveDiscoveryMode.Area,
        )

        assertNull(interrupted.pendingMode)
        assertNull(
            interrupted.modeToApply(
                currentMode = LiveDiscoveryMode.Area,
                settledMode = LiveDiscoveryMode.Following,
                isScrollInProgress = true,
            ),
        )
        assertEquals(
            LiveDiscoveryMode.Following,
            interrupted.modeToApply(
                currentMode = LiveDiscoveryMode.Area,
                settledMode = LiveDiscoveryMode.Following,
                isScrollInProgress = false,
            ),
        )
    }

    @Test
    fun settledSwipeKeepsTabAndContentAligned() {
        val sync = LiveDiscoveryPagerSync()

        assertEquals(
            LiveDiscoveryMode.Area,
            sync.modeToApply(
                currentMode = LiveDiscoveryMode.Recommend,
                settledMode = LiveDiscoveryMode.Area,
                isScrollInProgress = false,
            ),
        )
        assertNull(
            sync.modeToApply(
                currentMode = LiveDiscoveryMode.Area,
                settledMode = LiveDiscoveryMode.Area,
                isScrollInProgress = false,
            ),
        )
    }
}
