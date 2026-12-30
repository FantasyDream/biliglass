package dev.biliglass.feature.feed

import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedKind
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedLayoutTest {
    private fun item(index: Int) = FeedItem(
        id = "id$index",
        occurrenceId = "occ:$index",
        title = "t$index",
        ownerName = "u",
        coverRes = 0,
        durationSec = 0,
        playCount = 0,
        danmakuCount = 0,
    )

    @Test
    fun columnsRespectWidthGuttersAndMinimumCardWidth() {
        assertEquals(1, gridColumnsFor(320f, 16f))
        assertEquals(2, gridColumnsFor(360f, 16f))
        assertEquals(2, gridColumnsFor(412f, 16f))
        assertEquals(3, gridColumnsFor(599f, 16f))
        assertEquals(3, gridColumnsFor(600f, 24f))
        assertEquals(4, gridColumnsFor(839f, 24f))
        assertEquals(4, gridColumnsFor(840f, 24f))
        assertEquals(5, gridColumnsFor(1000f, 24f))
        assertEquals(7, gridColumnsFor(1300f, 24f))
        assertEquals(1, gridColumnsFor(10f, 16f))
    }

    @Test
    fun recommendationCardWidthsMatchTheReviewedGeometry() {
        assertEquals(158f, gridCardWidthDp(360f, 16f, 2), 0.01f)
        assertEquals(184f, gridCardWidthDp(412f, 16f, 2), 0.01f)
        assertEquals(288f, gridCardWidthDp(320f, 16f, 1), 0.01f)
        assertEquals(1, gridColumnsFor(320f, 16f, largeText = true))
        // Rail/detail pane width is subtracted before the grid formula runs.
        assertEquals(2, gridColumnsFor(599f - 92f, 16f))
        assertEquals(4, gridColumnsFor(839f - 92f, 16f))
    }

    @Test
    fun gutterSwitchesAt600() {
        assertEquals(16f, gutterFor(599f), 0f)
        assertEquals(24f, gutterFor(600f), 0f)
    }

    @Test
    fun anchorRestoresExactIdOrNearestFallback() {
        val items = (0..4).map(::item)
        assertEquals(AnchorRestore(2, 37), resolveAnchor(items, 3, "occ:2", 37))
        assertEquals(AnchorRestore(3, 0), resolveAnchor(items, 3, "occ:missing", 37))
        assertEquals(AnchorRestore(4, 0), resolveAnchor(items, 99, null, 10))
        assertEquals(AnchorRestore(0, 0), resolveAnchor(emptyList(), 3, "occ:2", 10))
        assertEquals(AnchorRestore(0, 0), resolveAnchor(items, -5, null, 10))
    }

    @Test
    fun durationAndCountFormatting() {
        assertEquals("00:00", formatDuration(0))
        assertEquals("01:05", formatDuration(65))
        assertEquals("1:01:05", formatDuration(3665))
        assertEquals("999", formatCount(999))
        assertEquals("1.2万", formatCount(12_345))
        assertEquals("1.5亿", formatCount(150_000_000))
    }

    @Test
    fun metadataLabelsMatchUserLiveAndVideoSemantics() {
        val base = item(1).copy(playCount = 12_000, danmakuCount = 34)
        assertEquals("1.2万播放 · 34弹幕", metadataLine(base))
        assertEquals(
            "1.2万粉丝 · 34投稿",
            metadataLine(base.copy(isUserResult = true)),
        )
        assertEquals(
            "1.2万在线 · 34弹幕",
            metadataLine(base.copy(kind = FeedKind.Live)),
        )
        assertEquals(
            "1.2万阅读 · 34评论",
            metadataLine(base.copy(cvid = 123L)),
        )
    }
}
