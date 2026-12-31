package dev.biliglass.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.MotionConfig
import dev.biliglass.designsystem.theme.MotionMode
import dev.biliglass.designsystem.theme.pressScale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PressFeedbackTest {
    @get:Rule val rule = createComposeRule()

    @Test fun pressInsetsContentAndReleaseRestoresIt() = verifyPress(MotionMode.Normal)
    @Test fun reducedMotionKeepsContentStationary() = verifyPress(MotionMode.ReduceMotion)
    @Test fun disabledAnimationsKeepContentStationary() = verifyPress(MotionMode.SystemAnimationsOff)

    private fun verifyPress(mode: MotionMode) {
        val source = MutableInteractionSource()
        rule.setContent {
            CompositionLocalProvider(LocalMotionConfig provides MotionConfig(mode)) {
                Box(Modifier.size(96.dp).background(Color.White).testTag("surface")) {
                    Box(Modifier.fillMaxSize().pressScale(source).background(Color.Black)
                        .clickable(source, indication = null) {})
                }
            }
        }
        val surface = rule.onNodeWithTag("surface")
        fun edge(): Color {
            val pixels = surface.captureToImage().toPixelMap()
            return pixels[0, pixels.height / 2]
        }
        assertEquals(Color.Black, edge())
        surface.performTouchInput { down(center) }
        rule.waitForIdle()
        assertEquals(if (mode != MotionMode.Normal) Color.Black else Color.White, edge())
        surface.performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(Color.Black, edge())
    }
}
