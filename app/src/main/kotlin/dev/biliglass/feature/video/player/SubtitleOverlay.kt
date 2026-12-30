package dev.biliglass.feature.video.player

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.data.playback.SubtitleCue
import dev.biliglass.data.playback.SubtitleStyleSettings
import kotlinx.coroutines.delay
import kotlin.math.max

private const val SubtitleShadowRadiusDp = 3f
private const val SubtitleShadowOffsetYDp = 1.4f
private const val SubtitleShadowColorArgb = 0x99000000L

internal data class ActiveSubtitle(
    val cue: SubtitleCue,
    val translation: String?,
)

/** Resolves the displayed cue and its translation from the same subtitle identity, never a neighbour. */
internal fun activeSubtitleAt(
    positionMs: Long,
    cues: List<SubtitleCue>,
    translatedCues: List<SubtitleCue>?,
    showTranslation: Boolean,
): ActiveSubtitle? {
    val index = cues.indexOfFirst { positionMs >= it.startMs && positionMs < it.endMs }
    if (index < 0) return null
    val cue = cues[index]
    val translation = if (showTranslation) {
        val indexed = translatedCues?.getOrNull(index)?.takeIf { translated ->
            translated.startMs == cue.startMs &&
                translated.endMs == cue.endMs &&
                translated.text == cue.text
        }
        val matched = indexed ?: translatedCues?.firstOrNull { translated ->
            translated.startMs == cue.startMs &&
                translated.endMs == cue.endMs &&
                translated.text == cue.text
        }
        (matched?.translatedText ?: cue.translatedText)?.takeIf { it.isNotBlank() }
    } else {
        null
    }
    return ActiveSubtitle(cue = cue, translation = translation)
}

@Composable
fun SubtitleOverlay(
    cues: List<SubtitleCue>,
    translatedCues: List<SubtitleCue>?,
    style: SubtitleStyleSettings,
    isFullscreen: Boolean,
    isPlaying: Boolean,
    mediaPositionMs: Long,
    positionProvider: () -> Long,
    onOffsetChange: (Float, Float) -> Unit,
    onDragEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (!style.enabled || cues.isEmpty()) return
    var positionMs by remember { mutableLongStateOf(positionProvider()) }
    val currentStyle = rememberUpdatedState(style)
    val currentOffset = rememberUpdatedState(onOffsetChange)
    val currentOnDragEnd = rememberUpdatedState(onDragEnd)
    val currentPositionProvider = rememberUpdatedState(positionProvider)
    LaunchedEffect(isPlaying, cues) {
        positionMs = currentPositionProvider.value().coerceAtLeast(0L)
        if (isPlaying) {
            while (true) {
                positionMs = currentPositionProvider.value().coerceAtLeast(0L)
                delay(16L)
            }
        }
    }
    LaunchedEffect(mediaPositionMs, isPlaying, cues) {
        if (!isPlaying) positionMs = mediaPositionMs.coerceAtLeast(0L)
    }
    val active = activeSubtitleAt(
        positionMs = positionMs,
        cues = cues,
        translatedCues = translatedCues,
        showTranslation = style.showTranslation,
    ) ?: return
    val activeCue = active.cue
    val translated = active.translation
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val fontSizeSp = if (isFullscreen) style.fullscreenFontSizeSp else style.fontSizeSp
        val textSizePx = with(density) { fontSizeSp.sp.toPx() }
        val paint = remember(textSizePx, style.fontWeight, style.textColorArgb, style.textOpacity, density.density) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                color = style.textColorArgb.toInt()
                alpha = (style.textOpacity.coerceIn(0f, 1f) * 255).toInt()
                typeface = subtitleTypeface(style.fontWeight)
                setShadowLayer(
                    SubtitleShadowRadiusDp * density.density,
                    0f,
                    SubtitleShadowOffsetYDp * density.density,
                    SubtitleShadowColorArgb.toInt(),
                )
            }
        }
        val strokePaint = remember(textSizePx, style.fontWeight, style.strokeWidth, style.strokeColorArgb, style.textOpacity) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                color = style.strokeColorArgb.toInt()
                alpha = (style.textOpacity.coerceIn(0f, 1f) * 255).toInt()
                this.style = Paint.Style.STROKE
                strokeWidth = style.strokeWidth.coerceIn(0f, 8f) * density.density
                typeface = subtitleTypeface(style.fontWeight)
            }
        }
        val horizontalPadding = with(density) { style.horizontalMarginDp.dp.toPx() }
        val availableWidth = (widthPx - horizontalPadding * 2f).coerceAtLeast(textSizePx * 2f)
        val lines = remember(activeCue.text, translated, availableWidth, paint, textSizePx) {
            val original = wrapText(activeCue.text, paint, availableWidth)
            if (translated == null) original else original + wrapText(translated, paint, availableWidth)
        }
        val lineHeight = textSizePx * 1.28f
        val bottomMargin = with(density) { style.bottomMarginDp.dp.toPx() }
        val totalHeight = lines.size * lineHeight
        val backgroundPaint = remember {
            Paint().apply { color = 0xFF000000.toInt() }
        }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val current = currentStyle.value
                            val nextX = (current.offsetX + dragAmount.x / widthPx.coerceAtLeast(1f)).coerceIn(-0.45f, 0.45f)
                            val nextY = (current.offsetY + dragAmount.y / heightPx.coerceAtLeast(1f)).coerceIn(-0.45f, 0.45f)
                            currentOffset.value(nextX, nextY)
                        },
                        onDragEnd = { currentOnDragEnd.value() },
                        onDragCancel = { currentOnDragEnd.value() },
                    )
                },
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val baseY = (size.height - bottomMargin - totalHeight - currentStyle.value.offsetY * size.height)
                .coerceIn(8f, (size.height - totalHeight - 8f).coerceAtLeast(8f))
            val lineWidths = lines.map { max(0f, paint.measureText(it)) }
            val lineStarts = centeredSubtitleLineStarts(
                lineWidths = lineWidths,
                canvasWidth = size.width,
                offsetX = currentStyle.value.offsetX,
            )
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                lines.forEachIndexed { index, line ->
                    val x = lineStarts[index]
                    val lineWidth = lineWidths[index]
                    val y = baseY + (index + 1) * lineHeight - textSizePx * 0.25f
                    if (style.backgroundOpacity > 0f) {
                        native.drawRect(
                            x - 6f,
                            y - textSizePx * 0.95f,
                            x + lineWidth + 6f,
                            y + textSizePx * 0.28f,
                            backgroundPaint.apply {
                                alpha = (style.backgroundOpacity.coerceIn(0f, 1f) * 255).toInt()
                            },
                        )
                    }
                    if (style.strokeWidth > 0f) native.drawText(line, x, y, strokePaint)
                    native.drawText(line, x, y, paint)
                }
            }
        }
    }
}

internal fun centeredSubtitleLineStarts(
    lineWidths: List<Float>,
    canvasWidth: Float,
    offsetX: Float,
    edgePadding: Float = 8f,
): List<Float> = lineWidths.map { rawWidth ->
    val width = rawWidth.coerceAtLeast(0f)
    val desired = (canvasWidth - width) / 2f + offsetX * canvasWidth
    val maxStart = (canvasWidth - width - edgePadding).coerceAtLeast(edgePadding)
    desired.coerceIn(edgePadding, maxStart)
}

private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
    val result = mutableListOf<String>()
    for (paragraph in text.replace("\r", "").split('\n')) {
        if (paragraph.isEmpty()) {
            result.add("")
            continue
        }
        var start = 0
        while (start < paragraph.length) {
            var end = start + 1
            if (end < paragraph.length &&
                paragraph[start].isHighSurrogate() &&
                paragraph[end].isLowSurrogate()
            ) {
                end++
            }
            while (end < paragraph.length) {
                var next = end + 1
                if (next < paragraph.length &&
                    paragraph[end].isHighSurrogate() &&
                    paragraph[next].isLowSurrogate()
                ) {
                    next++
                }
                if (paint.measureText(paragraph, start, next) > maxWidth) break
                end = next
            }
            result.add(paragraph.substring(start, end))
            start = end
        }
    }
    return result.ifEmpty { listOf(text) }
}

private fun subtitleTypeface(weight: Int): Typeface {
    val safeWeight = weight.coerceIn(100, 900)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(Typeface.DEFAULT, safeWeight, false)
    } else {
        Typeface.create(
            Typeface.DEFAULT,
            if (safeWeight >= 600) Typeface.BOLD else Typeface.NORMAL,
        )
    }
}
