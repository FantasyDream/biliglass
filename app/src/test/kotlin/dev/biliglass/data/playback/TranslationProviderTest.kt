package dev.biliglass.data.playback

import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableLanguage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationProviderTest {
    private val cues = listOf(
        SubtitleCue(0L, 1_000L, "Hello"),
        SubtitleCue(1_000L, 2_000L, "World"),
    )

    @Test
    fun glossaryProviderTranslatesOnlyKnownEntriesAndNeverFabricates() = runTest {
        val provider = GlossaryTranslationProvider(mapOf("Hello" to "你好", "World" to "世界"))
        assertTrue(provider.isAvailable("zh-CN"))
        val translated = provider.translate(cues, "en", "zh-CN")
        assertTrue(translated is TranslationOutcome.Success)
        assertEquals(listOf("你好", "世界"), (translated as TranslationOutcome.Success).cues.map { it.translatedText })

        val partial = GlossaryTranslationProvider(mapOf("Hello" to "你好"))
        val unavailable = partial.translate(cues, "en", "zh-CN")
        assertTrue(unavailable is TranslationOutcome.Unavailable)
        assertTrue((unavailable as TranslationOutcome.Unavailable).reason.contains("未覆盖"))
        assertFalse(partial.isAvailable(""))
    }

    @Test
    fun defaultProviderReportsUnavailableAndRegistryCanBeReplaced() = runTest {
        val default = TranslationRepository.configured(null)
        assertFalse(default.isAvailable("zh-CN"))
        val unavailable = default.translate(cues, "en", "zh-CN")
        assertTrue(unavailable is TranslationOutcome.Unavailable)
        assertEquals("bilibili-public", default.providerId)

        try {
            TranslationProviderRegistry.configure { GlossaryTranslationProvider(mapOf("Hello" to "你好", "World" to "世界")) }
            val configured = TranslationRepository.configured(null)
            assertEquals("offline-glossary", configured.providerId)
            assertTrue(configured.translate(cues, "en", "zh-CN") is TranslationOutcome.Success)
        } finally {
            TranslationProviderRegistry.configure(null)
        }
    }

    @Test
    fun languagePolicyExposesCurrentAiTrackAndSafeEmptyReasons() {
        assertNotNull(PlaybackLanguagePolicy.unavailableReason(null))
        val playable = Playable(
            contentId = "BV1Lang",
            cid = 1L,
            sourceKind = MediaSourceKind.Progressive,
            tracks = emptyList(),
            timeBase = MediaTimeBase(durationMs = 60_000L),
            languages = listOf(
                PlayableLanguage("zh-CN", "中文"),
                PlayableLanguage("ja-JP", "AI 日文", isAi = true),
                PlayableLanguage("ja-JP", "重复"),
            ),
            currentLanguage = "ja-JP",
        )
        val choices = PlaybackLanguagePolicy.choices(playable)
        assertEquals(2, choices.size)
        assertEquals("ja-JP", choices.last().lang)
        assertTrue(choices.last().isAi)
        assertTrue(choices.last().current)
        assertNull(PlaybackLanguagePolicy.unavailableReason(playable))
        assertNotNull(PlaybackLanguagePolicy.unavailableReason(playable.copy(languages = emptyList())))
    }
}
