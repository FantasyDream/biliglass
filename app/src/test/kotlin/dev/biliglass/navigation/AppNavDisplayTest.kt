package dev.biliglass.navigation

import dev.biliglass.designsystem.theme.MotionConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavDisplayTest {
    @Test
    fun pagesUsePlainCrossFadeWithoutStackedMotion() {
        assertEquals(0f, pageTransition(MotionConfig()).targetContentZIndex)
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
