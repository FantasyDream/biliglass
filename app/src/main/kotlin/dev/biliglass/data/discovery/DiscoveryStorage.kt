package dev.biliglass.data.discovery

import android.content.Context
import dev.biliglass.data.feed.FeedItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** JSON-backed filter settings shared by discovery pages and the remote feed source. */
class FilterSettingsRepository(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val mutex = Mutex()
    private val _config = MutableStateFlow(DiscoveryFilter())
    val config: StateFlow<DiscoveryFilter> = _config.asStateFlow()
    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    fun loadSync(): DiscoveryFilter {
        val loaded = runCatching {
            if (file.isFile) json.decodeFromString<DiscoveryFilter>(file.readText()) else DiscoveryFilter()
        }.getOrElse {
            _loadError.value = "过滤配置读取失败，已使用默认值"
            DiscoveryFilter()
        }.sanitized()
        _config.value = loaded
        DiscoveryRuntime.updateFilter(loaded)
        return loaded
    }

    suspend fun load(): DiscoveryFilter = mutex.withLock {
        val loaded = runCatching {
            if (file.isFile) json.decodeFromString<DiscoveryFilter>(file.readText()) else DiscoveryFilter()
        }.getOrElse {
            _loadError.value = "过滤配置读取失败，已使用默认值"
            DiscoveryFilter()
        }.sanitized()
        _config.value = loaded
        _loadError.value = null
        DiscoveryRuntime.updateFilter(loaded)
        loaded
    }

    suspend fun save(filter: DiscoveryFilter): Result<DiscoveryFilter> = mutex.withLock {
        val next = filter.sanitized()
        runCatching { persist(next) }.fold(
            onSuccess = {
                _config.value = next
                _loadError.value = null
                DiscoveryRuntime.updateFilter(next)
                Result.success(next)
            },
            onFailure = { error ->
                _loadError.value = "保存失败：${error.message ?: "无法写入本地文件"}"
                Result.failure(error)
            },
        )
    }

    suspend fun reset(): Result<DiscoveryFilter> = save(DiscoveryFilter())

    private fun persist(value: DiscoveryFilter) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(value))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }
}

/** Local negative feedback entries: not-interested items and blocked uploaders. */
class FeedbackRepository(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(NegativeFeedbackState())
    val state: StateFlow<NegativeFeedbackState> = _state.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun loadSync(): NegativeFeedbackState {
        val loaded = runCatching {
            if (file.isFile) json.decodeFromString<NegativeFeedbackState>(file.readText()) else NegativeFeedbackState()
        }.getOrDefault(NegativeFeedbackState()).sanitized()
        _state.value = loaded
        DiscoveryRuntime.updateFeedback(loaded)
        return loaded
    }

    suspend fun load(): NegativeFeedbackState = mutex.withLock {
        val loaded = runCatching {
            if (file.isFile) json.decodeFromString<NegativeFeedbackState>(file.readText()) else NegativeFeedbackState()
        }.getOrDefault(NegativeFeedbackState()).sanitized()
        _state.value = loaded
        DiscoveryRuntime.updateFeedback(loaded)
        loaded
    }

    suspend fun markNotInterested(item: FeedItem): Result<NegativeFeedbackState> = update { current ->
        current.copy(
            hiddenBvids = item.bvid?.takeIf { it.isNotBlank() }?.let { current.hiddenBvids + it } ?: current.hiddenBvids,
            hiddenAids = item.aid?.takeIf { it > 0L }?.let { current.hiddenAids + it } ?: current.hiddenAids,
            hiddenCvids = item.cvid?.takeIf { it > 0L }?.let { current.hiddenCvids + it } ?: current.hiddenCvids,
            hiddenRoomIds = item.roomId?.takeIf { it > 0L }?.let { current.hiddenRoomIds + it } ?: current.hiddenRoomIds,
            hiddenSeasonIds = item.seasonId?.takeIf { it > 0L }?.let { current.hiddenSeasonIds + it }
                ?: current.hiddenSeasonIds,
        )
    }

    suspend fun blockOwner(item: FeedItem): Result<NegativeFeedbackState> = update { current ->
        val mid = item.ownerMid
        val name = item.ownerName.trim()
        current.copy(
            blockedOwnerMids = if (mid != null && mid > 0L) current.blockedOwnerMids + mid else current.blockedOwnerMids,
            blockedOwnerNames = if (mid == null || mid <= 0L) {
                if (name.isNotEmpty() && name !in GenericOwnerNames) {
                    current.blockedOwnerNames + name
                } else {
                    current.blockedOwnerNames
                }
            } else {
                current.blockedOwnerNames
            },
        )
    }

    suspend fun clear(): Result<NegativeFeedbackState> = update { NegativeFeedbackState() }

    private suspend fun update(
        transform: (NegativeFeedbackState) -> NegativeFeedbackState,
    ): Result<NegativeFeedbackState> = mutex.withLock {
        val next = transform(_state.value).sanitized()
        runCatching { persist(next) }.fold(
            onSuccess = {
                _state.value = next
                _error.value = null
                DiscoveryRuntime.updateFeedback(next)
                Result.success(next)
            },
            onFailure = { error ->
                _error.value = "负反馈保存失败：${error.message ?: "无法写入本地文件"}"
                Result.failure(error)
            },
        )
    }

    private fun persist(value: NegativeFeedbackState) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(value))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }
}

class DiscoveryStorage private constructor(
    val filterRepository: FilterSettingsRepository,
    val feedbackRepository: FeedbackRepository,
) {
    companion object {
        @Volatile
        private var instance: DiscoveryStorage? = null

        fun get(context: Context): DiscoveryStorage {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val app = context.applicationContext
                val directory = File(app.filesDir, "discovery")
                val created = createForDirectory(directory)
                instance = created
                return created
            }
        }

        fun createForDirectory(directory: File): DiscoveryStorage {
            val filter = FilterSettingsRepository(File(directory, "filter_settings.json"))
            val feedback = FeedbackRepository(File(directory, "negative_feedback.json"))
            // PreferencesStore is the production source of truth for filters. Loading the legacy
            // JSON here would overwrite a newer DataStore value (for example banRegex) on first use.
            feedback.loadSync()
            return DiscoveryStorage(filter, feedback)
        }
    }
}

private val GenericOwnerNames = setOf("未知 UP 主", "未知UP主", "未知主播", "UP 主", "用户", "专栏", "番剧", "影视")
