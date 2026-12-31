package dev.biliglass.feature.search

import dev.biliglass.data.contract.SearchItemDto
import dev.biliglass.data.contract.SearchPageDto
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.search.SearchArticleZone
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchDuration
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchPubTime
import dev.biliglass.data.search.SearchQuery
import dev.biliglass.data.search.SearchZone
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchStateHolderTest {
    private fun item(id: Long): SearchItemDto = SearchItemDto(
        aid = id,
        bvid = "BV$id",
        title = "title $id",
        pic = null,
        durationSeconds = 60,
        author = "author",
        mid = 1,
        play = 10,
        danmaku = 1,
        description = null,
        pubdate = null,
    )

    private fun page(
        keyword: String,
        page: Int,
        numPages: Int = 3,
        ids: List<Long> = listOf(1, 2),
    ): SearchPageDto = SearchPageDto(
        page = page,
        numPages = numPages,
        numResults = 6,
        items = ids.map { id -> item(id) },
    )

    private fun failure(message: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = "test"),
        layer = FailureLayer.Protocol,
    )

    @Test
    fun lateOldQueryResponseCannotOverwriteNewQuery() = runTest {
        val first = CompletableDeferred<ApiResult<SearchPageDto>>()
        val second = CompletableDeferred<ApiResult<SearchPageDto>>()
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, _ -> if (keyword == "A") first.await() else second.await() },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
        )
        holder.initialize("A")
        runCurrent()
        holder.submit("B")
        runCurrent()
        second.complete(ApiResult.Success(page("B", 1, ids = listOf(20, 21))))
        runCurrent()
        assertEquals(listOf("search:BV20", "search:BV21"), holder.state.value.results.map { it.occurrenceId })
        first.complete(ApiResult.Success(page("A", 1, ids = listOf(10))))
        runCurrent()
        assertEquals("B", holder.state.value.submitted)
        assertEquals(listOf("search:BV20", "search:BV21"), holder.state.value.results.map { it.occurrenceId })
    }

    @Test
    fun clearingCancelsResultsAndSubmittedQuery() = runTest {
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, _ -> ApiResult.Success(page(keyword, 1)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
        )
        holder.initialize("cat")
        advanceUntilIdle()
        assertEquals(2, holder.state.value.results.size)
        holder.updateQuery("")
        advanceUntilIdle()
        assertEquals("", holder.state.value.query)
        assertEquals("", holder.state.value.submitted)
        assertTrue(holder.state.value.results.isEmpty())
        assertNull(holder.state.value.initialError)
    }

    @Test
    fun appendFailureKeepsExistingResultsAndRetryLoadsOnlyFailedPage() = runTest {
        var failPage2 = true
        var maxPage = 0
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page ->
                maxPage = maxOf(maxPage, page)
                if (page == 2 && failPage2) {
                    failure("第二页失败")
                } else {
                    ApiResult.Success(page(keyword, page, ids = if (page == 1) listOf(1, 2) else listOf(3, 4)))
                }
            },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
        )
        holder.initialize("cat")
        advanceUntilIdle()
        assertEquals(2, holder.state.value.results.size)
        holder.loadMore()
        advanceUntilIdle()
        assertEquals(2, holder.state.value.results.size)
        assertEquals("第二页失败", holder.state.value.appendError)
        assertNull(holder.state.value.initialError)
        failPage2 = false
        holder.retryAppend()
        advanceUntilIdle()
        assertEquals(4, holder.state.value.results.size)
        assertEquals(2, maxPage)
        assertNull(holder.state.value.appendError)
    }

    @Test
    fun suggestionsAreDebouncedAndIgnoreStaleTerms() = runTest {
        var suggestCalls = 0
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, _ -> ApiResult.Success(page(keyword, 1)) },
            suggest = { term ->
                suggestCalls++
                ApiResult.Success(listOf(term, "$term-1", "$term-2"))
            },
            hot = { ApiResult.Success(emptyList()) },
        )
        holder.updateQuery("ca")
        advanceTimeBy(100)
        assertEquals(0, suggestCalls)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(1, suggestCalls)
        assertEquals(listOf("ca-1", "ca-2"), holder.state.value.suggestions)
        holder.updateQuery("cat")
        advanceTimeBy(199)
        runCurrent()
        assertEquals(1, suggestCalls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("cat-1", "cat-2"), holder.state.value.suggestions)
    }

    @Test
    fun blankSubmissionSearchesDefaultAndManualTimePhrasesArePreserved() = runTest {
        val requests = mutableListOf<String>()
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page ->
                requests += keyword
                ApiResult.Success(page(keyword, page))
            },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            defaultWord = { ApiResult.Success("默认搜索词") },
        )
        holder.initialize("")
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        holder.submit(" ")
        advanceUntilIdle()
        assertEquals("默认搜索词", holder.state.value.query)
        holder.submit("回到24小时前")
        advanceUntilIdle()
        assertEquals(listOf("默认搜索词", "回到24小时前"), requests)
        assertEquals(requests.reversed(), holder.state.value.history)
    }

    @Test
    fun hotFailureShowsFallbackWordsAndDefaultWordIsIndependent() = runTest {
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page -> ApiResult.Success(page(keyword, page)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { failure("热搜失败") },
            defaultWord = { ApiResult.Success("默认搜索词") },
        )
        holder.initialize("")
        advanceUntilIdle()
        assertTrue(holder.state.value.hotWords.isNotEmpty())
        assertEquals("热搜失败", holder.state.value.hotError)
        assertEquals("默认搜索词", holder.state.value.defaultWord)
    }

    @Test
    fun failedDefaultWordAndEmptyHotWordsUseSafeFallbacks() = runTest {
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page -> ApiResult.Success(page(keyword, page)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            defaultWord = { failure("默认词失败") },
        )
        holder.initialize("")
        advanceUntilIdle()
        assertEquals("B站热门", holder.state.value.defaultWord)
        assertTrue(holder.state.value.hotWords.isNotEmpty())
    }

    @Test
    fun historyRulesPreventRecordingWhenDisabled() = runTest {
        val reports = mutableListOf<List<String>>()
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page -> ApiResult.Success(page(keyword, page)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            onHistoryChanged = { reports += it },
            allowHistory = { false },
        )
        holder.initialize("隐私搜索")
        advanceUntilIdle()
        holder.submit("另一个词")
        advanceUntilIdle()
        assertTrue(holder.state.value.history.isEmpty())
        assertTrue(reports.isEmpty())
    }

    @Test
    fun aggregateTypeSwitchesToConcreteQueryWhenFilterIsApplied() = runTest {
        val queries = mutableListOf<SearchQuery>()
        val holder = SearchStateHolder(
            scope = this,
            pageSize = 20,
            search = { _, _ -> error("cards loader should be used") },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            searchCards = { query, page ->
                queries += query
                ApiResult.Success(
                    SearchCardPage(
                        page = page,
                        numPages = 1,
                        numResults = 0,
                        items = emptyList(),
                    ),
                )
            },
        )
        holder.initialize("猫")
        advanceUntilIdle()
        holder.setType(SearchContentType.All)
        advanceUntilIdle()
        assertEquals(SearchContentType.All, holder.state.value.type)
        assertEquals(SearchContentType.All, queries.last().type)

        holder.setOrder(SearchOrder.Click)
        advanceUntilIdle()
        assertEquals(SearchContentType.All, holder.state.value.type)
        assertEquals(SearchContentType.Video, queries.last().type)
        assertEquals(SearchOrder.Click, queries.last().order)

        holder.setArticleZone(SearchArticleZone.Tech)
        advanceUntilIdle()
        assertEquals(SearchContentType.Article, holder.state.value.type)
        assertEquals(SearchArticleZone.Tech, queries.last().articleZone)

        holder.setType(SearchContentType.Video)
        advanceUntilIdle()
        assertEquals(SearchOrder.Default, holder.state.value.order)
        holder.setOrder(SearchOrder.Pubdate)
        advanceUntilIdle()
        assertEquals(SearchContentType.Video, queries.last().type)
        assertEquals(SearchOrder.Pubdate, queries.last().order)

        holder.setType(SearchContentType.All)
        advanceUntilIdle()
        assertEquals(SearchOrder.Click, holder.state.value.order)
        assertEquals(SearchContentType.Video, queries.last().type)
    }

    @Test
    fun exactVideoAndArticleIdsResolveToConcreteDestinations() {
        assertEquals(VideoDetail(bvid = "BV1xx411c7mD"), exactSearchDestination("bv1xx411c7mD", SearchContentType.All))
        assertEquals(VideoDetail(bvid = "BV1xx411c7mD"), exactSearchDestination("BV1xx411c7mD", SearchContentType.Video))
        assertEquals(VideoDetail(aid = 170001L), exactSearchDestination("av170001", SearchContentType.All))
        assertEquals(null, exactSearchDestination("BV1xx411c7mD", SearchContentType.User))
        assertEquals(ArticleDetail(123456L), exactSearchDestination("cv123456", SearchContentType.Article))
        assertEquals(ArticleDetail(123456L), exactSearchDestination("cvid123456", SearchContentType.Article))
        assertEquals(null, exactSearchDestination("cv123456", SearchContentType.Video))
    }

    @Test
    fun searchRecommendLoadsIndependentlyFromHotWords() = runTest {
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page -> ApiResult.Success(page(keyword, page)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { failure("热搜失败") },
            recommend = { ApiResult.Success(listOf("发现A", "发现B")) },
        )
        holder.initialize("")
        advanceUntilIdle()
        assertEquals(listOf("发现A", "发现B"), holder.state.value.recommendWords)
        assertEquals("热搜失败", holder.state.value.hotError)
        assertNull(holder.state.value.recommendError)
        assertTrue(holder.state.value.hotWords.isNotEmpty())
    }

    @Test
    fun refreshFailureKeepsPreviouslyLoadedHotAndRecommendWords() = runTest {
        var fail = false
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, page -> ApiResult.Success(page(keyword, page)) },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { if (fail) failure("热搜失败") else ApiResult.Success(listOf("热词A", "热词B")) },
            recommend = { if (fail) failure("发现失败") else ApiResult.Success(listOf("发现A")) },
        )
        holder.initialize("")
        advanceUntilIdle()
        assertEquals(listOf("热词A", "热词B"), holder.state.value.hotWords)
        assertEquals(listOf("发现A"), holder.state.value.recommendWords)

        fail = true
        holder.loadHot()
        holder.rotateRecommend()
        advanceUntilIdle()
        assertEquals(listOf("热词A", "热词B"), holder.state.value.hotWords)
        assertEquals(listOf("发现A"), holder.state.value.recommendWords)
        assertEquals("热搜失败", holder.state.value.hotError)
        assertEquals("发现失败", holder.state.value.recommendError)
    }

    @Test
    fun applyVideoFiltersBatchesChangesAndSkipsNoOp() = runTest {
        val queries = mutableListOf<SearchQuery>()
        val holder = SearchStateHolder(
            scope = this,
            pageSize = 20,
            search = { _, _ -> error("cards loader should be used") },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
            recommend = { ApiResult.Success(emptyList()) },
            searchCards = { query, page ->
                queries += query
                ApiResult.Success(
                    SearchCardPage(
                        page = page,
                        numPages = 1,
                        numResults = 0,
                        items = emptyList(),
                    ),
                )
            },
        )
        holder.initialize("山野")
        advanceUntilIdle()
        val baselineCount = queries.size

        holder.applyVideoFilters(
            pubTime = SearchPubTime.All,
            duration = SearchDuration.All,
            zone = SearchZone.All,
        )
        advanceUntilIdle()
        assertEquals(baselineCount, queries.size)

        holder.applyVideoFilters(
            pubTime = SearchPubTime.Week,
            duration = SearchDuration.Under10,
            zone = SearchZone.Animation,
        )
        advanceUntilIdle()
        assertEquals(baselineCount + 1, queries.size)
        assertEquals(SearchPubTime.Week, holder.state.value.pubTime)
        assertEquals(SearchDuration.Under10, holder.state.value.durationFilter)
        assertEquals(SearchZone.Animation, holder.state.value.zoneFilter)

        holder.applyVideoFilters(
            pubTime = SearchPubTime.Week,
            duration = SearchDuration.Under10,
            zone = SearchZone.Animation,
        )
        advanceUntilIdle()
        assertEquals(baselineCount + 1, queries.size)
    }

    @Test
    fun returningToInterruptedSubmittedQueryRestartsInitialLoad() = runTest {
        val first = CompletableDeferred<ApiResult<SearchPageDto>>()
        var calls = 0
        val holder = SearchStateHolder(
            scope = this,
            search = { keyword, _ ->
                calls++
                if (calls == 1) first.await() else ApiResult.Success(page(keyword, 1, ids = listOf(7)))
            },
            suggest = { ApiResult.Success(emptyList()) },
            hot = { ApiResult.Success(emptyList()) },
        )
        holder.initialize("猫")
        runCurrent()
        assertTrue(holder.state.value.initialLoading)

        holder.updateQuery("狗")
        runCurrent()
        assertEquals("狗", holder.state.value.query)
        assertEquals("猫", holder.state.value.submitted)
        assertFalse(holder.state.value.initialLoading)

        holder.updateQuery("猫")
        runCurrent()
        assertEquals(2, calls)
        assertEquals("猫", holder.state.value.submitted)
        assertFalse(holder.state.value.initialLoading)
        assertEquals(listOf("search:BV7"), holder.state.value.results.map { it.occurrenceId })
        first.complete(ApiResult.Success(page("猫", 1, ids = listOf(99))))
        runCurrent()
        assertEquals(listOf("search:BV7"), holder.state.value.results.map { it.occurrenceId })
    }
}
