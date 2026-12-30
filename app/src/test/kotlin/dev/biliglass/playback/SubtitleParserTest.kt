package dev.biliglass.playback

import dev.biliglass.data.playback.BilibiliTranslationProvider
import dev.biliglass.data.playback.SubtitleCue
import dev.biliglass.data.playback.SubtitleFormat
import dev.biliglass.data.playback.SubtitleParser
import dev.biliglass.data.playback.TranslationOutcome
import dev.biliglass.data.playback.TranslationProvider
import dev.biliglass.data.playback.TranslationRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleParserTest {
    @Test
    fun parsesSrtWithBomCrlfTagsAndMultilineText() {
        val raw = "\uFEFF1\r\n00:00:01,250 --> 00:00:03,500\r\n<font>第一行</font>\r\n第二行\r\n\r\n2\r\n00:00:04,000 --> 00:00:05,000\r\nHello\r\n"
        val cues = SubtitleParser.parse(raw, SubtitleFormat.Srt)
        assertEquals(2, cues.size)
        assertEquals(1_250L, cues[0].startMs)
        assertEquals(3_500L, cues[0].endMs)
        assertEquals("第一行\n第二行", cues[0].text)
        assertEquals("Hello", cues[1].text)
    }

    @Test
    fun parsesVttWithoutHoursAndWithHours() {
        val raw = "WEBVTT\n\n00:01.000 --> 00:02.500\nLine one\n\n01:00:03.000 --> 01:00:04.000\nLine two\n"
        val cues = SubtitleParser.parse(raw, SubtitleFormat.Vtt)
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(2_500L, cues[0].endMs)
        assertEquals(3_603_000L, cues[1].startMs)
        assertEquals("Line two", cues[1].text)
    }

    @Test
    fun parsesBilibiliJsonSecondsAndAssDialogue() {
        val json = """{"body":[{"from":1.25,"to":3.5,"content":"中文"},{"from":4,"to":5,"content":"第二句"}]}"""
        val jsonCues = SubtitleParser.parse(json)
        assertEquals(2, jsonCues.size)
        assertEquals(1_250L, jsonCues.first().startMs)
        assertEquals("第二句", jsonCues.last().text)

        val ass = """
            [Script Info]
            ScriptType: v4.00+
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\an8}你好, 世界\N第二行
        """.trimIndent()
        assertEquals(SubtitleFormat.Ass, SubtitleParser.detectFormat(ass))
        val assCues = SubtitleParser.parse(ass)
        assertEquals(1, assCues.size)
        assertEquals(1_000L, assCues.single().startMs)
        assertEquals("你好, 世界\n第二行", assCues.single().text)
    }

    @Test
    fun defaultTranslationProviderReportsUnavailableInsteadOfFabricating() = runTest {
        val outcomes = TranslationRepository(BilibiliTranslationProvider()).translate(
            cues = listOf(SubtitleCue(0, 1_000, "hello")),
            sourceLanguage = "en",
            targetLanguage = "zh-CN",
        )
        assertTrue(outcomes is TranslationOutcome.Unavailable)
        assertTrue((outcomes as TranslationOutcome.Unavailable).reason.contains("未提供"))
    }

    @Test
    fun translationProviderCanBeReplaced() = runTest {
        val provider = object : TranslationProvider {
            override val id = "fixture"
            override suspend fun isAvailable(targetLanguage: String) = true
            override suspend fun translate(cues: List<SubtitleCue>, sourceLanguage: String?, targetLanguage: String) =
                TranslationOutcome.Success(cues.map { it.copy(translatedText = "译文:${it.text}") }, targetLanguage)
        }
        val outcome = TranslationRepository(provider).translate(
            listOf(SubtitleCue(0, 1_000, "hello")),
            "en",
            "zh-CN",
        )
        assertTrue(outcome is TranslationOutcome.Success)
        assertEquals("译文:hello", (outcome as TranslationOutcome.Success).cues.single().translatedText)
    }
}
