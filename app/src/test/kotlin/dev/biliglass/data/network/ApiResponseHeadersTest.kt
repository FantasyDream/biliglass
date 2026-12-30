package dev.biliglass.data.network

import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiResponseHeadersTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient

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
        val clients = HttpClients(
            router = router,
            environment = environment,
            waiter = BackoffWaiter { },
        )
        api = ApiClient(clients)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun setCookieHeadersArePreservedOnSuccessEnvelope() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "SESSDATA=sess-value; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "bili_jct=csrf-value; Path=/")
                .setBody("""{"code":0,"message":"OK","data":{"code":0}}"""),
        )
        val result = api.getEnvelope(
            role = dev.biliglass.data.session.AccountRole.Main,
            path = "/poll",
        )
        assertTrue(result is ApiResult.Success)
        val envelope = (result as ApiResult.Success).value
        val cookies = envelope.responseHeaders["set-cookie"].orEmpty()
        assertEquals(2, cookies.size)
        assertTrue(cookies.any { it.startsWith("SESSDATA=sess-value") })
        assertTrue(cookies.any { it.startsWith("bili_jct=csrf-value") })
    }
}
