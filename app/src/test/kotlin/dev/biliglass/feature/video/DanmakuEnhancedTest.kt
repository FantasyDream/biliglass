package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuFilter
import dev.biliglass.data.danmaku.DanmakuFilterSettings
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import dev.biliglass.data.danmaku.DanmakuProtoCodec
import dev.biliglass.data.danmaku.DanmakuRuleValidator
import dev.biliglass.data.danmaku.DanmakuSegmentStateMachine
import dev.biliglass.data.danmaku.DanmakuSettings
import dev.biliglass.data.danmaku.DanmakuUserHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuEnhancedTest {
    private fun item(
        id: Long,
        progressMs: Long,
        content: String,
        mode: Int = 1,
        pool: Int = 0,
        userHash: String = "user-$id",
        isSelf: Boolean = false,
        isUp: Boolean = false,
        userLevel: Int? = 3,
    ) = DanmakuItem(
        id = id,
        progressMs = progressMs,
        mode = mode,
        color = 0xFFFFFF,
        content = content,
        ctime = 0,
        weight = 0,
        pool = pool,
        userHash = userHash,
        userLevel = userLevel,
        isSelf = isSelf,
        isUp = isUp,
    )

    @Test
    fun filtersKeywordsRegexUsersAndLevelsButKeepsSelfAndSpecialItems() {
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(
                keywords = listOf("剧透"),
                regexRules = listOf("^广告\\d+$", "([invalid"),
                blockedUserHashes = listOf("blocked"),
                minUserLevel = 2,
            ),
        )
        val items = listOf(
            item(1, 0, "这是一条剧透"),
            item(2, 10, "广告123"),
            item(3, 20, "正常弹幕", userHash = "blocked"),
            item(4, 30, "等级低", userLevel = 1),
            item(5, 40, "我自己说剧透", userHash = "blocked", isSelf = true),
            item(6, 50, "顶部剧透", mode = 5),
            item(7, 60, "正常保留"),
        )
        val outcome = DanmakuFilter.apply(items, settings)
        assertEquals(listOf(5L, 6L, 7L), outcome.kept.map { it.id })
        assertEquals(4, outcome.dropped)
        assertEquals(listOf("([invalid"), outcome.invalidRegex)
    }

    @Test
    fun mergeDuplicatesOnlyAppliesToOrdinaryScrollingMessages() {
        val ordinary = listOf(
            item(1, 0, "2333"),
            item(2, 100, "2333"),
            item(3, 900, "2333"),
            item(4, 100, "2333", mode = 5),
            item(5, 100, "2333", isSelf = true),
        )
        val (merged, count) = DanmakuFilter.mergeDuplicates(ordinary, windowMs = 400)
        assertEquals(4, merged.size)
        assertEquals(2, merged.first { it.id == 1L }.duplicateCount)
        assertEquals(1, merged.first { it.id == 4L }.duplicateCount)
        assertEquals(1, merged.first { it.id == 5L }.duplicateCount)
        assertEquals(1, count)
        assertEquals(1, merged.count { it.mode == 5 })
        assertEquals(1, merged.count { it.isSelf })
    }

    @Test
    fun midHashMatchesCrc32AndProtectsSelfWhileAllowingUpBlock() {
        assertEquals("cbf53a1c", DanmakuUserHash.fromMid(12345L))
        val ownerHash = DanmakuUserHash.fromMid(42L)
        val selfHash = DanmakuUserHash.fromMid(2L)
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(blockUp = true, keywords = listOf("剧透")),
        )
        val outcome = DanmakuFilter.apply(
            items = listOf(
                item(1, 0, "UP 正常发言", userHash = ownerHash),
                item(2, 10, "我自己说剧透", userHash = selfHash),
                item(3, 20, "普通发言", userHash = "other"),
            ),
            settings = settings,
            selfUserHash = selfHash,
            ownerUserHash = ownerHash,
        )
        assertEquals(listOf(2L, 3L), outcome.kept.map { it.id })
        assertEquals(1, outcome.dropped)
    }

    @Test
    fun densityReducesDenseBucketAndReportsMetrics() {
        val dense = (0 until 20).map { item(1L + it, 100L + it, "d$it") }
        val limited = DanmakuFilter.applyDensity(dense, 0.5f)
        assertEquals(10, limited.size)
        val metrics = DanmakuFilter.metrics(enqueued = 20, visibleBeforeDensity = 20, merged = 2, dropped = 3, displayed = 10)
        assertEquals(20, metrics.enqueued)
        assertEquals(10, metrics.displayed)
        assertEquals(2, metrics.merged)
        assertEquals(3, metrics.dropped)
    }

    @Test
    fun laneAssignmentIsStableAndHitTestingMatchesRenderedBounds() {
        val items = listOf(
            item(1, 0, "第一条很长很长的弹幕"),
            item(2, 100, "第二条"),
            item(3, 9_000, "第三条"),
        )
        val placements = DanmakuLaneAssigner.assignDetailed(
            items = items,
            viewportWidthPx = 1_000f,
            laneCount = 2,
            travelMs = 8_000L,
            measureWidth = { it.length * 20f },
        )
        assertEquals(3, placements.size)
        val firstLane = placements.first { it.key == 1L }.lane
        assertEquals(firstLane, placements.first { it.key == 3L }.lane)
        val layout = DanmakuLayoutSettings(topFraction = 0f, bottomFraction = 1f, speed = 1f)
        val rendered = DanmakuHitTester.render(
            items = items,
            positionMs = 500L,
            viewportWidthPx = 1_000f,
            viewportHeightPx = 500f,
            layout = layout,
            measureWidth = { it.length * 20f },
            textHeightPx = 20f,
        )
        val second = rendered.firstOrNull { it.item.id == 2L }
        assertNotNull(second)
        val hit = DanmakuHitTester.hit(rendered, second!!.left + 2f, second.top + 5f)
        assertEquals(2L, hit?.item?.id)
        assertNull(DanmakuHitTester.hit(rendered, 950f, 490f))
    }

    @Test
    fun segmentStateMachinePrefetchesNextSegmentAndInvalidatesGeneration() {
        val machine = DanmakuSegmentStateMachine()
        val requests = machine.onPosition(cid = 9L, positionMs = 350_000L, generation = 1L)
        assertTrue(requests.any { it.segmentIndex == 1 && !it.prefetch })
        assertTrue(requests.any { it.segmentIndex == 2 && it.prefetch })
        assertTrue(machine.markLoaded(9L, 1L, 1, listOf(item(1, 1_000, "a"))))
        assertFalse(machine.markLoaded(9L, 2L, 1, listOf(item(2, 2_000, "b"))))
        val visible = machine.visibleItems(9L, 1L, 1_000L)
        assertEquals(listOf(1L), visible.map { it.id })
        assertEquals(1, machine.cacheSize())
    }

    @Test
    fun segmentStateMachineKeepsPreviousSegmentAtBoundaryAndCarriesVisibleItems() {
        val machine = DanmakuSegmentStateMachine()
        val requests = machine.onPosition(cid = 9L, positionMs = 360_000L, generation = 3L)
        assertTrue(requests.any { it.segmentIndex == 2 && !it.prefetch })
        assertTrue(requests.any { it.segmentIndex == 1 && it.prefetch })
        machine.markLoaded(9L, 3L, 1, listOf(item(1, 355_000, "上一段")))
        machine.markLoaded(9L, 3L, 2, listOf(item(2, 361_000, "当前段")))
        val visible = machine.visibleItems(9L, 3L, 360_000L)
        assertEquals(listOf(1L, 2L), visible.map { it.id })
    }

    @Test
    fun ruleValidatorRejectsInvalidRegexAndLongKeywords() {
        assertNotNull(DanmakuRuleValidator.regexError("([invalid"))
        assertNull(DanmakuRuleValidator.regexError("^广告\\d+$"))
        assertNotNull(DanmakuRuleValidator.keywordError("x".repeat(65)))
        assertNull(DanmakuRuleValidator.keywordError("剧透"))
    }

    @Test
    fun explicitBlockedModesFilterSpecialModesButNeverSelf() {
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(blockedModes = listOf(4, 5, 6, 7)),
        )
        val items = listOf(
            item(1, 0, "滚动"),
            item(2, 10, "底部", mode = 4),
            item(3, 20, "顶部", mode = 5),
            item(4, 30, "逆向", mode = 6),
            item(5, 40, "高级", mode = 7),
            item(6, 50, "我的顶部", mode = 5, isSelf = true),
        )
        val outcome = DanmakuFilter.apply(items, settings)
        assertEquals(listOf(1L, 6L), outcome.kept.map { it.id })
        assertEquals(4, outcome.dropped)
    }

    @Test
    fun protobufSegmentStateMarksOwnerClosedDanmaku() {
        val closed = DanmakuProtoCodec.decodeSegmentReply(byteArrayOf(0x10, 0x01))
        assertEquals(1, closed.state)
        assertTrue(closed.items.isEmpty())
        val open = DanmakuProtoCodec.decodeSegmentReply(byteArrayOf())
        assertEquals(0, open.state)
    }
}
