package dev.biliglass.data.video

import dev.biliglass.data.playback.PlayerInfoSource
import dev.biliglass.data.playback.SubtitleRepository
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder

class VideoExtrasRepositoryTest {
    private lateinit var subtitles: SubtitleRepository
    private lateinit var server: MockWebServer
    private lateinit var repository: VideoExtrasRepository
    private lateinit var authenticatedRepository: VideoExtrasRepository
    private val recordedPosts = mutableListOf<Pair<String, Map<String, String>>>()
    private val recordedRequests = mutableListOf<RecordedRequest>()
    private val playerBodiesByCid = mutableMapOf<String, String>()
    private var playerInfoHttpStatus = 200
    private var playerV2Responder: ((RecordedRequest) -> MockResponse)? = null
    private var viewDetailHttpStatus = 200
    private var viewDetailBody = DEFAULT_VIEW_DETAIL_BODY

    @Before
    fun setUp() {
        recordedPosts.clear()
        recordedRequests.clear()
        playerBodiesByCid.clear()
        playerInfoHttpStatus = 200
        playerV2Responder = null
        viewDetailHttpStatus = 200
        viewDetailBody = DEFAULT_VIEW_DETAIL_BODY
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recordedRequests += request
                val path = request.requestUrl?.encodedPath.orEmpty()
                if (request.method == "POST") {
                    val body = request.body.readUtf8()
                    val parsed = body.split('&')
                        .filter { it.isNotBlank() }
                        .associate { pair ->
                            val idx = pair.indexOf('=')
                            if (idx < 0) pair to "" else {
                                URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                            }
                        }
                    recordedPosts += path to parsed
                }
                return when (path) {
                    "/pgc/view/web/season" -> json(
                        """{"code":0,"result":{"season_id":88,"season_title":"示例番剧","section":[{"episodes":[{"ep_id":1001,"cid":2001,"title":"1","long_title":"第一集","duration":1200000,"bad":0,"badge":"会员"}]}],"rating":{"score":9.5,"count":1234},"stat":{"favorites":5678}}}""",
                    )
                    "/pgc/review/short/list" -> json(
                        """{"code":0,"data":{"list":[{"review_id":9,"title":"好看","content":"内容","score":9,"author":{"mid":7,"uname":"甲","avatar":"//i0.hdslb.com/a.jpg"},"stat":{"likes":3,"liked":1,"disliked":0}}],"next":"cursor2","count":90}}""",
                    )
                    "/pgc/review/action/like",
                    "/pgc/review/action/dislike",
                    "/pgc/review/short/post",
                    "/pgc/review/short/modify",
                    "/pgc/review/short/del",
                    -> json("""{"code":0,"message":"0","data":{}}""")
                    "/x/web-interface/view/detail" -> response(viewDetailHttpStatus, viewDetailBody)
                    "/x/player/wbi/v2" -> {
                        val cid = request.requestUrl?.queryParameter("cid")
                        response(
                            playerInfoHttpStatus,
                            cid?.let(playerBodiesByCid::get) ?: DEFAULT_PLAYER_BODY,
                        )
                    }
                    "/x/player/v2" -> playerV2Responder?.invoke(request)
                        ?: response(404, """{"code":-404,"message":"not found"}""")
                    "/x/web-interface/view/conclusion/get" -> json(
                        """{"code":0,"data":{"model_result":{"summary":"AI 总结","outline":[{"title":"大纲","part_outline":[{"timestamp":12,"content":"要点一"},{"timestamp":45,"content":"要点二"}]}]}}}""",
                    )
                    else -> MockResponse().setResponseCode(404).setBody("""{"code":-404,"message":"not found"}""")
                }
            }
        }
        server.start()
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = environment,
            waiter = BackoffWaiter { },
        )
        val api = ApiClient(clients)
        val source = PlayerInfoSource(api, null)
        repository = VideoExtrasRepository(api, playerInfo = source)
        subtitles = SubtitleRepository(api, playerInfo = source)
        authenticatedRepository = VideoExtrasRepository(ApiClient(clients)) { "test-csrf" }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun playerFailureRemainsRetryableWhenDetailSucceeds() = runTest {
        playerBodiesByCid["77"] = """{"code":-400,"message":"invalid"}"""
        val first = repository.load(bvid = "BV1Test", cid = 77L) as ApiResult.Success
        assertTrue(first.value.chapterRequestFailed)
        playerBodiesByCid.remove("77")
        val retry = repository.load(bvid = "BV1Test", cid = 77L) as ApiResult.Success
        assertTrue(!retry.value.chapterRequestFailed)
        assertEquals("高能", retry.value.viewPoints.single().content)
    }

    @Test
    fun emptyObjectFallsBackButExplicitEmptyChaptersAreAuthoritative() = runTest {
        playerBodiesByCid["78"] = """{"code":0,"data":{}}"""
        playerBodiesByCid["79"] = """{"code":0,"data":{"view_points":[]}}"""
        playerV2Responder = { json("""{"code":0,"data":{"view_points":[
            {"type":2,"from":0,"to":10,"content":"可恢复的章节"}
        ]}}""") }

        val recovered = repository.load(bvid = "BV1Multi", cid = 78L) as ApiResult.Success
        assertEquals("可恢复的章节", recovered.value.viewPoints.single().content)
        val empty = repository.load(bvid = "BV1Multi", cid = 79L) as ApiResult.Success
        assertTrue(empty.value.viewPoints.isEmpty())
        assertTrue(!empty.value.chapterRequestFailed)
        val request = recordedRequests.single { it.requestUrl?.encodedPath == "/x/player/v2" }
        assertEquals("78", request.requestUrl?.queryParameter("cid"))
    }

    @Test
    fun selectedPartUsesUnsignedPlayerFallbackWithoutLeakingDefaultPartChapters() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"cid":77,"view_points":[
            {"type":2,"from":0,"to":25,"content":"默认分P"}
        ],"chapters":[
            {"start":0,"end":25,"title":"默认分P章节"}
        ]}}}"""
        playerInfoHttpStatus = 503
        playerBodiesByCid["78"] = """{"code":-500,"message":"player unavailable"}"""
        playerV2Responder = { request ->
            assertEquals("BV1Multi", request.requestUrl?.queryParameter("bvid"))
            assertEquals("78", request.requestUrl?.queryParameter("cid"))
            json("""{"code":0,"data":{"view_points":[
                {"type":2,"from":3,"to":20,"content":"第二P章节"}
            ]}}""")
        }

        val result = repository.load(bvid = "BV1Multi", aid = 42L, cid = 78L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        assertEquals("第二P章节", extras.viewPoints.single().content)
        assertEquals(3_000L, extras.viewPoints.single().fromMs)
        assertTrue(extras.chapters.isEmpty())
        assertTrue(!extras.chapterRequestFailed)
        assertTrue(
            recordedRequests.any {
                it.requestUrl?.encodedPath == "/x/player/wbi/v2" &&
                    it.requestUrl?.queryParameter("cid") == "78"
            },
        )
        assertTrue(
            recordedRequests.any {
                it.requestUrl?.encodedPath == "/x/player/v2" &&
                    it.requestUrl?.queryParameter("cid") == "78"
            },
        )
    }

    @Test
    fun playerFallbackRetriesWithAidWhenBvidFails() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"cid":77}}}"""
        playerBodiesByCid["77"] = """{"code":-500,"message":"signed endpoint failed"}"""
        playerV2Responder = { request ->
            when {
                request.requestUrl?.queryParameter("bvid") != null -> json(
                    """{"code":-500,"message":"bvid attempt failed"}""",
                )
                request.requestUrl?.queryParameter("aid") == "42" -> json(
                    """{"code":0,"data":{"view_points":[
                        {"type":2,"from":8,"to":19,"content":"AID 章节"}
                    ]}}""",
                )
                else -> response(404, """{"code":-404,"message":"not found"}""")
            }
        }

        val result = repository.load(bvid = "BV1Fallback", aid = 42L, cid = 77L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        assertEquals("AID 章节", extras.viewPoints.single().content)
        assertTrue(!extras.chapterRequestFailed)

        val fallbacks = recordedRequests.filter { it.requestUrl?.encodedPath == "/x/player/v2" }
        assertEquals(2, fallbacks.size)
        assertEquals("BV1Fallback", fallbacks[0].requestUrl?.queryParameter("bvid"))
        assertNull(fallbacks[0].requestUrl?.queryParameter("aid"))
        assertNull(fallbacks[1].requestUrl?.queryParameter("bvid"))
        assertEquals("42", fallbacks[1].requestUrl?.queryParameter("aid"))
    }

    @Test
    fun selectedPartStaysEmptyAndRetryableWhenEveryPlayerPathFails() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"cid":77,"view_points":[
            {"type":2,"from":0,"to":25,"content":"默认分P"}
        ],"chapters":[
            {"start":0,"end":25,"title":"默认分P章节"}
        ]}}}"""
        playerBodiesByCid["78"] = """{"code":-500,"message":"signed endpoint failed"}"""
        playerV2Responder = {
            json("""{"code":-500,"message":"fallback failed"}""")
        }

        val result = repository.load(bvid = "BV1Multi", aid = 42L, cid = 78L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        assertTrue(extras.viewPoints.isEmpty())
        assertTrue(extras.chapters.isEmpty())
        assertTrue(extras.chapterRequestFailed)
    }

    @Test
    fun chaptersArriveBeforeDetailAndShareWebRequestWithSubtitles() = runTest {
        var early = false
        repository.load(bvid = "BV1Test", cid = 77L) {
            early = it.viewPoints.single().content == "高能" && recordedRequests.size == 1
        }
        assertTrue(early)
        subtitles.loadTracks(bvid = "BV1Test", cid = 77L)
        val request = recordedRequests.single { it.requestUrl?.encodedPath == "/x/player/wbi/v2" }
        assertTrue(request.getHeader("User-Agent").orEmpty().contains("Chrome/"))
    }

    @Test
    fun emptyPlayerResponseOnlyRetainsMatchingDetailChapters() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"cid":77,"view_points":[
            {"type":2,"from":0,"to":25,"content":"第一集"}
        ]}}}"""
        for (cid in listOf(77L, 78L)) {
            playerBodiesByCid[cid.toString()] = """{"code":0,"data":{"view_points":[]}}"""
            val result = repository.load(bvid = "BV1Test", cid = cid) as ApiResult.Success
            assertEquals(cid == 77L, result.value.viewPoints.isNotEmpty())
        }
    }

    @Test
    fun shortChapterMillisecondFieldsStayInMilliseconds() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"chapters":[
            {"start_ms":15000,"end_ms":29500,"title":"片段"}
        ]}}}"""
        val result = repository.load(bvid = "BV1Extras") as ApiResult.Success
        val chapter = result.value.chapters.single()
        assertEquals(15_000L, chapter.startMs)
        assertEquals(29_500L, chapter.endMs)
    }

    @Test
    fun collectionReadsNestedPartAndDropsUnplayableRows() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"ugc_season":{"sections":[{"episodes":[
            {"arc":{"bvid":"BV1Extras","aid":42},"page":{"cid":234,"page":2,"part":"第二段"}},
            {"aid":0,"title":"失效视频"}
        ]}]}}}}"""
        val result = repository.load(bvid = "BV1Extras", cid = 2001L) as ApiResult.Success
        assertEquals(
            CollectionEpisode("BV1Extras", 42, 234, "第二段", 2),
            result.value.collections.single().episodes.single(),
        )
    }

    @Test
    fun pgcSeasonParsesSectionsRatingAndEpisodes() = runTest {
        val result = repository.loadPgc(seasonId = 88L)
        assertTrue(result.toString(), result is ApiResult.Success)
        val pgc = (result as ApiResult.Success).value
        assertEquals(88L, pgc.seasonId ?: 0L)
        assertEquals("示例番剧", pgc.title)
        assertEquals(9.5f, pgc.ratingScore ?: 0f)
        assertEquals(1234L, pgc.reviewCount)
        assertEquals(5678L, pgc.followCount)
        assertNull(pgc.safeEmptyReason)
        val episode = pgc.episodes.single()
        assertEquals(1001L, episode.epId)
        assertEquals(2001L, episode.cid ?: 0L)
        assertEquals("第一集", episode.longTitle)
        assertEquals(1_200_000L, episode.durationMs)
    }

    @Test
    fun pgcReviewsParseCursorAuthorAndScore() = runTest {
        val result = repository.loadPgcReviews(mediaId = 88L)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals("cursor2", page.nextCursor)
        assertEquals(90L, page.total)
        val review = page.items.single()
        assertEquals(9L, review.reviewId ?: 0L)
        assertEquals(4.5f, review.score ?: 0f)
        assertEquals("甲", review.authorName)
        assertEquals("https://i0.hdslb.com/a.jpg", review.authorFace)
        assertEquals(3L, review.likes)
        assertTrue(review.liked)
    }

    @Test
    fun extrasParseChaptersNativeViewPointsAndAiOutline() = runTest {
        val result = repository.load(bvid = "BV1Extras", cid = 2001L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        assertEquals(listOf(5_000L, 30_000L), extras.chapters.map { it.startMs })
        assertEquals(listOf("章节二", "第一章"), extras.chapters.map { it.title })
        val point = extras.viewPoints.single()
        assertEquals(10_000L, point.fromMs)
        assertEquals(20_000L, point.toMs)
        assertEquals("高能", point.content)
        assertEquals(2, point.type)
        assertEquals("已有总结", extras.aiSummary)

        val playerRequest = recordedRequests.lastOrNull {
            it.requestUrl?.encodedPath == "/x/player/wbi/v2"
        }
        assertTrue(playerRequest != null)
        assertEquals("BV1Extras", playerRequest?.requestUrl?.queryParameter("bvid"))
        assertEquals("2001", playerRequest?.requestUrl?.queryParameter("cid"))

        val conclusion = repository.loadAiConclusion(bvid = "BV1Extras", cid = 2001L)
        assertTrue(conclusion is ApiResult.Success)
        val parsed = (conclusion as ApiResult.Success).value
        assertEquals("AI 总结", parsed.summary)
        assertEquals(listOf(12_000L, 45_000L), parsed.outline.map { it.timestampMs })
        assertEquals("要点一", parsed.outline.first().content)
    }

    @Test
    fun wrappedChapterListsAndNativePointItemsAreParsed() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"chapter":{"list":[
            {"from_ms":500000,"to_ms":510000,"name":" 显式章节 ","imgUrl":"//i0.hdslb.com/chapter.jpg"}
        ]}}}}"""
        playerBodiesByCid["2701"] = """{"code":0,"data":{"view_points":{"items":[
            {"type":2,"from":"0","to":"60","content":" 原生章节 "}
        ]}}}"""

        val result = repository.load(bvid = "BV1WrappedChapters", cid = 2701L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        val chapter = extras.chapters.single()
        assertEquals(500_000L, chapter.startMs)
        assertEquals(510_000L, chapter.endMs)
        assertEquals("显式章节", chapter.title)
        assertEquals("https://i0.hdslb.com/chapter.jpg", chapter.cover)
        val point = extras.viewPoints.single()
        assertEquals(0L, point.fromMs)
        assertEquals(60_000L, point.toMs)
        assertEquals("原生章节", point.content)
    }

    @Test
    fun nativeViewPointIntervalsUseSecondsAndTrimContent() = runTest {
        playerBodiesByCid["2101"] = """{"code":0,"data":{"view_points":[
            {"type":2,"from":0,"to":62,"content":" 引言 "},
            {"type":2,"from":100000,"to":100020,"content":" 长区间 "}
        ]}}"""

        val result = repository.load(bvid = "BV1Native", cid = 2101L)
        assertTrue(result is ApiResult.Success)
        val points = (result as ApiResult.Success).value.viewPoints
        assertEquals(listOf(0L, 100_000_000L), points.map { it.fromMs })
        assertEquals(listOf(62_000L, 100_020_000L), points.map { it.toMs })
        assertEquals(listOf("引言", "长区间"), points.map { it.content })
        assertTrue(points.all { it.type == 2 })
    }

    @Test
    fun viewPointTypeFilterUsesRawFirstTypeAndKeepsOnlyTypeTwo() = runTest {
        playerBodiesByCid["2201"] = """{"code":0,"data":{"view_points":[
            {"type":1,"from":1,"to":2,"content":""},
            {"type":2,"from":3,"to":4,"content":"后置看点"}
        ]}}"""
        playerBodiesByCid["2202"] = """{"code":0,"data":{"view_points":[
            {"type":2,"from":5,"to":6,"content":"原生看点"},
            {"type":1,"from":7,"to":8,"content":"忽略类型"}
        ]}}"""

        val rejected = repository.load(bvid = "BV1TypeFilter", cid = 2201L)
        assertTrue(rejected is ApiResult.Success)
        assertTrue((rejected as ApiResult.Success).value.viewPoints.isEmpty())

        val accepted = repository.load(bvid = "BV1TypeFilter", cid = 2202L)
        assertTrue(accepted is ApiResult.Success)
        val point = (accepted as ApiResult.Success).value.viewPoints.single()
        assertEquals(5_000L, point.fromMs)
        assertEquals(6_000L, point.toMs)
        assertEquals("原生看点", point.content)
        assertEquals(2, point.type)
    }

    @Test
    fun viewPointLegacyFieldsPreserveUnitsContentAndValidEndpoints() = runTest {
        playerBodiesByCid["2301"] = """{"code":0,"data":{"view_points":[
            {"from_ms":150000,"to_ms":250000,"content":"旧毫秒"},
            {"start":6,"end":8,"title":"旧秒"},
            {"start_ms":9000,"end_ms":10000,"content":"旧起止毫秒"},
            {"from_ms":3000,"to_ms":3000,"content":"零长"},
            {"from":-1,"to":2,"content":"负起点"},
            {"from":5,"to":4,"content":"倒置"},
            {"from":5,"to":6,"content":"   "}
        ]}}"""

        val result = repository.load(bvid = "BV1Legacy", cid = 2301L)
        assertTrue(result is ApiResult.Success)
        val points = (result as ApiResult.Success).value.viewPoints
        assertEquals(listOf(150_000L, 6_000L, 9_000L), points.map { it.fromMs })
        assertEquals(listOf(250_000L, 8_000L, 10_000L), points.map { it.toMs })
        assertEquals(listOf("旧毫秒", "旧秒", "旧起止毫秒"), points.map { it.content })
        assertTrue(points.all { it.type == 0 })
    }

    @Test
    fun viewDetailViewPointsUseSharedTypeFilterAndLegacyContent() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"view_points":[
            {"type":2,"from":5,"to":9,"title":"主接口旧标题"},
            {"type":1,"from":10,"to":11,"content":"忽略"}
        ]}}}"""

        val result = repository.load(bvid = "BV1DetailLegacy")
        assertTrue(result is ApiResult.Success)
        val point = (result as ApiResult.Success).value.viewPoints.single()
        assertEquals(5_000L, point.fromMs)
        assertEquals(9_000L, point.toMs)
        assertEquals("主接口旧标题", point.content)
        assertEquals(2, point.type)
        assertTrue(recordedRequests.none { it.requestUrl?.encodedPath == "/x/player/wbi/v2" })
    }

    @Test
    fun selectedPartPlayerViewPointsOverridePrimaryAndClearForEmptyPart() = runTest {
        viewDetailBody = """{"code":0,"data":{"View":{"view_points":[
            {"type":2,"from":1,"to":2,"content":"默认分P"}
        ]}}}"""
        playerBodiesByCid["2402"] = """{"code":0,"data":{"view_points":[
            {"type":2,"from":20,"to":30,"content":"第二P"}
        ]}}"""
        playerBodiesByCid["2403"] = """{"code":0,"data":{"view_points":[]}}"""

        val selected = repository.load(bvid = "BV1Multi", cid = 2402L)
        assertTrue(selected is ApiResult.Success)
        val selectedPoint = (selected as ApiResult.Success).value.viewPoints.single()
        assertEquals(20_000L, selectedPoint.fromMs)
        assertEquals("第二P", selectedPoint.content)

        val empty = repository.load(bvid = "BV1Multi", cid = 2403L)
        assertTrue(empty is ApiResult.Success)
        assertTrue((empty as ApiResult.Success).value.viewPoints.isEmpty())

        val playerCids = recordedRequests
            .filter { it.requestUrl?.encodedPath == "/x/player/wbi/v2" }
            .map { it.requestUrl?.queryParameter("cid") }
        assertEquals(listOf("2402", "2403"), playerCids)
    }

    @Test
    fun playerViewPointsStillLoadWhenDetailEndpointFails() = runTest {
        viewDetailHttpStatus = 404
        viewDetailBody = """{"code":-404,"message":"not found"}"""
        playerBodiesByCid["2501"] = """{"code":0,"data":{"view_points":[
            {"type":2,"from":4,"to":5,"content":"仍可加载"}
        ]}}"""

        val result = repository.load(bvid = "BV1PlayerOnly", cid = 2501L)
        assertTrue(result is ApiResult.Success)
        val extras = (result as ApiResult.Success).value
        assertEquals(4_000L, extras.viewPoints.single().fromMs)
        assertEquals("仍可加载", extras.viewPoints.single().content)
        assertTrue(extras.safeEmptyReason?.contains("播放器") == true)
        assertTrue(
            recordedRequests.any { it.requestUrl?.encodedPath == "/x/player/wbi/v2" },
        )
    }

    @Test
    fun playerRequestUsesAidWhenOnlyAidIsProvided() = runTest {
        playerBodiesByCid["2601"] = """{"code":0,"data":{"view_points":[
            {"type":2,"from":8,"to":9,"content":"AID 看点"}
        ]}}"""

        val result = repository.load(aid = 42L, cid = 2601L)
        assertTrue(result is ApiResult.Success)
        assertEquals(8_000L, (result as ApiResult.Success).value.viewPoints.single().fromMs)

        val playerRequest = recordedRequests.lastOrNull {
            it.requestUrl?.encodedPath == "/x/player/wbi/v2"
        }
        assertTrue(playerRequest != null)
        assertEquals("42", playerRequest?.requestUrl?.queryParameter("aid"))
        assertEquals("2601", playerRequest?.requestUrl?.queryParameter("cid"))
        assertNull(playerRequest?.requestUrl?.queryParameter("bvid"))
    }

    @Test
    fun pgcReviewWriteActionsGuardCsrfAndSendExpectedFormFields() = runTest {
        assertTrue(repository.likePgcReview(mediaId = 88L, reviewId = 9L) is ApiResult.Failure)
        assertTrue(repository.dislikePgcReview(mediaId = 88L, reviewId = 9L) is ApiResult.Failure)
        assertTrue(repository.postPgcShortReview(mediaId = 88L, score = 8, content = "不错") is ApiResult.Failure)
        assertTrue(repository.modifyPgcShortReview(mediaId = 88L, reviewId = 9L, score = 8, content = "不错") is ApiResult.Failure)
        assertTrue(repository.deletePgcShortReview(mediaId = 88L, reviewId = 9L) is ApiResult.Failure)

        assertTrue(authenticatedRepository.postPgcShortReview(mediaId = 88L, score = 8, content = "   ") is ApiResult.Failure)
        assertTrue(authenticatedRepository.likePgcReview(mediaId = 0L, reviewId = 9L) is ApiResult.Failure)

        assertTrue(authenticatedRepository.likePgcReview(mediaId = 88L, reviewId = 9L, longForm = false) is ApiResult.Success)
        assertTrue(authenticatedRepository.dislikePgcReview(mediaId = 88L, reviewId = 10L, longForm = true) is ApiResult.Success)
        assertTrue(
            authenticatedRepository.postPgcShortReview(
                mediaId = 88L,
                score = 12,
                content = "  制作精良  ",
                shareFeed = true,
            ) is ApiResult.Success,
        )
        assertTrue(
            authenticatedRepository.modifyPgcShortReview(
                mediaId = 88L,
                reviewId = 9L,
                score = 1,
                content = "修改后内容",
            ) is ApiResult.Success,
        )
        assertTrue(authenticatedRepository.deletePgcShortReview(mediaId = 88L, reviewId = 9L) is ApiResult.Success)

        assertEquals(5, recordedPosts.size)
        assertEquals("/pgc/review/action/like", recordedPosts[0].first)
        assertEquals("2", recordedPosts[0].second["review_type"])
        assertEquals("test-csrf", recordedPosts[0].second["csrf"])

        assertEquals("/pgc/review/action/dislike", recordedPosts[1].first)
        assertEquals("1", recordedPosts[1].second["review_type"])
        assertEquals("10", recordedPosts[1].second["review_id"])

        assertEquals("/pgc/review/short/post", recordedPosts[2].first)
        assertEquals("10", recordedPosts[2].second["score"])
        assertEquals("制作精良", recordedPosts[2].second["content"])
        assertEquals("1", recordedPosts[2].second["share_feed"])

        assertEquals("/pgc/review/short/modify", recordedPosts[3].first)
        assertEquals("2", recordedPosts[3].second["score"])
        assertEquals("修改后内容", recordedPosts[3].second["content"])

        assertEquals("/pgc/review/short/del", recordedPosts[4].first)
        assertEquals("88", recordedPosts[4].second["media_id"])
        assertEquals("9", recordedPosts[4].second["review_id"])
    }

    private fun json(body: String): MockResponse = response(200, body)

    private fun response(status: Int, body: String): MockResponse = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val DEFAULT_VIEW_DETAIL_BODY =
            """{"code":0,"data":{"View":{"chapters":[{"start":30,"end":60,"title":"第一章"}]},"ai_summary":"已有总结"}}"""
        const val DEFAULT_PLAYER_BODY =
            """{"code":0,"data":{"view_points":[{"type":2,"from":10,"to":20,"content":"高能"}],"chapters":[{"start_time":5,"end_time":15,"title":"章节二"}],"interaction":{"graph_version":7}}}"""
    }
}
