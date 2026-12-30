package dev.biliglass.playback

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.playback.PlayUrlRepository
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayUrlRepositoryExtendedTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: PlayUrlRepository
    private val requests = mutableListOf<RecordedRequest>()

    private val dashBody = """
        {"code":0,"message":"OK","data":{"quality":80,"timelength":60000,"dash":{"duration":60,"video":[
        {"id":80,"base_url":"https://cdn/video.m4s","backup_url":["https://backup/video.m4s"],"bandwidth":2000,"mime_type":"video/mp4","codecs":"avc1.640028","codecid":7}],
        "audio":[{"id":30280,"base_url":"https://cdn/audio.m4s","bandwidth":192000,"mime_type":"audio/mp4","codecs":"mp4a.40.2","codecid":8}]}}}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path == "/x/player/playurl" && request.requestUrl?.queryParameter("ts") == null ->
                        MockResponse().setResponseCode(403).setBody("""{"code":-403,"message":"expired"}""")
                    path == "/pgc/player/web/playurl" || path == "/pgc/player/web/v2/playurl" ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"code":0,"message":"OK","data":{"result":{"video_info":{"quality":80,"timelength":60000,"dash":{"duration":60,"video":[{"id":80,"base_url":"https://cdn/pgc.m4s","bandwidth":2000,"mime_type":"video/mp4","codecs":"avc1.640028","codecid":7}],"audio":[{"id":30280,"base_url":"https://cdn/pgc-audio.m4s","bandwidth":192000,"mime_type":"audio/mp4","codecs":"mp4a.40.2","codecid":8}]}}}}}""",
                        )
                    else -> MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(dashBody)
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
        repository = PlayUrlRepository(ApiClient(clients))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun forbiddenPlayUrlIsRefreshedOnceThenSucceeds() = runTest {
        val result = repository.load("BV1Refresh", 123L, AccountRole.Video)
        assertTrue(result is ApiResult.Success)
        assertEquals(2, requests.count { it.requestUrl?.encodedPath == "/x/player/playurl" })
        assertTrue(requests.last().requestUrl?.queryParameter("ts") != null)
    }

    @Test
    fun pgcRequestUsesEpisodeAndSeasonEndpointAndNormalizesVideoInfo() = runTest {
        val result = repository.loadPgc(epId = 9001L, seasonId = 8001L, cid = 7001L, role = AccountRole.Video)
        assertTrue(result is ApiResult.Success)
        val playable = (result as ApiResult.Success).value
        assertEquals("ep:9001", playable.contentId)
        assertEquals(7001L, playable.cid)
        val pgcRequest = requests.first { it.requestUrl?.encodedPath == "/pgc/player/web/playurl" }
        assertEquals("9001", pgcRequest.requestUrl?.queryParameter("ep_id"))
        assertEquals("8001", pgcRequest.requestUrl?.queryParameter("season_id"))
        assertEquals("4048", pgcRequest.requestUrl?.queryParameter("fnval"))
    }

    @Test
    fun preferredLanguageIsSentAndRefreshReResolvesSignedUrls() = runTest {
        val first = repository.load(
            bvid = "BV1Language",
            cid = 456L,
            settings = PlaybackSettings(),
            role = AccountRole.Video,
            preferredLanguage = "ja",
        )
        assertTrue(first is ApiResult.Success)
        val playable = (first as ApiResult.Success).value
        assertTrue(requests.any { it.requestUrl?.queryParameter("cur_language") == "ja" })
        val requestsBefore = requests.size
        val refreshed = repository.refresh(
            playable = playable,
            settings = PlaybackSettings(),
            role = AccountRole.Video,
            preferredLanguage = "ja",
        )
        assertTrue(refreshed is ApiResult.Success)
        assertTrue(requests.size > requestsBefore)
        assertTrue(requests.drop(requestsBefore).any { it.requestUrl?.queryParameter("cur_language") == "ja" })
    }
}
