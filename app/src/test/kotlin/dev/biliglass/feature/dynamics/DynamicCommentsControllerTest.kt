package dev.biliglass.feature.dynamics

import dev.biliglass.data.comments.CommentFilter
import dev.biliglass.data.comments.CommentRepository
import dev.biliglass.data.library.LocalReplyStore
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.network.RpcTransport
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.nio.file.Files

class DynamicCommentsControllerTest {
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
        runBlocking {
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
        tempDir = Files.createTempDirectory("biliglass-dynamic-comment-test").toFile()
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

    private fun form(request: RecordedRequest): Map<String, String> =
        request.body.readUtf8().split('&').filter { it.contains('=') }.associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }

    private fun commentJson(
        rpid: Long,
        message: String,
        mid: Long = 7L,
        like: Long = 0L,
        action: Int = 0,
        rcount: Int = 0,
        root: Long = 0L,
        parent: Long = 0L,
        replies: List<String> = emptyList(),
    ): String {
        val nested = if (replies.isEmpty()) "" else ""","replies":[${replies.joinToString(",")}]"""
        return """{"rpid":$rpid,"oid":500,"mid":$mid,"root":$root,"parent":$parent,"ctime":100,""" +
            """"like":$like,"action":$action,"rcount":$rcount,""" +
            """"member":{"mid":$mid,"uname":"用户$mid","avatar":""},"content":{"message":"$message"}$nested}"""
    }

    private fun mainResponse(
        replies: List<String>,
        count: Long = replies.size.toLong(),
        isEnd: Boolean = true,
        nextOffset: String? = null,
        upperMid: Long? = null,
    ): String {
        val upper = if (upperMid != null) ""","upper":{"mid":$upperMid}""" else ""
        val pagination = if (nextOffset != null) {
            ""","pagination_reply":{"next_offset":"$nextOffset"}"""
        } else {
            ""
        }
        return """{"code":0,"message":"0","data":{"replies":[${replies.joinToString(",")}]$upper,""" +
            """"cursor":{"is_end":$isEnd,"all_count":$count}$pagination}}"""
    }

    private suspend fun awaitState(
        controller: DynamicCommentsController,
        predicate: (DynamicCommentsUiState) -> Boolean,
    ): DynamicCommentsUiState = withTimeout(5_000) { controller.state.first(predicate) }

    @Test
    fun bindTargetLoadsMainCommentsForDynamic() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        server.enqueue(
            json(
                mainResponse(
                    replies = listOf(commentJson(1001L, "动态评论")),
                    count = 1360L,
                    isEnd = false,
                    nextOffset = "next-1",
                ),
            ),
        )

        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 3L)
        val state = awaitState(controller) { !it.loading && it.items.isNotEmpty() }

        assertEquals(500L, state.oid)
        assertEquals(17, state.type)
        assertEquals(99L, state.ownerMid)
        assertEquals(1, state.items.size)
        assertEquals(1001L, state.items.single().rpid)
        assertEquals("动态评论", state.items.single().message)
        assertEquals(1360L, state.totalCount)
        assertEquals("next-1", state.nextOffset)
        assertTrue(state.hasMore)
        assertFalse(state.inputDisabled)
        assertNull(state.initialError)

        val request = server.takeRequest()
        assertEquals("/x/v2/reply/main", request.requestUrl?.encodedPath)
        assertEquals("500", request.requestUrl?.queryParameter("oid"))
        assertEquals("17", request.requestUrl?.queryParameter("type"))
        assertEquals("3", request.requestUrl?.queryParameter("mode"))
        assertEquals("{\"offset\":\"\"}", request.requestUrl?.queryParameter("pagination_str"))
    }

    @Test
    fun bindTargetWithInvalidIdentityDisablesInput() = runBlocking {
        val controller = DynamicCommentsController(repo, this)

        controller.bindTarget(oid = 0L, type = 17, ownerMid = 99L, initialCount = 5L)
        val invalidOid = controller.state.value
        assertTrue(invalidOid.inputDisabled)
        assertEquals("暂不支持评论", invalidOid.inputHint)
        assertEquals(5L, invalidOid.totalCount)
        assertTrue(invalidOid.items.isEmpty())

        controller.bindTarget(oid = 500L, type = 0, ownerMid = 99L, initialCount = 2L)
        val invalidType = controller.state.value
        assertTrue(invalidType.inputDisabled)
        assertEquals("暂不支持评论", invalidType.inputHint)
        assertEquals(2L, invalidType.totalCount)
        assertTrue(invalidType.items.isEmpty())

        assertEquals(0, server.requestCount)
    }

    @Test
    fun setSortReloadsFromFirstPageWithUpdatedQuery() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        server.enqueue(json(mainResponse(listOf(commentJson(1001L, "热评")), count = 20L)))
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 20L)
        awaitState(controller) { !it.loading && it.items.isNotEmpty() }
        server.takeRequest()

        server.enqueue(json(mainResponse(listOf(commentJson(2001L, "最新评论")), count = 20L)))
        controller.setSort(2)
        val state = awaitState(controller) {
            it.sort == 2 && !it.loading && it.items.singleOrNull()?.rpid == 2001L
        }

        assertEquals("最新评论", state.items.single().message)
        val request = server.takeRequest()
        assertEquals("/x/v2/reply/main", request.requestUrl?.encodedPath)
        assertEquals("500", request.requestUrl?.queryParameter("oid"))
        assertEquals("17", request.requestUrl?.queryParameter("type"))
        assertEquals("2", request.requestUrl?.queryParameter("mode"))
        assertEquals("{\"offset\":\"\"}", request.requestUrl?.queryParameter("pagination_str"))
    }

    @Test
    fun setFilterReloadsFromFirstPageAndProjectsUpComments() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        val page = mainResponse(
            replies = listOf(
                commentJson(1001L, "普通评论", mid = 7L),
                commentJson(1002L, "UP评论", mid = 99L),
            ),
            count = 30L,
            upperMid = 99L,
        )
        server.enqueue(json(page))
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 30L)
        val initial = awaitState(controller) { !it.loading && it.items.size == 2 }
        assertEquals(CommentFilter.All, initial.filter)
        server.takeRequest()

        server.enqueue(json(page))
        controller.setFilter(CommentFilter.Up)
        val state = awaitState(controller) {
            it.filter == CommentFilter.Up && !it.loading && it.items.size == 1
        }

        assertEquals(1002L, state.items.single().rpid)
        assertTrue(state.items.single().isUp)
        assertNull(state.targetMid)
        assertEquals(30L, state.totalCount)
        val request = server.takeRequest()
        assertEquals("/x/v2/reply/main", request.requestUrl?.encodedPath)
        assertEquals("500", request.requestUrl?.queryParameter("oid"))
        assertEquals("17", request.requestUrl?.queryParameter("type"))
        assertEquals("{\"offset\":\"\"}", request.requestUrl?.queryParameter("pagination_str"))
    }

    @Test
    fun toggleLikeOptimisticallyUpdatesAndRollsBackOnRejection() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        server.enqueue(
            json(
                mainResponse(
                    replies = listOf(commentJson(1001L, "点赞测试", like = 5L, action = 0)),
                    count = 20L,
                ),
            ),
        )
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 20L)
        awaitState(controller) { !it.loading && it.items.isNotEmpty() }
        server.takeRequest()

        server.enqueue(json("""{"code":12061,"message":"点赞失败","data":null}"""))
        controller.toggleLike(1001L)

        val optimistic = controller.state.value
        assertTrue(optimistic.actionInFlight)
        assertEquals(6L, optimistic.items.single().like)
        assertEquals(true, optimistic.reactions[1001L]?.liked)

        val settled = awaitState(controller) { !it.actionInFlight && it.actionMessage != null }
        assertEquals(5L, settled.items.single().like)
        assertEquals(false, settled.reactions[1001L]?.liked)
        assertEquals("点赞失败", settled.actionMessage)

        val request = server.takeRequest()
        assertEquals("/x/v2/reply/action", request.requestUrl?.encodedPath)
        assertEquals("POST", request.method)
        val form = form(request)
        assertEquals("17", form["type"])
        assertEquals("500", form["oid"])
        assertEquals("1001", form["rpid"])
        assertEquals("1", form["action"])
        assertEquals("csrf-a", form["csrf"])
    }

    @Test
    fun loadRepliesPopulatesReplyThread() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        val rootWithPreview = commentJson(
            rpid = 1001L,
            message = "主楼",
            rcount = 2,
            replies = listOf(
                commentJson(1002L, "预置回复", mid = 8L, root = 1001L, parent = 1001L),
            ),
        )
        server.enqueue(json(mainResponse(listOf(rootWithPreview), count = 20L)))
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 20L)
        awaitState(controller) { !it.loading && it.items.isNotEmpty() }
        server.takeRequest()

        val root = commentJson(1001L, "主楼")
        val repliesBody = """{"code":0,"message":"0","data":{"page":{"num":1,"size":20,"count":2},""" +
            """"root":$root,"replies":[""" +
            commentJson(1002L, "子回复一", mid = 8L, root = 1001L, parent = 1001L) + "," +
            commentJson(1003L, "子回复二", mid = 9L, root = 1001L, parent = 1001L) +
            "]}}"
        server.enqueue(json(repliesBody))

        controller.loadReplies(rootRpid = 1001L)
        val state = awaitState(controller) {
            it.replyThreads[1001L]?.let { thread -> !thread.loading && thread.items.isNotEmpty() } == true
        }

        val thread = state.replyThreads.getValue(1001L)
        assertEquals(listOf(1002L, 1003L), thread.items.map { it.rpid })
        assertEquals(2, thread.items.size)
        assertEquals(1, thread.page)
        assertEquals(2L, thread.count)
        assertFalse(thread.hasMore)
        assertNull(thread.error)

        val request = server.takeRequest()
        assertEquals("/x/v2/reply/reply", request.requestUrl?.encodedPath)
        assertEquals("500", request.requestUrl?.queryParameter("oid"))
        assertEquals("17", request.requestUrl?.queryParameter("type"))
        assertEquals("1001", request.requestUrl?.queryParameter("root"))
        assertEquals("1", request.requestUrl?.queryParameter("pn"))
        assertEquals("20", request.requestUrl?.queryParameter("ps"))
        assertEquals("1", request.requestUrl?.queryParameter("sort"))
        assertEquals("csrf-a", request.requestUrl?.queryParameter("csrf"))
    }

    @Test
    fun deleteRootCommentRemovesItAndDecrementsTotal() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        server.enqueue(
            json(
                mainResponse(
                    replies = listOf(
                        commentJson(1001L, "待删主楼", rcount = 1),
                        commentJson(2001L, "保留评论", mid = 8L),
                    ),
                    count = 40L,
                ),
            ),
        )
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 40L)
        awaitState(controller) { !it.loading && it.items.size == 2 }
        server.takeRequest()

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        controller.deleteComment(rpid = 1001L)
        val state = awaitState(controller) { !it.actionInFlight && it.actionMessage != null }

        assertEquals("评论已删除", state.actionMessage)
        assertEquals(listOf(2001L), state.items.map { it.rpid })
        assertEquals(39L, state.totalCount)

        val request = server.takeRequest()
        assertEquals("/x/v2/reply/del", request.requestUrl?.encodedPath)
        val form = form(request)
        assertEquals("17", form["type"])
        assertEquals("500", form["oid"])
        assertEquals("1001", form["rpid"])
        assertEquals("csrf-a", form["csrf"])
    }

    @Test
    fun deleteChildCommentRemovesReplyAndDecrementsTotal() = runBlocking {
        val controller = DynamicCommentsController(repo, this)
        val rootWithChild = commentJson(
            rpid = 1001L,
            message = "主楼",
            rcount = 1,
            replies = listOf(
                commentJson(1002L, "待删子回复", mid = 8L, root = 1001L, parent = 1001L),
            ),
        )
        server.enqueue(
            json(
                mainResponse(
                    replies = listOf(rootWithChild, commentJson(2001L, "保留评论", mid = 9L)),
                    count = 40L,
                ),
            ),
        )
        controller.bindTarget(oid = 500L, type = 17, ownerMid = 99L, initialCount = 40L)
        val initial = awaitState(controller) { !it.loading && it.items.size == 2 }
        assertEquals(1, initial.items.first { it.rpid == 1001L }.replyCount)
        server.takeRequest()

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        controller.deleteComment(rpid = 1002L, rootRpid = 1001L)
        val state = awaitState(controller) { !it.actionInFlight && it.actionMessage != null }

        assertEquals("评论已删除", state.actionMessage)
        assertEquals(listOf(1001L, 2001L), state.items.map { it.rpid })
        val root = state.items.first { it.rpid == 1001L }
        assertTrue(root.replies.isEmpty())
        assertEquals(0, root.replyCount)
        assertEquals(39L, state.totalCount)

        val request = server.takeRequest()
        assertEquals("/x/v2/reply/del", request.requestUrl?.encodedPath)
        val form = form(request)
        assertEquals("17", form["type"])
        assertEquals("500", form["oid"])
        assertEquals("1002", form["rpid"])
        assertEquals("csrf-a", form["csrf"])
    }
}
