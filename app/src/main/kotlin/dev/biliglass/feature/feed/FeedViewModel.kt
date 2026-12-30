package dev.biliglass.feature.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.biliglass.data.common.PagedListController
import dev.biliglass.data.common.PagedState
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.feed.FeedFilter
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

typealias FeedUiState = PagedState<FeedItem>

/** Feed state is the shared pagination machine with occurrence-id merging and home filter support. */
class FeedViewModel(
    private val repository: FeedRepository,
    pageSize: Int = 20,
) : ViewModel() {
    private val controller = PagedListController<FeedItem>(
        scope = viewModelScope,
        keyOf = { it.occurrenceId },
        pageSize = pageSize,
        load = { scope, cursor, limit -> repository.loadPage(scope, cursor, limit) },
    )
    val state: StateFlow<FeedUiState> = controller.state
    private var requestedScope: RequestScope? = null
    private var cacheRequestGeneration = 0

    fun start(scope: RequestScope? = null) {
        val target = scope ?: RequestScope()
        if (requestedScope == target && repository.hasCache) return
        requestedScope = target
        if (!repository.hasCache) {
            controller.start(target)
            return
        }
        val requestGeneration = ++cacheRequestGeneration
        controller.resetForScope(target)
        viewModelScope.launch {
            val cached = runCatching { repository.loadCached(target) }.getOrNull()
            if (requestGeneration != cacheRequestGeneration) return@launch
            controller.start(target, cached)
        }
    }

    fun setFilter(filter: FeedFilter) = controller.setFilter(filter::keep)

    fun updateScope(scope: RequestScope) = start(scope)

    fun refresh() = controller.refresh()

    fun loadNext(manual: Boolean = false) = controller.loadNext(manual)

    fun retryInitial() = controller.retryInitial()

    fun retryAppend() = controller.retryAppend()
}
