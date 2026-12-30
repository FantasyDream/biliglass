package dev.biliglass.data.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.settings.BiliEndpoints
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DynamicsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DynamicsRepository

    private fun ok(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    private fun environment() = NetworkEnvironment(
        apiBaseUrl = server.url("/"),
        appBaseUrl = server.url("/"),
        webBaseUrl = server.url("/"),
        credentialHostSuffixes = emptySet(),
        credentialHosts = setOf("localhost"),
    )

    @Before
    fun setUp() = runBlocking {
        server = MockWebServer()
        server.start()
        val store = AccountStore()
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 1001,
                cookies = mapOf("SESSDATA" to "sess", "bili_jct" to "csrf-token"),
            ),
        )
        val clients = HttpClients(
            router = SessionRouter(store),
            environment = environment(),
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val endpoints = BiliEndpoints.all(server.url("/").toString().trimEnd('/'))
        repo = DynamicsRepository(
            api = ApiClient(clients),
            httpClients = clients,
            endpoints = endpoints,
            wbi = WbiSigner(clients, navUrl = endpoints.api("/x/web-interface/nav")),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun selectedAuthorPreservesTabTypeAndKeepsCursor() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"items":[],"has_more":false}}"""))
        val result = repo.loadFeed(DynamicsFeedTab.Video, cursor = "next", hostMid = 42L)
        val url = server.takeRequest().requestUrl
        assertEquals("/x/polymer/web-dynamic/v1/feed/all", url?.encodedPath)
        assertEquals("video", url?.queryParameter("type"))
        assertEquals("42", url?.queryParameter("host_mid"))
        assertEquals("next", url?.queryParameter("offset"))
        assertTrue(result is ApiResult.Success)
    }

    @Test
    fun syntheticRecommendIdsAreRejectedByWriteOperations() = runTest {
        val likeOutcome = repo.like("recommend-BV1xx411c7mD", true)
        val deleteOutcome = repo.delete("recommend-BV1xx411c7mD")
        assertTrue(likeOutcome is WriteOutcome.Rejected)
        assertTrue(deleteOutcome is WriteOutcome.Rejected)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun feedParsesAuthorImagesStatsAndPagination() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"0","data":{"offset":"cursor-2","has_more":true,"items":[
                  {"id_str":"dyn-1","type":"DYNAMIC_TYPE_DRAW","modules":{
                    "module_author":{"mid":42,"name":"测试UP","face":"//i0.hdslb.com/face.jpg","pub_time":"1小时前","pub_ts":1700000000},
                    "module_dynamic":{"desc":{"text":"这是一条动态"},"major":{"draw":{"items":[
                      {"src":"//i0.hdslb.com/a.jpg"},{"src":"//i0.hdslb.com/b.jpg"}]}}},
                    "module_stat":{"like":{"count":10,"status":true},"comment":{"count":2},"forward":{"count":1}}
                  }}]}}""",
            ),
        )
        val result = repo.loadFeed(DynamicsFeedTab.All)
        val request = server.takeRequest()
        assertEquals("/x/polymer/web-dynamic/v1/feed/all", request.requestUrl?.encodedPath)
        assertEquals("all", request.requestUrl?.queryParameter("type"))
        assertTrue(request.requestUrl?.queryParameter("features")!!.contains("itemOpusStyle"))
        assertTrue(request.getHeader("Cookie")!!.contains("bili_jct=csrf-token"))
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals("cursor-2", page.nextOffset)
        assertTrue(page.hasMore)
        val item = page.items.single()
        assertEquals("dyn-1", item.id)
        assertEquals("测试UP", item.author?.name)
        assertEquals("https://i0.hdslb.com/face.jpg", item.author?.face)
        assertEquals("这是一条动态", item.content)
        assertEquals(listOf("https://i0.hdslb.com/a.jpg", "https://i0.hdslb.com/b.jpg"), item.images)
        assertTrue(item.stats.liked)
        assertEquals(10L, item.stats.likeCount)
        assertEquals(2L, item.stats.commentCount)
    }

    @Test
    fun anonymousFeedFailsWithoutSendingProtectedRequest() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = environment(),
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val anonymousRepo = DynamicsRepository(ApiClient(clients), clients)
        val result = anonymousRepo.loadFeed(DynamicsFeedTab.All)
        assertTrue(result is ApiResult.Failure)
        assertEquals("login-required", (result as ApiResult.Failure).error.diagnosticId)
        assertTrue(result.error is DomainError.LoginExpired)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun publishSerializesTextImagesScheduleTopicAndOptions() = runTest {
        server.enqueue(ok("""{"code":0,"message":"0","data":{"dyn_id":"dyn-new"}}"""))
        val outcome = repo.publish(
            DynamicComposeRequest(
                text = "hello dynamic",
                title = "标题",
                images = listOf(UploadedDynamicImage("https://i0.hdslb.com/a.jpg", 10, 20, 1.5)),
                topic = DynamicTopic(id = 9, name = "测试话题"),
                publishTimeSeconds = 1_700_000_100L,
                privatePub = true,
                replyOption = DynamicReplyOption.Close,
                voteId = 5,
                voteTitle = "投票",
            ),
        )
        val request = server.takeRequest()
        assertEquals("/x/dynamic/feed/create/dyn", request.requestUrl?.encodedPath)
        assertEquals("POST", request.method)
        assertEquals("csrf-token", request.requestUrl?.queryParameter("csrf"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"dyn_req\""))
        assertTrue(body.contains("\"raw_text\":\"hello dynamic\""))
        assertTrue(body.contains("\"title\":\"标题\""))
        assertTrue(body.contains("\"scene\":2"))
        assertTrue(body.contains("\"img_src\":\"https://i0.hdslb.com/a.jpg\""))
        assertTrue(body.contains("\"timer_pub_time\":1700000100"))
        assertTrue(body.contains("\"private_pub\":1"))
        assertTrue(body.contains("\"close_comment\":1"))
        assertTrue(body.contains("\"topic\""))
        assertTrue(body.contains("\"测试话题\""))
        assertTrue(outcome is WriteOutcome.Confirmed)
        assertEquals("dyn-new", (outcome as WriteOutcome.Confirmed).value.dynamicId)
    }

    @Test
    fun uncertainLikeChecksDetailAndNeverReplaysPost() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))
        server.enqueue(MockResponse().setResponseCode(500).setBody("detail unavailable"))
        val outcome = repo.like("dyn-1", up = true)
        assertTrue(outcome is WriteOutcome.Uncertain)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("POST", first.method)
        assertEquals("/x/dynamic/feed/dyn/thumb", first.requestUrl?.encodedPath)
        assertTrue(first.body.readUtf8().contains("up=1"))
        assertEquals("GET", second.method)
        assertEquals("/x/polymer/web-dynamic/v1/detail", second.requestUrl?.encodedPath)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun repostUsesCreateEndpointWithWebRepostSource() = runTest {
        server.enqueue(ok("""{"code":0,"message":"0","data":{"dyn_id":"dyn-repost"}}"""))
        val outcome = repo.repost("dyn-old", dynType = 1, text = "转发语")
        assertTrue(outcome is WriteOutcome.Confirmed)
        assertEquals("dyn-repost", (outcome as WriteOutcome.Confirmed).value.dynamicId)
        val request = server.takeRequest()
        assertEquals("/x/dynamic/feed/create/dyn", request.requestUrl?.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"web_repost_src\""))
        assertTrue(body.contains("\"dyn_id_str\":\"dyn-old\""))
        assertTrue(body.contains("\"scene\":4"))
        assertTrue(body.contains("\"raw_text\":\"转发语\""))
    }

    @Test
    fun editUsesSignedEditEndpointAndTopLevelTopic() = runTest {
        server.enqueue(
            ok(
                """{"code":-101,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
            ),
        )
        server.enqueue(ok("""{"code":0,"message":"0","data":null}"""))
        val outcome = repo.edit(
            "dyn-1",
            DynamicComposeRequest(
                text = "修改后的正文",
                topic = DynamicTopic(9, "测试话题"),
                privatePub = true,
                voteId = 55,
                voteTitle = "投票",
            ),
        )
        assertTrue(outcome is WriteOutcome.Confirmed)
        assertEquals("/x/web-interface/nav", server.takeRequest().requestUrl?.encodedPath)
        val request = server.takeRequest()
        assertEquals("/x/dynamic/feed/edit/dyn", request.requestUrl?.encodedPath)
        assertNotNull(request.requestUrl?.queryParameter("w_rid"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"dyn_id_str\":\"dyn-1\""))
        assertTrue(body.contains("\"topic\":{\"id\":9"))
        assertTrue(body.contains("\"private_pub\":1"))
        assertTrue(body.contains("\"biz_id\":\"55\""))
    }

    @Test
    fun updateVoteUsesVoteUpdateEndpointWithFullFields() = runTest {
        server.enqueue(ok("""{"code":0,"message":"0","data":{"vote_id":55}}"""))
        val outcome = repo.updateVote(
            55,
            DynamicVoteCreateRequest(
                title = "新投票",
                description = "说明",
                options = listOf("甲", "乙"),
                durationSeconds = 3600,
                multiSelect = true,
                anonymous = true,
            ),
        )
        assertTrue(outcome is WriteOutcome.Confirmed)
        assertEquals(55L, (outcome as WriteOutcome.Confirmed).value)
        val request = server.takeRequest()
        assertEquals("/x/vote/update", request.requestUrl?.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"vote_id\":55"))
        assertTrue(body.contains("\"choice_cnt\":2"))
        assertTrue(body.contains("\"desc\":\"说明\""))
        assertTrue(body.contains("\"duration\":3600"))
    }

    @Test
    fun feedParsesReserveCardButtonAndPgcVideoFields() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"0","data":{"offset":"","has_more":false,"items":[
                  {"id_str":"dyn-reserve","type":"DYNAMIC_TYPE_DRAW","modules":{
                    "module_author":{"mid":42,"name":"UP","pub_time":"刚刚"},
                    "module_dynamic":{"desc":{"text":"预约动态"},"major":null,"additional":{"type":"ADDITIONAL_TYPE_RESERVE",
                      "reserve":{"title":"直播预约","desc1":{"text":"今晚八点"},"desc2":{"text":"已有12人预约"},
                        "rid":777,"reserve_total":12,"state":0,
                        "button":{"status":1,"type":2,"check":{"text":"已预约"},"uncheck":{"text":"预约"}}}}}}},
                  {"id_str":"dyn-pgc","type":"DYNAMIC_TYPE_PGC","modules":{
                    "module_author":{"mid":43,"name":"番剧官方","pub_time":"刚刚"},
                    "module_dynamic":{"desc":{"text":"新番"},"major":{"type":"MAJOR_TYPE_PGC","pgc":{
                      "title":"测试番剧","cover":"//i0.hdslb.com/p.jpg","epid":555,"season_id":9,"bvid":" "}}}}}
                ]}}""",
            ),
        )
        val page = (repo.loadFeed(DynamicsFeedTab.All) as ApiResult.Success).value
        val reserveItem = page.items.first { it.id == "dyn-reserve" }
        val reserve = reserveItem.reserve!!
        assertEquals(777L, reserve.reserveId)
        assertTrue(reserve.reserved.not())
        assertEquals("预约", reserve.uncheckText)
        assertEquals("已预约", reserve.checkText)
        assertEquals(1, reserve.buttonStatus)
        assertEquals(2, reserve.buttonType)
        assertTrue(reserve.description.contains("今晚八点"))
        assertTrue(reserve.description.contains("已有12人预约"))
        val pgc = page.items.first { it.id == "dyn-pgc" }.video!!
        assertNull(pgc.bvid)
        assertNull(pgc.aid)
        assertEquals(555L, pgc.epid)
        assertEquals(9L, pgc.seasonId)
    }

    @Test
    fun dynamicMediaUpgradesHttpAndFallsBackToAliasesIncludingForwardedOrig() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"0","data":{"offset":"","has_more":false,"items":[
                  {"id_str":"dyn-images","type":"DYNAMIC_TYPE_DRAW","modules":{
                    "module_author":{"mid":42,"name":"UP"},
                    "module_dynamic":{"major":{"opus":{"pics":[
                      {"url":" http://i0.hdslb.com/bfs/dyn/a.jpg ","src":"https://i0.hdslb.com/ignored.jpg"},
                      {"url":"","src":"//i1.hdslb.com/bfs/dyn/b.jpg"}
                    ]}}}
                  }},
                  {"id_str":"dyn-video","type":"DYNAMIC_TYPE_AV","modules":{
                    "module_author":{"mid":42,"name":"UP"},
                    "module_dynamic":{"major":{"archive":{
                      "title":"普通视频","bvid":"BV1cover","cover":"","pic":"http://i1.hdslb.com/bfs/archive/cover.jpg"
                    }}}
                  }},
                  {"id_str":"dyn-forward-images","type":"DYNAMIC_TYPE_FORWARD","modules":{
                    "module_author":{"mid":43,"name":"转发者"},"module_dynamic":{"desc":{"text":"转发"}}
                  },"orig":{"id_str":"orig-images","type":"DYNAMIC_TYPE_DRAW","modules":{
                    "module_author":{"mid":44,"name":"原作者"},
                    "module_dynamic":{"major":{"opus":{"pics":[
                      {"url":"http://i2.hdslb.com/bfs/orig.jpg"}
                    ]}}}
                  }}},
                  {"id_str":"dyn-forward-video","type":"DYNAMIC_TYPE_FORWARD","modules":{
                    "module_author":{"mid":43,"name":"转发者"},"module_dynamic":{"desc":{"text":"转发视频"}}
                  },"orig":{"id_str":"orig-video","type":"DYNAMIC_TYPE_AV","modules":{
                    "module_author":{"mid":44,"name":"原作者"},
                    "module_dynamic":{"major":{"archive":{
                      "title":"原视频","bvid":"BV1orig","cover":"http://i0.hdslb.com/bfs/orig-video.jpg"
                    }}}
                  }}},
                  {"id_str":"dyn-forward-article","type":"DYNAMIC_TYPE_FORWARD","modules":{
                    "module_author":{"mid":43,"name":"转发者"},"module_dynamic":{"desc":{"text":"转发专栏"}}
                  },"orig":{"id_str":"orig-article","type":"DYNAMIC_TYPE_ARTICLE","modules":{
                    "module_author":{"mid":44,"name":"原作者"},
                    "module_dynamic":{"major":{"article":{
                      "id":123,"title":"原专栏","cover":"","covers":["//i2.hdslb.com/bfs/orig-article.jpg"]
                    }}}
                  }}}
                ]}}""",
            ),
        )

        val page = (repo.loadFeed(DynamicsFeedTab.All) as ApiResult.Success).value
        val images = page.items.first { it.id == "dyn-images" }
        assertEquals(
            listOf(
                "https://i0.hdslb.com/bfs/dyn/a.jpg",
                "https://i1.hdslb.com/bfs/dyn/b.jpg",
            ),
            images.images,
        )
        assertEquals(
            "https://i1.hdslb.com/bfs/archive/cover.jpg",
            page.items.first { it.id == "dyn-video" }.video?.cover,
        )
        val forwardedImages = page.items.first { it.id == "dyn-forward-images" }.forward
        assertEquals(listOf("https://i2.hdslb.com/bfs/orig.jpg"), forwardedImages?.images)
        val forwardedVideo = page.items.first { it.id == "dyn-forward-video" }.forward
        assertEquals("https://i0.hdslb.com/bfs/orig-video.jpg", forwardedVideo?.video?.cover)
        val forwardedArticle = page.items.first { it.id == "dyn-forward-article" }.forward
        assertEquals("https://i2.hdslb.com/bfs/orig-article.jpg", forwardedArticle?.article?.cover)
    }

    @Test
    fun recommendFeedUpgradesHttpVideoCoverAndAuthorFace() = runTest {
        server.enqueue(
            ok(
                """{"code":-101,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
            ),
        )
        server.enqueue(
            ok(
                """{"code":0,"message":"OK","data":{"item":[
                  {"id":123,"bvid":"BV1recommend","cid":456,"goto":"av",
                    "pic":"http://i1.hdslb.com/bfs/archive/recommend.jpg","title":"推荐视频","duration":65,
                    "owner":{"mid":5,"name":"推荐UP","face":"http://i0.hdslb.com/face.jpg"},
                    "stat":{"view":10,"danmaku":2,"like":3,"reply":4,"share":5}}
                ]}}""",
            ),
        )

        val page = (repo.loadRecommend() as ApiResult.Success).value
        val item = page.items.single()
        assertEquals("https://i1.hdslb.com/bfs/archive/recommend.jpg", item.video?.cover)
        assertEquals("https://i0.hdslb.com/face.jpg", item.author?.face)
        assertEquals("/x/web-interface/nav", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/web-interface/wbi/index/top/feed/rcmd", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun createVoteSupportsImageOptionsAndChoiceCount() = runTest {
        server.enqueue(ok("""{"code":0,"message":"0","data":{"vote_id":88}}"""))
        val outcome = repo.createVote(
            DynamicVoteCreateRequest(
                title = "图片投票",
                options = listOf("甲", "乙"),
                imageUrls = listOf("https://i0.hdslb.com/a.jpg", "https://i0.hdslb.com/b.jpg"),
                choiceCount = 2,
            ),
        )
        assertTrue(outcome is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("/x/vote/create", request.requestUrl?.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"type\":1"))
        assertTrue(body.contains("\"choice_cnt\":2"))
        assertTrue(body.contains("\"img_url\":\"https://i0.hdslb.com/a.jpg\""))
    }

    @Test
    fun commentCtimeIsRenderedAsReadableTime() = runTest {
        server.enqueue(ok("""{"code":0,"message":"0","data":{"replies":[{"rpid":1,"ctime":1700000000,
            "member":{"uname":"评论者"},"content":{"message":"评论"}}],"page":{"count":1,"size":20}}}"""))
        val page = (repo.loadComments(123L, 17, 1) as ApiResult.Success).value
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(page.items.single().timeText))
    }

    @Test
    fun searchMentionsParsesGroupsAndUpgradesFaces() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"message":"0","data":{"groups":[
                  {"group_name":"最近联系","items":[
                    {"uid":101,"name":"小透明","face":"http://i0.hdslb.com/101.jpg","fans":520},
                    {"uid":0,"name":""}
                  ]},
                  {"group_name":"空分组","items":[]}
                ]}}""",
            ),
        )
        val groups = (repo.searchMentions("小透") as ApiResult.Success).value
        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals("最近联系", group.groupName)
        assertEquals(1, group.items.size)
        val user = group.items.single()
        assertEquals(101L, user.uid)
        assertEquals("小透明", user.name)
        assertEquals("https://i0.hdslb.com/101.jpg", user.face)
        assertEquals(520L, user.fans)

        val req = server.takeRequest().requestUrl!!
        assertEquals("/x/polymer/web-dynamic/v1/mention/search", req.encodedPath)
        assertEquals("小透", req.queryParameter("keyword"))
        assertEquals("333.1365", req.queryParameter("web_location"))
    }

    @Test
    fun topicPublishSearchHandlesPageNumAndOffsetPagination() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = environment(),
            waiter = BackoffWaiter { },
        )
        val topicRepo = TopicRepository(
            api = ApiClient(clients),
            httpClients = clients,
            endpoints = BiliEndpoints(
                apiBaseUrl = server.url("/").toString().trimEnd('/'),
                appBaseUrl = server.url("/").toString().trimEnd('/'),
            ),
        )
        server.enqueue(
            ok("""{"code":0,"message":"0","data":{"topic_items":[{"id":901,"name":"BiliGlass","description":"玻璃质感"}]}}"""),
        )
        server.enqueue(
            ok("""{"code":0,"message":"0","data":{"topic_items":[{"id":902,"name":"第二页话题"}]}}"""),
        )

        val page1 = (topicRepo.searchPublishTopics(keywords = " Bili ", pageNum = 1, content = "正文") as ApiResult.Success).value
        assertEquals(1, page1.size)
        assertEquals(901L, page1.single().id)
        assertEquals("BiliGlass", page1.single().name)

        val page2 = (topicRepo.searchPublishTopics(keywords = "Bili", pageNum = 2) as ApiResult.Success).value
        assertEquals(902L, page2.single().id)

        val req1 = server.takeRequest().requestUrl!!
        assertEquals("/x/topic/pub/search", req1.encodedPath)
        assertEquals("Bili", req1.queryParameter("keywords"))
        assertEquals("正文", req1.queryParameter("content"))
        assertEquals("20", req1.queryParameter("page_size"))
        assertEquals("1", req1.queryParameter("page_num"))
        assertNull(req1.queryParameter("offset"))

        val req2 = server.takeRequest().requestUrl!!
        assertEquals("/x/topic/pub/search", req2.encodedPath)
        assertEquals("20", req2.queryParameter("offset"))
        assertNull(req2.queryParameter("page_num"))
    }

    @Test
    fun recommendPubTimeFormatsRelativeDurationInsteadOfRawEpochMinutes() {
        val nowSec = 1_798_000_000L
        assertEquals("刚刚", formatRecommendPubTime(nowSec - 20L, nowSec = nowSec))
        assertEquals("15分钟前", formatRecommendPubTime(nowSec - 900L, nowSec = nowSec))
        assertEquals("3小时前", formatRecommendPubTime(nowSec - 10_800L, nowSec = nowSec))
        assertEquals("", formatRecommendPubTime(0L, nowSec = nowSec))
    }

    @Test
    fun recommendedTopicsFallbackToPublishSearchWhenRcmdReturnsNullData() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = environment(),
            waiter = BackoffWaiter { },
        )
        val topicRepo = TopicRepository(
            api = ApiClient(clients),
            httpClients = clients,
            endpoints = BiliEndpoints(
                apiBaseUrl = server.url("/").toString().trimEnd('/'),
                appBaseUrl = server.url("/").toString().trimEnd('/'),
            ),
        )
        server.enqueue(ok("""{"code":0,"message":"OK","ttl":1,"data":null}"""))
        server.enqueue(
            ok("""{"code":0,"message":"OK","data":{"topic_items":[{"id":1269670,"name":"小剧场过大年"}]}}"""),
        )

        val topics = (topicRepo.loadRecommended(10) as ApiResult.Success).value
        assertEquals(1, topics.size)
        assertEquals(1269670L, topics.single().id)
        assertEquals("小剧场过大年", topics.single().name)
    }

    @Test
    fun articleListFormatsUnixPublishTimeAndViewCount() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = environment(),
            waiter = BackoffWaiter { },
        )
        val endpoints = BiliEndpoints(
            apiBaseUrl = server.url("/").toString().trimEnd('/'),
            appBaseUrl = server.url("/").toString().trimEnd('/'),
        )
        val articleRepo = ArticleRepository(ApiClient(clients), clients, endpoints)
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":{"id":153371,"name":"新番导视","articles_count":1},
                   "author":{"mid":1,"name":"补番目录"},
                   "articles":[{"id":4001,"title":"测试专栏","image_urls":["http://i0.hdslb.com/a.jpg"],
                   "publish_time":1751278800,"stats":{"view":53564}}]}}""",
            ),
        )
        val page = (articleRepo.loadList(153371L) as ApiResult.Success).value
        val item = page.articles.single()
        assertEquals("https://i0.hdslb.com/a.jpg", item.cover)
        assertEquals("5.4万", item.readText)
        assertTrue(item.publishTimeText?.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) == true)
    }

    @Test
    fun parsesLiveRcmdAndLiveMajorCards() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"has_more":false,"items":[
                  {"id_str":"dyn_live_rcmd","type":"DYNAMIC_TYPE_LIVE_RCMD","modules":{
                    "module_author":{"mid":42,"name":"PoorPlayers 穷玩组","pub_action":"直播了"},
                    "module_dynamic":{"major":{"type":"MAJOR_TYPE_LIVE_RCMD","live_rcmd":{
                      "content":"{\"live_play_info\":{\"room_id\":225566,\"live_status\":1,\"title\":\"晚上一起联机\",\"cover\":\"http://i0.hdslb.com/live1.jpg\",\"area_name\":\"单机游戏\",\"watched_show\":{\"text_large\":\"1.2万人看过\"}}}"
                    }}},
                    "module_stat":{"like":{"count":7},"comment":{"count":0},"forward":{"count":0}}
                  }},
                  {"id_str":"dyn_live_2","type":"DYNAMIC_TYPE_LIVE","modules":{
                    "module_author":{"mid":43,"name":"测试主播","pub_action":"开播了"},
                    "module_dynamic":{"major":{"type":"MAJOR_TYPE_LIVE","live":{
                      "id":889900,"title":"测试直播间","cover":"//i0.hdslb.com/live2.jpg","desc_first":"虚拟主播","desc_second":"345看过","live_state":0,"badge":{"text":"直播结束"}
                    }}}
                  }}
                ]}}""",
            ),
        )
        val page = (repo.loadFeed(DynamicsFeedTab.All) as ApiResult.Success).value
        assertEquals(2, page.items.size)
        val rcmd = page.items[0].live
        assertEquals(225566L, rcmd?.roomId)
        assertEquals("晚上一起联机", rcmd?.title)
        assertEquals("https://i0.hdslb.com/live1.jpg", rcmd?.cover)
        assertEquals("单机游戏", rcmd?.areaName)
        assertEquals("1.2万人看过", rcmd?.watchedText)
        assertEquals(1, rcmd?.liveStatus)
        assertEquals("直播中", rcmd?.badgeText)

        val live2 = page.items[1].live
        assertEquals(889900L, live2?.roomId)
        assertEquals("测试直播间", live2?.title)
        assertEquals("https://i0.hdslb.com/live2.jpg", live2?.cover)
        assertEquals("虚拟主播", live2?.areaName)
        assertEquals("345看过", live2?.watchedText)
        assertEquals(0, live2?.liveStatus)
        assertEquals("直播结束", live2?.badgeText)
    }

    @Test
    fun opusArticleDynamicExtractsCvidFromBasicAndNormalizesJumpUrl() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"has_more":false,"offset":"","items":[{
                  "id_str":"1051234567890123456",
                  "type":"DYNAMIC_TYPE_ARTICLE",
                  "basic":{"comment_type":12,"comment_id_str":"38123456","rid_str":"38123456"},
                  "modules":{
                    "module_author":{"mid":99,"name":"专栏作者"},
                    "module_dynamic":{"major":{
                      "type":"MAJOR_TYPE_OPUS",
                      "opus":{
                        "title":"新版专栏标题",
                        "jump_url":"//www.bilibili.com/opus/1051234567890123456",
                        "summary":{"text":"专栏摘要"},
                        "pics":[{"url":"http://i0.hdslb.com/bfs/opus-cover.jpg"}]
                      }
                    }}
                  }
                }]}}""",
            ),
        )
        val page = (repo.loadFeed(DynamicsFeedTab.All) as ApiResult.Success).value
        val article = page.items.single().article
        assertEquals(38123456L, article?.cvid)
        assertEquals("新版专栏标题", article?.title)
        assertEquals("https://www.bilibili.com/opus/1051234567890123456", article?.jumpUrl)
        assertEquals("https://i0.hdslb.com/bfs/opus-cover.jpg", article?.cover)
    }
}
