package dev.biliglass.feature.live

import dev.biliglass.data.live.LiveMessageType
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSettingsStoreTest {
    @Test
    fun updateNormalizesPersistsAndReloadsPlayerAndChatPreferences() = runBlocking {
        val dir = Files.createTempDirectory("live-settings").toFile()
        try {
            val file = File(dir, "live_settings.json")
            val store = LiveSettingsStore(file)
            val saved = store.update { current ->
                current.copy(
                    blockedKeywords = listOf(" 屏蔽词 ", "屏蔽词", "", "礼物"),
                    blockedUids = listOf(-1L, 0L, 42L, 42L),
                    blockedTypes = listOf(LiveMessageType.Danmaku.name, LiveMessageType.Danmaku.name, "LegacyType"),
                    superChatOpacity = 5f,
                    superChatScale = 0.1f,
                    superChatWidthFraction = 2f,
                    preferredQn = 0,
                    preferredProtocol = " http_stream ",
                    preferredFormat = " flv ",
                    preferredCodec = " avc ",
                    videoFit = " crop ",
                    mirrorHorizontal = true,
                    danmakuOpacity = 0f,
                    danmakuFontScale = 9f,
                    gestureBrightnessEnabled = false,
                    gestureVolumeEnabled = false,
                    centerFullscreenGestureEnabled = false,
                    audioOnly = true,
                )
            }

            assertEquals(listOf("屏蔽词", "礼物"), saved.blockedKeywords)
            assertEquals(listOf(42L), saved.blockedUids)
            assertEquals(listOf(LiveMessageType.Danmaku.name, "LegacyType"), saved.blockedTypes)
            assertEquals(1f, saved.superChatOpacity)
            assertEquals(0.7f, saved.superChatScale)
            assertEquals(0.8f, saved.superChatWidthFraction)
            assertNull(saved.preferredQn)
            assertEquals("http_stream", saved.preferredProtocol)
            assertEquals("flv", saved.preferredFormat)
            assertEquals("avc", saved.preferredCodec)
            assertEquals(LiveVideoFit.Crop, saved.videoFitMode)
            assertTrue(saved.mirrorHorizontal)
            assertEquals(0.2f, saved.danmakuOpacity)
            assertEquals(1.5f, saved.danmakuFontScale)
            assertFalse(saved.gestureBrightnessEnabled)
            assertFalse(saved.gestureVolumeEnabled)
            assertFalse(saved.centerFullscreenGestureEnabled)
            assertTrue(saved.audioOnly)
            assertTrue(file.readText().contains("http_stream"))

            val reloaded = LiveSettingsStore(file).state.value
            assertEquals(saved, reloaded)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun blockedKeywordAndUserHelpersDeduplicateAndRemoveCaseInsensitively() = runBlocking {
        val dir = Files.createTempDirectory("live-settings-block").toFile()
        try {
            val store = LiveSettingsStore(File(dir, "live_settings.json"))
            store.addBlockedKeyword(" 广告 ")
            store.addBlockedKeyword("广告")
            store.addBlockedKeyword("AD")
            store.addBlockedKeyword("ad")
            assertEquals(listOf("广告", "AD"), store.state.value.blockedKeywords)
            store.removeBlockedKeyword("ad")
            assertEquals(listOf("广告"), store.state.value.blockedKeywords)

            store.blockUser(100L)
            store.blockUser(100L)
            store.blockUser(0L)
            assertEquals(listOf(100L), store.state.value.blockedUids)
            store.unblockUser(100L)
            assertTrue(store.state.value.blockedUids.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun playbackAndSuperChatUpdaterApisPersistAllOptions() = runBlocking {
        val dir = Files.createTempDirectory("live-settings-update").toFile()
        try {
            val store = LiveSettingsStore(File(dir, "live_settings.json"))
            store.updatePlayback(
                preferredQn = 400,
                preferredProtocol = "hls",
                preferredFormat = "fmp4",
                preferredCodec = "hevc",
                videoFit = LiveVideoFit.FitWidth.storageKey,
                mirrorHorizontal = true,
                danmakuOverlayEnabled = false,
                danmakuOpacity = 0.55f,
                danmakuFontScale = 1.2f,
                gestureBrightnessEnabled = true,
                gestureVolumeEnabled = false,
                centerFullscreenGestureEnabled = true,
                audioOnly = true,
            )
            store.updateSuperChat(
                opacity = 0.62f,
                scale = 1.25f,
                widthFraction = 0.5f,
                fullScreenEnabled = false,
            )

            val value = store.state.value
            assertEquals(400, value.preferredQn)
            assertEquals("hls", value.preferredProtocol)
            assertEquals("fmp4", value.preferredFormat)
            assertEquals("hevc", value.preferredCodec)
            assertEquals(LiveVideoFit.FitWidth, value.videoFitMode)
            assertFalse(value.danmakuOverlayEnabled)
            assertEquals(0.55f, value.danmakuOpacity)
            assertEquals(1.2f, value.danmakuFontScale)
            assertFalse(value.gestureVolumeEnabled)
            assertTrue(value.audioOnly)
            assertEquals(0.62f, value.superChatOpacity)
            assertEquals(1.25f, value.superChatScale)
            assertEquals(0.5f, value.superChatWidthFraction)
            assertFalse(value.fullScreenSuperChatEnabled)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun chatFilterIncludesOnlyKnownMessageTypes() = runBlocking {
        val dir = Files.createTempDirectory("live-settings-filter").toFile()
        try {
            val store = LiveSettingsStore(File(dir, "live_settings.json"))
            val value = store.update { current ->
                current.copy(
                    blockedKeywords = listOf(" 广告 ", ""),
                    blockedUids = listOf(9L, -2L),
                    blockedTypes = listOf(LiveMessageType.Gift.name, "NotAType"),
                )
            }

            val filter = value.toChatFilter()

            assertEquals(setOf("广告"), filter.keywords)
            assertEquals(setOf(9L), filter.blockedUids)
            assertEquals(setOf(LiveMessageType.Gift), filter.blockedTypes)
        } finally {
            dir.deleteRecursively()
        }
    }
}
