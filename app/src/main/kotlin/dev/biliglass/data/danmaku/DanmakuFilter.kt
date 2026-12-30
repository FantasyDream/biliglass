package dev.biliglass.data.danmaku

import kotlin.math.ceil
import java.util.zip.CRC32

data class DanmakuMetrics(
    val enqueued: Int = 0,
    val displayed: Int = 0,
    val merged: Int = 0,
    val dropped: Int = 0,
)

data class DanmakuFilterOutcome(
    val kept: List<DanmakuItem>,
    val dropped: Int,
    val invalidRegex: List<String>,
)

/** Computes the stable mid hash used by Bilibili danmaku payloads for identity matching. */
object DanmakuUserHash {
    fun fromMid(mid: Long): String {
        if (mid <= 0L) return ""
        val crc = CRC32()
        crc.update(mid.toString().toByteArray(Charsets.US_ASCII))
        return crc.value.toString(16)
    }
}

/** Keyword/regex/user/level/type filter plus duplicate merging for ordinary scrolling items. */
object DanmakuFilter {
    private val protectedModes = setOf(4, 5, 7, 8, 9)

    fun apply(
        items: List<DanmakuItem>,
        settings: DanmakuSettings,
        selfUserHash: String? = null,
        ownerUserHash: String? = null,
    ): DanmakuFilterOutcome {
        val filters = settings.filters
        val keywords = filters.keywords.map { it.lowercase() }
        val invalidRegex = mutableListOf<String>()
        val regexes = filters.regexRules.mapNotNull { raw ->
            runCatching { Regex(raw, RegexOption.IGNORE_CASE) }.getOrElse {
                invalidRegex.add(raw)
                null
            }
        }
        val blockedUsers = filters.blockedUserHashes.toSet()
        val blockedModes = filters.blockedModes.toSet()
        val blockedColors = filters.blockedColors.toSet()
        val minUserLevel = filters.minUserLevel
        val kept = ArrayList<DanmakuItem>(items.size)
        var dropped = 0
        for (item in items) {
            if (item.content.isBlank()) {
                dropped++
                continue
            }
            val self = item.isSelf || (selfUserHash != null && selfUserHash.isNotEmpty() && item.userHash == selfUserHash)
            val owner = item.isUp || (ownerUserHash != null && ownerUserHash.isNotEmpty() && item.userHash == ownerUserHash)
            val special = item.pool != 0 || item.mode in protectedModes
            if (self) {
                kept.add(item)
                continue
            }
            if (item.mode in blockedModes) {
                dropped++
                continue
            }
            if (special) {
                kept.add(item)
                continue
            }
            val lower = item.content.lowercase()
            val blocked = ((item.color and 0xFFFFFF) in blockedColors) ||
                (filters.blockUp && owner) ||
                (item.userHash.isNotEmpty() && item.userHash in blockedUsers) ||
                (minUserLevel != null && item.userLevel != null && item.userLevel < minUserLevel) ||
                keywords.any { lower.contains(it) } ||
                regexes.any { it.containsMatchIn(item.content) }
            if (blocked) dropped++ else kept.add(item)
        }
        return DanmakuFilterOutcome(kept, dropped, invalidRegex)
    }

    /** Merge only ordinary scrolling duplicates; top/bottom/self/paid messages stay distinct. */
    fun mergeDuplicates(
        items: List<DanmakuItem>,
        windowMs: Long = 400L,
    ): Pair<List<DanmakuItem>, Int> {
        if (items.isEmpty()) return emptyList<DanmakuItem>() to 0
        val result = ArrayList<DanmakuItem>(items.size)
        val latestByContent = HashMap<String, Int>()
        var merged = 0
        for (item in items.sortedWith(compareBy<DanmakuItem> { it.progressMs }.thenBy { it.id })) {
            val mergeable = item.mode == 1 &&
                item.mode !in protectedModes &&
                item.pool == 0 &&
                !item.isSelf &&
                !item.isUp
            val previousIndex = if (mergeable) {
                latestByContent[item.content]
                    ?.takeIf { index ->
                        index in result.indices &&
                            item.progressMs - result[index].progressMs <= windowMs
                    }
                    ?: -1
            } else -1
            if (previousIndex >= 0) {
                val previous = result[previousIndex]
                result[previousIndex] = previous.copy(
                    duplicateCount = (previous.duplicateCount + item.duplicateCount).coerceAtMost(99),
                )
                merged += item.duplicateCount
            } else {
                if (mergeable) latestByContent[item.content] = result.size
                result.add(item)
            }
        }
        return result to merged
    }

    /** Uniform density scaling keeps deterministic 100ms buckets and never reshuffles lanes. */
    fun applyDensity(items: List<DanmakuItem>, density: Float): List<DanmakuItem> {
        val safe = density.coerceIn(0.1f, 2f)
        if (safe >= 0.999f) return items
        val buckets = LinkedHashMap<Long, MutableList<DanmakuItem>>()
        for (item in items) {
            val bucket = item.progressMs.coerceAtLeast(0L) / 100L
            buckets.getOrPut(bucket) { mutableListOf() }.add(item)
        }
        val kept = ArrayList<DanmakuItem>()
        for (bucketItems in buckets.values) {
            val count = ceil(bucketItems.size * safe).toInt().coerceAtLeast(1)
            kept.addAll(bucketItems.take(count))
        }
        return kept
    }

    fun metrics(
        enqueued: Int,
        visibleBeforeDensity: Int,
        merged: Int,
        dropped: Int,
        displayed: Int,
    ): DanmakuMetrics = DanmakuMetrics(
        enqueued = enqueued.coerceAtLeast(0),
        displayed = displayed.coerceAtLeast(0),
        merged = merged.coerceAtLeast(0),
        dropped = dropped.coerceAtLeast(0),
    )
}
