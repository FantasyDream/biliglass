package dev.biliglass.feature.search

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScopedSearchStateHolderTest {
    private fun page(title: String, hasMore: Boolean = false): SearchCardPage = SearchCardPage(
        page = 1,
        numPages = if (hasMore) 2 else 1,
        numResults = 1,
        items = listOf(
            SearchCardDto(
                type = SearchContentType.Video,
                id = "fav:$title",
                title = title,
                bvid = "BV$title",
            ),
        ),
        hasMore = hasMore,
    )

    @Test
    fun initializeLoadsAllAndOldKeywordResponsesAreIgnored() = runTest {
        val first = CompletableDeferred<ApiResult<SearchCardPage>>()
        var call = 0
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.Favorites,
            pageSize = 20,
        ) { _, keyword, _ ->
            call++
            if (call == 1) first.await() else ApiResult.Success(page("keyword-$keyword"))
        }
        holder.initialize()
        runCurrent()
        assertTrue(holder.state.value.loading)
        holder.submit("猫")
        runCurrent()
        assertEquals("keyword-猫", holder.state.value.results.single().title)
        assertEquals("猫", holder.state.value.submitted)
        first.complete(ApiResult.Success(page("all")))
        advanceUntilIdle()
        assertEquals("keyword-猫", holder.state.value.results.single().title)
        assertFalse(holder.state.value.loading)
    }

    @Test
    fun loginRequiredFailureSetsFlagAndLoadsMoreUsesNextPage() = runTest {
        val loginFailure = ApiResult.Failure(
            error = DomainError.LoginExpired(message = "登录后可搜索历史"),
            layer = FailureLayer.Business,
        )
        val loginHolder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.History,
            pageSize = 20,
        ) { _, _, _ -> loginFailure }
        loginHolder.initialize()
        advanceUntilIdle()
        assertTrue(loginHolder.state.value.loginRequired)
        assertEquals("登录后可搜索历史", loginHolder.state.value.error)

        val pages = mutableListOf<Int>()
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.Later,
            pageSize = 20,
        ) { _, _, page ->
            pages += page
            if (page == 1) ApiResult.Success(page("第一页", hasMore = true))
            else ApiResult.Success(page("第二页", hasMore = false).copy(page = 2))
        }
        holder.initialize()
        advanceUntilIdle()
        assertTrue(holder.state.value.hasMore)
        holder.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), pages)
        assertEquals(listOf("第一页", "第二页"), holder.state.value.results.map { it.title })
        assertFalse(holder.state.value.hasMore)
    }

    @Test
    fun deletingHistoryRemovesCardOnlyAfterSuccess() = runTest {
        val historyCard = SearchCardDto(
            type = SearchContentType.Video,
            id = "history:archive_1",
            title = "历史视频",
            bvid = "BV1history",
            deleteKey = "archive_1",
        )
        val historyPage = SearchCardPage(
            page = 1,
            numPages = 1,
            numResults = 1,
            items = listOf(historyCard),
            hasMore = false,
        )
        var failDelete = true
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.History,
            pageSize = 20,
            delete = { card ->
                if (failDelete) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure(message = "删除失败", diagnosticId = "test"),
                        layer = FailureLayer.Protocol,
                    )
                } else {
                    assertTrue(card.deleteKey == "archive_1")
                    ApiResult.Success(Unit)
                }
            },
        ) { _, _, _ -> ApiResult.Success(historyPage) }
        holder.initialize()
        advanceUntilIdle()
        assertEquals(1, holder.state.value.results.size)

        holder.deleteResult(historyCard)
        advanceUntilIdle()
        assertEquals(1, holder.state.value.results.size)
        assertEquals("删除失败", holder.state.value.actionError)

        failDelete = false
        holder.deleteResult(historyCard)
        advanceUntilIdle()
        assertTrue(holder.state.value.results.isEmpty())
        assertEquals(0, holder.state.value.numResults)
        assertNull(holder.state.value.actionError)
    }

    @Test
    fun eachScopeKeepsItsOwnKeywordResultsWithoutRefetching() = runTest {
        var calls = 0
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.Favorites,
            pageSize = 20,
        ) { scope, keyword, _ ->
            calls++
            ApiResult.Success(page("${scope.name}-$keyword"))
        }
        holder.initialize()
        advanceUntilIdle()
        holder.submit("猫")
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals("猫", holder.state.value.submitted)

        holder.setScope(SearchScope.History)
        advanceUntilIdle()
        assertEquals(3, calls)
        assertEquals(SearchScope.History, holder.state.value.scope)
        holder.updateKeyword("狗")
        holder.submit("狗")
        advanceUntilIdle()
        assertEquals(4, calls)

        holder.setScope(SearchScope.Favorites)
        runCurrent()
        assertEquals(4, calls)
        assertEquals(SearchScope.Favorites, holder.state.value.scope)
        assertEquals("猫", holder.state.value.submitted)
        assertEquals("Favorites-猫", holder.state.value.results.single().title)

        holder.setScope(SearchScope.History)
        runCurrent()
        assertEquals(4, calls)
        assertEquals("狗", holder.state.value.submitted)
        assertEquals("History-狗", holder.state.value.results.single().title)
    }

    @Test
    fun switchingAwayDuringReloadRefetchesInsteadOfRestoringEmptyScope() = runTest {
        val blocked = CompletableDeferred<ApiResult<SearchCardPage>>()
        var favoriteCatCalls = 0
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.Favorites,
            pageSize = 20,
        ) { scope, keyword, _ ->
            when {
                scope == SearchScope.Favorites && keyword == "猫" -> {
                    favoriteCatCalls++
                    if (favoriteCatCalls == 1) blocked.await() else ApiResult.Success(page("Favorites-猫"))
                }
                scope == SearchScope.Favorites -> ApiResult.Success(page("Favorites-all"))
                else -> ApiResult.Success(page("History-all"))
            }
        }
        holder.initialize()
        advanceUntilIdle()
        holder.submit("猫")
        runCurrent()
        assertTrue(holder.state.value.loading)

        holder.setScope(SearchScope.History)
        advanceUntilIdle()
        holder.setScope(SearchScope.Favorites)
        advanceUntilIdle()

        assertEquals(2, favoriteCatCalls)
        assertEquals("Favorites-猫", holder.state.value.results.single().title)
        assertFalse(holder.state.value.loading)
    }

    @Test
    fun newSearchClearsPendingDeleteAndActionError() = runTest {
        val historyCard = SearchCardDto(
            type = SearchContentType.Video,
            id = "history:archive_1",
            title = "历史视频",
            bvid = "BV1history",
            deleteKey = "archive_1",
        )
        val historyPage = SearchCardPage(
            page = 1,
            numPages = 1,
            numResults = 1,
            items = listOf(historyCard),
            hasMore = false,
        )
        val pendingDelete = CompletableDeferred<ApiResult<Unit>>()
        var deferredDelete = false
        var failDelete = true
        val holder = ScopedSearchStateHolder(
            scope = this,
            initialScope = SearchScope.History,
            pageSize = 20,
            delete = { _ ->
                when {
                    deferredDelete -> pendingDelete.await()
                    failDelete -> ApiResult.Failure(
                        error = DomainError.ProtocolFailure(message = "删除失败", diagnosticId = "test"),
                        layer = FailureLayer.Protocol,
                    )
                    else -> ApiResult.Success(Unit)
                }
            },
        ) { _, _, _ -> ApiResult.Success(historyPage) }

        holder.initialize()
        advanceUntilIdle()
        holder.deleteResult(historyCard)
        advanceUntilIdle()
        assertEquals("删除失败", holder.state.value.actionError)

        holder.submit("猫")
        advanceUntilIdle()
        assertNull(holder.state.value.actionError)

        deferredDelete = true
        failDelete = false
        holder.deleteResult(historyCard)
        runCurrent()
        assertEquals(historyCard.id, holder.state.value.deletingId)

        holder.submit("狗")
        advanceUntilIdle()
        assertNull(holder.state.value.deletingId)
        assertEquals("狗", holder.state.value.submitted)
        pendingDelete.complete(ApiResult.Success(Unit))
        runCurrent()
    }
}
