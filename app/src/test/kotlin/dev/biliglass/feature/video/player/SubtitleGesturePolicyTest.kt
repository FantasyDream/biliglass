package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleStyleSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleGesturePolicyTest {
    @Test
    fun touchInsideSubtitleBandIsAcceptedAndOtherAreasAreNot() {
        val style = SubtitleStyleSettings(bottomMarginDp = 64f, fontSizeSp = 18f)
        // height 1000px @ density 2: band center ~817px with a ~70px tolerance.
        assertTrue(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 250f,
                touchY = 817f,
                widthPx = 500f,
                heightPx = 1000f,
                style = style,
                isFullscreen = false,
                density = 2f,
            ),
        )
        assertFalse(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 250f,
                touchY = 120f,
                widthPx = 500f,
                heightPx = 1000f,
                style = style,
                isFullscreen = false,
                density = 2f,
            ),
        )
        assertFalse(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 4f,
                touchY = 817f,
                widthPx = 500f,
                heightPx = 1000f,
                style = style,
                isFullscreen = false,
                density = 2f,
            ),
        )
    }

    @Test
    fun verticalOffsetMovesBandAndInvalidViewportIsRejected() {
        val base = SubtitleStyleSettings(bottomMarginDp = 64f, fontSizeSp = 18f)
        val lifted = base.copy(offsetY = 0.15f)
        assertFalse(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 250f,
                touchY = 817f,
                widthPx = 500f,
                heightPx = 1000f,
                style = lifted,
                isFullscreen = false,
                density = 2f,
            ),
        )
        assertTrue(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 250f,
                touchY = 667f,
                widthPx = 500f,
                heightPx = 1000f,
                style = lifted,
                isFullscreen = false,
                density = 2f,
            ),
        )
        assertFalse(
            SubtitleGesturePolicy.isWithinSubtitleBand(
                touchX = 0f,
                touchY = 0f,
                widthPx = 0f,
                heightPx = 1000f,
                style = base,
                isFullscreen = false,
                density = 2f,
            ),
        )
    }
}
