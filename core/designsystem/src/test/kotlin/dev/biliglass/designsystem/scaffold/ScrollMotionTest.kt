package dev.biliglass.designsystem.scaffold

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.resume

class ScrollMotionTest {
    private class ImmediateFrameClock : MonotonicFrameClock {
        private var time = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            time += FRAME_NANOS
            return onFrame(time)
        }
    }

    private class ManualFrameClock : MonotonicFrameClock {
        private var time = 0L
        private var pending: CancellableContinuation<Unit>? = null

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            suspendCancellableCoroutine<Unit> { cont ->
                pending = cont
                cont.invokeOnCancellation { if (pending === cont) pending = null }
            }
            time += FRAME_NANOS
            return onFrame(time)
        }

        fun step() {
            val cont = pending ?: return
            pending = null
            if (cont.isActive) cont.resume(Unit)
        }
    }

    private fun immediateScope(block: (CoroutineScope) -> Unit) {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + ImmediateFrameClock() + job)
        try {
            block(scope)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun toggleTriggersOnlyStrictlyBeyond24dp() {
        immediateScope { scope ->
            val progress =
                DirectedProgress(
                    distance = 24f,
                    snapping = false,
                    toggle = true,
                    scope = scope,
                    enabled = { true },
                )
            progress.onScroll(-12f, 0f)
            assertEquals(0f, progress.value, 0f)
            progress.onScroll(-12f, 0f)
            assertEquals(0f, progress.value, 0f)
            progress.onScroll(-1f, 0f)
            assertEquals(1f, progress.value, 0.001f)
        }
    }

    @Test
    fun reversalClearsAccumulationBeforeCountingNewDirection() {
        immediateScope { scope ->
            val progress =
                DirectedProgress(
                    distance = 24f,
                    snapping = false,
                    toggle = true,
                    scope = scope,
                    enabled = { true },
                )
            repeat(4) {
                progress.onScroll(-10f, 0f)
                progress.onScroll(10f, 0f)
                assertEquals(0f, progress.value, 0f)
            }
            progress.onScroll(-12f, 0f)
            progress.onScroll(12f, 0f)
            progress.onScroll(-12f, 0f)
            assertEquals(0f, progress.value, 0f)

            progress.onScroll(-25f, 0f)
            assertEquals(1f, progress.value, 0.001f)
            progress.onScroll(12f, 0f)
            progress.onScroll(12f, 0f)
            assertEquals(1f, progress.value, 0.001f)
            progress.onScroll(1f, 0f)
            assertEquals(0f, progress.value, 0.001f)
        }
    }

    @Test
    fun disabledProgressFreezesWithoutResetting() {
        immediateScope { scope ->
            val progress =
                DirectedProgress(
                    distance = 24f,
                    snapping = false,
                    toggle = true,
                    scope = scope,
                    initial = 0.5f,
                    enabled = { false },
                )
            assertEquals(0.5f, progress.value, 0f)
            progress.onScroll(-100f, 0f)
            assertEquals(0.5f, progress.value, 0f)
            progress.onScroll(0f, 100f)
            assertEquals(0.5f, progress.value, 0f)
            progress.onScrollEnd()
            assertEquals(0.5f, progress.value, 0f)
        }
    }

    @Test
    fun freezeCancelsActiveAnimationAndKeepsCurrentValue() {
        val clock = ManualFrameClock()
        val job = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock + job)
        var enabled = true
        try {
            val progress =
                DirectedProgress(
                    distance = 24f,
                    snapping = false,
                    toggle = true,
                    scope = scope,
                    enabled = { enabled },
                )
            progress.onScroll(-25f, 0f)
            var steps = 0
            while (progress.value == 0f && steps < 32) {
                clock.step()
                steps++
            }
            assertTrue(progress.value > 0f)
            assertTrue(progress.value < 1f)
            val before = progress.value
            enabled = false
            progress.freeze()
            assertEquals(before, progress.value, 0f)
            progress.onScroll(-100f, 0f)
            clock.step()
            clock.step()
            assertEquals(before, progress.value, 0f)
        } finally {
            job.cancel()
        }
    }

    private companion object {
        const val FRAME_NANOS = 16_000_000L
    }
}
