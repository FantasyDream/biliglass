package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.PlaybackPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlPreferencesTest {
    @Test
    fun progressVisibilityChoicesMapLegacyFlagAndVisibilityModes() {
        assertEquals("始终隐藏", progressVisibilityChoice(PlaybackPreferences(persistentProgress = false)).label)
        assertEquals("始终显示", progressVisibilityChoice(PlaybackPreferences(progressVisibility = "always")).label)
        assertEquals("仅全屏", progressVisibilityChoice(PlaybackPreferences(progressVisibility = "fullscreen")).label)
        assertEquals("仅小窗", progressVisibilityChoice(PlaybackPreferences(progressVisibility = "inline")).label)
        assertEquals("始终显示", progressVisibilityChoice(PlaybackPreferences(progressVisibility = "unknown")).label)
    }

    @Test
    fun selectingProgressVisibilityKeepsPersistentFlagSynchronized() {
        val preferences = PlaybackPreferences(persistentProgress = false, progressVisibility = "inline")
        val always = preferences.withProgressVisibility(ProgressVisibilityChoices.first())
        assertTrue(always.persistentProgress)
        assertEquals("always", always.progressVisibility)

        val fullscreen = preferences.withProgressVisibility(
            ProgressVisibilityChoices.first { it.value == "fullscreen" },
        )
        assertTrue(fullscreen.persistentProgress)
        assertEquals("fullscreen", fullscreen.progressVisibility)

        val inline = preferences.withProgressVisibility(
            ProgressVisibilityChoices.first { it.value == "inline" },
        )
        assertTrue(inline.persistentProgress)
        assertEquals("inline", inline.progressVisibility)

        val hidden = always.withProgressVisibility(HiddenProgress)
        assertFalse(hidden.persistentProgress)
        assertEquals("always", hidden.progressVisibility)
    }
}
