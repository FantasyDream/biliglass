package dev.biliglass.data.playback

import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.MediaCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackNetworkQualityPolicyTest {
    @Test
    fun meteredNetworkSelectsCellularVideoAndAudioDefaults() {
        val settings = PlaybackSettings(
            quality = PlaybackQuality.Q1080p,
            videoQualityCellular = PlaybackQuality.Q480p,
            audioQuality = "hires",
            audioQualityCellular = "64k",
        )
        assertEquals(PlaybackQuality.Q1080p, PlaybackNetworkQualityPolicy.videoQuality(settings, metered = false))
        assertEquals(PlaybackQuality.Q480p, PlaybackNetworkQualityPolicy.videoQuality(settings, metered = true))
        assertEquals(30251, PlaybackNetworkQualityPolicy.audioQualityId(settings, metered = false))
        assertEquals(30216, PlaybackNetworkQualityPolicy.audioQualityId(settings, metered = true))
    }

    @Test
    fun audioQualityKeysMapToBilibiliIds() {
        assertEquals(30251, PlaybackNetworkQualityPolicy.audioQualityId("hires"))
        assertEquals(30250, PlaybackNetworkQualityPolicy.audioQualityId("dolby"))
        assertEquals(30280, PlaybackNetworkQualityPolicy.audioQualityId("192k"))
        assertEquals(30232, PlaybackNetworkQualityPolicy.audioQualityId("132k"))
        assertEquals(30216, PlaybackNetworkQualityPolicy.audioQualityId("64k"))
        assertNull(PlaybackNetworkQualityPolicy.audioQualityId("auto"))
        assertNull(PlaybackNetworkQualityPolicy.audioQualityId("unknown"))
        assertEquals(MediaCodec.Flac, PlaybackNetworkQualityPolicy.audioCodec(30251))
        assertEquals(MediaCodec.Eac3, PlaybackNetworkQualityPolicy.audioCodec(30250))
        assertEquals(MediaCodec.Eac3, PlaybackNetworkQualityPolicy.audioCodec(30255))
        assertEquals(MediaCodec.Aac, PlaybackNetworkQualityPolicy.audioCodec(30280))
        assertNull(PlaybackNetworkQualityPolicy.audioCodec(null))
    }

    @Test
    fun temporaryPlayerChoiceWinsOverNetworkDefaults() {
        val preferences = PlaybackPreferences(
            quality = "480p",
            settingsQuality = "1080p",
            videoQualityCellular = "720p",
            audioQuality = "hires",
            audioQualityCellular = "64k",
            audioQualityId = 30232,
        )
        assertEquals(PlaybackQuality.Q480p, PlaybackNetworkQualityPolicy.videoQuality(preferences, metered = true))
        assertEquals(30232, PlaybackNetworkQualityPolicy.audioQualityId(preferences, metered = true))

        val defaults = preferences.copy(quality = "1080p", audioQualityId = null)
        assertEquals(PlaybackQuality.Q720p, PlaybackNetworkQualityPolicy.videoQuality(defaults, metered = true))
        assertEquals(30216, PlaybackNetworkQualityPolicy.audioQualityId(defaults, metered = true))
        assertEquals(30251, PlaybackNetworkQualityPolicy.audioQualityId(defaults, metered = false))
    }

    @Test
    fun missingConnectivityManagerFallsBackToWifiConfiguration() {
        assertFalse(PlaybackNetworkQualityPolicy.isMetered(null))
    }
}
