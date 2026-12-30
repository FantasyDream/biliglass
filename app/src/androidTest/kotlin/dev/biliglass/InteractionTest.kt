package dev.biliglass

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import org.junit.Rule
import org.junit.Test

class InteractionTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val feedItem = SemanticsMatcher("feed item card") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("feed_item_") == true
    }

    @Test
    fun homeSubTabsSwitchAndReturnToRecommend() {
        rule.onNodeWithTag("tab_home").performClick()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_subtab_hot").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_subtab_hot").assertIsSelected()
        rule.onNodeWithTag("home_feed_hot").assertIsDisplayed()
        rule.onNodeWithTag("home_subtab_recommend").performClick()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_subtab_recommend").assertIsSelected()
        rule.onNodeWithTag("home_feed").assertIsDisplayed()
    }

    @Test
    fun reselectReturnsToTopAndRapidTapOpensOneDetail() {
        rule.onNodeWithTag("tab_home").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_subtab_recommend").performClick()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        val firstTag = rule.onAllNodes(feedItem).fetchSemanticsNodes()
            .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        rule.onNodeWithTag("home_feed").performScrollToIndex(8)
        rule.waitForIdle()
        rule.onNodeWithTag("tab_home").performClick()
        rule.waitForIdle()
        if (firstTag != null) {
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.onAllNodes(feedItem).fetchSemanticsNodes()
                    .firstOrNull()
                    ?.config?.getOrNull(SemanticsProperties.TestTag) == firstTag
            }
        }

        rule.onAllNodes(feedItem)[0].performTouchInput { doubleClick() }
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodesWithTag("video_detail").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithTag("video_detail").assertCountEquals(1)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(feedItem).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("home_feed").assertIsDisplayed()
    }
}
