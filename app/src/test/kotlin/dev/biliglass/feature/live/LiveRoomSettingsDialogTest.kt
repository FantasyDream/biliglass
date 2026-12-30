package dev.biliglass.feature.live

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveRoomSettingsDialogTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun settingsDialogUsesPlayerPanelAndKeepsPlaybackControls() {
        var settings by mutableStateOf(LiveSettingsData())
        var dismissed = 0

        rule.setContent {
            BiliGlassTheme {
                LiveRoomSettingsDialog(
                    state = LiveRoomUiState(),
                    settings = settings,
                    onDismiss = { dismissed++ },
                    onAddKeyword = {},
                    onRemoveKeyword = {},
                    onBlockUser = {},
                    onUnblockUser = {},
                    onToggleType = {},
                    onToggleFollow = {},
                    onToggleMedal = {},
                    onUpdateSuperChat = { _, _, _, _ -> },
                    onUpdateSettings = { transform -> settings = transform(settings) },
                    onToggleAudioOnly = {},
                    playerVolumeBoost = 1f,
                    onPlayerVolumeBoostChange = {},
                )
            }
        }

        rule.onNodeWithText("直播设置").assertIsDisplayed()
        rule.onNodeWithText("完成").assertIsDisplayed()
        rule.onNodeWithText("拉伸").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(LiveVideoFit.Fill.storageKey, settings.videoFit) }

        rule.onNodeWithText("水平镜像").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(true, settings.mirrorHorizontal) }

        rule.onNodeWithText("完成").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(1, dismissed) }
    }
}
