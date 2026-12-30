package dev.biliglass.data.playback

import dev.biliglass.data.storage.DanmakuSettings as DeviceDanmakuSettings
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSettingsReconcilerTest {
    @Test
    fun reconcilerAdoptsNewSettingsOnFirstSync() {
        val playback = PlaybackSettings(
            videoQualityCellular = PlaybackQuality.Q480p,
            audioQuality = "hires",
            audioQualityCellular = "64k",
            hardwareDecoding = "sw",
            cdnService = "bilibili",
            disableAudioCdn = true,
            bufferSeconds = 24f,
            liveBufferSeconds = 6f,
            horizontalScreenDefault = true,
            showBatteryLevel = false,
        )
        val source = PlaybackSourceMapper.snapshot(playback, DeviceDanmakuSettings())
        val reconciled = PlaybackSettingsReconciler.reconcilePlayback(PlaybackPreferences(), source, null)
        assertEquals("480p", reconciled.videoQualityCellular)
        assertEquals("hires", reconciled.audioQuality)
        assertEquals("64k", reconciled.audioQualityCellular)
        assertEquals("sw", reconciled.hardwareDecoding)
        assertEquals("bilibili", reconciled.cdnService)
        assertTrue(reconciled.disableAudioCdn)
        assertEquals(24f, reconciled.bufferSeconds, 0.001f)
        assertEquals(6f, reconciled.liveBufferSeconds, 0.001f)
        assertTrue(reconciled.horizontalScreenDefault)
        assertFalse(reconciled.showBatteryLevel)
    }

    @Test
    fun reconcilerUpdatesChangedNewFieldsAndPreservesUnchangedPlayerValues() {
        val source = PlaybackSourceMapper.snapshot(
            PlaybackSettings(
                bufferSeconds = 20f,
                hardwareDecoding = "hw",
                cdnService = "pcdn",
                showBatteryLevel = false,
            ),
            DeviceDanmakuSettings(),
        )
        val first = PlaybackSettingsReconciler.reconcilePlayback(PlaybackPreferences(), source, null)
        val playerChoice = first.copy(
            bufferSeconds = 32f,
            hardwareDecoding = "sw",
            cdnService = "auto",
            showBatteryLevel = false,
        )
        val unchanged = PlaybackSettingsReconciler.reconcilePlayback(playerChoice, source, source)
        assertEquals(playerChoice, unchanged)

        val changedSource = source.copy(bufferSeconds = 40f, cdnService = "bilibili", showBatteryLevel = true)
        val updated = PlaybackSettingsReconciler.reconcilePlayback(playerChoice, changedSource, source)
        assertEquals(40f, updated.bufferSeconds, 0.001f)
        assertEquals("bilibili", updated.cdnService)
        assertEquals("sw", updated.hardwareDecoding)
        assertTrue(updated.showBatteryLevel)
    }

    @Test
    fun newFieldsHaveSerializableDefaultsForOlderPersistedJson() {
        val json = Json { ignoreUnknownKeys = true }
        val preferences = json.decodeFromString<PlaybackPreferences>(
            """{"quality":"720p","codec":"avc","speed":1.5}""",
        )
        assertEquals("auto", preferences.videoQualityCellular)
        assertEquals("auto", preferences.audioQuality)
        assertEquals("auto", preferences.audioQualityCellular)
        assertEquals("auto", preferences.settingsQuality)
        assertEquals("auto", preferences.hardwareDecoding)
        assertEquals("auto", preferences.cdnService)
        assertFalse(preferences.disableAudioCdn)
        assertEquals(16f, preferences.bufferSeconds, 0.001f)
        assertEquals(0f, preferences.liveBufferSeconds, 0.001f)
        assertFalse(preferences.horizontalScreenDefault)
        assertTrue(preferences.showBatteryLevel)

        val snapshot = json.decodeFromString<PlaybackSourceSnapshot>(
            """{"quality":"720p","codec":"avc"}""",
        )
        assertEquals("auto", snapshot.videoQualityCellular)
        assertEquals("auto", snapshot.audioQuality)
        assertEquals("auto", snapshot.hardwareDecoding)
        assertEquals(16f, snapshot.bufferSeconds, 0.001f)
        assertTrue(snapshot.showBatteryLevel)
    }
}
