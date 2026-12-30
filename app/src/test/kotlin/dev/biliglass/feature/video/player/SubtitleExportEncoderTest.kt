package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleCue
import dev.biliglass.data.playback.SubtitleFormat
import dev.biliglass.data.playback.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleExportEncoderTest {
    @Test
    fun srtFormatsMillisecondsOrdersCuesAndSkipsInvalidRows() {
        val output = SubtitleExportEncoder.encode(
            cues = listOf(
                SubtitleCue(3_723_004L, 3_723_999L, "第二行\r\n续行"),
                SubtitleCue(0L, 1_500L, "  First  "),
                SubtitleCue(2_000L, 2_000L, "invalid"),
                SubtitleCue(3_000L, 4_000L, "   "),
            ),
            format = SubtitleExportFormat.SRT,
        )

        assertEquals(
            "1\n00:00:00,000 --> 00:00:01,500\nFirst\n\n" +
                "2\n01:02:03,004 --> 01:02:03,999\n第二行\n续行\n",
            output,
        )
    }

    @Test
    fun vttHasHeaderAndEscapesMarkupCharacters() {
        val output = SubtitleExportEncoder.encode(
            cues = listOf(SubtitleCue(1_000L, 2_500L, " A & B <i> ")),
            format = SubtitleExportFormat.VTT,
        )

        assertEquals(
            "WEBVTT\n\n00:00:01.000 --> 00:00:02.500\nA &amp; B &lt;i&gt;\n",
            output,
        )
    }

    @Test
    fun assUsesCentisecondsAndEscapesOverrideSyntax() {
        val output = SubtitleExportEncoder.encode(
            cues = listOf(SubtitleCue(3_723_004L, 3_724_129L, "Hello, {tag}\nnext")),
            format = SubtitleExportFormat.ASS,
        )

        assertTrue(output.startsWith("[Script Info]\n"))
        assertTrue(output.contains("[V4+ Styles]\n"))
        assertTrue(output.contains("[Events]\n"))
        assertTrue(
            output.contains(
                "Dialogue: 0,1:02:03.00,1:02:04.12,Default,,0,0,0,,Hello, \\{tag\\}\\Nnext\n",
            ),
        )
    }

    @Test
    fun jsonEscapesStringsAndRoundTripsThroughSubtitleParser() {
        val cueText = "Line \"one\"\nsecond \\ path"
        val document = SubtitleExportEncoder.createDocument(
            cues = listOf(SubtitleCue(1_250L, 2_750L, cueText)),
            format = SubtitleExportFormat.JSON,
            title = "Demo \"video\"",
            language = "zh-CN",
        )

        assertEquals("Demo _video - zh-CN.json", document.fileName)
        assertTrue(document.content.contains("\"schemaVersion\": 1"))
        assertTrue(document.content.contains("\"from\": 1.250"))
        assertTrue(document.content.contains("\"to\": 2.750"))
        assertTrue(document.content.contains("\"language\": \"zh-CN\""))

        val parsed = SubtitleParser.parse(document.content, SubtitleFormat.Json)
        assertEquals(1, parsed.size)
        assertEquals(1_250L, parsed.single().startMs)
        assertEquals(2_750L, parsed.single().endMs)
        assertEquals(cueText, parsed.single().text)
    }

    @Test
    fun translationCanBeExportedAsBilingualTextOrStructuredJson() {
        val originals = listOf(
            SubtitleCue(0L, 1_000L, "Hello"),
            SubtitleCue(1_200L, 2_000L, "Goodbye"),
        )
        val translated = listOf(
            SubtitleCue(0L, 1_000L, "Hello", translatedText = "你好"),
            SubtitleCue(1_200L, 2_000L, "Goodbye", translatedText = "再见"),
        )

        val srt = SubtitleExportEncoder.encode(
            cues = originals,
            translatedCues = translated,
            format = SubtitleExportFormat.SRT,
            includeTranslations = true,
        )
        assertTrue(srt.contains("Hello\n你好\n\n2\n00:00:01,200 --> 00:00:02,000\nGoodbye\n再见\n"))

        val json = SubtitleExportEncoder.createDocument(
            cues = originals,
            translatedCues = translated,
            format = SubtitleExportFormat.JSON,
            includeTranslations = true,
        )
        assertTrue(json.content.contains("\"content\": \"Hello\","))
        assertTrue(json.content.contains("\"translatedText\": \"你好\""))
        assertEquals(2, SubtitleParser.parse(json.content, SubtitleFormat.Json).size)

        val originalOnly = SubtitleExportEncoder.encode(
            cues = originals,
            translatedCues = translated,
            format = SubtitleExportFormat.JSON,
            includeTranslations = false,
        )
        assertFalse(originalOnly.contains("\"translatedText\""))
    }

    @Test
    fun fileNameSanitizesForbiddenCharactersAndSuppliesFallback() {
        assertEquals(
            "A_B_ C - 中文（自动）.ass",
            SubtitleExportEncoder.fileName("  A/B: C?  ", "中文（自动）", SubtitleExportFormat.ASS),
        )
        assertEquals(
            "字幕.vtt",
            SubtitleExportEncoder.fileName("   ", null, SubtitleExportFormat.VTT),
        )
    }

    @Test
    fun translationsDoNotLeakAcrossDifferentCuesWithTheSameRange() {
        val cues = listOf(
            SubtitleCue(0L, 1_000L, "第一句"),
            SubtitleCue(0L, 1_000L, "第二句"),
        )
        val unrelatedTranslation = listOf(
            SubtitleCue(0L, 1_000L, "另一句", translatedText = "不应借用"),
        )

        val prepared = SubtitleExportEncoder.prepareCues(
            cues = cues,
            translatedCues = unrelatedTranslation,
            includeTranslations = true,
        )

        assertEquals(listOf(null, null), prepared.map { it.translatedText })
    }

    @Test
    fun fileNameTruncationNeverSplitsASurrogatePair() {
        val title = "a".repeat(79) + "😀b"
        assertEquals(
            "a".repeat(79) + ".srt",
            SubtitleExportEncoder.fileName(title, null, SubtitleExportFormat.SRT),
        )
    }

    @Test
    fun emptyExportsProduceFormatAppropriateSkeletons() {
        assertEquals(
            "",
            SubtitleExportEncoder.encode(emptyList(), SubtitleExportFormat.SRT),
        )
        assertEquals(
            "WEBVTT\n\n",
            SubtitleExportEncoder.encode(emptyList(), SubtitleExportFormat.VTT),
        )
        assertTrue(
            SubtitleExportEncoder.encode(emptyList(), SubtitleExportFormat.ASS)
                .startsWith("[Script Info]\n"),
        )
        val json = SubtitleExportEncoder.encode(emptyList(), SubtitleExportFormat.JSON)
        assertTrue(json.contains("\"body\": []"))
        assertTrue(SubtitleParser.parse(json, SubtitleFormat.Json).isEmpty())
    }
}
