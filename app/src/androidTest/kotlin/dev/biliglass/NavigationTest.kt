package dev.biliglass

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import org.junit.Rule
import org.junit.Test

class NavigationTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val feedItem = SemanticsMatcher("feed item card") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("feed_item_") == true
    }

    @Test
    fun detailHidesRootBarAndReturnsToOriginalFeed() {
        resetToRecommend()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodes(feedItem)[0].performClick()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "video_detail"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("video_detail").assertIsDisplayed()
        rule.onNodeWithTag("tab_home").assertDoesNotExist()
        rule.onNodeWithTag("tab_dynamics").assertDoesNotExist()
        val player = SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "player_section")
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(player, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val bounds = rule.onNode(player, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        if (rule.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            org.junit.Assert.assertEquals("Inline video must leave space for details", 16f / 9f, bounds.width / bounds.height, .03f)
        }

        rule.onNodeWithTag("comments_preview_card").assertIsDisplayed().performClick()
        rule.onNodeWithTag("comments_list").assertIsDisplayed()
        org.junit.Assert.assertEquals("Comments must not resize or remove the video surface", bounds,
            rule.onNode(player, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("comments_preview_card").assertIsDisplayed()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_feed").assertIsDisplayed()
    }

    @Test
    fun homeBarStaysFoldedAfterFlingAndRestoresOnReverse() {
        resetToRecommend()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().size >= 4
        }
        fun tabWidth() = rule.onNodeWithTag("tab_home").fetchSemanticsNode().boundsInRoot.width
        val initialWidth = tabWidth()
        val feed = rule.onNodeWithTag("home_feed")
        feed.performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1200)
        org.junit.Assert.assertTrue("Navigation should stay folded", tabWidth() < initialWidth)
        feed.performTouchInput { swipeDown(startY = height * .32f, endY = height * .72f) }
        rule.waitForIdle()
        org.junit.Assert.assertEquals(initialWidth, tabWidth(), 1f)
    }

    @Test
    fun liveSwipeAndTabTapStayInSync() {
        resetToRecommend()
        rule.onNodeWithTag("tab_live").performClick()
        val pager = rule.onNodeWithTag("live_discovery")
        rule.onNodeWithTag("live_mode_recommend").performClick()
        pager.performTouchInput { swipeLeft() }
        rule.onNodeWithTag("live_mode_following").assertIsSelected()
        pager.performTouchInput { swipeLeft() }
        rule.onNodeWithTag("live_mode_area").assertIsSelected()
        pager.performTouchInput { swipeRight() }
        rule.onNodeWithTag("live_mode_following").assertIsSelected()
        rule.onNodeWithTag("live_mode_recommend").performClick()
        rule.onNodeWithTag("live_mode_recommend").assertIsSelected()
    }

    @Test
    fun rootTabsKeepIndependentStacksAndSwitchBack() {
        resetToRecommend()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("tab_live").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("live_discovery").assertIsDisplayed()
        rule.onNodeWithTag("live_mode_following").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("live_mode_following").assertIsSelected()
        rule.onNodeWithTag("tab_dynamics").performClick()
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "动态")).assertIsDisplayed()
        rule.onNodeWithTag("tab_mine").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tab_mine").assertIsSelected()
        rule.onNodeWithTag("tab_live").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("live_mode_following").assertIsSelected()
        rule.onNodeWithTag("live_mode_recommend").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tab_home").performClick()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_feed").assertIsDisplayed()
    }

    @Test
    fun shortcutsAndSearchKeepTheCurrentChannel() {
        resetToRecommend()
        rule.onNodeWithTag("home_subtab_hot").performClick()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "hot_entry_ranking"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        listOf("hot_entry_ranking", "hot_entry_popular", "hot_entry_precious").forEach {
            rule.onNodeWithTag(it).assertIsDisplayed()
        }
        rule.onNodeWithTag("hot_entry_ranking").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("root_search").assertDoesNotExist()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("home_subtab_hot").assertIsSelected()
        rule.onNodeWithTag("root_search").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("search_input").performTextInput("bili")
        rule.onNodeWithContentDescription("清空搜索").performClick()
        rule.onNodeWithTag("search_discovery").assertIsDisplayed()
        rule.onNodeWithContentDescription("关闭搜索").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_subtab_hot").assertIsSelected()
        rule.onNodeWithTag("root_search").assertIsDisplayed()
        resetToRecommend()
    }

    @Test
    fun homeVerticalScrollKeepsFourTabsAndSearchAvailable() {
        resetToRecommend()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_feed").performTouchInput {
            swipeUp(startY = bottom * 0.78f, endY = top + (bottom - top) * 0.22f, durationMillis = 450)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("root_expand").assertDoesNotExist()
        listOf("tab_home", "tab_live", "tab_dynamics", "tab_mine", "root_search").forEach {
            rule.onNodeWithTag(it).assertIsDisplayed()
        }
        rule.onNodeWithTag("home_subtab_recommend").assertIsDisplayed()
    }

    private fun resetToRecommend() {
        rule.onNodeWithTag("tab_home").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_subtab_recommend").performClick()
        rule.waitForIdle()
    }
}
