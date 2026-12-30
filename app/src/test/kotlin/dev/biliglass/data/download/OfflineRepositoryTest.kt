package dev.biliglass.data.download

import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.data.offline.OfflineIntegrityIssue
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflineManifestTrack
import dev.biliglass.data.offline.OfflinePlayableResult
import dev.biliglass.data.offline.sha256Hex
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfflineRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private data class Fixture(
        val repository: OfflineRepository,
        val manifestStore: DownloadManifestStore,
        val mediaRoot: File,
        val videoFile: File,
        val audioFile: File,
    )

    private val videoBytes = ByteArray(64) { index ->
        when {
            index in 4..7 -> "ftyp".toByteArray()[index - 4]
            else -> (index + 1).toByte()
        }
    }
    private val audioBytes = ByteArray(32) { index -> (index + 50).toByte() }

    private suspend fun fixture(
        videoCodec: String = "avc1.640028",
        videoMime: String = "video/mp4",
        audioCodec: String = "mp4a.40.2",
        audioMime: String = "audio/mp4",
    ): Fixture {
        val mediaRoot = temporaryFolder.newFolder("media")
        val manifestDir = temporaryFolder.newFolder("manifests")
        val manifestStore = DownloadManifestStore(mediaRoot = mediaRoot, manifestDir = manifestDir)
        val taskId = "task-1"
        val videoRel = "completed/video/BV1TEST/$taskId/video.mp4"
        val audioRel = "completed/video/BV1TEST/$taskId/audio.m4a"
        val videoFile = File(mediaRoot, videoRel).apply {
            parentFile?.mkdirs()
            writeBytes(videoBytes)
        }
        val audioFile = File(mediaRoot, audioRel).apply {
            parentFile?.mkdirs()
            writeBytes(audioBytes)
        }
        val manifest = OfflineManifest(
            taskId = taskId,
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1TEST",
            cid = 42L,
            page = 1,
            title = "离线测试",
            partTitle = "P1",
            coverUrl = "https://cover.example/1.jpg",
            durationMs = 60_000L,
            selectedVideoQuality = 80,
            selectedAudioQuality = 30280,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            createdAt = 100L,
            completedAt = 200L,
            tracks = listOf(
                OfflineManifestTrack(
                    trackId = "video-80",
                    kind = DownloadTrackKind.Video.stableKey,
                    relativePath = videoRel,
                    bytes = videoBytes.size.toLong(),
                    sha256 = sha256Hex(videoBytes),
                    qualityId = 80,
                    codec = videoCodec,
                    mimeType = videoMime,
                    width = 1920,
                    height = 1080,
                    durationMs = 60_000L,
                    signature = "ftyp",
                ),
                OfflineManifestTrack(
                    trackId = "audio-30280",
                    kind = DownloadTrackKind.Audio.stableKey,
                    relativePath = audioRel,
                    bytes = audioBytes.size.toLong(),
                    sha256 = sha256Hex(audioBytes),
                    qualityId = 30280,
                    codec = audioCodec,
                    mimeType = audioMime,
                    sampleRate = 48_000,
                    channels = 2,
                    durationMs = 60_000L,
                ),
            ),
        )
        manifestStore.save(manifest)
        return Fixture(
            repository = OfflineRepository(manifestStore),
            manifestStore = manifestStore,
            mediaRoot = mediaRoot,
            videoFile = videoFile,
            audioFile = audioFile,
        )
    }

    @Test
    fun listsCompletedManifestAndBuildsLocalFilePlayable() = runBlocking {
        val fixture = fixture()
        val items = fixture.repository.list("user:1", verifyHashes = true)
        assertEquals(1, items.size)
        val item = items.single()
        assertTrue(item.valid)
        assertTrue(item.hasSeparateAudio)
        assertEquals("离线测试", item.title)
        assertEquals("P1", item.partTitle)
        assertEquals((videoBytes.size + audioBytes.size).toLong(), item.totalBytes)
        assertTrue(fixture.repository.list("user:2").isEmpty())
        assertTrue(fixture.repository.listSync("user:1", verifyHashes = true).size == 1)

        val result = fixture.repository.loadPlayable("task-1", "user:1")
        assertTrue(result is OfflinePlayableResult.Success)
        val success = result as OfflinePlayableResult.Success
        val playable = success.playable
        assertEquals("BV1TEST", playable.contentId)
        assertEquals(42L, playable.cid)
        assertEquals(MediaSourceKind.LocalFile, playable.sourceKind)
        assertEquals(null, playable.expiresAtMillis)
        assertEquals("task-1", playable.localManifestId)
        assertEquals(2, playable.tracks.size)
        val videoTrack = playable.videoTracks.single()
        val audioTrack = playable.audioTracks.single()
        assertEquals(MediaCodec.Avc, videoTrack.codec)
        assertEquals(MediaCodec.Aac, audioTrack.codec)
        assertTrue(videoTrack.urls.single().startsWith("file:///"))
        assertTrue(audioTrack.urls.single().startsWith("file:///"))
        assertEquals(false, videoTrack.muxedAudio)
        assertEquals(60_000L, playable.timeBase.durationMs)
        assertTrue(success.assets.coverFile == null)

        val request = fixture.repository.toPlaybackRequest(success)
        assertNotNull(request)
        val playbackRequest = request!!
        assertEquals("task-1", playbackRequest.taskId)
        assertEquals("BV1TEST", playbackRequest.bvid)
        assertEquals(42L, playbackRequest.cid)
        assertEquals(videoTrack.urls.single(), playbackRequest.videoFileUri)
        assertEquals(audioTrack.urls.single(), playbackRequest.audioFileUri)
        assertEquals(playable, playbackRequest.playable)
    }

    @Test
    fun mapsRawCodecStringsToTypedMediaCodecs() = runBlocking {
        val fixture = fixture(
            videoCodec = "hevc",
            videoMime = "video/mp4",
            audioCodec = "aac",
            audioMime = "audio/mp4",
        )
        val result = fixture.repository.loadPlayable("task-1", "user:1")
        val success = result as OfflinePlayableResult.Success
        assertEquals(MediaCodec.Hevc, success.playable.videoTracks.single().codec)
        assertEquals(MediaCodec.Aac, success.playable.audioTracks.single().codec)
    }

    @Test
    fun tamperedFileFailsIntegrityAndAuditReportsHashMismatch() = runBlocking {
        val fixture = fixture()
        fixture.videoFile.writeBytes(videoBytes.copyOf().also { it[20] = (it[20] + 1).toByte() })

        val result = fixture.repository.loadPlayable("task-1", "user:1")
        val failure = result as OfflinePlayableResult.Failure
        assertEquals(OfflineIntegrityIssue.HashMismatch, failure.issue)
        assertTrue(fixture.repository.list("user:1", verifyHashes = true).isEmpty())
        // Without hash verification the entry is still readable; structural checks stay active.
        assertEquals(1, fixture.repository.list("user:1", verifyHashes = false).size)

        val audit = fixture.repository.audit("user:1")
        assertEquals(1, audit.items.size)
        assertEquals(false, audit.items.single().valid)
        assertTrue(audit.issues.any { it.issue == OfflineIntegrityIssue.HashMismatch })
        assertEquals(0L, audit.totalBytes)
    }

    @Test
    fun missingTrackAndOrphanFilesAreAudited() = runBlocking {
        val fixture = fixture()
        assertTrue(fixture.audioFile.delete())
        val result = fixture.repository.loadPlayable("task-1", "user:1")
        val failure = result as OfflinePlayableResult.Failure
        assertEquals(OfflineIntegrityIssue.MissingFile, failure.issue)

        val orphan = File(fixture.mediaRoot, "completed/video/BV1TEST/orphan.bin")
        orphan.parentFile?.mkdirs()
        orphan.writeBytes(byteArrayOf(1, 2, 3))
        val audit = fixture.repository.audit("user:1")
        assertTrue(audit.issues.any { it.issue == OfflineIntegrityIssue.MissingFile })
        assertTrue(audit.orphanFiles.contains("completed/video/BV1TEST/orphan.bin"))
    }

    @Test
    fun wrongAccountCannotReadOrPlayManifest() = runBlocking {
        val fixture = fixture()
        assertNull(fixture.repository.get("task-1", "user:2"))
        val result = fixture.repository.loadPlayable("task-1", "user:2")
        assertTrue(result is OfflinePlayableResult.Failure)
    }

    @Test
    fun exposesOfflineCoverDanmakuSubtitleAndPlayInfoAssets() = runBlocking {
        val fixture = fixture()
        val dirRel = "completed/video/BV1ASSETS/task-assets"
        val dir = File(fixture.mediaRoot, dirRel).apply { mkdirs() }
        val video = File(dir, "video.mp4").apply { writeBytes(videoBytes) }
        val cover = File(dir, "cover.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4))
        }
        val danmaku = File(dir, "danmaku.so").apply { writeBytes(byteArrayOf(10, 20, 30, 40)) }
        val subtitle = File(dir, "sub.vtt").apply { writeText("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n你好\n") }
        val playInfo = File(dir, "playinfo.json").apply { writeText("""{"code":0}""") }
        val manifest = OfflineManifest(
            taskId = "task-assets",
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1ASSETS",
            cid = 88L,
            page = 1,
            title = "带资源离线视频",
            durationMs = 30_000L,
            createdAt = 100L,
            completedAt = 300L,
            tracks = listOf(
                OfflineManifestTrack(
                    trackId = "video-80",
                    kind = DownloadTrackKind.Video.stableKey,
                    relativePath = "$dirRel/video.mp4",
                    bytes = video.length(),
                    sha256 = sha256Hex(videoBytes),
                    qualityId = 80,
                    codec = "avc1.640028",
                    mimeType = "video/mp4",
                    durationMs = 30_000L,
                    signature = "ftyp",
                ),
                OfflineManifestTrack(
                    trackId = "cover",
                    kind = DownloadTrackKind.Cover.stableKey,
                    relativePath = "$dirRel/cover.jpg",
                    bytes = cover.length(),
                    sha256 = sha256Hex(cover.readBytes()),
                    mimeType = "image/jpeg",
                ),
                OfflineManifestTrack(
                    trackId = "danmaku-merged",
                    kind = DownloadTrackKind.Danmaku.stableKey,
                    relativePath = "$dirRel/danmaku.so",
                    bytes = danmaku.length(),
                    sha256 = sha256Hex(danmaku.readBytes()),
                    mimeType = "application/octet-stream",
                ),
                OfflineManifestTrack(
                    trackId = "subtitle-zh-1",
                    kind = DownloadTrackKind.Subtitle.stableKey,
                    relativePath = "$dirRel/sub.vtt",
                    bytes = subtitle.length(),
                    sha256 = sha256Hex(subtitle.readBytes()),
                    codec = "zh",
                    mimeType = "text/vtt",
                ),
            ),
            coverRelativePath = "$dirRel/cover.jpg",
            danmakuRelativePath = "$dirRel/danmaku.so",
            subtitleRelativePaths = listOf("$dirRel/sub.vtt"),
            playInfoRelativePath = "$dirRel/playinfo.json",
        )
        fixture.manifestStore.save(manifest)
        assertTrue(playInfo.isFile)

        val result = fixture.repository.loadPlayable("task-assets", "user:1")
        assertTrue(result is OfflinePlayableResult.Success)
        val success = result as OfflinePlayableResult.Success
        assertEquals(cover.canonicalFile, success.assets.coverFile?.canonicalFile)
        assertEquals(danmaku.canonicalFile, success.assets.danmakuFile?.canonicalFile)
        assertEquals(playInfo.canonicalFile, success.assets.playInfoFile?.canonicalFile)
        assertEquals(listOf(subtitle.canonicalFile), success.assets.subtitleFiles.map { it.canonicalFile })
        assertTrue(success.playable.subtitles.isEmpty())

        val item = fixture.repository.list("user:1", verifyHashes = true).first { it.taskId == "task-assets" }
        assertTrue(item.valid)
        assertEquals(cover.canonicalFile, item.coverFile?.canonicalFile)
        val audit = fixture.repository.audit("user:1")
        assertTrue(audit.orphanFiles.isEmpty())
        assertTrue(audit.issues.isEmpty())

        // Missing optional assets degrade gracefully without blocking playback of the main track.
        assertTrue(cover.delete())
        val degraded = fixture.repository.list("user:1", verifyHashes = true).first { it.taskId == "task-assets" }
        assertTrue(degraded.valid)
        assertNull(degraded.coverFile)
        assertTrue(degraded.issues.any { it.issue == OfflineIntegrityIssue.MissingFile })
        assertTrue(fixture.repository.loadPlayable("task-assets", "user:1") is OfflinePlayableResult.Success)
    }
}
