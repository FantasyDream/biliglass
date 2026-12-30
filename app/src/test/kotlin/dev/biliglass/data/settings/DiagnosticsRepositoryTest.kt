package dev.biliglass.data.settings

import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.storage.LogLevel
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class DiagnosticsRepositoryTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun ringBufferRedactsHeadersBearerAndSignedQuery() {
        var now = 1_000L
        val repo = DiagnosticsRepository(maxEntries = 3, clock = { now })
        repo.info("net", "GET https://api.bilibili.com/x?SESSDATA=secret&w_rid=abc&foo=1")
        now += 1
        repo.warn("net", "Cookie: SESSDATA=abc; bili_jct=xyz Authorization: Bearer token.value")
        now += 1
        repo.error("archive", "password=plain api_key=123")
        now += 1
        repo.debug("ui", "fourth entry")
        val entries = repo.entries.value
        assertEquals(3, entries.size)
        assertEquals("fourth entry", entries.last().message)
        val allText = entries.joinToString("\n") { it.message }
        assertFalse(allText.contains("secret"))
        assertFalse(allText.contains("token.value"))
        assertFalse(allText.contains("SESSDATA=abc"))
        assertTrue(allText.contains("[REDACTED]") || allText.contains("人工脱敏"))
        assertTrue(DiagnosticRedactor.sanitize("GET https://x.test/a?token=abc&sign=def").contains("token=[REDACTED]"))
        val signed = DiagnosticRedactor.sanitize("GET https://x.test/a?w_rid=abc&password=plain&api_key=123")
        assertFalse(signed.contains("w_rid=abc"))
        assertFalse(signed.contains("plain"))
        assertFalse(signed.contains("123"))
        assertTrue(signed.contains("w_rid=[REDACTED]"))

        val custom = DiagnosticsRepository(maxEntries = 5, redactor = { "人工脱敏:${it.length}" })
        custom.log(LogLevel.Info, "demo", "secret-content")
        assertEquals("人工脱敏:14", custom.entries.value.single().message)
        custom.clear()
        assertTrue(custom.entries.value.isEmpty())
    }

    @Test
    fun speedAndVersionFormattingAreStable() {
        assertEquals("500 ms", SpeedFormat.latency(500))
        assertEquals("1.50 s", SpeedFormat.latency(1_500))
        assertEquals("2.00 MiB/s", SpeedFormat.throughput(2.0 * 1024 * 1024))
        assertEquals("1.5 KiB/s", SpeedFormat.throughput(1536.0))
        assertEquals("2.00 MiB", SpeedFormat.bytes(2L * 1024 * 1024))
        assertEquals(0, VersionComparator.compare("1.2.0", "v1.2"))
        assertTrue(VersionComparator.compare("1.2.0", "1.10.0") < 0)
        assertTrue(VersionComparator.compare("2.0.0-beta", "1.9.9") > 0)
    }

    @Test
    fun updateCheckerReadsGitHubReleaseAndNeverInstalls() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = NetworkEnvironment(
                apiBaseUrl = server.url("/"),
                webBaseUrl = server.url("/"),
                credentialHostSuffixes = emptySet(),
            ),
            retryPolicy = dev.biliglass.data.network.RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val checker = UpdateChecker(clients)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"tag_name":"v1.2.0","name":"BiliGlass 1.2","body":"修复与优化","html_url":"https://example.test/releases/v1.2.0",
                   "assets":[{"name":"biliglass.apk","browser_download_url":"https://example.test/biliglass.apk"}]}""",
            ),
        )
        val result = checker.check("1.0.0", server.url("/release").toString())
        assertTrue(result is UpdateCheckResult.Available)
        val available = result as UpdateCheckResult.Available
        assertEquals("v1.2.0", available.info.version)
        assertEquals("https://example.test/biliglass.apk", available.info.downloadUrl)
        assertTrue(server.takeRequest().path!!.startsWith("/release"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"version":"1.0.0"}"""))
        assertTrue(checker.check("1.0.0", server.url("/release").toString()) is UpdateCheckResult.UpToDate)
        assertTrue(checker.check("1.0.0", "") is UpdateCheckResult.Failed)
    }

    @Test
    fun speedTesterMeasuresLatencyAndRespectsByteLimit() = runTest {
        val clients = HttpClients(
            router = SessionRouter(AccountStore()),
            environment = NetworkEnvironment(
                apiBaseUrl = server.url("/"),
                webBaseUrl = server.url("/"),
                credentialHostSuffixes = emptySet(),
            ),
            retryPolicy = dev.biliglass.data.network.RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val tester = NetworkSpeedTester(clients)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("x".repeat(4096))
                .throttleBody(4096, 10, TimeUnit.MILLISECONDS),
        )
        var progressBytes = 0L
        val result = tester.test(server.url("/speed").toString(), byteLimit = 1024L) { progress ->
            progressBytes = progress.bytesRead
        }
        assertTrue(result is SpeedTestResult.Success)
        val success = result as SpeedTestResult.Success
        assertEquals(1024L, success.bytesRead)
        assertEquals(200, success.statusCode)
        assertTrue(success.bytesPerSecond > 0)
        assertTrue(progressBytes > 0)
        assertEquals("api", SpeedFormat.let { tester.endpoints.first().id })
    }
}
