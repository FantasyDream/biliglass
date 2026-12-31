package dev.biliglass.feature.video

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DetailActionsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun compactRailKeepsLabelsAndDistinctTouchTargets() {
        val actions = listOf(DetailGlyph.Like to "点赞", DetailGlyph.Coin to "投币",
            DetailGlyph.Favorite to "收藏", DetailGlyph.Share to "分享")
        val clicked = mutableListOf<DetailGlyph>()
        rule.setContent {
            BiliGlassTheme {
                Row(Modifier.width(280.dp)) {
                    actions.forEach { (glyph, label) ->
                        DetailRailAction(glyph, label, active = glyph == DetailGlyph.Like, enabled = true) {
                            clicked.add(glyph)
                        }
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("取消点赞").assertIsDisplayed()
        actions.forEach { (_, label) ->
            rule.onNodeWithText(label).assertIsDisplayed().assertWidthIsAtLeast(48.dp).performClick()
        }
        rule.runOnIdle { assertEquals(actions.map { it.first }, clicked) }
    }
}
