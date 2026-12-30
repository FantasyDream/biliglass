package dev.biliglass.feature.community

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.biliglass.data.dynamics.DynamicAuthor
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicLiveCard
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class DynamicLiveCardTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun rendersLivePreviewCardAndInvokesClick() {
        var clickedRoomId: Long? = null
        val item = DynamicItem(
            id = "live_dyn_1",
            type = "DYNAMIC_TYPE_LIVE_RCMD",
            author = DynamicAuthor(
                mid = 100L,
                name = "PoorPlayers 穷玩组",
                pubAction = "直播了",
            ),
            live = DynamicLiveCard(
                roomId = 778899L,
                title = "周末游戏联机夜",
                cover = null,
                areaName = "单机游戏",
                watchedText = "1.2万人看过",
                liveStatus = 1,
                badgeText = "直播中",
            ),
        )

        rule.setContent {
            BiliGlassTheme {
                DynamicCard(
                    item = item,
                    onLiveClick = { live -> clickedRoomId = live.roomId },
                )
            }
        }

        rule.onNodeWithText("PoorPlayers 穷玩组").assertIsDisplayed()
        rule.onNodeWithText("直播中").assertIsDisplayed()
        rule.onNodeWithText("单机游戏").assertIsDisplayed()
        rule.onNodeWithText("1.2万人看过").assertIsDisplayed()
        rule.onNodeWithText("周末游戏联机夜").assertIsDisplayed().performClick()

        assertEquals(778899L, clickedRoomId)
    }
}
