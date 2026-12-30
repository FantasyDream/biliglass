package dev.biliglass.data.danmaku

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class DanmakuBlockRemoteRule(
    val id: Int = 0,
    val type: Int,
    val filter: String,
) {
    val kind: String get() = kindFor(type)

    private fun kindFor(type: Int): String = when (type) {
        0 -> "keyword"
        1 -> "regex"
        2 -> "user"
        else -> "keyword"
    }
}

data class DanmakuBlockSyncState(
    val running: Boolean = false,
    val pendingOperations: Int = 0,
    val remoteRules: List<DanmakuBlockRemoteRule> = emptyList(),
    val conflicts: List<DanmakuBlockConflict> = emptyList(),
    val message: String? = null,
    val lastSuccessAtMillis: Long? = null,
)

interface DanmakuBlockRemoteSource {
    suspend fun load(role: AccountRole = AccountRole.Main): ApiResult<List<DanmakuBlockRemoteRule>>
    suspend fun add(kind: String, value: String, role: AccountRole = AccountRole.Main): WriteOutcome<DanmakuBlockRemoteRule>
    suspend fun remove(rule: DanmakuBlockRemoteRule, role: AccountRole = AccountRole.Main): WriteOutcome<Unit>
}

/**
 * Real Bilibili account danmaku-filter endpoints. Write calls use ApiClient.write so an uncertain
 * timeout is never automatically replayed; the queue keeps the operation for an explicit retry.
 */
class BilibiliDanmakuBlockRemoteSource(
    private val api: ApiClient,
    private val csrfProvider: () -> String?,
) : DanmakuBlockRemoteSource {
    override suspend fun load(role: AccountRole): ApiResult<List<DanmakuBlockRemoteRule>> {
        return when (val result = api.getEnvelope(
            role = role,
            path = "/x/dm/filter/user",
            queryKey = "danmaku-filter-user",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parseRemoteRules(result.value), result.httpStatus)
        }
    }

    override suspend fun add(kind: String, value: String, role: AccountRole): WriteOutcome<DanmakuBlockRemoteRule> {
        val csrf = csrfProvider().orEmpty()
        if (csrf.isBlank()) return loginRequired()
        val type = typeFor(kind)
        if (type == null || value.isBlank()) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("屏蔽规则参数无效", "danmaku-block-invalid"),
                FailureLayer.Protocol,
            )
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/dm/filter/user/add",
            form = mapOf(
                "type" to type.toString(),
                "filter" to value.trim(),
                "csrf" to csrf,
            ),
            parse = { envelope -> parseAddedRule(envelope, type, value.trim()) },
        )
    }

    override suspend fun remove(rule: DanmakuBlockRemoteRule, role: AccountRole): WriteOutcome<Unit> {
        val csrf = csrfProvider().orEmpty()
        if (csrf.isBlank()) return loginRequired()
        if (rule.id <= 0) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("缺少云端规则 ID", "danmaku-block-id"),
                FailureLayer.Protocol,
            )
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/dm/filter/user/del",
            form = mapOf("ids" to rule.id.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
        )
    }

    private fun parseRemoteRules(envelope: ApiEnvelope): List<DanmakuBlockRemoteRule> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        val array = data["rule"] as? JsonArray
            ?: data["rules"] as? JsonArray
            ?: JsonArray(emptyList())
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val filter = (obj["filter"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (filter.isEmpty()) return@mapNotNull null
            DanmakuBlockRemoteRule(
                id = (obj["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
                type = (obj["type"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
                filter = filter,
            )
        }
    }

    private fun parseAddedRule(
        envelope: ApiEnvelope,
        type: Int,
        value: String,
    ): ApiResult<DanmakuBlockRemoteRule> {
        val data = envelope.data as? JsonObject
        val id = (data?.get("id") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val filter = (data?.get("filter") as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { value }
        return ApiResult.Success(DanmakuBlockRemoteRule(id = id, type = type, filter = filter))
    }

    private fun typeFor(kind: String): Int? = when (kind.trim().lowercase()) {
        "keyword" -> 0
        "regex" -> 1
        "user", "userhash", "hash" -> 2
        else -> null
    }

    private fun loginRequired(): WriteOutcome.Rejected = WriteOutcome.Rejected(
        DomainError.LoginExpired("请先登录后同步弹幕屏蔽规则", "danmaku-block-login"),
        FailureLayer.Business,
    )
}

/** Pure diff used by both the sync coordinator and conflict UI. */
object DanmakuBlockConflictPolicy {
    fun diff(
        local: DanmakuFilterSettings,
        remoteRules: List<DanmakuBlockRemoteRule>,
    ): List<DanmakuBlockConflict> {
        val remote = remoteRules.groupBy { it.kind }
        fun remoteSet(kind: String) = remote[kind].orEmpty().map { it.filter }.toSet()
        fun conflicts(kind: String, localValues: List<String>): List<DanmakuBlockConflict> {
            val localSet = localValues.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val remoteSet = remoteSet(kind)
            return buildList {
                for (value in localSet - remoteSet) {
                    add(DanmakuBlockConflict(kind, value, "", "仅本地存在，尚未同步到云端"))
                }
                for (value in remoteSet - localSet) {
                    add(DanmakuBlockConflict(kind, "", value, "仅云端存在，尚未加入本地"))
                }
            }
        }
        return conflicts("keyword", local.keywords) +
            conflicts("regex", local.regexRules) +
            conflicts("user", local.blockedUserHashes)
    }

    fun settingsFromRemote(rules: List<DanmakuBlockRemoteRule>): DanmakuFilterSettings = DanmakuFilterSettings(
        keywords = rules.filter { it.type == 0 }.map { it.filter }.distinct(),
        regexRules = rules.filter { it.type == 1 }.map { it.filter }.distinct(),
        blockedUserHashes = rules.filter { it.type == 2 }.map { it.filter }.distinct(),
    )
}

/**
 * Drains the persisted offline queue against a remote source and publishes conflicts for a UI.
 */
class DanmakuBlockSyncCoordinator(
    private val queue: DanmakuBlockSyncQueue,
    private val remoteSource: DanmakuBlockRemoteSource,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(DanmakuBlockSyncState())
    val state: StateFlow<DanmakuBlockSyncState> = _state.asStateFlow()

    suspend fun sync(
        localRules: DanmakuFilterSettings,
        role: AccountRole = AccountRole.Main,
    ): DanmakuBlockSyncState = mutex.withLock {
        _state.value = _state.value.copy(running = true, message = "正在同步弹幕屏蔽规则…")
        val pending = queue.load()
        val initialRemote = when (val result = remoteSource.load(role)) {
            is ApiResult.Failure -> {
                val next = _state.value.copy(
                    running = false,
                    pendingOperations = pending.size,
                    message = result.error.message.ifBlank { "读取云端规则失败" },
                )
                _state.value = next
                return@withLock next
            }
            is ApiResult.Success -> result.value
        }
        val remote = initialRemote.toMutableList()
        val completed = mutableListOf<DanmakuBlockOperation>()
        var warning: String? = null
        for (operation in pending) {
            val existing = remote.firstOrNull {
                it.kind == operation.kind && it.filter == operation.value
            }
            if (operation.add) {
                if (existing != null) {
                    completed.add(operation)
                    continue
                }
                when (val outcome = remoteSource.add(operation.kind, operation.value, role)) {
                    is WriteOutcome.Confirmed -> {
                        remote.add(outcome.value)
                        completed.add(operation)
                    }
                    is WriteOutcome.Rejected -> {
                        warning = outcome.error.message
                        break
                    }
                    is WriteOutcome.Uncertain -> {
                        warning = "同步结果不确定，已保留离线队列，超时不会自动重放"
                        break
                    }
                }
            } else {
                if (existing == null) {
                    completed.add(operation)
                    continue
                }
                when (val outcome = remoteSource.remove(existing, role)) {
                    is WriteOutcome.Confirmed -> {
                        remote.remove(existing)
                        completed.add(operation)
                    }
                    is WriteOutcome.Rejected -> {
                        warning = outcome.error.message
                        break
                    }
                    is WriteOutcome.Uncertain -> {
                        warning = "删除同步结果不确定，已保留离线队列，超时不会自动重放"
                        break
                    }
                }
            }
        }
        if (completed.isNotEmpty()) queue.remove(completed)
        val latest = (remoteSource.load(role) as? ApiResult.Success)?.value ?: remote.toList()
        val remaining = queue.load().size
        val next = DanmakuBlockSyncState(
            running = false,
            pendingOperations = remaining,
            remoteRules = latest,
            conflicts = DanmakuBlockConflictPolicy.diff(localRules, latest),
            message = warning ?: if (remaining == 0) "弹幕屏蔽规则已同步" else "仍有 $remaining 条规则待同步",
            lastSuccessAtMillis = if (warning == null) clock() else _state.value.lastSuccessAtMillis,
        )
        _state.value = next
        next
    }

    suspend fun uploadLocalRule(
        kind: String,
        value: String,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("屏蔽规则不能为空", "danmaku-block-empty"),
                FailureLayer.Protocol,
            )
        }
        return when (val outcome = remoteSource.add(kind, trimmed, role)) {
            is WriteOutcome.Confirmed -> WriteOutcome.Confirmed(Unit)
            is WriteOutcome.Rejected -> outcome
            is WriteOutcome.Uncertain -> outcome
        }
    }
}
