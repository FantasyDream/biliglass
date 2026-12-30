package dev.biliglass.data.playback

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableNormalizer
import dev.biliglass.playback.PlayableOutcome
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PlayUrlQualitySupplementTest {
    private fun normalize(raw: String, cid: Long = 42L, contentId: String = "BV1Supplement"): Playable {
        val outcome = PlayableNormalizer.fromPlayUrlResponse(
            rawJson = raw,
            contentId = contentId,
            cid = cid,
        )
        assertTrue("expected normalization success: $outcome", outcome is PlayableOutcome.Success)
        return (outcome as PlayableOutcome.Success).playable
    }

    private fun playUrlResponse(
        responseQuality: Int,
        trackIds: List<Int>,
        supportQualities: List<Int>,
        lastPlayCid: Long? = null,
    ): String {
        val support = supportQualities.joinToString(",") { """{"quality":$it,"format":"mp4"}""" }
        val videos = trackIds.joinToString(",") { id ->
            """{"id":$id,"base_url":"https://cdn.example/$id.m4s","bandwidth":${id * 100},"mime_type":"video/mp4","codecs":"avc1.640028","codecid":7}"""
        }
        val accept = supportQualities.joinToString(",")
        val lastCid = lastPlayCid?.let { ",\"last_play_cid\":$it" }.orEmpty()
        return "{\"code\":0,\"message\":\"OK\",\"data\":{\"quality\":$responseQuality," +
            "\"timelength\":60000$lastCid," +
            "\"support_formats\":[$support]," +
            "\"accept_quality\":[$accept]," +
            "\"dash\":{\"duration\":60,\"video\":[$videos]," +
            "\"audio\":[{\"id\":30280,\"base_url\":\"https://cdn.example/audio.m4s\",\"bandwidth\":192000," +
            "\"mime_type\":\"audio/mp4\",\"codecs\":\"mp4a.40.2\",\"codecid\":8}]}}}"
    }

    private fun createRepository(server: MockWebServer): PlayUrlRepository {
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
        return PlayUrlRepository(ApiClient(clients))
    }

    @Test
    fun piliPlusSupplementPicksHighestMissingBelowCurrentHighest() {
        assertEquals(
            112,
            PlayUrlQualitySupplement.missingVideoQualityBelowHighest(listOf(116, 112, 80, 64), setOf(116, 80)),
        )
        assertEquals(
            64,
            PlayUrlQualitySupplement.missingVideoQualityBelowHighest(listOf(80, 64, 32), setOf(80)),
        )
        assertNull(
            PlayUrlQualitySupplement.missingVideoQualityBelowHighest(listOf(116, 80), setOf(80)),
        )
        assertNull(
            PlayUrlQualitySupplement.missingVideoQualityBelowHighest(listOf(80, 64), emptySet()),
        )
    }

    @Test
    fun normalizerParsesSupportFormatsAndLastPlayCid() {
        val playable = normalize(playUrlResponse(80, listOf(80), listOf(80, 64, 32), lastPlayCid = 987654321L))
        assertEquals(listOf(80, 64, 32), playable.supportFormatQualities)
        assertEquals(987654321L, playable.lastPlayCid)
    }

    @Test
    fun mergeDeduplicatesVideoTracksAndKeepsOriginalAudio() {
        val original = normalize(playUrlResponse(80, listOf(80), listOf(80, 64)))
        val supplement = normalize(playUrlResponse(64, listOf(80, 64), listOf(80, 64)))
        val merged = PlayUrlQualitySupplement.mergeVideoTracks(original, supplement)
        assertEquals(listOf(80, 64), merged.videoTracks.map { it.qualityId })
        assertEquals(1, merged.audioTracks.size)
        assertEquals("https://cdn.example/audio.m4s", merged.audioTracks.single().primaryUrl)
        assertEquals(listOf(80, 64), merged.availableQualities)
    }

    @Test
    fun loadSupplementsMissingQualityAndMergesResponse() = runTest {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val qn = request.requestUrl?.queryParameter("qn")?.toIntOrNull() ?: 0
                val body = when (qn) {
                    80 -> playUrlResponse(80, listOf(80), listOf(80, 64, 32))
                    64 -> playUrlResponse(64, listOf(80, 64), listOf(80, 64, 32))
                    else -> playUrlResponse(qn, listOf(qn), listOf(80, 64, 32))
                }
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
        try {
            val repository = createRepository(server)
            val loaded = repository.load("BV1Supplement", 42L, preferredQuality = 80)
            assertTrue(loaded is ApiResult.Success)
            val merged = (loaded as ApiResult.Success).value
            assertEquals(listOf(80, 64), merged.videoTracks.map { it.qualityId })
            assertEquals(1, merged.audioTracks.size)
            assertEquals(listOf("80", "64"), requests.map { it.requestUrl?.queryParameter("qn") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun preloadSharesInFlightStartupLoadWithoutWaitingForSupplement() = runTest {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val qn = request.requestUrl?.queryParameter("qn")?.toIntOrNull() ?: 80
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBodyDelay(150, TimeUnit.MILLISECONDS)
                    .setBody(playUrlResponse(qn, listOf(80), listOf(80, 64, 32)))
            }
        }
        server.start()
        try {
            val repository = createRepository(server)
            val preload = async {
                repository.preload("BV1Preload", 42L, PlaybackSettings())
            }
            yield()
            val startup = async {
                repository.loadForStartup("BV1Preload", 42L, PlaybackSettings())
            }
            assertTrue(preload.await() is ApiResult.Success)
            val loaded = startup.await()
            assertTrue(loaded is ApiResult.Success)
            assertEquals(
                listOf(80),
                (loaded as ApiResult.Success).value.videoTracks.map { it.qualityId },
            )
            val cached = repository.loadForStartup("BV1Preload", 42L, PlaybackSettings())
            assertTrue(cached is ApiResult.Success)
            assertEquals(listOf("80"), requests.map { it.requestUrl?.queryParameter("qn") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun explicitSupplementFetchesMissingQualityAndMergesResponse() = runTest {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val qn = request.requestUrl?.queryParameter("qn")?.toIntOrNull() ?: 0
                val body = playUrlResponse(qn, listOf(80, qn), listOf(80, 64))
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
        try {
            val repository = createRepository(server)
            val original = normalize(playUrlResponse(80, listOf(80), listOf(80, 64)))
            val supplemented = repository.supplementVideoQualities(original, preferredQuality = 80)
            assertTrue(supplemented is ApiResult.Success)
            val merged = (supplemented as ApiResult.Success).value
            assertEquals(listOf(80, 64), merged.videoTracks.map { it.qualityId })
            assertEquals(listOf("64"), requests.map { it.requestUrl?.queryParameter("qn") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun loadFetchesPreferredQualityAboveCurrentHighestWhenAdvertised() = checkPreferredQuality(false)

    @Test
    fun startupKeepsPreferredQualityWhenAdvertised() = checkPreferredQuality(true)

    private fun checkPreferredQuality(startup: Boolean) = runTest {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val qn = request.requestUrl?.queryParameter("qn")?.toIntOrNull() ?: 0
                val body = if (requests.size == 1) {
                    playUrlResponse(64, listOf(64), listOf(80, 64))
                } else {
                    playUrlResponse(80, listOf(80, 64), listOf(80, 64))
                }
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
        try {
            val repository = createRepository(server)
            val loaded = if (startup) {
                repository.loadForStartup("BV1Supplement", 42L, PlaybackSettings())
            } else repository.load("BV1Supplement", 42L, preferredQuality = 80)
            val merged = (loaded as ApiResult.Success).value
            assertEquals(listOf(80, 64), merged.videoTracks.map { it.qualityId })
            assertEquals(listOf("80", "80"), requests.map { it.requestUrl?.queryParameter("qn") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun supplementFailureKeepsOriginalPlayableAndSkipsWhenNothingMissing() = runTest {
        val server = MockWebServer()
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                val qn = request.requestUrl?.queryParameter("qn")?.toIntOrNull() ?: 0
                if (qn == 64) return MockResponse().setResponseCode(500).setBody("""{"code":-500,"message":"boom"}""")
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                    .setBody(playUrlResponse(80, listOf(80), listOf(80, 64, 32)))
            }
        }
        server.start()
        try {
            val repository = createRepository(server)
            val loaded = repository.load("BV1Supplement", 42L, preferredQuality = 80)
            assertTrue(loaded is ApiResult.Success)
            assertEquals(listOf(80), (loaded as ApiResult.Success).value.videoTracks.map { it.qualityId })
            // 5xx is a read-only transient failure, so the bounded retry policy may retry it.
            assertEquals(listOf("80", "64", "64", "64"), requests.map { it.requestUrl?.queryParameter("qn") })
        } finally {
            server.shutdown()
        }

        val completeServer = MockWebServer()
        val completeRequests = mutableListOf<RecordedRequest>()
        completeServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                completeRequests.add(request)
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                    .setBody(playUrlResponse(80, listOf(80, 64, 32), listOf(80, 64, 32)))
            }
        }
        completeServer.start()
        try {
            val repository = createRepository(completeServer)
            val loaded = repository.load("BV1Supplement", 42L, preferredQuality = 80)
            assertTrue(loaded is ApiResult.Success)
            assertEquals(listOf(80, 64, 32), (loaded as ApiResult.Success).value.videoTracks.map { it.qualityId })
            assertEquals(1, completeRequests.size)
        } finally {
            completeServer.shutdown()
        }
    }
}
