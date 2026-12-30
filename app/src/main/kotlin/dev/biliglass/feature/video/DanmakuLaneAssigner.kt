package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuItem

/** Stable lane assignment computed from appearance time, text width and travel duration. */
object DanmakuLaneAssigner {
    data class Placement(
        val key: Long,
        val lane: Int,
        val widthPx: Float,
        val travelMs: Long,
    )

    fun keyOf(item: DanmakuItem): Long =
        if (item.id != 0L) item.id else (item.progressMs shl 8) xor item.content.hashCode().toLong()

    fun assign(
        items: List<DanmakuItem>,
        viewportWidthPx: Float,
        laneCount: Int,
        travelMs: Long,
        measureWidth: (String) -> Float,
    ): Map<Long, Int> {
        if (items.isEmpty() || laneCount <= 0 || viewportWidthPx <= 0f || travelMs <= 0L) return emptyMap()
        data class Last(val progressMs: Long, val width: Float)
        val last = arrayOfNulls<Last>(laneCount)
        val result = LinkedHashMap<Long, Int>()
        val sorted = items
            .asSequence()
            .filter { it.content.isNotBlank() }
            .sortedWith(compareBy<DanmakuItem> { it.progressMs }.thenBy { keyOf(it) })
        for (item in sorted) {
            val key = keyOf(item)
            if (result.containsKey(key)) continue
            val width = measureWidth(item.content).coerceAtLeast(1f)
            var chosen = -1
            for (lane in 0 until laneCount) {
                val previous = last[lane]
                if (previous == null) {
                    chosen = lane
                    break
                }
                val gap = item.progressMs - previous.progressMs
                val prevEntryClear = travelMs * previous.width / (viewportWidthPx + previous.width)
                val newCatchUp = travelMs * width / (viewportWidthPx + width)
                if (gap >= maxOf(prevEntryClear, newCatchUp)) {
                    chosen = lane
                    break
                }
            }
            if (chosen >= 0) {
                result[key] = chosen
                last[chosen] = Last(item.progressMs, width)
            }
        }
        return result
    }

    /** Detailed deterministic placements used by the renderer and hit tester. */
    fun assignDetailed(
        items: List<DanmakuItem>,
        viewportWidthPx: Float,
        laneCount: Int,
        travelMs: Long,
        measureWidth: (String) -> Float,
        speedMultiplier: Float = 1f,
    ): List<Placement> {
        if (items.isEmpty() || laneCount <= 0 || viewportWidthPx <= 0f || travelMs <= 0L) return emptyList()
        val effectiveTravelMs = (travelMs.toFloat() / speedMultiplier.coerceIn(0.25f, 2.5f)).toLong().coerceAtLeast(1L)
        data class Last(val progressMs: Long, val width: Float)
        val last = arrayOfNulls<Last>(laneCount)
        val result = ArrayList<Placement>()
        val seen = mutableSetOf<Long>()
        val sorted = items.asSequence()
            .filter { it.content.isNotBlank() && (it.mode == 1 || it.mode == 6) }
            .sortedWith(compareBy<DanmakuItem> { it.progressMs }.thenBy { keyOf(it) })
        for (item in sorted) {
            val key = keyOf(item)
            if (!seen.add(key)) continue
            val width = measureWidth(item.content).coerceAtLeast(1f)
            var chosen = -1
            for (lane in 0 until laneCount) {
                val previous = last[lane]
                if (previous == null) {
                    chosen = lane
                    break
                }
                val gap = item.progressMs - previous.progressMs
                val previousClear = effectiveTravelMs * previous.width / (viewportWidthPx + previous.width)
                val newCaught = effectiveTravelMs * width / (viewportWidthPx + width)
                if (gap >= maxOf(previousClear, newCaught)) {
                    chosen = lane
                    break
                }
            }
            if (chosen >= 0) {
                last[chosen] = Last(item.progressMs, width)
                result.add(Placement(key = key, lane = chosen, widthPx = width, travelMs = effectiveTravelMs))
            }
        }
        return result
    }
}
