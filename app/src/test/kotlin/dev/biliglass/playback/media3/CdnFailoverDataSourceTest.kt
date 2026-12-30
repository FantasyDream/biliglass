package dev.biliglass.playback.media3

import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.assertFailsWith
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CdnFailoverDataSourceTest {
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
    fun expiredDashUrlsReturnToOwnerAfterAlternatesButServerFailuresRemainRetryable() {
        val primary = server.url("/primary").toString()
        val backup = server.url("/backup").toString()
        val spec = DataSpec.Builder().setUri(primary).build()
        val policy = DashLoadErrorPolicy()
        for (status in listOf(403, 410, 503)) {
            server.enqueue(MockResponse().setResponseCode(status))
            server.enqueue(MockResponse().setResponseCode(status))
            val source = newSource(mapOf(primary to listOf(primary, backup)))
            val error = try {
                assertFailsWith<IOException> { source.open(spec) }
            } finally {
                source.close()
            }
            val info = LoadErrorHandlingPolicy.LoadErrorInfo(
                LoadEventInfo(1L, spec, 0L), MediaLoadData(C.DATA_TYPE_MEDIA), error, 2,
            )
            val delay = policy.getRetryDelayMsFor(info)
            if (status == 503) assertEquals(true, delay >= 0L) else assertEquals(C.TIME_UNSET, delay)
        }
        assertEquals(6, server.requestCount)
    }

    @Test
    fun resumesInterruptedReadAtDeliveredOffsetOnNextCandidate() {
        val payload = ByteArray(64) { it.toByte() }
        val primary = server.url("/video.m4s?cdn=primary").toString()
        val backup = server.url("/video.m4s?cdn=backup").toString()
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(payload))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        server.enqueue(rangeResponse(payload, start = 32))

        val source = newSource(
            mapOf(primary to listOf(primary, backup)),
        )
        val spec = DataSpec.Builder()
            .setUri(primary)
            .setLength(payload.size.toLong())
            .build()
        try {
            source.open(spec)
            val actual = readAll(source)

            assertArrayEquals(payload, actual)
            assertEquals(2, server.requestCount)
            val first = server.takeRequest()
            val resumed = server.takeRequest()
            assertEquals("primary", first.requestUrl?.queryParameter("cdn"))
            assertEquals("backup", resumed.requestUrl?.queryParameter("cdn"))
            assertEquals("bytes=32-63", resumed.getHeader("Range"))
        } finally {
            source.close()
        }
    }

    @Test
    fun differentQueryResourceDoesNotReuseMappedBackupCandidates() {
        val payload = ByteArray(64) { it.toByte() }
        val mappedPrimary = server.url("/video.m4s?part=1").toString()
        val backup = server.url("/video.m4s?cdn=backup").toString()
        val requested = server.url("/video.m4s?part=2").toString()
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(payload))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val source = newSource(
            mapOf(mappedPrimary to listOf(mappedPrimary, backup)),
        )
        val spec = DataSpec.Builder()
            .setUri(requested)
            .setLength(payload.size.toLong())
            .build()
        try {
            source.open(spec)
            assertFailsWith<IOException> { readAll(source) }

            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals("2", request.requestUrl?.queryParameter("part"))
            assertNull(request.requestUrl?.queryParameter("cdn"))
        } finally {
            source.close()
        }
    }

    @Test
    fun duplicateCandidatesAreEachAttemptedOnceBeforeBoundedFailure() {
        val payload = ByteArray(64) { it.toByte() }
        val primary = server.url("/video.m4s?cdn=primary").toString()
        val backup = server.url("/video.m4s?cdn=backup").toString()
        server.enqueue(
            MockResponse()
                .setBody(Buffer().write(payload))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 32-63/64")
                .setBody(Buffer().write(payload, 32, 32))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val source = newSource(
            mapOf(primary to listOf(primary, primary, backup, backup)),
        )
        val spec = DataSpec.Builder()
            .setUri(primary)
            .setLength(payload.size.toLong())
            .build()
        try {
            source.open(spec)
            assertFailsWith<IOException> { readAll(source) }

            assertEquals(2, server.requestCount)
            assertEquals(
                listOf("primary", "backup"),
                listOf(server.takeRequest(), server.takeRequest()).map {
                    it.requestUrl?.queryParameter("cdn")
                },
            )
        } finally {
            source.close()
        }
    }

    private fun newSource(candidates: Map<String, List<String>>): DataSource =
        CdnFailoverDataSourceFactory(
            context = ApplicationProvider.getApplicationContext<Context>(),
            headers = emptyMap(),
            candidatesByPrimary = candidates,
        ).createDataSource()

    private fun rangeResponse(payload: ByteArray, start: Int): MockResponse {
        val length = payload.size - start
        return MockResponse()
            .setResponseCode(206)
            .setHeader("Content-Range", "bytes $start-${payload.lastIndex}/${payload.size}")
            .setBody(Buffer().write(payload, start, length))
    }

    private fun readAll(source: DataSource): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            if (read > 0) output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
