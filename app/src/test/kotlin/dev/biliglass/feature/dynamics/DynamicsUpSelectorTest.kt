package dev.biliglass.feature.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.DynamicUp
import dev.biliglass.data.dynamics.DynamicUpPage
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicsUpSelectorTest {
    @Test
    fun loadDynamicsUpPagesCollectsEveryPageAndDeduplicates() = runTest {
        val offsets = mutableListOf<String?>()
        val updates = mutableListOf<DynamicsUpLoadState>()
        val result = loadDynamicsUpPages(
            initial = DynamicsUpLoadState(ownerId = 10L, loading = true),
            isCurrent = { true },
            loadPage = { offset ->
                offsets += offset
                when (offset) {
                    null -> ApiResult.Success(
                        DynamicUpPage(
                            items = listOf(up(1L), up(2L)),
                            offset = "page-2",
                            hasMore = true,
                        ),
                    )
                    "page-2" -> ApiResult.Success(
                        DynamicUpPage(
                            items = listOf(up(2L), up(3L)),
                            offset = "page-3",
                            hasMore = true,
                        ),
                    )
                    else -> ApiResult.Success(
                        DynamicUpPage(
                            items = listOf(up(4L)),
                            offset = null,
                            hasMore = false,
                        ),
                    )
                }
            },
            onUpdate = { updates += it },
        )

        assertEquals(listOf(null, "page-2", "page-3"), offsets)
        assertEquals(listOf(1L, 2L, 3L, 4L), result.items.map { it.mid })
        assertEquals(3, updates.size)
        assertTrue(result.done)
        assertFalse(result.loading)
        assertNull(result.nextOffset)
        assertNull(result.errorMessage)
    }

    @Test
    fun loadDynamicsUpPagesStopsWhenServerRepeatsOffset() = runTest {
        var calls = 0
        val result = loadDynamicsUpPages(
            initial = DynamicsUpLoadState(ownerId = 10L, loading = true),
            isCurrent = { true },
            loadPage = { offset ->
                calls += 1
                ApiResult.Success(
                    DynamicUpPage(
                        items = listOf(up(if (offset == null) 1L else 2L)),
                        offset = "same",
                        hasMore = true,
                    ),
                )
            },
            onUpdate = {},
        )

        assertEquals(2, calls)
        assertEquals(listOf(1L, 2L), result.items.map { it.mid })
        assertTrue(result.done)
        assertNull(result.nextOffset)
    }

    @Test
    fun loadDynamicsUpPagesKeepsPartialDataAndResumesAfterFailure() = runTest {
        val offsets = mutableListOf<String?>()
        val first = loadDynamicsUpPages(
            initial = DynamicsUpLoadState(ownerId = 10L, loading = true),
            isCurrent = { true },
            loadPage = { offset ->
                offsets += offset
                when (offset) {
                    null -> ApiResult.Success(
                        DynamicUpPage(
                            items = listOf(up(1L)),
                            offset = "page-2",
                            hasMore = true,
                        ),
                    )
                    else -> failure("第二页失败")
                }
            },
            onUpdate = {},
        )

        assertEquals(listOf(null, "page-2"), offsets)
        assertEquals(listOf(1L), first.items.map { it.mid })
        assertEquals("page-2", first.nextOffset)
        assertEquals("第二页失败", first.errorMessage)
        assertFalse(first.loading)
        assertFalse(first.done)

        val retry = loadDynamicsUpPages(
            initial = first.copy(loading = true, errorMessage = null),
            isCurrent = { true },
            loadPage = { offset ->
                offsets += offset
                ApiResult.Success(
                    DynamicUpPage(
                        items = listOf(up(2L)),
                        offset = null,
                        hasMore = false,
                    ),
                )
            },
            onUpdate = {},
        )

        assertEquals(listOf(null, "page-2", "page-2"), offsets)
        assertEquals(listOf(1L, 2L), retry.items.map { it.mid })
        assertTrue(retry.done)
        assertFalse(retry.loading)
        assertNull(retry.errorMessage)
    }

    @Test
    fun loadDynamicsUpPagesDoesNotPublishAStaleAccountResult() = runTest {
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<ApiResult<DynamicUpPage>>()
        val updates = mutableListOf<DynamicsUpLoadState>()
        var current = true
        val job = async {
            loadDynamicsUpPages(
                initial = DynamicsUpLoadState(ownerId = 10L, loading = true),
                isCurrent = { current },
                loadPage = {
                    started.complete(Unit)
                    response.await()
                },
                onUpdate = { updates += it },
            )
        }
        started.await()
        current = false
        response.complete(
            ApiResult.Success(
                DynamicUpPage(items = listOf(up(1L)), offset = null, hasMore = false),
            ),
        )

        val result = job.await()
        assertTrue(updates.isEmpty())
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun feedRequestClockRejectsStaleAccountFilterAndRefreshPages() {
        val clock = DynamicsFeedRequestClock()
        val first = requireNotNull(
            clock.sync(DynamicsFeedQuery(accountId = 1L, tab = DynamicsFeedTab.All, hostMid = null)),
        )
        assertTrue(clock.isCurrent(first))
        assertEquals(first, clock.sync(first.query))

        val otherAccount = requireNotNull(
            clock.sync(DynamicsFeedQuery(accountId = 2L, tab = DynamicsFeedTab.All, hostMid = null)),
        )
        assertFalse(clock.isCurrent(first))
        assertTrue(clock.isCurrent(otherAccount))

        val otherFilter = requireNotNull(
            clock.sync(DynamicsFeedQuery(accountId = 2L, tab = DynamicsFeedTab.All, hostMid = 99L)),
        )
        assertFalse(clock.isCurrent(otherAccount))
        assertTrue(clock.isCurrent(otherFilter))

        clock.invalidate()
        assertFalse(clock.isCurrent(otherFilter))
        val refreshed = requireNotNull(clock.sync(otherFilter.query))
        assertTrue(clock.isCurrent(refreshed))
        assertFalse(clock.isCurrent(otherFilter))
    }

    @Test
    fun selectingTheSameUpAgainCancelsOnlyTheSelection() {
        val target = DynamicUp(mid = 1L, name = "目标 UP")
        val selected = toggleDynamicsUpSelection(current = null, target = target, accountId = 10L)
        assertEquals(target, selected.up)
        assertEquals(10L, selected.ownerId ?: -1L)

        val cleared = toggleDynamicsUpSelection(current = selected.up, target = target, accountId = 10L)
        assertNull(cleared.up)
        assertNull(cleared.ownerId)
        assertNull(toggleDynamicsUpSelection(current = target, target = target, accountId = null).up)
    }

    @Test
    fun upListAndSelectionAreScopedToCurrentAccount() {
        val selected = DynamicUp(mid = 1L, name = "当前 UP")
        assertEquals(selected, scopedSelectedUp(selected, 10L, 10L, true))
        assertNull(scopedSelectedUp(selected, 10L, 20L, true))
        assertNull(scopedSelectedUp(selected, 10L, 10L, false))

        val previousAccount = DynamicsUpLoadState(
            ownerId = 10L,
            items = listOf(selected),
            loading = false,
            done = true,
        )
        val switched = visibleDynamicsUpState(previousAccount, 20L, true)
        assertTrue(switched.items.isEmpty())
        assertTrue(switched.loading)
        val guest = visibleDynamicsUpState(previousAccount, 10L, false)
        assertTrue(guest.items.isEmpty())
        assertFalse(guest.loading)
    }

    private fun up(mid: Long) = DynamicUp(mid = mid, name = "UP $mid")

    private fun failure(message: String) = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message),
        layer = FailureLayer.Protocol,
    )
}
