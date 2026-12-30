package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleStyleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleStylePanelTest {
    @Test
    fun resetRestoresAppearanceAndPositionWhileKeepingSubtitleSessionState() {
        val current = SubtitleStyleSettings(
            enabled = false,
            fontSizeSp = 31f,
            fullscreenFontSizeSp = 46f,
            fontWeight = 300,
            strokeWidth = 6f,
            textOpacity = 0.4f,
            backgroundOpacity = 0.1f,
            bottomMarginDp = 180f,
            horizontalMarginDp = 90f,
            offsetX = 0.3f,
            offsetY = -0.2f,
            textColorArgb = 0xFF9BE7FFL,
            strokeColorArgb = 0xFF14213DL,
            selectedLanguage = "zh-CN",
            showTranslation = true,
            translationTargetLanguage = "ja",
        )

        val reset = resetSubtitleAppearance(current)

        assertFalse(reset.enabled)
        assertEquals("zh-CN", reset.selectedLanguage)
        assertTrue(reset.showTranslation)
        assertEquals("ja", reset.translationTargetLanguage)
        assertEquals(SubtitleStyleSettings().fontSizeSp, reset.fontSizeSp)
        assertEquals(SubtitleStyleSettings().fullscreenFontSizeSp, reset.fullscreenFontSizeSp)
        assertEquals(SubtitleStyleSettings().fontWeight, reset.fontWeight)
        assertEquals(SubtitleStyleSettings().strokeWidth, reset.strokeWidth)
        assertEquals(0f, reset.offsetX)
        assertEquals(0f, reset.offsetY)
        assertEquals(SubtitleStyleSettings().bottomMarginDp, reset.bottomMarginDp)
    }
}
