package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.storage.ProxyMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class HttpClientsTest {
    private lateinit var serverA: MockWebServer
    private lateinit var serverB: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var router: SessionRouter
    private lateinit var diagnostics: RecordingDiagnostics
    private lateinit var clients: HttpClients
    private lateinit var api: ApiClient
    private val delays = CopyOnWriteArrayList<Long>()
    private val waiter = BackoffWaiter { delays.add(it) }

    private fun user(id: Long, tag: String): AccountCredentials = AccountCredentials(
        accountId = id,
        cookies = mapOf(
            "SESSDATA" to "sess-$tag",
            "bili_jct" to "csrf-$tag",
            "DedeUserID" to id.toString(),
        ),
        accessKey = "access-$tag",
        refreshToken = "refresh-$tag",
        buvid = "buvid-$tag",
    )

    private fun jsonOk(data: String = "{}"): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json; charset=utf-8")
            .setBody("""{"code":0,"message":"0","ttl":1,"data":$data}""")

    private fun environment(): NetworkEnvironment = NetworkEnvironment(
        apiBaseUrl = serverA.url("/"),
        appBaseUrl = serverA.url("/"),
        webBaseUrl = serverA.url("/"),
        credentialHostSuffixes = emptySet(),
        credentialHosts = setOf("localhost"),
        maxRedirects = 5,
    )

    @Before
    fun setUp() {
        serverA = MockWebServer().also { it.start(InetAddress.getByName("localhost"), 0) }
        serverB = MockWebServer().also { it.start(InetAddress.getByName("127.0.0.1"), 0) }
        store = AccountStore()
        router = SessionRouter(store)
        diagnostics = RecordingDiagnostics()
        clients = HttpClients(
            router = router,
            environment = environment(),
            timeouts = NetworkTimeouts(
                connectMillis = 1_000,
                readMillis = 1_000,
                writeMillis = 1_000,
                callTimeoutMillis = 4_000,
            ),
            retryPolicy = RetryPolicy(
                maxAttempts = 3,
                baseDelayMillis = 25,
                maxDelayMillis = 100,
                maxRetryAfterMillis = 150,
            ),
            diagnostics = diagnostics,
            waiter = waiter,
        )
        api = ApiClient(clients)
    }

    @After
    fun tearDown() {
        serverA.shutdown()
        serverB.shutdown()
    }

    @Test
    fun concurrentRolesBindCorrectIdentityAndPartitionCaches() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        store.setRole(AccountRole.Recommend, user(2002, "B"))
        // Video is anonymous. History is anonymous and must fall back to Main.
        val requests = ConcurrentHashMap<String, RecordedRequest>()
        val arrived = CountDownLatch(5)
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests[request.path ?: ""] = request
                arrived.countDown()
                check(arrived.await(5, TimeUnit.SECONDS)) { "concurrent requests did not arrive together" }
                return jsonOk()
            }
        }

        val partitions = mapOf(
            "recommend" to router.cachePartition(AccountRole.Recommend, "/rcmd"),
            "main" to router.cachePartition(AccountRole.Main, "/view"),
            "historyReport" to router.cachePartition(AccountRole.History, "/history/report"),
            "historyQuery" to router.cachePartition(AccountRole.History, "/history/cursor"),
            "videoAnon" to router.cachePartition(AccountRole.Video, "/playurl"),
        )
        assertEquals(5, partitions.values.toSet().size)

        val results = listOf(
            async { api.getEnvelope(AccountRole.Recommend, "/rcmd") },
            async { api.getEnvelope(AccountRole.Main, "/view") },
            async { api.postForm(AccountRole.History, "/history/report", form = mapOf("aid" to "1")) },
            async { api.getEnvelope(AccountRole.History, "/history/cursor") },
            async { api.getEnvelope(AccountRole.Video, "/playurl") },
        ).awaitAll()
        results.forEach { assertTrue(it is ApiResult.Success) }

        val rcmd = requests.getValue("/rcmd")
        assertTrue(rcmd.getHeader("Cookie")!!.contains("SESSDATA=sess-B"))
        assertFalse(rcmd.getHeader("Cookie")!!.contains("sess-A"))
        assertEquals("2002", rcmd.getHeader("x-bili-mid"))
        assertNull(rcmd.getHeader("Authorization"))

        val detail = requests.getValue("/view")
        assertTrue(detail.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))
        assertEquals("1001", detail.getHeader("x-bili-mid"))
        assertFalse(detail.getHeader("Cookie")!!.contains("sess-B"))

        val historyReport = requests.getValue("/history/report")
        assertEquals("POST", historyReport.method)
        assertTrue(historyReport.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))
        assertTrue(historyReport.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
        assertFalse(historyReport.path!!.contains("SESSDATA"))
        assertFalse(historyReport.path!!.contains("access_key"))

        val historyCursor = requests.getValue("/history/cursor")
        assertTrue(historyCursor.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))

        val playurl = requests.getValue("/playurl")
        assertNull(playurl.getHeader("Cookie"))
        assertNull(playurl.getHeader("x-bili-mid"))
        assertNull(playurl.getHeader("Authorization"))

        // Switching Main changes Main and History-fallback partitions without disturbing Recommend.
        store.setRole(AccountRole.Main, user(2002, "B"))
        assertFalse(partitions.getValue("main") == router.cachePartition(AccountRole.Main, "/view"))
        assertFalse(
            partitions.getValue("historyQuery") ==
                router.cachePartition(AccountRole.History, "/history/cursor"),
        )
        assertEquals(partitions.getValue("recommend"), router.cachePartition(AccountRole.Recommend, "/rcmd"))
    }

    @Test
    fun inFlightRequestKeepsSnapshotBoundAtSendAfterAccountSwitch() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recorded.add(request)
                if (request.path == "/slow") {
                    arrived.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
                return jsonOk()
            }
        }

        val inFlight = async { api.getEnvelope(AccountRole.Main, "/slow") }
        yield()
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        store.setRole(AccountRole.Main, user(2002, "B"))
        release.countDown()

        assertTrue(inFlight.await() is ApiResult.Success)
        assertTrue(api.getEnvelope(AccountRole.Main, "/fast") is ApiResult.Success)
        val slowRequest = recorded.first { it.path == "/slow" }
        val fastRequest = recorded.first { it.path == "/fast" }
        assertTrue(slowRequest.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))
        assertTrue(fastRequest.getHeader("Cookie")!!.contains("SESSDATA=sess-B"))
    }

    @Test
    fun crossHostRedirectStripsCredentialsWhileAllowedRedirectKeepsThem() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        val sameHostRequests = CopyOnWriteArrayList<RecordedRequest>()
        val crossHostRequests = CopyOnWriteArrayList<RecordedRequest>()
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                sameHostRequests.add(request)
                return when (request.path) {
                    "/redirect-cross" -> MockResponse()
                        .setResponseCode(302)
                        .setHeader("Location", "http://127.0.0.1:${serverB.port}/final-cross")
                    "/redirect-same" -> MockResponse()
                        .setResponseCode(302)
                        .setHeader("Location", serverA.url("/final-same").toString())
                    else -> jsonOk()
                }
            }
        }
        serverB.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                crossHostRequests.add(request)
                return jsonOk()
            }
        }

        assertTrue(api.getEnvelope(AccountRole.Main, "/redirect-cross") is ApiResult.Success)
        val crossRequest = crossHostRequests.single()
        assertNull(crossRequest.getHeader("Cookie"))
        assertNull(crossRequest.getHeader("Authorization"))
        assertNull(crossRequest.getHeader("x-bili-mid"))
        assertNull(crossRequest.getHeader("Referer"))
        assertNull(crossRequest.getHeader("buvid"))
        assertEquals(NetworkHeaders.USER_AGENT, crossRequest.getHeader("User-Agent"))

        assertTrue(api.getEnvelope(AccountRole.Main, "/redirect-same") is ApiResult.Success)
        val sameFinal = sameHostRequests.first { it.path == "/final-same" }
        assertTrue(sameFinal.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))
        assertEquals("1001", sameFinal.getHeader("x-bili-mid"))
    }

    @Test
    fun redirectLoopIsBoundedAndFailsWithProtocolError() = runTest {
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(302).setHeader("Location", "/loop")
        }
        val result = api.getEnvelope(AccountRole.Main, "/loop")
        val failure = result as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, failure.layer)
        assertEquals("too-many-redirects", failure.diagnostic)
        assertTrue(serverA.requestCount <= 7)
    }

    @Test
    fun imageAndDownloadClientsUseIndependentCredentialFreePolicy() = runTest {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                recorded.add(request)
                return MockResponse().setResponseCode(200).setBody("ok")
            }
        }
        val base = Request.Builder()
            .header("Cookie", "SESSDATA=leak-cookie")
            .header("Authorization", "identify_v1 leak-token")
            .header("x-bili-mid", "1001")
            .header("buvid", "leak-buvid")
        val imageCode = clients.image.newCall(base.url(serverA.url("/img")).build()).execute().use { it.code }
        val downloadCode = clients.download.newCall(
            base.url(serverA.url("/video.mp4")).header("Range", "bytes=0-10").build(),
        ).execute().use { it.code }
        assertEquals(200, imageCode)
        assertEquals(200, downloadCode)

        val imageRequest = recorded.first { it.path == "/img" }
        listOf("Cookie", "Authorization", "x-bili-mid", "buvid").forEach {
            assertNull(imageRequest.getHeader(it))
        }
        assertTrue(imageRequest.getHeader("Accept")!!.startsWith("image/"))
        val downloadRequest = recorded.first { it.path == "/video.mp4" }
        listOf("Cookie", "Authorization", "x-bili-mid", "buvid").forEach {
            assertNull(downloadRequest.getHeader(it))
        }
        assertEquals("bytes=0-10", downloadRequest.getHeader("Range"))
        assertEquals("*/*", downloadRequest.getHeader("Accept"))
    }

    @Test
    fun readOnlyRequestRetriesWithBoundedBackoffAndHonorsRetryAfter() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        serverA.enqueue(MockResponse().setResponseCode(503))
        serverA.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "10"))
        serverA.enqueue(jsonOk())

        val result = api.getEnvelope(AccountRole.Main, "/retry")
        assertTrue(result is ApiResult.Success)
        assertEquals(3, serverA.requestCount)
        assertEquals(listOf(25L, 150L), delays.toList())
    }

    @Test
    fun readOnlyRetryLimitIsBoundedAndMapsFinalHttpFailure() = runTest {
        serverA.enqueue(MockResponse().setResponseCode(500))
        serverA.enqueue(MockResponse().setResponseCode(500))
        serverA.enqueue(MockResponse().setResponseCode(500))

        val result = api.getEnvelope(AccountRole.Main, "/always-fail")
        val failure = result as ApiResult.Failure
        assertEquals(FailureLayer.Http, failure.layer)
        assertEquals(500, failure.httpStatus)
        assertEquals("http-500", failure.error.diagnosticId)
        assertTrue(failure.error.retryable)
        assertEquals(3, serverA.requestCount)
        assertEquals(listOf(25L, 50L), delays.toList())
    }

    @Test
    fun writeRequestNeverRetriesAndChecksStatusWhenUncertain() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        serverA.enqueue(MockResponse().setResponseCode(500))
        var statusQueries = 0
        val outcome = api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/history/report",
            form = mapOf("aid" to "9007199254740993", "type" to "3"),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                statusQueries++
                WriteOutcome.Confirmed(Unit)
            },
        )
        assertEquals(WriteOutcome.Confirmed(Unit), outcome)
        assertEquals(1, serverA.requestCount)
        assertEquals(1, statusQueries)
        assertTrue(delays.isEmpty())

        val request = serverA.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/history/report", request.path)
        assertTrue(request.getHeader("Cookie")!!.contains("SESSDATA=sess-A"))
        assertEquals("aid=9007199254740993&type=3", request.body.readUtf8())
        assertFalse(request.path!!.contains("SESSDATA"))
        assertFalse(request.path!!.contains("access_key"))
        assertFalse(request.path!!.contains("mid="))
    }

    @Test
    fun writeBusinessRejectionAndSuccessAreConfirmedWithoutStatusQuery() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        var statusQueries = 0
        serverA.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":-400,"message":"请求错误","data":null}"""),
        )
        val rejected = api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/write",
            form = mapOf("x" to "1"),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                statusQueries++
                WriteOutcome.Confirmed(Unit)
            },
        )
        assertTrue(rejected is WriteOutcome.Rejected)
        assertEquals(FailureLayer.Business, (rejected as WriteOutcome.Rejected).layer)
        assertTrue(rejected.error is DomainError.BusinessRejected)
        assertEquals(0, statusQueries)
        assertEquals(1, serverA.requestCount)

        serverA.enqueue(jsonOk("null"))
        val confirmed = api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/write-ok",
            form = emptyMap(),
            parse = { envelope -> ApiResult.Success(envelope.code) },
            statusQuery = {
                statusQueries++
                WriteOutcome.Confirmed(-1)
            },
        )
        assertEquals(WriteOutcome.Confirmed(0), confirmed)
        assertEquals(0, statusQueries)
        assertEquals(2, serverA.requestCount)
    }

    @Test
    fun writeEmptyResponseAndTransportTimeoutBecomeUncertain() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        serverA.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val emptyOutcome = api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/write-empty",
            form = emptyMap(),
            parse = { ApiResult.Success(Unit) },
        )
        assertTrue(emptyOutcome is WriteOutcome.Uncertain)
        assertEquals("empty-write-response", (emptyOutcome as WriteOutcome.Uncertain).diagnosticId)
        assertEquals(1, serverA.requestCount)

        val shortClients = HttpClients(
            router = router,
            environment = environment(),
            timeouts = NetworkTimeouts(
                connectMillis = 500,
                readMillis = 120,
                writeMillis = 500,
                callTimeoutMillis = 800,
            ),
            retryPolicy = RetryPolicy(maxAttempts = 3, baseDelayMillis = 10, maxDelayMillis = 20),
            diagnostics = diagnostics,
            waiter = waiter,
        )
        val shortApi = ApiClient(shortClients)
        serverA.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        var statusChecked = 0
        val timeoutOutcome = shortApi.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/write-timeout",
            form = mapOf("aid" to "1"),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                statusChecked++
                WriteOutcome.Uncertain(DomainError.Timeout(), "write-status-pending")
            },
        )
        val uncertain = timeoutOutcome as WriteOutcome.Uncertain
        assertEquals("write-status-pending", uncertain.diagnosticId)
        assertEquals(1, statusChecked)
        assertEquals(2, serverA.requestCount) // only the empty write + one timeout write, no retry
        assertEquals(0, delays.size) // write never uses read-only backoff
    }

    @Test
    fun readTimeoutMapsToTimeoutAndIsRetriedWithinBounds() = runTest {
        val shortClients = HttpClients(
            router = router,
            environment = environment(),
            timeouts = NetworkTimeouts(connectMillis = 500, readMillis = 120, writeMillis = 500, callTimeoutMillis = 800),
            retryPolicy = RetryPolicy(maxAttempts = 1, baseDelayMillis = 10, maxDelayMillis = 20),
            diagnostics = diagnostics,
            waiter = waiter,
        )
        val shortApi = ApiClient(shortClients)
        serverA.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val result = shortApi.getEnvelope(AccountRole.Main, "/timeout")
        val failure = result as ApiResult.Failure
        assertEquals(FailureLayer.Transport, failure.layer)
        assertTrue(failure.error is DomainError.Timeout)
        assertEquals(1, serverA.requestCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun updatePolicyAppliesRetryAndRebuildsPoolWhenTransportChanges() = runTest {
        val initialClient = clients.api
        clients.updatePolicy(NetworkPolicy(proxyMode = ProxyMode.System, retryCount = 0, retryDelayMs = 10))
        assertSame(initialClient, clients.api)
        repeat(3) { serverA.enqueue(MockResponse().setResponseCode(500)) }
        val result = api.getEnvelope(AccountRole.Main, "/after-retry-policy")
        assertTrue(result is ApiResult.Failure)
        assertEquals(1, serverA.requestCount)

        clients.updatePolicy(
            NetworkPolicy(
                proxyMode = ProxyMode.System,
                retryCount = 0,
                retryDelayMs = 10,
                http2Enabled = true,
            ),
        )
        assertNotSame(initialClient, clients.api)
    }

    @Test
    fun errorLogsRedactHeadersCookiesAndSignedUrls() = runTest {
        store.setRole(AccountRole.Main, user(1001, "A"))
        repeat(3) { serverA.enqueue(MockResponse().setResponseCode(500)) }
        val result = api.getEnvelope(
            role = AccountRole.Main,
            path = "/signed",
            query = mapOf(
                "sign" to "top-secret-sign",
                "token" to "secret-token",
                "access_key" to "secret-access",
                "mid" to "1001",
            ),
        )
        assertTrue(result is ApiResult.Failure)
        assertTrue(diagnostics.entries.isNotEmpty())
        val logs = diagnostics.entries.joinToString("\n")
        listOf("top-secret-sign", "secret-token", "secret-access", "sess-A", "csrf-A", "access-A").forEach {
            assertFalse("secret leaked in log: $it\n$logs", logs.contains(it))
        }
        assertTrue(logs.contains("sign=[REDACTED]"))
        assertTrue(logs.contains("access_key=[REDACTED]"))
        assertTrue(logs.contains("Cookie=[REDACTED]"))
        assertTrue(logs.contains("error=http-500"))
    }

    @Test
    fun emptyAndNoContentResponsesUseEmptyResponseLayer() = runTest {
        serverA.enqueue(MockResponse().setResponseCode(204))
        val noContent = api.getEnvelope(AccountRole.Main, "/empty-204") as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, noContent.layer)
        assertEquals(204, noContent.httpStatus)
        assertEquals("empty-response", noContent.diagnostic)

        serverA.enqueue(MockResponse().setResponseCode(200).setBody(""))
        val blankBody = api.getEnvelope(AccountRole.Main, "/empty-200") as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, blankBody.layer)
        assertEquals(200, blankBody.httpStatus)
    }
}
