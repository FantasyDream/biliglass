package dev.biliglass.feature.video

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

data class AdvancedDanmakuSpec(
    val xFraction: Float,
    val yFraction: Float,
    val durationMs: Long,
    val text: String,
    val colorArgb: Int?,
    val alpha: Float,
    val fontSize: Float,
    val zIndex: Int,
)

/** Parses the JSON payload used by mode-7 advanced danmaku. Malformed payloads are ignored safely. */
object DanmakuAdvancedParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(
        content: String,
        defaultColor: Int,
        defaultFontSize: Float = 25f,
    ): List<AdvancedDanmakuSpec> {
        val element = runCatching { json.parseToJsonElement(content.trim()) }.getOrNull() ?: return emptyList()
        val objects = when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
        return objects.mapNotNull { obj -> parseSpec(obj, defaultColor, defaultFontSize) }
    }

    private fun parseSpec(obj: JsonObject, defaultColor: Int, defaultFontSize: Float): AdvancedDanmakuSpec? {
        val text = string(obj, "text", "content", "msg")?.trim().orEmpty()
        if (text.isEmpty()) return null
        val x = number(obj, "x") ?: 0.5f
        val y = number(obj, "y") ?: 0.5f
        val durationRaw = number(obj, "duration", "dur") ?: 4_000f
        val durationMs = if (durationRaw <= 60f) (durationRaw * 1000f).roundToInt().toLong() else durationRaw.roundToInt().toLong()
        val color = number(obj, "color")?.roundToInt() ?: defaultColor
        val rawAlpha = number(obj, "alpha") ?: 1f
        val alpha = if (rawAlpha > 1f) (rawAlpha / 255f).coerceIn(0f, 1f) else rawAlpha.coerceIn(0f, 1f)
        val fontSize = number(obj, "fontsize", "font_size", "size")?.coerceIn(8f, 72f) ?: defaultFontSize
        return AdvancedDanmakuSpec(
            xFraction = coordinate(x),
            yFraction = coordinate(y),
            durationMs = durationMs.coerceIn(250L, 30_000L),
            text = text,
            colorArgb = color,
            alpha = alpha,
            fontSize = fontSize,
            zIndex = number(obj, "zIndex", "z_index")?.roundToInt() ?: 0,
        )
    }

    private fun coordinate(value: Float): Float = when {
        value.isNaN() -> 0.5f
        value <= 1f -> value.coerceIn(0f, 1f)
        value <= 1000f -> (value / 1000f).coerceIn(0f, 1f)
        else -> value.coerceIn(0f, 1f)
    }

    private fun number(obj: JsonObject, vararg keys: String): Float? = keys.firstNotNullOfOrNull { key ->
        (obj[key] as? JsonPrimitive)?.content?.trim()?.toFloatOrNull()
    }

    private fun string(obj: JsonObject, vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        (obj[key] as? JsonPrimitive)?.content
    }
}
