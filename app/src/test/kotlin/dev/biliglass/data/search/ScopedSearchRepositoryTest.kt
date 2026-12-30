package dev.biliglass.data.search

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.getOrNull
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

class ScopedSearchRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var router: SessionRouter
    private var accountId: Long? = null
    private lateinit var clients: HttpClients
    private lateinit var repository: ScopedSearchRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val store = AccountStore()
        router = SessionRouter(store)
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        clients = HttpClients(router = router, environment = environment, waiter = BackoffWaiter { })
        repository = ScopedSearchRepository(ApiClient(clients)) { accountId }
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
    fun anonymousSessionReturnsLoginRequiredWithoutRequest() = runTest {
        val result = repository.search(SearchScope.Favorites, "猫")
        assertTrue(result is ApiResult.Failure)
        val error = (result as ApiResult.Failure).error
        assertTrue(error is DomainError.LoginExpired)
        assertEquals("login-required-favorites", error.diagnosticId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun favoritesResolveFolderThenSearchWithKeyword() = runTest {
        accountId = 42L
        server.enqueue(ok("""{"code":0,"data":{"list":[{"id":123,"title":"默认收藏夹","media_count":5}]}}"""))
        server.enqueue(
            ok(
                """{"code":0,"data":{"info":{"media_count":1},"has_more":false,"medias":[
                  {"id":9007199254740993,"type":2,"title":"收藏视频","cover":"//i0.hdslb.com/f.jpg","duration":120,
                   "upper":{"mid":42,"name":"UP","face":"//i1.hdslb.com/a.jpg"},"cnt_info":{"play":100,"danmaku":5},
                   "bvid":"BV1fav","ugc":{"first_cid":888},"fav_time":1700000000}
                ]}}""",
            ),
        )
        val result = repository.search(SearchScope.Favorites, "猫", page = 1, pageSize = 20, role = AccountRole.Main)
        val folderRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list-all", folderRequest.requestUrl?.encodedPath)
        assertEquals("42", folderRequest.requestUrl?.queryParameter("up_mid"))
        val listRequest = server.takeRequest()
        assertEquals("/x/v3/fav/resource/list", listRequest.requestUrl?.encodedPath)
        assertEquals("123", listRequest.requestUrl?.queryParameter("media_id"))
        assertEquals("猫", listRequest.requestUrl?.queryParameter("keyword"))
        assertEquals("1", listRequest.requestUrl?.queryParameter("pn"))
        assertEquals("20", listRequest.requestUrl?.queryParameter("ps"))
        assertEquals("mtime", listRequest.requestUrl?.queryParameter("order"))
        assertEquals("web", listRequest.requestUrl?.queryParameter("platform"))
        val page = result.getOrNull()!!
        val card = page.items.single()
        assertEquals(SearchContentType.Video, card.type)
        assertEquals(9007199254740993L, card.aid)
        assertEquals("BV1fav", card.bvid)
        assertEquals(888L, card.cid)
        assertEquals("收藏视频", card.title)
        assertEquals("https://i0.hdslb.com/f.jpg", card.coverUrl)
        assertEquals("UP", card.ownerName)
        assertEquals(100L, card.playCount)
        assertEquals(5, card.danmakuCount)
        assertFalse(page.hasMore)
    }

    @Test
    fun historySearchParsesVideoAndPgcItems() = runTest {
        accountId = 42L
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"title":"历史视频","kid":901,"cover":"//i0.hdslb.com/h.jpg","author_name":"作者","author_mid":5,
                   "view_at":1700000000,"progress":30,"duration":300,
                   "history":{"oid":9007199254740995,"bvid":"BV1his","business":"archive","cid":77,"page":1}},
                  {"title":"历史番剧","kid":902,"cover":"","author_name":"","view_at":1700000000,"duration":1400,
                   "history":{"oid":555,"epid":556,"business":"pgc","season_id":999}},
                  {"title":"历史专栏","kid":903,"cover":"","author_name":"专栏作者","view_at":1700000000,
                   "history":{"oid":888,"business":"article","cid":0}}
                ]}}""",
            ),
        )
        val result = repository.search(SearchScope.History, "历史")
        val request = server.takeRequest()
        assertEquals("/x/web-interface/history/search", request.requestUrl?.encodedPath)
        assertEquals("1", request.requestUrl?.queryParameter("pn"))
        assertEquals("历史", request.requestUrl?.queryParameter("keyword"))
        assertEquals("all", request.requestUrl?.queryParameter("business"))
        val page = result.getOrNull()!!
        assertEquals(3, page.items.size)
        val video = page.items[0]
        assertEquals(SearchContentType.Video, video.type)
        assertEquals(9007199254740995L, video.aid)
        assertEquals("BV1his", video.bvid)
        assertEquals(77L, video.cid)
        assertEquals("作者", video.ownerName)
        assertEquals("archive_901", video.deleteKey)
        val pgc = page.items[1]
        assertEquals(SearchContentType.Bangumi, pgc.type)
        assertEquals(999L, pgc.seasonId)
        assertEquals(556L, pgc.epId)
        assertEquals("pgc_902", pgc.deleteKey)
        val article = page.items[2]
        assertEquals(SearchContentType.Article, article.type)
        assertEquals(888L, article.cvid)
        assertEquals("article_903", article.deleteKey)
        assertFalse(page.hasMore)
    }

    @Test
    fun laterAndFollowSearchUseScopedEndpoints() = runTest {
        accountId = 42L
        server.enqueue(
            ok(
                """{"code":0,"data":{"count":1,"list":[
                  {"aid":1,"bvid":"BV1later","pic":"//i0.hdslb.com/l.jpg","title":"稍后视频","duration":60,
                   "owner":{"mid":8,"name":"UP"},"stat":{"view":10,"danmaku":2},"cid":9,"progress":5,"pubdate":1700000000}
                ]}}""",
            ),
        )
        val later = repository.search(SearchScope.Later, "稍后")
        val laterRequest = server.takeRequest()
        assertEquals("/x/v2/history/toview/web", laterRequest.requestUrl?.encodedPath)
        assertEquals("稍后", laterRequest.requestUrl?.queryParameter("key"))
        assertEquals("1", laterRequest.requestUrl?.queryParameter("pn"))
        val laterPage = later.getOrNull()!!
        assertEquals("稍后视频", laterPage.items.single().title)
        assertEquals("BV1later", laterPage.items.single().bvid)
        assertEquals(1, laterPage.numResults)
        assertFalse(laterPage.hasMore)

        server.enqueue(
            ok(
                """{"code":0,"data":{"count":1,"list":[
                  {"aid":2,"title":"稍后番剧","duration":1400,"is_pgc":true,
                   "bangumi":{"ep_id":88001,"season":{"season_id":99001}},"pgc_label":"独家"}
                ]}}""",
            ),
        )
        val laterPgc = repository.search(SearchScope.Later, "番剧")
        server.takeRequest()
        val pgcCard = laterPgc.getOrNull()!!.items.single()
        assertEquals(SearchContentType.Bangumi, pgcCard.type)
        assertEquals(88001L, pgcCard.epId)
        assertEquals(99001L, pgcCard.seasonId)
        assertEquals("独家", pgcCard.subtitle)

        server.enqueue(
            ok(
                """{"code":0,"data":{"total":1,"list":[
                  {"mid":314,"uname":"关注用户","face":"//i0.hdslb.com/face.jpg","sign":"签名"}
                ]}}""",
            ),
        )
        val follow = repository.search(SearchScope.Follow, "关注")
        val followRequest = server.takeRequest()
        assertEquals("/x/relation/followings/search", followRequest.requestUrl?.encodedPath)
        assertEquals("42", followRequest.requestUrl?.queryParameter("vmid"))
        assertEquals("关注", followRequest.requestUrl?.queryParameter("name"))
        assertEquals("attention", followRequest.requestUrl?.queryParameter("order_type"))
        val followPage = follow.getOrNull()!!
        val card = followPage.items.single()
        assertEquals(SearchContentType.User, card.type)
        assertEquals(314L, card.ownerMid)
        assertEquals("关注用户", card.title)
        assertEquals("签名", card.subtitle)
        assertEquals("已关注", card.badge)
    }

    @Test
    fun expiredSessionMapsLoginExpired() = runTest {
        accountId = 42L
        server.enqueue(ok("""{"code":-101,"message":"账号未登录","data":null}"""))
        val result = repository.search(SearchScope.History, "猫")
        val error = (result as ApiResult.Failure).error
        assertTrue(error is DomainError.LoginExpired)
    }

    @Test
    fun explicitAnonymousHistoryRoleDoesNotUseMainAccount() = runTest {
        accountId = 42L
        val scoped = ScopedSearchRepository(
            api = ApiClient(clients),
            accountIdForRole = { role -> if (role == AccountRole.History) null else accountId },
            currentAccountId = { accountId },
        )
        val result = scoped.search(SearchScope.History, "猫")
        val error = (result as ApiResult.Failure).error
        assertTrue(error is DomainError.LoginExpired)
        assertEquals("login-required-history", error.diagnosticId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun followSearchSignsQueryWithWbiWhenSignerProvided() = runTest {
        accountId = 42L
        val signed = ScopedSearchRepository(
            api = ApiClient(clients),
            wbiSigner = WbiSigner(clients, navUrl = server.url("/nav").toString()),
            currentAccountId = { accountId },
        )
        server.enqueue(
            ok(
                """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.jpg","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
            ),
        )
        server.enqueue(ok("""{"code":0,"data":{"total":0,"list":[]}}"""))
        signed.search(SearchScope.Follow, "关注")
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/x/relation/followings/search", request.requestUrl?.encodedPath)
        assertTrue(!request.requestUrl?.queryParameter("w_rid").isNullOrBlank())
        assertTrue(!request.requestUrl?.queryParameter("wts").isNullOrBlank())
    }

    @Test
    fun historyDeleteSendsKidAndUsesScopedCsrf() = runTest {
        val scoped = ScopedSearchRepository(
            api = ApiClient(clients),
            accountIdForRole = { role -> if (role == AccountRole.History) 42L else null },
            csrfForRole = { role -> if (role == AccountRole.History) "csrf-history" else null },
            currentAccountId = { 42L },
        )
        server.enqueue(ok("""{"code":0,"message":"0","data":null}"""))
        val card = SearchCardDto(
            type = SearchContentType.Video,
            id = "history:archive_901",
            title = "历史视频",
            deleteKey = "archive_901",
        )
        val result = scoped.deleteHistory(card)
        assertTrue(result is ApiResult.Success)
        val request = server.takeRequest()
        assertEquals("/x/v2/history/delete", request.requestUrl?.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("kid=archive_901"))
        assertTrue(body.contains("csrf=csrf-history"))
    }
}
