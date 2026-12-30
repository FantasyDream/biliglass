package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleStyleSettings
import kotlin.math.abs

/** Restricts subtitle dragging to the subtitle band so seek/brightness/volume gestures stay usable. */
object SubtitleGesturePolicy {
    fun isWithinSubtitleBand(
        touchX: Float,
        touchY: Float,
        widthPx: Float,
        heightPx: Float,
        bottomMarginPx: Float,
        offsetY: Float,
        textHeightPx: Float,
        lineCount: Int = 2,
    ): Boolean {
        if (widthPx <= 0f || heightPx <= 0f || textHeightPx <= 0f) return false
        val safeLineCount = lineCount.coerceIn(1, 4)
        val totalHeight = textHeightPx * safeLineCount * 1.28f
        val centerY = (heightPx - bottomMarginPx - offsetY.coerceIn(-0.5f, 0.5f) * heightPx - totalHeight / 2f)
            .coerceIn(0f, heightPx)
        val halfBand = (totalHeight / 2f).coerceAtLeast(textHeightPx * 0.9f)
        val withinX = touchX in (widthPx * 0.06f)..(widthPx * 0.94f)
        val withinY = abs(touchY - centerY) <= halfBand + textHeightPx * 0.35f
        return withinX && withinY
    }

    fun isWithinSubtitleBand(
        touchX: Float,
        touchY: Float,
        widthPx: Float,
        heightPx: Float,
        style: SubtitleStyleSettings,
        isFullscreen: Boolean,
        density: Float,
    ): Boolean {
        val fontSp = if (isFullscreen) style.fullscreenFontSizeSp else style.fontSizeSp
        val textHeightPx = fontSp * density * 1.2f
        val bottomMarginPx = style.bottomMarginDp * density
        val lineCount = when {
            style.showTranslation -> 3
            else -> 2
        }
        return isWithinSubtitleBand(
            touchX = touchX,
            touchY = touchY,
            widthPx = widthPx,
            heightPx = heightPx,
            bottomMarginPx = bottomMarginPx,
            offsetY = style.offsetY,
            textHeightPx = textHeightPx,
            lineCount = lineCount,
        )
    }
}
