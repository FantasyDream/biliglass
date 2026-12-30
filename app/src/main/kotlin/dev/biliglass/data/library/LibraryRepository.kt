package dev.biliglass.data.library

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionSnapshot
import dev.biliglass.data.settings.BiliAppSign
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Account-partitioned library repository: history, watch later, favorites, subscriptions, local
 * my-comments snapshots and coin/exp activity logs. Writes go through ApiClient.write with a
 * WriteOutcome and never replay automatically.
 */
class LibraryRepository(
    private val api: ApiClient,
    private val accountStore: AccountStore,
    cacheDir: File? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    httpClients: HttpClients? = null,
) {
    private val cache: LibraryCache? = cacheDir?.let { LibraryCache(it) }
    private val replyStore: LocalReplyStore? = cacheDir?.let { LocalReplyStore(it, clock = clock) }
    private val wbi: WbiSigner? = httpClients?.let { clients ->
        val navUrl = clients.environment.apiBaseUrl.resolve("x/web-interface/nav")?.toString()
        navUrl?.let { WbiSigner(clients, navUrl = it) }
    }

    private fun snapshot(role: AccountRole): SessionSnapshot = accountStore.snapshot(role)

    /** History reads/writes fall back to Main when the record role is anonymous (Accounts.history). */
    private fun historyRole(role: AccountRole): AccountRole {
        if (role != AccountRole.History) return role
        if (snapshot(AccountRole.History).isAuthenticated) return AccountRole.History
        return if (snapshot(AccountRole.Main).isAuthenticated) AccountRole.Main else AccountRole.History
    }

    private fun ownerKey(role: AccountRole): String =
        snapshot(role).accountId?.let { "user_$it" } ?: "anonymous"

    private fun loginRequired(message: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.LoginExpired(message = message, diagnosticId = "login-required"),
        layer = FailureLayer.Business,
        diagnostic = "login-required",
    )

    private fun rejected(message: String, diagnostic: String = "login-required"): WriteOutcome<Nothing> =
        WriteOutcome.Rejected(
            error = DomainError.LoginExpired(message = message, diagnosticId = diagnostic),
            layer = FailureLayer.Business,
        )

    private fun rejectedBusiness(message: String, diagnostic: String): WriteOutcome<Nothing> =
        WriteOutcome.Rejected(
            error = DomainError.BusinessRejected(message = message, diagnosticId = diagnostic),
            layer = FailureLayer.Business,
        )

    private fun csrfOrRejected(role: AccountRole): Pair<String, WriteOutcome<Nothing>?> {
        val snap = snapshot(role)
        if (!snap.isAuthenticated) return "" to rejected("请先登录", "login-required")
        val csrf = snap.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
            ?: return "" to rejected("当前登录缺少 bili_jct，请重新登录或导入 Cookie", "csrf-missing")
        return csrf to null
    }

    private fun cacheableFailure(failure: ApiResult.Failure): Boolean = when (failure.error) {
        is DomainError.Offline,
        is DomainError.Timeout,
        is DomainError.ProtocolFailure,
        is DomainError.RateLimited,
        -> true
        else -> false
    }

    private suspend fun <T> readCache(role: AccountRole, key: String, serializer: KSerializer<T>): T? =
        cache?.read(ownerKey(role), key, serializer)

    private suspend fun <T> writeCache(role: AccountRole, key: String, serializer: KSerializer<T>, value: T) {
        cache?.write(ownerKey(role), key, serializer, value)
    }

    private suspend fun <T> withCacheFallback(
        result: ApiResult<T>,
        role: AccountRole,
        key: String,
        serializer: KSerializer<T>,
        saveOnSuccess: Boolean,
    ): ApiResult<T> = when (result) {
        is ApiResult.Success -> {
            if (saveOnSuccess) writeCache(role, key, serializer, result.value)
            result
        }
        is ApiResult.Failure -> {
            if (cacheableFailure(result)) {
                val cached = readCache(role, key, serializer)
                if (cached != null) ApiResult.Success(cached) else result
            } else {
                result
            }
        }
    }

    // ---------------------------- History ----------------------------

    suspend fun loadHistory(
        cursor: HistoryCursor? = null,
        role: AccountRole = AccountRole.History,
        pageSize: Int = 20,
        type: String = "all",
    ): ApiResult<HistoryPage> {
        val effective = historyRole(role)
        if (!snapshot(effective).isAuthenticated) return loginRequired("登录后查看历史记录")
        val firstPage = cursor == null
        val cleanType = type.trim().ifBlank { "all" }
        val result = fetchHistoryPage(cursor, effective, pageSize, cleanType)
        if (!firstPage) return result
        val cacheKey = if (cleanType == "all") CacheKeyHistory else "history_$cleanType"
        return withCacheFallback(result, effective, cacheKey, HistoryPage.serializer(), saveOnSuccess = true)
    }

    private suspend fun fetchHistoryPage(
        cursor: HistoryCursor?,
        role: AccountRole,
        pageSize: Int,
        type: String = "all",
    ): ApiResult<HistoryPage> = api.getEnvelope(
        role = role,
        path = "/x/web-interface/history/cursor",
        query = mapOf(
            "type" to type,
            "ps" to pageSize.coerceIn(1, 40).toString(),
            "max" to (cursor?.max ?: 0L).toString(),
            "view_at" to (cursor?.viewAt ?: 0L).toString(),
        ),
        queryKey = "history:$type:${cursor?.encode() ?: "first"}",
    ).mapContract(LibraryMappers::parseHistoryPage)

    suspend fun loadHistoryPauseStatus(role: AccountRole = AccountRole.History): ApiResult<Boolean> {
        val effective = historyRole(role)
        if (!snapshot(effective).isAuthenticated) return loginRequired("登录后查看历史暂停状态")
        return withCacheFallback(
            result = fetchHistoryPause(effective),
            role = effective,
            key = CacheKeyHistoryPause,
            serializer = Boolean.serializer(),
            saveOnSuccess = true,
        )
    }

    private suspend fun fetchHistoryPause(role: AccountRole): ApiResult<Boolean> =
        api.getEnvelope(
            role = role,
            path = "/x/v2/history/shadow",
            query = mapOf("jsonp" to "jsonp"),
            queryKey = "history-pause",
        ).mapContract { envelope ->
            parseBooleanElement(envelope.data) ?: throw dev.biliglass.data.contract.ContractParseException("历史暂停状态解析失败")
        }

    suspend fun setHistoryPause(
        paused: Boolean,
        role: AccountRole = AccountRole.History,
    ): WriteOutcome<Boolean> {
        val effective = historyRole(role)
        val (csrf, rejectedOutcome) = csrfOrRejected(effective)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = effective,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/shadow/set",
            form = mapOf(
                "switch" to paused.toString(),
                "jsonp" to "jsonp",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(paused) },
            statusQuery = {
                when (val check = fetchHistoryPause(effective)) {
                    is ApiResult.Success -> if (check.value == paused) {
                        WriteOutcome.Confirmed(paused)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("历史暂停状态未变更", "history-pause-unconfirmed"),
                            "history-pause-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "history-pause-check-failed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            writeCache(effective, CacheKeyHistoryPause, Boolean.serializer(), outcome.value)
        }
        return outcome
    }

    suspend fun deleteHistory(kids: List<String>, role: AccountRole = AccountRole.History): WriteOutcome<Unit> {
        val cleaned = kids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isEmpty()) return rejectedBusiness("没有选择要删除的历史记录", "history-empty-selection")
        val effective = historyRole(role)
        val (csrf, rejectedOutcome) = csrfOrRejected(effective)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = effective,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/delete",
            form = mapOf(
                "kid" to cleaned.joinToString(","),
                "jsonp" to "jsonp",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                var cursor: HistoryCursor? = null
                var complete = false
                var found = false
                var pages = 0
                var failure: ApiResult.Failure? = null
                while (pages < MaxStatusCheckPages) {
                    when (val check = fetchHistoryPage(cursor, effective, 40)) {
                        is ApiResult.Success -> {
                            val page = check.value
                            if (page.items.any { it.deleteKey in cleaned || it.kid in cleaned }) {
                                found = true
                                break
                            }
                            if (!page.hasMore) {
                                complete = true
                                break
                            }
                            if (page.cursor == cursor) break
                            cursor = page.cursor
                            pages++
                        }
                        is ApiResult.Failure -> {
                            failure = check
                            break
                        }
                    }
                }
                when {
                    failure != null -> WriteOutcome.Uncertain(
                        failure.error,
                        failure.diagnostic ?: "history-delete-check-failed",
                    )
                    found -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("历史记录仍存在", "history-delete-unconfirmed"),
                        "history-delete-unconfirmed",
                    )
                    complete -> WriteOutcome.Confirmed(Unit)
                    else -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("历史记录较多，删除结果尚未确认", "history-delete-unconfirmed"),
                        "history-delete-unconfirmed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            val cached = readCache(effective, CacheKeyHistory, HistoryPage.serializer())
            if (cached != null) {
                writeCache(
                    effective,
                    CacheKeyHistory,
                    HistoryPage.serializer(),
                    cached.copy(items = cached.items.filterNot { it.deleteKey in cleaned || it.kid in cleaned }),
                )
            }
        }
        return outcome
    }

    suspend fun deleteHistoryEntry(entry: HistoryEntry, role: AccountRole = AccountRole.History): WriteOutcome<Unit> =
        deleteHistory(listOf(entry.deleteKey), role)

    suspend fun clearHistory(role: AccountRole = AccountRole.History): WriteOutcome<Unit> {
        val effective = historyRole(role)
        val (csrf, rejectedOutcome) = csrfOrRejected(effective)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = effective,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/clear",
            form = mapOf("jsonp" to "jsonp", "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                var cursor: HistoryCursor? = null
                var complete = false
                var remains = false
                var pages = 0
                var failure: ApiResult.Failure? = null
                while (pages < MaxStatusCheckPages) {
                    when (val check = fetchHistoryPage(cursor, effective, 40)) {
                        is ApiResult.Success -> {
                            val page = check.value
                            if (page.items.isNotEmpty()) {
                                remains = true
                                break
                            }
                            if (!page.hasMore) {
                                complete = true
                                break
                            }
                            if (page.cursor == cursor) break
                            cursor = page.cursor
                            pages++
                        }
                        is ApiResult.Failure -> {
                            failure = check
                            break
                        }
                    }
                }
                when {
                    failure != null -> WriteOutcome.Uncertain(
                        failure.error,
                        failure.diagnostic ?: "history-clear-check-failed",
                    )
                    remains -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("历史记录尚未清空", "history-clear-unconfirmed"),
                        "history-clear-unconfirmed",
                    )
                    complete -> WriteOutcome.Confirmed(Unit)
                    else -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("历史记录较多，清空结果尚未确认", "history-clear-unconfirmed"),
                        "history-clear-unconfirmed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            writeCache(effective, CacheKeyHistory, HistoryPage.serializer(), HistoryPage())
        }
        return outcome
    }

    /**
     * Reports playback progress with the heartbeat/history role. Explicitly anonymous History does
     * not fall back to Main, so incognito playback never reports as the main account.
     */
    suspend fun reportHistoryHeartbeat(
        aid: Long? = null,
        bvid: String? = null,
        cid: Long? = null,
        progressSeconds: Long,
        epid: Long? = null,
        seasonId: Long? = null,
        videoType: Int = 3,
        historyPaused: Boolean = false,
        role: AccountRole = AccountRole.History,
    ): ApiResult<Unit> {
        if (historyPaused) return ApiResult.Success(Unit)
        if (cid == null || cid <= 0L) return contractFailure("缺少播放分集", "heartbeat-missing-cid")
        val snap = snapshot(role)
        if (!snap.isAuthenticated) return ApiResult.Success(Unit)
        val csrf = snap.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
            ?: return ApiResult.Failure(
                error = DomainError.LoginExpired("当前登录缺少 bili_jct，无法上报历史", "heartbeat-missing-csrf"),
                layer = FailureLayer.Business,
                diagnostic = "heartbeat-missing-csrf",
            )
        val form = buildMap {
            if (videoType == 10) {
                aid?.takeIf { it > 0L }?.let { put("aid", it.toString()) }
            } else if (!bvid.isNullOrBlank()) {
                put("bvid", bvid.trim())
            } else {
                aid?.takeIf { it > 0L }?.let { put("aid", it.toString()) }
            }
            put("cid", cid.toString())
            epid?.takeIf { it > 0L }?.let { put("epid", it.toString()) }
            seasonId?.takeIf { it > 0L }?.let { put("sid", it.toString()) }
            put("type", videoType.toString())
            put("played_time", progressSeconds.coerceAtLeast(-1L).toString())
            put("csrf", csrf)
        }
        return when (
            val result = api.postForm(
                role = role,
                path = "/x/click-interface/web/heartbeat",
                form = form,
                queryKey = "history-heartbeat",
                readOnly = false,
            )
        ) {
            is ApiResult.Success -> ApiResult.Success(Unit, httpStatus = result.httpStatus)
            is ApiResult.Failure -> result
        }
    }

    suspend fun reportHistoryView(oid: Long, type: Int = 1, role: AccountRole = AccountRole.History): ApiResult<Unit> {
        if (oid <= 0L) return contractFailure("缺少历史对象", "history-report-missing-oid")
        val snap = snapshot(role)
        if (!snap.isAuthenticated) return ApiResult.Success(Unit)
        val csrf = snap.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
            ?: return ApiResult.Failure(
                error = DomainError.LoginExpired("当前登录缺少 bili_jct，无法上报历史", "history-report-missing-csrf"),
                layer = FailureLayer.Business,
                diagnostic = "history-report-missing-csrf",
            )
        return when (
            val result = api.postForm(
                role = role,
                path = "/x/v2/history/report",
                form = mapOf("aid" to oid.toString(), "type" to type.toString(), "csrf" to csrf),
                queryKey = "history-report",
                readOnly = false,
            )
        ) {
            is ApiResult.Success -> ApiResult.Success(Unit, httpStatus = result.httpStatus)
            is ApiResult.Failure -> result
        }
    }

    // ---------------------------- Later ----------------------------

    suspend fun loadLater(
        page: Int = 1,
        keyword: String = "",
        ascending: Boolean = false,
        role: AccountRole = AccountRole.Main,
        pageSize: Int = 20,
        viewed: Int = 0,
    ): ApiResult<LaterPage> {
        if (!snapshot(role).isAuthenticated) return loginRequired("登录后查看稍后再看")
        val result = fetchLaterPage(page, keyword, ascending, role, pageSize, viewed)
        if (page != 1 || keyword.isNotBlank() || ascending) return result
        val cacheKey = if (viewed == 0) CacheKeyLater else "later_viewed_$viewed"
        return withCacheFallback(result, role, cacheKey, LaterPage.serializer(), saveOnSuccess = true)
    }

    private suspend fun fetchLaterPage(
        page: Int,
        keyword: String,
        ascending: Boolean,
        role: AccountRole,
        pageSize: Int,
        viewed: Int = 0,
    ): ApiResult<LaterPage> {
        val params = mapOf(
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 40).toString(),
            "viewed" to viewed.coerceAtLeast(0).toString(),
            "key" to keyword.trim(),
            "asc" to ascending.toString(),
            "need_split" to "true",
            "web_location" to "333.881",
        )
        val query = wbi?.signOrOriginal(params) ?: params
        return api.getEnvelope(
            role = role,
            path = "/x/v2/history/toview/web",
            query = query,
            queryKey = "later:$page:$keyword:$ascending:$viewed",
        ).mapContract { envelope -> LibraryMappers.parseLaterPage(envelope, page, pageSize) }
    }

    suspend fun addToLater(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if ((aid == null || aid <= 0L) && bvid.isNullOrBlank()) {
            return rejectedBusiness("缺少视频标识", "later-missing-id")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = buildMap {
            aid?.takeIf { it > 0L }?.let { put("aid", it.toString()) }
            bvid?.takeIf { it.isNotBlank() }?.let { put("bvid", it.trim()) }
            put("csrf", csrf)
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/toview/add",
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val check = laterContains(aid, bvid, role)) {
                    is ApiResult.Success -> if (check.value) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("稍后再看尚未确认添加", "later-add-unconfirmed"),
                            "later-add-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "later-add-check-failed",
                    )
                }
            },
        )
    }

    private suspend fun laterContains(
        aid: Long?,
        bvid: String?,
        role: AccountRole,
    ): ApiResult<Boolean> {
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val result = fetchLaterPage(page, "", false, role, 40, viewed = 0)) {
                is ApiResult.Success -> {
                    val data = result.value
                    val found = data.items.any { item ->
                        (aid != null && item.aid == aid) || (!bvid.isNullOrBlank() && item.bvid == bvid)
                    }
                    if (found) return ApiResult.Success(true)
                    if (!data.hasMore || data.items.isEmpty()) return ApiResult.Success(false)
                    page++
                }
                is ApiResult.Failure -> return result
            }
        }
        return ApiResult.Failure(
            error = DomainError.ProtocolFailure("稍后再看列表较多，状态尚未确认", "later-check-incomplete"),
            layer = FailureLayer.Protocol,
            diagnostic = "later-check-incomplete",
        )
    }

    suspend fun isInLater(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Boolean> {
        if (!snapshot(role).isAuthenticated) return loginRequired("登录后查看稍后再看")
        if ((aid == null || aid <= 0L) && bvid.isNullOrBlank()) return contractFailure("缺少视频标识", "later-missing-id")
        return laterContains(aid, bvid, role)
    }

    suspend fun removeFromLater(aids: List<Long>, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        val cleaned = aids.filter { it > 0L }.distinct()
        if (cleaned.isEmpty()) return rejectedBusiness("没有选择要移除的视频", "later-empty-selection")
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/toview/v2/dels",
            form = mapOf(
                "resources" to cleaned.joinToString(","),
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                var page = 1
                var complete = false
                var found = false
                var failure: ApiResult.Failure? = null
                while (page <= MaxStatusCheckPages) {
                    when (val check = fetchLaterPage(page, "", false, role, 40, viewed = 0)) {
                        is ApiResult.Success -> {
                            val data = check.value
                            if (data.items.any { it.aid in cleaned }) {
                                found = true
                                break
                            }
                            if (!data.hasMore || data.items.isEmpty()) {
                                complete = true
                                break
                            }
                            page++
                        }
                        is ApiResult.Failure -> {
                            failure = check
                            break
                        }
                    }
                }
                when {
                    failure != null -> WriteOutcome.Uncertain(
                        failure.error,
                        failure.diagnostic ?: "later-remove-check-failed",
                    )
                    found -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("稍后再看仍包含所选视频", "later-remove-unconfirmed"),
                        "later-remove-unconfirmed",
                    )
                    complete -> WriteOutcome.Confirmed(Unit)
                    else -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("稍后再看列表较多，移除结果尚未确认", "later-remove-unconfirmed"),
                        "later-remove-unconfirmed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            listOf(CacheKeyLater, "later_viewed_2").forEach { key ->
                val cached = readCache(role, key, LaterPage.serializer())
                if (cached != null) {
                    val remaining = cached.items.filterNot { it.aid in cleaned }
                    val removedCount = cached.items.size - remaining.size
                    writeCache(
                        role,
                        key,
                        LaterPage.serializer(),
                        cached.copy(
                            items = remaining,
                            count = (cached.count - removedCount).coerceAtLeast(0),
                        ),
                    )
                }
            }
        }
        return outcome
    }

    /** Removes one watch-later item, resolving aid from bvid when the caller only has the bvid. */
    suspend fun removeFromLaterVideo(
        aid: Long? = null,
        bvid: String? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val resolved = aid?.takeIf { it > 0L } ?: run {
            val videoId = bvid?.trim()?.takeIf { it.isNotBlank() }
                ?: return rejectedBusiness("缺少视频标识", "later-missing-id")
            when (
                val result = api.getEnvelope(
                    role = role,
                    path = "/x/web-interface/view",
                    query = mapOf("bvid" to videoId),
                    queryKey = "later-resolve-aid:$videoId",
                ).mapContract { envelope ->
                    val data = envelope.data as? JsonObject
                        ?: throw dev.biliglass.data.contract.ContractParseException("缺少视频数据")
                    data["aid"].asExactLong()?.takeIf { it > 0L }
                        ?: throw dev.biliglass.data.contract.ContractParseException("缺少 aid")
                }
            ) {
                is ApiResult.Success -> result.value
                is ApiResult.Failure -> return WriteOutcome.Rejected(result.error, result.layer)
            }
        }
        return removeFromLater(listOf(resolved), role)
    }

    suspend fun clearLater(cleanType: Int? = null, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = buildMap {
            put("csrf", csrf)
            cleanType?.let { put("clean_type", it.toString()) }
        }
        val outcome = api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/toview/clear",
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                var page = 1
                var complete = false
                var targetedRemain = false
                var failure: ApiResult.Failure? = null
                while (page <= MaxStatusCheckPages) {
                    when (val check = fetchLaterPage(page, "", false, role, 40, viewed = 0)) {
                        is ApiResult.Success -> {
                            val data = check.value
                            val matching = when (cleanType) {
                                null -> data.items.isNotEmpty()
                                1 -> data.items.any { isInvalidLater(it) }
                                2 -> data.items.any { isViewedLater(it) }
                                else -> data.items.isNotEmpty()
                            }
                            if (matching) {
                                targetedRemain = true
                                break
                            }
                            if (!data.hasMore || data.items.isEmpty()) {
                                complete = true
                                break
                            }
                            page++
                        }
                        is ApiResult.Failure -> {
                            failure = check
                            break
                        }
                    }
                }
                when {
                    failure != null -> WriteOutcome.Uncertain(
                        failure.error,
                        failure.diagnostic ?: "later-clear-check-failed",
                    )
                    targetedRemain -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("稍后再看尚未清理完成", "later-clear-unconfirmed"),
                        "later-clear-unconfirmed",
                    )
                    complete -> WriteOutcome.Confirmed(Unit)
                    else -> WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("稍后再看列表较多，清理结果尚未确认", "later-clear-unconfirmed"),
                        "later-clear-unconfirmed",
                    )
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            when (cleanType) {
                null -> {
                    writeCache(role, CacheKeyLater, LaterPage.serializer(), LaterPage())
                    writeCache(role, "later_viewed_2", LaterPage.serializer(), LaterPage())
                }
                else -> {
                    val predicate: (LaterEntry) -> Boolean = when (cleanType) {
                        1 -> { entry -> isInvalidLater(entry) }
                        2 -> { entry -> isViewedLater(entry) }
                        else -> { _ -> false }
                    }
                    listOf(CacheKeyLater, "later_viewed_2").forEach { key ->
                        val cached = readCache(role, key, LaterPage.serializer())
                        if (cached != null) {
                            writeCache(
                                role,
                                key,
                                LaterPage.serializer(),
                                cached.copy(items = cached.items.filterNot(predicate)),
                            )
                        }
                    }
                }
            }
        }
        return outcome
    }

    suspend fun copyLaterToFavorites(
        resources: String,
        targetMediaId: Long,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (resources.isBlank() || targetMediaId <= 0L) {
            return rejectedBusiness("缺少要复制的内容或目标收藏夹", "later-copy-invalid")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val mid = snapshot(role).accountId
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/toview/copy",
            form = buildMap {
                put("tar_media_id", targetMediaId.toString())
                put("resources", resources)
                put("platform", "web")
                mid?.let { put("mid", it.toString()) }
                put("csrf", csrf)
            },
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                val keys = resources.split(',', '\n')
                    .mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0L } }
                    .distinct()
                    .map { id -> "$id:2" }
                if (keys.isEmpty()) {
                    WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("稍后再看复制结果尚未确认", "later-copy-unconfirmed"),
                        "later-copy-unconfirmed",
                    )
                } else {
                    when (val check = favContainsAllResources(targetMediaId, keys, role)) {
                        is ApiResult.Success -> if (check.value) {
                            WriteOutcome.Confirmed(Unit)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("稍后再看尚未完全复制到收藏夹", "later-copy-unconfirmed"),
                                "later-copy-unconfirmed",
                            )
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            check.error,
                            check.diagnostic ?: "later-copy-check-failed",
                        )
                    }
                }
            },
        )
    }

    /**
     * Moves watch-later resources into a favorite folder. PiliPlus does not send `mid` or
     * `src_media_id` for this path; the source items disappear from watch-later after success.
     */
    suspend fun moveLaterToFavorites(
        resources: String,
        targetMediaId: Long,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (resources.isBlank() || targetMediaId <= 0L) {
            return rejectedBusiness("缺少要移动的内容或目标收藏夹", "later-move-invalid")
        }
        val aids = resources.split(',', '\n')
            .mapNotNull { it.trim().toLongOrNull()?.takeIf { id -> id > 0L } }
            .distinct()
        if (aids.isEmpty()) return rejectedBusiness("缺少要移动的视频标识", "later-move-invalid")
        val keys = aids.map { "$it:2" }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val outcome = api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/history/toview/move",
            form = mapOf(
                "tar_media_id" to targetMediaId.toString(),
                "resources" to aids.joinToString(","),
                "platform" to "web",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val remaining = laterPresentAids(aids, role)) {
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        remaining.error,
                        remaining.diagnostic ?: "later-move-check-failed",
                    )
                    is ApiResult.Success -> when (val target = favPresentKeys(targetMediaId, keys, role)) {
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            target.error,
                            target.diagnostic ?: "later-move-check-failed",
                        )
                        is ApiResult.Success -> {
                            val remainingIds = remaining.value
                            val targetKeys = target.value
                            when {
                                remainingIds == null || targetKeys == null -> WriteOutcome.Uncertain(
                                    DomainError.ProtocolFailure(
                                        "列表内容较多，稍后再看移动结果尚未确认",
                                        "later-move-unconfirmed",
                                    ),
                                    "later-move-unconfirmed",
                                )
                                remainingIds.isEmpty() && targetKeys.size == keys.size ->
                                    WriteOutcome.Confirmed(Unit)
                                remainingIds.size < aids.size || targetKeys.isNotEmpty() -> WriteOutcome.Uncertain(
                                    DomainError.ProtocolFailure(
                                        "移动部分完成：稍后再看已移出 ${aids.size - remainingIds.size} 项，目标收藏夹确认 ${targetKeys.size} 项",
                                        "later-move-partial",
                                    ),
                                    "later-move-partial",
                                )
                                else -> WriteOutcome.Uncertain(
                                    DomainError.ProtocolFailure("稍后再看移动结果尚未确认", "later-move-unconfirmed"),
                                    "later-move-unconfirmed",
                                )
                            }
                        }
                    }
                }
            },
        )
        if (outcome is WriteOutcome.Confirmed) {
            val moved = aids.toSet()
            listOf(CacheKeyLater, "later_viewed_2").forEach { key ->
                val cached = readCache(role, key, LaterPage.serializer())
                if (cached != null) {
                    val remaining = cached.items.filterNot { it.aid in moved }
                    val removedCount = cached.items.size - remaining.size
                    writeCache(
                        role,
                        key,
                        LaterPage.serializer(),
                        cached.copy(
                            items = remaining,
                            count = (cached.count - removedCount).coerceAtLeast(0),
                        ),
                    )
                }
            }
        }
        return outcome
    }

    private suspend fun laterPresentAids(aids: List<Long>, role: AccountRole): ApiResult<Set<Long>?> {
        if (aids.isEmpty()) return ApiResult.Success(emptySet())
        val wanted = aids.toSet()
        val found = mutableSetOf<Long>()
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val check = fetchLaterPage(page, "", false, role, 40, viewed = 0)) {
                is ApiResult.Success -> {
                    found += check.value.items.map { it.aid }.filter { it in wanted }
                    if (!check.value.hasMore || check.value.items.isEmpty()) {
                        return ApiResult.Success(found)
                    }
                    page++
                }
                is ApiResult.Failure -> return check
            }
        }
        return ApiResult.Success(null)
    }

    // ---------------------------- Favorites ----------------------------

    suspend fun loadFavFolders(rid: Long? = null, role: AccountRole = AccountRole.Main): ApiResult<List<FavFolder>> {
        val snap = snapshot(role)
        val mid = snap.accountId ?: return loginRequired("登录后查看收藏夹")
        val query = buildMap {
            put("up_mid", mid.toString())
            put("type", "2")
            rid?.takeIf { it > 0L }?.let { put("rid", it.toString()) }
        }
        val result = api.getEnvelope(
            role = role,
            path = "/x/v3/fav/folder/created/list-all",
            query = query,
            queryKey = "fav-folders:$rid",
        ).mapContract(LibraryMappers::parseFavFolders)
        if (rid != null) return result
        return when (result) {
            is ApiResult.Success -> {
                writeCache(role, CacheKeyFavFolders, FavFolderListSerializer, result.value)
                result
            }
            is ApiResult.Failure -> {
                if (cacheableFailure(result)) {
                    val cached = readCache(role, CacheKeyFavFolders, FavFolderListSerializer)
                    if (cached != null) ApiResult.Success(cached) else result
                } else {
                    result
                }
            }
        }
    }

    suspend fun loadCreatedFavFolders(role: AccountRole = AccountRole.Main): ApiResult<List<FavFolder>> {
        val snap = snapshot(role)
        val mid = snap.accountId ?: return loginRequired("登录后查看收藏夹")
        val collected = LinkedHashMap<Long, FavFolder>()
        var page = 1
        val pageSize = 50
        while (page <= 10) {
            val result = api.getEnvelope(
                role = role,
                path = "/x/v3/fav/folder/created/list",
                query = mapOf(
                    "up_mid" to mid.toString(),
                    "pn" to page.toString(),
                    "ps" to pageSize.toString(),
                    "platform" to "web",
                ),
                queryKey = "fav-folders-created:$mid:$page",
            ).mapContract(LibraryMappers::parseFavFolderListPage)
            when (result) {
                is ApiResult.Success -> {
                    val (items, hasMore) = result.value
                    items.forEach { folder -> collected[folder.id] = folder }
                    if (!hasMore || items.size < pageSize) break
                    page++
                }
                is ApiResult.Failure -> {
                    if (collected.isNotEmpty()) break
                    return loadFavFolders(rid = null, role = role)
                }
            }
        }
        if (collected.isEmpty()) {
            return loadFavFolders(rid = null, role = role)
        }
        val list = collected.values.toList()
        writeCache(role, CacheKeyFavFolders, FavFolderListSerializer, list)
        return ApiResult.Success(list)
    }

    suspend fun loadFavContent(
        mediaId: Long,
        page: Int = 1,
        keyword: String = "",
        order: String = "mtime",
        role: AccountRole = AccountRole.Main,
        pageSize: Int = 20,
    ): ApiResult<FavContentPage> {
        if (!snapshot(role).isAuthenticated) return loginRequired("登录后查看收藏夹内容")
        if (mediaId <= 0L) return contractFailure("缺少收藏夹 ID", "fav-missing-media-id")
        val result = fetchFavContent(mediaId, page, keyword, order, role, pageSize)
        if (page != 1 || keyword.isNotBlank() || order != "mtime") return result
        return withCacheFallback(
            result,
            role,
            "fav_content_$mediaId",
            FavContentPage.serializer(),
            saveOnSuccess = true,
        )
    }

    private suspend fun fetchFavContent(
        mediaId: Long,
        page: Int,
        keyword: String,
        order: String,
        role: AccountRole,
        pageSize: Int,
    ): ApiResult<FavContentPage> = api.getEnvelope(
        role = role,
        path = "/x/v3/fav/resource/list",
        query = mapOf(
            "media_id" to mediaId.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 40).toString(),
            "keyword" to keyword.trim(),
            "order" to order,
            "type" to "0",
            "tid" to "0",
            "platform" to "web",
        ),
        queryKey = "fav-content:$mediaId:$page:$keyword:$order",
    ).mapContract { envelope -> LibraryMappers.parseFavContentPage(envelope, page) }

    suspend fun loadFavFolderInfo(mediaId: Long, role: AccountRole = AccountRole.Main): ApiResult<FavFolder> {
        if (!snapshot(role).isAuthenticated) return loginRequired("登录后查看收藏夹信息")
        return api.getEnvelope(
            role = role,
            path = "/x/v3/fav/folder/info",
            query = mapOf("media_id" to mediaId.toString()),
            queryKey = "fav-folder-info:$mediaId",
        ).mapContract { envelope ->
            LibraryMappers.parseFavFolderInfo(envelope)
                ?: throw dev.biliglass.data.contract.ContractParseException("缺少收藏夹信息")
        }
    }

    suspend fun createFavFolder(
        title: String,
        intro: String = "",
        isPublic: Boolean = true,
        cover: String = "",
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Long> {
        val cleanTitle = title.trim()
        val cleanIntro = intro.trim()
        val cleanCover = cover.trim()
        if (cleanTitle.isEmpty()) return rejectedBusiness("收藏夹名称不能为空", "fav-title-empty")
        if (cleanTitle.length > 20) return rejectedBusiness("收藏夹名称不能超过 20 个字", "fav-title-too-long")
        if (cleanIntro.length > 200) return rejectedBusiness("收藏夹简介不能超过 200 个字", "fav-intro-too-long")
        if (!isValidFolderCover(cleanCover)) {
            return rejectedBusiness("封面地址需以 http://、https:// 或 // 开头", "fav-cover-invalid")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/folder/add",
            form = mapOf(
                "title" to cleanTitle,
                "intro" to cleanIntro,
                "privacy" to if (isPublic) "0" else "1",
                "cover" to cleanCover,
                "csrf" to csrf,
            ),
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val id = data?.get("id").asExactLong() ?: data?.get("media_id").asExactLong() ?: 0L
                if (id > 0L) {
                    ApiResult.Success(id)
                } else {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure("新建收藏夹响应缺少 ID", "fav-create-missing-id"),
                        layer = FailureLayer.Protocol,
                        diagnostic = "fav-create-missing-id",
                    )
                }
            },
            statusQuery = {
                when (val folders = loadFavFolders(rid = null, role = role)) {
                    is ApiResult.Success -> {
                        val match = folders.value.firstOrNull { it.title == cleanTitle }
                        if (match != null) {
                            WriteOutcome.Confirmed(match.id)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("新建收藏夹尚未确认", "fav-create-unconfirmed"),
                                "fav-create-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        folders.error,
                        folders.diagnostic ?: "fav-create-check-failed",
                    )
                }
            },
        )
    }

    suspend fun editFavFolder(
        mediaId: Long,
        title: String,
        intro: String = "",
        isPublic: Boolean = true,
        cover: String = "",
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val cleanTitle = title.trim()
        val cleanIntro = intro.trim()
        val cleanCover = cover.trim()
        if (mediaId <= 0L) return rejectedBusiness("缺少收藏夹 ID", "fav-missing-media-id")
        if (cleanTitle.isEmpty()) return rejectedBusiness("收藏夹名称不能为空", "fav-title-empty")
        if (cleanTitle.length > 20) return rejectedBusiness("收藏夹名称不能超过 20 个字", "fav-title-too-long")
        if (cleanIntro.length > 200) return rejectedBusiness("收藏夹简介不能超过 200 个字", "fav-intro-too-long")
        if (!isValidFolderCover(cleanCover)) {
            return rejectedBusiness("封面地址需以 http://、https:// 或 // 开头", "fav-cover-invalid")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/folder/edit",
            form = mapOf(
                "media_id" to mediaId.toString(),
                "title" to cleanTitle,
                "intro" to cleanIntro,
                "privacy" to if (isPublic) "0" else "1",
                "cover" to cleanCover,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val info = loadFavFolderInfo(mediaId, role)) {
                    is ApiResult.Success -> if (info.value.title == cleanTitle) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("收藏夹名称尚未更新", "fav-edit-unconfirmed"),
                            "fav-edit-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        info.error,
                        info.diagnostic ?: "fav-edit-check-failed",
                    )
                }
            },
        )
    }

    suspend fun deleteFavFolder(
        mediaIds: List<Long>,
        folders: List<FavFolder> = emptyList(),
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val ids = mediaIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return rejectedBusiness("没有选择要删除的收藏夹", "fav-delete-empty")
        if (folders.any { it.id in ids && it.isDefault }) {
            return rejectedBusiness("默认收藏夹不可删除", "fav-delete-default")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/folder/del",
            form = mapOf(
                "media_ids" to ids.joinToString(","),
                "platform" to "web",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val remaining = loadFavFolders(rid = null, role = role)) {
                    is ApiResult.Success -> if (remaining.value.none { it.id in ids }) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("收藏夹仍存在", "fav-delete-unconfirmed"),
                            "fav-delete-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        remaining.error,
                        remaining.diagnostic ?: "fav-delete-check-failed",
                    )
                }
            },
        )
    }

    suspend fun dealFavResources(
        resources: List<String>,
        addMediaIds: List<Long> = emptyList(),
        removeMediaIds: List<Long> = emptyList(),
        sourceMediaId: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val keys = resources.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return rejectedBusiness("缺少收藏内容", "fav-resource-empty")
        if (addMediaIds.isEmpty() && removeMediaIds.isEmpty()) {
            return rejectedBusiness("缺少目标收藏夹", "fav-media-id-empty")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/resource/batch-deal",
            form = mapOf(
                "resources" to keys.joinToString(","),
                "add_media_ids" to addMediaIds.filter { it > 0L }.distinct().joinToString(","),
                "del_media_ids" to removeMediaIds.filter { it > 0L }.distinct().joinToString(","),
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                val folderId = sourceMediaId?.takeIf { it > 0L }
                if (folderId == null) {
                    WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("收藏状态尚未确认", "fav-deal-unconfirmed"),
                        "fav-deal-unconfirmed",
                    )
                } else if (addMediaIds.isNotEmpty() && removeMediaIds.isEmpty()) {
                    when (val all = favContainsAllResources(folderId, keys, role)) {
                        is ApiResult.Success -> if (all.value) {
                            WriteOutcome.Confirmed(Unit)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏内容尚未完全确认", "fav-deal-unconfirmed"),
                                "fav-deal-unconfirmed",
                            )
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            all.error,
                            all.diagnostic ?: "fav-deal-check-failed",
                        )
                    }
                } else {
                    when (val present = favPresentKeys(folderId, keys, role)) {
                        is ApiResult.Success -> when {
                            present.value == null -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏内容较多，收藏状态尚未确认", "fav-deal-unconfirmed"),
                                "fav-deal-unconfirmed",
                            )
                            present.value.isEmpty() -> WriteOutcome.Confirmed(Unit)
                            present.value.size < keys.size -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure(
                                    "部分收藏内容仍未移除（剩余 ${present.value.size} 项）",
                                    "fav-deal-partial",
                                ),
                                "fav-deal-partial",
                            )
                            else -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏内容仍存在", "fav-deal-unconfirmed"),
                                "fav-deal-unconfirmed",
                            )
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            present.error,
                            present.diagnostic ?: "fav-deal-check-failed",
                        )
                    }
                }
            },
        )
    }

    suspend fun removeFavResources(
        mediaId: Long,
        resources: List<String>,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> = dealFavResources(
        resources = resources,
        removeMediaIds = listOf(mediaId),
        sourceMediaId = mediaId,
        role = role,
    )

    suspend fun moveFavResources(
        srcMediaId: Long,
        targetMediaId: Long,
        resources: List<String>,
        isCopy: Boolean = false,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        val keys = resources.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return rejectedBusiness("没有选择要移动的内容", "fav-move-empty")
        if (srcMediaId <= 0L || targetMediaId <= 0L) {
            return rejectedBusiness("缺少源收藏夹或目标收藏夹", "fav-move-media-id")
        }
        if (!isCopy && srcMediaId == targetMediaId) {
            return rejectedBusiness("目标收藏夹与当前收藏夹相同", "fav-move-same-folder")
        }
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val path = if (isCopy) "/x/v3/fav/resource/copy" else "/x/v3/fav/resource/move"
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = path,
            form = mapOf(
                "src_media_id" to srcMediaId.toString(),
                "tar_media_id" to targetMediaId.toString(),
                "resources" to keys.joinToString(","),
                "platform" to "web",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                if (isCopy) {
                    when (val target = favPresentKeys(targetMediaId, keys, role)) {
                        is ApiResult.Success -> when {
                            target.value == null -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏夹内容较多，复制结果尚未确认", "fav-copy-unconfirmed"),
                                "fav-copy-unconfirmed",
                            )
                            target.value.size == keys.size -> WriteOutcome.Confirmed(Unit)
                            target.value.isNotEmpty() -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure(
                                    "部分内容已复制（${target.value.size}/${keys.size} 项）",
                                    "fav-copy-partial",
                                ),
                                "fav-copy-partial",
                            )
                            else -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("复制结果尚未确认", "fav-copy-unconfirmed"),
                                "fav-copy-unconfirmed",
                            )
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            target.error,
                            target.diagnostic ?: "fav-copy-check-failed",
                        )
                    }
                } else {
                    when (val source = favPresentKeys(srcMediaId, keys, role)) {
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            source.error,
                            source.diagnostic ?: "fav-move-check-failed",
                        )
                        is ApiResult.Success -> when (val target = favPresentKeys(targetMediaId, keys, role)) {
                            is ApiResult.Failure -> WriteOutcome.Uncertain(
                                target.error,
                                target.diagnostic ?: "fav-move-check-failed",
                            )
                            is ApiResult.Success -> {
                                val sourceKeys = source.value
                                val targetKeys = target.value
                                if (sourceKeys == null || targetKeys == null) {
                                    WriteOutcome.Uncertain(
                                        DomainError.ProtocolFailure("收藏夹内容较多，移动结果尚未确认", "fav-move-unconfirmed"),
                                        "fav-move-unconfirmed",
                                    )
                                } else {
                                    val moved = (keys.size - sourceKeys.size).coerceAtLeast(0)
                                    when {
                                        sourceKeys.isEmpty() && targetKeys.size == keys.size ->
                                            WriteOutcome.Confirmed(Unit)
                                        moved > 0 || targetKeys.isNotEmpty() -> WriteOutcome.Uncertain(
                                            DomainError.ProtocolFailure(
                                                "移动部分完成：已移出 $moved 项，目标收藏夹确认 ${targetKeys.size} 项",
                                                "fav-move-partial",
                                            ),
                                            "fav-move-partial",
                                        )
                                        else -> WriteOutcome.Uncertain(
                                            DomainError.ProtocolFailure("移动后源收藏夹仍包含所选内容", "fav-move-unconfirmed"),
                                            "fav-move-unconfirmed",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    /** Persists the custom folder order used by Bilibili's /x/v3/fav/folder/sort endpoint. */
    suspend fun sortFavFolders(folderIds: List<Long>, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        val ids = folderIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return rejectedBusiness("缺少收藏夹排序列表", "fav-folder-sort-empty")
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = BiliAppSign.sign(
            mapOf("sort" to ids.joinToString(","), "csrf" to csrf),
        )
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/folder/sort",
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val folders = loadFavFolders(rid = null, role = role)) {
                    is ApiResult.Success -> {
                        val currentIds = folders.value.map { it.id }.filter { it in ids }
                        val expectedIds = ids.filter { it in currentIds }
                        if (currentIds == expectedIds) {
                            WriteOutcome.Confirmed(Unit)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏夹排序尚未确认", "fav-folder-sort-unconfirmed"),
                                "fav-folder-sort-unconfirmed",
                            )
                        }
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        folders.error,
                        folders.diagnostic ?: "fav-folder-sort-check-failed",
                    )
                }
            },
        )
    }

    /** Saves custom favorite-content ordering; operations use Bilibili's neighbor:item format. */
    suspend fun sortFavResources(
        mediaId: Long,
        operations: List<String>,
        expectedOrder: List<String>? = null,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (mediaId <= 0L) return rejectedBusiness("缺少收藏夹 ID", "fav-missing-media-id")
        val cleaned = operations.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return rejectedBusiness("没有排序变更", "fav-sort-empty")
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val form = BiliAppSign.sign(
            mapOf(
                "media_id" to mediaId.toString(),
                "sort" to cleaned.joinToString(","),
                "csrf" to csrf,
            ),
        )
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/resource/sort",
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = expectedOrder?.takeIf { it.isNotEmpty() }?.let { expected ->
                {
                    when (val keys = favResourceKeys(mediaId, role)) {
                        is ApiResult.Success -> when {
                            keys.value == null -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏内容较多，排序结果尚未确认", "fav-sort-unconfirmed"),
                                "fav-sort-unconfirmed",
                            )
                            keys.value == expected -> WriteOutcome.Confirmed(Unit)
                            else -> WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("收藏内容排序尚未确认", "fav-sort-unconfirmed"),
                                "fav-sort-unconfirmed",
                            )
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            keys.error,
                            keys.diagnostic ?: "fav-sort-check-failed",
                        )
                    }
                }
            },
        )
    }

    private suspend fun favResourceKeys(
        mediaId: Long,
        role: AccountRole,
    ): ApiResult<List<String>?> {
        val keys = mutableListOf<String>()
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val result = fetchFavContent(mediaId, page, "", "mtime", role, 40)) {
                is ApiResult.Success -> {
                    keys += result.value.items.map { it.resourceKey }
                    if (!result.value.hasMore || result.value.items.isEmpty()) {
                        return ApiResult.Success(keys)
                    }
                    page++
                }
                is ApiResult.Failure -> return result
            }
        }
        return ApiResult.Success(null)
    }

    private suspend fun favPresentKeys(
        mediaId: Long,
        keys: List<String>,
        role: AccountRole,
    ): ApiResult<Set<String>?> {
        if (keys.isEmpty()) return ApiResult.Success(emptySet())
        val wanted = keys.toSet()
        val found = mutableSetOf<String>()
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val result = fetchFavContent(mediaId, page, "", "mtime", role, 40)) {
                is ApiResult.Success -> {
                    found += result.value.items.map { it.resourceKey }.filter { it in wanted }
                    if (found.size == wanted.size) return ApiResult.Success(found)
                    if (!result.value.hasMore || result.value.items.isEmpty()) {
                        return ApiResult.Success(found)
                    }
                    page++
                }
                is ApiResult.Failure -> return result
            }
        }
        return ApiResult.Success(null)
    }

    private suspend fun favContainsAllResources(
        mediaId: Long,
        keys: List<String>,
        role: AccountRole,
    ): ApiResult<Boolean> {
        if (keys.isEmpty()) return ApiResult.Success(false)
        val wanted = keys.toSet()
        val found = mutableSetOf<String>()
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val result = fetchFavContent(mediaId, page, "", "mtime", role, 40)) {
                is ApiResult.Success -> {
                    found += result.value.items.map { it.resourceKey }.filter { it in wanted }
                    if (found.size == wanted.size) return ApiResult.Success(true)
                    if (!result.value.hasMore || result.value.items.isEmpty()) return ApiResult.Success(false)
                    page++
                }
                is ApiResult.Failure -> return result
            }
        }
        return incompleteCheck("fav-check-incomplete")
    }

    suspend fun cleanInvalidFavResources(mediaId: Long, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        if (mediaId <= 0L) return rejectedBusiness("缺少收藏夹 ID", "fav-missing-media-id")
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v3/fav/resource/clean",
            form = mapOf("media_id" to mediaId.toString(), "platform" to "web", "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                var page = 1
                var foundInvalid = false
                var complete = false
                var failure: ApiResult.Failure? = null
                while (page <= MaxStatusCheckPages) {
                    when (val result = fetchFavContent(mediaId, page, "", "mtime", role, 40)) {
                        is ApiResult.Success -> {
                            if (result.value.items.any { it.invalid }) {
                                foundInvalid = true
                                break
                            }
                            if (!result.value.hasMore || result.value.items.isEmpty()) {
                                complete = true
                                break
                            }
                            page++
                        }
                        is ApiResult.Failure -> {
                            failure = result
                            break
                        }
                    }
                }
                if (failure != null) {
                    WriteOutcome.Uncertain(failure.error, failure.diagnostic ?: "fav-clean-check-failed")
                } else if (foundInvalid) {
                    WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("失效内容尚未清理完成", "fav-clean-unconfirmed"),
                        "fav-clean-unconfirmed",
                    )
                } else if (complete) {
                    WriteOutcome.Confirmed(Unit)
                } else {
                    WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure("收藏夹内容较多，清理结果尚未确认", "fav-clean-unconfirmed"),
                        "fav-clean-unconfirmed",
                    )
                }
            },
        )
    }

    // ---------------------------- Subscriptions ----------------------------

    suspend fun loadSubscriptions(
        kind: SubscriptionKind,
        page: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SubscriptionPage> {
        val snap = snapshot(role)
        val mid = snap.accountId ?: return loginRequired("登录后查看订阅")
        val result = fetchSubscriptions(kind, page, role, mid)
        if (page != 1) return result
        return withCacheFallback(
            result,
            role,
            "subs_${kind.name.lowercase()}",
            SubscriptionPage.serializer(),
            saveOnSuccess = true,
        )
    }

    private suspend fun fetchSubscriptions(
        kind: SubscriptionKind,
        page: Int,
        role: AccountRole,
        mid: Long,
    ): ApiResult<SubscriptionPage> = when (kind) {
        SubscriptionKind.Collection -> api.getEnvelope(
            role = role,
            path = "/x/v3/fav/folder/collected/list",
            query = mapOf(
                "up_mid" to mid.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to "20",
                "platform" to "web",
            ),
            queryKey = "subs:collection:$page",
        ).mapContract { envelope -> LibraryMappers.parseSubscriptions(envelope, kind, page) }
        SubscriptionKind.Bangumi, SubscriptionKind.Cinema -> api.getEnvelope(
            role = role,
            path = "/x/space/bangumi/follow/list",
            query = mapOf(
                "vmid" to mid.toString(),
                "type" to if (kind == SubscriptionKind.Bangumi) "1" else "2",
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to "20",
            ),
            queryKey = "subs:${kind.name.lowercase()}:$page",
        ).mapContract { envelope -> LibraryMappers.parseSubscriptions(envelope, kind, page) }
    }

    suspend fun unsubscribe(entry: SubscriptionEntry, role: AccountRole = AccountRole.Main): WriteOutcome<Unit> {
        if (entry.id <= 0L) return rejectedBusiness("缺少订阅 ID", "sub-invalid-id")
        val (csrf, rejectedOutcome) = csrfOrRejected(role)
        if (rejectedOutcome != null) return rejectedOutcome
        val kind = when {
            entry.kind == "bangumi" -> SubscriptionKind.Bangumi
            entry.kind == "cinema" -> SubscriptionKind.Cinema
            else -> SubscriptionKind.Collection
        }
        val path: String
        val form: Map<String, String>
        when {
            entry.kind == "bangumi" || entry.kind == "cinema" -> {
                path = "/pgc/web/follow/del"
                form = mapOf("season_id" to entry.id.toString(), "csrf" to csrf)
            }
            entry.type == 11 -> {
                path = "/x/v3/fav/folder/unfav"
                form = mapOf("media_id" to entry.id.toString(), "csrf" to csrf)
            }
            else -> {
                path = "/x/v3/fav/season/unfav"
                form = mapOf("platform" to "web", "season_id" to entry.id.toString(), "csrf" to csrf)
            }
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = path,
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                val mid = snapshot(role).accountId
                if (mid == null) {
                    WriteOutcome.Uncertain(
                        DomainError.LoginExpired("订阅状态无法确认", "sub-check-login"),
                        "sub-check-login",
                    )
                } else {
                    when (val check = subscriptionContains(kind, entry.id, role, mid)) {
                        is ApiResult.Success -> if (check.value) {
                            WriteOutcome.Uncertain(
                                DomainError.ProtocolFailure("订阅仍然存在", "sub-cancel-unconfirmed"),
                                "sub-cancel-unconfirmed",
                            )
                        } else {
                            WriteOutcome.Confirmed(Unit)
                        }
                        is ApiResult.Failure -> WriteOutcome.Uncertain(
                            check.error,
                            check.diagnostic ?: "sub-cancel-check-failed",
                        )
                    }
                }
            },
        )
    }

    private suspend fun subscriptionContains(
        kind: SubscriptionKind,
        targetId: Long,
        role: AccountRole,
        mid: Long,
    ): ApiResult<Boolean> {
        var page = 1
        while (page <= MaxStatusCheckPages) {
            when (val result = fetchSubscriptions(kind, page, role, mid)) {
                is ApiResult.Success -> {
                    val data = result.value
                    if (data.items.any { it.id == targetId }) return ApiResult.Success(true)
                    if (!data.hasMore || data.items.isEmpty()) return ApiResult.Success(false)
                    page++
                }
                is ApiResult.Failure -> return result
            }
        }
        return incompleteCheck("sub-check-incomplete")
    }

    suspend fun loadCollectionVideos(
        seasonId: Long,
        page: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<CollectionVideoPage> {
        if (!snapshot(role).isAuthenticated) return loginRequired("登录后查看合集内容")
        if (seasonId <= 0L) return contractFailure("缺少合集 ID", "collection-missing-id")
        return api.getEnvelope(
            role = role,
            path = "/x/space/fav/season/list",
            query = mapOf(
                "season_id" to seasonId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to "20",
            ),
            queryKey = "collection:$seasonId:$page",
        ).mapContract { envelope -> LibraryMappers.parseCollectionVideos(envelope, page) }
    }

    // ---------------------------- My comments (local) ----------------------------

    private fun mainAccountId(): Long? = snapshot(AccountRole.Main).accountId

    suspend fun loadSavedReplies(): List<SavedReply> {
        val store = replyStore ?: return emptyList()
        val accountId = mainAccountId() ?: return emptyList()
        return store.list(accountId)
    }

    suspend fun deleteSavedReply(rpid: Long): List<SavedReply> {
        val store = replyStore ?: return emptyList()
        val accountId = mainAccountId() ?: return emptyList()
        return store.remove(accountId, rpid)
    }

    suspend fun deleteSavedReplies(rpids: Set<Long>): List<SavedReply> {
        val store = replyStore ?: return emptyList()
        val accountId = mainAccountId() ?: return emptyList()
        return store.removeAll(accountId, rpids)
    }

    suspend fun clearSavedReplies() {
        val store = replyStore ?: return
        val accountId = mainAccountId() ?: return
        store.clear(accountId)
    }

    suspend fun exportSavedReplies(): String {
        val store = replyStore ?: return ""
        val accountId = mainAccountId() ?: return ""
        return store.exportJson(accountId)
    }

    suspend fun importSavedReplies(raw: String): ReplyImportResult {
        val store = replyStore ?: return ReplyImportResult.Failure("本地评论存储未配置")
        val accountId = mainAccountId() ?: return ReplyImportResult.Failure("请先登录后再导入评论记录")
        return store.importJson(accountId, raw)
    }

    // ---------------------------- Coin / exp logs ----------------------------

    suspend fun loadCoinLog(role: AccountRole = AccountRole.Main): ApiResult<List<ActivityLogEntry>> =
        loadActivityLog("/x/member/web/coin/log", "coin-log", "登录后查看硬币记录", role)

    suspend fun loadExpLog(role: AccountRole = AccountRole.Main): ApiResult<List<ActivityLogEntry>> =
        loadActivityLog("/x/member/web/exp/log", "exp-log", "登录后查看经验记录", role)

    private suspend fun loadActivityLog(
        path: String,
        key: String,
        loginMessage: String,
        role: AccountRole,
    ): ApiResult<List<ActivityLogEntry>> {
        if (!snapshot(role).isAuthenticated) return loginRequired(loginMessage)
        return api.getEnvelope(
            role = role,
            path = path,
            query = mapOf("jsonp" to "jsonp", "web_location" to "333.33"),
            queryKey = key,
        ).mapContract(LibraryMappers::parseActivityLogs)
    }

    private fun parseBooleanElement(element: JsonElement?): Boolean? {
        if (element == null || element is JsonNull) return null
        return when (element) {
            is JsonPrimitive -> when (element.content.lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
            is JsonObject -> {
                val value = element["switch"] ?: element["status"] ?: element["data"]
                parseBooleanElement(value)
            }
            else -> null
        }
    }

    private fun incompleteCheck(diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.ProtocolFailure("列表内容较多，操作结果尚未确认", diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    private fun isValidFolderCover(cover: String): Boolean =
        cover.isEmpty() || cover.startsWith("http://") || cover.startsWith("https://") || cover.startsWith("//")

    private fun isViewedLater(entry: LaterEntry): Boolean =
        entry.progressSeconds < 0L ||
            (entry.durationSeconds > 0L && entry.progressSeconds >= entry.durationSeconds)

    private fun isInvalidLater(entry: LaterEntry): Boolean =
        entry.title.isBlank() || entry.title.contains("已失效")

    private companion object {
        const val CacheKeyHistory = "history_first"
        const val CacheKeyHistoryPause = "history_pause"
        const val CacheKeyLater = "later_first"
        const val CacheKeyFavFolders = "fav_folders"
        const val MaxStatusCheckPages = 10
    }
}

private val FavFolderListSerializer: KSerializer<List<FavFolder>> =
    kotlinx.serialization.builtins.ListSerializer(FavFolder.serializer())
