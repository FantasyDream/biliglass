package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleOverlayTest {
    @Test
    fun eachSubtitleLineIsCenteredIndependently() {
        val lineWidths = listOf(600f, 200f)
        val starts = centeredSubtitleLineStarts(
            lineWidths = lineWidths,
            canvasWidth = 1080f,
            offsetX = 0f,
        )

        assertEquals(540f, starts[0] + lineWidths[0] / 2f, 0.001f)
        assertEquals(540f, starts[1] + lineWidths[1] / 2f, 0.001f)
        assertEquals(240f, starts[0], 0.001f)
        assertEquals(440f, starts[1], 0.001f)
    }

    @Test
    fun translationStaysAttachedToTheActiveCueWhenRangesOverlap() {
        val cues = listOf(
            SubtitleCue(0L, 1_000L, "原句 A"),
            SubtitleCue(0L, 1_000L, "原句 B"),
        )
        val translatedCues = listOf(
            SubtitleCue(0L, 1_000L, "原句 B", translatedText = "译文 B"),
            SubtitleCue(0L, 1_000L, "原句 A", translatedText = "译文 A"),
        )

        val active = activeSubtitleAt(
            positionMs = 500L,
            cues = cues,
            translatedCues = translatedCues,
            showTranslation = true,
        )

        assertEquals("原句 A", active?.cue?.text)
        assertEquals("译文 A", active?.translation)
    }

    @Test
    fun hiddenTranslationAndGapsReturnNoNeighbouringTranslation() {
        val cues = listOf(
            SubtitleCue(0L, 500L, "上一句", translatedText = "previous"),
            SubtitleCue(750L, 1_000L, "下一句", translatedText = "next"),
        )

        assertNull(
            activeSubtitleAt(
                positionMs = 600L,
                cues = cues,
                translatedCues = cues,
                showTranslation = true,
            ),
        )
        val active = activeSubtitleAt(
            positionMs = 250L,
            cues = cues,
            translatedCues = cues,
            showTranslation = false,
        )
        assertEquals("上一句", active?.cue?.text)
        assertNull(active?.translation)
    }
}
