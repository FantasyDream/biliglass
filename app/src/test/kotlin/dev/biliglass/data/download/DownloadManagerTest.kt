package dev.biliglass.data.download

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.data.offline.HttpRangeDownloader
import dev.biliglass.data.offline.OfflineDownloadIdentity
import dev.biliglass.data.offline.OfflineDownloadRequest
import dev.biliglass.data.offline.OfflineDownloadSidecar
import dev.biliglass.data.offline.OfflinePaths
import dev.biliglass.data.offline.OfflineTrackSource
import dev.biliglass.data.offline.sha256Hex
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.createMemoryDatabase
import dev.biliglass.data.video.Chapter
import dev.biliglass.data.video.VideoExtras
import dev.biliglass.data.video.ViewPoint
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class DownloadManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: BiliDatabase
    private lateinit var store: DownloadLocalStore
    private lateinit var manifestStore: DownloadManifestStore
    private lateinit var mediaRoot: File
    private lateinit var server: MockWebServer
    private lateinit var manager: DownloadManager
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val payload = ByteArray(16) { index -> (index + 3).toByte() }

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = DownloadLocalStore(database)
        mediaRoot = temporaryFolder.newFolder("media")
        manifestStore = DownloadManifestStore(
            mediaRoot = mediaRoot,
            manifestDir = temporaryFolder.newFolder("manifests"),
        )
        server = MockWebServer()
        server.start()
        val downloader = HttpRangeDownloader(OkHttpClient.Builder().build())
        manager = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = downloader,
            ownerProvider = { "user:1" },
        )
    }

    @After
    fun tearDown() {
        manager.close()
        server.shutdown()
        database.close()
    }

    private fun request(owner: String = "user:1"): OfflineDownloadRequest = OfflineDownloadRequest(
        owner = owner,
        contentKind = "video",
        contentId = "BV1TEST",
        cid = 42L,
        page = 1,
        title = "测试视频",
        viewPoints = listOf(dev.biliglass.data.video.ViewPoint(0, 9000, "开篇", 2)),
        chapters = listOf(dev.biliglass.data.video.Chapter(9000, 12000, "片尾")),
        partTitle = "P1",
        durationMs = 12_000L,
        selectedVideoQuality = 80,
        videoCodec = "avc1.640028",
        tracks = listOf(
            OfflineTrackSource(
                trackId = "video-80",
                kind = DownloadTrackKind.Video.stableKey,
                url = server.url("/video.m4s").toString(),
                expectedBytes = payload.size.toLong(),
                qualityId = 80,
                codec = "avc1.640028",
                mimeType = "video/mp4",
                width = 1280,
                height = 720,
            ),
        ),
    )

    private fun fullResponse(): MockResponse =
        MockResponse().setResponseCode(200).setBody(Buffer().write(payload))

    private suspend fun awaitState(taskId: String, state: DownloadTaskState): DownloadListItem =
        withTimeout(10_000L) {
            manager.items.first { list ->
                list.any { it.taskId == taskId && it.task.state == state }
            }.first { it.taskId == taskId }
        }

    @Test
    fun enqueueIsSingleFlightAndPublishesManifestAtomically() = runBlocking {
        server.enqueue(fullResponse())
        val downloadRequest = request()
        val first = manager.enqueue(downloadRequest)
        assertTrue(first is DownloadEnqueueResult.Enqueued)
        val taskId = (first as DownloadEnqueueResult.Enqueued).taskId

        val second = manager.enqueue(downloadRequest)
        assertTrue(second is DownloadEnqueueResult.Existing)
        assertEquals(taskId, (second as DownloadEnqueueResult.Existing).taskId)

        val completed = awaitState(taskId, DownloadTaskState.Completed)
        assertTrue(completed.downloadedBytes == payload.size.toLong())
        assertEquals(payload.size.toLong(), completed.totalBytes)

        val manifest = manifestStore.load(taskId)
        assertNotNull(manifest)
        val savedManifest = manifest!!
        assertEquals(downloadRequest.viewPoints, savedManifest.viewPoints)
        assertEquals(downloadRequest.chapters, savedManifest.chapters)
        val track = savedManifest.videoTrack
        assertNotNull(track)
        val savedTrack = track!!
        assertEquals(payload.size.toLong(), savedTrack.bytes)
        assertEquals(sha256Hex(payload), savedTrack.sha256)
        assertEquals("P1", savedManifest.partTitle)
        assertEquals(80, savedManifest.selectedVideoQuality)
        val published = File(mediaRoot, savedTrack.relativePath)
        assertTrue(published.isFile)
        assertArrayEquals(payload, published.readBytes())
        assertFalse(File(mediaRoot, "temp/$taskId").exists())
        assertNull(manifestStore.loadSidecar(taskId))
        assertEquals(DownloadTaskState.Completed, store.tasks("user:1").single().state)

        val recorded = server.takeRequest()
        assertTrue(recorded.path.orEmpty().startsWith("/video.m4s"))
        assertNull(recorded.getHeader("Range"))

        assertTrue(manager.delete(taskId))
        assertNull(manifestStore.loadSync(taskId))
        assertFalse(published.exists())
        assertTrue(manager.items.value.none { it.taskId == taskId })
    }

    @Test
    fun resumesPreExistingTempFileWithRangeAndValidatesFinalHash() = runBlocking {
        val downloadRequest = request()
        val taskId = OfflineDownloadIdentity.taskIdFor(downloadRequest)
        val source = downloadRequest.tracks.single()
        val tempDir = File(mediaRoot, "temp/$taskId").apply { mkdirs() }
        val partial = File(tempDir, OfflinePaths.fileNameFor(source))
        partial.writeBytes(payload.copyOfRange(0, 6))

        val remainder = payload.copyOfRange(6, payload.size)
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 6-15/16")
                .setBody(Buffer().write(remainder)),
        )

        val result = manager.enqueue(downloadRequest)
        assertTrue(result is DownloadEnqueueResult.Enqueued)
        assertEquals(taskId, (result as DownloadEnqueueResult.Enqueued).taskId)
        val completed = awaitState(taskId, DownloadTaskState.Completed)
        assertEquals(payload.size.toLong(), completed.totalBytes)

        val recorded = server.takeRequest()
        assertEquals("bytes=6-", recorded.getHeader("Range"))
        val published = manifestStore.resolveMedia(manifestStore.loadSync(taskId)!!.tracks.single().relativePath)
        assertNotNull(published)
        assertArrayEquals(payload, published!!.readBytes())
        assertFalse(partial.exists())
    }

    @Test
    fun failedTaskRetainsReasonAndRetryCompletes() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        val downloadRequest = request()
        val enqueued = manager.enqueue(downloadRequest) as DownloadEnqueueResult.Enqueued
        val taskId = enqueued.taskId

        val failed = awaitState(taskId, DownloadTaskState.Failed)
        assertEquals(DownloadFailureReason.Forbidden, failed.failureReason)
        assertTrue(failed.failureMessage?.isNotBlank() == true)
        assertNotNull(manifestStore.loadSidecarSync(taskId))
        assertNull(manifestStore.loadSync(taskId))

        server.enqueue(fullResponse())
        assertTrue(manager.retry(taskId))
        val completed = awaitState(taskId, DownloadTaskState.Completed)
        assertEquals(payload.size.toLong(), completed.totalBytes)
        assertNotNull(manifestStore.loadSync(taskId))
        assertNull(manifestStore.loadSidecarSync(taskId))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun interruptedDownloadPersistsEtagAndResumesWithIfRange() = runBlocking {
        val partial = payload.copyOfRange(0, 6)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"etag-1\"")
                .setBody(Buffer().write(partial)),
        )
        val downloadRequest = request()
        val taskId = (manager.enqueue(downloadRequest) as DownloadEnqueueResult.Enqueued).taskId
        val failed = awaitState(taskId, DownloadTaskState.Failed)
        assertEquals(DownloadFailureReason.Integrity, failed.failureReason)
        assertEquals(6L, failed.downloadedBytes)

        val remainder = payload.copyOfRange(6, payload.size)
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 6-15/16")
                .setHeader("ETag", "\"etag-2\"")
                .setBody(Buffer().write(remainder)),
        )
        assertTrue(manager.retry(taskId))
        awaitState(taskId, DownloadTaskState.Completed)

        val first = server.takeRequest()
        assertNull(first.getHeader("Range"))
        val second = server.takeRequest()
        assertEquals("bytes=6-", second.getHeader("Range"))
        assertEquals("\"etag-1\"", second.getHeader("If-Range"))
        val manifest = manifestStore.loadSync(taskId)
        assertNotNull(manifest)
        assertEquals(sha256Hex(payload), manifest!!.videoTrack?.sha256)
    }

    @Test
    fun processRestartRecoversQueuedTaskAndResumesPartialFile() = runBlocking {
        val downloadRequest = request()
        val taskId = OfflineDownloadIdentity.taskIdFor(downloadRequest)
        val source = downloadRequest.tracks.single()
        val tempRel = "temp/$taskId/${OfflinePaths.fileNameFor(source)}"
        val finalRel = "completed/video/BV1TEST/$taskId/${OfflinePaths.fileNameFor(source)}"
        val tempFile = File(mediaRoot, tempRel).apply {
            parentFile?.mkdirs()
            writeBytes(payload.copyOfRange(0, 6))
        }
        assertTrue(tempFile.isFile)
        store.saveTask(
            id = taskId,
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1TEST",
            title = "重启恢复",
            state = DownloadTaskState.Queued,
        )
        store.saveTrack(
            taskId = taskId,
            trackId = source.trackId,
            kind = DownloadTrackKind.Video,
            tempRelativePath = tempRel,
            finalRelativePath = null,
            expectedBytes = payload.size.toLong(),
            downloadedBytes = 6L,
            state = DownloadTrackState.Downloading,
        )
        manifestStore.saveSidecar(
            OfflineDownloadSidecar(
                taskId = taskId,
                owner = "user:1",
                request = downloadRequest,
                tracks = listOf(
                    dev.biliglass.data.offline.OfflineTrackRuntime(
                        trackId = source.trackId,
                        tempRelativePath = tempRel,
                        finalRelativePath = finalRel,
                        downloadedBytes = 6L,
                    ),
                ),
                updatedAt = 1L,
            ),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 6-15/16")
                .setBody(Buffer().write(payload.copyOfRange(6, payload.size))),
        )
        val restarted = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = HttpRangeDownloader(OkHttpClient.Builder().build()),
            ownerProvider = { "user:1" },
        )
        try {
            restarted.recover()
            val completed = withTimeout(10_000L) {
                restarted.items.first { list ->
                    list.any { it.taskId == taskId && it.state == DownloadTaskState.Completed }
                }.first { it.taskId == taskId }
            }
            assertEquals(payload.size.toLong(), completed.totalBytes)
            assertEquals("bytes=6-", server.takeRequest().getHeader("Range"))
            val manifest = manifestStore.loadSync(taskId)
            assertNotNull(manifest)
            assertEquals(sha256Hex(payload), manifest!!.videoTrack?.sha256)
        } finally {
            restarted.close()
        }
    }

    @Test
    fun recoveryRollsBackInterruptedPublishBeforeRebuildingManifest() = runBlocking {
        val downloadRequest = request()
        val taskId = OfflineDownloadIdentity.taskIdFor(downloadRequest)
        val source = downloadRequest.tracks.single()
        val tempRel = "temp/$taskId/${OfflinePaths.fileNameFor(source)}"
        val finalRel = "completed/video/BV1TEST/$taskId/${OfflinePaths.fileNameFor(source)}"
        val finalFile = File(mediaRoot, finalRel).apply {
            parentFile?.mkdirs()
            writeBytes(payload)
        }
        assertTrue(finalFile.isFile)
        assertFalse(File(mediaRoot, tempRel).exists())
        store.saveTask(
            id = taskId,
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1TEST",
            title = "中断发布恢复",
            state = DownloadTaskState.Downloading,
        )
        store.saveTrack(
            taskId = taskId,
            trackId = source.trackId,
            kind = DownloadTrackKind.Video,
            tempRelativePath = tempRel,
            finalRelativePath = null,
            expectedBytes = payload.size.toLong(),
            downloadedBytes = payload.size.toLong(),
            state = DownloadTrackState.Downloading,
        )
        manifestStore.saveSidecar(
            OfflineDownloadSidecar(
                taskId = taskId,
                owner = "user:1",
                request = downloadRequest,
                tracks = listOf(
                    dev.biliglass.data.offline.OfflineTrackRuntime(
                        trackId = source.trackId,
                        tempRelativePath = tempRel,
                        finalRelativePath = finalRel,
                        totalBytes = payload.size.toLong(),
                        downloadedBytes = payload.size.toLong(),
                        completed = true,
                    ),
                ),
                updatedAt = 1L,
            ),
        )
        val restarted = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = HttpRangeDownloader(OkHttpClient.Builder().build()),
            ownerProvider = { "user:1" },
        )
        try {
            restarted.recover()
            withTimeout(10_000L) {
                restarted.items.first { list ->
                    list.any { it.taskId == taskId && it.state == DownloadTaskState.Completed }
                }
            }
            val manifest = manifestStore.loadSync(taskId)
            assertNotNull(manifest)
            assertEquals(sha256Hex(payload), manifest!!.videoTrack?.sha256)
            val published = manifestStore.resolveMedia(manifest.videoTrack!!.relativePath)
            assertNotNull(published)
            assertArrayEquals(payload, published!!.readBytes())
            assertNull(manifestStore.loadSidecarSync(taskId))
        } finally {
            restarted.close()
        }
    }

    @Test
    fun plannerEnqueuesSelectedPagesAndRejectsUnavailablePlayurl() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = fullResponse()
        }
        val basePlayable = Playable(
            contentId = "BV1PLAN",
            cid = 100L,
            sourceKind = MediaSourceKind.Dash,
            tracks = listOf(
                MediaTrack(
                    kind = TrackKind.Video,
                    sourceKind = MediaSourceKind.Dash,
                    codec = MediaCodec.Avc,
                    mimeType = "video/mp4",
                    urls = listOf(server.url("/video.m4s").toString()),
                    qualityId = 80,
                ),
            ),
            timeBase = MediaTimeBase(durationMs = 60_000L),
        )
        val loaderCalls = mutableListOf<Pair<String, Long>>()
        val planner = OfflineDownloadPlanner(
            manager = manager,
            role = AccountRole.Video,
            playLoader = { bvid, cid, _, _ ->
                loaderCalls.add(bvid to cid)
                if (bvid != "BV1PLAN" || cid == 400L) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure("取流失败", "test-playurl"),
                        layer = FailureLayer.Protocol,
                        diagnostic = "test-playurl",
                    )
                } else {
                    ApiResult.Success(basePlayable.copy(cid = cid))
                }
            },
        )

        val result = planner.enqueuePages(
            owner = "user:1",
            bvid = "BV1PLAN",
            title = "多 P 视频",
            pages = listOf(
                OfflineSelectedPage(page = 2, cid = 200L, partTitle = "P2"),
                OfflineSelectedPage(page = 1, cid = 100L, partTitle = "P1"),
                OfflineSelectedPage(page = 3, cid = 0L, partTitle = "无效"),
                OfflineSelectedPage(page = 4, cid = 400L, partTitle = "失败"),
            ),
            options = OfflineDownloadOptions(includeSubtitles = false, includeDanmaku = false),
        )
        assertEquals(listOf(1, 2, 3, 4), result.results.map { it.page })
        assertEquals(2, result.enqueuedCount)
        assertEquals(2, result.rejectedCount)
        assertEquals("多 P 视频 - P1", result.results[0].title)
        assertTrue(result.results[0].result is DownloadEnqueueResult.Enqueued)
        assertTrue(result.results[1].result is DownloadEnqueueResult.Enqueued)
        assertTrue(result.results[2].result is DownloadEnqueueResult.Rejected)
        assertTrue(result.results[3].result is DownloadEnqueueResult.Rejected)
        assertTrue((result.results[3].result as DownloadEnqueueResult.Rejected).message.contains("取流失败"))
        assertEquals(listOf("BV1PLAN" to 100L, "BV1PLAN" to 200L, "BV1PLAN" to 400L), loaderCalls)

        withTimeout(10_000L) {
            manager.items.first { list ->
                list.count { it.task.state == DownloadTaskState.Completed } >= 2
            }
        }
        val manifests = manifestStore.listSync().filter { it.contentId == "BV1PLAN" }
        assertEquals(setOf(1, 2), manifests.map { it.page }.toSet())
        assertEquals("P1", manifests.first { it.page == 1 }.partTitle)
        assertEquals("P2", manifests.first { it.page == 2 }.partTitle)
        assertTrue(manifests.all { it.tracks.none { track -> track.kind == DownloadTrackKind.Danmaku.stableKey } })
    }

    @Test
    fun plannerBackfillsPerPartMetadataAndMetadataFailureDoesNotBlockDownload() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = fullResponse()
        }
        val metadataCalls = CopyOnWriteArrayList<Triple<String, Long, AccountRole>>()
        manager.close()
        manager = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = HttpRangeDownloader(OkHttpClient.Builder().build()),
            ownerProvider = { "user:1" },
            metadataResolver = OfflineDownloadMetadataResolver { contentId, cid, role ->
                metadataCalls.add(Triple(contentId, cid, role))
                when (cid) {
                    100L -> VideoExtras(
                        viewPoints = listOf(ViewPoint(1_000L, 5_000L, "P1 看点", 2)),
                        chapters = listOf(
                            Chapter(
                                startMs = 1_000L,
                                endMs = 5_000L,
                                title = "P1 章节",
                                cover = "https://i0.hdslb.com/chapter-cover.jpg",
                            ),
                        ),
                    )
                    else -> throw IllegalStateException("metadata unavailable")
                }
            },
        )
        val basePlayable = Playable(
            contentId = "BV1MULTI",
            cid = 100L,
            sourceKind = MediaSourceKind.Dash,
            tracks = listOf(
                MediaTrack(
                    kind = TrackKind.Video,
                    sourceKind = MediaSourceKind.Dash,
                    codec = MediaCodec.Avc,
                    mimeType = "video/mp4",
                    urls = listOf(server.url("/video.m4s").toString()),
                    qualityId = 80,
                ),
            ),
            timeBase = MediaTimeBase(durationMs = 60_000L),
        )
        val planner = OfflineDownloadPlanner(
            manager = manager,
            role = AccountRole.Video,
            playLoader = { _, cid, _, _ -> ApiResult.Success(basePlayable.copy(cid = cid)) },
        )

        val result = planner.enqueuePages(
            owner = "user:1",
            bvid = "BV1MULTI",
            title = "多 P 视频",
            pages = listOf(
                OfflineSelectedPage(page = 1, cid = 100L, partTitle = "P1"),
                OfflineSelectedPage(page = 2, cid = 200L, partTitle = "P2"),
            ),
            options = OfflineDownloadOptions(includeSubtitles = false, includeDanmaku = false),
        )
        assertEquals(2, result.enqueuedCount)

        withTimeout(10_000L) {
            manager.items.first { list ->
                list.count { it.task.state == DownloadTaskState.Completed } >= 2
            }
        }
        val manifests = manifestStore.listSync().filter { it.contentId == "BV1MULTI" }
        val p1 = manifests.first { it.cid == 100L }
        val p2 = manifests.first { it.cid == 200L }
        assertEquals("P1 看点", p1.viewPoints.single().content)
        assertEquals("P1 章节", p1.chapters.single().title)
        assertNull(p1.chapters.single().cover)
        assertFalse(
            manifestStore.readManifestJson(p1.taskId)?.decodeToString()?.contains("chapter-cover.jpg") == true,
        )
        assertTrue(p2.viewPoints.isEmpty())
        assertTrue(p2.chapters.isEmpty())
        assertEquals(setOf(100L, 200L), metadataCalls.map { it.second }.toSet())
        assertTrue(metadataCalls.all { it.first == "BV1MULTI" && it.third == AccountRole.Video })
    }

    @Test
    fun suppliedPartMetadataSkipsPlayerLookupAndStillDropsChapterCovers() = runBlocking {
        val metadataCalls = CopyOnWriteArrayList<Long>()
        manager.close()
        manager = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = HttpRangeDownloader(OkHttpClient.Builder().build()),
            ownerProvider = { "user:1" },
            metadataResolver = OfflineDownloadMetadataResolver { _, cid, _ ->
                metadataCalls.add(cid)
                throw AssertionError("unexpected player metadata lookup")
            },
        )
        server.enqueue(fullResponse())
        val supplied = request().copy(
            chapters = listOf(
                Chapter(
                    startMs = 9_000L,
                    endMs = 12_000L,
                    title = "片尾",
                    cover = "https://i0.hdslb.com/current-video-cover.jpg",
                ),
            ),
        )
        val enqueued = manager.enqueue(supplied) as DownloadEnqueueResult.Enqueued
        withTimeout(10_000L) {
            manager.items.first { list ->
                list.any { it.taskId == enqueued.taskId && it.task.state == DownloadTaskState.Completed }
            }
        }
        val manifest = manifestStore.load(enqueued.taskId)!!
        assertEquals(supplied.viewPoints, manifest.viewPoints)
        assertEquals("片尾", manifest.chapters.single().title)
        assertNull(manifest.chapters.single().cover)
        assertTrue(metadataCalls.isEmpty())
        assertFalse(
            manifestStore.readManifestJson(enqueued.taskId)?.decodeToString()
                ?.contains("current-video-cover.jpg") == true,
        )
    }

    @Test
    fun wrongOwnerIsRejectedAndCannotStart() = runBlocking {
        val result = manager.enqueue(request(owner = "user:2"))
        assertTrue(result is DownloadEnqueueResult.Rejected)
        assertTrue(store.allTasks().isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun optionalCoverFailureDoesNotBlockPublishedVideo() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/video.m4s" -> fullResponse()
                "/cover.jpg" -> MockResponse().setResponseCode(404)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val base = request()
        val withCover = base.copy(
            tracks = base.tracks + OfflineTrackSource(
                trackId = "cover",
                kind = DownloadTrackKind.Cover.stableKey,
                url = server.url("/cover.jpg").toString(),
            ),
        )
        val enqueued = manager.enqueue(withCover) as DownloadEnqueueResult.Enqueued
        val taskId = enqueued.taskId
        val completed = awaitState(taskId, DownloadTaskState.Completed)
        assertEquals(payload.size.toLong(), completed.totalBytes)
        assertNull(completed.coverFile)

        val manifest = manifestStore.load(taskId)
        assertNotNull(manifest)
        assertNull(manifest!!.coverRelativePath)
        assertTrue(manifest.tracks.none { it.kind == DownloadTrackKind.Cover.stableKey })
        assertTrue(store.tracks(taskId).none { it.trackId == "cover" })
        val offline = OfflineRepository(manifestStore).list("user:1", verifyHashes = true)
        assertEquals(1, offline.size)
        assertTrue(offline.single().valid)
        assertTrue(OfflineRepository(manifestStore).audit("user:1").issues.isEmpty())
    }

    @Test
    fun multipleDanmakuSegmentsMergeIntoOneManifestTrackWithoutOrphans() = runBlocking {
        val segmentOne = ByteArray(8) { 1 }
        val segmentTwo = ByteArray(8) { 2 }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/video.m4s" -> fullResponse()
                "/d1.so" -> MockResponse().setResponseCode(200).setBody(Buffer().write(segmentOne))
                "/d2.so" -> MockResponse().setResponseCode(200).setBody(Buffer().write(segmentTwo))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val base = request()
        val withDanmaku = base.copy(
            tracks = base.tracks + listOf(
                OfflineTrackSource(
                    trackId = "danmaku-1",
                    kind = DownloadTrackKind.Danmaku.stableKey,
                    url = server.url("/d1.so").toString(),
                    expectedBytes = segmentOne.size.toLong(),
                    fileName = "danmaku-1.so",
                ),
                OfflineTrackSource(
                    trackId = "danmaku-2",
                    kind = DownloadTrackKind.Danmaku.stableKey,
                    url = server.url("/d2.so").toString(),
                    expectedBytes = segmentTwo.size.toLong(),
                    fileName = "danmaku-2.so",
                ),
            ),
        )
        val taskId = (manager.enqueue(withDanmaku) as DownloadEnqueueResult.Enqueued).taskId
        awaitState(taskId, DownloadTaskState.Completed)

        val manifest = manifestStore.load(taskId)
        assertNotNull(manifest)
        val saved = manifest!!
        val danmakuTracks = saved.tracks.filter { it.kind == DownloadTrackKind.Danmaku.stableKey }
        assertEquals(1, danmakuTracks.size)
        val merged = danmakuTracks.single()
        assertEquals("danmaku-merged", merged.trackId)
        assertEquals(16L, merged.bytes)
        assertEquals(sha256Hex(segmentOne + segmentTwo), merged.sha256)
        assertEquals(merged.relativePath, saved.danmakuRelativePath)
        val finalDir = File(mediaRoot, "completed/video/BV1TEST/$taskId")
        assertFalse(File(finalDir, "danmaku-1.so").exists())
        assertFalse(File(finalDir, "danmaku-2.so").exists())
        assertArrayEquals(segmentOne + segmentTwo, File(finalDir, "danmaku.so").readBytes())

        val audit = OfflineRepository(manifestStore).audit("user:1")
        assertTrue(audit.issues.isEmpty())
        assertTrue(audit.orphanFiles.isEmpty())
        assertEquals(1, audit.items.count { it.valid })
        val storedTracks = store.tracks(taskId)
        assertEquals(setOf("video-80", "danmaku-merged"), storedTracks.map { it.trackId }.toSet())
        assertTrue(storedTracks.all { it.state == DownloadTrackState.Completed })
    }

    @Test
    fun ownerChangePausesOldOwnerTasksWithAccountMismatchReason() = runBlocking {
        val currentOwner = "user:2"
        val ownerFlow = MutableStateFlow("user:2")
        val ownerManager = DownloadManager(
            store = store,
            manifestStore = manifestStore,
            downloader = HttpRangeDownloader(OkHttpClient.Builder().build()),
            ownerProvider = { currentOwner },
            ownerChanges = ownerFlow,
        )
        try {
            val request = request(owner = "user:1")
            store.saveTask(
                id = "queued-old",
                owner = "user:1",
                contentKind = "video",
                contentId = "BV1TEST",
                title = "旧账号任务",
                state = DownloadTaskState.Queued,
            )
            manifestStore.saveSidecar(
                OfflineDownloadSidecar(
                    taskId = "queued-old",
                    owner = "user:1",
                    request = request,
                    updatedAt = 1L,
                ),
            )
            ownerManager.recover()
            withTimeout(5_000L) {
                while (store.task("queued-old")?.state != DownloadTaskState.NeedsPermission) {
                    delay(20L)
                }
            }
            val sidecar = manifestStore.loadSidecar("queued-old")
            assertEquals("user:1", sidecar?.owner)
            assertEquals("AccountMismatch", sidecar?.failureReason)
            assertEquals("账号已切换，任务已暂停", sidecar?.failureMessage)
        } finally {
            ownerManager.close()
        }
    }

    @Test
    fun htmlErrorPageResponseIsRejectedInsteadOfPublished() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody("<!DOCTYPE html><html><body>请先登录</body></html>"),
        )
        val enqueued = manager.enqueue(request()) as DownloadEnqueueResult.Enqueued
        val taskId = enqueued.taskId
        val failed = awaitState(taskId, DownloadTaskState.Failed)
        assertEquals(DownloadFailureReason.Integrity, failed.failureReason)
        assertNull(manifestStore.loadSync(taskId))
        assertTrue(File(mediaRoot, "completed").walkTopDown().none { it.isFile })
    }

    @Test
    fun recoverReconcilesValidManifestIntoCompletedEvenIfRowWasPaused() = runBlocking {
        server.enqueue(fullResponse())
        val taskId = (manager.enqueue(request()) as DownloadEnqueueResult.Enqueued).taskId
        awaitState(taskId, DownloadTaskState.Completed)
        assertTrue(store.setTaskState(taskId, DownloadTaskState.Paused, 999L))
        val manifest = manifestStore.loadSync(taskId)
        assertNotNull(manifest)

        manager.recover()
        val recovered = manager.items.value.first { it.taskId == taskId }
        assertEquals(DownloadTaskState.Completed, recovered.state)
        assertNotNull(recovered.manifest)
        assertNotNull(manifestStore.loadSync(taskId))
        assertNull(manifestStore.loadSidecarSync(taskId))
    }
}
