package dev.biliglass.designsystem

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassSegmentedBar
import dev.biliglass.designsystem.glass.hyperOsControlFill
import dev.biliglass.designsystem.glass.hyperOsControlRim
import dev.biliglass.designsystem.theme.BiliGlassTheme
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.ThemeMode
import dev.biliglass.designsystem.theme.ThemeOptions
import dev.biliglass.designsystem.theme.VisualStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HyperOsControlSurfaceTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun controlTokensAdaptBetweenSoftGlassAndPureMinimal() {
        var softDarkFill = Color.Unspecified
        var softDarkRim = Color.Unspecified
        var minimalDarkFill = Color.Unspecified
        var minimalDarkRim = Color.Unspecified
        var selectedFill = Color.Unspecified
        var selectedRim = Color.Unspecified
        var invertColor = Color.Unspecified
        var dividerColor = Color.Unspecified

        rule.setContent {
            BiliGlassTheme(
                options = ThemeOptions(
                    dark = true,
                    mode = ThemeMode.Dark,
                    visualStyle = VisualStyle.SoftGlass,
                ),
            ) {
                softDarkFill = hyperOsControlFill()
                softDarkRim = hyperOsControlRim()
                selectedFill = hyperOsControlFill(selected = true)
                selectedRim = hyperOsControlRim(selected = true)
                invertColor = ExtendedTheme.colors.invertChip
            }
            BiliGlassTheme(
                options = ThemeOptions(
                    dark = true,
                    mode = ThemeMode.Dark,
                    visualStyle = VisualStyle.PureMinimal,
                ),
            ) {
                minimalDarkFill = hyperOsControlFill()
                minimalDarkRim = hyperOsControlRim()
                dividerColor = ExtendedTheme.colors.divider
            }
        }

        rule.runOnIdle {
            assertTrue(softDarkFill.alpha in 0.05f..0.08f)
            assertTrue(softDarkRim.alpha > 0.10f)
            assertEquals(Color.Transparent, minimalDarkFill)
            assertEquals(dividerColor, minimalDarkRim)
            assertEquals(invertColor, selectedFill)
            assertEquals(Color.Transparent, selectedRim)
        }
    }

    @Test
    fun controlsRespondToClicksAcrossVisualStyles() {
        var style by mutableStateOf(VisualStyle.SoftGlass)
        var chipSelected by mutableStateOf(false)
        var segmentIndex by mutableIntStateOf(0)
        var buttonClicks = 0

        rule.setContent {
            BiliGlassTheme(
                options = ThemeOptions(
                    dark = true,
                    mode = ThemeMode.Dark,
                    visualStyle = style,
                ),
            ) {
                Column {
                    GlassButton(
                        text = "次要操作",
                        prominent = false,
                        onClick = { buttonClicks++ },
                    )
                    GlassChip(
                        text = "标签",
                        selected = chipSelected,
                        onClick = { chipSelected = !chipSelected },
                    )
                    GlassSegmentedBar(
                        labels = listOf("全部", "UP主"),
                        selectedIndex = segmentIndex,
                        onSelect = { segmentIndex = it },
                    )
                }
            }
        }

        rule.onNodeWithText("次要操作").assertIsDisplayed().performClick()
        rule.onNodeWithText("标签").assertIsDisplayed().performClick()
        rule.onNodeWithText("UP主").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(1, buttonClicks)
            assertTrue(chipSelected)
            assertEquals(1, segmentIndex)
        }
        rule.onNodeWithText("UP主").assertIsSelected()

        rule.runOnIdle { style = VisualStyle.PureMinimal }
        rule.waitForIdle()
        rule.onNodeWithText("全部").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(0, segmentIndex) }
        rule.onNodeWithText("全部").assertIsSelected()
    }
}
