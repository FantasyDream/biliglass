package dev.biliglass.feature.feed

import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.feed.FeedFilter
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedRepository
import dev.biliglass.data.feed.FeedSource
import dev.biliglass.data.feed.FixedFeedSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun item(index: Int, source: String = "a"): FeedItem = FeedItem(
        id = "BV$index",
        occurrenceId = "$source:$index",
        title = "标题 $index",
        ownerName = "UP $index",
        coverRes = 0,
        durationSec = 60 + index,
        playCount = 1000L + index,
        danmakuCount = index,
    )

    private fun page(offset: Int, size: Int = 2, source: String = "a", next: String? = "c:${offset + size}", hasMore: Boolean = next != null): PageSlice<FeedItem> =
        PageSlice((offset until offset + size).map { item(it, source) }, next, hasMore)

    @Test
    fun startLoadsFirstPageAndNextPageMerges() = runTest {
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> =
                if (cursor == null) page(0) else PageSlice((2..3).map { item(it) }, null, false)
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.start()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.items.size)
        assertTrue(vm.state.value.hasMore)
        assertFalse(vm.state.value.initialLoading)

        vm.loadNext()
        advanceUntilIdle()
        assertEquals(4, vm.state.value.items.size)
        assertFalse(vm.state.value.hasMore)
    }

    @Test
    fun paginationIsSingleFlight() = runTest {
        var calls = 0
        val second = CompletableDeferred<PageSlice<FeedItem>>()
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                calls++
                return if (cursor == null) page(0) else withContext(NonCancellable) { second.await() }
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(1, calls)
        vm.loadNext()
        vm.loadNext()
        advanceUntilIdle()
        assertEquals(2, calls)
        second.complete(page(2, hasMore = false))
        advanceUntilIdle()
        assertEquals(4, vm.state.value.items.size)
        assertEquals(2, calls)
    }

    @Test
    fun lateRefreshResponseCannotOverwriteNewerGeneration() = runTest {
        val first = CompletableDeferred<PageSlice<FeedItem>>()
        val second = CompletableDeferred<PageSlice<FeedItem>>()
        var calls = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                val deferred = if (++calls == 1) first else second
                return withContext(NonCancellable) { deferred.await() }
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()
        second.complete(page(10, source = "B", hasMore = false))
        advanceUntilIdle()
        assertEquals(listOf("B:10", "B:11"), vm.state.value.items.map { it.occurrenceId })
        first.complete(page(0, source = "A", hasMore = false))
        advanceUntilIdle()
        assertEquals(listOf("B:10", "B:11"), vm.state.value.items.map { it.occurrenceId })
        assertEquals(2, vm.state.value.generation)
    }

    @Test
    fun refreshFailureKeepsExistingItems() = runTest {
        var fail = false
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                if (fail) throw IllegalArgumentException("bad payload")
                return page(0, hasMore = false)
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.items.size)
        fail = true
        vm.refresh()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.items.size)
        assertNotNull(vm.state.value.initialError)
        assertNull(vm.state.value.appendError)
        assertEquals(2, vm.state.value.items.size)
    }

    @Test
    fun duplicateOccurrencesAreMerged() = runTest {
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> =
                if (cursor == null) {
                    PageSlice(listOf(item(0), item(1), item(0)), "c1", true)
                } else {
                    PageSlice(listOf(item(1), item(2)), null, false)
                }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf("a:0", "a:1"), vm.state.value.items.map { it.occurrenceId })
        vm.loadNext()
        advanceUntilIdle()
        assertEquals(listOf("a:0", "a:1", "a:2"), vm.state.value.items.map { it.occurrenceId })
    }

    @Test
    fun stalledCursorStopsAutomaticAppendAndAllowsManualRetry() = runTest {
        var calls = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                calls++
                return if (cursor == null) PageSlice(listOf(item(0)), "same", true)
                else PageSlice(listOf(item(1)), "same", true)
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        vm.loadNext()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.items.size)
        assertTrue(vm.state.value.cursorStalled)
        val callsAfterStall = calls
        vm.loadNext()
        advanceUntilIdle()
        assertEquals(callsAfterStall, calls)
        vm.retryAppend()
        advanceUntilIdle()
        assertEquals(callsAfterStall + 1, calls)
    }

    @Test
    fun fullyFilteredPagesFetchAtMostTwoMoreAndWaitForContinue() = runTest {
        var calls = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                calls++
                val start = (calls - 1) * 2
                return PageSlice((start until start + 2).map { item(it) }, "c$calls", calls < 5)
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.setFilter(FeedFilter { false })
        vm.refresh()
        advanceUntilIdle()
        assertEquals(3, calls)
        assertTrue(vm.state.value.items.isEmpty())
        assertTrue(vm.state.value.hasMore)
        assertFalse(vm.state.value.appending)
        vm.retryAppend()
        advanceUntilIdle()
        assertEquals(5, calls)
        assertTrue(vm.state.value.items.isEmpty())
    }

    @Test
    fun updateScopeStartsNewRequest() = runTest {
        var calls = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                calls++
                return PageSlice(listOf(item(calls, source = "u$calls")), null, false)
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        vm.refresh()
        advanceUntilIdle()
        vm.updateScope(RequestScope(accountId = 2L, sessionEpoch = 1L))
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals("u2:2", vm.state.value.items.single().occurrenceId)
    }

    @Test
    fun updateScopeWithSameScopeDoesNotRefreshAgain() = runTest {
        var calls = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                calls++
                return PageSlice(listOf(item(calls)), null, false)
            }
        }
        val vm = FeedViewModel(FeedRepository(source))
        val scope = RequestScope(accountId = 1L, sessionEpoch = 3L, queryKey = "recommend")
        vm.start(scope)
        advanceUntilIdle()
        assertEquals(1, calls)
        vm.updateScope(scope)
        advanceUntilIdle()
        assertEquals(1, calls)
    }

    @Test
    fun fixedFeedSourceIsDeterministicAndCoversEdgeSamples() = runTest {
        val first = FixedFeedSource()
        val second = FixedFeedSource()
        val pageA = first.load(null, 20)
        val pageB = second.load(null, 20)
        assertEquals(pageA.items, pageB.items)
        assertEquals("fixed:20261224:20", pageA.nextCursor)

        val all = mutableListOf<FeedItem>()
        var cursor: String? = null
        do {
            val page = first.load(cursor, 20)
            all += page.items
            cursor = page.nextCursor
        } while (cursor != null)
        assertEquals(500, all.size)
        assertEquals(500, all.map { it.occurrenceId }.toSet().size)
        assertTrue(all.any { it.badCover })
        assertTrue(all.any { !it.hasAvatar })
        assertTrue(all.any { it.language == "mixed" })
        assertTrue(all.any { it.title.length > 50 })
        assertTrue(all.any { it.kind.name == "Live" })
        assertTrue(all.any { it.kind.name == "Bangumi" })
        assertTrue(all.any { it.progressPermille != null })
        assertTrue(all.any { it.pageLabel != null })
    }
}
