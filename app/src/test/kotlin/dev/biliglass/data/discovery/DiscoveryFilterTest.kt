package dev.biliglass.data.discovery

import dev.biliglass.data.feed.FeedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryFilterTest {
    private fun item(
        id: String = "BV1test",
        title: String = "正常标题",
        ownerName: String = "UP 主",
        ownerMid: Long? = 100L,
        durationSec: Int = 300,
        playCount: Long = 10_000L,
        likeCount: Long? = 500L,
        followed: Boolean = false,
        tname: String? = "知识",
    ): FeedItem = FeedItem(
        id = id,
        occurrenceId = id,
        title = title,
        ownerName = ownerName,
        coverRes = 0,
        durationSec = durationSec,
        playCount = playCount,
        danmakuCount = 10,
        bvid = id.takeIf { it.startsWith("BV") },
        aid = id.filter(Char::isDigit).toLongOrNull(),
        ownerMid = ownerMid,
        likeCount = likeCount,
        followed = followed,
        tname = tname,
    )

    @Test
    fun defaultFilterKeepsEverything() {
        val snapshot = DiscoveryRuntimeSnapshot()
        assertTrue(keepContent(item(), FilterContext.Recommend, snapshot))
        assertTrue(keepContent(item(title = "任意", durationSec = 1, playCount = 0, likeCount = 0), FilterContext.Hot, snapshot))
        assertTrue(keepPgc(PgcItem(1L, title = "任意番剧"), snapshot))
    }

    @Test
    fun contentCriteriaFilterDurationPlayAndLikeRatio() {
        val filter = DiscoveryFilter(
            minDurationSec = 120,
            minPlayCount = 5_000,
            minLikeRatioPercent = 5,
        )
        val snapshot = DiscoveryRuntimeSnapshot(filter = filter)
        assertFalse(keepContent(item(durationSec = 60), FilterContext.Recommend, snapshot))
        assertTrue(keepContent(item(durationSec = 60), FilterContext.Hot, snapshot))
        assertFalse(keepContent(item(playCount = 4_999), FilterContext.Hot, snapshot))
        assertFalse(keepContent(item(playCount = 10_000, likeCount = 499), FilterContext.Hot, snapshot))
        assertTrue(keepContent(item(playCount = 10_000, likeCount = 500), FilterContext.Hot, snapshot))
        // Unknown like count cannot be rejected by ratio alone.
        assertTrue(keepContent(item(playCount = 10_000, likeCount = null), FilterContext.Hot, snapshot))
    }

    @Test
    fun banWordsAndRegexAreCaseInsensitiveAndInvalidRegexIsIgnored() {
        val wordSnapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(banWords = listOf("标题党")))
        assertFalse(keepContent(item(title = "这是一个标题党视频"), FilterContext.Category, wordSnapshot))
        assertFalse(keepContent(item(ownerName = "标题党工作室"), FilterContext.Category, wordSnapshot))
        assertFalse(keepContent(item(title = "普通", tname = "标题党分区"), FilterContext.Category, wordSnapshot))

        val regexSnapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(banRegex = "(震惊|切片).*"))
        assertFalse(keepContent(item(title = "[震惊] 居然是这样"), FilterContext.Hot, regexSnapshot))
        assertTrue(keepContent(item(title = "普通知识分享"), FilterContext.Hot, regexSnapshot))

        val invalid = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(banRegex = "(["))
        assertFalse(invalid.filter.regexValid)
        assertTrue(keepContent(item(title = "任意标题"), FilterContext.Hot, invalid))
    }

    @Test
    fun followedExemptionAppliesOnlyToRecommendContext() {
        val snapshot = DiscoveryRuntimeSnapshot(
            filter = DiscoveryFilter(minDurationSec = 600, minPlayCount = 1_000_000, banWords = listOf("屏蔽")),
        )
        val followed = item(title = "关注的人发的屏蔽视频", durationSec = 30, playCount = 10, followed = true)
        assertTrue(keepContent(followed, FilterContext.Recommend, snapshot))
        assertFalse(keepContent(followed, FilterContext.Hot, snapshot))

        val noExempt = DiscoveryRuntimeSnapshot(
            filter = DiscoveryFilter(minDurationSec = 600, exemptFollowed = false),
        )
        assertFalse(keepContent(followed, FilterContext.Recommend, noExempt))
    }

    @Test
    fun relatedRecommendationUsesIndependentSwitch() {
        val filter = DiscoveryFilter(minDurationSec = 600, banWords = listOf("广告"))
        val short = item(title = "广告短片", durationSec = 20)
        val normal = item(id = "BV1long", title = "正常长片", durationSec = 900)
        val off = DiscoveryRuntimeSnapshot(filter = filter.copy(applyToRelated = false))
        assertTrue(keepContent(short, FilterContext.Related, off))
        val on = DiscoveryRuntimeSnapshot(filter = filter.copy(applyToRelated = true))
        assertFalse(keepContent(short, FilterContext.Related, on))
        assertEquals(listOf("BV1test", "BV1long"), filterRelated(listOf(short, normal), off).map { it.id })
        assertEquals(listOf("BV1long"), filterRelated(listOf(short, normal), on).map { it.id })
    }

    @Test
    fun negativeFeedbackAlwaysHidesMatchingItems() {
        val feedback = NegativeFeedbackState(
            hiddenBvids = setOf("BV1hidden"),
            hiddenAids = setOf(22L),
            hiddenCvids = setOf(33L),
            hiddenRoomIds = setOf(44L),
            hiddenSeasonIds = setOf(55L),
            blockedOwnerMids = setOf(33L),
            blockedOwnerNames = setOf("坏 UP"),
        )
        val snapshot = DiscoveryRuntimeSnapshot(
            filter = DiscoveryFilter(applyToRelated = false, enabled = false),
            feedback = feedback,
        )
        assertFalse(keepContent(item(id = "BV1hidden"), FilterContext.Related, snapshot))
        assertFalse(keepContent(item(id = "标题", ownerMid = null).copy(aid = 22L), FilterContext.Recommend, snapshot))
        assertFalse(keepContent(item(ownerMid = 33L), FilterContext.Hot, snapshot))
        assertFalse(keepContent(item(ownerName = "坏 up", ownerMid = null), FilterContext.Category, snapshot))
        assertFalse(keepContent(item().copy(cvid = 33L), FilterContext.Hot, snapshot))
        assertFalse(keepContent(item().copy(roomId = 44L), FilterContext.Hot, snapshot))
        assertFalse(keepContent(item().copy(seasonId = 55L), FilterContext.Hot, snapshot))
        assertTrue(keepContent(item(ownerName = "好 UP", ownerMid = 44L), FilterContext.Category, snapshot))
    }

    @Test
    fun pgcFilterAppliesBanWordsToTitleAndSubtitle() {
        val snapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(banWords = listOf("广告")))
        assertFalse(keepPgc(PgcItem(1L, title = "广告番剧", subtitle = "正常"), snapshot))
        assertFalse(keepPgc(PgcItem(2L, title = "正常番剧", subtitle = "广告合作"), snapshot))
        assertFalse(keepPgc(PgcItem(3L, title = "正常番剧", indexShow = "广告更新"), snapshot))
        assertTrue(keepPgc(PgcItem(4L, title = "正常番剧", subtitle = "热血"), snapshot))

        val hidden = DiscoveryRuntimeSnapshot(
            feedback = NegativeFeedbackState(hiddenSeasonIds = setOf(4L)),
        )
        assertFalse(keepPgc(PgcItem(4L, title = "正常番剧"), hidden))
        assertTrue(keepPgc(PgcItem(5L, title = "正常番剧"), hidden))
    }
}
