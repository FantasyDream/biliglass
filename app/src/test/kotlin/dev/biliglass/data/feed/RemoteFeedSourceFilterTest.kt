package dev.biliglass.data.feed

import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.data.discovery.DiscoveryRuntimeSnapshot
import dev.biliglass.data.discovery.NegativeFeedbackState
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteFeedSourceFilterTest {
    private lateinit var server: MockWebServer
    private lateinit var router: SessionRouter
    private var snapshot = DiscoveryRuntimeSnapshot()
    private lateinit var source: RemoteFeedSource

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        router = SessionRouter(AccountStore())
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(router = router, environment = environment, waiter = BackoffWaiter { })
        source = RemoteFeedSource(ApiClient(clients), router) { snapshot }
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
    fun recommendFiltersBlockedOwnerAndKeepsRawCursorAdvance() = runTest {
        snapshot = DiscoveryRuntimeSnapshot(
            feedback = NegativeFeedbackState(blockedOwnerMids = setOf(11164088L)),
        )
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"item":[
                  {"id":1,"bvid":"BV1bad","cid":1,"goto":"av","title":"屏蔽UP的视频","pic":"","duration":100,
                   "owner":{"mid":11164088,"name":"坏UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}},
                  {"id":2,"bvid":"BV1ok","cid":2,"goto":"av","title":"正常视频","pic":"","duration":100,
                   "owner":{"mid":222,"name":"好UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}}
                ]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Recommend, "recommend"), cursor = null, limit = 20)
        assertEquals(listOf("BV1ok"), page.items.map { it.bvid })
        assertEquals("2", page.nextCursor)
        assertTrue(page.hasMore)
    }

    @Test
    fun followedExemptionKeepsShortFollowedVideoInRecommend() = runTest {
        snapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(minDurationSec = 600))
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"item":[
                  {"id":1,"bvid":"BV1followed","cid":1,"goto":"av","title":"关注短视频","pic":"","duration":10,
                   "is_followed":true,"owner":{"mid":10,"name":"关注UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}},
                  {"id":2,"bvid":"BV1short","cid":2,"goto":"av","title":"陌生短视频","pic":"","duration":10,
                   "owner":{"mid":20,"name":"陌生UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}},
                  {"id":3,"bvid":"BV1long","cid":3,"goto":"av","title":"长视频","pic":"","duration":900,
                   "owner":{"mid":30,"name":"长视频UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}}
                ]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Recommend, "recommend"), cursor = null, limit = 20)
        assertEquals(listOf("BV1followed", "BV1long"), page.items.map { it.bvid })
        assertTrue(page.items.first().followed)
        assertEquals("3", page.nextCursor)
    }

    @Test
    fun hotContextFiltersShortPopularItemWithoutFollowedExemption() = runTest {
        snapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(minPlayCount = 600))
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"list":[
                  {"aid":11,"bvid":"BV1hotShort","cid":1,"pic":"","title":"热门短视频","duration":10,
                   "tname":"知识","owner":{"mid":1,"name":"UP","face":""},"stat":{"view":100,"danmaku":1,"like":5}}
                ]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Main, "hot"), cursor = null, limit = 20)
        assertTrue(page.items.isEmpty())
        assertEquals("20", page.nextCursor)
        assertTrue(page.hasMore)
    }
}
