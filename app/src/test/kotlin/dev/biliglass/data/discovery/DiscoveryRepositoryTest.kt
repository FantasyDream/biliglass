package dev.biliglass.data.discovery

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.getOrNull
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.feed.FeedKind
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

class DiscoveryRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: DiscoveryRepository
    private lateinit var clients: HttpClients
    private var snapshot = DiscoveryRuntimeSnapshot()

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
        repository = DiscoveryRepository(
            api = ApiClient(clients),
            buvidProvider = { "test-buvid" },
        ) { snapshot }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun ok(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    private fun navResponse(): MockResponse = ok(
        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.jpg","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
    )

    private fun signedRepository(
        buvidProvider: (dev.biliglass.data.session.AccountRole) -> String? = { "test-buvid" },
    ): DiscoveryRepository = DiscoveryRepository(
        api = ApiClient(clients),
        wbiSigner = WbiSigner(clients, navUrl = server.url("/nav").toString()),
        buvidProvider = buvidProvider,
    ) { snapshot }

    @Test
    fun rankingV2ParsesLargeIdsAndPaginatesCachedList() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"list":[
                  {"aid":9007199254740993,"bvid":"BV1rankA","cid":123,"tid":36,"tname":"知识","pic":"//i0.hdslb.com/a.jpg","title":"榜单A","duration":321,"pubdate":1700000000,
                   "owner":{"mid":7,"name":"作者A","face":"//i0.hdslb.com/face.jpg"},"stat":{"view":1000,"danmaku":12,"like":100}},
                  {"aid":2,"bvid":"BV1rankB","pic":"//i0.hdslb.com/b.jpg","title":"榜单B","duration":10,
                   "owner":{"mid":8,"name":"作者B"},"stat":{"view":5,"danmaku":1,"like":0}}
                ]}}""",
            ),
        )
        val first = repository.ranking(RankingTab.All, RankingCategories.first(), page = 1, pageSize = 1)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/ranking/v2", request.requestUrl?.encodedPath)
        assertEquals("0", request.requestUrl?.queryParameter("rid"))
        assertEquals("all", request.requestUrl?.queryParameter("type"))
        assertTrue(first is dev.biliglass.data.network.ApiResult.Success)
        val page1 = first.getOrNull()!!
        assertEquals(1, page1.items.size)
        val item = page1.items.single()
        assertEquals(9007199254740993L, item.aid)
        assertEquals("https://i0.hdslb.com/a.jpg", item.coverUrl)
        assertEquals("https://i0.hdslb.com/face.jpg", item.avatarUrl)
        assertEquals(100L, item.likeCount)
        assertEquals("知识", item.tname)
        assertEquals("2", page1.nextCursor)
        assertTrue(page1.hasMore)

        val second = repository.ranking(RankingTab.All, RankingCategories.first(), page = 2, pageSize = 1)
        val page2 = second.getOrNull()!!
        assertEquals("榜单B", page2.items.single().title)
        assertFalse(page2.hasMore)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun weeklyRankingUsesLegacyEndpointAndParsesStringDuration() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"list":[
                  {"aid":"884776236","bvid":"BV1week","author":"周榜作者","mid":99,"pic":"http://i0.hdslb.com/w.jpg",
                   "title":"周榜视频","play":12345,"video_review":66,"duration":"8:12","cid":55,"pubdate":1700000000}
                ]}}""",
            ),
        )
        val result = repository.ranking(RankingTab.Weekly, RankingCategories.last(), page = 1, pageSize = 20)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/ranking", request.requestUrl?.encodedPath)
        assertEquals("0", request.requestUrl?.queryParameter("rid"))
        assertEquals("7", request.requestUrl?.queryParameter("day"))
        assertEquals("all", request.requestUrl?.queryParameter("type"))
        val page = result.getOrNull()!!
        val item = page.items.single()
        assertEquals(884776236L, item.aid)
        assertEquals(492, item.durationSec)
        assertEquals(12345L, item.playCount)
        assertEquals(66, item.danmakuCount)
        assertEquals("周榜作者", item.ownerName)
        assertEquals(99L, item.ownerMid)
        assertEquals(55L, item.cid)
        assertEquals("https://i0.hdslb.com/w.jpg", item.coverUrl)
    }

    @Test
    fun rankingAppliesRuntimeContentFilter() = runTest {
        snapshot = DiscoveryRuntimeSnapshot(filter = DiscoveryFilter(banWords = listOf("屏蔽词")))
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":1,"bvid":"BV1bad","pic":"","title":"含屏蔽词的视频","duration":100,"owner":{"mid":1,"name":"A"},"stat":{"view":10,"like":3}},
                  {"aid":2,"bvid":"BV1good","pic":"","title":"正常视频","duration":100,"owner":{"mid":2,"name":"B"},"stat":{"view":10,"like":3}}
                ]}}""",
            ),
        )
        val result = repository.ranking(page = 1, pageSize = 20)
        val page = result.getOrNull()!!
        assertEquals(listOf("BV1good"), page.items.map { it.occurrenceId })
    }

    @Test
    fun categoryUsesRegionalFeedWbiAndMapsNextCursor() = runTest {
        val signed = signedRepository()
        server.enqueue(navResponse())
        server.enqueue(
            ok(
                """{"code":0,"data":{"archives":[
                  {"aid":117841655240746,"bvid":"BV1cat","cid":44740642703,"goto":"av","cover":"//i0.hdslb.com/cat.jpg",
                   "title":"分区视频","duration":95,"author":{"mid":11,"name":"动画作者"},
                   "stat":{"view":888,"danmaku":9,"like":77},"pubdate":1700000001}
                ]}}""",
            ),
        )
        val result = signed.category(DiscoveryCategories.first(), page = 1, pageSize = 15)
        assertEquals("/nav", server.takeRequest().requestUrl?.encodedPath)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/region/feed/rcmd", request.requestUrl?.encodedPath)
        assertEquals("1005", request.requestUrl?.queryParameter("from_region"))
        assertEquals("1", request.requestUrl?.queryParameter("display_id"))
        assertEquals("15", request.requestUrl?.queryParameter("request_cnt"))
        assertEquals("web", request.requestUrl?.queryParameter("device"))
        assertEquals("30", request.requestUrl?.queryParameter("plat"))
        assertFalse(request.requestUrl?.queryParameter("w_rid").isNullOrBlank())
        assertFalse(request.requestUrl?.queryParameter("wts").isNullOrBlank())
        assertEquals("test-buvid", request.getHeader("buvid"))
        val page = result.getOrNull()!!
        val item = page.items.single()
        assertEquals("分区视频", item.title)
        assertEquals(117841655240746L, item.aid)
        assertEquals(44740642703L, item.cid)
        assertEquals("动画作者", item.ownerName)
        assertEquals(11L, item.ownerMid)
        assertEquals("https://i0.hdslb.com/cat.jpg", item.coverUrl)
        assertEquals("动画", item.tname)
        assertEquals(77L, item.likeCount)
        assertEquals("2", page.nextCursor)
        assertTrue(page.hasMore)

        server.enqueue(
            ok(
                """{"code":0,"data":{"archives":[
                  {"aid":2,"bvid":"BV1cat2","cid":22,"cover":"//i0.hdslb.com/cat2.jpg","title":"第二页",
                   "duration":60,"author":{"mid":12,"name":"作者二"},"stat":{"view":20,"danmaku":2,"like":3}}
                ]}}""",
            ),
        )
        val second = signed.category(DiscoveryCategories.first(), page = 2, pageSize = 15)
        assertEquals("2", server.takeRequest().requestUrl?.queryParameter("display_id"))
        assertEquals("BV1cat2", second.getOrNull()!!.items.single().occurrenceId)

        server.enqueue(ok("""{"code":62013,"message":"暂时没有更多内容了"}"""))
        val end = signed.category(DiscoveryCategories.first(), page = 3, pageSize = 15)
        val endPage = end.getOrNull()!!
        assertTrue(endPage.items.isEmpty())
        assertFalse(endPage.hasMore)
        assertEquals(null, endPage.nextCursor)
    }

    @Test
    fun categoryFetchesAndCachesAnonymousWebBuvidWhenSessionHasNone() = runTest {
        val signed = signedRepository(buvidProvider = { null })
        server.enqueue(navResponse())
        server.enqueue(ok("""{"code":0,"data":{"b_3":"SPI-BUVID"}}"""))
        server.enqueue(ok("""{"code":0,"data":{"archives":[]}}"""))

        val first = signed.category(DiscoveryCategories.first(), page = 1, pageSize = 15)
        assertEquals("/nav", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/frontend/finger/spi", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("SPI-BUVID", server.takeRequest().getHeader("buvid"))
        assertTrue(first.getOrNull()!!.items.isEmpty())
        assertFalse(first.getOrNull()!!.hasMore)

        server.enqueue(ok("""{"code":0,"data":{"archives":[]}}"""))
        signed.category(DiscoveryCategories.first(), page = 2, pageSize = 15)
        assertEquals("SPI-BUVID", server.takeRequest().getHeader("buvid"))
        assertEquals(4, server.requestCount)
    }

    @Test
    fun discoveryCategoriesUseCurrentUgcRegionIds() {
        assertEquals(30, DiscoveryCategories.size)
        assertEquals(30, DiscoveryCategories.map { it.rid }.toSet().size)
        assertEquals("douga", DiscoveryCategories.first().key)
        assertEquals(1005, DiscoveryCategories.first().rid)
        assertEquals(1024, DiscoveryCategories.first { it.key == "animal" }.rid)
        assertTrue(
            DiscoveryCategories.none {
                it.key in setOf("anime", "movie", "tv", "documentary", "guochuang")
            },
        )
    }

    @Test
    fun pgcConditionAndIndexPassFiltersAndParsePoster() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"order":[{"field":"8","name":"综合排序","sort":"0"}],
                  "filter":[{"field":"area","name":"地区","values":[{"keyword":"-1","name":"全部地区"},{"keyword":"2","name":"日本"}]}]}}""",
            ),
        )
        val conditionResult = repository.pgcCondition(PgcKind.Bangumi)
        val conditionRequest = server.takeRequest()
        assertEquals("/pgc/season/index/condition", conditionRequest.requestUrl?.encodedPath)
        assertEquals("1", conditionRequest.requestUrl?.queryParameter("season_type"))
        val condition = conditionResult.getOrNull()!!
        assertEquals("8", condition.orders.single().field)
        assertEquals("日本", condition.groups.single().options[1].label)

        server.enqueue(
            ok(
                """{"code":0,"data":{"has_next":1,"list":[
                  {"season_id":119759,"media_id":282574795,"title":"鬼灭之刃","cover":"//i0.hdslb.com/p.jpg",
                   "index_show":"更新至无限城篇","badge":"出品","score":"9.6","subTitle":"热血","order":"2022.8万想看",
                   "season_type":2,"first_ep":{"ep_id":2347035}}
                ]}}""",
            ),
        )
        val result = repository.pgcIndex(
            kind = PgcKind.Cinema,
            query = PgcIndexQuery(orderField = "8", params = mapOf("area" to "2")),
            page = 1,
            pageSize = 21,
        )
        val request = server.takeRequest()
        assertEquals("/pgc/season/index/result", request.requestUrl?.encodedPath)
        assertEquals(null, request.requestUrl?.queryParameter("season_type"))
        assertEquals("102", request.requestUrl?.queryParameter("index_type"))
        assertEquals("8", request.requestUrl?.queryParameter("order"))
        assertEquals("2", request.requestUrl?.queryParameter("area"))
        assertEquals("21", request.requestUrl?.queryParameter("pagesize"))
        val page = result.getOrNull()!!
        val item = page.items.single()
        assertEquals(119759L, item.seasonId)
        assertEquals(2347035L, item.epId)
        assertEquals("https://i0.hdslb.com/p.jpg", item.coverUrl)
        assertEquals("更新至无限城篇", item.indexShow)
        assertEquals("热血", item.subtitle)
        assertEquals("9.6", item.score)
        assertEquals("2", page.nextCursor)
        assertTrue(page.hasMore)
    }

    @Test
    fun missingDataAndEmptyResponseAndLoginExpiredAreMapped() = runTest {
        server.enqueue(ok("""{"code":0,"message":"OK","data":null}"""))
        val parseFailure = repository.ranking()
        assertTrue(parseFailure is dev.biliglass.data.network.ApiResult.Failure)
        val parseError = (parseFailure as dev.biliglass.data.network.ApiResult.Failure).error
        assertTrue(parseError is DomainError.ProtocolFailure)
        assertEquals("contract-parse", parseError.diagnosticId)

        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val emptyFailure = repository.category(DiscoveryCategories.first())
        val emptyError = (emptyFailure as dev.biliglass.data.network.ApiResult.Failure).error
        assertTrue(emptyError is DomainError.ProtocolFailure)
        assertEquals("empty-response", emptyError.diagnosticId)

        server.enqueue(ok("""{"code":-101,"message":"账号未登录","data":null}"""))
        val loginFailure = repository.pgcIndex(PgcKind.Bangumi)
        val loginError = (loginFailure as dev.biliglass.data.network.ApiResult.Failure).error
        assertTrue(loginError is DomainError.LoginExpired)
        assertEquals("bili:-101", loginError.diagnosticId)
    }

    @Test
    fun day3RankingUsesLegacyDayAndPreciousEsportsAndTimelineParse() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":5,"bvid":"BV1day3","title":"三日榜","duration":60,"owner":{"mid":1,"name":"A"},"stat":{"view":10}}
                ]}}""",
            ),
        )
        val day3 = repository.ranking(RankingTab.Day3, page = 1, pageSize = 20)
        val dayRequest = server.takeRequest()
        assertEquals("/x/web-interface/ranking", dayRequest.requestUrl?.encodedPath)
        assertEquals("3", dayRequest.requestUrl?.queryParameter("day"))
        assertEquals("0", dayRequest.requestUrl?.queryParameter("rid"))
        assertEquals("BV1day3", day3.getOrNull()!!.items.single().occurrenceId)

        server.enqueue(
            ok(
                """{"code":0,"data":{"title":"入站必刷","media_id":496307088,"explain":"宝藏","list":[
                  {"aid":9007199254740993,"bvid":"BV1precious","cid":88,"pic":"//i0.hdslb.com/p.jpg","title":"必刷视频",
                   "duration":688,"owner":{"mid":7,"name":"作者","face":"//i0.hdslb.com/f.jpg"},
                   "stat":{"view":59258202,"danmaku":317081,"like":6425607},"pubdate":1658707200}
                ]}}""",
            ),
        )
        val precious = repository.precious(page = 1, pageSize = 20)
        val preciousRequest = server.takeRequest()
        assertEquals("/x/web-interface/popular/precious", preciousRequest.requestUrl?.encodedPath)
        assertEquals("1", preciousRequest.requestUrl?.queryParameter("page"))
        assertEquals("100", preciousRequest.requestUrl?.queryParameter("page_size"))
        assertEquals("333.934", preciousRequest.requestUrl?.queryParameter("web_location"))
        val preciousItem = precious.getOrNull()!!.items.single()
        assertEquals(9007199254740993L, preciousItem.aid)
        assertEquals("BV1precious", preciousItem.occurrenceId)
        assertEquals(688, preciousItem.durationSec)
        assertFalse(precious.getOrNull()!!.hasMore)
        assertEquals(null, precious.getOrNull()!!.nextCursor)

        server.enqueue(
            ok(
                """{"code":0,"result":[
                  {"date":"12-24","date_ts":1798041600,"day_of_week":4,"is_today":1,"episodes":[
                    {"episode_id":8558174,"season_id":374576,"title":"新米奇妙妙屋","ep_cover":"//i0.hdslb.com/ep.jpg",
                     "pub_index":"第18话","pub_time":"10:00","pub_ts":1798077600,"published":1,"delay":0},
                    {"episode_id":8558175,"season_id":374577,"title":"中文配音","cover":"http://i0.hdslb.com/cover.jpg",
                     "pub_index":"第19话","pub_time":"11:00"}
                  ]}
                ]}""",
            ),
        )
        server.enqueue(
            ok(
                """{"code":0,"result":[
                  {"date":"12-24","date_ts":1798041600,"day_of_week":4,"is_today":0,"episodes":[
                    {"episode_id":8558176,"season_id":374578,"title":"国创番剧","cover":"//i0.hdslb.com/g.jpg",
                     "pub_index":"第1话","pub_time":"12:00"}
                  ]}
                ]}""",
            ),
        )
        val timeline = repository.pgcTimeline(PgcKind.Bangumi)
        server.takeRequest()
        server.takeRequest()
        val day = timeline.getOrNull()!!.single()
        assertEquals(1798041600L, day.dateTs)
        assertTrue(day.isToday)
        assertEquals(3, day.episodes.size)
        assertTrue(day.episodes.any { it.coverUrl == "https://i0.hdslb.com/ep.jpg" })

        server.enqueue(
            ok(
                """{"code":0,"data":{"page":{"num":1,"size":20,"total":21},"list":[
                  {"id":7017,"title":"S10 决赛","game_stage":"决赛","stime":1601019000,"etime":1601024400,
                   "home_score":3,"away_score":1,"live_room":7734200,"aid":0,"bvid":"","status":0,"live_status":0,
                   "season":{"title":"S10全球总决赛"},
                   "home_team":{"title":"DWG"},"away_team":{"title":"SN"}}
                ]}}""",
            ),
        )
        val esports = repository.esports(page = 1, pageSize = 20)
        val esportsRequest = server.takeRequest()
        assertEquals("/x/esports/matchs/list", esportsRequest.requestUrl?.encodedPath)
        val page = esports.getOrNull()!!
        assertTrue(page.hasMore)
        assertEquals("2", page.nextCursor)
        val match = page.items.single()
        assertEquals(7017L, match.id)
        assertEquals("DWG", match.homeName)
        assertEquals("SN", match.awayName)
        assertEquals(7734200L, match.liveRoomId)
        assertEquals("S10全球总决赛", match.seasonTitle)
    }

    @Test
    fun popularSeriesSignsWithWbiWhenSignerProvided() = runTest {
        val signer = WbiSigner(clients, navUrl = server.url("/nav").toString())
        val signedRepository = DiscoveryRepository(ApiClient(clients), wbiSigner = signer) { snapshot }
        server.enqueue(
            ok(
                """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.jpg","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
            ),
        )
        server.enqueue(
            ok("""{"code":0,"data":{"list":[{"number":404,"subject":"年度套娃","name":"第404期"}]}}"""),
        )
        val list = signedRepository.popularSeriesList()
        server.takeRequest()
        val seriesListRequest = server.takeRequest()
        assertEquals("/x/web-interface/popular/series/list", seriesListRequest.requestUrl?.encodedPath)
        assertTrue(!seriesListRequest.requestUrl?.queryParameter("w_rid").isNullOrBlank())
        assertTrue(!seriesListRequest.requestUrl?.queryParameter("wts").isNullOrBlank())
        assertEquals(404, list.getOrNull()!!.single().number)

        server.enqueue(
            ok(
                """{"code":0,"data":{"config":{"number":404,"name":"第404期 12.11","subject":"年度套娃","label":"第404期"},
                  "reminder":"每周五更新","list":[
                    {"aid":1,"bvid":"BV1series","title":"系列视频","duration":100,"owner":{"mid":3,"name":"UP"},"stat":{"view":9}}
                  ]}}""",
            ),
        )
        val detail = signedRepository.popularSeriesOne(404)
        val oneRequest = server.takeRequest()
        assertEquals("/x/web-interface/popular/series/one", oneRequest.requestUrl?.encodedPath)
        assertEquals("404", oneRequest.requestUrl?.queryParameter("number"))
        assertEquals("BV1series", detail.getOrNull()!!.items.single().occurrenceId)
        assertEquals("第404期", detail.getOrNull()!!.label)
        assertEquals("每周五更新", detail.getOrNull()!!.reminder)
    }

    @Test
    fun rookieAndOriginTabsUseTheirOwnTypeAndCacheIsSessionScoped() = runTest {
        var session = "a"
        val scoped = DiscoveryRepository(
            api = ApiClient(clients),
            sessionKey = { session },
        ) { snapshot }
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":1,"bvid":"BVrookieA","title":"新人A","duration":60,"owner":{"mid":1,"name":"A"},"stat":{"view":1}}
                ]}}""",
            ),
        )
        val rookie = scoped.ranking(RankingTab.Rookie)
        assertEquals("BVrookieA", rookie.getOrNull()!!.items.single().occurrenceId)
        assertEquals("rookie", server.takeRequest().requestUrl?.queryParameter("type"))

        session = "b"
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":2,"bvid":"BVrookieB","title":"新人B","duration":60,"owner":{"mid":2,"name":"B"},"stat":{"view":1}}
                ]}}""",
            ),
        )
        val rookieB = scoped.ranking(RankingTab.Rookie)
        assertEquals("BVrookieB", rookieB.getOrNull()!!.items.single().occurrenceId)
        assertEquals(2, server.requestCount)
        assertEquals("rookie", server.takeRequest().requestUrl?.queryParameter("type"))

        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":3,"bvid":"BVorigin","title":"原创","duration":60,"owner":{"mid":3,"name":"C"},"stat":{"view":1}}
                ]}}""",
            ),
        )
        val origin = scoped.ranking(RankingTab.Origin)
        assertEquals("BVorigin", origin.getOrNull()!!.items.single().occurrenceId)
        assertEquals("origin", server.takeRequest().requestUrl?.queryParameter("type"))

        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"aid":4,"bvid":"BVfullsite","title":"全站新人","duration":60,"owner":{"mid":4,"name":"D"},"stat":{"view":1}}
                ]}}""",
            ),
        )
        val fullSite = scoped.ranking(
            tab = RankingTab.Rookie,
            category = RankingCategories.first { it.key == "anime" },
        )
        val fullSiteRequest = server.takeRequest()
        assertEquals("0", fullSiteRequest.requestUrl?.queryParameter("rid"))
        assertEquals("rookie", fullSiteRequest.requestUrl?.queryParameter("type"))
        assertEquals("BVfullsite", fullSite.getOrNull()!!.items.single().occurrenceId)
    }

    @Test
    fun pgcRankingUsesPgcEndpointsAndParsesSeasonIds() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"result":{"list":[
                  {"title":"番剧榜样本","cover":"//i0.hdslb.com/anime.jpg","url":"https://www.bilibili.com/bangumi/play/ss9007199254740993",
                   "new_ep":{"index_show":"全12话"},"stat":{"follow":12345,"view":67890}}
                ]}}""",
            ),
        )
        val anime = repository.ranking(category = RankingCategories.first { it.key == "anime" })
        val animeRequest = server.takeRequest()
        assertEquals("/pgc/web/rank/list", animeRequest.requestUrl?.encodedPath)
        assertEquals("3", animeRequest.requestUrl?.queryParameter("day"))
        assertEquals("1", animeRequest.requestUrl?.queryParameter("season_type"))
        val animeItem = anime.getOrNull()!!.items.single()
        assertEquals(9007199254740993L, animeItem.seasonId)
        assertEquals(FeedKind.Bangumi, animeItem.kind)
        assertEquals("全12话", animeItem.ownerName)
        assertEquals(67890L, animeItem.playCount)

        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[
                  {"title":"电影榜样本","cover":"//i0.hdslb.com/movie.jpg","url":"https://www.bilibili.com/bangumi/play/ss456",
                   "new_ep":{"index_show":"正片"},"stat":{"follow":20,"view":300}}
                ]}}""",
            ),
        )
        val movie = repository.ranking(category = RankingCategories.first { it.key == "movie" })
        val movieRequest = server.takeRequest()
        assertEquals("/pgc/season/rank/web/list", movieRequest.requestUrl?.encodedPath)
        assertEquals("2", movieRequest.requestUrl?.queryParameter("season_type"))
        assertEquals(456L, movie.getOrNull()!!.items.single().seasonId)
    }

    @Test
    fun pgcConditionCinemaUsesIndexType() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"order":[],"filter":[]}}"""))
        repository.pgcCondition(PgcKind.Cinema)
        val request = server.takeRequest()
        assertEquals("/pgc/season/index/condition", request.requestUrl?.encodedPath)
        assertEquals(null, request.requestUrl?.queryParameter("season_type"))
        assertEquals("102", request.requestUrl?.queryParameter("index_type"))
    }
}
