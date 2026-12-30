package dev.biliglass.data.comments

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.library.LocalReplyStore
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.ProtoReader
import dev.biliglass.data.network.ProtoWriter
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.network.RpcFraming
import dev.biliglass.data.network.RpcTransport
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.nio.file.Files

class CommentRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var repo: CommentRepository
    private lateinit var replyStore: LocalReplyStore
    private lateinit var tempDir: java.io.File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        kotlinx.coroutines.runBlocking {
            store.setRole(
                AccountRole.Main,
                AccountCredentials(
                    accountId = 42L,
                    cookies = mapOf(
                        "SESSDATA" to "sess-a",
                        "bili_jct" to "csrf-a",
                        "DedeUserID" to "42",
                    ),
                ),
            )
        }
        tempDir = Files.createTempDirectory("biliglass-comment-test").toFile()
        replyStore = LocalReplyStore(tempDir)
        val router = SessionRouter(store)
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
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        repo = CommentRepository(
            api = ApiClient(clients),
            uploadClients = clients,
            rpc = RpcTransport(clients),
            accountStore = store,
            replyStore = replyStore,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun failure(): MockResponse = MockResponse().setResponseCode(500).setBody("error")

    private fun form(request: RecordedRequest): Map<String, String> =
        request.body.readUtf8().split('&').filter { it.contains('=') }.associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }

    private fun replyJson(rpid: Long, message: String, mid: Long = 42L): String =
        """{"rpid":$rpid,"oid":500,"mid":$mid,"root":0,"parent":0,"ctime":124,"like":0,""" +
            """"member":{"mid":$mid,"uname":"用户$mid","avatar":""},"content":{"message":"$message"}}"""

    @Test
    fun mainPageMapsTopRepliesPaginationSubjectControlAndFilters() = runTest {
        val mainJson = """
            {"code":0,"message":"0","data":{"upper":{"mid":99},"top_replies":[{"rpid":2001,"oid":500,"mid":99,"root":0,"parent":0,"ctime":90,"like":10,"member":{"mid":99,"uname":"UP主","avatar":"//i0.hdslb.com/up.jpg","vip":{"vipType":2}},"content":{"message":"UP 置顶 https://b23.tv/x"}}],"replies":[{"rpid":1001,"oid":500,"mid":7,"root":0,"parent":0,"ctime":100,"like":5,"action":1,"rcount":2,"member":{"mid":7,"uname":"观众","avatar":"//i0.hdslb.com/a.jpg","level_info":{"current_level":5}},"content":{"message":"普通评论","pictures":[{"img_src":"//i0.hdslb.com/p.jpg"}]},"replies":[{"rpid":1002,"oid":500,"mid":8,"root":1001,"parent":1001,"ctime":101,"like":1,"member":{"mid":8,"uname":"回复者","avatar":""},"content":{"message":"楼中楼"}}]}],"cursor":{"is_end":false,"all_count":1360},"pagination_reply":{"next_offset":"next-1"},"subject_control":{"input_disable":false,"root_text":"友善评论","count":1360}}}
        """.trimIndent()
        server.enqueue(json(mainJson))
        val result = repo.loadMain(500L, sort = CommentSort.Hot)
        val page = (result as ApiResult.Success).value
        assertEquals(1, page.items.size)
        assertEquals(1, page.topItems.size)
        assertEquals(99L, page.upMid)
        assertEquals(1360L, page.count)
        assertEquals("next-1", page.nextOffset)
        assertTrue(page.hasMore)
        assertEquals("友善评论", page.inputHint)
        val top = page.topItems.single()
        assertEquals(2001L, top.rpid)
        assertTrue(top.isUpTop)
        assertTrue(top.isUp)
        assertTrue(top.isVip)
        assertTrue(top.hasLink)
        assertEquals("https://i0.hdslb.com/up.jpg", top.member.face)
        val normal = page.items.single()
        assertEquals(1001L, normal.rpid)
        assertTrue(normal.liked)
        assertFalse(normal.isUp)
        assertFalse(normal.hasLink)
        assertEquals(5, normal.member.level)
        assertEquals(listOf("https://i0.hdslb.com/p.jpg"), normal.pictures)
        assertEquals(1, normal.replies.size)
        assertEquals(1001L, normal.replies.single().root)
        assertEquals(1001L, normal.replies.single().parent)
        val request = server.takeRequest()
        assertEquals("/x/v2/reply/main", request.requestUrl?.encodedPath)
        assertEquals("500", request.requestUrl?.queryParameter("oid"))
        assertEquals("3", request.requestUrl?.queryParameter("mode"))
        assertEquals("{\"offset\":\"\"}", request.requestUrl?.queryParameter("pagination_str"))
        assertEquals("0", request.requestUrl?.queryParameter("seek_rpid"))

        val upOnly = CommentProjector.apply(page, CommentQueryState(500L, filter = CommentFilter.Up))
        assertEquals(1, upOnly.topItems.size)
        assertTrue(upOnly.items.isEmpty())
        val linksOnly = CommentProjector.apply(page, CommentQueryState(500L, filter = CommentFilter.Links))
        assertEquals(1, linksOnly.topItems.size)
        assertTrue(linksOnly.items.isEmpty())
        val vipOnly = CommentProjector.apply(page, CommentQueryState(500L, filter = CommentFilter.Vip))
        assertEquals(1, vipOnly.topItems.size)
        val deduped = CommentProjector.apply(
            page.copy(items = page.items + page.items),
            CommentQueryState(500L),
        )
        assertEquals(1, deduped.items.size)
        assertEquals(1, deduped.items.single().replies.size)
        val byUser = CommentProjector.filterFor(CommentQueryState(500L, targetMid = 7L), page.items)
        assertEquals(1, byUser.size)
        assertEquals(7L, byUser.single().member.mid)

        server.enqueue(json("""{"code":0,"message":"0","data":{"replies":[],"cursor":{"is_end":true,"all_count":0}}}"""))
        repo.loadMain(500L, sort = CommentSort.Time, offset = "abc", seekRpid = 777L)
        val timeRequest = server.takeRequest()
        assertEquals("2", timeRequest.requestUrl?.queryParameter("mode"))
        assertEquals("777", timeRequest.requestUrl?.queryParameter("seek_rpid"))
        assertEquals("{\"offset\":\"abc\"}", timeRequest.requestUrl?.queryParameter("pagination_str"))

        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"page":{"num":2,"size":20,"count":45},"root":""" +
                    """{"rpid":1001,"oid":500,"mid":7,"root":0,"parent":0,"ctime":100,"like":5,"member":{"mid":7,"uname":"观众"},"content":{"message":"主楼"}},""" +
                    """"replies":[{"rpid":1003,"oid":500,"mid":9,"root":1001,"parent":1001,"ctime":102,"like":0,"member":{"mid":9,"uname":"楼中楼用户"},"content":{"message":"更多"}}]}}""",
            ),
        )
        val replies = (repo.loadReplies(500L, 1001L, page = 2, dialogRpid = 1003L) as ApiResult.Success).value
        assertEquals(1001L, replies.root?.rpid)
        assertEquals(1003L, replies.items.single().rpid)
        assertEquals(2, replies.page)
        assertTrue(replies.hasMore)
        val replyRequest = server.takeRequest()
        assertEquals("/x/v2/reply/reply", replyRequest.requestUrl?.encodedPath)
        assertEquals("1001", replyRequest.requestUrl?.queryParameter("root"))
        assertEquals("2", replyRequest.requestUrl?.queryParameter("pn"))
        assertEquals("1003", replyRequest.requestUrl?.queryParameter("dialog"))
        assertEquals("csrf-a", replyRequest.requestUrl?.queryParameter("csrf"))
    }

    @Test
    fun mainPageFallsBackToLegacyReplyPaginationOnVerification() = runTest {
        server.enqueue(json("""{"code":-352,"message":"-352"}"""))
        server.enqueue(json("""{"code":0,"message":"0","data":{"page":{"num":1,"size":20,"count":45},"replies":[${replyJson(3001, "旧接口评论")}]}}"""))
        val first = repo.loadMain(500L, sort = CommentSort.Hot)
        assertTrue(first is ApiResult.Success)
        val page = (first as ApiResult.Success).value
        assertEquals(1, page.items.size)
        assertEquals("旧接口评论", page.items.single().message)
        assertTrue(page.hasMore)
        assertEquals("page:2", page.nextOffset)
        val mainRequest = server.takeRequest()
        assertEquals("/x/v2/reply/main", mainRequest.requestUrl?.encodedPath)
        val legacyRequest = server.takeRequest()
        assertEquals("/x/v2/reply", legacyRequest.requestUrl?.encodedPath)
        assertEquals("1", legacyRequest.requestUrl?.queryParameter("sort"))
        assertEquals("1", legacyRequest.requestUrl?.queryParameter("pn"))

        server.enqueue(json("""{"code":0,"message":"0","data":{"page":{"num":2,"size":20,"count":45},"replies":[${replyJson(3002, "第二页")}]}}"""))
        val second = repo.loadMain(500L, sort = CommentSort.Hot, offset = page.nextOffset)
        val secondPage = (second as ApiResult.Success).value
        assertEquals("第二页", secondPage.items.single().message)
        assertEquals("2", server.takeRequest().requestUrl?.queryParameter("pn"))
    }

    @Test
    fun addCommentBuildsPayloadRecordsSnapshotAndResolvesUncertainTimeout() = runTest {
        val empty = repo.addComment(500L, message = "   ")
        assertTrue(empty is WriteOutcome.Rejected)
        assertEquals(0, server.requestCount)

        server.enqueue(json("""{"code":0,"message":"0","data":{"reply":${replyJson(3001L, "测试评论")}}}"""))
        val posted = repo.addComment(
            oid = 500L,
            message = "测试评论",
            pictures = listOf(UploadedCommentImage("https://i0.hdslb.com/up.jpg", 10, 20, 3.5)),
            atNameToMid = mapOf("UP主" to 99L),
            syncToDynamic = true,
        )
        assertTrue(posted is WriteOutcome.Confirmed)
        assertEquals(3001L, (posted as WriteOutcome.Confirmed).value?.rpid)
        val addRequest = server.takeRequest()
        assertEquals("/x/v2/reply/add", addRequest.requestUrl?.encodedPath)
        val addForm = form(addRequest)
        assertEquals("1", addForm["type"])
        assertEquals("500", addForm["oid"])
        assertEquals("测试评论", addForm["message"])
        assertEquals("csrf-a", addForm["csrf"])
        assertEquals("1", addForm["sync_to_dynamic"])
        assertEquals("{\"UP主\":99}", addForm["at_name_to_mid"])
        assertTrue(addForm["pictures"]?.contains("\"img_src\":\"https://i0.hdslb.com/up.jpg\"") == true)
        assertTrue(replyStore.list(42L).any { it.rpid == 3001L && it.message == "测试评论" })

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"replies":[${replyJson(3002L, "超时评论")}],"cursor":{"is_end":true,"all_count":1}}}""",
            ),
        )
        val uncertain = repo.addComment(500L, message = "超时评论")
        assertTrue(uncertain is WriteOutcome.Confirmed)
        assertEquals(3002L, (uncertain as WriteOutcome.Confirmed).value?.rpid)
        server.takeRequest()
        val checkRequest = server.takeRequest()
        assertEquals("/x/v2/reply/main", checkRequest.requestUrl?.encodedPath)
        assertEquals("2", checkRequest.requestUrl?.queryParameter("mode"))
        assertTrue(replyStore.list(42L).any { it.rpid == 3002L })

        server.enqueue(json("""{"code":12061,"message":"评论过多","data":null}"""))
        val rejected = repo.addComment(500L, message = "被拒")
        assertTrue(rejected is WriteOutcome.Rejected)
        assertTrue((rejected as WriteOutcome.Rejected).error is DomainError.BusinessRejected)
        server.takeRequest()
    }

    @Test
    fun deleteLikeDislikeTopAndReportWritesUseWriteOutcome() = runTest {
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val deleted = repo.deleteComment(500L, 3001L)
        assertTrue(deleted is WriteOutcome.Confirmed)
        val deleteRequest = server.takeRequest()
        assertEquals("/x/v2/reply/del", deleteRequest.requestUrl?.encodedPath)
        val deleteForm = form(deleteRequest)
        assertEquals("500", deleteForm["oid"])
        assertEquals("3001", deleteForm["rpid"])
        assertEquals("csrf-a", deleteForm["csrf"])

        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":{"root":{},"replies":[]}}"""))
        val deletedUncertain = repo.deleteComment(500L, 3002L)
        assertTrue(deletedUncertain is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/v2/reply/reply", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val like = repo.toggleCommentLike(500L, 1001L, true)
        assertTrue(like is WriteOutcome.Confirmed)
        val likeRequest = server.takeRequest()
        assertEquals("/x/v2/reply/action", likeRequest.requestUrl?.encodedPath)
        assertEquals("1", form(likeRequest)["action"])

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val dislike = repo.toggleCommentDislike(500L, 1001L, true)
        assertTrue(dislike is WriteOutcome.Confirmed)
        val dislikeRequest = server.takeRequest()
        assertEquals("/x/v2/reply/hate", dislikeRequest.requestUrl?.encodedPath)
        assertEquals("1", form(dislikeRequest)["action"])

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val pinned = repo.setCommentPinned(500L, 1001L, true)
        assertTrue(pinned is WriteOutcome.Confirmed)
        val topRequest = server.takeRequest()
        assertEquals("/x/v2/reply/top", topRequest.requestUrl?.encodedPath)
        assertEquals("1", form(topRequest)["action"])

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val reported = repo.reportComment(500L, 1001L, reasonType = 4, reasonDesc = "广告", banUid = true)
        assertTrue(reported is WriteOutcome.Confirmed)
        val reportRequest = server.takeRequest()
        assertEquals("/x/v2/reply/report", reportRequest.requestUrl?.encodedPath)
        val reportForm = form(reportRequest)
        assertEquals("4", reportForm["reason"])
        assertEquals("广告", reportForm["content"])
        assertEquals("true", reportForm["add_blacklist"])
        assertEquals("csrf-a", reportForm["csrf"])
    }

    @Test
    fun uploadImageAndTranslateUseRealProtocols() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"image_url":"https://i0.hdslb.com/up.jpg","image_width":640,"image_height":480,"img_size":1234.5}}""",
            ),
        )
        val uploaded = repo.uploadImage(byteArrayOf(1, 2, 3), "pic.jpg", "image/jpeg")
        assertTrue(uploaded is ApiResult.Success)
        val image = (uploaded as ApiResult.Success).value
        assertEquals("https://i0.hdslb.com/up.jpg", image.url)
        assertEquals(640, image.width)
        assertEquals(480, image.height)
        assertEquals(1234.5, image.sizeBytes, 0.01)
        val uploadRequest = server.takeRequest()
        assertEquals("/x/dynamic/feed/draw/upload_bfs", uploadRequest.requestUrl?.encodedPath)
        assertTrue(uploadRequest.getHeader("Content-Type")?.startsWith("multipart/form-data") == true)
        assertTrue(uploadRequest.getHeader("Cookie")?.contains("SESSDATA=sess-a") == true)
        val rawBody = uploadRequest.body.readUtf8()
        assertTrue(rawBody.contains("name=\"file_up\""))
        assertTrue(rawBody.contains("filename=\"pic.jpg\""))
        assertTrue(rawBody.contains("csrf-a"))

        val content = ProtoWriter().apply { writeString(1, "Translated hello") }.toByteArray()
        val replyInfo = ProtoWriter().apply { writeBytes(17, content) }.toByteArray()
        val entry = ProtoWriter().apply {
            writeInt64(1, 1001L)
            writeBytes(2, replyInfo)
        }.toByteArray()
        val responsePayload = ProtoWriter().apply { writeBytes(1, entry) }.toByteArray()
        val frame = RpcFraming.encode(responsePayload)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "0")
                .setBody(Buffer().write(frame)),
        )
        val translated = repo.translateComment(500L, 1001L)
        assertTrue(translated is ApiResult.Success)
        assertEquals("Translated hello", (translated as ApiResult.Success).value)
        val rpcRequest = server.takeRequest()
        assertEquals("/bilibili.main.community.reply.v1.Reply/TranslateReply", rpcRequest.requestUrl?.encodedPath)
        val requestBytes = RpcFraming.decode(rpcRequest.body.readByteArray())
        val reader = ProtoReader(requestBytes)
        val fields = mutableMapOf<Int, Long>()
        while (reader.hasNext()) {
            val (field, wire) = reader.readTag()
            if (wire == 0) fields[field] = reader.readVarint() else reader.skip(wire)
        }
        assertEquals(1L, fields[1])
        assertEquals(500L, fields[2])
        assertEquals(1001L, fields[3])

        val noRpcRepo = CommentRepository(api = ApiClient(HttpClients(SessionRouter(store), NetworkEnvironment())))
        val noRpc = noRpcRepo.translateComment(500L, 1001L)
        assertTrue(noRpc is ApiResult.Failure)
        assertTrue((noRpc as ApiResult.Failure).error is DomainError.Unavailable)
        assertEquals("translate-no-rpc", noRpc.diagnostic)
    }

    @Test
    fun antifraudDistinguishesAnonymousVisibilityFromShadowBan() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"cursor":{"is_end":true,"all_count":0},"replies":[]}}""",
            ),
        )
        server.enqueue(json("""{"code":0,"message":"0","data":{"replies":[${replyJson(3001L, "仅自己可见")}]}}"""))
        server.enqueue(json("""{"code":12022,"message":"评论不可见","data":null}"""))
        val shadow = repo.verifyCommentStatus(oid = 500L, rpid = 3001L, message = "仅自己可见")
        assertTrue(shadow is ApiResult.Success)
        val shadowResult = (shadow as ApiResult.Success).value
        assertEquals(false, shadowResult.visibleAnonymously)
        assertEquals(true, shadowResult.visibleLoggedIn)
        assertTrue(shadowResult.shadowBanned)
        assertTrue(shadowResult.conclusion.contains("shadow ban"))
        val anonRequest = server.takeRequest()
        assertEquals("/x/v2/reply/main", anonRequest.requestUrl?.encodedPath)
        assertNull(anonRequest.getHeader("Cookie"))
        val loggedRequest = server.takeRequest()
        assertEquals("/x/v2/reply/reply", loggedRequest.requestUrl?.encodedPath)
        assertTrue(loggedRequest.getHeader("Cookie")?.contains("SESSDATA=sess-a") == true)
        val anonReplyRequest = server.takeRequest()
        assertEquals("/x/v2/reply/reply", anonReplyRequest.requestUrl?.encodedPath)
        assertNull(anonReplyRequest.getHeader("Cookie"))

        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"cursor":{"is_end":true,"all_count":1},"replies":[${replyJson(3003L, "正常评论")}]}}""",
            ),
        )
        val normal = repo.verifyCommentStatus(oid = 500L, rpid = 3003L)
        val normalResult = (normal as ApiResult.Success).value
        assertEquals(true, normalResult.visibleAnonymously)
        assertEquals(false, normalResult.shadowBanned)
        server.takeRequest()
    }

    @Test
    fun replyControlActionAndUpTopAreParsedFromProtoJsonShape() = runTest {
        val item = CommentMappers.parseItem(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"rpid":7001,"oid":500,"mid":7,"root":0,"parent":0,"ctime":100,"like":2,""" +
                    """"reply_control":{"action":1,"is_up_top":true},"member":{"mid":7,"uname":"观众"},""" +
                    """"content":{"message":"带回复控制字段"}}""",
            ) as kotlinx.serialization.json.JsonObject,
            ownerMid = 7L,
        )
        assertNotNull(item)
        assertTrue(item!!.liked)
        assertFalse(item.disliked)
        assertTrue(item.isUpTop)

        val disliked = CommentMappers.parseItem(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"rpid":7002,"oid":500,"mid":8,"root":500,"parent":500,"ctime":100,"like":0,""" +
                    """"reply_control":{"action":2},"member":{"mid":8,"uname":"观众"},"content":{"message":"踩"}}""",
            ) as kotlinx.serialization.json.JsonObject,
            ownerMid = 7L,
        )
        assertNotNull(disliked)
        assertFalse(disliked!!.liked)
        assertTrue(disliked.disliked)
    }

    @Test
    fun mainPageReadsRealControlCursorPaginationAndReplyUpperMid() = runTest {
        val mainJson = """{"code":0,"message":"0","data":{"upper":{"mid":99},"replies":[""" +
            replyJson(1001L, "真实字段评论") +
            """],"cursor":{"is_end":false,"all_count":88,"mode_text":"最热","pagination_reply":{"next_offset":"real-next"}},""" +
            """"control":{"input_disable":true,"root_input_text":"输入已关闭"}}}"""
        server.enqueue(json(mainJson))
        val page = (repo.loadMain(500L) as ApiResult.Success).value
        assertEquals("real-next", page.nextOffset)
        assertTrue(page.hasMore)
        assertEquals(88L, page.count)
        assertEquals("输入已关闭", page.inputHint)
        assertEquals("最热", page.sortTitle)
        assertTrue(page.inputDisabled)
        server.takeRequest()

        val replyRoot = """{"rpid":1001,"oid":500,"mid":7,"root":0,"parent":0,"ctime":100,"like":0,""" +
            """"member":{"mid":7,"uname":"观众"},"content":{"message":"主楼"}}"""
        val replyList = """{"code":0,"message":"0","data":{"upper":{"mid":99},"page":{"num":1,"size":20,"count":1},""" +
            """"root":$replyRoot,"replies":[${replyJson(1002L, "UP 回复", mid = 99L)}]}}"""
        server.enqueue(json(replyList))
        val replies = (repo.loadReplies(500L, 1001L) as ApiResult.Success).value
        assertFalse(replies.root?.isUp == true)
        assertTrue(replies.items.single().isUp)
        server.takeRequest()
    }

    @Test
    fun deleteStatusCheckScansReplyPagesForNestedComment() = runTest {
        server.enqueue(failure())
        val root = """{"rpid":1001,"oid":500,"mid":7,"root":0,"parent":0,"ctime":100,"like":0,""" +
            """"member":{"mid":7,"uname":"观众"},"content":{"message":"主楼"}}"""
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"page":{"num":1,"size":20,"count":45},"root":$root,""" +
                    """"replies":[${replyJson(4001L, "第一页", mid = 8L)}]}}""",
            ),
        )
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"page":{"num":2,"size":20,"count":45},"root":$root,"replies":[]}}""",
            ),
        )
        val outcome = repo.deleteComment(500L, 3002L, rootRpid = 1001L)
        assertTrue(outcome is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("1", server.takeRequest().requestUrl?.queryParameter("pn"))
        assertEquals("2", server.takeRequest().requestUrl?.queryParameter("pn"))
    }

    @Test
    fun recordSettingsDisableSkipsLocalSnapshotForDefaultRepository() = runTest {
        val settings = CommentRecordSettings(tempDir)
        settings.setEnabled(42L, false)

        server.enqueue(json("""{"code":0,"message":"0","data":{"reply":${replyJson(3100L, "关闭后不保存")}}}"""))
        val skipped = repo.addComment(500L, message = "关闭后不保存")
        assertTrue(skipped is WriteOutcome.Confirmed)
        server.takeRequest()
        assertTrue(replyStore.list(42L).none { it.rpid == 3100L })

        settings.setEnabled(42L, true)
        server.enqueue(json("""{"code":0,"message":"0","data":{"reply":${replyJson(3101L, "开启后保存")}}}"""))
        val saved = repo.addComment(500L, message = "开启后保存")
        assertTrue(saved is WriteOutcome.Confirmed)
        server.takeRequest()
        assertTrue(replyStore.list(42L).any { it.rpid == 3101L })
    }
}
