package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.SubtitleCue

internal enum class SubtitleExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
) {
    SRT("SRT", "srt", "application/x-subrip"),
    ASS("ASS", "ass", "text/plain"),
    VTT("VTT", "vtt", "text/vtt"),
    JSON("JSON", "json", "application/json"),
}

internal data class SubtitleExportCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translatedText: String? = null,
)

internal data class SubtitleExportDocument(
    val format: SubtitleExportFormat,
    val fileName: String,
    val content: String,
    val cueCount: Int,
)

/**
 * Pure subtitle export encoder. It normalizes cue ordering and line endings, then produces
 * standards-oriented SRT, ASS and WebVTT or a BiliGlass JSON envelope accepted by SubtitleParser.
 */
internal object SubtitleExportEncoder {
    fun encode(
        cues: List<SubtitleCue>,
        format: SubtitleExportFormat,
        translatedCues: List<SubtitleCue>? = null,
        includeTranslations: Boolean = false,
    ): String {
        val prepared = prepareCues(cues, translatedCues, includeTranslations)
        return when (format) {
            SubtitleExportFormat.SRT -> encodeSrt(prepared)
            SubtitleExportFormat.ASS -> encodeAss(prepared)
            SubtitleExportFormat.VTT -> encodeVtt(prepared)
            SubtitleExportFormat.JSON -> encodeJson(prepared, title = null, language = null)
        }
    }

    fun createDocument(
        cues: List<SubtitleCue>,
        format: SubtitleExportFormat,
        translatedCues: List<SubtitleCue>? = null,
        includeTranslations: Boolean = false,
        title: String? = null,
        language: String? = null,
    ): SubtitleExportDocument {
        val prepared = prepareCues(cues, translatedCues, includeTranslations)
        val content = when (format) {
            SubtitleExportFormat.SRT -> encodeSrt(prepared)
            SubtitleExportFormat.ASS -> encodeAss(prepared)
            SubtitleExportFormat.VTT -> encodeVtt(prepared)
            SubtitleExportFormat.JSON -> encodeJson(prepared, title, language)
        }
        return SubtitleExportDocument(
            format = format,
            fileName = fileName(title, language, format),
            content = content,
            cueCount = prepared.size,
        )
    }

    fun prepareCues(
        cues: List<SubtitleCue>,
        translatedCues: List<SubtitleCue>? = null,
        includeTranslations: Boolean = false,
    ): List<SubtitleExportCue> {
        val alignedTranslations = translatedCues?.takeIf { it.size == cues.size }
        val translationByOriginal = mutableMapOf<Triple<Long, Long, String>, String>()
        translatedCues.orEmpty().forEach { cue ->
            val translated = cue.translatedText
                ?.let(::normalizeText)
                ?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            val original = normalizeText(cue.text)
            val originalKey = Triple(cue.startMs, cue.endMs, original)
            if (!translationByOriginal.containsKey(originalKey)) {
                translationByOriginal[originalKey] = translated
            }
        }

        return cues.mapIndexedNotNull { index, cue ->
            if (cue.endMs <= cue.startMs) return@mapIndexedNotNull null
            val original = normalizeText(cue.text)
            if (original.isEmpty()) return@mapIndexedNotNull null
            val translated = if (includeTranslations) {
                val explicit = cue.translatedText
                    ?.let(::normalizeText)
                    ?.takeIf { it.isNotEmpty() }
                val aligned = alignedTranslations
                    ?.getOrNull(index)
                    ?.takeIf {
                        it.startMs == cue.startMs &&
                            it.endMs == cue.endMs &&
                            normalizeText(it.text) == original
                    }
                    ?.translatedText
                    ?.let(::normalizeText)
                    ?.takeIf { it.isNotEmpty() }
                explicit
                    ?: aligned
                    ?: translationByOriginal[Triple(cue.startMs, cue.endMs, original)]
            } else {
                null
            }
            SubtitleExportCue(
                startMs = cue.startMs,
                endMs = cue.endMs,
                text = original,
                translatedText = translated,
            )
        }.sortedWith(
            compareBy<SubtitleExportCue> { it.startMs }.thenBy { it.endMs },
        )
    }

    fun fileName(
        title: String?,
        language: String?,
        format: SubtitleExportFormat,
    ): String {
        val base = sanitizeFilePart(title).ifEmpty { "字幕" }
        val languagePart = sanitizeFilePart(language)
        return if (languagePart.isEmpty()) {
            base + "." + format.extension
        } else {
            base + " - " + languagePart + "." + format.extension
        }
    }

    private fun encodeSrt(cues: List<SubtitleExportCue>): String {
        if (cues.isEmpty()) return ""
        return buildString {
            cues.forEachIndexed { index, cue ->
                if (index > 0) append('\n')
                append(index + 1).append('\n')
                append(clockTimestamp(cue.startMs, ',')).append(" --> ")
                    .append(clockTimestamp(cue.endMs, ',')).append('\n')
                append(renderPlainText(cue)).append('\n')
            }
        }
    }

    private fun encodeVtt(cues: List<SubtitleExportCue>): String = buildString {
        append("WEBVTT\n\n")
        cues.forEachIndexed { index, cue ->
            if (index > 0) append('\n')
            append(clockTimestamp(cue.startMs, '.')).append(" --> ")
                .append(clockTimestamp(cue.endMs, '.')).append('\n')
            append(escapeVttText(renderPlainText(cue))).append('\n')
        }
    }

    private fun encodeAss(cues: List<SubtitleExportCue>): String = buildString {
        append(AssHeader)
        cues.forEach { cue ->
            append("Dialogue: 0,")
                .append(assTimestamp(cue.startMs)).append(',')
                .append(assTimestamp(cue.endMs))
                .append(",Default,,0,0,0,,")
                .append(escapeAssText(renderPlainText(cue)))
                .append('\n')
        }
    }

    private fun encodeJson(
        cues: List<SubtitleExportCue>,
        title: String?,
        language: String?,
    ): String {
        val lines = buildList {
            add("{")
            add("  \"schemaVersion\": 1,")
            add("  \"title\": " + jsonString(title.orEmpty()) + ",")
            add("  \"language\": " + jsonString(language.orEmpty()) + ",")
            if (cues.isEmpty()) {
                add("  \"body\": []")
            } else {
                add("  \"body\": [")
                cues.forEachIndexed { index, cue ->
                    add("    {")
                    add("      \"from\": " + jsonSeconds(cue.startMs) + ",")
                    add("      \"to\": " + jsonSeconds(cue.endMs) + ",")
                    val translated = cue.translatedText
                    if (translated.isNullOrBlank()) {
                        add("      \"content\": " + jsonString(cue.text))
                    } else {
                        add("      \"content\": " + jsonString(cue.text) + ",")
                        add("      \"translatedText\": " + jsonString(translated))
                    }
                    add("    }" + if (index < cues.lastIndex) "," else "")
                }
                add("  ]")
            }
            add("}")
        }
        return lines.joinToString(separator = "\n", postfix = "\n")
    }

    private fun renderPlainText(cue: SubtitleExportCue): String {
        val translated = cue.translatedText?.takeIf { it.isNotBlank() }
        return if (translated == null) cue.text else cue.text + "\n" + translated
    }

    private fun escapeVttText(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeAssText(text: String): String = text
        .replace("\\", "\\\\")
        .replace("{", "\\{")
        .replace("}", "\\}")
        .replace("\n", "\\N")

    private fun normalizeText(raw: String): String = raw
        .removePrefix("\uFEFF")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()

    private fun clockTimestamp(milliseconds: Long, separator: Char): String {
        val safe = milliseconds.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val millis = safe % 1000L
        return hours.toString().padStart(2, '0') + ":" +
            minutes.toString().padStart(2, '0') + ":" +
            seconds.toString().padStart(2, '0') +
            separator + millis.toString().padStart(3, '0')
    }

    private fun assTimestamp(milliseconds: Long): String {
        val centiseconds = milliseconds.coerceAtLeast(0L) / 10L
        val totalSeconds = centiseconds / 100L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val fraction = centiseconds % 100L
        return hours.toString() + ":" +
            minutes.toString().padStart(2, '0') + ":" +
            seconds.toString().padStart(2, '0') + "." +
            fraction.toString().padStart(2, '0')
    }

    private fun jsonSeconds(milliseconds: Long): String {
        val safe = milliseconds.coerceAtLeast(0L)
        return (safe / 1000L).toString() + "." +
            (safe % 1000L).toString().padStart(3, '0')
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (character.code < 0x20) {
                        append("\\u")
                        append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        append(character)
                    }
                }
            }
        }
        append('"')
    }

    private fun sanitizeFilePart(raw: String?): String {
        val mapped = raw.orEmpty()
            .trim()
            .map { character ->
                val invalid = character.code < 0x20 ||
                    character.code == 0x7F ||
                    character in "/\\:*?\"<>|"
                if (invalid) '_' else character
            }
            .joinToString("")
        return mapped
            .replace(Whitespace, " ")
            .trim()
            .trim('.', '_')
            .let(::truncateAtSafeBoundary)
            .trim()
            .trim('.', '_')
    }

    private fun truncateAtSafeBoundary(value: String, limit: Int = 80): String {
        if (value.length <= limit) return value
        var end = limit
        if (value[end - 1].isHighSurrogate() && value[end].isLowSurrogate()) end--
        return value.substring(0, end)
    }

    private val Whitespace = Regex("\\s+")

    private val AssHeader = listOf(
        "[Script Info]",
        "; Exported by BiliGlass",
        "ScriptType: v4.00+",
        "WrapStyle: 0",
        "ScaledBorderAndShadow: yes",
        "PlayResX: 1920",
        "PlayResY: 1080",
        "",
        "[V4+ Styles]",
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
        "Style: Default,Noto Sans CJK SC,56,&H00FFFFFF,&H000000FF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,3,1,2,48,48,42,1",
        "",
        "[Events]",
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
    ).joinToString(separator = "\n", postfix = "\n")
}
