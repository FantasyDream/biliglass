package dev.biliglass.data.library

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
import dev.biliglass.data.watch.WatchContentKind
import dev.biliglass.data.watch.WatchProgress
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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

class LibraryRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var repo: LibraryRepository
    private lateinit var tempDir: java.io.File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        kotlinx.coroutines.runBlocking {
            store.setRole(AccountRole.Main, credentials(42L, "a"))
        }
        tempDir = Files.createTempDirectory("biliglass-library-test").toFile()
        repo = createRepo()
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    private fun credentials(id: Long, tag: String): AccountCredentials = AccountCredentials(
        accountId = id,
        cookies = mapOf(
            "SESSDATA" to "sess-$tag",
            "bili_jct" to "csrf-$tag",
            "DedeUserID" to id.toString(),
        ),
    )

    private fun createRepo(): LibraryRepository {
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
        return LibraryRepository(
            api = ApiClient(clients),
            accountStore = store,
            cacheDir = tempDir,
            clock = { 1_700_000_000_000L },
        )
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun failure(): MockResponse = MockResponse().setResponseCode(500).setBody("server error")

    private fun form(request: RecordedRequest): Map<String, String> =
        request.body.readUtf8().split('&').filter { it.contains('=') }.associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                URLDecoder.decode(part.substringAfter('='), "UTF-8")
        }

    private fun historyJson(kid: String = "555", progress: Int = 120): String =
        """{"code":0,"message":"0","data":{"cursor":{"max":9007199254740995,"min":1,"view_at":1720000000},"list":[{""" +
            """"title":"历史视频","cover":"//i0.hdslb.com/a.jpg","kid":"$kid","progress":$progress,"duration":300,""" +
            """"author_mid":7,"author_name":"UP","view_at":1720000000,""" +
            """"history":{"oid":9007199254740995,"bvid":"BVhist","page":2,"cid":99,"business":"archive"}}]}}"""

    @Test
    fun historyMappingReusesCursorKidAndFallsBackToAccountPartitionedCache() = runTest {
        server.enqueue(json(historyJson()))
        val first = repo.loadHistory(null, AccountRole.History)
        assertTrue(first is ApiResult.Success)
        val page = (first as ApiResult.Success).value
        val item = page.items.single()
        assertEquals(9007199254740995L, item.oid)
        assertEquals("BVhist", item.bvid)
        assertEquals("历史视频", item.title)
        assertEquals("https://i0.hdslb.com/a.jpg", item.cover)
        assertEquals("555", item.kid)
        assertEquals("archive_555", item.deleteKey)
        assertEquals(120L, item.progressSeconds)
        assertEquals(2, item.page)
        assertEquals(99L, item.cid)
        assertEquals(1720000000L, page.cursor.viewAt)
        assertEquals(9007199254740995L, page.cursor.max)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/history/cursor", request.requestUrl?.encodedPath)
        assertEquals("all", request.requestUrl?.queryParameter("type"))
        assertEquals("0", request.requestUrl?.queryParameter("max"))
        assertEquals("0", request.requestUrl?.queryParameter("view_at"))
        assertEquals("DedeUserID=42; SESSDATA=sess-a; bili_jct=csrf-a", request.getHeader("Cookie"))

        server.enqueue(failure())
        val cached = repo.loadHistory(null, AccountRole.History)
        assertTrue(cached is ApiResult.Success)
        assertEquals("历史视频", (cached as ApiResult.Success).value.items.single().title)

        store.setRole(AccountRole.Main, credentials(77L, "b"))
        server.enqueue(failure())
        val otherAccount = repo.loadHistory(null, AccountRole.History)
        assertTrue(otherAccount is ApiResult.Failure)
    }

    @Test
    fun historyPauseAndDeleteUseWriteOutcomeAndStatusChecks() = runTest {
        server.enqueue(json("""{"code":0,"message":"0","data":true}"""))
        val status = repo.loadHistoryPauseStatus(AccountRole.History)
        assertEquals(true, (status as ApiResult.Success).value)
        server.takeRequest()

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val set = repo.setHistoryPause(true, AccountRole.History)
        assertTrue(set is WriteOutcome.Confirmed)
        val setRequest = server.takeRequest()
        assertEquals("/x/v2/history/shadow/set", setRequest.requestUrl?.encodedPath)
        val setForm = form(setRequest)
        assertEquals("true", setForm["switch"])
        assertEquals("csrf-a", setForm["csrf"])

        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":false}"""))
        val uncertainSet = repo.setHistoryPause(false, AccountRole.History)
        assertTrue(uncertainSet is WriteOutcome.Confirmed)
        assertEquals(false, (uncertainSet as WriteOutcome.Confirmed).value)
        server.takeRequest()
        val checkRequest = server.takeRequest()
        assertEquals("/x/v2/history/shadow", checkRequest.requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val deleted = repo.deleteHistory(listOf("archive_555"), AccountRole.History)
        assertTrue(deleted is WriteOutcome.Confirmed)
        val deleteRequest = server.takeRequest()
        assertEquals("/x/v2/history/delete", deleteRequest.requestUrl?.encodedPath)
        assertEquals("archive_555", form(deleteRequest)["kid"])

        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":{"cursor":{"max":0,"min":0,"view_at":0},"list":[]}}"""))
        val uncertainDelete = repo.deleteHistory(listOf("archive_555"), AccountRole.History)
        assertTrue(uncertainDelete is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/web-interface/history/cursor", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun laterListAddRemoveAndCopyFavorites() = runTest {
        val laterBody = """{"code":0,"message":"0","data":{"count":1,"list":[{""" +
            """"aid":100,"bvid":"BV1later","cid":5,"pic":"//i0.hdslb.com/l.jpg","title":"稍后视频","duration":100,""" +
            """"progress":10,"owner":{"mid":7,"name":"UP","face":"//i1.hdslb.com/f.jpg"},"stat":{"view":88}}]}}"""
        server.enqueue(json(laterBody))
        val pageResult = repo.loadLater(1, keyword = "", ascending = false, role = AccountRole.Main)
        val page = (pageResult as ApiResult.Success).value
        val item = page.items.single()
        assertEquals(100L, item.aid)
        assertEquals("BV1later", item.bvid)
        assertEquals(10L, item.progressSeconds)
        assertEquals(88L, item.viewCount)
        assertEquals("UP", item.authorName)
        assertEquals("https://i0.hdslb.com/l.jpg", item.cover)
        val listRequest = server.takeRequest()
        assertEquals("/x/v2/history/toview/web", listRequest.requestUrl?.encodedPath)
        assertEquals("0", listRequest.requestUrl?.queryParameter("viewed"))
        assertEquals("false", listRequest.requestUrl?.queryParameter("asc"))

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val add = repo.addToLater(aid = 100L, role = AccountRole.Main)
        assertTrue(add is WriteOutcome.Confirmed)
        val addRequest = server.takeRequest()
        assertEquals("/x/v2/history/toview/add", addRequest.requestUrl?.encodedPath)
        assertEquals("100", form(addRequest)["aid"])

        server.enqueue(failure())
        server.enqueue(json(laterBody))
        val addUncertain = repo.addToLater(aid = 100L, role = AccountRole.Main)
        assertTrue(addUncertain is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/v2/history/toview/web", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val remove = repo.removeFromLater(listOf(100L), AccountRole.Main)
        assertTrue(remove is WriteOutcome.Confirmed)
        val removeRequest = server.takeRequest()
        assertEquals("/x/v2/history/toview/v2/dels", removeRequest.requestUrl?.encodedPath)
        assertEquals("100", form(removeRequest)["resources"])

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val copy = repo.copyLaterToFavorites("100,101", 88L, AccountRole.Main)
        assertTrue(copy is WriteOutcome.Confirmed)
        val copyRequest = server.takeRequest()
        assertEquals("/x/v2/history/toview/copy", copyRequest.requestUrl?.encodedPath)
        val copyForm = form(copyRequest)
        assertEquals("88", copyForm["tar_media_id"])
        assertEquals("100,101", copyForm["resources"])
    }

    @Test
    fun favoritesFoldersContentAndMutationsMapRealShapes() = runTest {
        val foldersJson = """{"code":0,"message":"0","data":{"count":2,"list":[{""" +
            """"id":1,"fid":1,"mid":42,"attr":0,"title":"默认收藏夹","media_count":2,"fav_state":1},""" +
            """{"id":2,"fid":2,"mid":42,"attr":3,"title":"私密夹","intro":"简介","media_count":10}]}}"""
        server.enqueue(json(foldersJson))
        val foldersResult = repo.loadFavFolders(rid = 100L)
        val folders = (foldersResult as ApiResult.Success).value
        assertEquals(2, folders.size)
        val defaultFolder = folders[0]
        assertTrue(defaultFolder.isDefault)
        assertTrue(defaultFolder.isPublic)
        assertEquals(1, defaultFolder.favState)
        val privateFolder = folders[1]
        assertFalse(privateFolder.isDefault)
        assertFalse(privateFolder.isPublic)
        val folderRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list-all", folderRequest.requestUrl?.encodedPath)
        assertEquals("42", folderRequest.requestUrl?.queryParameter("up_mid"))
        assertEquals("100", folderRequest.requestUrl?.queryParameter("rid"))

        val contentJson = """{"code":0,"message":"0","data":{"info":{"id":1,"mid":42,"attr":0,"title":"默认收藏夹","media_count":2},"has_more":true,"medias":[{""" +
            """"id":1001,"type":2,"title":"收藏视频","cover":"//i0.hdslb.com/c.jpg","duration":180,"attr":0,"fav_time":1700,""" +
            """"bvid":"BV1fav","upper":{"mid":7,"name":"UP"},"cnt_info":{"play":123},"ugc":{"first_cid":55}},""" +
            """{"id":1002,"type":2,"title":"","attr":9}]}}"""
        server.enqueue(json(contentJson))
        val content = (repo.loadFavContent(1L, page = 1, role = AccountRole.Main) as ApiResult.Success).value
        assertTrue(content.hasMore)
        assertEquals("默认收藏夹", content.folder?.title)
        val media = content.items[0]
        assertEquals("1001:2", media.resourceKey)
        assertEquals("BV1fav", media.bvid)
        assertEquals(55L, media.firstCid)
        assertEquals(123L, media.playCount)
        assertFalse(media.invalid)
        assertTrue(content.items[1].invalid)
        assertEquals("已失效内容", content.items[1].title)
        val contentRequest = server.takeRequest()
        assertEquals("/x/v3/fav/resource/list", contentRequest.requestUrl?.encodedPath)
        assertEquals("mtime", contentRequest.requestUrl?.queryParameter("order"))

        val emptyTitle = repo.createFavFolder("  ")
        assertTrue(emptyTitle is WriteOutcome.Rejected)
        server.enqueue(json("""{"code":0,"message":"0","data":{"id":33}}"""))
        val created = repo.createFavFolder("新夹", "简介", isPublic = false)
        assertTrue(created is WriteOutcome.Confirmed)
        assertEquals(33L, (created as WriteOutcome.Confirmed).value)
        val createRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/add", createRequest.requestUrl?.encodedPath)
        val createForm = form(createRequest)
        assertEquals("新夹", createForm["title"])
        assertEquals("1", createForm["privacy"])
        assertEquals("csrf-a", createForm["csrf"])

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"list":[{"id":44,"mid":42,"attr":0,"title":"新夹","media_count":0}]}}""",
            ),
        )
        val createdUncertain = repo.createFavFolder("新夹")
        assertTrue(createdUncertain is WriteOutcome.Confirmed)
        assertEquals(44L, (createdUncertain as WriteOutcome.Confirmed).value)
        server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list-all", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val edited = repo.editFavFolder(44L, "改名", "简介", isPublic = true)
        assertTrue(edited is WriteOutcome.Confirmed)
        val editRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/edit", editRequest.requestUrl?.encodedPath)
        val editForm = form(editRequest)
        assertEquals("44", editForm["media_id"])
        assertEquals("改名", editForm["title"])

        val defaultDelete = repo.deleteFavFolder(listOf(1L), folders)
        assertTrue(defaultDelete is WriteOutcome.Rejected)
        assertTrue((defaultDelete as WriteOutcome.Rejected).error is DomainError.BusinessRejected)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val deleted = repo.deleteFavFolder(listOf(44L), emptyList())
        assertTrue(deleted is WriteOutcome.Confirmed)
        assertEquals("/x/v3/fav/folder/del", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val batch = repo.removeFavResources(1L, listOf("1001:2", "1002:2"))
        assertTrue(batch is WriteOutcome.Confirmed)
        val batchRequest = server.takeRequest()
        assertEquals("/x/v3/fav/resource/batch-deal", batchRequest.requestUrl?.encodedPath)
        val batchForm = form(batchRequest)
        assertEquals("1001:2,1002:2", batchForm["resources"])
        assertEquals("1", batchForm["del_media_ids"])

        val sameMove = repo.moveFavResources(1L, 1L, listOf("1001:2"))
        assertTrue(sameMove is WriteOutcome.Rejected)
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val moved = repo.moveFavResources(1L, 2L, listOf("1001:2"))
        assertTrue(moved is WriteOutcome.Confirmed)
        val moveRequest = server.takeRequest()
        assertEquals("/x/v3/fav/resource/move", moveRequest.requestUrl?.encodedPath)
        val moveForm = form(moveRequest)
        assertEquals("1", moveForm["src_media_id"])
        assertEquals("2", moveForm["tar_media_id"])
    }

    @Test
    fun subscriptionsActivityLogsAndCollectionVideosParse() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"has_more":false,"list":[{"id":501,"type":21,"title":"合集一","cover":"//i0.hdslb.com/s.jpg","upper":{"mid":7,"name":"UP"},"intro":"简介","media_count":5,"view_count":100,"mtime":1700}]}}""",
            ),
        )
        val collection = (repo.loadSubscriptions(SubscriptionKind.Collection, 1) as ApiResult.Success).value
        val entry = collection.items.single()
        assertEquals(501L, entry.id)
        assertEquals("collection", entry.kind)
        assertEquals(5, entry.mediaCount)
        assertEquals("https://i0.hdslb.com/s.jpg", entry.cover)
        val collectionRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/collected/list", collectionRequest.requestUrl?.encodedPath)
        assertEquals("42", collectionRequest.requestUrl?.queryParameter("up_mid"))

        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"total":1,"list":[{"season_id":601,"title":"番剧一","cover":"//i0.hdslb.com/b.jpg","is_finish":1,"new_ep":{"index_show":"全12话"},"total_count":12}]}}""",
            ),
        )
        val bangumi = (repo.loadSubscriptions(SubscriptionKind.Bangumi, 1) as ApiResult.Success).value
        val season = bangumi.items.single()
        assertEquals(601L, season.id)
        assertEquals("bangumi", season.kind)
        assertEquals("全12话", season.subtitle)
        assertTrue(season.isFinished)
        val bangumiRequest = server.takeRequest()
        assertEquals("/x/space/bangumi/follow/list", bangumiRequest.requestUrl?.encodedPath)
        assertEquals("1", bangumiRequest.requestUrl?.queryParameter("type"))
        assertEquals("42", bangumiRequest.requestUrl?.queryParameter("vmid"))

        server.enqueue(json("""{"code":0,"message":"0","data":{"list":[]}}"""))
        val unsub = repo.unsubscribe(season, AccountRole.Main)
        assertTrue(unsub is WriteOutcome.Confirmed)
        val unsubRequest = server.takeRequest()
        assertEquals("/pgc/web/follow/del", unsubRequest.requestUrl?.encodedPath)
        assertEquals("601", form(unsubRequest)["season_id"])

        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"info":{"id":501,"title":"合集一","upper":{"mid":7,"name":"UP"}},"has_more":false,"medias":[{"id":9001,"title":"P1","cover":"//i0.hdslb.com/p.jpg","duration":60,"bvid":"BV1p1","cnt_info":{"play":5}}]}}""",
            ),
        )
        val detail = (repo.loadCollectionVideos(501L) as ApiResult.Success).value
        assertEquals(9001L, detail.items.single().id)
        assertEquals("BV1p1", detail.items.single().bvid)
        server.takeRequest()

        server.enqueue(
            json("""{"code":0,"message":"0","data":{"list":[{"time":"2024-01-01","delta":-1,"reason":"投币"}]}}"""),
        )
        val coinLog = repo.loadCoinLog(AccountRole.Main)
        val coinEntry = (coinLog as ApiResult.Success).value.single()
        assertEquals("-1", coinEntry.delta)
        assertEquals("投币", coinEntry.reason)
        assertEquals("/x/member/web/coin/log", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(
            json("""{"code":0,"message":"0","data":{"list":[{"time":"2024-01-02","delta":10,"reason":"登录"}]}}"""),
        )
        val expLog = (repo.loadExpLog() as ApiResult.Success).value
        assertEquals("10", expLog.single().delta)
        assertEquals("/x/member/web/exp/log", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun progressMergerAndLocalReplySnapshotsArePartitionedAndValidated() = runTest {
        val history = HistoryPage(
            items = listOf(
                HistoryEntry(
                    oid = 1L,
                    bvid = "BVh",
                    business = "archive",
                    title = "H",
                    durationSeconds = 100L,
                    progressSeconds = 10L,
                    cid = 5L,
                    kid = "5",
                ),
            ),
        )
        val local = listOf(
            WatchProgress(
                owner = "user:42",
                contentKind = WatchContentKind.Video,
                contentId = "BVh",
                cid = 5L,
                positionMs = 50_000L,
                durationMs = 100_000L,
                updatedAt = 200L,
                sessionOrder = 1L,
            ),
        )
        val merged = LibraryProgressMerger.mergeHistory(history, local).items.single()
        assertEquals(50_000L, merged.localPositionMs)
        assertEquals(50_000L, merged.effectiveProgressMs)
        assertEquals(100_000L, merged.effectiveDurationMs)

        val later = LaterPage(items = listOf(LaterEntry(aid = 100L, bvid = "BVl", title = "L")))
        val mergedLater = LibraryProgressMerger.mergeLater(
            later,
            local.map { it.copy(contentId = "100") },
        ).items.single()
        assertEquals(50_000L, mergedLater.localPositionMs)

        val store = LocalReplyStore(tempDir)
        val first = SavedReply(accountId = 42L, rpid = 1L, oid = 10L, message = "第一条", ctime = 100L)
        val second = SavedReply(accountId = 42L, rpid = 2L, oid = 11L, message = "第二条", ctime = 200L)
        store.add(42L, first)
        val sorted = store.add(42L, second)
        assertEquals(listOf(2L, 1L), sorted.map { it.rpid })
        assertTrue(store.list(43L).isEmpty())

        val exported = store.exportJson(42L)
        assertTrue(exported.contains("\"version\":1"))

        val duplicate = """{"version":1,"items":[{"rpid":1,"oid":10,"message":"a"},{"rpid":1,"oid":10,"message":"b"}]}"""
        assertTrue(store.importJson(42L, duplicate) is ReplyImportResult.Failure)
        val badVersion = """{"version":9,"items":[]}"""
        assertTrue(store.importJson(42L, badVersion) is ReplyImportResult.Failure)
        assertTrue(store.importJson(42L, "{not-json") is ReplyImportResult.Failure)
        val oversized = "x".repeat(2 * 1024 * 1024 + 10)
        assertTrue(store.importJson(42L, oversized) is ReplyImportResult.Failure)
        assertEquals(2, store.list(42L).size)

        val imported = store.importJson(
            42L,
            """{"version":1,"items":[{"rpid":9,"oid":90,"message":"导入评论","ctime":300}]}""",
        )
        assertTrue(imported is ReplyImportResult.Success)
        assertEquals(listOf(9L), store.list(42L).map { it.rpid })
        assertEquals(listOf(9L), repo.loadSavedReplies().map { it.rpid })

        val removed = repo.deleteSavedReply(9L)
        assertTrue(removed.isEmpty())
        assertNull(repo.loadSavedReplies().firstOrNull())
        assertNotNull(store.exportJson(42L))
    }

    @Test
    fun anonymousHistoryReadsMainButHeartbeatUsesHistoryIdentityOnly() = runTest {
        store.setAnonymousRole(AccountRole.History)
        server.enqueue(json(historyJson()))
        val history = repo.loadHistory(null, AccountRole.History)
        assertTrue(history is ApiResult.Success)
        val historyRequest = server.takeRequest()
        assertEquals("/x/web-interface/history/cursor", historyRequest.requestUrl?.encodedPath)
        assertTrue(historyRequest.getHeader("Cookie").orEmpty().contains("SESSDATA=sess-a"))

        val skipped = repo.reportHistoryHeartbeat(
            bvid = "BVhist",
            cid = 99L,
            progressSeconds = 12L,
            role = AccountRole.History,
        )
        assertTrue(skipped is ApiResult.Success)
        assertEquals(1, server.requestCount)

        store.setRole(AccountRole.History, credentials(77L, "b"))
        server.enqueue(json("""{"code":0,"message":"0","data":{}}"""))
        val reported = repo.reportHistoryHeartbeat(
            bvid = "BVhist",
            cid = 99L,
            progressSeconds = 12L,
            role = AccountRole.History,
        )
        assertTrue(reported is ApiResult.Success)
        val heartbeat = server.takeRequest()
        assertEquals("/x/click-interface/web/heartbeat", heartbeat.requestUrl?.encodedPath)
        assertTrue(heartbeat.getHeader("Cookie").orEmpty().contains("SESSDATA=sess-b"))
        val body = form(heartbeat)
        assertEquals("BVhist", body["bvid"])
        assertEquals("99", body["cid"])
        assertEquals("12", body["played_time"])
        assertEquals("csrf-b", body["csrf"])
    }

    @Test
    fun laterScanningClearVerificationAndFolderCoverValidation() = runTest {
        val badCover = repo.createFavFolder("测试夹", cover = "ftp://example.com/a.jpg")
        assertTrue(badCover is WriteOutcome.Rejected)
        assertEquals(0, server.requestCount)

        val laterPage = """{"code":0,"message":"0","data":{"count":50,"page":1,"list":[{""" +
            """"aid":100,"bvid":"BV1later","cid":5,"title":"未看完","duration":100,"progress":10}]}}"""
        server.enqueue(json(laterPage))
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":50,"page":2,"list":[{"aid":101,"bvid":"BV1old","title":"后页","duration":100,"progress":20}]}}""",
            ),
        )
        val inLater = repo.isInLater(aid = 101L, role = AccountRole.Main)
        assertTrue(inLater is ApiResult.Success)
        assertEquals(true, (inLater as ApiResult.Success).value)
        server.takeRequest()
        server.takeRequest()

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"page":1,"list":[{"aid":102,"title":"未看完","duration":100,"progress":10}]}}""",
            ),
        )
        val cleared = repo.clearLater(cleanType = 2, role = AccountRole.Main)
        assertTrue(cleared is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/v2/history/toview/web", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"page":1,"list":[{"aid":103,"title":"看完","duration":100,"progress":100}]}}""",
            ),
        )
        val uncleared = repo.clearLater(cleanType = 2, role = AccountRole.Main)
        assertTrue(uncleared is WriteOutcome.Uncertain)
        server.takeRequest()
        server.takeRequest()
    }

    @Test
    fun collectionDetailHasMoreUsesMediaCountWhenHasMoreIsAbsent() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"info":{"id":501,"title":"合集一","upper":{"mid":7,"name":"UP"},"media_count":45},""" +
                    """"medias":[{"id":9001,"title":"P1","cover":"//i0.hdslb.com/p.jpg","duration":60,"bvid":"BV1p1"}]}}""",
            ),
        )
        val detail = (repo.loadCollectionVideos(501L) as ApiResult.Success).value
        assertEquals(45, detail.info?.mediaCount)
        assertTrue(detail.hasMore)
        assertEquals("/x/space/fav/season/list", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun favoriteMoveAndSortTimeoutReportPartialStateFromAuthoritativeContent() = runTest {
        server.enqueue(failure())
        val oneOfTwo = """{"code":0,"message":"0","data":{"has_more":false,"medias":[{"id":1001,"type":2,"title":"A","attr":0}]}}"""
        server.enqueue(json(oneOfTwo))
        server.enqueue(json(oneOfTwo))
        val partialMove = repo.moveFavResources(1L, 2L, listOf("1001:2", "1002:2"))
        assertTrue(partialMove is WriteOutcome.Uncertain)
        assertEquals("fav-move-partial", (partialMove as WriteOutcome.Uncertain).diagnosticId)
        assertTrue(partialMove.error.message.contains("移动部分完成"))
        server.takeRequest()
        assertEquals("/x/v3/fav/resource/list", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/v3/fav/resource/list", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"has_more":false,"medias":[{"id":1002,"type":2,"title":"B","attr":0},{"id":1001,"type":2,"title":"A","attr":0}]}}""",
            ),
        )
        val sorted = repo.sortFavResources(
            mediaId = 1L,
            operations = listOf("1002:2:1001:2"),
            expectedOrder = listOf("1002:2", "1001:2"),
        )
        assertTrue(sorted is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/v3/fav/resource/list", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(failure())
        server.enqueue(json(oneOfTwo))
        val partialRemove = repo.removeFavResources(1L, listOf("1001:2", "1002:2"))
        assertTrue(partialRemove is WriteOutcome.Uncertain)
        assertEquals("fav-deal-partial", (partialRemove as WriteOutcome.Uncertain).diagnosticId)
        assertTrue(partialRemove.error.message.contains("部分收藏内容仍未移除"))
        server.takeRequest()
        server.takeRequest()
    }

    @Test
    fun historyTabsTypeFilteringAndCompletedProgressStartFromZero() = runTest {
        val body = """{"code":0,"message":"0","data":{"cursor":{"max":9007199254740995,"min":1,"view_at":1720000000},""" +
            """"tab":[{"type":"archive","name":"视频"},{"type":"pgc","name":"番剧"}],"list":[{""" +
            """"title":"历史视频","cover":"//i0.hdslb.com/a.jpg","kid":"555","progress":-1,"duration":300,""" +
            """"author_mid":7,"author_name":"UP","view_at":1720000000,""" +
            """"history":{"oid":9007199254740995,"bvid":"BVhist","page":2,"cid":99,"business":"archive"}}]}}"""
        server.enqueue(json(body))
        val result = repo.loadHistory(null, AccountRole.History, type = "archive")
        val page = (result as ApiResult.Success).value
        assertEquals(listOf("archive", "pgc"), page.tabs.map { it.type })
        assertEquals("视频", page.tabs.first().name)
        assertEquals("archive", server.takeRequest().requestUrl?.queryParameter("type"))
        val entry = page.items.single()
        assertEquals(0L, entry.effectiveProgressMs)
        assertEquals(0L, entry.copy(progressSeconds = -1L, localPositionMs = 45_000L).effectiveProgressMs)
    }

    @Test
    fun moveLaterToFavoritesUsesMoveEndpointAndReportsPartialFailures() = runTest {
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val moved = repo.moveLaterToFavorites("100,101", 88L, AccountRole.Main)
        assertTrue(moved is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("/x/v2/history/toview/move", request.requestUrl?.encodedPath)
        val body = form(request)
        assertEquals("88", body["tar_media_id"])
        assertEquals("100,101", body["resources"])
        assertEquals("web", body["platform"])
        assertNull(body["mid"])
        assertNull(body["src_media_id"])

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"page":1,"list":[{"aid":100,"bvid":"BV1later","cid":5,"title":"仍存在","duration":100,"progress":10}]}}""",
            ),
        )
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"has_more":false,"medias":[{"id":100,"type":2,"title":"A","attr":0}]}}""",
            ),
        )
        val partial = repo.moveLaterToFavorites("100,101", 88L, AccountRole.Main)
        assertTrue(partial is WriteOutcome.Uncertain)
        assertEquals("later-move-partial", (partial as WriteOutcome.Uncertain).diagnosticId)
        assertTrue(partial.error.message.contains("移动部分完成"))
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
    }

    @Test
    fun loadCreatedFavFoldersReadsCoversAndFallsBackToListAll() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"has_more":false,"list":[""" +
                    """{"id":10,"fid":10,"mid":42,"attr":0,"title":"默认收藏夹","cover":"http://i0.hdslb.com/bfs/archive/fav.jpg","media_count":5}]}}""",
            ),
        )
        val withCover = (repo.loadCreatedFavFolders() as ApiResult.Success).value
        assertEquals(1, withCover.size)
        assertEquals("https://i0.hdslb.com/bfs/archive/fav.jpg", withCover.first().cover)
        val createdReq = server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list", createdReq.requestUrl?.encodedPath)
        assertEquals("42", createdReq.requestUrl?.queryParameter("up_mid"))
        assertEquals("1", createdReq.requestUrl?.queryParameter("pn"))

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"count":1,"list":[{"id":11,"fid":11,"mid":42,"attr":0,"title":"回退夹","media_count":1}]}}""",
            ),
        )
        val fallback = (repo.loadCreatedFavFolders() as ApiResult.Success).value
        assertEquals(11L, fallback.first().id)
        assertEquals("/x/v3/fav/folder/created/list", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/v3/fav/folder/created/list-all", server.takeRequest().requestUrl?.encodedPath)
    }
}
