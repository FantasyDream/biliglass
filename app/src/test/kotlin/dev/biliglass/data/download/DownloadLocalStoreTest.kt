package dev.biliglass.data.download

import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.createMemoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
class DownloadLocalStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: BiliDatabase
    private lateinit var store: DownloadLocalStore
    private lateinit var root: File
    private lateinit var files: RootedDownloadFileSystem

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = DownloadLocalStore(database) { 100L }
        root = temporaryFolder.newFolder("media")
        files = RootedDownloadFileSystem(root)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun write(relative: String) {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
    }

    @Test
    fun recoveryClassifiesOrphansMissingTracksAndResumableTracks() = runBlocking {
        write("completed/video/BV1/video.m4s")
        write("temp/task2/video.part")
        write("orphan/file.bin")
        write("temp/task-orphan/old.part")

        store.saveTask("task1", "user:1001", "video", "BV1", "标题1", DownloadTaskState.Completed)
        store.saveTrack(
            taskId = "task1",
            trackId = "video",
            kind = DownloadTrackKind.Video,
            tempRelativePath = "temp/task1/video.part",
            finalRelativePath = "completed/video/BV1/video.m4s",
            expectedBytes = 100L,
            downloadedBytes = 100L,
            state = DownloadTrackState.Completed,
        )
        store.saveTrack(
            taskId = "task1",
            trackId = "audio",
            kind = DownloadTrackKind.Audio,
            tempRelativePath = "temp/task1/audio.part",
            finalRelativePath = "completed/video/BV1/audio.m4s",
            expectedBytes = 50L,
            downloadedBytes = 50L,
            state = DownloadTrackState.Completed,
        )
        store.saveTask("task2", "user:1001", "video", "BV2", "标题2", DownloadTaskState.Downloading)
        store.saveTrack(
            taskId = "task2",
            trackId = "video",
            kind = DownloadTrackKind.Video,
            tempRelativePath = "temp/task2/video.part",
            finalRelativePath = null,
            expectedBytes = 100L,
            downloadedBytes = 20L,
            state = DownloadTrackState.Downloading,
        )
        store.saveTask("other", "user:2002", "video", "BV3", "别人的任务", DownloadTaskState.Completed)

        val audit = store.recover("user:1001", rootAuthorized = true, files = files)
        assertTrue(audit.rootAuthorized)
        assertEquals(listOf("orphan/file.bin", "temp/task-orphan/old.part"), audit.orphanFiles)
        assertEquals(listOf("task1:audio"), audit.missingTrackIds)
        assertEquals(listOf("task2:video"), audit.resumableTrackIds)
        assertEquals(listOf("task1"), audit.tasksMarkedNeedsRepair)
        assertEquals(
            DownloadTaskState.NeedsRepair,
            store.tasks("user:1001").first { it.id == "task1" }.state,
        )
        // Other owners are not touched.
        assertEquals(
            DownloadTaskState.Completed,
            store.tasks("user:2002").single().state,
        )
    }

    @Test
    fun lostDirectoryPermissionMarksIncompleteAndRestoresWhenGranted() = runBlocking {
        write("temp/task3/video.part")
        store.saveTask("done", "user:1001", "video", "done", "已完成", DownloadTaskState.Completed)
        store.saveTask("running", "user:1001", "video", "running", "进行中", DownloadTaskState.Downloading)
        store.saveTrack(
            taskId = "running",
            trackId = "video",
            kind = DownloadTrackKind.Video,
            tempRelativePath = "temp/task3/video.part",
            finalRelativePath = null,
            expectedBytes = 100L,
            downloadedBytes = 30L,
            state = DownloadTrackState.Downloading,
        )

        val denied = store.recover("user:1001", rootAuthorized = false, files = files)
        assertFalse(denied.rootAuthorized)
        assertEquals(listOf("running"), denied.tasksMarkedNeedsPermission)
        assertEquals(DownloadTaskState.NeedsPermission, store.tasks("user:1001").first { it.id == "running" }.state)
        assertEquals(DownloadTaskState.Completed, store.tasks("user:1001").first { it.id == "done" }.state)

        val restored = store.recover("user:1001", rootAuthorized = true, files = files)
        assertEquals(listOf("running"), restored.tasksRestoredFromPermission)
        assertEquals(DownloadTaskState.Queued, store.tasks("user:1001").first { it.id == "running" }.state)
        assertEquals(listOf("running:video"), restored.resumableTrackIds)
    }

    @Test
    fun onlyRelativePathsAreStored() = runBlocking {
        store.saveTask("task", "user:1001", "video", "BV1", "标题", DownloadTaskState.Queued)
        val track = store.saveTrack(
            taskId = "task",
            trackId = "cover",
            kind = DownloadTrackKind.Cover,
            tempRelativePath = "temp\\task\\cover.part",
            finalRelativePath = "completed/video/BV1/cover.jpg",
            expectedBytes = 10L,
            downloadedBytes = 0L,
            state = DownloadTrackState.Pending,
        )
        assertEquals("temp/task/cover.part", track.tempRelativePath)
        assertEquals("completed/video/BV1/cover.jpg", track.finalRelativePath)

        listOf("../escape.part", "/absolute/path", "C:\\temp\\a", "temp/../a", "").forEach { bad ->
            assertFailsWith<IllegalArgumentException>("path should be rejected: $bad") {
                store.saveTrack(
                    taskId = "task",
                    trackId = "bad",
                    kind = DownloadTrackKind.Other,
                    tempRelativePath = bad,
                    finalRelativePath = null,
                    expectedBytes = 1L,
                    downloadedBytes = 0L,
                    state = DownloadTrackState.Pending,
                )
            }
        }
        store.clearOwner("user:1001")
        assertTrue(store.tasks("user:1001").isEmpty())
        assertTrue(store.tracks("task").isEmpty())
    }
}
