package dev.biliglass.feature.video.player

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SeekPreviewThumbnailProviderTest {
    @Test
    fun parsesIndexAndMapsPiliPlusFramesToNonSquareSpriteGrid() {
        val data = Json.parseToJsonElement(
            """
            {
              "img_x_len": 2,
              "img_y_len": 2,
              "img_x_size": 160,
              "img_y_size": 90,
              "image": [
                "http://i0.hdslb.com/bfs/videoshot/a.webp",
                "//i1.hdslb.com/bfs/videoshot/b.webp"
              ],
              "index": [0, 5, 10, 15, 20, 25, 30, 35]
            }
            """.trimIndent(),
        ).jsonObject

        val index = parseVideoShotData(data) ?: error("index should parse")
        assertEquals("https://i0.hdslb.com/bfs/videoshot/a.webp", index.imageUrls[0])
        assertEquals("https://i1.hdslb.com/bfs/videoshot/b.webp", index.imageUrls[1])
        assertEquals(0, index.frameIndexAt(0L))
        assertEquals(0, index.frameIndexAt(9_999L))
        assertEquals(1, index.frameIndexAt(10_000L))
        assertEquals(2, index.frameIndexAt(15_000L))
        assertEquals(6, index.frameIndexAt(99_000L))

        val middle = index.frameAt(15_000L) ?: error("frame expected")
        assertEquals(0, middle.x)
        assertEquals(1, middle.y)
        assertEquals(160, middle.cellWidth)
        assertEquals(90, middle.cellHeight)
        assertEquals(320, middle.requiredSheetWidth)
        assertEquals(180, middle.requiredSheetHeight)

        val nextSheet = index.frameAt(35_000L) ?: error("frame expected")
        assertEquals(index.imageUrls[1], nextSheet.url)
        assertEquals(0, nextSheet.x)
        assertEquals(1, nextSheet.y)
    }

    @Test
    fun rejectsOversizedMetadataAndUnsafeImageUrls() {
        val oversized = Json.parseToJsonElement(
            """
            {
              "img_x_len": 21,
              "img_y_len": 1,
              "img_x_size": 160,
              "img_y_size": 90,
              "image": ["https://i0.hdslb.com/a.webp"],
              "index": [0]
            }
            """.trimIndent(),
        ).jsonObject
        assertNull(parseVideoShotData(oversized))

        val unsafe = Json.parseToJsonElement(
            """
            {
              "img_x_len": 2,
              "img_y_len": 2,
              "img_x_size": 160,
              "img_y_size": 90,
              "image": ["https://127.0.0.1/a.webp"],
              "index": [0]
            }
            """.trimIndent(),
        ).jsonObject
        assertNull(parseVideoShotData(unsafe))

        assertEquals(
            "https://i0.hdslb.com/a.webp",
            normalizeVideoShotImageUrl("http://i0.hdslb.com/a.webp"),
        )
        assertEquals(
            "https://i1.hdslb.com/b.png",
            normalizeVideoShotImageUrl("//i1.hdslb.com/b.png"),
        )
        assertNull(normalizeVideoShotImageUrl("https://evil.example/a.webp"))
        assertNull(normalizeVideoShotImageUrl("https://user@i0.hdslb.com/a.webp"))
        assertNull(normalizeVideoShotImageUrl("https://i0.hdslb.com:8443/a.webp"))
        assertNull(normalizeVideoShotImageUrl("http://i0.hdslb.com.evil.example/a.webp"))
    }

    @Test
    fun cachesIndexAndSpriteSheetAcrossSeekPositions() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var indexCalls = 0
        var sheetCalls = 0
        val transport = FakeTransport { url ->
            when (url.host) {
                "api.bilibili.com" -> {
                    indexCalls += 1
                    assertEquals("BV1xx411c7mD", url.queryParameter("bvid"))
                    assertEquals("42", url.queryParameter("cid"))
                    assertEquals("1", url.queryParameter("index"))
                    PreviewHttpResponse(200, "application/json", API_JSON.encodeToByteArray())
                }
                "i0.hdslb.com" -> {
                    sheetCalls += 1
                    PreviewHttpResponse(200, "image/webp", byteArrayOf(1, 2, 3))
                }
                else -> error("unexpected host ${url.host}")
            }
        }
        val provider = AndroidSeekPreviewThumbnailProvider(
            context = context,
            transport = transport,
            bitmapDecoder = { Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888) },
            localFrameDecoder = { _, _ -> null },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val first = provider.load(dashPlayable(), positionMs = 0L, bvid = "BV1xx411c7mD")
        val second = provider.load(dashPlayable(), positionMs = 15_000L, bvid = "BV1xx411c7mD")
        val legacyOverload = provider.load(dashPlayable(), positionMs = 10_000L)

        val firstBitmap = requireNotNull(first.bitmap)
        assertNotNull(second.bitmap)
        assertNotNull(legacyOverload.bitmap)
        assertEquals(160, firstBitmap.width)
        assertEquals(90, firstBitmap.height)
        assertEquals(1, indexCalls)
        assertEquals(1, sheetCalls)
        assertEquals(2, transport.requests.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancelledDragRequestCancelsInFlightTransportAndDoesNotCache() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val transport = object : PreviewHttpTransport {
            override suspend fun get(
                url: HttpUrl,
                headers: Map<String, String>,
                maxBytes: Int,
            ): PreviewHttpResponse {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }
        val provider = AndroidSeekPreviewThumbnailProvider(
            context = context,
            transport = transport,
            bitmapDecoder = { Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888) },
            localFrameDecoder = { _, _ -> null },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val job = launch {
            provider.load(dashPlayable(), positionMs = 0L, bvid = "BV1xx411c7mD")
        }
        runCurrent()
        assertTrue(started.isCompleted)
        job.cancelAndJoin()
        assertTrue(cancelled.isCompleted)
    }

    @Test
    fun keepsLocalKeyframeFallbackAndNeverCallsNetwork() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var localCalls = 0
        val transport = FakeTransport { error("network must not be used") }
        val provider = AndroidSeekPreviewThumbnailProvider(
            context = context,
            transport = transport,
            bitmapDecoder = { null },
            localFrameDecoder = { _, _ ->
                localCalls += 1
                Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val result = provider.load(localPlayable(), positionMs = 1_500L)

        val bitmap = requireNotNull(result.bitmap)
        assertEquals(1, localCalls)
        assertTrue(transport.requests.isEmpty())
        assertEquals(180, bitmap.width)
        assertEquals(135, bitmap.height)
    }

    @Test
    fun indexCacheExpiresAndDashWithoutValidBvidRejectsBeforeNetwork() = runTest {
        var now = 0L
        val cache = VideoShotIndexCache(
            maxEntries = 1,
            ttlMillis = 100L,
            clockMillis = { now },
        )
        val index = parseVideoShotData(Json.parseToJsonElement(API_DATA).jsonObject)!!
        cache.put("first", index)
        assertEquals(index, cache.get("first"))
        now = 100L
        assertNull(cache.get("first"))

        val transport = FakeTransport { error("network must not be used") }
        val provider = AndroidSeekPreviewThumbnailProvider(
            context = ApplicationProvider.getApplicationContext(),
            transport = transport,
            bitmapDecoder = { null },
            localFrameDecoder = { _, _ -> null },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        val invalid = dashPlayable().copy(contentId = "av170001")
        val result = provider.load(invalid, positionMs = 0L, bvid = null)
        assertNull(result.bitmap)
        assertNotNull(result.reason)
        assertFalse(transport.requests.isNotEmpty())
    }

    private fun dashPlayable(): Playable = playable(MediaSourceKind.Dash, "https://example.bilibili.com/video.mpd")

    private fun localPlayable(): Playable = playable(MediaSourceKind.LocalFile, "file:///tmp/sample.mp4")

    private fun playable(sourceKind: MediaSourceKind, url: String): Playable = Playable(
        contentId = "BV1xx411c7mD",
        cid = 42L,
        sourceKind = sourceKind,
        tracks = listOf(
            MediaTrack(
                kind = TrackKind.Video,
                sourceKind = sourceKind,
                codec = MediaCodec.Avc,
                mimeType = "video/mp4",
                urls = listOf(url),
                width = 1920,
                height = 1080,
            ),
        ),
        timeBase = MediaTimeBase(durationMs = 60_000L),
    )

    private class FakeTransport(
        private val responder: suspend (HttpUrl) -> PreviewHttpResponse,
    ) : PreviewHttpTransport {
        val requests = mutableListOf<HttpUrl>()

        override suspend fun get(
            url: HttpUrl,
            headers: Map<String, String>,
            maxBytes: Int,
        ): PreviewHttpResponse {
            requests += url
            return responder(url)
        }
    }

    private companion object {
        const val API_DATA =
            """{"img_x_len":2,"img_y_len":2,"img_x_size":160,"img_y_size":90,""" +
                """"image":["https://i0.hdslb.com/bfs/videoshot/a.webp"],""" +
                """"index":[0,5,10,15]}"""
        const val API_JSON = """{"code":0,"data":$API_DATA}"""
    }
}
