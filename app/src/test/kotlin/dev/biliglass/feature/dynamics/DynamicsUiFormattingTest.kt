package dev.biliglass.feature.dynamics

import dev.biliglass.data.dynamics.DynamicArticleCard
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicVideoCard
import dev.biliglass.feature.community.dynamicActionLabel
import dev.biliglass.feature.community.formatDynamicVideoStat
import dev.biliglass.feature.community.shouldShowDynamicHeaderTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicsUiFormattingTest {
    @Test
    fun formatDynamicVideoStatFormatsRawNumbersAndPreservesFormattedStrings() {
        assertNull(formatDynamicVideoStat(null))
        assertNull(formatDynamicVideoStat("   "))
        assertEquals("999", formatDynamicVideoStat("999"))
        assertEquals("1.2万", formatDynamicVideoStat("12345"))
        assertEquals("1.5亿", formatDynamicVideoStat("150000000"))
        assertEquals("8.6万", formatDynamicVideoStat(" 8.6万 "))
    }

    @Test
    fun headerTitleSkipsDuplicatesOfVideoOrArticleTitle() {
        val duplicateVideo = DynamicItem(
            id = "1",
            title = "视频标题",
            video = DynamicVideoCard(title = " 视频标题 "),
        )
        assertFalse(shouldShowDynamicHeaderTitle(duplicateVideo))

        val distinctHeader = DynamicItem(
            id = "2",
            title = "动态标题",
            video = DynamicVideoCard(title = "视频标题"),
        )
        assertTrue(shouldShowDynamicHeaderTitle(distinctHeader))

        val duplicateArticle = DynamicItem(
            id = "3",
            title = "专栏标题",
            article = DynamicArticleCard(title = "专栏标题"),
        )
        assertFalse(shouldShowDynamicHeaderTitle(duplicateArticle))
    }

    @Test
    fun dynamicActionLabelFallsBackWhenZero() {
        assertEquals("点赞", dynamicActionLabel(0L, "点赞"))
        assertEquals("42", dynamicActionLabel(42L, "评论"))
        assertEquals("2.3万", dynamicActionLabel(23_400L, "转发"))
    }
}
