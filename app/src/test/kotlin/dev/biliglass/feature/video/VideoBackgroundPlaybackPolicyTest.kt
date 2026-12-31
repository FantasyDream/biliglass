package dev.biliglass.feature.video

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoBackgroundPlaybackPolicyTest {
    @Test
    fun temporaryBackgroundPlaybackDoesNotChangeTheSavedPreference() {
        val initial = VideoDetailUiState()
        val temporary = initial.copy(backgroundForCurrentVideo = true)
        assertTrue(temporary.allowsBackgroundPlayback)
        assertFalse(temporary.playbackPreferences.backgroundPlayback)
        assertFalse(temporary.copy(backgroundForCurrentVideo = false).allowsBackgroundPlayback)
        assertTrue(initial.copy(playbackPreferences = initial.playbackPreferences.copy(backgroundPlayback = true)).allowsBackgroundPlayback)
    }

    @Test
    fun handsOffWhenBackgroundOrAudioOnlyPlaybackShouldKeepRunning() {
        assertTrue(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = true,
                audioOnly = false,
                playing = true,
                inPip = false,
                autoEnterPip = false,
            ),
        )
        assertTrue(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = false,
                audioOnly = true,
                playing = true,
                inPip = false,
                autoEnterPip = false,
            ),
        )
        assertFalse(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = false,
                audioOnly = false,
                playing = true,
                inPip = false,
                autoEnterPip = false,
            ),
        )
    }

    @Test
    fun pipAndPausedStateDoNotStartBackgroundService() {
        assertFalse(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = true,
                audioOnly = false,
                playing = true,
                inPip = true,
                autoEnterPip = false,
            ),
        )
        assertFalse(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = true,
                audioOnly = false,
                playing = true,
                inPip = false,
                autoEnterPip = true,
            ),
        )
        assertFalse(
            VideoBackgroundPlaybackPolicy.shouldHandoff(
                backgroundPlayback = true,
                audioOnly = false,
                playing = false,
                inPip = false,
                autoEnterPip = false,
            ),
        )
    }

    @Test
    fun coveredVideoPausesOnlyWhenBackgroundPolicyAllowsIt() {
        assertTrue(VideoBackgroundPlaybackPolicy.shouldBlockInBackground(false, false, false))
        assertFalse(VideoBackgroundPlaybackPolicy.shouldBlockInBackground(true, false, false))
        assertFalse(VideoBackgroundPlaybackPolicy.shouldBlockInBackground(false, true, false))
        assertFalse(VideoBackgroundPlaybackPolicy.shouldBlockInBackground(false, false, true))
    }
}
