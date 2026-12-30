package dev.biliglass.feature.live

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LivePlaybackGateTest {
    @Test
    fun inactivePageNeverPlaysWhenSourceBecomesReady() {
        val gate = LivePlaybackGate()

        gate.setPageActive(false)
        gate.setSourceReady(true)

        assertFalse(gate.shouldPlay)
    }

    @Test
    fun reactivatingPageResumesAnAlreadyReadySource() {
        val gate = LivePlaybackGate()
        gate.setSourceReady(true)

        gate.setPageActive(false)
        assertFalse(gate.shouldPlay)

        gate.setPageActive(true)
        assertTrue(gate.shouldPlay)
    }

    @Test
    fun activePageWaitsForSourceAndStopsAfterSourceFailure() {
        val gate = LivePlaybackGate()

        assertFalse(gate.shouldPlay)

        gate.setSourceReady(true)
        assertTrue(gate.shouldPlay)

        gate.setSourceReady(false)
        assertFalse(gate.shouldPlay)
    }

    @Test
    fun sourceRefreshWhileInactiveWaitsForPageToBecomeActive() {
        val gate = LivePlaybackGate()
        gate.setPageActive(false)
        gate.setSourceReady(true)

        gate.setSourceReady(false)
        gate.setSourceReady(true)

        assertFalse(gate.shouldPlay)
        gate.setPageActive(true)
        assertTrue(gate.shouldPlay)
    }

    @Test
    fun userPauseSurvivesPageChangesAndSourceReloads() {
        val gate = LivePlaybackGate()
        gate.setSourceReady(true)
        gate.setUserPaused(true)

        assertTrue(gate.isUserPaused)
        assertFalse(gate.shouldPlay)
        assertTrue(gate.canControl)

        gate.setPageActive(false)
        gate.setPageActive(true)
        gate.setSourceReady(false)
        gate.setSourceReady(true)

        assertFalse(gate.shouldPlay)
        assertTrue(gate.isUserPaused)
    }

    @Test
    fun resumingClearsUserPauseOnlyWhenSourceAndPageAreReady() {
        val gate = LivePlaybackGate()
        gate.setSourceReady(true)
        gate.setUserPaused(true)

        gate.setUserPaused(false)
        assertFalse(gate.isUserPaused)
        assertTrue(gate.shouldPlay)

        gate.setPageActive(false)
        assertFalse(gate.canControl)
        assertFalse(gate.shouldPlay)
    }
}
