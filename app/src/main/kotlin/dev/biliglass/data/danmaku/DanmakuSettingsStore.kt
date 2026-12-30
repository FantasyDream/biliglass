package dev.biliglass.data.danmaku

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
import java.io.File

@Serializable
data class DanmakuLayoutSettings(
    val density: Float = 1f,
    val opacity: Float = 1f,
    val speed: Float = 1f,
    val fontSizeSp: Float = 16f,
    val strokeWidth: Float = 2f,
    val fontWeight: Int = 700,
    val topFraction: Float = 0.05f,
    val bottomFraction: Float = 0.82f,
    val maxOnScreen: Int = 120,
    val mergeDuplicates: Boolean = true,
    val colorDanmaku: Boolean = true,
    val scrollEnabled: Boolean = true,
    val topEnabled: Boolean = true,
    val bottomEnabled: Boolean = true,
) {
    fun sanitized(): DanmakuLayoutSettings = copy(
        density = density.coerceIn(0.1f, 2f),
        opacity = opacity.coerceIn(0.1f, 1f),
        speed = speed.coerceIn(0.25f, 2.5f),
        fontSizeSp = fontSizeSp.coerceIn(10f, 42f),
        strokeWidth = strokeWidth.coerceIn(0f, 8f),
        fontWeight = fontWeight.coerceIn(100, 900),
        topFraction = topFraction.coerceIn(0f, 0.7f),
        bottomFraction = bottomFraction.coerceIn(topFraction + 0.1f, 1f),
        maxOnScreen = maxOnScreen.coerceIn(10, 400),
    )
}

@Serializable
data class DanmakuFilterSettings(
    val keywords: List<String> = emptyList(),
    val regexRules: List<String> = emptyList(),
    val blockedUserHashes: List<String> = emptyList(),
    val blockedModes: List<Int> = emptyList(),
    val blockedColors: List<Int> = emptyList(),
    val blockUp: Boolean = false,
    val minUserLevel: Int? = null,
    val syncBlocking: Boolean = false,
) {
    fun sanitized(): DanmakuFilterSettings = copy(
        keywords = keywords.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 64 }.distinct().take(256),
        regexRules = regexRules.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 128 }.distinct().take(64),
        blockedUserHashes = blockedUserHashes.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 128 }.distinct().take(256),
        blockedModes = blockedModes.distinct().filter { it in 1..9 },
        blockedColors = blockedColors.distinct().take(64),
        minUserLevel = minUserLevel?.coerceIn(0, 6),
    )
}

@Serializable
data class DanmakuSettings(
    val enabled: Boolean = true,
    val portrait: DanmakuLayoutSettings = DanmakuLayoutSettings(),
    val fullscreen: DanmakuLayoutSettings = DanmakuLayoutSettings(
        density = 1.15f,
        fontSizeSp = 20f,
        speed = 1.1f,
        topFraction = 0.08f,
        bottomFraction = 0.78f,
    ),
    val independentFullscreen: Boolean = true,
    val filters: DanmakuFilterSettings = DanmakuFilterSettings(),
) {
    fun layout(fullscreen: Boolean): DanmakuLayoutSettings =
        if (fullscreen && independentFullscreen) this.fullscreen else portrait

    fun sanitized(): DanmakuSettings = copy(
        portrait = portrait.sanitized(),
        fullscreen = fullscreen.sanitized(),
        filters = filters.sanitized(),
    )
}

object DanmakuRuleValidator {
    fun regexError(raw: String): String? {
        if (raw.isBlank()) return "正则不能为空"
        if (raw.length > 128) return "正则不能超过 128 个字符"
        return runCatching { Regex(raw) }.exceptionOrNull()?.let { "正则语法错误: ${it.message ?: "无效表达式"}" }
    }

    fun keywordError(raw: String): String? = when {
        raw.isBlank() -> "关键词不能为空"
        raw.length > 64 -> "关键词不能超过 64 个字符"
        else -> null
    }
}

/** Independent JSON persistence for danmaku filters and portrait/fullscreen layout values. */
class DanmakuSettingsStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _settings = MutableStateFlow(DanmakuSettings())
    val settings: StateFlow<DanmakuSettings> = _settings.asStateFlow()
    private val syncQueue by lazy { DanmakuBlockSyncQueue(File(file.parentFile, "danmaku-block-sync.json")) }

    suspend fun load(): DanmakuSettings = mutex.withLock {
        val loaded = runCatching {
            if (!file.isFile) DanmakuSettings()
            else json.decodeFromString<DanmakuSettings>(file.readText())
        }.getOrDefault(DanmakuSettings()).sanitized()
        _settings.value = loaded
        loaded
    }

    suspend fun update(transform: (DanmakuSettings) -> DanmakuSettings): DanmakuSettings {
        var previousFilters: DanmakuFilterSettings? = null
        var nextFilters: DanmakuFilterSettings? = null
        var wasSyncEnabled = false
        val next = mutex.withLock {
            val previous = _settings.value
            val computed = transform(previous).sanitized()
            runCatching {
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(json.encodeToString(computed))
                if (!temp.renameTo(file)) {
                    file.writeText(temp.readText())
                    temp.delete()
                }
            }
            previousFilters = previous.filters
            nextFilters = computed.filters
            wasSyncEnabled = previous.filters.syncBlocking
            _settings.value = computed
            computed
        }
        if (next.filters.syncBlocking) {
            try {
                enqueueFilterChanges(
                    previous = previousFilters ?: DanmakuFilterSettings(),
                    next = nextFilters ?: next.filters,
                    wasEnabled = wasSyncEnabled,
                )
            } catch (_: Throwable) {
            }
        }
        return next
    }

    suspend fun addKeyword(raw: String): Boolean {
        if (DanmakuRuleValidator.keywordError(raw) != null) return false
        update { it.copy(filters = it.filters.copy(keywords = (it.filters.keywords + raw.trim()).distinct())) }
        return true
    }

    suspend fun addRegex(raw: String): Boolean {
        if (DanmakuRuleValidator.regexError(raw) != null) return false
        update { it.copy(filters = it.filters.copy(regexRules = (it.filters.regexRules + raw.trim()).distinct())) }
        return true
    }

    suspend fun blockUserHash(hash: String) {
        if (hash.isBlank()) return
        update {
            it.copy(
                filters = it.filters.copy(
                    blockedUserHashes = (it.filters.blockedUserHashes + hash.trim()).distinct(),
                ),
            )
        }
    }

    suspend fun removeKeyword(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        update { it.copy(filters = it.filters.copy(keywords = it.filters.keywords - value)) }
    }

    suspend fun removeRegex(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        update { it.copy(filters = it.filters.copy(regexRules = it.filters.regexRules - value)) }
    }

    suspend fun unblockUserHash(hash: String) {
        val value = hash.trim()
        if (value.isEmpty()) return
        update { it.copy(filters = it.filters.copy(blockedUserHashes = it.filters.blockedUserHashes - value)) }
    }

    private suspend fun enqueueFilterChanges(
        previous: DanmakuFilterSettings,
        next: DanmakuFilterSettings,
        wasEnabled: Boolean,
    ) {
        suspend fun diff(kind: String, oldValues: List<String>, newValues: List<String>) {
            val oldSet = oldValues.toSet()
            val newSet = newValues.toSet()
            if (!wasEnabled) {
                for (value in newValues) syncQueue.enqueue(kind, value, add = true)
                return
            }
            for (value in newSet - oldSet) syncQueue.enqueue(kind, value, add = true)
            for (value in oldSet - newSet) syncQueue.enqueue(kind, value, add = false)
        }
        diff("keyword", previous.keywords, next.keywords)
        diff("regex", previous.regexRules, next.regexRules)
        diff("user", previous.blockedUserHashes, next.blockedUserHashes)
    }

    companion object {
        fun create(context: Context): DanmakuSettingsStore =
            DanmakuSettingsStore(File(context.filesDir, "playback/danmaku-settings.json"))

        fun queueFile(context: Context): File =
            File(File(context.filesDir, "playback"), "danmaku-block-sync.json")
    }
}
