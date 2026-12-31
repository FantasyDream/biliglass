package dev.biliglass.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import dev.biliglass.designsystem.theme.MotionConfig
import dev.biliglass.designsystem.theme.MotionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavDisplayTest {
    @Test
    fun returningKeepsTheOutgoingPageAboveTheDestination() {
        assertEquals(0f, pageTransition(MotionConfig()).targetContentZIndex)
        assertEquals(-1f, pageTransition(MotionConfig(), back = true).targetContentZIndex)
        val reduced = MotionConfig(MotionMode.ReduceMotion)
        assertEquals(pageTransition(reduced).targetContentEnter, pageTransition(reduced, back = true).targetContentEnter)
        val off = pageTransition(MotionConfig(MotionMode.SystemAnimationsOff))
        assertEquals(EnterTransition.None, off.targetContentEnter)
        assertEquals(ExitTransition.None, off.initialContentExit)
    }

    @Test
    fun twoPaneNeverUsesAVideoPageAsTheNextVideosLeftPane() {
        assertTrue(
            shouldUseTwoPaneScene(
                enabled = true,
                topIsVideoDetail = true,
                belowIsVideoDetail = false,
            ),
        )
        assertFalse(
            shouldUseTwoPaneScene(
                enabled = true,
                topIsVideoDetail = true,
                belowIsVideoDetail = true,
            ),
        )
        assertFalse(
            shouldUseTwoPaneScene(
                enabled = false,
                topIsVideoDetail = true,
                belowIsVideoDetail = false,
            ),
        )
        assertFalse(
            shouldUseTwoPaneScene(
                enabled = true,
                topIsVideoDetail = false,
                belowIsVideoDetail = false,
            ),
        )
    }
}
