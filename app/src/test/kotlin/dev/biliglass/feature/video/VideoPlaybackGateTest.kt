package dev.biliglass.feature.video

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoPlaybackGateTest {
    @Test
    fun coveredVideoCannotStartEvenWhenItsNetworkRequestFinishesLate() {
        val gate = VideoPlaybackGate()
        gate.setVisibility(true, false, false)
        gate.setVisibility(false, false, false)
        assertFalse(gate.requestPlay())
        assertFalse(gate.setVisibility(false, false, false))
        assertTrue(gate.setVisibility(true, false, false))
        assertFalse(gate.setVisibility(true, false, true))
    }

    @Test
    fun backgroundPermissionDoesNotCarryAcrossPages() {
        val gate = VideoPlaybackGate()
        gate.setVisibility(true, false, false)
        assertTrue(gate.requestPlay())
        assertFalse(gate.setVisibility(false, false, true))
        assertFalse(gate.allowed)
        assertFalse(gate.setVisibility(true, true, false))
        assertTrue(gate.setVisibility(true, false, false))
    }

    @Test
    fun manualPauseAndExpiredSleepTimerStayPaused() {
        val gate = VideoPlaybackGate()
        gate.setVisibility(true, false, false)
        gate.setVisibility(false, false, false)
        assertFalse(gate.setVisibility(true, false, false))
        gate.setVisibility(true, true, true)
        gate.cancelResume()
        assertFalse(gate.setVisibility(true, false, false))
    }
}
