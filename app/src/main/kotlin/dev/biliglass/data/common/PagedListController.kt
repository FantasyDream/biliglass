package dev.biliglass.data.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State shared by every paginated list: initial load, refresh, append, errors and cursor health. */
data class PagedState<T>(
    val items: List<T> = emptyList(),
    val initialLoading: Boolean = false,
    val refreshing: Boolean = false,
    val appending: Boolean = false,
    val initialError: DomainError? = null,
    val appendError: DomainError? = null,
    val hasMore: Boolean = true,
    val nextCursor: String? = null,
    val generation: Int = 0,
    val cursorStalled: Boolean = false,
    val loadedPages: Int = 0,
    val filteredOut: Int = 0,
) {
    val isEmpty: Boolean get() = items.isEmpty() && !initialLoading && initialError == null
    val canRetryAppend: Boolean
        get() = !appending && !refreshing && (appendError != null || cursorStalled || (isEmpty && hasMore))
}

/**
 * Generic pagination state machine. Refreshing advances the generation and cancels the previous
 * request, append is single-flight, duplicate domain keys merge, a stalled cursor stops automatic
 * appends, and fully filtered pages fetch at most two more pages before waiting for a manual
 * continue.
 */
class PagedListController<T>(
    private val scope: CoroutineScope,
    private val keyOf: (T) -> Any,
    private val pageSize: Int = 20,
    private val load: suspend (RequestScope, String?, Int) -> Result<PageSlice<T>>,
) {
    private val _state = MutableStateFlow(PagedState<T>())
    val state: StateFlow<PagedState<T>> = _state.asStateFlow()

    private var requestScope = RequestScope()
    private var filter: (T) -> Boolean = { true }
    private var rawItems: List<T> = emptyList()
    private var generation = 0
    private var started = false
    private var refreshJob: Job? = null
    private var appendJob: Job? = null

    fun start(initialScope: RequestScope = RequestScope(), initialPage: PageSlice<T>? = null) {
        if (started) {
            updateScope(initialScope)
            return
        }
        requestScope = initialScope
        started = true
        if (initialPage != null) {
            val deduped = initialPage.items.distinctBy(keyOf)
            rawItems = deduped
            val visible = deduped.filter(filter)
            _state.update {
                it.copy(
                    items = visible,
                    initialLoading = visible.isEmpty(),
                    refreshing = visible.isNotEmpty(),
                    hasMore = initialPage.hasMore,
                    nextCursor = initialPage.nextCursor,
                    loadedPages = 1,
                    filteredOut = deduped.size - visible.size,
                    initialError = null,
                    appendError = null,
                    cursorStalled = false,
                )
            }
        }
        refresh()
    }

    /** Clears the previous identity's data before an asynchronous cache lookup for a new scope. */
    fun resetForScope(newScope: RequestScope) {
        requestScope = newScope
        started = false
        refreshJob?.cancel()
        appendJob?.cancel()
        rawItems = emptyList()
        generation += 1
        _state.value = PagedState(generation = generation, initialLoading = true)
    }

    fun setFilter(newFilter: (T) -> Boolean) {
        filter = newFilter
        val visible = rawItems.filter(filter)
        _state.update { it.copy(items = visible, filteredOut = rawItems.size - visible.size) }
    }

    fun updateScope(newScope: RequestScope) {
        if (started && newScope == requestScope) return
        requestScope = newScope
        started = true
        refreshJob?.cancel()
        appendJob?.cancel()
        rawItems = emptyList()
        generation += 1
        _state.value = PagedState(generation = generation)
        refresh()
    }

    fun refresh() {
        started = true
        val nextGeneration = ++generation
        refreshJob?.cancel()
        appendJob?.cancel()
        val empty = rawItems.isEmpty()
        _state.update {
            it.copy(
                initialLoading = empty && it.items.isEmpty(),
                refreshing = it.items.isNotEmpty(),
                appending = false,
                initialError = null,
                appendError = null,
                cursorStalled = false,
                generation = nextGeneration,
            )
        }
        refreshJob = scope.launch { fetchFirst(nextGeneration) }
    }

    fun loadNext(manual: Boolean = false) {
        val current = _state.value
        if (appendJob?.isActive == true || refreshJob?.isActive == true) return
        if (!manual && (current.cursorStalled || !current.hasMore || current.appendError != null)) return
        if (!manual && current.appending) return
        val nextGeneration = generation
        appendJob = scope.launch {
            _state.update { it.copy(appending = true, appendError = null) }
            fetchFollowing(nextGeneration, current.nextCursor, autoRemaining = 2)
        }
    }

    fun retryInitial() = refresh()

    fun retryAppend() = loadNext(manual = true)

    private suspend fun fetchFirst(forGeneration: Int) {
        try {
            val result = load(requestScope, null, pageSize)
            if (forGeneration != generation) return
            result.fold(
                onSuccess = { page ->
                    if (forGeneration != generation) return
                    val deduped = page.items.distinctBy(keyOf)
                    rawItems = deduped
                    val visible = deduped.filter(filter)
                    _state.update {
                        it.copy(
                            items = visible,
                            refreshing = false,
                            initialLoading = false,
                            initialError = null,
                            appendError = null,
                            hasMore = page.hasMore,
                            nextCursor = page.nextCursor,
                            loadedPages = 1,
                            filteredOut = deduped.size - visible.size,
                            cursorStalled = false,
                        )
                    }
                    if (visible.isEmpty() && page.hasMore && page.nextCursor != null) {
                        fetchFollowing(forGeneration, page.nextCursor, autoRemaining = 2)
                    }
                },
                onFailure = { error ->
                    if (forGeneration != generation) return
                    _state.update {
                        it.copy(
                            refreshing = false,
                            initialLoading = false,
                            initialError = error.toDomainError(),
                        )
                    }
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (forGeneration == generation) {
                _state.update { if (it.initialLoading || it.refreshing) it.copy(initialLoading = false, refreshing = false) else it }
            }
        }
    }

    private suspend fun fetchFollowing(
        forGeneration: Int,
        startCursor: String?,
        autoRemaining: Int,
    ) {
        var cursor = startCursor
        var remaining = autoRemaining
        try {
            while (true) {
                if (forGeneration != generation) return
                val result = load(requestScope, cursor, pageSize)
                if (forGeneration != generation) return
                val page = result.getOrNull()
                if (page == null) {
                    val error = result.exceptionOrNull()?.toDomainError() ?: DomainError.ProtocolFailure()
                    _state.update { it.copy(appending = false, appendError = error) }
                    return
                }
                val existingKeys = rawItems.mapTo(HashSet(), keyOf)
                val fresh = page.items.filter { existingKeys.add(keyOf(it)) }
                rawItems = rawItems + fresh
                val visible = rawItems.filter(filter)
                val stalled = page.nextCursor != null && page.nextCursor == cursor
                _state.update {
                    it.copy(
                        items = visible,
                        appending = false,
                        appendError = null,
                        hasMore = if (stalled) true else page.hasMore,
                        nextCursor = page.nextCursor ?: cursor,
                        loadedPages = it.loadedPages + 1,
                        filteredOut = rawItems.size - visible.size,
                        cursorStalled = stalled,
                    )
                }
                if (stalled) return
                val newlyVisible = fresh.any(filter)
                if (!newlyVisible && page.hasMore && page.nextCursor != null && remaining > 1) {
                    cursor = page.nextCursor
                    remaining--
                    continue
                }
                return
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (forGeneration == generation) {
                _state.update { if (it.appending) it.copy(appending = false) else it }
            }
        }
    }
}
