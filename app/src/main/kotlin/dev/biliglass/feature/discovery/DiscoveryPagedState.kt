package dev.biliglass.feature.discovery

import dev.biliglass.data.common.DomainException
import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.PagedListController
import dev.biliglass.data.common.PagedState
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.network.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** Thin API-result adapter over the shared [PagedListController] contract. */
class DiscoveryPagedState<T>(
    scope: CoroutineScope,
    pageSize: Int = 20,
    keyOf: (T) -> Any,
    private val load: suspend (page: Int, limit: Int) -> ApiResult<PageSlice<T>>,
) {
    private val controller = PagedListController<T>(scope, keyOf, pageSize) { _, cursor, limit ->
        val page = cursor?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        when (val result = load(page, limit)) {
            is ApiResult.Failure -> Result.failure(DomainException(result.error))
            is ApiResult.Success -> Result.success(result.value)
        }
    }

    val state: StateFlow<PagedState<T>> = controller.state

    fun start() = controller.start(RequestScope())

    fun refresh() = controller.refresh()

    fun loadNext(manual: Boolean = false) = controller.loadNext(manual)

    fun retryInitial() = controller.retryInitial()

    fun retryAppend() = controller.retryAppend()

    fun setFilter(filter: (T) -> Boolean) = controller.setFilter(filter)
}
