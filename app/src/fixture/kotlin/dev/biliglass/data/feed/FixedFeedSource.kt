package dev.biliglass.data.feed

import dev.biliglass.R
import dev.biliglass.data.common.PageSlice
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Deterministic 500 card benchmark feed, debug/benchmark only. Cursor, page size, delays and
 * failure injection are stable for repeatable S1/S2 runs.
 */
class FixedFeedSource(
    val seed: Int = 20261224,
    private val total: Int = 500,
    private val delayMillis: Long = 0L,
    private val failOnCall: Set<Int> = emptySet(),
    private val duplicateEveryPage: Boolean = false,
) : FeedSource {
    private var calls = 0

    override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
        val call = ++calls
        if (delayMillis > 0) delay(delayMillis)
        if (call in failOnCall) throw IllegalArgumentException("fixed failure at call $call")
        val offset = parseCursor(cursor)
        val pageSize = limit.coerceIn(1, 50)
        val end = (offset + pageSize).coerceAtMost(total)
        val items = (offset until end).map { index -> createItem(index) }.toMutableList()
        if (duplicateEveryPage && items.isNotEmpty() && offset > 0) {
            items.add(0, items.first().copy(occurrenceId = items.first().occurrenceId + "-dup"))
            items.add(items.last())
        }
        val next = if (end < total) encodeCursor(end) else null
        return PageSlice(items = items, nextCursor = next, hasMore = next != null)
    }

    private fun parseCursor(cursor: String?): Int {
        if (cursor == null) return 0
        val parts = cursor.split(":")
        require(parts.size == 3 && parts[0] == "fixed" && parts[1].toIntOrNull() == seed) { "bad cursor" }
        return parts[2].toIntOrNull()?.coerceIn(0, total) ?: throw IllegalArgumentException("bad cursor")
    }

    private fun encodeCursor(offset: Int): String = "fixed:$seed:$offset"

    private fun createItem(index: Int): FeedItem {
        val random = Random(seed + index * 7919)
        val kind = when {
            index % 29 == 0 -> FeedKind.Bangumi
            index % 23 == 0 -> FeedKind.Live
            else -> FeedKind.Video
        }
        val page = if (index % 19 == 0) (index % 4) + 2 else null
        val baseId = "BV1${(10000000 + index / 2).toString(36)}"
        val titleBase = when (index % 7) {
            0 -> "【超长标题测试】这是一个用于验证两行截断、换行与性能表现的非常长的视频标题，包含多个分段和大量描述文字，用来压测卡片布局与测量"
            1 -> "Mixed 中文 English 日本語 한국어 标题 #${index + 1} — 多语言混排测试"
            2 -> "【4K 60帧】快速滚动下的封面解码与布局稳定性验证 ${index + 1}"
            else -> "示例视频 ${index + 1} · ${listOf("测评", "教程", "记录", "音乐", "科技", "生活")[index % 6]}"
        }
        val title = if (page != null) "$titleBase（P$page）" else titleBase
        val coverRes = when {
            index % 17 == 0 -> 0
            else -> COVERS[index % COVERS.size]
        }
        val duration = when (kind) {
            FeedKind.Live -> 0
            FeedKind.Bangumi -> 24 * 60 + random.nextInt(60)
            FeedKind.Video -> 30 + random.nextInt(1800)
        }
        val progress = if (index % 5 == 0 && kind == FeedKind.Video) 100 + random.nextInt(850) else null
        return FeedItem(
            id = baseId,
            occurrenceId = "$baseId:${page ?: 1}:$index",
            title = title,
            ownerName = if (index % 13 == 0) "UP主 ${index % 40 + 1}" else "创作者 ${index % 40 + 1}",
            coverRes = coverRes,
            durationSec = duration,
            playCount = 800L + random.nextInt(2_000_000),
            danmakuCount = random.nextInt(8000),
            progressPermille = progress,
            kind = kind,
            hasAvatar = index % 13 != 0,
            badCover = index % 17 == 0,
            bvid = if (kind == FeedKind.Video) baseId else null,
            aid = if (kind == FeedKind.Video) 100000L + index else null,
            pageLabel = page?.let { "P$it" },
            language = if (index % 11 == 0) "mixed" else "zh",
        )
    }

    companion object {
        private val COVERS = intArrayOf(
            R.drawable.feed_cover_1,
            R.drawable.feed_cover_2,
            R.drawable.feed_cover_3,
            R.drawable.feed_cover_4,
            R.drawable.feed_cover_5,
            R.drawable.feed_cover_6,
            R.drawable.feed_cover_7,
            R.drawable.feed_cover_8,
        )
    }
}
