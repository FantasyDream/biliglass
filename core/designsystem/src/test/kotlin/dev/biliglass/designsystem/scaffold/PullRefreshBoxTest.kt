package dev.biliglass.designsystem.scaffold

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRefreshBoxTest {
    @Test
    fun pagerGestureBlocksPullRefreshUntilItHasSettled() {
        assertTrue(pullRefreshEnabled(enabled = true, pagerScrolling = false))
        assertFalse(pullRefreshEnabled(enabled = true, pagerScrolling = true))
        assertFalse(pullRefreshEnabled(enabled = false, pagerScrolling = false))
    }

    @Test
    fun refreshGateRejectsDisabledRefreshingAndReentrantRequests() {
        val gate = RefreshRequestGate()
        assertFalse(gate.start(enabled = false, refreshing = false))
        assertFalse(gate.start(enabled = true, refreshing = true))
        assertTrue(gate.start(enabled = true, refreshing = false))
        assertFalse(gate.start(enabled = true, refreshing = false))
        gate.finish()
        assertTrue(gate.start(enabled = true, refreshing = false))
        gate.finish()
        assertFalse(gate.start(enabled = true, refreshing = true))
    }
}
