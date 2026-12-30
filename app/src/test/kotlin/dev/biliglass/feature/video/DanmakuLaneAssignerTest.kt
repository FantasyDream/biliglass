package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DanmakuLaneAssignerTest {
    private fun item(id: Long, progressMs: Long, content: String) = DanmakuItem(
        id = id,
        progressMs = progressMs,
        mode = 1,
        color = 0xFFFFFF,
        content = content,
        ctime = 0,
        weight = 0,
        pool = 0,
    )

    private fun assign(items: List<DanmakuItem>, lanes: Int = 6): Map<Long, Int> =
        DanmakuLaneAssigner.assign(
            items = items,
            viewportWidthPx = 1080f,
            laneCount = lanes,
            travelMs = 8_000L,
            measureWidth = { content -> content.length * 24f },
        )

    @Test
    fun simultaneousItemsGetDistinctLanesAndExcessIsDropped() {
        val items = (0 until 10).map { item(100L + it, 0L, "弹幕$it") }
        val placements = assign(items, lanes = 6)
        assertEquals(6, placements.values.toSet().size)
        assertEquals(6, placements.size)
        assertNull(placements[106L])
    }

    @Test
    fun laneIsReusedOnlyAfterPreviousItemHasCleared() {
        val early = item(1, 0, "第一条弹幕")
        val tooEarly = item(2, 500, "紧跟弹幕")
        val safe = item(3, 9_000, "下一条")
        val laneMap = assign(listOf(early, tooEarly, safe), lanes = 1)
        assertNotNull(laneMap[1L])
        assertNull(laneMap[2L])
        assertEquals(laneMap[1L], laneMap[3L])
    }

    @Test
    fun widerFollowingItemRequiresMoreClearance() {
        val first = item(1, 0, "短")
        val wideSoon = item(2, 1_000, "很宽很宽很宽很宽很宽")
        val wideLater = item(3, 5_000, "很宽很宽很宽很宽很宽")
        val laneMap = assign(listOf(first, wideSoon, wideLater), lanes = 1)
        assertNotNull(laneMap[1L])
        assertNull(laneMap[2L])
        assertEquals(laneMap[1L], laneMap[3L])
    }
}
