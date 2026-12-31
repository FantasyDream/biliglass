package dev.biliglass.data.search

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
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

class SearchRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: SearchRepository
    private lateinit var clients: HttpClients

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
        clients = HttpClients(router = router, environment = environment, waiter = BackoffWaiter { })
        repository = SearchRepository(ApiClient(clients))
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
    fun videoSearchSendsOrderDurationAndZoneAndPreservesLargeId() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"page":2,"pagesize":10,"numResults":42,"numPages":5,"result":[
                  {"type":"video","aid":9007199254740993,"bvid":"BV1search","title":"<em class=\"keyword\">猫</em>视频",
                   "pic":"//i0.hdslb.com/s.jpg","duration":"3:20","author":"作者","mid":1234567890123,
                   "play":1234,"danmaku":56,"pubdate":1700000000,"like":10}
                ]}}""",
            ),
        )
        val query = SearchQuery(
            keyword = "猫",
            type = SearchContentType.Video,
            order = SearchOrder.Click,
            duration = SearchDuration.TenTo30,
            zone = SearchZone.Game,
        )
        val result = repository.searchCards(query, page = 2, pageSize = 10)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/wbi/search/type", request.requestUrl?.encodedPath)
        assertEquals("video", request.requestUrl?.queryParameter("search_type"))
        assertEquals("猫", request.requestUrl?.queryParameter("keyword"))
        assertEquals("2", request.requestUrl?.queryParameter("page"))
        assertEquals("10", request.requestUrl?.queryParameter("page_size"))
        assertEquals("click", request.requestUrl?.queryParameter("order"))
        assertEquals("2", request.requestUrl?.queryParameter("duration"))
        assertEquals("4", request.requestUrl?.queryParameter("tids"))
        val page = result.getOrNull()!!
        assertEquals(2, page.page)
        assertEquals(5, page.numPages)
        assertEquals(42, page.numResults)
        assertTrue(page.hasMore)
        val card = page.items.single()
        assertEquals(SearchContentType.Video, card.type)
        assertEquals("猫视频", card.title)
        assertEquals(9007199254740993L, card.aid)
        assertEquals("BV1search", card.bvid)
        assertEquals(200, card.durationSec)
        assertEquals(1234L, card.playCount)
        assertEquals(56, card.danmakuCount)
        assertEquals("https://i0.hdslb.com/s.jpg", card.coverUrl)
        assertEquals(1234567890123L, card.ownerMid)
    }

    @Test
    fun userAndLiveSearchTypesAreMapped() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":2,"numResults":1,"result":[
                  {"mid":3546739745229626,"uname":"猫和老鼠","usign":"官方账号","fans":1949384,"videos":258,
                   "upic":"//i1.hdslb.com/u.jpg","verify_info":"官方认证","is_upuser":1}
                ]}}""",
            ),
        )
        val userResult = repository.searchCards(SearchQuery("猫", type = SearchContentType.User))
        val userRequest = server.takeRequest()
        assertEquals("bili_user", userRequest.requestUrl?.queryParameter("search_type"))
        val userCard = userResult.getOrNull()!!.items.single()
        assertEquals(SearchContentType.User, userCard.type)
        assertEquals(3546739745229626L, userCard.ownerMid)
        assertEquals("猫和老鼠", userCard.title)
        assertEquals("https://i1.hdslb.com/u.jpg", userCard.ownerAvatarUrl)
        assertEquals(1949384L, userCard.playCount)
        assertEquals(258, userCard.danmakuCount)
        assertEquals("官方认证", userCard.ownerName)
        assertEquals("官方账号", userCard.subtitle)
        assertEquals("UP主", userCard.badge)

        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"roomid":68519,"uid":2009929,"uname":"主播","title":"<em>直播</em>标题",
                   "cover":"//i0.hdslb.com/live.jpg","online":67504,"cate_name":"舞见","uface":"//i1.hdslb.com/a.jpg"}
                ]}}""",
            ),
        )
        val liveResult = repository.searchCards(SearchQuery("猫", type = SearchContentType.Live))
        val liveRequest = server.takeRequest()
        assertEquals("live_room", liveRequest.requestUrl?.queryParameter("search_type"))
        val liveCard = liveResult.getOrNull()!!.items.single()
        assertEquals(SearchContentType.Live, liveCard.type)
        assertEquals(68519L, liveCard.roomId)
        assertEquals(2009929L, liveCard.ownerMid)
        assertEquals("直播标题", liveCard.title)
        assertEquals("https://i0.hdslb.com/live.jpg", liveCard.coverUrl)
        assertEquals(67504L, liveCard.playCount)
        assertEquals("舞见", liveCard.subtitle)
        assertEquals("直播", liveCard.badge)
    }

    @Test
    fun bangumiAndCinemaSearchTypesAreMapped() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"media_id":28223054,"season_id":28758,"title":"<em>猫</em>之茗","cover":"//i0.hdslb.com/b.jpg",
                   "index_show":"更新至第40话","areas":"中国","season_type_name":"国创","pubtime":1700000000}
                ]}}""",
            ),
        )
        val result = repository.searchCards(SearchQuery("猫", type = SearchContentType.Bangumi))
        val request = server.takeRequest()
        assertEquals("media_bangumi", request.requestUrl?.queryParameter("search_type"))
        val card = result.getOrNull()!!.items.single()
        assertEquals(SearchContentType.Bangumi, card.type)
        assertEquals(28758L, card.seasonId)
        assertEquals(28223054L, card.mediaId)
        assertEquals("猫之茗", card.title)
        assertEquals("https://i0.hdslb.com/b.jpg", card.coverUrl)
        assertEquals("更新至第40话", card.subtitle)
        assertEquals("中国", card.ownerName)
        assertEquals("国创", card.badge)

        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"media_id":1,"season_id":2,"title":"电影","cover":"","index_show":"上映中","areas":"日本","season_type_name":"电影"}
                ]}}""",
            ),
        )
        repository.searchCards(SearchQuery("猫", type = SearchContentType.Cinema))
        val cinemaRequest = server.takeRequest()
        assertEquals("media_ft", cinemaRequest.requestUrl?.queryParameter("search_type"))
        assertTrue(request.requestUrl?.queryParameter("order") == null)
    }

    @Test
    fun riskControlVoucherAndBusinessErrorsAreMapped() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"voucher-token","result":[]}}"""))
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"type":"video","aid":1,"bvid":"BVretry","title":"风险重试成功","duration":30,"author":"A","mid":2,"play":3,"danmaku":1}
                ]}}""",
            ),
        )
        val voucher = repository.searchCards(SearchQuery("猫"))
        val retried = voucher.getOrNull()!!
        assertEquals("BVretry", retried.items.single().bvid)
        val firstRequest = server.takeRequest()
        val retryRequest = server.takeRequest()
        assertEquals("voucher-token", retryRequest.requestUrl?.queryParameter("gaia_vtoken"))
        assertTrue(firstRequest.requestUrl?.queryParameter("gaia_vtoken") == null)
        assertEquals(2, server.requestCount)

        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"v1","result":[]}}"""))
        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"v2","result":[]}}"""))
        val stillBlocked = repository.searchCards(SearchQuery("猫"))
        val voucherError = (stillBlocked as ApiResult.Failure).error
        assertTrue(voucherError is DomainError.Verification)
        assertEquals("search-v-voucher-retry", voucherError.diagnosticId)
        assertEquals(4, server.requestCount)

        server.enqueue(ok("""{"code":-101,"message":"账号未登录","data":null}"""))
        val login = repository.searchCards(SearchQuery("猫"))
        val loginError = (login as ApiResult.Failure).error
        assertTrue(loginError is DomainError.LoginExpired)

        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val empty = repository.searchCards(SearchQuery("猫"))
        val emptyError = (empty as ApiResult.Failure).error
        assertTrue(emptyError is DomainError.ProtocolFailure)
        assertEquals("empty-response", emptyError.diagnosticId)
    }

    @Test
    fun blankKeywordFailsWithoutNetwork() = runTest {
        val result = repository.searchCards(SearchQuery("   "))
        assertTrue(result is ApiResult.Failure)
        val error = (result as ApiResult.Failure).error
        assertTrue(error is DomainError.ProtocolFailure)
        assertEquals("empty-search", error.diagnosticId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun missingResultFieldReturnsEmptyPage() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"page":1,"numPages":1,"numResults":0}}"""))
        val result = repository.searchCards(SearchQuery("不存在"))
        val page = result.getOrNull()!!
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasMore)
        assertEquals(0, page.numResults)
    }

    @Test
    fun allSearchUsesAggregateEndpointAndParsesEveryGroup() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":2,"numResults":5,"result":[
                  {"result_type":"video","data":[
                    {"aid":9007199254740993,"bvid":"BVall","title":"<em>猫</em>视频","pic":"//i0.hdslb.com/v.jpg",
                     "duration":"2:05","author":"视频作者","mid":11,"play":100,"danmaku":5,"like":8,"pubdate":1700000000}
                  ]},
                  {"result_type":"bili_user","data":[
                    {"mid":22,"uname":"用户A","usign":"签名","fans":9,"videos":3,"upic":"//i0.hdslb.com/u.jpg"}
                  ]},
                  {"result_type":"media_ft","data":[
                    {"season_id":33,"media_id":330,"title":"猫电影","cover":"//i0.hdslb.com/m.jpg","index_show":"上映中","season_type_name":"电影"}
                  ]}
                ]}}""",
            ),
        )
        val result = repository.searchCards(SearchQuery("猫", type = SearchContentType.All))
        val request = server.takeRequest()
        assertEquals("/x/web-interface/wbi/search/all/v2", request.requestUrl?.encodedPath)
        assertEquals("all", request.requestUrl?.queryParameter("search_type"))
        val page = result.getOrNull()!!
        assertEquals(2, page.numPages)
        assertEquals(5, page.numResults)
        assertTrue(page.hasMore)
        assertEquals(3, page.items.size)
        assertEquals(SearchContentType.Video, page.items[0].type)
        assertEquals(9007199254740993L, page.items[0].aid)
        assertEquals(125, page.items[0].durationSec)
        assertEquals(SearchContentType.User, page.items[1].type)
        assertEquals(22L, page.items[1].ownerMid)
        assertEquals(SearchContentType.Cinema, page.items[2].type)
        assertEquals(33L, page.items[2].seasonId)
    }

    @Test
    fun aggregateSearchWithVideoFilterUsesConcreteVideoEndpoint() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"type":"video","aid":1,"bvid":"BV1allfilter","title":"筛选综合视频","duration":30,
                   "author":"A","mid":2,"play":3,"danmaku":1}
                ]}}""",
            ),
        )
        val result = repository.searchCards(
            SearchQuery(
                keyword = "猫",
                type = SearchContentType.All,
                order = SearchOrder.Click,
                zone = SearchZone.Game,
            ),
        )
        val request = server.takeRequest()
        assertEquals("/x/web-interface/wbi/search/type", request.requestUrl?.encodedPath)
        assertEquals("video", request.requestUrl?.queryParameter("search_type"))
        assertEquals("click", request.requestUrl?.queryParameter("order"))
        assertEquals("4", request.requestUrl?.queryParameter("tids"))
        assertEquals("pc", request.requestUrl?.queryParameter("platform"))
        assertEquals("1430654", request.requestUrl?.queryParameter("web_location"))
        assertEquals("BV1allfilter", result.getOrNull()!!.items.single().bvid)
    }

    @Test
    fun searchRecommendUsesAppEndpointAndParsesWords() = runTest {
        val recommendRepo = SearchRepository(
            api = repositoryApi(),
            recommendUrl = server.url("/x/v2/search/recommend").toString(),
        )
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"keyword":"推荐词A","show_name":"展示文案 3小时前"},
                  {"show_name":"推荐词B 2小时前"}
                ]}}""",
            ),
        )
        val words = recommendRepo.searchRecommend()
        val request = server.takeRequest()
        assertEquals("/x/v2/search/recommend", request.requestUrl?.encodedPath)
        assertEquals("8430300", request.requestUrl?.queryParameter("build"))
        assertEquals("android", request.requestUrl?.queryParameter("mobi_app"))
        assertEquals(listOf("推荐词A", "推荐词B"), words.getOrNull()!!)
    }

    @Test
    fun legacyVideoSearchRetriesVoucherOnceBeforeFailing() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"legacy-voucher","result":[]}}"""))
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"type":"video","aid":7,"bvid":"BVlegacy","title":"重试成功","duration":30,"author":"A","mid":2,"play":3,"danmaku":1}
                ]}}""",
            ),
        )
        val retried = repository.search("猫").getOrNull()!!
        assertEquals("BVlegacy", retried.items.single().bvid)
        server.takeRequest()
        val retryRequest = server.takeRequest()
        assertEquals("legacy-voucher", retryRequest.requestUrl?.queryParameter("gaia_vtoken"))

        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"v1","result":[]}}"""))
        server.enqueue(ok("""{"code":0,"data":{"v_voucher":"v2","result":[]}}"""))
        val blocked = repository.search("猫")
        val error = (blocked as ApiResult.Failure).error
        assertTrue(error is DomainError.Verification)
        assertEquals("search-v-voucher-retry", error.diagnosticId)
    }

    @Test
    fun deepLinkTypeAliasesMapToConcreteContentTypes() {
        assertEquals(SearchContentType.All, SearchContentType.fromWire("all"))
        assertEquals(SearchContentType.Bangumi, SearchContentType.fromWire("bangumi"))
        assertEquals(SearchContentType.Cinema, SearchContentType.fromWire("cinema"))
        assertEquals(SearchContentType.User, SearchContentType.fromWire("user"))
        assertEquals(SearchContentType.Live, SearchContentType.fromWire("live"))
        assertEquals(SearchContentType.Article, SearchContentType.fromWire("article"))
    }

    @Test
    fun signedSearchSendsWbiParametersWhenSignerIsProvided() = runTest {
        val signed = SearchRepository(
            api = ApiClient(clients),
            wbiSigner = WbiSigner(clients, navUrl = server.url("/nav").toString()),
        )
        server.enqueue(
            ok(
                """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.jpg","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
            ),
        )
        server.enqueue(ok("""{"code":0,"data":{"page":1,"numPages":1,"numResults":0,"result":[]}}"""))
        signed.searchCards(SearchQuery("猫"))
        server.takeRequest()
        val request = server.takeRequest()
        assertTrue(!request.requestUrl?.queryParameter("w_rid").isNullOrBlank())
        assertTrue(!request.requestUrl?.queryParameter("wts").isNullOrBlank())
    }

    @Test
    fun articleUserAndVideoFiltersMapToRealQueryParameters() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":1,"numPages":1,"numResults":1,"result":[
                  {"id":9007199254740993,"title":"<em>专栏</em>标题","image_urls":["//i0.hdslb.com/a.jpg"],
                   "mid":42,"view":1000,"reply":5,"like":60,"pub_time":1700000000,
                   "category_name":"科技","desc":"摘要"}
                ]}}""",
            ),
        )
        val article = repository.searchCards(
            SearchQuery(
                keyword = "专栏",
                type = SearchContentType.Article,
                order = SearchOrder.Scores,
                articleZone = SearchArticleZone.Tech,
            ),
        )
        val articleRequest = server.takeRequest()
        assertEquals("article", articleRequest.requestUrl?.queryParameter("search_type"))
        assertEquals("scores", articleRequest.requestUrl?.queryParameter("order"))
        assertEquals("17", articleRequest.requestUrl?.queryParameter("category_id"))
        val articleCard = article.getOrNull()!!.items.single()
        assertEquals(SearchContentType.Article, articleCard.type)
        assertEquals(9007199254740993L, articleCard.cvid)
        assertEquals("专栏标题", articleCard.title)
        assertEquals("https://i0.hdslb.com/a.jpg", articleCard.coverUrl)
        assertEquals("科技", articleCard.ownerName)
        assertEquals(1000L, articleCard.playCount)
        assertEquals(60L, articleCard.likeCount)

        server.enqueue(ok("""{"code":0,"data":{"page":1,"numPages":1,"numResults":0,"result":[]}}"""))
        repository.searchCards(
            SearchQuery(
                keyword = "用户",
                type = SearchContentType.User,
                userOrder = SearchUserOrder.FansAsc,
                userType = SearchUserType.Verified,
            ),
        )
        val userRequest = server.takeRequest()
        assertEquals("fans", userRequest.requestUrl?.queryParameter("order"))
        assertEquals("1", userRequest.requestUrl?.queryParameter("order_sort"))
        assertEquals("3", userRequest.requestUrl?.queryParameter("user_type"))

        server.enqueue(ok("""{"code":0,"data":{"page":1,"numPages":1,"numResults":0,"result":[]}}"""))
        val fixedClock = 1_700_000_000_000L
        val clocked = SearchRepository(
            api = repositoryApi(),
            clock = { fixedClock },
        )
        clocked.searchCards(
            SearchQuery(
                keyword = "视频",
                type = SearchContentType.Video,
                pubTime = SearchPubTime.Week,
            ),
        )
        val pubRequest = server.takeRequest()
        assertEquals((1_700_000_000L - 7 * 86_400L).toString(), pubRequest.requestUrl?.queryParameter("pubtime_begin_s"))
        assertEquals("1700000000", pubRequest.requestUrl?.queryParameter("pubtime_end_s"))
    }

    @Test
    fun hotWordsFallBackToLegacyAndDefaultWordParses() = runTest {
        val mockHot = SearchRepository(
            api = repositoryApi(),
            legacyHotUrl = server.url("/main/hotword").toString(),
        )
        server.enqueue(ok("""{"code":-412,"message":"blocked"}"""))
        server.enqueue(
            ok("""{"code":0,"list":[{"keyword":"热搜A","show_name":"热搜A"},{"keyword":"热搜B","show_name":"热搜B"}]}"""),
        )
        val words = mockHot.hotWords()
        assertEquals(listOf("热搜A", "热搜B"), words.getOrNull()!!)
        server.takeRequest()
        val legacyRequest = server.takeRequest()
        assertTrue(legacyRequest.requestUrl.toString().contains("/main/hotword"))

        server.enqueue(ok("""{"code":0,"data":{"show_name":"展示标题 3小时前","name":"默认搜索词"}}"""))
        val defaultWord = mockHot.defaultWord()
        assertEquals("默认搜索词", defaultWord.getOrNull()!!)
    }

    @Test
    fun serverWordsPreferKeywordsAndRemoveFreshnessBeforeDeduplication() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"list":[
            {"keyword":"实机演示","show_name":"宣传标题 2小时前"},
            {"show_name":"实机演示（12 分钟前）"},
            {"keyword":"   ","show_name":"赛事回顾·3小时前"},
            {"show_name":"4小时前"},
            {"show_name":"24小时前发生了什么"}
        ]}}"""))
        assertEquals(listOf("实机演示", "赛事回顾", "24小时前发生了什么"),
            SearchRepository(api = repositoryApi()).hotWords().getOrNull())
        server.enqueue(ok("""{"code":0,"data":{"show_name":"纪录片【2小时前】"}}"""))
        assertEquals("纪录片", SearchRepository(api = repositoryApi()).defaultWord().getOrNull())
    }

    @Test
    fun suggestionsStripFreshnessBeforeBeingFilledOrSubmitted() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"result":{"tag":[
            {"term":"新闻 3小时前"}, {"value":"新闻"}, {"term":"5分钟前 · 回顾"}
        ]}}}"""))
        val terms = SearchRepository(api = repositoryApi()).suggest("新")
        assertEquals(listOf("新闻", "回顾"), terms.getOrNull())
    }

    private fun repositoryApi(): ApiClient {
        val router = SessionRouter(AccountStore())
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(router = router, environment = environment, waiter = BackoffWaiter { })
        return ApiClient(clients)
    }
}
