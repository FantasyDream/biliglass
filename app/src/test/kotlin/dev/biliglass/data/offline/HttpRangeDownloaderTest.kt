package dev.biliglass.data.offline

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HttpRangeDownloaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: HttpRangeDownloader
    private val payload = ByteArray(10) { index -> (index + 1).toByte() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = HttpRangeDownloader(OkHttpClient.Builder().build())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun file(name: String = "media.bin"): File = File(temporaryFolder.root, name)

    private fun body(bytes: ByteArray) = Buffer().write(bytes)

    @Test
    fun resumesWithRangeIfRangeAndValidatesHash() = runBlocking {
        val destination = file()
        destination.writeBytes(payload.copyOfRange(0, 4))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setHeader("ETag", "\"etag-2\"")
                .setBody(body(payload.copyOfRange(4, 10))),
        )
        val progress = mutableListOf<Pair<Long, Long>>()
        val observedEtags = mutableListOf<String>()
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 10L,
                existingEtag = "\"etag-1\"",
            ),
            onEtag = { observedEtags.add(it) },
        ) { done, total -> progress.add(done to total) }

        val completed = outcome as RangeDownloadOutcome.Completed
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(10L, completed.result.bytesWritten)
        assertEquals(10L, completed.result.totalBytes)
        assertEquals(sha256Hex(payload), completed.result.sha256)
        assertEquals("\"etag-2\"", completed.result.etag)
        assertEquals(false, completed.result.restarted)
        assertTrue(progress.isNotEmpty())
        assertEquals(10L, progress.last().first)
        assertEquals(listOf("\"etag-2\""), observedEtags)
        val request = server.takeRequest()
        assertEquals("bytes=4-", request.getHeader("Range"))
        assertEquals("\"etag-1\"", request.getHeader("If-Range"))
    }

    @Test
    fun serverIgnoringRangeReturns200AndRebuildsFile() = runBlocking {
        val destination = file()
        destination.writeBytes(byteArrayOf(9, 9, 9, 9))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(payload)))
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = payload.size.toLong(),
            ),
        )
        val completed = outcome as RangeDownloadOutcome.Completed
        assertTrue(completed.result.restarted)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun unsatisfiedRangeRestartsFromZero() = runBlocking {
        val destination = file()
        destination.writeBytes(payload.copyOfRange(0, 4))
        server.enqueue(
            MockResponse()
                .setResponseCode(416)
                .setHeader("Content-Range", "bytes */10"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(payload)))
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 10L,
            ),
        )
        val completed = outcome as RangeDownloadOutcome.Completed
        assertTrue(completed.result.restarted)
        assertArrayEquals(payload, destination.readBytes())
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("bytes=4-", first.getHeader("Range"))
        assertNull(second.getHeader("Range"))
    }

    @Test
    fun unsatisfiedRangeWhenLocalFileIsCompletePublishesWithoutRedownload() = runBlocking {
        val destination = file()
        destination.writeBytes(payload)
        server.enqueue(
            MockResponse()
                .setResponseCode(416)
                .setHeader("Content-Range", "bytes */10"),
        )
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 10L,
            ),
        )
        val completed = outcome as RangeDownloadOutcome.Completed
        assertEquals(10L, completed.result.bytesWritten)
        assertEquals(sha256Hex(payload), completed.result.sha256)
        assertArrayEquals(payload, destination.readBytes())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun mismatchedContentRangeStartTriggersCleanRestart() = runBlocking {
        val destination = file()
        destination.writeBytes(payload.copyOfRange(0, 4))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 2-9/10")
                .setBody(body(payload.copyOfRange(2, 10))),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(payload)))
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 10L,
            ),
        )
        val completed = outcome as RangeDownloadOutcome.Completed
        assertTrue(completed.result.restarted)
        assertArrayEquals(payload, destination.readBytes())
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("bytes=4-", first.getHeader("Range"))
        assertNull(second.getHeader("Range"))
    }

    @Test
    fun forbiddenResponseIsReportedAsRetryableRemoteRejection() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = file(),
                expectedBytes = 10L,
            ),
        )
        val failure = outcome as RangeDownloadOutcome.Failure
        assertEquals(RangeFailureReason.RemoteRejected, failure.reason)
        assertEquals(403, failure.httpStatus)
        assertTrue(failure.retryable)
    }

    @Test
    fun diskSpaceFailureSkipsNetwork() = runBlocking {
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = file(),
                expectedBytes = 100L,
                diskSpaceChecker = DiskSpaceChecker { 0L },
            ),
        )
        val failure = outcome as RangeDownloadOutcome.Failure
        assertEquals(RangeFailureReason.DiskFull, failure.reason)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun responseContentLengthIsCheckedBeforeWritingWhenExpectedBytesUnknown() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(ByteArray(256) { it.toByte() })))
        val destination = file()
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 0L,
                diskSpaceChecker = DiskSpaceChecker { 128L },
            ),
        )
        val failure = outcome as RangeDownloadOutcome.Failure
        assertEquals(RangeFailureReason.DiskFull, failure.reason)
        assertEquals(1, server.requestCount)
        assertTrue(!destination.exists() || destination.length() == 0L)
    }

    @Test
    fun byteCountMismatchFailsIntegrity() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(byteArrayOf(1, 2, 3, 4, 5))))
        val destination = file()
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(server.url("/media.bin").toString()),
                destination = destination,
                expectedBytes = 10L,
            ),
        )
        val failure = outcome as RangeDownloadOutcome.Failure
        assertEquals(RangeFailureReason.SizeMismatch, failure.reason)
        assertEquals(5L, destination.length())
    }

    @Test
    fun fallsBackToNextUrlAfterRetryableHttpError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body(payload)))
        val outcome = downloader.download(
            RangeDownloadRequest(
                urls = listOf(
                    server.url("/first.bin").toString(),
                    server.url("/second.bin").toString(),
                ),
                destination = file(),
                expectedBytes = 10L,
            ),
        )
        val completed = outcome as RangeDownloadOutcome.Completed
        assertArrayEquals(payload, file().readBytes())
        assertEquals(10L, completed.result.totalBytes)
        assertEquals(2, server.requestCount)
    }
}
