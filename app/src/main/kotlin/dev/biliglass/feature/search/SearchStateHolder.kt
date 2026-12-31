package dev.biliglass.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.contract.SearchItemDto
import dev.biliglass.data.contract.SearchPageDto
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedKind
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchArticleZone
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchDuration
import dev.biliglass.data.search.SearchHistoryStore
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchPubTime
import dev.biliglass.data.search.SearchQuery
import dev.biliglass.data.search.SearchUserOrder
import dev.biliglass.data.search.SearchUserType
import dev.biliglass.data.search.SearchZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class SearchUiState(
    val query: String = "",
    val submitted: String = "",
    val suggestions: List<String> = emptyList(),
    val history: List<String> = emptyList(),
    val hotWords: List<String> = emptyList(),
    val hotLoading: Boolean = false,
    val hotError: String? = null,
    val hotOffset: Int = 0,
    val recommendWords: List<String> = emptyList(),
    val recommendLoading: Boolean = false,
    val recommendError: String? = null,
    val results: List<FeedItem> = emptyList(),
    val page: Int = 0,
    val numPages: Int = 0,
    val numResults: Int = 0,
    val initialLoading: Boolean = false,
    val loadingMore: Boolean = false,
    val initialError: String? = null,
    val appendError: String? = null,
    val type: SearchContentType = SearchContentType.Video,
    val order: SearchOrder = SearchOrder.Default,
    val durationFilter: SearchDuration = SearchDuration.All,
    val zoneFilter: SearchZone = SearchZone.All,
    val pubTime: SearchPubTime = SearchPubTime.All,
    val userOrder: SearchUserOrder = SearchUserOrder.Default,
    val userType: SearchUserType = SearchUserType.All,
    val articleZone: SearchArticleZone = SearchArticleZone.All,
    val defaultWord: String? = null,
) {
    fun resolveKeyword(input: String): String = input.trim().ifEmpty { defaultWord.orEmpty() }

    val hasActiveFilters: Boolean
        get() = when (type) {
            SearchContentType.All, SearchContentType.Video -> order != SearchOrder.Default ||
                durationFilter != SearchDuration.All ||
                zoneFilter != SearchZone.All ||
                pubTime != SearchPubTime.All
            SearchContentType.User -> userOrder != SearchUserOrder.Default ||
                userType != SearchUserType.All
            SearchContentType.Article -> order != SearchOrder.Default ||
                articleZone != SearchArticleZone.All
            else -> false
        }

    val visibleHot: List<String>
        get() {
            if (hotWords.isEmpty()) return emptyList()
            val count = minOf(6, hotWords.size)
            return List(count) { index -> hotWords[(hotOffset + index) % hotWords.size] }
        }
}

/**
 * Search state with explicit generations for search, suggestions and hot words. New queries and
 * clearing cancel older work; only the currently submitted query may publish results.
 */
class SearchStateHolder(
    private val scope: CoroutineScope,
    private val pageSize: Int = 20,
    private val search: suspend (keyword: String, page: Int) -> ApiResult<SearchPageDto>,
    private val suggest: suspend (term: String) -> ApiResult<List<String>>,
    private val hot: suspend () -> ApiResult<List<String>>,
    private val mapItem: (SearchItemDto, Int) -> FeedItem = { item, index -> item.toFeedItem(index) },
    private val searchCards: (suspend (SearchQuery, Int) -> ApiResult<SearchCardPage>)? = null,
    private val defaultWord: (suspend () -> ApiResult<String>)? = null,
    initialHistory: List<String> = emptyList(),
    private val onHistoryChanged: ((List<String>) -> Unit)? = null,
    private val allowHistory: () -> Boolean = { true },
    private val recommend: (suspend () -> ApiResult<List<String>>)? = null,
) {
    private data class SearchBatch(
        val page: Int,
        val numPages: Int,
        val numResults: Int,
        val items: List<FeedItem>,
    )

    private data class TypeFilters(
        val order: SearchOrder = SearchOrder.Default,
        val duration: SearchDuration = SearchDuration.All,
        val zone: SearchZone = SearchZone.All,
        val pubTime: SearchPubTime = SearchPubTime.All,
        val userOrder: SearchUserOrder = SearchUserOrder.Default,
        val userType: SearchUserType = SearchUserType.All,
        val articleZone: SearchArticleZone = SearchArticleZone.All,
    )

    private val _state = MutableStateFlow(SearchUiState(history = initialHistory))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var initialized = false
    private var searchGeneration = 0
    private var suggestGeneration = 0
    private var searchJob: Job? = null
    private var submittedSearchInterrupted = false
    private var appendJob: Job? = null
    private var suggestJob: Job? = null
    private var hotJob: Job? = null
    private var recommendJob: Job? = null
    private var defaultWordJob: Job? = null
    private val filtersByType = mutableMapOf<SearchContentType, TypeFilters>()

    fun initialize(initialKeyword: String) {
        if (initialized) return
        initialized = true
        loadHot()
        loadRecommend()
        loadDefaultWord()
        if (initialKeyword.isNotBlank()) submit(initialKeyword)
    }

    fun updateQuery(value: String) {
        val term = value.trim()
        if (value.isBlank()) {
            clear()
            return
        }
        if (value == _state.value.query) return
        val sameSubmitted = term == _state.value.submitted
        if (!sameSubmitted) {
            if (_state.value.initialLoading) submittedSearchInterrupted = true
            cancelSearchWork()
            _state.update {
                it.copy(
                    query = value,
                    suggestions = emptyList(),
                    initialLoading = false,
                    loadingMore = false,
                    appendError = null,
                )
            }
        } else {
            _state.update { it.copy(query = value, suggestions = emptyList()) }
            if (submittedSearchInterrupted) {
                submittedSearchInterrupted = false
                startSearch(term, recordHistory = false)
                return
            }
        }
        launchSuggest(term)
    }

    fun submit(keyword: String) {
        val trimmed = _state.value.resolveKeyword(keyword)
        if (trimmed.isEmpty()) {
            clear()
            return
        }
        val current = _state.value
        if (trimmed == current.submitted && current.results.isNotEmpty()) {
            suggestJob?.cancel()
            suggestGeneration++
            _state.update { it.copy(query = trimmed, suggestions = emptyList()) }
            return
        }
        startSearch(trimmed)
    }

    fun setType(type: SearchContentType) {
        val current = _state.value
        if (current.type == type) return
        filtersByType[current.type] = current.toTypeFilters()
        val next = filtersByType.getOrPut(type) { TypeFilters() }
        _state.update {
            it.copy(
                type = type,
                order = next.order,
                durationFilter = next.duration,
                zoneFilter = next.zone,
                pubTime = next.pubTime,
                userOrder = next.userOrder,
                userType = next.userType,
                articleZone = next.articleZone,
            )
        }
        restartForFilters()
    }

    fun setOrder(order: SearchOrder) {
        if (_state.value.order == order) return
        updateCurrentFilters { it.copy(order = order) }
    }

    fun setDuration(duration: SearchDuration) {
        if (_state.value.durationFilter == duration) return
        updateCurrentFilters { it.copy(duration = duration) }
    }

    fun setZone(zone: SearchZone) {
        if (_state.value.zoneFilter == zone) return
        updateCurrentFilters { it.copy(zone = zone) }
    }

    fun setPubTime(pubTime: SearchPubTime) {
        if (_state.value.pubTime == pubTime) return
        updateCurrentFilters { it.copy(pubTime = pubTime) }
    }

    /** Batch-apply video filters in one shot; unchanged values issue zero requests. */
    fun applyVideoFilters(
        pubTime: SearchPubTime,
        duration: SearchDuration,
        zone: SearchZone,
    ) {
        val current = _state.value
        if (current.pubTime == pubTime &&
            current.durationFilter == duration &&
            current.zoneFilter == zone
        ) {
            return
        }
        updateCurrentFilters {
            it.copy(
                pubTime = pubTime,
                duration = duration,
                zone = zone,
            )
        }
    }

    fun setUserOrder(order: SearchUserOrder) {
        val current = _state.value
        if (current.type == SearchContentType.All) {
            updateAllFilterTo(SearchContentType.User) { it.copy(userOrder = order) }
        } else {
            if (current.userOrder == order) return
            updateCurrentFilters { it.copy(userOrder = order) }
        }
    }

    fun setUserType(type: SearchUserType) {
        val current = _state.value
        if (current.type == SearchContentType.All) {
            updateAllFilterTo(SearchContentType.User) { it.copy(userType = type) }
        } else {
            if (current.userType == type) return
            updateCurrentFilters { it.copy(userType = type) }
        }
    }

    fun setArticleZone(zone: SearchArticleZone) {
        val current = _state.value
        if (current.type == SearchContentType.All) {
            updateAllFilterTo(SearchContentType.Article) { it.copy(articleZone = zone) }
        } else {
            if (current.articleZone == zone) return
            updateCurrentFilters { it.copy(articleZone = zone) }
        }
    }

    fun resetFilters() {
        val current = _state.value
        if (!current.hasActiveFilters) return
        val next = when (current.type) {
            SearchContentType.All, SearchContentType.Video -> current.toTypeFilters().copy(
                order = SearchOrder.Default,
                duration = SearchDuration.All,
                zone = SearchZone.All,
                pubTime = SearchPubTime.All,
            )
            SearchContentType.User -> current.toTypeFilters().copy(
                userOrder = SearchUserOrder.Default,
                userType = SearchUserType.All,
            )
            SearchContentType.Article -> current.toTypeFilters().copy(
                order = SearchOrder.Default,
                articleZone = SearchArticleZone.All,
            )
            else -> current.toTypeFilters()
        }
        filtersByType[current.type] = next
        _state.update { it.copyWithFilters(next) }
        restartForFilters()
    }

    private fun updateCurrentFilters(transform: (TypeFilters) -> TypeFilters) {
        val current = _state.value
        val next = transform(current.toTypeFilters())
        filtersByType[current.type] = next
        _state.update { it.copyWithFilters(next) }
        restartForFilters()
    }

    /** Selecting a filter from the aggregate tab moves to the concrete query that supports it. */
    private fun updateAllFilterTo(
        targetType: SearchContentType,
        transform: (TypeFilters) -> TypeFilters,
    ) {
        val current = _state.value
        filtersByType[SearchContentType.All] = current.toTypeFilters()
        val base = filtersByType.getOrPut(targetType) { TypeFilters() }
        val next = transform(base)
        filtersByType[targetType] = next
        _state.update { it.copy(type = targetType).copyWithFilters(next) }
        restartForFilters()
    }

    private fun SearchUiState.toTypeFilters(): TypeFilters = TypeFilters(
        order = order,
        duration = durationFilter,
        zone = zoneFilter,
        pubTime = pubTime,
        userOrder = userOrder,
        userType = userType,
        articleZone = articleZone,
    )

    private fun SearchUiState.copyWithFilters(filters: TypeFilters): SearchUiState = copy(
        order = filters.order,
        durationFilter = filters.duration,
        zoneFilter = filters.zone,
        pubTime = filters.pubTime,
        userOrder = filters.userOrder,
        userType = filters.userType,
        articleZone = filters.articleZone,
    )

    fun dismissResult(occurrenceId: String) {
        _state.update { current ->
            val remaining = current.results.filterNot { it.occurrenceId == occurrenceId }
            if (remaining.size == current.results.size) {
                current
            } else {
                current.copy(
                    results = remaining,
                    numResults = (current.numResults - 1).coerceAtLeast(0),
                )
            }
        }
    }

    private fun restartForFilters() {
        val keyword = _state.value.submitted.ifBlank { _state.value.query.trim() }
        if (keyword.isNotBlank()) startSearch(keyword, recordHistory = false)
    }

    fun clear() {
        submittedSearchInterrupted = false
        cancelAllSearchWork()
        suggestJob?.cancel()
        suggestGeneration++
        _state.update {
            it.copy(
                query = "",
                submitted = "",
                suggestions = emptyList(),
                results = emptyList(),
                page = 0,
                numPages = 0,
                numResults = 0,
                initialLoading = false,
                loadingMore = false,
                initialError = null,
                appendError = null,
            )
        }
    }

    fun retryInitial() {
        val keyword = _state.value.submitted.ifBlank { _state.value.query.trim() }
        if (keyword.isNotBlank()) startSearch(keyword)
    }

    fun loadMore(force: Boolean = false) {
        val current = _state.value
        if (current.submitted.isBlank() || current.initialLoading || current.loadingMore) return
        if (!force && (current.page <= 0 || current.page >= current.numPages || current.appendError != null)) return
        if (current.numPages > 0 && current.page >= current.numPages) return
        val generation = searchGeneration
        val keyword = current.submitted
        val nextPage = current.page + 1
        val existingKeys = current.results.mapTo(HashSet()) { it.occurrenceId }
        _state.update { it.copy(loadingMore = true, appendError = null) }
        appendJob?.cancel()
        val query = current.toQuery(keyword)
        appendJob = scope.launch {
            when (val result = loadBatch(keyword, nextPage, query)) {
                is ApiResult.Failure -> {
                    if (generation == searchGeneration && _state.value.submitted == keyword) {
                        _state.update { it.copy(loadingMore = false, appendError = result.error.message) }
                    }
                }
                is ApiResult.Success -> {
                    if (generation != searchGeneration || _state.value.submitted != keyword) return@launch
                    val batch = result.value
                    val more = batch.items.filter { existingKeys.add(it.occurrenceId) }
                    _state.update {
                        it.copy(
                            results = it.results + more,
                            page = batch.page.coerceAtLeast(nextPage),
                            numPages = batch.numPages.coerceAtLeast(1),
                            numResults = batch.numResults,
                            loadingMore = false,
                            appendError = null,
                        )
                    }
                }
            }
        }
    }

    fun retryAppend() = loadMore(force = true)

    fun removeHistory(word: String) {
        _state.update { it.copy(history = it.history.filterNot { item -> item == word }) }
        onHistoryChanged?.invoke(_state.value.history)
    }

    fun clearHistory() {
        _state.update { it.copy(history = emptyList()) }
        onHistoryChanged?.invoke(emptyList())
    }

    /** Applies privacy policy without writing back to the history file. */
    fun replaceHistory(items: List<String>) {
        _state.update { it.copy(history = items) }
    }

    /** Records a word already searched before the asynchronous privacy policy was known. */
    fun recordHistory(word: String) {
        val trimmed = word.trim()
        if (trimmed.isEmpty() || !allowHistory()) return
        val history = (listOf(trimmed) + _state.value.history.filterNot { it == trimmed }).take(10)
        if (history == _state.value.history) return
        _state.update { it.copy(history = history) }
        onHistoryChanged?.invoke(history)
    }

    fun rotateHot() {
        val current = _state.value
        if (current.hotWords.size > 6) {
            _state.update { it.copy(hotOffset = (it.hotOffset + 6) % it.hotWords.size) }
        } else {
            loadHot()
        }
    }

    fun loadHot() {
        hotJob?.cancel()
        _state.update { it.copy(hotLoading = true, hotError = null) }
        hotJob = scope.launch {
            when (val result = hot()) {
                is ApiResult.Failure -> _state.update {
                    it.copy(
                        hotWords = it.hotWords.ifEmpty { FallbackHotWords },
                        hotLoading = false,
                        hotError = result.error.message,
                    )
                }
                is ApiResult.Success -> _state.update {
                    it.copy(
                        hotWords = result.value.ifEmpty { FallbackHotWords },
                        hotLoading = false,
                        hotError = null,
                    )
                }
            }
        }
    }

    fun rotateRecommend() {
        loadRecommend()
    }

    private fun loadRecommend() {
        val loader = recommend ?: return
        recommendJob?.cancel()
        _state.update { it.copy(recommendLoading = true, recommendError = null) }
        recommendJob = scope.launch {
            when (val result = loader()) {
                is ApiResult.Failure -> _state.update {
                    it.copy(
                        recommendLoading = false,
                        recommendError = result.error.message.ifBlank { "搜索发现加载失败" },
                    )
                }
                is ApiResult.Success -> _state.update {
                    it.copy(
                        recommendWords = result.value.distinct().take(20),
                        recommendLoading = false,
                        recommendError = null,
                    )
                }
            }
        }
    }

    private fun loadDefaultWord() {
        val loader = defaultWord ?: return
        defaultWordJob?.cancel()
        defaultWordJob = scope.launch {
            when (val result = loader()) {
                is ApiResult.Failure -> _state.update {
                    it.copy(defaultWord = it.defaultWord ?: FallbackDefaultWord)
                }
                is ApiResult.Success -> _state.update {
                    it.copy(defaultWord = result.value.takeIf(String::isNotBlank) ?: FallbackDefaultWord)
                }
            }
        }
    }

    fun cancel() {
        cancelAllSearchWork()
        suggestJob?.cancel()
        hotJob?.cancel()
        recommendJob?.cancel()
        defaultWordJob?.cancel()
    }

    private fun startSearch(keyword: String, recordHistory: Boolean = true) {
        submittedSearchInterrupted = false
        cancelAllSearchWork()
        suggestJob?.cancel()
        suggestGeneration++
        val generation = ++searchGeneration
        val current = _state.value
        val shouldRecord = recordHistory && allowHistory()
        val history = if (shouldRecord) {
            (listOf(keyword) + current.history.filterNot { it == keyword }).take(10)
        } else {
            current.history
        }
        if (shouldRecord && history != current.history) {
            onHistoryChanged?.invoke(history)
        }
        val query = current.toQuery(keyword)
        _state.update {
            it.copy(
                query = keyword,
                submitted = keyword,
                suggestions = emptyList(),
                history = history,
                results = emptyList(),
                page = 0,
                numPages = 0,
                numResults = 0,
                initialLoading = true,
                loadingMore = false,
                initialError = null,
                appendError = null,
            )
        }
        searchJob = scope.launch {
            when (val result = loadBatch(keyword, 1, query)) {
                is ApiResult.Failure -> {
                    if (generation == searchGeneration && _state.value.submitted == keyword) {
                        _state.update {
                            it.copy(initialLoading = false, initialError = result.error.message)
                        }
                    }
                }
                is ApiResult.Success -> {
                    if (generation != searchGeneration || _state.value.submitted != keyword) return@launch
                    val batch = result.value
                    _state.update {
                        it.copy(
                            results = batch.items,
                            page = batch.page.coerceAtLeast(1),
                            numPages = batch.numPages.coerceAtLeast(1),
                            numResults = batch.numResults,
                            initialLoading = false,
                            initialError = null,
                        )
                    }
                }
            }
        }
    }

    private suspend fun loadBatch(
        keyword: String,
        page: Int,
        query: SearchQuery,
    ): ApiResult<SearchBatch> {
        val cardsLoader = searchCards
        if (cardsLoader != null) {
            return when (val result = cardsLoader(query, page)) {
                is ApiResult.Failure -> result
                is ApiResult.Success -> {
                    val dto = result.value
                    ApiResult.Success(
                        SearchBatch(
                            page = dto.page,
                            numPages = dto.numPages,
                            numResults = dto.numResults,
                            items = dto.items.map { it.toFeedItem() }.distinctBy { it.occurrenceId },
                        ),
                        httpStatus = result.httpStatus,
                        businessCode = result.businessCode,
                    )
                }
            }
        }
        return when (val result = search(keyword, page)) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val dto = result.value
                val base = (page - 1) * pageSize
                ApiResult.Success(
                    SearchBatch(
                        page = dto.page,
                        numPages = dto.numPages,
                        numResults = dto.numResults,
                        items = dto.items.mapIndexed { index, item -> mapItem(item, base + index) },
                    ),
                    httpStatus = result.httpStatus,
                    businessCode = result.businessCode,
                )
            }
        }
    }

    private fun launchSuggest(term: String) {
        suggestJob?.cancel()
        val generation = ++suggestGeneration
        if (term.isEmpty()) return
        suggestJob = scope.launch {
            // PiliPlus DebounceStreamMixin / docs F04: 200 ms suggestion debounce.
            delay(200L)
            when (val result = suggest(term)) {
                is ApiResult.Failure -> Unit
                is ApiResult.Success -> {
                    if (generation != suggestGeneration || _state.value.query.trim() != term) return@launch
                    val suggestions = result.value.distinct().filterNot { it.equals(term, ignoreCase = true) }
                    _state.update { it.copy(suggestions = suggestions) }
                }
            }
        }
    }

    private fun cancelSearchWork() {
        searchJob?.cancel()
        appendJob?.cancel()
        searchGeneration++
    }

    private fun cancelAllSearchWork() {
        cancelSearchWork()
    }
}

private val FallbackHotWords: List<String> = listOf(
    "B站热门",
    "音乐现场",
    "美食教程",
    "科技数码",
    "游戏实况",
    "知识分享",
)

private const val FallbackDefaultWord: String = "B站热门"

private fun SearchUiState.toQuery(keyword: String): SearchQuery = SearchQuery(
    keyword = keyword,
    // In the aggregate tab PiliPlus issues a concrete video query once video filters are active.
    type = if (type == SearchContentType.All && hasActiveFilters) SearchContentType.Video else type,
    order = order,
    duration = durationFilter,
    zone = zoneFilter,
    pubTime = pubTime,
    userOrder = userOrder,
    userType = userType,
    articleZone = articleZone,
)

class SearchViewModel(app: BiliGlassApp) : ViewModel() {
    private val historyStore = SearchHistoryStore(File(app.filesDir, "search/history.json"))
    @Volatile
    private var historyAllowed = false
    private val holder = SearchStateHolder(
        scope = viewModelScope,
        search = { keyword, page -> app.searchRepository.search(keyword, page = page, pageSize = 20) },
        suggest = { term -> app.searchRepository.suggest(term) },
        hot = { app.searchRepository.hotWords() },
        searchCards = { query, page -> app.searchRepository.searchCards(query, page = page, pageSize = 20) },
        defaultWord = { app.searchRepository.defaultWord() },
        recommend = { app.searchRepository.searchRecommend() },
        initialHistory = emptyList(),
        onHistoryChanged = { history ->
            if (historyAllowed) {
                viewModelScope.launch { historyStore.save(history) }
            }
        },
        allowHistory = { historyAllowed },
    )
    val state: StateFlow<SearchUiState> = holder.state

    init {
        viewModelScope.launch {
            var lastAllowed: Boolean? = null
            app.preferencesStore.deviceSettings.collect { settings ->
                val allowed = settings.privacySearchHistory && !settings.privacyIncognito
                historyAllowed = allowed
                if (lastAllowed != allowed) {
                    val firstPolicy = lastAllowed == null
                    lastAllowed = allowed
                    holder.replaceHistory(if (allowed) historyStore.loadSync() else emptyList())
                    if (allowed && firstPolicy) {
                        holder.recordHistory(holder.state.value.submitted)
                    }
                }
            }
        }
    }

    fun initialize(initialKeyword: String) = holder.initialize(initialKeyword)
    fun updateQuery(value: String) = holder.updateQuery(value)
    fun submit(keyword: String) = holder.submit(keyword)
    fun clear() = holder.clear()
    fun retryInitial() = holder.retryInitial()
    fun loadMore() = holder.loadMore()
    fun retryAppend() = holder.retryAppend()
    fun removeHistory(word: String) = holder.removeHistory(word)
    fun clearHistory() = holder.clearHistory()
    fun rotateHot() = holder.rotateHot()
    fun loadHot() = holder.loadHot()
    fun rotateRecommend() = holder.rotateRecommend()
    fun setType(type: SearchContentType) = holder.setType(type)
    fun setOrder(order: SearchOrder) = holder.setOrder(order)
    fun setDuration(duration: SearchDuration) = holder.setDuration(duration)
    fun setZone(zone: SearchZone) = holder.setZone(zone)
    fun setPubTime(pubTime: SearchPubTime) = holder.setPubTime(pubTime)
    fun applyVideoFilters(
        pubTime: SearchPubTime,
        duration: SearchDuration,
        zone: SearchZone,
    ) = holder.applyVideoFilters(pubTime, duration, zone)
    fun setUserOrder(order: SearchUserOrder) = holder.setUserOrder(order)
    fun setUserType(type: SearchUserType) = holder.setUserType(type)
    fun setArticleZone(zone: SearchArticleZone) = holder.setArticleZone(zone)
    fun resetFilters() = holder.resetFilters()
    fun dismissResult(occurrenceId: String) = holder.dismissResult(occurrenceId)

    override fun onCleared() {
        holder.cancel()
        super.onCleared()
    }
}

internal fun SearchCardDto.toFeedItem(prefix: String = "search"): FeedItem {
    val key = if (type == SearchContentType.Video) {
        bvid?.takeIf { it.isNotBlank() } ?: aid?.toString() ?: id
    } else {
        id
    }
    val occurrence = if (type == SearchContentType.Video) "$prefix:$key" else "$prefix:${type.wire}:$key"
    val kind = when (type) {
        SearchContentType.All, SearchContentType.Video -> FeedKind.Video
        SearchContentType.Bangumi, SearchContentType.Cinema -> FeedKind.Bangumi
        SearchContentType.Live -> FeedKind.Live
        SearchContentType.User -> FeedKind.Video
        SearchContentType.Article -> FeedKind.Video
    }
    val fallbackOwner = when (type) {
        SearchContentType.All, SearchContentType.Video -> "未知 UP 主"
        SearchContentType.Bangumi, SearchContentType.Cinema -> type.label
        SearchContentType.Live -> "未知主播"
        SearchContentType.User -> "用户"
        SearchContentType.Article -> "专栏"
    }
    return FeedItem(
        id = id,
        occurrenceId = occurrence,
        title = title,
        ownerName = ownerName?.takeIf { it.isNotBlank() } ?: fallbackOwner,
        coverRes = 0,
        durationSec = durationSec ?: 0,
        playCount = playCount,
        danmakuCount = danmakuCount,
        kind = kind,
        hasAvatar = ownerAvatarUrl != null,
        badCover = coverUrl == null,
        bvid = bvid,
        aid = aid,
        pageLabel = if (type == SearchContentType.User) badge ?: "UP主" else subtitle ?: badge,
        language = "zh",
        coverUrl = coverUrl,
        avatarUrl = ownerAvatarUrl,
        ownerMid = ownerMid,
        cid = cid,
        publishedAtSec = pubdateSec,
        likeCount = likeCount,
        seasonId = seasonId,
        epId = epId,
        roomId = roomId,
        cvid = cvid,
        isUserResult = type == SearchContentType.User,
    )
}

internal fun SearchItemDto.toFeedItem(index: Int): FeedItem = FeedItem(
    id = (bvid ?: aid?.toString() ?: "search-$index"),
    occurrenceId = "search:${bvid ?: aid ?: index}",
    title = title,
    ownerName = author?.takeIf { it.isNotBlank() } ?: "未知 UP 主",
    coverRes = 0,
    durationSec = (durationSeconds ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
    playCount = play,
    danmakuCount = danmaku.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
    kind = FeedKind.Video,
    hasAvatar = false,
    badCover = pic == null,
    bvid = bvid,
    aid = aid,
    coverUrl = pic,
    ownerMid = mid,
    publishedAtSec = pubdate,
)
