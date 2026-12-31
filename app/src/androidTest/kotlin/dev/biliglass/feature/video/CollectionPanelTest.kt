package dev.biliglass.feature.video

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.biliglass.data.video.CollectionEpisode
import dev.biliglass.data.video.VideoCollection
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CollectionPanelTest {
    @get:Rule val rule = createComposeRule()

    @Test fun selectionUpdatesInPlaceAndKeepsReverseOrder() {
        val episodes = listOf(
            CollectionEpisode("BVx", 42, 1, "第一段"),
            CollectionEpisode("BVx", 42, 2, "第二段", 2),
            CollectionEpisode("BVy", 43, 3, "另一视频"),
        )
        val selected = mutableIntStateOf(0)
        rule.setContent {
            BiliGlassTheme {
                val current = episodes[selected.intValue]
                DetailCollectionPanel(
                    VideoCollection(7, "系列", episodes), current.bvid, current.aid,
                    current.cid, current.page, null, { selected.intValue = episodes.indexOf(it) },
                )
            }
        }
        rule.onAllNodesWithText("正在播放", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText("倒序").performClick()
        rule.onNodeWithText("第二段").performClick()
        rule.runOnIdle { assertEquals(1, selected.intValue) }
        rule.onNodeWithText("另一视频").performClick()
        rule.runOnIdle { assertEquals(2, selected.intValue) }
        rule.onNodeWithText("正序").assertIsDisplayed()
        rule.onNodeWithText("3 / 3").assertIsDisplayed()
    }

    @Test fun longCollectionOpensAtCurrentEpisodeAndAllowsJumpingBack() {
        val episodes = (1..500).map { CollectionEpisode("BVx", 42, it.toLong(), "片段$it", it) }
        val selected = mutableIntStateOf(347)
        rule.setContent {
            BiliGlassTheme {
                DetailCollectionPanel(
                    VideoCollection(7, "系列", episodes), "BVx", 42, selected.intValue.toLong(),
                    selected.intValue, null, { selected.intValue = it.page },
                )
            }
        }
        rule.onNodeWithText("片段347").assertIsDisplayed()
        rule.onNodeWithText("片段345").assertDoesNotExist()
        rule.onNodeWithText("倒序").performClick()
        rule.onNodeWithText("展开全部").performClick()
        val list = hasAnyAncestor(hasTestTag("collection_episodes"))
        rule.onNode(list and hasText("片段347")).assertIsDisplayed()
        rule.onNodeWithTag("collection_episodes").performScrollToIndex(0)
        rule.onNode(list and hasText("片段500")).assertIsDisplayed()
        rule.onNodeWithText("定位当前集").performClick()
        rule.onNode(list and hasText("片段348")).performClick()
        rule.onNodeWithTag("collection_episodes").assertDoesNotExist()
        rule.onNodeWithText("348 / 500").assertIsDisplayed()
        rule.onNodeWithText("正序").assertIsDisplayed()
    }
}
