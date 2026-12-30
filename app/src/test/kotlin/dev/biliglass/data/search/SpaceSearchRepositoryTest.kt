package dev.biliglass.data.search

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.getOrNull
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SpaceSearchRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: SpaceSearchRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val router = SessionRouter(AccountStore())
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(router = router, environment = environment, waiter = BackoffWaiter { })
        repository = SpaceSearchRepository(ApiClient(clients))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun ok(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    @Test
    fun searchesSpaceUploadsWithKeywordAndPagination() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":{"pn":1,"ps":20,"count":21},"list":{"vlist":[
                  {"aid":9007199254740993,"bvid":"BV1space","title":"空间投稿","author":"UP主","mid":42,
                   "pic":"//i0.hdslb.com/s.jpg","play":1234,"video_review":56,"length":"3:20","created":1700000000,
                   "description":"简介"}
                ]}}}""",
            ),
        )
        val result = repository.search(mid = 42L, keyword = "投稿", page = 1, pageSize = 20)
        val request = server.takeRequest()
        assertEquals("/x/space/arc/search", request.requestUrl?.encodedPath)
        assertEquals("42", request.requestUrl?.queryParameter("mid"))
        assertEquals("投稿", request.requestUrl?.queryParameter("keyword"))
        assertEquals("1", request.requestUrl?.queryParameter("pn"))
        assertEquals("20", request.requestUrl?.queryParameter("ps"))
        val page = result.getOrNull()!!
        assertEquals(21, page.numResults)
        assertTrue(page.hasMore)
        val card = page.items.single()
        assertEquals(9007199254740993L, card.aid)
        assertEquals("BV1space", card.bvid)
        assertEquals(200, card.durationSec)
        assertEquals(1234L, card.playCount)
        assertEquals(56, card.danmakuCount)
        assertEquals("https://i0.hdslb.com/s.jpg", card.coverUrl)
    }

    @Test
    fun emptySpaceListIsSafe() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"page":{"pn":1,"ps":20,"count":0},"list":{"vlist":[]}}}"""))
        val result = repository.search(mid = 42L)
        val page = result.getOrNull()!!
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
        assertEquals(0, page.numResults)
    }
}
