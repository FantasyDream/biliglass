package dev.biliglass.data.download

import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.content.pm.ProviderInfo
import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflineManifestTrack
import dev.biliglass.data.offline.sha256Hex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class OfflineDocumentsProviderTest {
    private lateinit var provider: OfflineDocumentsProvider
    private lateinit var videoBytes: ByteArray
    private lateinit var videoFile: File

    @Before
    fun setUp() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        (app as? BiliGlassApp)?.awaitStartupPrepared()
        OfflineDocumentsProvider.setEnabled(app, true)
        val mediaRoot = File(app.filesDir, "media")
        val manifestStore = DownloadManifestStore(
            mediaRoot = mediaRoot,
            manifestDir = File(app.filesDir, "offline/manifests"),
        )
        videoBytes = ByteArray(32) { index ->
            when (index) {
                in 4..7 -> "ftyp".toByteArray()[index - 4]
                else -> (index + 1).toByte()
            }
        }
        val validRel = "completed/video/BV1TEST/task-1/video.mp4"
        videoFile = File(mediaRoot, validRel).apply {
            parentFile?.mkdirs()
            writeBytes(videoBytes)
        }
        manifestStore.save(
            OfflineManifest(
                taskId = "task-1",
                owner = "user:1",
                contentKind = "video",
                contentId = "BV1TEST",
                cid = 42L,
                page = 1,
                title = "离线测试",
                partTitle = "P1",
                durationMs = 30_000L,
                createdAt = 10L,
                completedAt = 20L,
                tracks = listOf(
                    videoTrack("task-1", validRel, videoBytes.size.toLong(), videoBytes),
                ),
            ),
        )

        val invalidRel = "completed/video/BV1BAD/task-2/video.mp4"
        val invalidFile = File(mediaRoot, invalidRel).apply {
            parentFile?.mkdirs()
            writeBytes(videoBytes)
        }
        assertTrue(invalidFile.isFile)
        manifestStore.save(
            OfflineManifest(
                taskId = "task-2",
                owner = "user:1",
                contentKind = "video",
                contentId = "BV1BAD",
                cid = 43L,
                title = "长度损坏",
                createdAt = 11L,
                completedAt = 21L,
                tracks = listOf(
                    videoTrack("task-2", invalidRel, videoBytes.size + 100L, videoBytes),
                ),
            ),
        )
        val providerInfo = ProviderInfo().apply {
            authority = OfflineDocumentsProvider.SUGGESTED_AUTHORITY
            name = OfflineDocumentsProvider::class.java.name
            packageName = app.packageName
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        provider = Robolectric.buildContentProvider(OfflineDocumentsProvider::class.java)
            .create(providerInfo)
            .get()
    }

    private fun videoTrack(
        taskId: String,
        relativePath: String,
        bytes: Long,
        content: ByteArray,
    ) = OfflineManifestTrack(
        trackId = "video-80-$taskId",
        kind = DownloadTrackKind.Video.stableKey,
        relativePath = relativePath,
        bytes = bytes,
        sha256 = sha256Hex(content),
        qualityId = 80,
        codec = "avc1.640028",
        mimeType = "video/mp4",
        width = 1280,
        height = 720,
        durationMs = 30_000L,
        signature = "ftyp",
    )

    private fun ids(cursor: android.database.Cursor): List<String> {
        val column = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        return buildList {
            while (cursor.moveToNext()) add(cursor.getString(column))
        }
    }

    private fun queryChildren(parentDocumentId: String): android.database.Cursor =
        provider.queryChildDocuments(parentDocumentId, null, null as String?)

    @Test
    fun rootsExposeReadOnlyOfflineDirectoryWithSearchAndRecentFlags() {
        provider.queryRoots(null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.count)
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_ROOT_ID)
            val flagsColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_FLAGS)
            val availableColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)
            assertEquals("root", cursor.getString(idColumn))
            val flags = cursor.getInt(flagsColumn)
            assertTrue(flags and DocumentsContract.Root.FLAG_LOCAL_ONLY != 0)
            assertTrue(flags and DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD != 0)
            assertTrue(flags and DocumentsContract.Root.FLAG_SUPPORTS_RECENTS != 0)
            assertTrue(flags and DocumentsContract.Root.FLAG_SUPPORTS_SEARCH != 0)
            assertTrue(cursor.getLong(availableColumn) >= 0L)
        }

        queryChildren("root").use { cursor ->
            assertEquals(setOf("videos", "manifests"), ids(cursor).toSet())
        }
    }

    @Test
    fun browsesSearchAndRecentsExposeOnlyValidVideosAndManifests() {
        queryChildren("videos").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.count)
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            assertEquals("video/task-1", cursor.getString(idColumn))
            assertEquals("离线测试 - P1.mp4", cursor.getString(nameColumn))
            assertEquals(videoBytes.size.toLong(), cursor.getLong(sizeColumn))
            assertEquals("video/mp4", cursor.getString(mimeColumn))
        }
        queryChildren("manifests").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.count)
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            assertEquals("manifest/task-1", cursor.getString(idColumn))
        }
        provider.querySearchDocuments("root", "离线", null).use { cursor ->
            assertEquals(listOf("video/task-1", "manifest/task-1"), ids(cursor))
        }
        provider.querySearchDocuments("root", "不存在", null).use { cursor ->
            assertEquals(0, cursor.count)
        }
        provider.queryRecentDocuments("root", null).use { cursor ->
            assertEquals(listOf("video/task-1"), ids(cursor))
        }
        assertTrue(provider.isChildDocument("videos", "video/task-1"))
        assertFalse(provider.isChildDocument("videos", "video/task-2"))
        assertTrue(provider.isChildDocument("root", "manifests"))
        assertTrue(provider.isChildDocument("root", "video/task-1"))
        assertTrue(provider.isChildDocument("root", "manifest/task-1"))
        assertFalse(provider.isChildDocument("root", "video/task-2"))
        assertEquals(
            DocumentsContract.Document.MIME_TYPE_DIR,
            provider.getDocumentType("videos"),
        )
    }

    @Test
    fun opensReadOnlyVideoAndManifestAndRejectsInvalidIdsAndWrites() {
        val videoFd = provider.openDocument("video/task-1", "r", null)
        val opened = ParcelFileDescriptor.AutoCloseInputStream(videoFd).use { it.readBytes() }
        assertArrayEquals(videoBytes, opened)

        val manifestFd = provider.openDocument("manifest/task-1", "rt", null)
        val manifestBytes = ParcelFileDescriptor.AutoCloseInputStream(manifestFd).use { it.readBytes() }
        val manifestText = manifestBytes.decodeToString()
        assertTrue("manifest=${manifestText.take(200)}", manifestText.contains("\"taskId\":\"task-1\""))
        assertTrue(manifestText.contains("离线测试"))

        assertThrows(UnsupportedOperationException::class.java) {
            provider.openDocument("video/task-1", "w", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.openDocument("video/..", "r", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.openDocument("video/task-2", "r", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.queryDocument("video/../manifest", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            queryChildren("unknown")
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.querySearchDocuments("unknown", "离线", null)
        }
    }

    @Test
    fun disabledProviderHidesEntriesAndFailsSafelyUntilReenabled() {
        val app = RuntimeEnvironment.getApplication()
        OfflineDocumentsProvider.setEnabled(app, false)

        provider.queryRoots(null).use { cursor -> assertEquals(0, cursor.count) }
        provider.queryRecentDocuments("root", null).use { cursor -> assertEquals(0, cursor.count) }
        provider.querySearchDocuments("root", "离线", null).use { cursor -> assertEquals(0, cursor.count) }
        queryChildren("root").use { cursor -> assertEquals(0, cursor.count) }
        assertFalse(provider.isChildDocument("root", "video/task-1"))
        assertFalse(provider.isChildDocument("root", "videos"))
        assertThrows(FileNotFoundException::class.java) {
            provider.queryDocument("video/task-1", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.openDocument("video/task-1", "r", null)
        }
        assertThrows(FileNotFoundException::class.java) {
            provider.getDocumentType("videos")
        }

        OfflineDocumentsProvider.setEnabled(app, true)
        provider.queryRoots(null).use { cursor -> assertEquals(1, cursor.count) }
        val videoFd = provider.openDocument("video/task-1", "r", null)
        val opened = ParcelFileDescriptor.AutoCloseInputStream(videoFd).use { it.readBytes() }
        assertArrayEquals(videoBytes, opened)
    }
}
