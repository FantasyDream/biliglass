package dev.biliglass.data.playback

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkipReportTest {
    private val repository = SkipSegmentRepository(
        api = ApiClient(
            HttpClients(
                router = SessionRouter(AccountStore()),
                environment = NetworkEnvironment(
                    apiBaseUrl = "https://api.bilibili.com/".toHttpUrl(),
                    appBaseUrl = "https://app.bilibili.com/".toHttpUrl(),
                    webBaseUrl = "https://www.bilibili.com/".toHttpUrl(),
                    credentialHostSuffixes = emptySet(),
                    credentialHosts = setOf("bilibili.com"),
                ),
                waiter = BackoffWaiter { },
            ),
        ),
        cacheDir = File(System.getProperty("java.io.tmpdir"), "biliglass-sponsor-test"),
    )

    @Test
    fun reportRequiresConfiguredUserIdAndValidSegment() = runTest {
        val segment = SkipSegment(10_000L, 20_000L, "sponsor", "uuid-1")
        val unavailable = repository.report(
            bvid = "BV1Report",
            cid = 1L,
            videoDurationMs = 60_000L,
            segment = segment,
            userId = " ",
            reporter = FakeReporter(),
        )
        assertTrue(unavailable is SkipReportOutcome.Unavailable)
        val invalid = repository.report(
            bvid = "BV1Report",
            cid = 1L,
            videoDurationMs = 60_000L,
            segment = segment.copy(endMs = segment.startMs),
            userId = "hash-user",
            reporter = FakeReporter(),
        )
        assertTrue(invalid is SkipReportOutcome.Failed)
    }

    @Test
    fun reportDelegatesConfiguredReporterAndSurfacesOutcome() = runTest {
        val segment = SkipSegment(10_000L, 20_000L, "intro", "uuid-2")
        val fake = FakeReporter()
        val outcome = repository.report(
            bvid = "BV1Report",
            cid = 42L,
            videoDurationMs = 50_000L,
            segment = segment,
            userId = "hash-user",
            userAgent = "BiliGlassTest/1",
            reporter = fake,
        )
        assertTrue(outcome is SkipReportOutcome.Submitted)
        assertEquals("BV1Report", fake.bvid)
        assertEquals("hash-user", fake.userId)
        assertEquals(50_000L, fake.durationMs)
        assertEquals("BiliGlassTest/1", fake.userAgent)
    }

    @Test
    fun defaultVoteEndpointDerivesSiblingVotePath() {
        assertEquals(
            "https://sponsor.ajay.app/api/voteOnSponsorTime",
            defaultVoteEndpoint("https://sponsor.ajay.app/api/skipSegments"),
        )
        assertEquals(
            "https://mirror.example/api/voteOnSponsorTime",
            defaultVoteEndpoint("https://mirror.example/api/"),
        )
        assertEquals(
            "https://mirror.example/custom/voteOnSponsorTime",
            defaultVoteEndpoint("https://mirror.example/custom/other"),
        )
    }

    @Test
    fun voteValidatesInputsAndDelegatesToReporter() = runTest {
        val fake = FakeReporter()
        assertTrue(repository.vote(uuid = "  ", upvote = true, userId = "user-1", reporter = fake) is SkipReportOutcome.Failed)
        assertTrue(repository.vote(uuid = "uuid-9", upvote = true, userId = " ", reporter = fake) is SkipReportOutcome.Unavailable)

        val ok = repository.vote(uuid = " uuid-9 ", upvote = false, userId = " user-1 ", reporter = fake)
        assertTrue(ok is SkipReportOutcome.Submitted)
        assertEquals("uuid-9", fake.votedUuid)
        assertEquals(false, fake.votedUpvote)
        assertEquals("user-1", fake.votedUserId)
    }

    @Test
    fun httpReporterVoteMapsStatusCodesAndQueryParameters() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val reporter = HttpSponsorBlockReporter(
                endpoint = server.url("/api/skipSegments").toString(),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("OK"))
            server.enqueue(MockResponse().setResponseCode(400).setBody("bad"))
            server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
            server.enqueue(MockResponse().setResponseCode(404).setBody("missing"))
            server.enqueue(MockResponse().setResponseCode(409).setBody("dup"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("rate"))

            assertTrue(reporter.vote("seg-1", upvote = true, userId = "uid-abc") is SkipReportOutcome.Submitted)
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("/api/voteOnSponsorTime", req.requestUrl?.encodedPath)
            assertEquals("seg-1", req.requestUrl?.queryParameter("UUID"))
            assertEquals("1", req.requestUrl?.queryParameter("type"))
            assertEquals("uid-abc", req.requestUrl?.queryParameter("userID"))

            val codes = listOf(400, 403, 404, 409, 429)
            codes.forEach { _ ->
                val outcome = reporter.vote("seg-2", upvote = false, userId = "uid-abc")
                assertTrue(outcome is SkipReportOutcome.Failed)
            }
            val secondReq = server.takeRequest()
            assertEquals("0", secondReq.requestUrl?.queryParameter("type"))
        } finally {
            server.shutdown()
        }
    }

    private class FakeReporter : SponsorBlockReporter {
        var bvid: String? = null
        var userId: String? = null
        var durationMs: Long = 0L
        var userAgent: String? = null
        var votedUuid: String? = null
        var votedUpvote: Boolean? = null
        var votedUserId: String? = null

        override suspend fun submit(
            bvid: String,
            cid: Long,
            durationMs: Long,
            segment: SkipSegment,
            userId: String,
            userAgent: String,
        ): SkipReportOutcome {
            this.bvid = bvid
            this.userId = userId
            this.durationMs = durationMs
            this.userAgent = userAgent
            return SkipReportOutcome.Submitted(listOf(segment))
        }

        override suspend fun vote(uuid: String, upvote: Boolean, userId: String): SkipReportOutcome {
            this.votedUuid = uuid
            this.votedUpvote = upvote
            this.votedUserId = userId
            return SkipReportOutcome.Submitted(emptyList())
        }
    }
}
