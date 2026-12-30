package dev.biliglass.feature.search

import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchContentType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpaceSearchStateHolderTest {
    private fun card(id: Long): SearchCardDto = SearchCardDto(
        type = SearchContentType.Video,
        id = "BV$id",
        title = "投稿 $id",
        bvid = "BV$id",
        aid = id,
    )

    private fun page(ids: List<Long>, page: Int, numPages: Int): SearchCardPage = SearchCardPage(
        page = page,
        numPages = numPages,
        numResults = ids.size,
        items = ids.map(::card),
        hasMore = page < numPages,
    )

    @Test
    fun searchIsGenerationGuardedAndLoadsNextPageWithoutDuplicates() = runTest {
        val first = CompletableDeferred<ApiResult<SearchCardPage>>()
        var calls = 0
        val holder = SpaceSearchStateHolder(
            scope = this,
            mid = 42L,
            initialKeyword = "旧",
        ) { _, keyword, page, _ ->
            calls++
            when {
                calls == 1 -> first.await()
                keyword == "新" && page == 1 -> ApiResult.Success(page(listOf(1, 2), 1, 2))
                keyword == "新" && page == 2 -> ApiResult.Success(page(listOf(2, 3), 2, 2))
                else -> ApiResult.Success(page(listOf(9), 1, 1))
            }
        }
        holder.initialize()
        runCurrent()
        holder.updateKeyword("新")
        holder.submit("新")
        runCurrent()
        assertEquals(listOf("BV1", "BV2"), holder.state.value.results.map { it.id })
        assertEquals("新", holder.state.value.submitted)

        first.complete(ApiResult.Success(page(listOf(99), 1, 1)))
        advanceUntilIdle()
        assertEquals(listOf("BV1", "BV2"), holder.state.value.results.map { it.id })

        holder.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("BV1", "BV2", "BV3"), holder.state.value.results.map { it.id })
        assertFalse(holder.state.value.hasMore)
    }
}
