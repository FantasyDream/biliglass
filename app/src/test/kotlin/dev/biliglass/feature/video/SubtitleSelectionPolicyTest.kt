package dev.biliglass.feature.video

import dev.biliglass.data.playback.SubtitleStyleSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSelectionPolicyTest {
    @Test
    fun subtitlesOffByDefaultDoNotAutoSelectTracks() {
        val defaults = SubtitleStyleSettings()

        assertFalse(defaults.enabled)
        assertFalse(shouldAutoSelectPreferredSubtitle(defaults, hasSelectedTrack = false))
        assertTrue(shouldAutoSelectPreferredSubtitle(defaults.copy(enabled = true), hasSelectedTrack = false))
        assertFalse(shouldAutoSelectPreferredSubtitle(defaults.copy(enabled = true), hasSelectedTrack = true))
    }

    @Test
    fun selectingTrackTurnsSubtitlesOnAndClosingTurnsThemOff() {
        val defaults = SubtitleStyleSettings()

        assertTrue(subtitleStyleAfterSelection(defaults, hasTrack = true, explicit = true).enabled)
        assertFalse(subtitleStyleAfterSelection(defaults.copy(enabled = true), hasTrack = false, explicit = true).enabled)
        assertFalse(subtitleStyleAfterSelection(defaults, hasTrack = true, explicit = false).enabled)
    }
}
