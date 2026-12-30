package dev.biliglass.data.interaction

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder

class InteractionRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var repo: InteractionRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        kotlinx.coroutines.runBlocking {
            store.setRole(AccountRole.Main, credentials(accessKey = "access-a"))
        }
        repo = createRepo()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun credentials(accessKey: String? = "access-a"): AccountCredentials = AccountCredentials(
        accountId = 42L,
        cookies = mapOf(
            "SESSDATA" to "sess-a",
            "bili_jct" to "csrf-a",
            "DedeUserID" to "42",
        ),
        accessKey = accessKey,
    )

    private fun createRepo(): InteractionRepository {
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
        return InteractionRepository(
            api = ApiClient(clients),
            accountStore = store,
            appBaseUrl = server.url("/"),
        )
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

    @Test
    fun queryVideoRelationAndAnonymousWriteGate() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"attention":true,"favorite":false,"like":true,"dislike":false,"coin":1,"season_fav":false}}""",
            ),
        )
        val relation = repo.queryVideoRelation(aid = 100L, bvid = "BV1test")
        val value = (relation as dev.biliglass.data.network.ApiResult.Success).value
        assertTrue(value.like)
        assertTrue(value.followed)
        assertFalse(value.favorite)
        assertEquals(1, value.coinCount)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/archive/relation", request.requestUrl?.encodedPath)
        assertEquals("100", request.requestUrl?.queryParameter("aid"))
        assertEquals("BV1test", request.requestUrl?.queryParameter("bvid"))

        store.logout(AccountRole.Main)
        val rejected = repo.like(aid = 100L, liked = true)
        assertTrue(rejected is WriteOutcome.Rejected)
        assertTrue((rejected as WriteOutcome.Rejected).error is DomainError.LoginExpired)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun likeUsesCsrfAndResolvesUncertainThroughRelationQuery() = runTest {
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val liked = repo.like(aid = 100L, liked = true)
        assertTrue(liked is WriteOutcome.Confirmed)
        assertEquals(true, (liked as WriteOutcome.Confirmed).value)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/archive/like", request.requestUrl?.encodedPath)
        val body = form(request)
        assertEquals("100", body["aid"])
        assertEquals("1", body["like"])
        assertEquals("csrf-a", body["csrf"])

        server.enqueue(failure())
        server.enqueue(
            json("""{"code":0,"message":"0","data":{"like":true,"dislike":false,"favorite":false,"coin":0,"attention":false}}"""),
        )
        val uncertain = repo.like(aid = 100L, liked = true)
        assertTrue(uncertain is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/web-interface/archive/relation", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(failure())
        server.enqueue(
            json("""{"code":0,"message":"0","data":{"like":false,"dislike":false,"favorite":false,"coin":0,"attention":false}}"""),
        )
        val mismatch = repo.like(aid = 100L, liked = true)
        assertTrue(mismatch is WriteOutcome.Uncertain)
        server.takeRequest()
        server.takeRequest()
    }

    @Test
    fun dislikeRequiresAccessKeyAndCallsAppEndpointWhenAvailable() = runTest {
        store.setRole(AccountRole.Main, credentials(accessKey = null))
        val rejected = repo.dislike(aid = 100L, disliked = true)
        assertTrue(rejected is WriteOutcome.Rejected)
        val error = (rejected as WriteOutcome.Rejected).error
        assertTrue(error is DomainError.BusinessRejected)
        assertEquals("dislike-needs-access-key", error.diagnosticId)
        assertEquals(0, server.requestCount)

        store.setRole(AccountRole.Main, credentials(accessKey = "access-a"))
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val success = repo.dislike(aid = 100L, disliked = true)
        assertTrue(success is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("/x/v2/view/dislike", request.requestUrl?.encodedPath)
        assertEquals("access-a", request.requestUrl?.queryParameter("access_key"))
        val body = form(request)
        assertEquals("100", body["aid"])
        assertEquals("0", body["dislike"])
    }

    @Test
    fun coinValidatesLimitAndResolvesUncertainState() = runTest {
        val badCount = repo.coin(aid = 100L, count = 3)
        assertTrue(badCount is WriteOutcome.Rejected)
        assertEquals(0, server.requestCount)

        server.enqueue(
            json("""{"code":0,"message":"0","data":{"coin":1,"like":false,"dislike":false,"favorite":false,"attention":false}}"""),
        )
        val overLimit = repo.coin(aid = 100L, count = 2)
        assertTrue(overLimit is WriteOutcome.Rejected)
        assertEquals("coin-limit", (overLimit as WriteOutcome.Rejected).error.diagnosticId)
        server.takeRequest()

        server.enqueue(
            json("""{"code":0,"message":"0","data":{"coin":0,"like":false,"dislike":false,"favorite":false,"attention":false}}"""),
        )
        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val coined = repo.coin(aid = 100L, count = 1, alsoLike = true)
        assertTrue(coined is WriteOutcome.Confirmed)
        assertEquals(1, (coined as WriteOutcome.Confirmed).value)
        server.takeRequest()
        val coinRequest = server.takeRequest()
        assertEquals("/x/v2/view/coin/add", coinRequest.requestUrl?.encodedPath)
        val coinForm = form(coinRequest)
        assertEquals("100", coinForm["aid"])
        assertEquals("1", coinForm["multiply"])
        assertEquals("1", coinForm["select_like"])
        assertEquals("csrf-a", coinForm["csrf"])
        assertEquals("access-a", coinForm["access_key"])

        server.enqueue(
            json("""{"code":0,"message":"0","data":{"coin":0,"like":false,"dislike":false,"favorite":false,"attention":false}}"""),
        )
        server.enqueue(failure())
        server.enqueue(
            json("""{"code":0,"message":"0","data":{"coin":1,"like":true,"dislike":false,"favorite":false,"attention":false}}"""),
        )
        val coinUncertain = repo.coin(aid = 100L, count = 1, alsoLike = true)
        assertTrue(coinUncertain is WriteOutcome.Confirmed)
        assertEquals(1, (coinUncertain as WriteOutcome.Confirmed).value)
        server.takeRequest()
        server.takeRequest()
        assertEquals("/x/web-interface/archive/relation", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun favoriteFoldersTripleShareAndFollowBlockMapPayloads() = runTest {
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"list":[{"id":11,"mid":42,"attr":0,"title":"默认收藏夹","media_count":1,"fav_state":1},{"id":22,"mid":42,"attr":3,"title":"私密","media_count":1000,"fav_state":0}]}}""",
            ),
        )
        val folders = repo.favoriteFolders(aid = 100L)
        val folderList = (folders as dev.biliglass.data.network.ApiResult.Success).value
        assertTrue(folderList[0].contains)
        assertTrue(folderList[0].isDefault)
        assertFalse(folderList[1].contains)
        assertTrue(folderList[1].isFull)
        val foldersRequest = server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list-all", foldersRequest.requestUrl?.encodedPath)
        assertEquals("100", foldersRequest.requestUrl?.queryParameter("rid"))

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val fav = repo.favorite(aid = 100L, addMediaIds = listOf(11L))
        assertTrue(fav is WriteOutcome.Confirmed)
        val favRequest = server.takeRequest()
        assertEquals("/x/v3/fav/resource/batch-deal", favRequest.requestUrl?.encodedPath)
        val favForm = form(favRequest)
        assertEquals("100:2", favForm["resources"])
        assertEquals("11", favForm["add_media_ids"])
        assertEquals("", favForm["del_media_ids"])

        server.enqueue(json("""{"code":0,"message":"0","data":{"like":true,"coin":true,"fav":true,"multiply":2}}"""))
        val triple = repo.triple(aid = 100L)
        assertTrue(triple is WriteOutcome.Confirmed)
        val tripleValue = (triple as WriteOutcome.Confirmed).value
        assertTrue(tripleValue.liked)
        assertTrue(tripleValue.coined)
        assertTrue(tripleValue.favorited)
        assertEquals(2, tripleValue.multiply)
        val tripleRequest = server.takeRequest()
        assertEquals("/x/web-interface/archive/like/triple", tripleRequest.requestUrl?.encodedPath)
        assertEquals("100", form(tripleRequest)["aid"])

        server.enqueue(json("""{"code":0,"message":"0","data":{"count":5}}"""))
        val share = repo.share(aid = 100L, bvid = "BV1test")
        assertTrue(share is WriteOutcome.Confirmed)
        assertEquals(5, (share as WriteOutcome.Confirmed).value)
        val shareRequest = server.takeRequest()
        assertEquals("/x/web-interface/share/add", shareRequest.requestUrl?.encodedPath)
        assertEquals("BV1test", form(shareRequest)["bvid"])

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val followed = repo.follow(mid = 7L, followed = true)
        assertTrue(followed is WriteOutcome.Confirmed)
        val followRequest = server.takeRequest()
        assertEquals("/x/relation/modify", followRequest.requestUrl?.encodedPath)
        val followForm = form(followRequest)
        assertEquals("7", followForm["fid"])
        assertEquals("1", followForm["act"])
        assertEquals("csrf-a", followForm["csrf"])

        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":{"attribute":2,"special":0}}"""))
        val followUncertain = repo.follow(mid = 7L, followed = true)
        assertTrue(followUncertain is WriteOutcome.Confirmed)
        server.takeRequest()
        assertEquals("/x/relation", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        val blocked = repo.block(mid = 7L, blocked = true)
        assertTrue(blocked is WriteOutcome.Confirmed)
        val blockRequest = server.takeRequest()
        assertEquals("5", form(blockRequest)["act"])
        server.enqueue(json("""{"code":0,"message":"0","data":{"attribute":128,"special":0}}"""))
        val blockedRelation = repo.queryUserRelation(7L)
        assertTrue((blockedRelation as dev.biliglass.data.network.ApiResult.Success).value.blocked)
        server.takeRequest()

        server.enqueue(json("""{"code":0,"message":"0","data":{"attribute":0,"special":1}}"""))
        val specialRelation = repo.queryUserRelation(7L)
        val special = (specialRelation as dev.biliglass.data.network.ApiResult.Success).value
        assertTrue(special.followed)
        assertTrue(special.specialFollow)
        assertEquals(-10, special.attribute)
        server.takeRequest()
    }

    @Test
    fun favoriteAndTripleTimeoutVerifyAuthoritativePartialState() = runTest {
        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"list":[{"id":11,"mid":42,"attr":0,"title":"A","media_count":1,"fav_state":1},{"id":12,"mid":42,"attr":0,"title":"B","media_count":0,"fav_state":0}]}}""",
            ),
        )
        val partialFavorite = repo.favorite(aid = 100L, addMediaIds = listOf(11L, 12L))
        assertTrue(partialFavorite is WriteOutcome.Uncertain)
        server.takeRequest()
        assertEquals("/x/v3/fav/folder/created/list-all", server.takeRequest().requestUrl?.encodedPath)

        server.enqueue(failure())
        server.enqueue(
            json(
                """{"code":0,"message":"0","data":{"list":[{"id":11,"mid":42,"attr":0,"title":"A","media_count":1,"fav_state":1}]}}""",
            ),
        )
        val confirmedFavorite = repo.favorite(aid = 100L, addMediaIds = listOf(11L))
        assertTrue(confirmedFavorite is WriteOutcome.Confirmed)
        assertEquals(true, (confirmedFavorite as WriteOutcome.Confirmed).value)
        server.takeRequest()
        server.takeRequest()

        server.enqueue(failure())
        server.enqueue(
            json("""{"code":0,"message":"0","data":{"like":true,"coin":1,"favorite":false,"dislike":false,"attention":false}}"""),
        )
        val partialTriple = repo.triple(aid = 100L)
        assertTrue(partialTriple is WriteOutcome.Confirmed)
        val value = (partialTriple as WriteOutcome.Confirmed).value
        assertTrue(value.liked)
        assertTrue(value.coined)
        assertFalse(value.favorited)
        assertEquals(1, value.multiply)
        server.takeRequest()
        assertEquals("/x/web-interface/archive/relation", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun shareTimeoutComparesShareCountAgainstBaseline() = runTest {
        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":{"stat":{"share":6}}}"""))
        val increased = repo.share(aid = 100L, baselineShareCount = 5)
        assertTrue(increased is WriteOutcome.Confirmed)
        assertEquals(6, (increased as WriteOutcome.Confirmed).value)
        server.takeRequest()
        val checkRequest = server.takeRequest()
        assertEquals("/x/web-interface/view", checkRequest.requestUrl?.encodedPath)
        assertEquals("100", checkRequest.requestUrl?.queryParameter("aid"))

        server.enqueue(failure())
        server.enqueue(json("""{"code":0,"message":"0","data":{"stat":{"share":5}}}"""))
        val unchanged = repo.share(aid = 100L, baselineShareCount = 5)
        assertTrue(unchanged is WriteOutcome.Uncertain)
        assertEquals("share-unconfirmed", (unchanged as WriteOutcome.Uncertain).diagnosticId)
        assertTrue(unchanged.error.message.contains("当前分享计数 5"))
        server.takeRequest()
        server.takeRequest()
    }
}
