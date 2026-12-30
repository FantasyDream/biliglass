package dev.biliglass.feature.live

import dev.biliglass.data.live.LiveChatFilter
import dev.biliglass.data.live.LiveMessageType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LiveSettingsData(
    val blockedKeywords: List<String> = emptyList(),
    val blockedUids: List<Long> = emptyList(),
    val blockedTypes: List<String> = emptyList(),
    val superChatOpacity: Float = 0.86f,
    val superChatScale: Float = 1f,
    val superChatWidthFraction: Float = 0.42f,
    val fullScreenSuperChatEnabled: Boolean = true,
    val preferredQn: Int? = null,
    val preferredProtocol: String? = null,
    val preferredFormat: String? = null,
    val preferredCodec: String? = null,
    val videoFit: String = LiveVideoFit.Auto.storageKey,
    val mirrorHorizontal: Boolean = false,
    val danmakuOverlayEnabled: Boolean = true,
    val danmakuOpacity: Float = 0.88f,
    val danmakuFontScale: Float = 1f,
    val gestureBrightnessEnabled: Boolean = true,
    val gestureVolumeEnabled: Boolean = true,
    val centerFullscreenGestureEnabled: Boolean = true,
    val audioOnly: Boolean = false,
) {
    val videoFitMode: LiveVideoFit
        get() = LiveVideoFit.fromKey(videoFit)

    fun toChatFilter(): LiveChatFilter = LiveChatFilter(
        keywords = blockedKeywords.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        blockedUids = blockedUids.toSet(),
        blockedTypes = blockedTypes.mapNotNull { key ->
            LiveMessageType.entries.firstOrNull { it.name == key }
        }.toSet(),
    )
}

/** Independent live-room settings stored as JSON under the app's private files directory. */
class LiveSettingsStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(readInitial())
    val state: StateFlow<LiveSettingsData> = _state.asStateFlow()

    suspend fun update(transform: (LiveSettingsData) -> LiveSettingsData): LiveSettingsData =
        mutex.withLock {
            val next = normalize(transform(_state.value))
            writeAtomic(next)
            _state.value = next
            next
        }

    suspend fun addBlockedKeyword(keyword: String): LiveSettingsData {
        val value = keyword.trim()
        if (value.isEmpty()) return _state.value
        return update { current ->
            if (current.blockedKeywords.any { it.equals(value, ignoreCase = true) }) {
                current
            } else {
                current.copy(blockedKeywords = current.blockedKeywords + value)
            }
        }
    }

    suspend fun removeBlockedKeyword(keyword: String): LiveSettingsData =
        update { current ->
            current.copy(
                blockedKeywords = current.blockedKeywords.filterNot { it.equals(keyword, ignoreCase = true) },
            )
        }

    suspend fun blockUser(uid: Long): LiveSettingsData {
        if (uid <= 0L) return _state.value
        return update { current ->
            if (uid in current.blockedUids) current else current.copy(blockedUids = current.blockedUids + uid)
        }
    }

    suspend fun unblockUser(uid: Long): LiveSettingsData =
        update { current -> current.copy(blockedUids = current.blockedUids.filterNot { it == uid }) }

    suspend fun toggleBlockedType(type: LiveMessageType): LiveSettingsData =
        update { current ->
            val key = type.name
            val next = if (key in current.blockedTypes) {
                current.blockedTypes.filterNot { it == key }
            } else {
                current.blockedTypes + key
            }
            current.copy(blockedTypes = next)
        }

    suspend fun updateSuperChat(
        opacity: Float = _state.value.superChatOpacity,
        scale: Float = _state.value.superChatScale,
        widthFraction: Float = _state.value.superChatWidthFraction,
        fullScreenEnabled: Boolean = _state.value.fullScreenSuperChatEnabled,
    ): LiveSettingsData = update { current ->
        current.copy(
            superChatOpacity = opacity,
            superChatScale = scale,
            superChatWidthFraction = widthFraction,
            fullScreenSuperChatEnabled = fullScreenEnabled,
        )
    }

    suspend fun updatePlayback(
        preferredQn: Int? = _state.value.preferredQn,
        preferredProtocol: String? = _state.value.preferredProtocol,
        preferredFormat: String? = _state.value.preferredFormat,
        preferredCodec: String? = _state.value.preferredCodec,
        videoFit: String = _state.value.videoFit,
        mirrorHorizontal: Boolean = _state.value.mirrorHorizontal,
        danmakuOverlayEnabled: Boolean = _state.value.danmakuOverlayEnabled,
        danmakuOpacity: Float = _state.value.danmakuOpacity,
        danmakuFontScale: Float = _state.value.danmakuFontScale,
        gestureBrightnessEnabled: Boolean = _state.value.gestureBrightnessEnabled,
        gestureVolumeEnabled: Boolean = _state.value.gestureVolumeEnabled,
        centerFullscreenGestureEnabled: Boolean = _state.value.centerFullscreenGestureEnabled,
        audioOnly: Boolean = _state.value.audioOnly,
    ): LiveSettingsData = update { current ->
        current.copy(
            preferredQn = preferredQn,
            preferredProtocol = preferredProtocol,
            preferredFormat = preferredFormat,
            preferredCodec = preferredCodec,
            videoFit = videoFit,
            mirrorHorizontal = mirrorHorizontal,
            danmakuOverlayEnabled = danmakuOverlayEnabled,
            danmakuOpacity = danmakuOpacity,
            danmakuFontScale = danmakuFontScale,
            gestureBrightnessEnabled = gestureBrightnessEnabled,
            gestureVolumeEnabled = gestureVolumeEnabled,
            centerFullscreenGestureEnabled = centerFullscreenGestureEnabled,
            audioOnly = audioOnly,
        )
    }

    private fun normalize(data: LiveSettingsData): LiveSettingsData = data.copy(
        blockedKeywords = data.blockedKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        blockedUids = data.blockedUids.filter { it > 0L }.distinct(),
        blockedTypes = data.blockedTypes.distinct(),
        superChatOpacity = data.superChatOpacity.coerceIn(0.25f, 1f),
        superChatScale = data.superChatScale.coerceIn(0.7f, 1.6f),
        superChatWidthFraction = data.superChatWidthFraction.coerceIn(0.25f, 0.8f),
        preferredQn = data.preferredQn?.takeIf { it > 0 },
        preferredProtocol = data.preferredProtocol?.trim()?.takeIf { it.isNotEmpty() },
        preferredFormat = data.preferredFormat?.trim()?.takeIf { it.isNotEmpty() },
        preferredCodec = data.preferredCodec?.trim()?.takeIf { it.isNotEmpty() },
        videoFit = LiveVideoFit.fromKey(data.videoFit).storageKey,
        danmakuOpacity = data.danmakuOpacity.coerceIn(0.2f, 1f),
        danmakuFontScale = data.danmakuFontScale.coerceIn(0.7f, 1.5f),
    )

    private fun readInitial(): LiveSettingsData {
        if (!file.exists()) return LiveSettingsData()
        return runCatching {
            json.decodeFromString(LiveSettingsData.serializer(), file.readText())
        }.getOrDefault(LiveSettingsData()).let(::normalize)
    }

    private suspend fun writeAtomic(data: LiveSettingsData) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(data))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace live settings")
            }
        }
    }
}
