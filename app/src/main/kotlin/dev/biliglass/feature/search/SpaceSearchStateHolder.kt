package dev.biliglass.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SpaceSearchRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SpaceSearchUiState(
    val keyword: String = "",
    val submitted: String = "",
    val results: List<SearchCardDto> = emptyList(),
    val page: Int = 0,
    val numPages: Int = 1,
    val numResults: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val appendError: String? = null,
) {
    val hasMore: Boolean get() = page < numPages
}

/** Generation-guarded search state for one uploader space; survives detail pushes via ViewModel. */
class SpaceSearchStateHolder(
    private val scope: CoroutineScope,
    private val mid: Long,
    initialKeyword: String = "",
    private val pageSize: Int = 20,
    private val search: suspend (Long, String, Int, Int) -> ApiResult<SearchCardPage>,
) {
    private val _state = MutableStateFlow(SpaceSearchUiState(keyword = initialKeyword, submitted = initialKeyword.trim()))
    val state: StateFlow<SpaceSearchUiState> = _state.asStateFlow()

    private var initialized = false
    private var generation = 0
    private var firstJob: Job? = null
    private var appendJob: Job? = null

    fun initialize() {
        if (initialized) return
        initialized = true
        loadFirst(_state.value.submitted)
    }

    fun updateKeyword(value: String) {
        _state.update { it.copy(keyword = value) }
    }

    fun submit(keyword: String) {
        loadFirst(keyword.trim())
    }

    fun retryInitial() {
        loadFirst(_state.value.submitted)
    }

    fun loadMore(force: Boolean = false) {
        val current = _state.value
        if (current.loading || current.loadingMore) return
        if (!force && (!current.hasMore || current.appendError != null)) return
        if (!force && current.page <= 0) return
        val currentGeneration = generation
        val nextPage = current.page + 1
        val keyword = current.submitted
        _state.update { it.copy(loadingMore = true, appendError = null) }
        appendJob?.cancel()
        appendJob = scope.launch {
            when (val result = search(mid, keyword, nextPage, pageSize)) {
                is ApiResult.Failure -> if (currentGeneration == generation) {
                    _state.update { it.copy(loadingMore = false, appendError = result.error.message.ifBlank { "加载失败" }) }
                }
                is ApiResult.Success -> if (currentGeneration == generation) {
                    val dto = result.value
                    val existing = _state.value.results.mapTo(HashSet()) { it.id }
                    val fresh = dto.items.filter { existing.add(it.id) }
                    _state.update {
                        it.copy(
                            results = it.results + fresh,
                            page = dto.page.coerceAtLeast(nextPage),
                            numPages = dto.numPages.coerceAtLeast(1),
                            numResults = dto.numResults,
                            loadingMore = false,
                            appendError = null,
                        )
                    }
                }
            }
        }
    }

    fun retryAppend() = loadMore(force = true)

    fun cancel() {
        firstJob?.cancel()
        appendJob?.cancel()
        generation++
    }

    private fun loadFirst(keyword: String) {
        firstJob?.cancel()
        appendJob?.cancel()
        val currentGeneration = ++generation
        _state.update {
            it.copy(
                keyword = keyword,
                submitted = keyword,
                results = emptyList(),
                page = 0,
                numPages = 1,
                numResults = 0,
                loading = true,
                loadingMore = false,
                error = null,
                appendError = null,
            )
        }
        firstJob = scope.launch {
            when (val result = search(mid, keyword, 1, pageSize)) {
                is ApiResult.Failure -> if (currentGeneration == generation) {
                    _state.update {
                        it.copy(loading = false, error = result.error.message.ifBlank { "空间搜索加载失败" })
                    }
                }
                is ApiResult.Success -> if (currentGeneration == generation) {
                    val dto = result.value
                    _state.update {
                        it.copy(
                            results = dto.items.distinctBy { card -> card.id },
                            page = dto.page.coerceAtLeast(1),
                            numPages = dto.numPages.coerceAtLeast(1),
                            numResults = dto.numResults,
                            loading = false,
                            error = null,
                            appendError = null,
                        )
                    }
                }
            }
        }
    }
}

class SpaceSearchViewModel(
    app: BiliGlassApp,
    private val mid: Long,
    initialKeyword: String,
) : ViewModel() {
    private val repository = SpaceSearchRepository(app.apiClient, WbiSigner(app.httpClients))
    private val holder = SpaceSearchStateHolder(
        scope = viewModelScope,
        mid = mid,
        initialKeyword = initialKeyword,
    ) { targetMid, keyword, page, pageSize ->
        repository.search(mid = targetMid, keyword = keyword, page = page, pageSize = pageSize)
    }
    val state: StateFlow<SpaceSearchUiState> = holder.state

    init {
        holder.initialize()
    }

    fun updateKeyword(value: String) = holder.updateKeyword(value)
    fun submit(keyword: String) = holder.submit(keyword)
    fun retryInitial() = holder.retryInitial()
    fun loadMore() = holder.loadMore()
    fun retryAppend() = holder.retryAppend()

    override fun onCleared() {
        holder.cancel()
        super.onCleared()
    }
}
