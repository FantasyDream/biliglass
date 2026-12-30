package dev.biliglass.feature.dynamics

import dev.biliglass.data.comments.AntiFraudResult
import dev.biliglass.data.comments.CommentFilter
import dev.biliglass.data.comments.CommentItem
import dev.biliglass.data.comments.CommentQueryState
import dev.biliglass.data.comments.CommentRepository
import dev.biliglass.data.comments.CommentSort
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.feature.video.CommentActionPolicy
import dev.biliglass.feature.video.CommentReaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DynamicReplyThreadState(
    val items: List<CommentItem> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val count: Long = 0L,
    val error: String? = null,
)

data class DynamicCommentsUiState(
    val oid: Long = 0L,
    val type: Int = 0,
    val ownerMid: Long = 0L,
    val items: List<CommentItem> = emptyList(),
    val totalCount: Long = 0L,
    val nextOffset: String? = null,
    val hasMore: Boolean = false,
    val sort: Int = 1,
    val filter: CommentFilter = CommentFilter.All,
    val targetMid: Long? = null,
    val loading: Boolean = false,
    val appending: Boolean = false,
    val initialError: String? = null,
    val appendError: String? = null,
    val inputDisabled: Boolean = false,
    val inputHint: String? = null,
    val actionInFlight: Boolean = false,
    val actionMessage: String? = null,
    val translationNotice: String? = null,
    val antiFraudResult: AntiFraudResult? = null,
    val reactions: Map<Long, CommentReaction> = emptyMap(),
    val translations: Map<Long, String> = emptyMap(),
    val pinnedIds: Set<Long> = emptySet(),
    val replyThreads: Map<Long, DynamicReplyThreadState> = emptyMap(),
)

class DynamicCommentsController(
    private val repository: CommentRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DynamicCommentsUiState())
    val state: StateFlow<DynamicCommentsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private val replyJobs = mutableMapOf<Long, Job>()
    private var generation = 0

    fun bindTarget(oid: Long, type: Int, ownerMid: Long, initialCount: Long) {
        val current = _state.value
        if (current.oid == oid && current.type == type && current.ownerMid == ownerMid &&
            (current.items.isNotEmpty() || current.loading)
        ) {
            if (initialCount > current.totalCount) {
                _state.update { it.copy(totalCount = initialCount) }
            }
            return
        }
        loadJob?.cancel()
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
        if (oid <= 0L || type <= 0) {
            _state.value = DynamicCommentsUiState(
                oid = oid,
                type = type,
                ownerMid = ownerMid,
                totalCount = initialCount,
                inputDisabled = true,
                inputHint = "暂不支持评论",
            )
            return
        }
        _state.value = DynamicCommentsUiState(
            oid = oid,
            type = type,
            ownerMid = ownerMid,
            totalCount = initialCount,
        )
        load(reset = true)
    }

    fun setSort(sort: Int) {
        if (sort == _state.value.sort) return
        _state.update { it.copy(sort = sort) }
        load(reset = true)
    }

    fun setFilter(filter: CommentFilter, targetMid: Long? = _state.value.targetMid) {
        val normalized = targetMid?.takeIf { it > 0L }
        if (filter == _state.value.filter && normalized == _state.value.targetMid) return
        _state.update { it.copy(filter = filter, targetMid = normalized) }
        load(reset = true)
    }

    fun filterByUser(mid: Long) {
        if (mid <= 0L) return
        setFilter(CommentFilter.All, mid)
    }

    fun clearUserFilter() {
        if (_state.value.targetMid == null) return
        setFilter(_state.value.filter, null)
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.appending || !current.hasMore || current.appendError != null) return
        load(reset = false)
    }

    fun retry() {
        load(reset = _state.value.items.isEmpty())
    }

    fun retryAppend() {
        if (_state.value.appending) return
        load(reset = false)
    }

    fun refreshAfterPost(rootRpid: Long? = null) {
        if (rootRpid != null && rootRpid > 0L) {
            loadReplies(rootRpid = rootRpid, append = false, forceReload = true)
        }
        load(reset = true, keepExisting = true)
    }

    private fun load(reset: Boolean, keepExisting: Boolean = false) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0) return
        loadJob?.cancel()
        val gen = ++generation
        val offset = if (reset) null else current.nextOffset
        val sortMode = if (current.sort == 2) CommentSort.Time else CommentSort.Hot
        val query = CommentQueryState(
            oid = current.oid,
            type = current.type,
            sort = sortMode,
            filter = current.filter,
            targetMid = current.targetMid,
        )
        _state.update {
            it.copy(
                loading = reset && !keepExisting,
                appending = !reset,
                initialError = if (reset && !keepExisting) null else it.initialError,
                appendError = if (!reset) null else it.appendError,
                items = if (reset && !keepExisting) emptyList() else it.items,
            )
        }
        loadJob = scope.launch {
            val result = try {
                repository.loadMainFor(query = query, offset = offset, role = AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ApiResult.Failure(
                    error = dev.biliglass.data.common.DomainError.ProtocolFailure(
                        error.message ?: "评论加载失败",
                        "dynamic-comment-error",
                    ),
                    layer = dev.biliglass.data.network.FailureLayer.Protocol,
                    diagnostic = "dynamic-comment-error",
                )
            }
            if (gen != generation) return@launch
            when (result) {
                is ApiResult.Failure -> _state.update {
                    when {
                        keepExisting -> it.copy(
                            loading = false,
                            appending = false,
                            actionMessage = "刷新评论失败：${result.error.message}",
                        )
                        reset -> it.copy(loading = false, initialError = result.error.message)
                        else -> it.copy(appending = false, appendError = result.error.message)
                    }
                }
                is ApiResult.Success -> {
                    val page = result.value
                    val incoming = page.topItems + page.items
                    val merged = if (reset) {
                        incoming.distinctBy { it.rpid }
                    } else {
                        (_state.value.items + incoming).distinctBy { it.rpid }
                    }
                    val seededReactions = buildMap {
                        putAll(_state.value.reactions)
                        incoming.forEach { item ->
                            if (!containsKey(item.rpid) && (item.liked || item.disliked)) {
                                put(item.rpid, CommentReaction(liked = item.liked, disliked = item.disliked))
                            }
                            item.replies.forEach { child ->
                                if (!containsKey(child.rpid) && (child.liked || child.disliked)) {
                                    put(child.rpid, CommentReaction(liked = child.liked, disliked = child.disliked))
                                }
                            }
                        }
                    }
                    val topIds = page.topItems.filter { it.isUpTop }.map { it.rpid }.toSet()
                    _state.update {
                        it.copy(
                            loading = false,
                            appending = false,
                            initialError = null,
                            appendError = null,
                            items = merged,
                            totalCount = maxOf(page.count, merged.size.toLong()),
                            nextOffset = page.nextOffset,
                            hasMore = page.hasMore && page.nextOffset != null,
                            inputDisabled = page.inputDisabled,
                            inputHint = page.inputHint,
                            reactions = seededReactions,
                            pinnedIds = if (reset) topIds else it.pinnedIds + topIds,
                        )
                    }
                }
            }
        }
    }

    fun loadReplies(rootRpid: Long, append: Boolean = false, forceReload: Boolean = false) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0 || rootRpid <= 0L) return
        val existing = current.replyThreads[rootRpid]
        if (append && (existing?.loading == true || existing?.loadingMore == true || existing?.hasMore != true)) return
        if (!append && !forceReload && existing?.loading == true) return
        replyJobs[rootRpid]?.cancel()
        val targetPage = if (append) (existing?.page ?: 0) + 1 else 1
        _state.update { state ->
            val base = state.replyThreads[rootRpid] ?: DynamicReplyThreadState()
            state.copy(
                replyThreads = state.replyThreads + (rootRpid to base.copy(
                    items = if (append) base.items else if (forceReload) emptyList() else base.items,
                    loading = !append,
                    loadingMore = append,
                    error = null,
                )),
            )
        }
        replyJobs[rootRpid] = scope.launch {
            val result = try {
                repository.loadReplies(
                    oid = current.oid,
                    root = rootRpid,
                    page = targetPage,
                    pageSize = 20,
                    type = current.type,
                    sort = 1,
                    role = AccountRole.Main,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ApiResult.Failure(
                    error = dev.biliglass.data.common.DomainError.ProtocolFailure(
                        error.message ?: "回复加载失败",
                        "dynamic-reply-error",
                    ),
                    layer = dev.biliglass.data.network.FailureLayer.Protocol,
                    diagnostic = "dynamic-reply-error",
                )
            }
            when (result) {
                is ApiResult.Failure -> _state.update { state ->
                    val base = state.replyThreads[rootRpid] ?: DynamicReplyThreadState()
                    state.copy(
                        replyThreads = state.replyThreads + (rootRpid to base.copy(
                            loading = false,
                            loadingMore = false,
                            error = result.error.message,
                        )),
                    )
                }
                is ApiResult.Success -> _state.update { state ->
                    val base = state.replyThreads[rootRpid] ?: DynamicReplyThreadState()
                    val merged = ((if (append) base.items else emptyList()) + result.value.items)
                        .distinctBy { it.rpid }
                    val seeded = buildMap {
                        putAll(state.reactions)
                        result.value.items.forEach { item ->
                            if (!containsKey(item.rpid) && (item.liked || item.disliked)) {
                                put(item.rpid, CommentReaction(liked = item.liked, disliked = item.disliked))
                            }
                        }
                    }
                    state.copy(
                        reactions = seeded,
                        replyThreads = state.replyThreads + (rootRpid to base.copy(
                            items = merged,
                            loading = false,
                            loadingMore = false,
                            error = null,
                            page = result.value.page,
                            count = result.value.count,
                            hasMore = result.value.hasMore,
                        )),
                    )
                }
            }
        }
    }

    fun toggleLike(rpid: Long) {
        val current = _state.value
        val targetItem = findComment(rpid) ?: return
        val reaction = current.reactions[rpid] ?: CommentReaction(liked = targetItem.liked, disliked = targetItem.disliked)
        val nextLike = !reaction.liked
        val transition = CommentActionPolicy.toggleLike(reaction, targetItem.like, nextLike)
        val originalLike = targetItem.like
        _state.update {
            updateCommentLike(it, rpid, transition.likeCount).copy(
                reactions = it.reactions + (rpid to transition.reaction),
                actionMessage = null,
                actionInFlight = true,
            )
        }
        scope.launch {
            when (val outcome = repository.toggleCommentLike(current.oid, rpid, nextLike, current.type, AccountRole.Main)) {
                is WriteOutcome.Confirmed -> _state.update { it.copy(actionInFlight = false) }
                is WriteOutcome.Rejected -> _state.update {
                    updateCommentLike(it, rpid, originalLike).copy(
                        reactions = it.reactions + (rpid to reaction),
                        actionInFlight = false,
                        actionMessage = outcome.error.message,
                    )
                }
                is WriteOutcome.Uncertain -> _state.update {
                    updateCommentLike(it, rpid, originalLike).copy(
                        reactions = it.reactions + (rpid to reaction),
                        actionInFlight = false,
                        actionMessage = "点赞状态未确认：${outcome.error.message}",
                    )
                }
            }
        }
    }

    fun toggleDislike(rpid: Long) {
        val current = _state.value
        val targetItem = findComment(rpid) ?: return
        val reaction = current.reactions[rpid] ?: CommentReaction(liked = targetItem.liked, disliked = targetItem.disliked)
        val nextDislike = !reaction.disliked
        val transition = CommentActionPolicy.toggleDislike(reaction, targetItem.like, nextDislike)
        val originalLike = targetItem.like
        _state.update {
            updateCommentLike(it, rpid, transition.likeCount).copy(
                reactions = it.reactions + (rpid to transition.reaction),
                actionMessage = null,
                actionInFlight = true,
            )
        }
        scope.launch {
            when (val outcome = repository.toggleCommentDislike(current.oid, rpid, nextDislike, current.type, AccountRole.Main)) {
                is WriteOutcome.Confirmed -> _state.update { it.copy(actionInFlight = false) }
                is WriteOutcome.Rejected -> _state.update {
                    updateCommentLike(it, rpid, originalLike).copy(
                        reactions = it.reactions + (rpid to reaction),
                        actionInFlight = false,
                        actionMessage = outcome.error.message,
                    )
                }
                is WriteOutcome.Uncertain -> _state.update {
                    updateCommentLike(it, rpid, originalLike).copy(
                        reactions = it.reactions + (rpid to reaction),
                        actionInFlight = false,
                        actionMessage = "点踩状态未确认：${outcome.error.message}",
                    )
                }
            }
        }
    }

    fun deleteComment(rpid: Long, rootRpid: Long? = null) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0) return
        _state.update { it.copy(actionInFlight = true, actionMessage = null) }
        scope.launch {
            when (val outcome = repository.deleteComment(current.oid, rpid, current.type, rootRpid, AccountRole.Main)) {
                is WriteOutcome.Confirmed -> {
                    _state.update { state ->
                        val filtered = state.items
                            .filterNot { it.rpid == rpid }
                            .map { item ->
                                if (rootRpid != null && item.rpid == rootRpid) {
                                    item.copy(
                                        replies = item.replies.filterNot { it.rpid == rpid },
                                        replyCount = (item.replyCount - 1).coerceAtLeast(0),
                                    )
                                } else {
                                    item
                                }
                            }
                        val updatedThreads = if (rootRpid != null) {
                            val existing = state.replyThreads[rootRpid]
                            if (existing != null) {
                                state.replyThreads + (rootRpid to existing.copy(
                                    items = existing.items.filterNot { it.rpid == rpid },
                                    count = (existing.count - 1).coerceAtLeast(0L),
                                ))
                            } else {
                                state.replyThreads
                            }
                        } else {
                            state.replyThreads - rpid
                        }
                        state.copy(
                            items = filtered,
                            replyThreads = updatedThreads,
                            totalCount = (state.totalCount - 1).coerceAtLeast(0L),
                            actionInFlight = false,
                            actionMessage = "评论已删除",
                        )
                    }
                }
                is WriteOutcome.Rejected -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = outcome.error.message)
                }
                is WriteOutcome.Uncertain -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = "删除状态未确认：${outcome.error.message}")
                }
            }
        }
    }

    fun reportComment(rpid: Long, reasonType: Int, reasonDesc: String?, banUid: Boolean) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0) return
        _state.update { it.copy(actionInFlight = true, actionMessage = null) }
        scope.launch {
            when (
                val outcome = repository.reportComment(
                    oid = current.oid,
                    rpid = rpid,
                    reasonType = reasonType,
                    reasonDesc = reasonDesc,
                    banUid = banUid,
                    type = current.type,
                    role = AccountRole.Main,
                )
            ) {
                is WriteOutcome.Confirmed -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = "举报已提交")
                }
                is WriteOutcome.Rejected -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = outcome.error.message)
                }
                is WriteOutcome.Uncertain -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = "举报状态未确认：${outcome.error.message}")
                }
            }
        }
    }

    fun translateComment(rpid: Long) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0) return
        _state.update { it.copy(actionInFlight = true, actionMessage = null) }
        scope.launch {
            when (val result = repository.translateComment(current.oid, rpid, current.type, AccountRole.Main)) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        actionInFlight = false,
                        translations = it.translations + (rpid to result.value),
                    )
                }
                is ApiResult.Failure -> _state.update {
                    it.copy(
                        actionInFlight = false,
                        translationNotice = result.error.message,
                    )
                }
            }
        }
    }

    fun setPinned(rpid: Long, pinned: Boolean) {
        val current = _state.value
        if (current.oid <= 0L || current.type <= 0) return
        _state.update { it.copy(actionInFlight = true, actionMessage = null) }
        scope.launch {
            when (val outcome = repository.setCommentPinned(current.oid, rpid, pinned, current.type, AccountRole.Main)) {
                is WriteOutcome.Confirmed -> {
                    _state.update {
                        it.copy(
                            actionInFlight = false,
                            pinnedIds = if (pinned) setOf(rpid) else it.pinnedIds - rpid,
                            actionMessage = if (pinned) "已置顶评论" else "已取消置顶",
                        )
                    }
                    load(reset = true, keepExisting = true)
                }
                is WriteOutcome.Rejected -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = outcome.error.message)
                }
                is WriteOutcome.Uncertain -> _state.update {
                    it.copy(actionInFlight = false, actionMessage = "置顶状态未确认：${outcome.error.message}")
                }
            }
        }
    }

    fun verifyStatus(rpid: Long) {
        val current = _state.value
        val target = findComment(rpid) ?: return
        _state.update { it.copy(actionInFlight = true, actionMessage = "正在核查评论可见性…") }
        scope.launch {
            when (
                val result = repository.verifyCommentStatus(
                    oid = current.oid,
                    rpid = rpid,
                    type = current.type,
                    root = target.root,
                    parent = target.parent,
                    mid = target.mid,
                    message = target.message,
                )
            ) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        actionInFlight = false,
                        actionMessage = null,
                        antiFraudResult = result.value,
                    )
                }
                is ApiResult.Failure -> _state.update {
                    it.copy(
                        actionInFlight = false,
                        actionMessage = "核查失败：${result.error.message}",
                    )
                }
            }
        }
    }

    fun clearActionMessage() = _state.update { it.copy(actionMessage = null) }

    fun dismissTranslationNotice() = _state.update { it.copy(translationNotice = null) }

    fun dismissAntiFraud() = _state.update { it.copy(antiFraudResult = null) }

    private fun findComment(rpid: Long): CommentItem? {
        val current = _state.value
        current.items.firstOrNull { it.rpid == rpid }?.let { return it }
        current.items.forEach { root ->
            root.replies.firstOrNull { it.rpid == rpid }?.let { return it }
        }
        current.replyThreads.values.forEach { thread ->
            thread.items.firstOrNull { it.rpid == rpid }?.let { return it }
        }
        return null
    }

    private fun updateCommentLike(state: DynamicCommentsUiState, rpid: Long, likeCount: Long): DynamicCommentsUiState {
        val updatedItems = state.items.map { item ->
            when {
                item.rpid == rpid -> item.copy(like = likeCount)
                item.replies.any { it.rpid == rpid } -> item.copy(
                    replies = item.replies.map { child ->
                        if (child.rpid == rpid) child.copy(like = likeCount) else child
                    },
                )
                else -> item
            }
        }
        val updatedThreads = state.replyThreads.mapValues { (_, thread) ->
            if (thread.items.any { it.rpid == rpid }) {
                thread.copy(
                    items = thread.items.map { child ->
                        if (child.rpid == rpid) child.copy(like = likeCount) else child
                    },
                )
            } else {
                thread
            }
        }
        return state.copy(items = updatedItems, replyThreads = updatedThreads)
    }
}
