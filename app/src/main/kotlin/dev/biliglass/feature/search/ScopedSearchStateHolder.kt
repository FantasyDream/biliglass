package dev.biliglass.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.ScopedSearchRepository
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchScope
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ScopedSearchUiState(
    val scope: SearchScope,
    val keyword: String = "",
    val submitted: String = "",
    val results: List<SearchCardDto> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = false,
    val numResults: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val appendError: String? = null,
    val loginRequired: Boolean = false,
    val deletingId: String? = null,
    val actionError: String? = null,
)

/** Generation-guarded state for searching inside favorites/history/later/followings. */
class ScopedSearchStateHolder(
    private val scope: CoroutineScope,
    initialScope: SearchScope,
    private val pageSize: Int = 20,
    private val delete: (suspend (SearchCardDto) -> ApiResult<Unit>)? = null,
    private val search: suspend (SearchScope, String, Int) -> ApiResult<SearchCardPage>,
) {
    private val _state = MutableStateFlow(ScopedSearchUiState(scope = initialScope))
    val state: StateFlow<ScopedSearchUiState> = _state.asStateFlow()

    private var initialized = false
    private var generation = 0
    private var firstJob: Job? = null
    private var appendJob: Job? = null
    private var deleteJob: Job? = null
    private val savedStates = mutableMapOf<SearchScope, ScopedSearchUiState>()
    private val loadedScopes = mutableSetOf<SearchScope>()

    fun initialize(initialKeyword: String = "") {
        if (initialized) return
        initialized = true
        loadFirst(initialKeyword.trim())
    }

    fun setScope(scope: SearchScope) {
        val current = _state.value
        if (current.scope == scope) return
        cancelJobs()
        generation++
        savedStates[current.scope] = current.copy(
            loading = false,
            loadingMore = false,
            deletingId = null,
        )
        val cached = savedStates[scope]
        if (cached != null && scope in loadedScopes) {
            _state.value = cached.copy(
                loading = false,
                loadingMore = false,
                deletingId = null,
                actionError = null,
            )
        } else {
            _state.value = ScopedSearchUiState(scope = scope)
            loadFirst(cached?.keyword.orEmpty())
        }
    }

    fun updateKeyword(value: String) {
        _state.update { it.copy(keyword = value) }
    }

    fun submit(keyword: String) {
        loadFirst(keyword.trim())
    }

    fun clearKeyword() {
        loadFirst("")
    }

    fun retryInitial() {
        loadFirst(_state.value.submitted)
    }

    fun loadMore(force: Boolean = false) {
        val current = _state.value
        if (current.loading || current.loadingMore) return
        if (!force && (!current.hasMore || current.appendError != null)) return
        if (!force && current.submitted.isNotEmpty() && current.page <= 0) return
        val currentGeneration = generation
        val nextPage = current.page + 1
        val activeScope = current.scope
        val keyword = current.submitted
        _state.update { it.copy(loadingMore = true, appendError = null) }
        appendJob?.cancel()
        appendJob = scope.launch {
            when (val result = search(activeScope, keyword, nextPage)) {
                is ApiResult.Failure -> {
                    if (currentGeneration == generation) {
                        _state.update { it.copy(loadingMore = false, appendError = result.error.message) }
                    }
                }
                is ApiResult.Success -> {
                    if (currentGeneration != generation) return@launch
                    val dto = result.value
                    val existing = _state.value.results.mapTo(HashSet()) { it.id }
                    val fresh = dto.items.filter { existing.add(it.id) }
                    _state.update {
                        it.copy(
                            results = it.results + fresh,
                            page = dto.page.coerceAtLeast(nextPage),
                            hasMore = dto.hasMore,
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

    fun deleteResult(card: SearchCardDto) {
        val deleter = delete ?: return
        if (_state.value.deletingId != null) return
        val currentGeneration = generation
        _state.update { it.copy(deletingId = card.id, actionError = null) }
        deleteJob = scope.launch {
            when (val result = deleter(card)) {
                is ApiResult.Failure -> if (currentGeneration == generation) {
                    _state.update {
                        it.copy(deletingId = null, actionError = result.error.message.ifBlank { "删除失败" })
                    }
                }
                is ApiResult.Success -> if (currentGeneration == generation) {
                    _state.update { current ->
                        val remaining = current.results.filterNot { it.id == card.id }
                        current.copy(
                            results = remaining,
                            numResults = (current.numResults - (current.results.size - remaining.size)).coerceAtLeast(0),
                            deletingId = null,
                            actionError = null,
                        )
                    }
                }
            }
        }
    }

    fun cancel() {
        cancelJobs()
        generation++
    }

    fun onAccountChanged() {
        savedStates.clear()
        loadedScopes.clear()
        retryInitial()
    }

    private fun loadFirst(keyword: String) {
        cancelJobs()
        val currentGeneration = ++generation
        val activeScope = _state.value.scope
        loadedScopes -= activeScope
        _state.update {
            it.copy(
                keyword = keyword,
                submitted = keyword,
                results = emptyList(),
                page = 0,
                hasMore = false,
                numResults = 0,
                loading = true,
                loadingMore = false,
                error = null,
                appendError = null,
                loginRequired = false,
                deletingId = null,
                actionError = null,
            )
        }
        firstJob = scope.launch {
            when (val result = search(activeScope, keyword, 1)) {
                is ApiResult.Failure -> {
                    if (currentGeneration != generation) return@launch
                    loadedScopes += activeScope
                    _state.update {
                        it.copy(
                            loading = false,
                            error = result.error.message,
                            loginRequired = result.error is DomainError.LoginExpired,
                        )
                    }
                }
                is ApiResult.Success -> {
                    if (currentGeneration != generation) return@launch
                    loadedScopes += activeScope
                    val dto = result.value
                    _state.update {
                        it.copy(
                            results = dto.items.distinctBy { item -> item.id },
                            page = dto.page.coerceAtLeast(1),
                            hasMore = dto.hasMore,
                            numResults = dto.numResults,
                            loading = false,
                            error = null,
                            appendError = null,
                            loginRequired = false,
                        )
                    }
                }
            }
        }
    }

    private fun cancelJobs() {
        firstJob?.cancel()
        appendJob?.cancel()
        deleteJob?.cancel()
    }
}

class ScopedSearchViewModel(
    app: BiliGlassApp,
    initialScope: SearchScope,
    initialKeyword: String = "",
) : ViewModel() {
    private val repository = ScopedSearchRepository(
        api = app.apiClient,
        accountIdForRole = { role -> app.sessionRouter.snapshot(role).accountId },
        csrfForRole = { role ->
            app.sessionRouter.snapshot(role).credentials?.cookies?.get("bili_jct")
        },
        currentAccountId = { app.sessionRouter.snapshot(AccountRole.Main).accountId },
        csrfProvider = {
            app.sessionRouter.snapshot(AccountRole.Main).credentials?.cookies?.get("bili_jct")
        },
        wbiSigner = WbiSigner(app.httpClients),
    )
    private val holder = ScopedSearchStateHolder(
        scope = viewModelScope,
        initialScope = initialScope,
        pageSize = 20,
        delete = { card -> repository.deleteHistory(card) },
    ) { searchScope, keyword, page ->
        repository.search(searchScope, keyword, page = page, pageSize = 20)
    }
    val state: StateFlow<ScopedSearchUiState> = holder.state

    init {
        holder.initialize(initialKeyword)
        viewModelScope.launch {
            var lastIdentity: String? = null
            app.accountStore.sessions.collect { sessions ->
                val history = sessions[AccountRole.History]
                val main = sessions[AccountRole.Main]
                val identity =
                    "${history?.accountId}:${history?.epoch ?: 0}:${main?.accountId}:${main?.epoch ?: 0}"
                if (lastIdentity == null) {
                    lastIdentity = identity
                } else if (lastIdentity != identity) {
                    lastIdentity = identity
                    holder.onAccountChanged()
                }
            }
        }
    }

    fun updateKeyword(value: String) = holder.updateKeyword(value)
    fun submit(keyword: String) = holder.submit(keyword)
    fun clearKeyword() = holder.clearKeyword()
    fun retryInitial() = holder.retryInitial()
    fun setScope(scope: SearchScope) = holder.setScope(scope)
    fun loadMore() = holder.loadMore()
    fun retryAppend() = holder.retryAppend()
    fun deleteResult(card: SearchCardDto) = holder.deleteResult(card)

    override fun onCleared() {
        holder.cancel()
        super.onCleared()
    }
}
