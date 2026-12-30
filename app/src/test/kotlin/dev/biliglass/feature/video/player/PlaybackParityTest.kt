package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.PlayUrlQuality
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.data.storage.PlaybackQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackParityTest {
    @Test fun qualityCodesAndSavedKeysRoundTrip() {
        val fixed = PlaybackQuality.entries.filter { it != PlaybackQuality.Auto }
        assertEquals(listOf(129, 127, 126, 125, 120, 116, 112, 100, 80, 74, 64, 32, 16, 6), fixed.map(PlayUrlQuality::qn))
        for (quality in fixed) {
            val key = PlaybackPreferences(quality = quality.stableKey).sanitized().quality
            assertEquals(quality, PlaybackQuality.fromStableKey(key))
            assertEquals(quality, PlayUrlQuality.preference(PlayUrlQuality.qn(quality)))
        }
    }

    @Test fun allFitsPersistAndDistinguishCropFromStretch() {
        for (mode in VideoAspectRatioMode.entries) {
            assertEquals(mode.stableKey, PlaybackPreferences(videoAspectRatio = mode.stableKey).sanitized().videoAspectRatio)
        }
        fun size(mode: VideoAspectRatioMode) = PlayerAspectRatioPolicy.resolve(mode, 800, 800, 2f, 480, 240)
        assertEquals(VideoFrameSize(1600, 800), size(VideoAspectRatioMode.Cover))
        assertEquals(VideoFrameSize(1600, 800), size(VideoAspectRatioMode.FitHeight))
        assertEquals(VideoFrameSize(800, 400), size(VideoAspectRatioMode.FitWidth))
        assertEquals(VideoFrameSize(800, 800), size(VideoAspectRatioMode.Fill))
        assertEquals(VideoFrameSize(480, 240), size(VideoAspectRatioMode.Original))
        assertEquals(VideoFrameSize(480, 240), size(VideoAspectRatioMode.ScaleDown))
    }
}
