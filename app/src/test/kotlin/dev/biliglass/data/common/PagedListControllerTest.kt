package dev.biliglass.data.common

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PagedListControllerTest {
    @Test
    fun manualCompletionSequenceKeepsNewestGenerationOnly() = runTest {
        val deferred = ArrayDeque<CompletableDeferred<Result<PageSlice<String>>>>()
        val controller = PagedListController(
            scope = this,
            keyOf = { it },
            load = { _, _, _ ->
                val next = CompletableDeferred<Result<PageSlice<String>>>()
                deferred.addLast(next)
                withContext(NonCancellable) { next.await() }
            },
        )
        controller.refresh() // A
        advanceUntilIdle()
        controller.refresh() // B
        advanceUntilIdle()
        assertEquals(2, deferred.size)
        deferred[1].complete(Result.success(PageSlice(listOf("B1"), null, false)))
        advanceUntilIdle()
        assertEquals(listOf("B1"), controller.state.value.items)
        assertNull(controller.state.value.initialError)
        deferred[0].complete(Result.failure(DomainException(DomainError.Offline())))
        advanceUntilIdle()
        assertEquals(listOf("B1"), controller.state.value.items)
        assertNull(controller.state.value.initialError)
        assertEquals(2, controller.state.value.generation)
    }

    @Test
    fun filteredEmptyPageStopsAfterTwoExtraPages() = runTest {
        var calls = 0
        val controller = PagedListController(
            scope = this,
            keyOf = { it: String -> it },
            load = { _, _, _ ->
                calls++
                Result.success(PageSlice(listOf("item$calls"), "c$calls", calls < 10))
            },
        )
        controller.setFilter { false }
        controller.refresh()
        advanceUntilIdle()
        assertEquals(3, calls)
        assertEquals(emptyList<String>(), controller.state.value.items)
        assertEquals(true, controller.state.value.hasMore)
    }

    @Test
    fun cachedFirstPageShowsBeforeNetworkAndScopeChangeClearsPreviousIdentity() = runTest {
        val deferred = ArrayDeque<CompletableDeferred<Result<PageSlice<String>>>>()
        val loggedScopes = mutableListOf<String>()
        val controller = PagedListController(
            scope = this,
            keyOf = { it: String -> it },
            load = { scope, _, _ ->
                val next = CompletableDeferred<Result<PageSlice<String>>>()
                deferred.addLast(next)
                loggedScopes.add("${scope.accountId}:${scope.queryKey}")
                withContext(NonCancellable) { next.await() }
            },
        )
        controller.start(
            RequestScope(accountId = 1L, queryKey = "recommend"),
            PageSlice(listOf("cached"), "cached-cursor", true),
        )
        runCurrent()
        assertEquals(listOf("cached"), controller.state.value.items)
        assertEquals(true, controller.state.value.refreshing)
        deferred[0].complete(Result.success(PageSlice(listOf("fresh"), null, false)))
        advanceUntilIdle()
        assertEquals(listOf("fresh"), controller.state.value.items)
        assertEquals(listOf("1:recommend"), loggedScopes)

        controller.updateScope(RequestScope(accountId = 2L, queryKey = "recommend"))
        assertEquals(emptyList<String>(), controller.state.value.items)
        assertEquals(true, controller.state.value.initialLoading)
        runCurrent()
        assertEquals(listOf("1:recommend", "2:recommend"), loggedScopes)
        deferred[1].complete(Result.success(PageSlice(listOf("other"), null, false)))
        advanceUntilIdle()
        assertEquals(listOf("other"), controller.state.value.items)
    }

    @Test
    fun repeatedStartWithSameScopeKeepsLoadedPagesWithoutRefetching() = runTest {
        var calls = 0
        val controller = PagedListController(
            scope = this,
            keyOf = { it: String -> it },
            load = { _, _, _ ->
                calls++
                Result.success(PageSlice(listOf("page-$calls"), null, false))
            },
        )
        controller.start()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(listOf("page-1"), controller.state.value.items)

        controller.start()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(listOf("page-1"), controller.state.value.items)
    }
}
