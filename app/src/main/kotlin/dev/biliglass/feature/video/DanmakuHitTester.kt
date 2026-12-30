package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import kotlin.math.abs

data class RenderedDanmaku(
    val item: DanmakuItem,
    val key: Long,
    val lane: Int,
    val xPx: Float,
    val yPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val colorArgb: Int? = null,
    val alpha: Float = 1f,
    val fontScale: Float = 1f,
    val isAdvanced: Boolean = false,
) {
    val left: Float get() = xPx
    val top: Float get() = yPx - heightPx
    val right: Float get() = xPx + widthPx
    val bottom: Float get() = yPx

    fun contains(tapX: Float, tapY: Float, paddingPx: Float = 0f): Boolean =
        tapX in (left - paddingPx)..(right + paddingPx) && tapY in (top - paddingPx)..(bottom + paddingPx)
}

object DanmakuHitTester {
    fun render(
        items: List<DanmakuItem>,
        placements: Map<Long, DanmakuLaneAssigner.Placement> = emptyMap(),
        positionMs: Long,
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        layout: DanmakuLayoutSettings,
        measureWidth: (String) -> Float,
        textHeightPx: Float,
        travelMs: Long = 8_000L,
    ): List<RenderedDanmaku> {
        if (items.isEmpty() || viewportWidthPx <= 0f || viewportHeightPx <= 0f) return emptyList()
        val areaTop = viewportHeightPx * layout.topFraction.coerceIn(0f, 0.7f)
        val areaBottom = viewportHeightPx * layout.bottomFraction.coerceIn(0.1f, 1f)
        val areaHeight = (areaBottom - areaTop).coerceAtLeast(textHeightPx)
        val laneCount = ((areaHeight / (textHeightPx * 1.35f)).toInt()).coerceIn(1, 30)
        val resolved = if (placements.isEmpty()) {
            DanmakuLaneAssigner.assignDetailed(
                items = items.filter { it.mode == 1 || it.mode == 6 },
                viewportWidthPx = viewportWidthPx,
                laneCount = laneCount,
                travelMs = travelMs,
                measureWidth = measureWidth,
                speedMultiplier = layout.speed,
            ).associateBy { it.key }
        } else {
            placements
        }
        val output = ArrayList<RenderedDanmaku>(items.size)
        for (item in items) {
            val width = measureWidth(item.content).coerceAtLeast(1f)
            if ((item.mode == 1 || item.mode == 6) && layout.scrollEnabled) {
                val placement = resolved[DanmakuLaneAssigner.keyOf(item)] ?: continue
                val elapsed = positionMs - item.progressMs
                val travel = (travelMs.toFloat() / layout.speed.coerceIn(0.25f, 2.5f)).toLong().coerceAtLeast(1L)
                if (elapsed < 0L || elapsed > travel) continue
                val fraction = elapsed.toFloat() / travel
                val x = if (item.mode == 1) {
                    viewportWidthPx - fraction * (viewportWidthPx + width)
                } else {
                    -width + fraction * (viewportWidthPx + width)
                }
                val y = areaTop + (placement.lane + 1) * areaHeight / (laneCount + 1)
                output.add(RenderedDanmaku(item, placement.key, placement.lane, x, y, width, textHeightPx))
            } else if (item.mode == 7) {
                val specs = DanmakuAdvancedParser.parse(
                    content = item.content,
                    defaultColor = item.color,
                    defaultFontSize = layout.fontSizeSp,
                )
                specs.forEachIndexed { index, spec ->
                    val elapsed = positionMs - item.progressMs
                    if (elapsed < 0L || elapsed > spec.durationMs) return@forEachIndexed
                    val specWidth = measureWidth(spec.text).coerceAtLeast(1f)
                    val x = (spec.xFraction * viewportWidthPx - specWidth / 2f)
                        .coerceIn(-specWidth, viewportWidthPx)
                    val y = (spec.yFraction * viewportHeightPx).coerceIn(textHeightPx, viewportHeightPx)
                    output.add(
                        RenderedDanmaku(
                            item = item.copy(content = spec.text, color = spec.colorArgb ?: item.color),
                            key = DanmakuLaneAssigner.keyOf(item) xor (index.toLong() shl 40),
                            lane = -2 - index,
                            xPx = x,
                            yPx = y,
                            widthPx = specWidth,
                            heightPx = textHeightPx * spec.fontSize / layout.fontSizeSp.coerceAtLeast(1f),
                            colorArgb = spec.colorArgb,
                            alpha = spec.alpha,
                            fontScale = spec.fontSize / layout.fontSizeSp.coerceAtLeast(1f),
                            isAdvanced = true,
                        ),
                    )
                }
            } else if (item.mode == 4 && layout.bottomEnabled) {
                val elapsed = positionMs - item.progressMs
                if (elapsed !in 0L..4_000L) continue
                val x = (viewportWidthPx - width) / 2f
                val y = areaBottom - textHeightPx * 0.4f
                output.add(RenderedDanmaku(item, DanmakuLaneAssigner.keyOf(item), laneCount, x, y, width, textHeightPx))
            } else if (item.mode == 5 && layout.topEnabled) {
                val elapsed = positionMs - item.progressMs
                if (elapsed !in 0L..4_000L) continue
                val x = (viewportWidthPx - width) / 2f
                val y = areaTop + textHeightPx
                output.add(RenderedDanmaku(item, DanmakuLaneAssigner.keyOf(item), -1, x, y, width, textHeightPx))
            }
        }
        return output
    }

    /** Returns the topmost/last-drawn item whose text bounds contain the tap. */
    fun hit(
        rendered: List<RenderedDanmaku>,
        tapX: Float,
        tapY: Float,
        paddingPx: Float = 6f,
    ): RenderedDanmaku? = rendered.asReversed().firstOrNull { it.contains(tapX, tapY, paddingPx) }

    fun nearest(
        rendered: List<RenderedDanmaku>,
        tapX: Float,
        tapY: Float,
        maxDistancePx: Float = 24f,
    ): RenderedDanmaku? = rendered
        .map { item -> item to abs((item.left + item.right) / 2f - tapX) + abs((item.top + item.bottom) / 2f - tapY) }
        .filter { it.second <= maxDistancePx }
        .minByOrNull { it.second }
        ?.first
}
