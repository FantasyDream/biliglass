package dev.biliglass.data.feed

import dev.biliglass.data.common.DomainException
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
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
import kotlin.test.assertFailsWith

class RemoteFeedSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var router: SessionRouter
    private lateinit var source: RemoteFeedSource

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        router = SessionRouter(store)
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(
            router = router,
            environment = environment,
            waiter = BackoffWaiter { },
        )
        source = RemoteFeedSource(ApiClient(clients), router)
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
    fun hotScopeUsesPopularPageAndKeepsIdentityHeaders() = runTest {
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 42L,
                cookies = mapOf("SESSDATA" to "sess-a", "bili_jct" to "csrf-a"),
            ),
        )
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"list":[{"aid":117835011461390,"bvid":"BV1ZfUDzyEtU","cid":44702171330,"pic":"http://i1.hdslb.com/a.jpg","title":"热门样例","duration":93,"owner":{"mid":11164088,"name":"UP","face":"http://i2.hdslb.com/f.jpg"},"stat":{"view":801250,"danmaku":144}}]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Main, "hot"), cursor = "20", limit = 20)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/popular", request.requestUrl?.encodedPath)
        assertEquals("2", request.requestUrl?.queryParameter("pn"))
        assertEquals("20", request.requestUrl?.queryParameter("ps"))
        assertEquals("SESSDATA=sess-a; bili_jct=csrf-a", request.getHeader("Cookie"))
        assertEquals("42", request.getHeader("x-bili-mid"))

        val item = page.items.single()
        assertEquals("BV1ZfUDzyEtU", item.bvid)
        assertEquals(117835011461390L, item.aid)
        assertEquals("https://i1.hdslb.com/a.jpg", item.coverUrl)
        assertEquals(93, item.durationSec)
        assertEquals(801250L, item.playCount)
        assertEquals("40", page.nextCursor)
        assertTrue(page.hasMore)
    }

    @Test
    fun recommendScopeUsesFreshIndexCursorAndAnonymousHeaders() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"item":[{"id":9007199254740993,"bvid":"BV1rcmd","cid":123,"goto":"av","title":"推荐样例","pic":"//i0.hdslb.com/b.jpg","duration":321,"owner":{"mid":7,"name":"作者","face":"//i1.hdslb.com/c.jpg"},"stat":{"view":10,"danmaku":2}}]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Recommend, "recommend"), cursor = "40", limit = 20)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/wbi/index/top/feed/rcmd", request.requestUrl?.encodedPath)
        assertEquals("40", request.requestUrl?.queryParameter("fresh_idx"))
        assertEquals("40", request.requestUrl?.queryParameter("brush"))
        assertEquals("20", request.requestUrl?.queryParameter("ps"))
        assertEquals(null, request.getHeader("Cookie"))
        val item = page.items.single()
        assertEquals(9007199254740993L, item.aid)
        assertEquals(123L, item.cid)
        assertEquals("https://i0.hdslb.com/b.jpg", item.coverUrl)
        assertEquals("41", page.nextCursor)
    }

    @Test
    fun refreshRequestsANewBatchAndResetsOnSessionChange() = runTest {
        val scope = router.scope(AccountRole.Recommend, "recommend")
        suspend fun request(cursor: String?, epoch: Long = scope.sessionEpoch): Pair<String?, String?> {
            server.enqueue(ok("""{"code":0,"data":{"item":[{"id":123,"bvid":"BV1test","goto":"av","title":"推荐","duration":60,"owner":{"mid":7,"name":"UP"}}]}}"""))
            source.load(scope.copy(sessionEpoch = epoch), cursor, 20)
            val url = checkNotNull(server.takeRequest().requestUrl)
            return url.queryParameter("fresh_type") to url.queryParameter("fresh_idx")
        }
        assertEquals("0" to "0", request(null))
        assertEquals("3" to "1", request(null))
        assertEquals("4" to "21", request("20"))
        assertEquals("3" to "2", request(null))
        assertEquals("0" to "0", request(null, scope.sessionEpoch + 1))
    }

    @Test
    fun businessErrorIsSurfacedAsDomainException() = runTest {
        server.enqueue(ok("""{"code":-352,"message":"风控校验失败","data":null}"""))
        val error = assertFailsWith<DomainException> {
            source.load(router.scope(AccountRole.Main, "hot"), cursor = null, limit = 20)
        }
        assertEquals("bili:-352", error.error.diagnosticId)
        assertFalse(error.error.retryable)
    }

    @Test
    fun recommendRiskControlFallsBackToPopular() = runTest {
        server.enqueue(ok("""{"code":-352,"message":"风控校验失败","data":null}"""))
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"list":[{"aid":117835011461390,"bvid":"BV1ZfUDzyEtU","cid":1,"pic":"http://i1.hdslb.com/a.jpg","title":"回退样例","duration":10,"owner":{"mid":1,"name":"UP","face":""},"stat":{"view":1,"danmaku":0}}]}}""",
            ),
        )
        val page = source.load(router.scope(AccountRole.Recommend, "recommend"), cursor = null, limit = 20)
        assertEquals("回退样例", page.items.single().title)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun desktopAndAppRecommendSourcesUseTheirRealParameters() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"item":[{"id":1,"bvid":"BV1desk","cid":2,"goto":"av","title":"桌面端推荐","duration":60,"owner":{"mid":3,"name":"UP"},"stat":{"view":5,"danmaku":1}}]}}""",
            ),
        )
        val desktop = source.load(router.scope(AccountRole.Recommend, "recommend:desktop"), cursor = "20", limit = 20)
        val desktopRequest = server.takeRequest()
        assertEquals("/x/web-interface/wbi/index/top/feed/rcmd", desktopRequest.requestUrl?.encodedPath)
        assertEquals("1", desktopRequest.requestUrl?.queryParameter("plat"))
        assertEquals("V1", desktopRequest.requestUrl?.queryParameter("feed_version"))
        assertEquals("4", desktopRequest.requestUrl?.queryParameter("fresh_type"))
        assertEquals("3", desktopRequest.requestUrl?.queryParameter("x_num"))
        assertEquals("4", desktopRequest.requestUrl?.queryParameter("y_num"))
        assertEquals("BV1desk", desktop.items.single().bvid)

        val appHttpClients = HttpClients(
            router = router,
            environment = NetworkEnvironment(
                apiBaseUrl = server.url("/"),
                appBaseUrl = server.url("/"),
                webBaseUrl = server.url("/"),
                credentialHostSuffixes = emptySet(),
                credentialHosts = setOf("localhost"),
            ),
            waiter = BackoffWaiter { },
        )
        val appSource = RemoteFeedSource(
            api = ApiClient(appHttpClients),
            router = router,
            appFeedUrl = server.url("/x/v2/feed/index").toString(),
        )
        server.enqueue(
            ok(
                """{"code":0,"data":{"items":[
                  {"goto":"av","card_goto":"av","can_play":1,"param":"123","title":"App端推荐","cover":"http://i0.hdslb.com/a.jpg",
                   "args":{"aid":123,"up_id":9,"up_name":"AppUP","tname":"知识"},
                   "player_args":{"aid":123,"cid":456,"duration":150},
                   "desc_button":{"text":"AppUP","uri":"bilibili://space/9"},
                   "cover_left_text_1":"1.2万","cover_left_text_2":"30","cover_right_text":"2:30"}
                ]}}""",
            ),
        )
        val appPage = appSource.load(router.scope(AccountRole.Recommend, "recommend:app"), cursor = "0", limit = 20)
        val appRequest = server.takeRequest()
        assertEquals("/x/v2/feed/index", appRequest.requestUrl?.encodedPath)
        assertEquals("0", appRequest.requestUrl?.queryParameter("idx"))
        val appItem = appPage.items.single()
        assertEquals(123L, appItem.aid)
        assertEquals(456L, appItem.cid)
        assertEquals(150, appItem.durationSec)
        assertEquals(12_000L, appItem.playCount)
        assertEquals(30, appItem.danmakuCount)
        assertEquals(9L, appItem.ownerMid)
        assertEquals("AppUP", appItem.ownerName)
    }
}
