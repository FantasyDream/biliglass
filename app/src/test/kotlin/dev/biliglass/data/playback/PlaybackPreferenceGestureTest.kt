package dev.biliglass.data.playback

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackPreferenceGestureTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun playerGainSurvivesOtherSettingsAndReload() = runBlocking {
        val file = temporaryFolder.newFile("player.json")
        file.writeText("{}")
        val store = PlaybackPreferenceStore(file)
        assertEquals(1f, store.load().volumeBoost)
        store.update { it.copy(volumeBoost = 1.35f) }
        store.update { it.copy(gestureVolume = false) }
        val restored = PlaybackPreferenceStore(file).load()
        assertEquals(1.35f, restored.volumeBoost)
        assertFalse(restored.gestureVolume)
        assertEquals(1f, restored.copy(volumeBoost = Float.NaN).sanitized().volumeBoost)
        assertEquals(1f, restored.copy(volumeBoost = 0.5f).sanitized().volumeBoost)
        assertEquals(3f, restored.copy(volumeBoost = 4f).sanitized().volumeBoost)
    }

    @Test
    fun newGestureAndControlPreferencesHaveStableDefaults() {
        val preferences = PlaybackPreferences()

        assertEquals(5, preferences.seekStepSeconds)
        assertFalse(preferences.relativeSlide)
        assertEquals(90, preferences.slideSeconds)
        assertEquals(90, preferences.slidePercent)
        assertFalse(preferences.doubleLongPressSpeed)
        assertTrue(preferences.showSeekPreview)
        assertTrue(preferences.persistentProgress)
        assertEquals(3, preferences.controlsTimeoutSeconds)
        assertTrue(preferences.showPlayerClock)
        assertTrue(preferences.pinchZoom)
    }

    @Test
    fun numericPreferencesAreClampedToSupportedRanges() {
        val low = PlaybackPreferences(
            seekStepSeconds = Int.MIN_VALUE,
            slideSeconds = Int.MIN_VALUE,
            slidePercent = Int.MIN_VALUE,
            controlsTimeoutSeconds = Int.MIN_VALUE,
        ).sanitized()
        assertEquals(1, low.seekStepSeconds)
        assertEquals(5, low.slideSeconds)
        assertEquals(5, low.slidePercent)
        assertEquals(1, low.controlsTimeoutSeconds)

        val high = PlaybackPreferences(
            seekStepSeconds = Int.MAX_VALUE,
            slideSeconds = Int.MAX_VALUE,
            slidePercent = Int.MAX_VALUE,
            controlsTimeoutSeconds = Int.MAX_VALUE,
        ).sanitized()
        assertEquals(30, high.seekStepSeconds)
        assertEquals(300, high.slideSeconds)
        assertEquals(100, high.slidePercent)
        assertEquals(60, high.controlsTimeoutSeconds)
    }

    @Test
    fun legacyJsonWithoutNewFieldsDecodesWithDefaults() {
        val json = Json { ignoreUnknownKeys = true }
        val decoded = json.decodeFromString<PlaybackPreferences>(
            """{"quality":"720p","speed":1.5,"showSeekPreview":false,"removedFutureField":true}""",
        )

        assertEquals("720p", decoded.quality)
        assertEquals(1.5f, decoded.speed, 0.001f)
        assertFalse(decoded.showSeekPreview)
        assertEquals(5, decoded.seekStepSeconds)
        assertFalse(decoded.relativeSlide)
        assertEquals(90, decoded.slideSeconds)
        assertEquals(90, decoded.slidePercent)
        assertFalse(decoded.doubleLongPressSpeed)
        assertTrue(decoded.persistentProgress)
        assertEquals(3, decoded.controlsTimeoutSeconds)
        assertTrue(decoded.showPlayerClock)
        assertTrue(decoded.pinchZoom)
    }

    @Test
    fun allNewFieldsRoundTripThroughSerialization() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val original = PlaybackPreferences(
            seekStepSeconds = 15,
            relativeSlide = true,
            slideSeconds = 120,
            slidePercent = 50,
            doubleLongPressSpeed = true,
            showSeekPreview = false,
            persistentProgress = false,
            controlsTimeoutSeconds = 30,
            showPlayerClock = false,
            pinchZoom = false,
        ).sanitized()

        val restored = json.decodeFromString<PlaybackPreferences>(json.encodeToString(original))
        assertEquals(original, restored)
    }

    @Test
    fun storePersistsNewFieldsAndPreservesLegacyValues(): Unit = runBlocking {
        val file = File(temporaryFolder.root, "playback/preferences.json")
        file.parentFile?.mkdirs()
        file.writeText("""{"quality":"720p","codec":"avc","speed":1.25}""")

        val store = PlaybackPreferenceStore(file)
        store.load()
        val updated = store.update {
            it.copy(
                seekStepSeconds = 15,
                relativeSlide = true,
                slideSeconds = 120,
                slidePercent = 25,
                doubleLongPressSpeed = true,
                showSeekPreview = false,
                persistentProgress = false,
                controlsTimeoutSeconds = 30,
                showPlayerClock = false,
                pinchZoom = false,
            )
        }
        val restored = PlaybackPreferenceStore(file).load()

        assertEquals(updated, restored)
        assertEquals("720p", restored.quality)
        assertEquals("avc", restored.codec)
        assertEquals(1.25f, restored.speed, 0.001f)
        assertEquals(15, restored.seekStepSeconds)
        assertTrue(restored.relativeSlide)
        assertEquals(120, restored.slideSeconds)
        assertEquals(25, restored.slidePercent)
        assertTrue(restored.doubleLongPressSpeed)
        assertFalse(restored.showSeekPreview)
        assertFalse(restored.persistentProgress)
        assertEquals(30, restored.controlsTimeoutSeconds)
        assertFalse(restored.showPlayerClock)
        assertFalse(restored.pinchZoom)
    }

    @Test
    fun storeSanitizesBeforePersistingNewFields(): Unit = runBlocking {
        val file = File(temporaryFolder.root, "playback/preferences.json")
        val store = PlaybackPreferenceStore(file)
        store.load()
        store.update {
            it.copy(
                seekStepSeconds = 0,
                slideSeconds = 10_000,
                slidePercent = -10,
                controlsTimeoutSeconds = 10_000,
            )
        }

        val restored = PlaybackPreferenceStore(file).load()
        assertEquals(1, restored.seekStepSeconds)
        assertEquals(300, restored.slideSeconds)
        assertEquals(5, restored.slidePercent)
        assertEquals(60, restored.controlsTimeoutSeconds)
    }
}
