package dev.biliglass.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDetailContentPolicyTest {
    @Test
    fun detailActionsHaveAccessibleTouchTargets() {
        assertTrue(DETAIL_MIN_TOUCH_DP >= 44)
    }

    @Test
    fun detailTabsShowOverviewAndFormattedCommentCount() {
        val tabs = detailTabSpecs("1.2万")
        assertEquals(listOf("简介", "评论 1.2万"), tabs.map { it.label })
        assertEquals("评论", detailTabSpecs(null).last().label)
    }

    @Test
    fun descriptionTokenizerRecognizesLinksMentionsVideoRefsAndTimecodes() {
        val tokens = tokenizeDetailDescription(
            "看 BV1xx411c7mD 和 av170001 @测试 01:05 https://b23.tv/demo",
            maxDurationMs = 120_000L,
        )
        assertTrue(tokens.any { it is DetailDescriptionToken.VideoRef && it.bvid == "BV1xx411c7mD" })
        assertTrue(tokens.any { it is DetailDescriptionToken.VideoRef && it.aid == 170001L })
        assertTrue(tokens.any { it is DetailDescriptionToken.Mention && it.text == "@测试" })
        assertTrue(tokens.any { it is DetailDescriptionToken.TimeCode && it.timeMs == 65_000L })
        assertTrue(tokens.any { it is DetailDescriptionToken.Link && it.url == "https://b23.tv/demo" })
    }

    @Test
    fun descriptionTokenizerIgnoresTimecodesBeyondVideoDuration() {
        val tokens = tokenizeDetailDescription("01:30 03:00", maxDurationMs = 120_000L)
        assertEquals(1, tokens.filterIsInstance<DetailDescriptionToken.TimeCode>().size)
        assertEquals(90_000L, tokens.filterIsInstance<DetailDescriptionToken.TimeCode>().single().timeMs)
    }

    @Test
    fun activeChapterUsesExplicitEndOrNextStart() {
        val ranges = listOf(
            DetailTimeRange(0L, 10_000L),
            DetailTimeRange(10_000L, null),
            DetailTimeRange(30_000L, null),
        )
        assertEquals(0, activeDetailTimeRangeIndex(ranges, 5_000L))
        assertEquals(1, activeDetailTimeRangeIndex(ranges, 15_000L))
        assertEquals(2, activeDetailTimeRangeIndex(ranges, 31_000L))
        assertEquals(-1, activeDetailTimeRangeIndex(emptyList(), 0L))
    }

    @Test
    fun progressAndSummaryHelpersClampAndDescribeState() {
        assertEquals(0f, detailProgressFraction(0, 0))
        assertEquals(1f, detailProgressFraction(9, 5))
        assertEquals("已过滤 3 条", detailRelatedSummary(3, true))
        assertEquals("已按设置过滤", detailRelatedSummary(0, true))
        assertEquals(null, detailRelatedSummary(0, false))
        assertEquals("1:02:03", detailPlaybackTime(3_723_000L))
    }
}
