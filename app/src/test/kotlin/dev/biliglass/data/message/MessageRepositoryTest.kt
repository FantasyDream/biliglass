package dev.biliglass.data.message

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessageRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: MessageRepository

    private fun ok(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    private fun navResponse(): MockResponse = ok(
        """{"code":-101,"message":"未登录","data":{"wbi_img":{
          "img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
          "sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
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
            environment = NetworkEnvironment(
                apiBaseUrl = server.url("/"),
                appBaseUrl = server.url("/"),
                webBaseUrl = server.url("/"),
                credentialHostSuffixes = emptySet(),
                credentialHosts = setOf("localhost"),
            ),
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val endpoints = BiliEndpoints.all(server.url("/").toString().trimEnd('/'))
        repo = MessageRepository(
            httpClients = clients,
            api = ApiClient(clients),
            endpoints = endpoints,
            clock = { 1_700_000_000_000L },
            uuid = { "dev-id-test" },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun unreadSummaryCombinesFeedAndWhisperCounters() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"reply":3,"at":2,"like":5,"sys_msg":4}}"""))
        server.enqueue(ok("""{"code":0,"data":{"follow_unread":7,"unfollow_unread":1}}"""))
        val result = repo.loadUnread()
        assertTrue(result is ApiResult.Success)
        val unread = (result as ApiResult.Success).value
        assertEquals(3, unread.reply)
        assertEquals(2, unread.mention)
        assertEquals(5, unread.like)
        assertEquals(4, unread.system)
        assertEquals(8, unread.whispers)
        assertEquals(22, unread.total)
        assertEquals("/x/msgfeed/unread", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/session_svr/v1/session_svr/single_unread", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun replyNotificationParsesTargetAndUnreadState() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"last_view_at":1699999999000,"cursor":{"id":7,"time":1700000000,"is_end":false},"items":[
                  {"id":9001,"reply_time":1700000000,"user":{"mid":42,"nickname":"回复者","avatar":"//i0/a.jpg"},
                   "item":{"source_content":"回复正文","target_reply_content":"被回复内容","business":"video","business_id":12345,"subject_id":12345,"native_uri":"bilibili://video/12345"}}
                ]}}""",
            ),
        )
        val result = repo.loadNotifications(MessageNoticeKind.Reply)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals(7L, page.cursor.id)
        assertFalse(page.cursor.isEnd)
        assertTrue(page.hasMore)
        val item = page.items.single()
        assertEquals(9001L, item.id)
        assertTrue(item.title.contains("回复者"))
        assertEquals("回复正文", item.content)
        assertEquals("bilibili://video/12345", item.targetUri)
        assertEquals("video", item.targetKind)
        assertEquals("12345", item.targetId)
        assertEquals(42L, item.userMid)
        assertTrue(item.isUnread)
        assertEquals("/x/msgfeed/reply", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun sessionsLoadWithWbiAndEnrichMissingNamesFromUserCards() = runTest {
        server.enqueue(navResponse())
        server.enqueue(
            ok(
                """{"code":0,"data":{"session_list":[{"talker_id":555,"session_type":1,"unread_count":2,"is_top":1,
                  "last_msg":{"sender_uid":555,"receiver_id":1001,"msg_type":1,"content":"{\"content\":\"你好\"}",
                    "timestamp":1700000000,"msg_seqno":9,"msg_key":"m1"},"max_seqno":9}]}}""",
            ),
        )
        server.enqueue(
            ok("""{"code":0,"data":[{"mid":555,"name":"小明","face":"//i0.hdslb.com/f.jpg"}]}"""),
        )
        val result = repo.loadSessions(folded = false)
        assertTrue(result is ApiResult.Success)
        val session = (result as ApiResult.Success).value.single()
        assertEquals(555L, session.talkerId)
        assertEquals("小明", session.name)
        assertEquals("https://i0.hdslb.com/f.jpg", session.face)
        assertEquals(2, session.unreadCount)
        assertTrue(session.isPinned)
        assertEquals("你好", session.lastMessagePreview)
        assertEquals(9L, session.maxSeqno)
        val nav = server.takeRequest()
        val sessions = server.takeRequest()
        val cards = server.takeRequest()
        assertEquals("/x/web-interface/nav", nav.requestUrl?.encodedPath)
        assertEquals("/session_svr/v1/session_svr/get_sessions", sessions.requestUrl?.encodedPath)
        assertNotNull(sessions.requestUrl?.queryParameter("w_rid"))
        assertEquals("/account/v1/user/cards", cards.requestUrl?.encodedPath)
        assertEquals("555", cards.requestUrl?.queryParameter("uids"))
    }

    @Test
    fun loadMessagesParsesTextImageShareAndHistoryCursor() = runTest {
        server.enqueue(navResponse())
        server.enqueue(
            ok(
                """{"code":0,"data":{"has_more":1,"min_seqno":1,"max_seqno":3,"messages":[
                  {"msg_key":"mk1","msg_seqno":1,"sender_uid":555,"receiver_id":1001,"msg_type":1,
                   "timestamp":1700000001,"content":"{\"content\":\"文本消息\"}"},
                  {"msg_key":"mk2","msg_seqno":2,"sender_uid":1001,"receiver_id":555,"msg_type":2,
                   "timestamp":1700000002,"content":"{\"url\":\"https://i0.hdslb.com/p.jpg\",\"width\":100,\"height\":80}"},
                  {"msg_key":"mk3","msg_seqno":3,"sender_uid":1001,"receiver_id":555,"msg_type":7,
                   "timestamp":1700000003,"content":"{\"source\":5,\"id\":\"123\",\"title\":\"视频标题\",\"headline\":\"标题\",\"thumb\":\"//i0.hdslb.com/c.jpg\",\"author\":\"UP\"}"}
                ]}}""",
            ),
        )
        val result = repo.loadMessages(talkerId = 555L, size = 20)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals(3, page.messages.size)
        assertTrue(page.hasMore)
        assertEquals(1L, page.nextEndSeqno)
        val text = page.messages[0]
        assertEquals(WhisperMessageType.Text, text.type)
        assertEquals("文本消息", text.text)
        assertFalse(text.isMine)
        val image = page.messages[1]
        assertEquals(WhisperMessageType.Image, image.type)
        assertEquals("https://i0.hdslb.com/p.jpg", image.imageUrl)
        assertTrue(image.isMine)
        val share = page.messages[2]
        assertEquals(WhisperMessageType.ShareCard, share.type)
        assertEquals("视频标题", share.cardTitle)
        assertEquals("https://i0.hdslb.com/c.jpg", share.cardCover)
        assertTrue(share.cardUrl!!.contains("av123"))
        val nav = server.takeRequest()
        val fetch = server.takeRequest()
        assertEquals("/x/web-interface/nav", nav.requestUrl?.encodedPath)
        assertEquals("/svr_sync/v1/svr_sync/fetch_session_msgs", fetch.requestUrl?.encodedPath)
        assertEquals("555", fetch.requestUrl?.queryParameter("talker_id"))
        assertEquals("1", fetch.requestUrl?.queryParameter("session_type"))
    }

    @Test
    fun sendTextUsesMainCsrfWbiQueryAndFormFields() = runTest {
        server.enqueue(navResponse())
        server.enqueue(ok("""{"code":0,"data":{"msg_key":"server-key-1"}}"""))
        val outcome = repo.sendText(555L, "hello")
        assertTrue(outcome is WriteOutcome.Confirmed)
        assertEquals("server-key-1", (outcome as WriteOutcome.Confirmed).value)
        val nav = server.takeRequest()
        val send = server.takeRequest()
        assertEquals("/x/web-interface/nav", nav.requestUrl?.encodedPath)
        assertEquals("/web_im/v1/web_im/send_msg", send.requestUrl?.encodedPath)
        assertEquals("POST", send.method)
        assertEquals("1001", send.requestUrl?.queryParameter("w_sender_uid"))
        assertEquals("555", send.requestUrl?.queryParameter("w_receiver_id"))
        assertEquals("dev-id-test", send.requestUrl?.queryParameter("w_dev_id"))
        assertNotNull(send.requestUrl?.queryParameter("w_rid"))
        val form = send.body.readUtf8()
        assertTrue(form.contains("msg%5Bsender_uid%5D=1001"))
        assertTrue(form.contains("msg%5Breceiver_id%5D=555"))
        assertTrue(form.contains("msg%5Breceiver_type%5D=1"))
        assertTrue(form.contains("msg%5Bmsg_type%5D=1"))
        assertTrue(form.contains("msg%5Bdev_id%5D=dev-id-test"))
        assertTrue(form.contains("csrf=csrf-token"))
        assertTrue(form.contains("hello"))
    }

    @Test
    fun loadMessagesParsesPictureNotifyCustomAndShareV2Cards() = runTest {
        server.enqueue(navResponse())
        server.enqueue(
            ok(
                """{"code":0,"data":{"has_more":0,"min_seqno":1,"max_seqno":5,"messages":[
                  {"msg_key":"c1","msg_seqno":1,"sender_uid":555,"receiver_id":1001,"msg_type":13,
                   "timestamp":1700000010,"content":"{\"pic_url\":\"https://i0.hdslb.com/pic.jpg\",\"jump_url\":\"bilibili://video/BV1card\"}"},
                  {"msg_key":"c2","msg_seqno":2,"sender_uid":555,"receiver_id":1001,"msg_type":10,
                   "timestamp":1700000011,"content":"{\"title\":\"通知标题\",\"text\":\"通知内容\",\"jump_uri0\":\"https://www.bilibili.com/read/cv9\"}"},
                  {"msg_key":"c3","msg_seqno":3,"sender_uid":555,"receiver_id":1001,"msg_type":16,
                   "timestamp":1700000012,"content":"{\"main_title\":\"推荐\",\"sub_cards\":[{\"field1\":\"子卡标题\",\"cover_url\":\"//i0.hdslb.com/sub.jpg\",\"jump_url\":\"https://www.bilibili.com/video/BV1sub\"}]}"},
                  {"msg_key":"c4","msg_seqno":4,"sender_uid":555,"receiver_id":1001,"msg_type":7,
                   "timestamp":1700000013,"content":"{\"source\":5,\"id\":\"123\",\"bvid\":\"BV1share\",\"title\":\"分享视频\"}"},
                  {"msg_key":"c5","msg_seqno":5,"sender_uid":555,"receiver_id":1001,"msg_type":7,
                   "timestamp":1700000014,"content":"{\"source\":2,\"id\":\"88\",\"title\":\"相簿\"}"}
                ]}}""",
            ),
        )
        val page = (repo.loadMessages(talkerId = 555L, size = 20) as ApiResult.Success).value
        val picture = page.messages.first { it.msgKey == "c1" }
        assertEquals(WhisperMessageType.Image, picture.type)
        assertEquals("https://i0.hdslb.com/pic.jpg", picture.imageUrl)
        assertEquals("bilibili://video/BV1card", picture.cardUrl)
        val notify = page.messages.first { it.msgKey == "c2" }
        assertEquals(WhisperMessageType.ShareCard, notify.type)
        assertEquals("通知标题", notify.cardTitle)
        assertEquals("https://www.bilibili.com/read/cv9", notify.cardUrl)
        val custom = page.messages.first { it.msgKey == "c3" }
        assertEquals(WhisperMessageType.ShareCard, custom.type)
        assertEquals("推荐", custom.cardTitle)
        assertEquals("https://www.bilibili.com/video/BV1sub", custom.cardUrl)
        assertEquals("https://i0.hdslb.com/sub.jpg", custom.cardCover)
        val shareVideo = page.messages.first { it.msgKey == "c4" }
        assertEquals("https://www.bilibili.com/video/BV1share", shareVideo.cardUrl)
        val album = page.messages.first { it.msgKey == "c5" }
        assertEquals("https://www.bilibili.com/album/88", album.cardUrl)
    }

    @Test
    fun uncertainSendIsNotRetriedAutomatically() = runTest {
        server.enqueue(navResponse())
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        val outcome = repo.sendText(555L, "hello")
        assertTrue(outcome is WriteOutcome.Uncertain)
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val send = server.takeRequest()
        assertEquals("POST", send.method)
    }

    @Test
    fun systemMarkAllReadUsesCursorAndCsrf() = runTest {
        server.enqueue(ok("""{"code":0,"data":null}"""))
        val notification = MessageNotification(
            id = 1L,
            kind = MessageNoticeKind.System,
            title = "系统",
            content = "内容",
            serverCursor = 987654321L,
        )
        val outcome = repo.markAllRead(MessageNoticeKind.System, listOf(notification))
        assertTrue(outcome is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/x/sys-msg/update_cursor", request.requestUrl?.encodedPath)
        assertEquals("csrf-token", request.requestUrl?.queryParameter("csrf"))
        assertEquals("987654321", request.requestUrl?.queryParameter("cursor"))
    }

    @Test
    fun systemNotificationPaginationUsesOldestCursor() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":[
                  {"id":1,"cursor":200,"title":"较新","content":"c1","time_at":"2026-01-01"},
                  {"id":2,"cursor":100,"title":"较旧","content":"c2","time_at":"2025-12-31"}]}""",
            ),
        )
        val page = (repo.loadNotifications(MessageNoticeKind.System, null, pageSize = 2) as ApiResult.Success).value
        assertEquals(100L, page.cursor.id)
        assertTrue(page.hasMore)
    }

    @Test
    fun unreadStateAcceptsSecondAndMillisecondLastViewAt() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"last_view_at":1700000100,"cursor":{"id":7,"time":1700000100,"is_end":true},"items":[
                  {"id":1,"reply_time":1700000000,"user":{"mid":42,"nickname":"旧消息"},"item":{"source_content":"旧","business":"video","business_id":1}},
                  {"id":2,"reply_time":1700000200,"user":{"mid":42,"nickname":"新消息"},"item":{"source_content":"新","business":"video","business_id":1}}
                ]}}""",
            ),
        )
        val page = (repo.loadNotifications(MessageNoticeKind.Reply) as ApiResult.Success).value
        assertFalse(page.items.first { it.id == 1L }.isUnread)
        assertTrue(page.items.first { it.id == 2L }.isUnread)
    }

    @Test
    fun likeDetailParsesUsersAndLastMidCursor() = runTest {
        server.enqueue(
            ok(
                """{"code":0,"data":{"card":{"business":"视频","title":"被赞视频"},"page":{"is_end":false},
                  "items":[{"user":{"mid":42,"nickname":"点赞者","avatar":"//i0.hdslb.com/a.jpg"},"like_time":1700000000}]}}""",
            ),
        )
        val result = repo.loadLikeDetail(9001L, page = 1, lastMid = 0L)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertEquals("被赞视频", page.title)
        assertEquals(42L, page.items.single().user.mid)
        assertEquals(42L, page.lastMid)
        assertTrue(page.hasMore)
        val request = server.takeRequest()
        assertEquals("/x/msgfeed/like_detail", request.requestUrl?.encodedPath)
        assertEquals("9001", request.requestUrl?.queryParameter("card_id"))
        assertEquals("0", request.requestUrl?.queryParameter("last_mid"))
    }

    @Test
    fun sessionSettingsReadBlockedAndDndFromServer() = runTest {
        server.enqueue(ok("""{"code":0,"data":{"follow_status":128,"push_setting":0}}"""))
        server.enqueue(ok("""{"code":0,"data":{"uid_settings":[{"setting":0}]}}"""))
        val result = repo.loadSessionSettings(555L)
        assertTrue(result is ApiResult.Success)
        val settings = (result as ApiResult.Success).value
        assertTrue(settings.isBlocked)
        assertFalse(settings.pushEnabled)
        assertTrue(settings.isMuted)
        assertEquals("/link_setting/v1/link_setting/get_session_ss", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/link_setting/v1/link_setting/get_msg_dnd", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun shareCardSerializesAuthorIdUsingPiliPlusFieldName() {
        val encoded = kotlinx.serialization.json.Json.encodeToString(
            dev.biliglass.data.message.ShareCardContent.serializer(),
            dev.biliglass.data.message.ShareCardContent.video(123L, "标题", "//i0/c.jpg", "UP", 42L),
        )
        assertTrue(encoded.contains("\"author_id\":\"42\""))
        assertFalse(encoded.contains("authorId"))
    }

    @Test
    fun loadSessionsResolvesAccountInfoAndSystemTalkerNames() = runTest {
        server.enqueue(navResponse())
        server.enqueue(
            ok(
                """{"code":0,"data":{"session_list":[
                    {"talker_id":844424930131964,"session_type":1,"unread_count":1,
                     "account_info":{"name":"哔哩哔哩安全中心","pic_url":"http://i0.hdslb.com/sec.png"},
                     "last_msg":{"msg_type":1,"content":"{\"content\":\"登录操作通知\"}","timestamp":1766000000}},
                    {"talker_id":844424930131965,"session_type":1,"unread_count":0,
                     "last_msg":{"msg_type":1,"content":"{\"content\":\"大会员服务开通成功通知\"}","timestamp":1765000000}}
                ]}}""",
            ),
        )
        val sessions = (repo.loadSessions(folded = false) as ApiResult.Success).value
        val sec = sessions.first { it.talkerId == 844424930131964L }
        assertEquals("哔哩哔哩安全中心", sec.name)
        assertEquals("https://i0.hdslb.com/sec.png", sec.face)
        val vip = sessions.first { it.talkerId == 844424930131965L }
        assertEquals("大会员通知", vip.name)
    }
}
