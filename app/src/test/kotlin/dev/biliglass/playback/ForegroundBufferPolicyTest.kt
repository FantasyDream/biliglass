package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundBufferPolicyTest {
    @Test
    fun lowBufferRequiresPlayingKnownDurationAndRemainingBudget() {
        assertFalse(ForegroundBufferPolicy.isLow(1_000L, 2_000L, 60_000L, playing = false))
        assertFalse(ForegroundBufferPolicy.isLow(1_000L, 2_000L, durationMs = 0L, playing = true))
        assertTrue(ForegroundBufferPolicy.isLow(1_000L, 5_000L, 60_000L, playing = true))
        assertFalse(ForegroundBufferPolicy.isLow(1_000L, 12_000L, 60_000L, playing = true))
        val snapshot = PlaybackSnapshot(
            state = PlaybackState.Playing,
            positionMs = 1_000L,
            bufferedPositionMs = 4_000L,
            durationMs = 60_000L,
            isPlaying = true,
        )
        assertTrue(ForegroundBufferPolicy.isLow(snapshot))
    }

    @Test
    fun observeLowEmitsOnlyTransitions() = runTest {
        val flow = MutableStateFlow(
            PlaybackSnapshot(
                state = PlaybackState.Playing,
                positionMs = 1_000L,
                bufferedPositionMs = 2_000L,
                durationMs = 60_000L,
                isPlaying = true,
            ),
        )
        val changes = mutableListOf<Boolean>()
        val job = ForegroundBufferPolicy.observeLow(flow, backgroundScope) { changes += it }
        runCurrent()
        flow.value = flow.value.copy(bufferedPositionMs = 20_000L)
        runCurrent()
        flow.value = flow.value.copy(positionMs = 15_000L, bufferedPositionMs = 20_000L)
        runCurrent()
        job.cancel()
        assertEquals(listOf(true, false, true), changes)
    }
}
