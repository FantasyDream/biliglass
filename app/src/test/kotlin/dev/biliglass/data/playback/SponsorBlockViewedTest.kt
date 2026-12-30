package dev.biliglass.data.playback

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SponsorBlockViewedTest {
    private fun repository(): SkipSegmentRepository {
        val environment = NetworkEnvironment(
            apiBaseUrl = "https://api.bilibili.com/".toHttpUrl(),
            appBaseUrl = "https://app.bilibili.com/".toHttpUrl(),
            webBaseUrl = "https://www.bilibili.com/".toHttpUrl(),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("bilibili.com"),
        )
        return SkipSegmentRepository(
            api = ApiClient(
                HttpClients(
                    router = SessionRouter(AccountStore()),
                    environment = environment,
                    waiter = BackoffWaiter { },
                ),
            ),
            cacheDir = File(System.getProperty("java.io.tmpdir"), "biliglass-sponsor-viewed-test"),
        )
    }

    private class ViewedReporter(
        private val outcome: SkipReportOutcome = SkipReportOutcome.Submitted(emptyList()),
        private val throwError: Boolean = false,
    ) : SponsorBlockReporter {
        val viewed = mutableListOf<String>()

        override suspend fun submit(
            bvid: String,
            cid: Long,
            durationMs: Long,
            segment: SkipSegment,
            userId: String,
            userAgent: String,
        ): SkipReportOutcome = SkipReportOutcome.Submitted(listOf(segment))

        override suspend fun markViewed(uuid: String): SkipReportOutcome {
            if (throwError) throw IllegalStateException("boom")
            viewed.add(uuid)
            return outcome
        }
    }

    @Test
    fun markViewedDelegatesTrimmedUuidAndHandlesEmptyOrThrownErrors() = runTest {
        val repo = repository()
        assertTrue(repo.markViewed("  ") is SkipReportOutcome.Failed)

        val fake = ViewedReporter()
        val submitted = repo.markViewed("  uuid-123  ", reporter = fake)
        assertTrue(submitted is SkipReportOutcome.Submitted)
        assertEquals(listOf("uuid-123"), fake.viewed)

        val failed = ViewedReporter(outcome = SkipReportOutcome.Failed("rate limited"))
        assertTrue(repo.markViewed("uuid-456", reporter = failed) is SkipReportOutcome.Failed)

        val thrown = ViewedReporter(throwError = true)
        val safe = repo.markViewed("uuid-789", reporter = thrown)
        assertTrue(safe is SkipReportOutcome.Failed)
    }

    @Test
    fun viewedTrackerReportsEachSegmentOncePerSession() {
        val tracker = SponsorBlockViewedTracker()
        assertFalse(tracker.claim("BV1", 100L, " "))
        assertTrue(tracker.claim("BV1", 100L, "uuid-1"))
        assertFalse(tracker.claim("BV1", 100L, "uuid-1"))
        assertTrue(tracker.claim("BV1", 101L, "uuid-1"))
        assertTrue(tracker.claim("BV2", 100L, "uuid-1"))
        assertTrue(tracker.claim("BV1", 100L, "uuid-2"))
        tracker.reset()
        assertTrue(tracker.claim("BV1", 100L, "uuid-1"))
    }

    @Test
    fun httpViewedReporterPostsPiliPlusPayloadAndToleratesErrorStatuses() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val reporter = HttpSponsorBlockReporter(
                endpoint = server.url("/api/skipSegments").toString(),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
            val ok = reporter.markViewed("uuid-abc")
            assertTrue(ok is SkipReportOutcome.Submitted)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api/viewedVideoSponsorTime", request.requestUrl?.encodedPath)
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/json"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("uuid-abc", body["UUID"]?.jsonPrimitive?.content)
            assertFalse(body.containsKey("userID"))

            for (code in listOf(403, 404, 409, 429, 500)) {
                server.enqueue(MockResponse().setResponseCode(code).setBody("error"))
                val outcome = reporter.markViewed("uuid-$code")
                assertTrue("expected failure for HTTP $code", outcome is SkipReportOutcome.Failed)
            }
        } finally {
            server.shutdown()
        }
    }
}
