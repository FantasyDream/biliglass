package dev.biliglass.data.playback

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

@Serializable
data class SubtitleStyleSettings(
    val enabled: Boolean = false,
    val fontSizeSp: Float = 15f,
    val fullscreenFontSizeSp: Float = 19f,
    val fontWeight: Int = 700,
    val strokeWidth: Float = 0f,
    val textOpacity: Float = 1f,
    val backgroundOpacity: Float = 0f,
    val bottomMarginDp: Float = 64f,
    val horizontalMarginDp: Float = 16f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val textColorArgb: Long = 0xFFFFFFFFL,
    val strokeColorArgb: Long = 0xFF000000L,
    val selectedLanguage: String? = null,
    val showTranslation: Boolean = false,
    val translationTargetLanguage: String? = null,
    val styleVersion: Int = CurrentStyleVersion,
) {
    fun sanitized(): SubtitleStyleSettings = copy(
        fontSizeSp = fontSizeSp.coerceIn(10f, 48f),
        fullscreenFontSizeSp = fullscreenFontSizeSp.coerceIn(10f, 64f),
        fontWeight = fontWeight.coerceIn(100, 900),
        strokeWidth = strokeWidth.coerceIn(0f, 8f),
        textOpacity = textOpacity.coerceIn(0f, 1f),
        backgroundOpacity = backgroundOpacity.coerceIn(0f, 1f),
        bottomMarginDp = bottomMarginDp.coerceIn(0f, 240f),
        horizontalMarginDp = horizontalMarginDp.coerceIn(0f, 120f),
        offsetX = offsetX.coerceIn(-0.5f, 0.5f),
        offsetY = offsetY.coerceIn(-0.5f, 0.5f),
        styleVersion = CurrentStyleVersion,
    )

    companion object {
        const val CurrentStyleVersion = 3
    }
}

private fun migrateLegacySubtitleStyle(
    legacy: SubtitleStyleSettings,
    version: Int?,
): SubtitleStyleSettings {
    val defaults = SubtitleStyleSettings()
    val wasLegacyDefault = version == null &&
        legacy.enabled &&
        legacy.fontSizeSp == 18f &&
        legacy.fullscreenFontSizeSp == 22f &&
        legacy.strokeWidth == 2.2f &&
        legacy.backgroundOpacity == 0.55f &&
        legacy.textColorArgb == 0xFFFFFFFFL
    val wasBlackDefault = version == 2 &&
        legacy.enabled &&
        legacy.fontSizeSp == 15f &&
        legacy.fullscreenFontSizeSp == 19f &&
        legacy.strokeWidth == 0f &&
        legacy.backgroundOpacity == 0f &&
        legacy.textColorArgb == 0xFF000000L
    return legacy.copy(
        enabled = if (wasLegacyDefault || wasBlackDefault) defaults.enabled else legacy.enabled,
        fontSizeSp = if (legacy.fontSizeSp == 18f) defaults.fontSizeSp else legacy.fontSizeSp,
        fullscreenFontSizeSp = if (legacy.fullscreenFontSizeSp == 22f) {
            defaults.fullscreenFontSizeSp
        } else {
            legacy.fullscreenFontSizeSp
        },
        strokeWidth = if (legacy.strokeWidth == 2.2f) defaults.strokeWidth else legacy.strokeWidth,
        backgroundOpacity = if (legacy.backgroundOpacity == 0.55f) {
            defaults.backgroundOpacity
        } else {
            legacy.backgroundOpacity
        },
        textColorArgb = if (version == 2 && legacy.textColorArgb == 0xFF000000L) {
            defaults.textColorArgb
        } else {
            legacy.textColorArgb
        },
    )
}

class SubtitleSettingsStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _settings = MutableStateFlow(SubtitleStyleSettings())
    val settings: StateFlow<SubtitleStyleSettings> = _settings.asStateFlow()

    suspend fun load(): SubtitleStyleSettings = mutex.withLock {
        val loaded = runCatching {
            if (!file.isFile) {
                SubtitleStyleSettings()
            } else {
                val raw = file.readText()
                val decoded = json.decodeFromString<SubtitleStyleSettings>(raw)
                val version = styleVersion(raw)
                if (version == null || version < SubtitleStyleSettings.CurrentStyleVersion) {
                    migrateLegacySubtitleStyle(decoded, version)
                } else {
                    decoded
                }
            }
        }.getOrDefault(SubtitleStyleSettings()).sanitized()
        _settings.value = loaded
        loaded
    }

    private fun styleVersion(raw: String): Int? = runCatching {
        json.parseToJsonElement(raw).jsonObject["styleVersion"]?.jsonPrimitive?.intOrNull
    }.getOrNull()

    suspend fun update(transform: (SubtitleStyleSettings) -> SubtitleStyleSettings): SubtitleStyleSettings =
        mutex.withLock {
            val next = transform(_settings.value).sanitized()
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            runCatching {
                temp.writeText(json.encodeToString(next))
                if (!temp.renameTo(file)) {
                    file.writeText(temp.readText())
                    temp.delete()
                }
            }
            _settings.value = next
            next
        }

    companion object {
        fun create(context: Context): SubtitleSettingsStore =
            SubtitleSettingsStore(File(context.filesDir, "playback/subtitle-settings.json"))
    }
}
