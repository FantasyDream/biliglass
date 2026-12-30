package dev.biliglass.feature.video

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import dev.biliglass.data.danmaku.DanmakuMetrics
import kotlinx.coroutines.delay

@Composable
fun DanmakuCanvas(
    items: List<DanmakuItem>,
    isPlaying: Boolean,
    mediaPositionMs: Long,
    positionProvider: () -> Long,
    layout: DanmakuLayoutSettings,
    onMetrics: (DanmakuMetrics) -> Unit = {},
    onDanmakuClick: ((RenderedDanmaku) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    var positionMs by remember { mutableLongStateOf(positionProvider()) }
    val currentPosition = rememberUpdatedState(positionMs)
    val currentOnClick = rememberUpdatedState(onDanmakuClick)
    val currentOnMetrics = rememberUpdatedState(onMetrics)
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            while (true) {
                positionMs = positionProvider().coerceAtLeast(0L)
                delay(16L)
            }
        }
    }
    LaunchedEffect(mediaPositionMs, isPlaying) {
        if (!isPlaying) positionMs = mediaPositionMs.coerceAtLeast(0L)
    }
    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val textSizePx = with(density) { layout.fontSizeSp.sp.toPx() }
        val textHeightPx = textSizePx * 1.2f
        val paint = remember(textSizePx, layout.fontWeight, layout.opacity) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (layout.fontWeight >= 600) Typeface.BOLD else Typeface.NORMAL,
                )
                alpha = (layout.opacity.coerceIn(0f, 1f) * 255).toInt()
            }
        }
        val strokePaint = remember(textSizePx, layout.fontWeight, layout.opacity, layout.strokeWidth) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                typeface = Typeface.create(
                    Typeface.DEFAULT,
                    if (layout.fontWeight >= 600) Typeface.BOLD else Typeface.NORMAL,
                )
                style = Paint.Style.STROKE
                strokeWidth = layout.strokeWidth.coerceIn(0f, 8f)
                color = 0xCC000000.toInt()
                alpha = ((layout.opacity.coerceIn(0f, 1f) * 0.85f) * 255).toInt()
            }
        }
        val visibleItems = remember(items, layout.maxOnScreen) { items.take(layout.maxOnScreen) }
        val measureWidth: (String) -> Float = remember(paint) { { content -> paint.measureText(content) } }
        val placements = remember(
            visibleItems,
            widthPx,
            heightPx,
            textHeightPx,
            layout.speed,
            layout.topFraction,
            layout.bottomFraction,
            layout.maxOnScreen,
            measureWidth,
        ) {
            DanmakuLaneAssigner.assignDetailed(
                items = visibleItems.filter { it.mode == 1 || it.mode == 6 },
                viewportWidthPx = widthPx,
                laneCount = ((heightPx * (layout.bottomFraction - layout.topFraction) / (textHeightPx * 1.35f)).toInt())
                    .coerceIn(1, 30),
                travelMs = 8_000L,
                measureWidth = measureWidth,
                speedMultiplier = layout.speed,
            ).associateBy { it.key }
        }
        val rendered = remember(visibleItems, placements, positionMs, widthPx, heightPx, layout, textHeightPx, measureWidth) {
            DanmakuHitTester.render(
                items = visibleItems,
                placements = placements,
                positionMs = currentPosition.value,
                viewportWidthPx = widthPx,
                viewportHeightPx = heightPx,
                layout = layout,
                measureWidth = measureWidth,
                textHeightPx = textHeightPx,
                travelMs = 8_000L,
            )
        }
        LaunchedEffect(rendered.size, visibleItems.size, items.size, layout.density) {
            currentOnMetrics.value(
                DanmakuMetrics(
                    enqueued = items.size,
                    displayed = rendered.size,
                    merged = items.count { it.duplicateCount > 1 },
                    dropped = (items.size - rendered.size).coerceAtLeast(0),
                ),
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (onDanmakuClick != null) {
                        Modifier.pointerInput(rendered) {
                            detectTapGestures { offset ->
                                // Exact bounds only: a nearby tap must not pause playback or select
                                // a neighbouring danmaku when the player shell handles gestures.
                                DanmakuHitTester.hit(rendered, offset.x, offset.y)?.let { hit ->
                                    currentOnClick.value?.invoke(hit)
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            var drawn = 0
            for (entry in rendered) {
                if (drawn >= layout.maxOnScreen) break
                val color = entry.colorArgb?.let { 0xFF000000.toInt() or (it and 0xFFFFFF) }
                    ?: if (layout.colorDanmaku) 0xFF000000.toInt() or (entry.item.color and 0xFFFFFF) else Color.White.toArgb()
                val entryAlpha = (layout.opacity.coerceIn(0f, 1f) * entry.alpha.coerceIn(0f, 1f) * 255).toInt()
                paint.textSize = textSizePx * entry.fontScale.coerceIn(0.5f, 3f)
                strokePaint.textSize = paint.textSize
                paint.color = color
                paint.alpha = entryAlpha
                strokePaint.alpha = (entryAlpha * 0.85f).toInt()
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    if (layout.strokeWidth > 0f) native.drawText(entry.item.content, entry.xPx, entry.yPx, strokePaint)
                    native.drawText(entry.item.content, entry.xPx, entry.yPx, paint)
                    if (entry.item.duplicateCount > 1) {
                        native.drawText("×${entry.item.duplicateCount}", entry.xPx + entry.widthPx + 2f, entry.yPx, paint)
                    }
                }
                drawn++
            }
        }
    }
}
