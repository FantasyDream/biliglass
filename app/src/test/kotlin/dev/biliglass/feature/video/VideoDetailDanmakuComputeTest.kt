package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuFilterSettings
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoDetailDanmakuComputeTest {
    private fun item(
        id: Long,
        progressMs: Long,
        content: String,
        isSelf: Boolean = false,
    ) = DanmakuItem(
        id = id,
        progressMs = progressMs,
        mode = 1,
        color = 0xFFFFFF,
        content = content,
        ctime = 0L,
        weight = 0,
        pool = 0,
        userHash = "user-$id",
        userLevel = 3,
        isSelf = isSelf,
    )

    @Test
    fun denseSegmentComputePreservesMergedAndDroppedMetrics() {
        val settings = DanmakuSettings(
            filters = DanmakuFilterSettings(keywords = listOf("广告")),
        )
        val computed = computeDanmakuDisplay(
            raw = listOf(
                item(1L, 1_000L, "重复内容"),
                item(2L, 1_200L, "重复内容"),
                item(3L, 1_300L, "广告内容"),
                item(4L, 1_400L, "广告自评", isSelf = true),
            ),
            settings = settings,
            isFullscreen = false,
            selfHash = null,
            ownerHash = null,
        )

        assertEquals(4, computed.metrics.enqueued)
        assertEquals(1, computed.metrics.merged)
        assertEquals(1, computed.metrics.dropped)
        assertEquals(2, computed.metrics.displayed)
        assertEquals(listOf(1L, 4L), computed.displayed.map { it.id })
        assertEquals(listOf(2, 1), computed.displayed.map { it.duplicateCount })
    }
}
