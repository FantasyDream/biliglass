package dev.biliglass.feature.search

import dev.biliglass.data.feed.FeedKind
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchArticleZone
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchDuration
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchQuery
import dev.biliglass.data.search.SearchUserType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchCardStateHolderTest {
    private fun page(
        bvid: String,
        page: Int = 1,
        numPages: Int = 2,
        type: SearchContentType = SearchContentType.Video,
    ): SearchCardPage = SearchCardPage(
        page = page,
        numPages = numPages,
        numResults = 1,
        items = listOf(
            SearchCardDto(
                type = type,
                id = if (type == SearchContentType.Video) bvid else "ss:1",
                title = "标题-$bvid",
                bvid = if (type == SearchContentType.Video) bvid else null,
                seasonId = if (type == SearchContentType.Bangumi) 1L else null,
                durationSec = 100,
                playCount = 1000,
                danmakuCount = 10,
            ),
        ),
    )

    @Test
    fun filterChangesTriggerRealQueriesAndIgnoreStaleResponse() = runTest {
        val queries = mutableListOf<SearchQuery>()
        val first = CompletableDeferred<ApiResult<SearchCardPage>>()
        var calls = 0
        val holder = SearchStateHolder(
            scope = this,
            pageSize = 20,
            search = { _, _ -> error("legacy search should not be used when cards loader exists") },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            searchCards = { query, page ->
                queries += query
                calls++
                if (calls == 1) first.await() else ApiResult.Success(page(bvid = "BVclick", page = page))
            },
        )
        holder.initialize("猫")
        runCurrent()
        assertEquals(1, queries.size)
        assertEquals(SearchOrder.Default, queries.first().order)

        holder.setOrder(SearchOrder.Click)
        runCurrent()
        assertEquals(2, queries.size)
        assertEquals(SearchOrder.Click, queries[1].order)
        assertEquals(SearchOrder.Click, holder.state.value.order)
        assertEquals(listOf("BVclick"), holder.state.value.results.map { it.bvid })

        first.complete(ApiResult.Success(page(bvid = "BVstale")))
        runCurrent()
        assertEquals(listOf("BVclick"), holder.state.value.results.map { it.bvid })
    }

    @Test
    fun typeSwitchMapsNonVideoCardsAndHistoryChangesAreReported() = runTest {
        val historyReports = mutableListOf<List<String>>()
        val holder = SearchStateHolder(
            scope = this,
            pageSize = 20,
            search = { _, _ -> error("legacy search should not be used") },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            searchCards = { query, page ->
                if (query.type == SearchContentType.Bangumi) {
                    ApiResult.Success(page(bvid = "BV1", type = SearchContentType.Bangumi))
                } else {
                    ApiResult.Success(page(bvid = "BV1", page = page))
                }
            },
            initialHistory = listOf("旧词"),
            onHistoryChanged = { historyReports += it },
        )
        holder.initialize("")
        holder.updateQuery("新词")
        holder.submit("新词")
        advanceUntilIdle()
        assertEquals(listOf("新词", "旧词"), holder.state.value.history)
        assertEquals(listOf("新词", "旧词"), historyReports.last())
        assertEquals(listOf("BV1"), holder.state.value.results.map { it.bvid })

        holder.setType(SearchContentType.Bangumi)
        advanceUntilIdle()
        val card = holder.state.value.results.single()
        assertEquals(FeedKind.Bangumi, card.kind)
        assertEquals(1L, card.seasonId)
        assertEquals("search:media_bangumi:ss:1", card.occurrenceId)

        holder.dismissResult(card.occurrenceId)
        assertTrue(holder.state.value.results.isEmpty())
        assertEquals(0, holder.state.value.numResults)
    }

    @Test
    fun filtersAreRetainedPerTypeAndResetOnlyCurrentType() = runTest {
        val queries = mutableListOf<SearchQuery>()
        val holder = SearchStateHolder(
            scope = this,
            pageSize = 20,
            search = { _, _ -> error("legacy search should not be used") },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            searchCards = { query, page ->
                queries += query
                ApiResult.Success(page(bvid = "BV1", page = page, type = query.type))
            },
        )
        holder.initialize("猫")
        advanceUntilIdle()

        holder.setOrder(SearchOrder.Click)
        holder.setDuration(SearchDuration.Over60)
        advanceUntilIdle()

        holder.setType(SearchContentType.User)
        advanceUntilIdle()
        assertEquals(SearchOrder.Default, holder.state.value.order)
        holder.setUserType(SearchUserType.Verified)
        advanceUntilIdle()
        assertEquals(SearchUserType.Verified, queries.last().userType)

        holder.setType(SearchContentType.Article)
        advanceUntilIdle()
        holder.setArticleZone(SearchArticleZone.Tech)
        advanceUntilIdle()
        assertEquals(SearchArticleZone.Tech, queries.last().articleZone)

        holder.setType(SearchContentType.Video)
        advanceUntilIdle()
        assertEquals(SearchOrder.Click, holder.state.value.order)
        assertEquals(SearchDuration.Over60, holder.state.value.durationFilter)
        assertEquals(SearchOrder.Click, queries.last().order)
        assertEquals(SearchDuration.Over60, queries.last().duration)

        holder.resetFilters()
        advanceUntilIdle()
        assertEquals(SearchOrder.Default, holder.state.value.order)
        assertEquals(SearchDuration.All, holder.state.value.durationFilter)

        holder.setType(SearchContentType.User)
        advanceUntilIdle()
        assertEquals(SearchUserType.Verified, holder.state.value.userType)

        holder.setType(SearchContentType.Article)
        advanceUntilIdle()
        assertEquals(SearchArticleZone.Tech, holder.state.value.articleZone)
    }
}
