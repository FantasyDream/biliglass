package dev.biliglass.data.playback

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.playback.MediaSourceKind
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayUrlRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: PlayUrlRepository
    private val requests = mutableListOf<RecordedRequest>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val fnval = request.requestUrl?.queryParameter("fnval")
                val body = if (fnval == "4048") {
                    """{"code":0,"message":"OK","data":{"dash":{},"durl":[],"quality":64,"timelength":92345}}"""
                } else {
                    """{"code":0,"message":"OK","data":{"quality":64,"format":"mp4720","timelength":92345,""" +
                        """"durl":[{"order":1,"length":92345,"size":123,"url":"https://cdn.example/video.mp4"}]}}"""
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(body)
            }
        }
        server.start()
        val store = AccountStore()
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
            waiter = BackoffWaiter { },
        )
        repository = PlayUrlRepository(ApiClient(clients))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun dashFailureFallsBackToProgressiveWithRequiredHeaders() = runTest {
        val result = repository.load(
            bvid = "BV1ZfUDzyEtU",
            cid = 44702171330L,
            role = AccountRole.Video,
        )
        assertTrue(result is dev.biliglass.data.network.ApiResult.Success)
        val playable = (result as dev.biliglass.data.network.ApiResult.Success).value
        assertEquals(MediaSourceKind.Progressive, playable.sourceKind)
        assertEquals("BV1ZfUDzyEtU", playable.contentId)
        assertEquals(44702171330L, playable.cid)
        assertEquals(92345L, playable.timeBase.durationMs)
        assertEquals("https://cdn.example/video.mp4", playable.tracks.single().urls.first())
        assertEquals(2, requests.size)
        val first = requests[0].requestUrl
        val second = requests[1].requestUrl
        assertEquals("4048", first?.queryParameter("fnval"))
        assertEquals("0", second?.queryParameter("fnval"))
        assertEquals("html5", second?.queryParameter("platform"))
        assertEquals("1", second?.queryParameter("high_quality"))
        assertNotNull(playable.headers["Referer"])
        assertTrue(playable.headers.containsKey("User-Agent"))
    }
}
