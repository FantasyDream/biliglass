package dev.biliglass.designsystem.scaffold

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.resume

class BrowsingChromeTest {
    private class ImmediateFrameClock : MonotonicFrameClock {
        private var time = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            time += FRAME_NANOS
            return onFrame(time)
        }
    }

    private class ManualFrameClock : MonotonicFrameClock {
        private var time = 0L
        private val pending = mutableListOf<CancellableContinuation<Unit>>()

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            suspendCancellableCoroutine<Unit> { cont ->
                pending.add(cont)
                cont.invokeOnCancellation { pending.remove(cont) }
            }
            time += FRAME_NANOS
            return onFrame(time)
        }

        fun step() {
            val current = pending.toList()
            pending.clear()
            current.forEach { if (it.isActive) it.resume(Unit) }
        }
    }

    private fun withChrome(
        clock: MonotonicFrameClock = ImmediateFrameClock(),
        block: (CoroutineScope, BrowsingChromeState, Any) -> Unit,
    ) {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock + job)
        try {
            val state = BrowsingChromeState(scope, travelPx = 56f, hideStartPx = 12f, foldAtPx = 24f, revertPx = 12f)
            val token = state.attach(KEY, 56f, 12f, 24f, 12f)
            block(scope, state, token)
        } finally {
            job.cancel()
        }
    }

    private fun assertState(
        state: BrowsingChromeState,
        topHidePx: Float,
        fold: Float,
        merge: Float,
        compact: Boolean,
    ) {
        assertEquals(topHidePx, state.topHidePx, 0.1f)
        assertEquals(fold, state.fold, 0.02f)
        assertEquals(merge, state.merge, 0.02f)
        assertEquals(compact, state.isCompact)
    }

    private fun settleCompact(state: BrowsingChromeState, token: Any) {
        state.onScroll(token, -68f, 0f) { SCROLLED }
        state.onScrollEnd(token) { SCROLLED }
        assertTrue(state.isCompact)
    }

    @Test
    fun thresholdsDuringDragAndOnRelease() {
        val cases = listOf(
            ThresholdCase(delta = 12f, dragHide = 0f, dragFold = 0f, dragMerge = 0f, keepsFold = false, settlesCompact = false),
            ThresholdCase(delta = 24f, dragHide = 12f, dragFold = 0f, dragMerge = 0f, keepsFold = false, settlesCompact = false),
            ThresholdCase(delta = 25f, dragHide = 13f, dragFold = 1f, dragMerge = 0f, keepsFold = true, settlesCompact = false),
            ThresholdCase(delta = 40f, dragHide = 28f, dragFold = 1f, dragMerge = 0f, keepsFold = true, settlesCompact = false),
            ThresholdCase(delta = 41f, dragHide = 29f, dragFold = 1f, dragMerge = 0f, keepsFold = false, settlesCompact = true),
            ThresholdCase(delta = 68f, dragHide = 56f, dragFold = 1f, dragMerge = 1f, keepsFold = false, settlesCompact = true),
        )
        cases.forEach { case ->
            withChrome { _, state, token ->
                state.onScroll(token, -case.delta, 0f) { SCROLLED }
                assertState(state, case.dragHide, case.dragFold, case.dragMerge, compact = false)
                assertEquals(case.dragHide / 56f, state.topHide, 0.01f)
                state.onScrollEnd(token) { SCROLLED }
                when {
                    case.settlesCompact -> assertState(state, 56f, 1f, 1f, compact = true)
                    case.keepsFold -> assertState(state, 0f, 1f, 0f, compact = false)
                    else -> assertState(state, 0f, 0f, 0f, compact = false)
                }
            }
        }
    }

    @Test
    fun stoppingWhileScrollingForwardDoesNotRestoreTheBottomBar() {
        withChrome { _, state, token ->
            state.onScroll(token, -25f, 0f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 0f, 1f, 0f, compact = false)

            // A new forward gesture resumes from the compact bar instead of expanding it.
            state.onScroll(token, -4f, 0f) { SCROLLED }
            assertState(state, 0f, 1f, 0f, compact = false)
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 0f, 1f, 0f, compact = false)

            state.onScroll(token, 13f, 0f) { SCROLLED }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun returningToTheTopRestoresTheBottomBarAfterAStop() {
        withChrome { _, state, token ->
            state.onScroll(token, -25f, 0f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 0f, 1f, 0f, compact = false)
            state.onScrollEnd(token) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun reverseFromCompactHoldsAt12AndRestoresAt13() {
        withChrome { _, state, token ->
            settleCompact(state, token)
            state.onScroll(token, 5f, 0f) { SCROLLED }
            state.onScroll(token, 7f, 0f) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = true)
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = true)
        }
        withChrome { _, state, token ->
            settleCompact(state, token)
            state.onScroll(token, 12f, 0f) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = true)
            state.onScroll(token, 1f, 0f) { SCROLLED }
            assertState(state, 0f, 0f, 0f, compact = false)
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun reverseMidDragFollowsProgressAndExpandsBeyond12() {
        withChrome { _, state, token ->
            state.onScroll(token, -41f, 0f) { SCROLLED }
            assertState(state, 29f, 1f, 0f, compact = false)
            state.onScroll(token, 6f, 0f) { SCROLLED }
            assertState(state, 23f, 0f, 0f, compact = false)
        }
        withChrome { _, state, token ->
            state.onScroll(token, -68f, 0f) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = false)
            state.onScroll(token, 6f, 0f) { SCROLLED }
            assertState(state, 50f, 1f, 0f, compact = false)
        }
        withChrome { _, state, token ->
            state.onScroll(token, -41f, 0f) { SCROLLED }
            state.onScroll(token, 13f, 0f) { SCROLLED }
            assertState(state, 0f, 0f, 0f, compact = false)
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun topGateLimitsHidingAndPreventsCompactSettle() {
        withChrome { _, state, token ->
            state.onScroll(token, -68f, 0f) { 30f }
            assertState(state, 30f, 1f, 0f, compact = false)
            state.onScrollEnd(token) { 30f }
            assertState(state, 0f, 1f, 0f, compact = false)
            state.onScroll(token, 13f, 0f) { 30f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
        withChrome { _, state, token ->
            state.onScroll(token, -68f, 0f) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
            state.onScrollEnd(token) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun pagerFreezeBeforeFlingEndPreservesFoldUntilUserScrollsBack() {
        withChrome { _, state, token ->
            state.onScroll(token, -80f, 0f) { SCROLLED }
            state.configurePage(token, enabled = true, frozen = true)
            state.onScrollEnd(token) { SCROLLED }
            state.configurePage(token, enabled = true, frozen = false)
            state.onScroll(token, 0f, 0.1f) { SCROLLED }
            state.onScroll(token, -2f, 0f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            assertEquals(1f, state.fold, 0f)
            state.onScroll(token, 15f, 0f) { SCROLLED }
            assertEquals(0f, state.fold, 0f)
        }
    }

    @Test
    fun overscrollAtTopExpands() {
        withChrome { _, state, token ->
            settleCompact(state, token)
            state.onScroll(token, 0f, 8f) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
        withChrome { _, state, token ->
            state.onScroll(token, -41f, 0f) { SCROLLED }
            assertState(state, 29f, 1f, 0f, compact = false)
            state.onScroll(token, 0f, 4f) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun explicitExpandThenNextUpwardScrollCollapsesAgain() {
        withChrome { _, state, token ->
            settleCompact(state, token)
            state.expand()
            assertState(state, 0f, 0f, 0f, compact = false)
            assertTrue(state.revealedByExpand)
            state.onScroll(token, -68f, 0f) { SCROLLED }
            assertFalse(state.revealedByExpand)
            assertState(state, 56f, 1f, 1f, compact = false)
            state.onScrollEnd(token) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = true)
            state.expand()
            assertTrue(state.revealedByExpand)
            state.onScrollEnd(token) { 0f }
            assertFalse(state.revealedByExpand)
        }
    }

    @Test
    fun freezeKeepsCurrentProgressIgnoresEventsAndCancelsAnimations() {
        val clock = ManualFrameClock()
        withChrome(clock) { _, state, token ->
            state.onScroll(token, -25f, 0f) { SCROLLED }
            assertEquals(13f, state.topHidePx, 0.1f)
            var steps = 0
            while ((state.fold <= 0f || state.fold >= 1f) && steps < 16) {
                clock.step()
                steps++
            }
            val foldBefore = state.fold
            assertTrue(foldBefore > 0f && foldBefore < 1f)
            state.freeze(true)
            val topHideBefore = state.topHidePx
            val foldFrozen = state.fold
            val mergeFrozen = state.merge
            state.onScroll(token, -100f, 0f) { SCROLLED }
            state.onScroll(token, 100f, 0f) { SCROLLED }
            state.onScroll(token, 0f, 100f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            clock.step()
            clock.step()
            assertEquals(topHideBefore, state.topHidePx, 0f)
            assertEquals(foldFrozen, state.fold, 0f)
            assertEquals(mergeFrozen, state.merge, 0f)
            assertFalse(state.isCompact)
            state.freeze(false)
            state.onScroll(token, -68f, 0f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            assertTrue(state.isCompact)
        }
    }

    @Test
    fun keyChangeResetsAndSameKeyReattachRestoresCompact() {
        withChrome { _, state, token ->
            settleCompact(state, token)
            state.detach(token)
            val again = state.attach(KEY, 56f, 12f, 24f, 12f)
            assertState(state, 56f, 1f, 1f, compact = true)
            state.detach(again)
            val other = state.attach("other", 56f, 12f, 24f, 12f)
            assertState(state, 0f, 0f, 0f, compact = false)
            state.detach(other)
        }
    }

    @Test
    fun dragDuringSettleAnimationTakesOverImmediately() {
        val clock = ManualFrameClock()
        withChrome(clock) { _, state, token ->
            state.onScroll(token, -68f, 0f) { SCROLLED }
            state.onScrollEnd(token) { SCROLLED }
            repeat(200) { clock.step() }
            assertState(state, 56f, 1f, 1f, compact = true)
            state.expand()
            state.onScroll(token, -13f, 0f) { SCROLLED }
            assertEquals(1f, state.topHidePx, 0.05f)
        }
    }

    @Test
    fun pageScrollDispatchesObserversAndRemovesThem() {
        val page = PageScrollState()
        val events = mutableListOf<String>()
        val observer = object : ScrollObserver {
            override fun onScroll(consumedY: Float, availableY: Float) {
                events += "scroll:$consumedY:$availableY"
            }

            override fun onScrollEnd() {
                events += "end"
            }
        }
        page.addObserver(observer)
        page.scrollWatcher.onPostScroll(Offset(0f, -10f), Offset(0f, 5f), NestedScrollSource.UserInput)
        runBlocking { page.scrollWatcher.onPostFling(Velocity.Zero, Velocity.Zero) }
        assertEquals(listOf("scroll:-10.0:5.0", "end"), events)
        page.removeObserver(observer)
        events.clear()
        page.scrollWatcher.onPostScroll(Offset(0f, -3f), Offset.Zero, NestedScrollSource.UserInput)
        runBlocking { page.scrollWatcher.onPostFling(Velocity.Zero, Velocity.Zero) }
        assertTrue(events.isEmpty())
    }

    @Test
    fun stalePageAndPauseReasonsCannotUnlockEachOther() {
        withChrome { _, state, old ->
            val token = state.attach("live", 56f, 12f, 24f, 12f)
            state.configurePage(old, enabled = false, frozen = false)
            settleCompact(state, token)
            state.freeze(true)
            state.configurePage(token, enabled = true, frozen = true)
            state.freeze(false)
            state.onScroll(token, 50f, 0f) { SCROLLED }
            assertState(state, 56f, 1f, 1f, compact = true)
            state.configurePage(token, enabled = true, frozen = false)
            state.onScroll(token, 1f, 0f) { 0f }
            assertState(state, 0f, 0f, 0f, compact = false)
        }
    }

    @Test
    fun restoreDoesNotCountAsGestureAndInertiaStillSettles() {
        val page = PageScrollState()
        val events = mutableListOf<Float>()
        page.addObserver(object : ScrollObserver {
            override fun onScroll(consumedY: Float, availableY: Float) { events += consumedY }
            override fun onScrollEnd() { events += 0f }
        })
        fun scroll(y: Float, source: NestedScrollSource) {
            page.scrollWatcher.onPostScroll(Offset(0f, y), Offset.Zero, source)
        }
        scroll(-400f, NestedScrollSource.SideEffect)
        scroll(-18f, NestedScrollSource.UserInput)
        scroll(-50f, NestedScrollSource.SideEffect)
        runBlocking { page.scrollWatcher.onPostFling(Velocity.Zero, Velocity.Zero) }
        scroll(-600f, NestedScrollSource.SideEffect)
        assertEquals(listOf(-18f, -50f, 0f), events)
    }

    private data class ThresholdCase(
        val delta: Float,
        val dragHide: Float,
        val dragFold: Float,
        val dragMerge: Float,
        val keepsFold: Boolean,
        val settlesCompact: Boolean,
    )

    private companion object {
        const val KEY = "feed"
        const val SCROLLED = 500f
        const val FRAME_NANOS = 16_000_000L
    }
}
