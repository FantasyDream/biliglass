package dev.biliglass.data.download

import android.content.Context
import android.net.Uri
import dev.biliglass.data.offline.DownloadManifestStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
class DownloadExporterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun newStore(
        context: Context,
        permissions: ExportDirectoryPermissions,
    ): DownloadExportStore = DownloadExportStore(
        context = context,
        preferences = context.getSharedPreferences(
            "download_export_test_${System.nanoTime()}",
            Context.MODE_PRIVATE,
        ),
        permissions = permissions,
    )

    @Test
    fun sanitizeAndDocumentNamesRejectTraversalSeparatorsAndLongTitles() {
        assertEquals("etc_passwd", sanitizeExportTitle("../../etc/passwd"))
        assertEquals("危险_标题", sanitizeExportTitle("危险:标题?"))
        assertEquals("biliglass", sanitizeExportTitle("  ../..  "))
        val longTitle = sanitizeExportTitle("长".repeat(200))
        assertTrue(longTitle.isNotEmpty())
        assertTrue(longTitle.toByteArray().size <= 180)
        val emojiTitle = sanitizeExportTitle("😀".repeat(100))
        assertTrue(emojiTitle.toByteArray().size <= 180)
        assertFalse(emojiTitle.last().isHighSurrogate())

        val taskId = "dl-abcdef1234567890"
        val rawTitle = "../../危险:标题?.mp4"
        val videoName = buildVideoDocumentName(rawTitle, taskId, "video/mp4")
        val manifestName = buildManifestDocumentName(rawTitle, taskId)
        assertFalse(videoName.contains('/'))
        assertFalse(videoName.contains('\\'))
        assertFalse(videoName.contains(".."))
        assertFalse(manifestName.contains(".."))
        assertTrue(videoName.endsWith("-34567890.mp4"))
        assertTrue(manifestName.endsWith("-34567890.biliglass.json"))
        assertEquals("标题-task1.webm", buildVideoDocumentName("标题", "task-1", "video/webm"))
    }

    @Test
    fun storeStatusTransitionsAndClearsPersistedDirectory() {
        val context: Context = RuntimeEnvironment.getApplication()
        val permissions = FakeExportPermissions()
        val store = newStore(context, permissions)
        val uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ABiliGlass")

        assertEquals(ExportDirectoryStatus.NotSelected, store.status(context))

        val selection = store.selectTree(uri)
        assertEquals(
            ExportDirectorySelectionResult.Success(ExportDirectoryStatus.Ready(uri)),
            selection,
        )
        assertEquals(1, permissions.takeCalls)
        assertEquals(ExportDirectoryStatus.Ready(uri), store.status(context))
        assertEquals(ExportDirectoryStatus.Ready(uri), store.status())

        permissions.persisted = false
        assertEquals(ExportDirectoryStatus.Revoked(uri), store.status(context))

        assertTrue(store.selectTree(uri) is ExportDirectorySelectionResult.Success)
        assertEquals(ExportDirectoryStatus.Ready(uri), store.status(context))

        store.clear()
        assertEquals(ExportDirectoryStatus.NotSelected, store.status(context))
    }

    @Test
    fun storeSelectFailureDoesNotPersistOrOverwriteDirectory() {
        val context: Context = RuntimeEnvironment.getApplication()
        val permissions = FakeExportPermissions(persisted = true)
        val store = newStore(context, permissions)
        val first = Uri.parse("content://test/tree/first")
        val second = Uri.parse("content://test/tree/second")
        assertTrue(store.selectTree(first) is ExportDirectorySelectionResult.Success)

        permissions.takeFailure = SecurityException("denied")
        val overwrite = store.selectTree(second)
        assertTrue(overwrite is ExportDirectorySelectionResult.Failure)
        assertTrue((overwrite as ExportDirectorySelectionResult.Failure).message.isNotBlank())
        assertEquals(ExportDirectoryStatus.Ready(first), store.status(context))

        val freshPermissions = FakeExportPermissions(takeFailure = SecurityException("denied"))
        val freshStore = newStore(context, freshPermissions)
        assertTrue(freshStore.selectTree(second) is ExportDirectorySelectionResult.Failure)
        assertEquals(ExportDirectoryStatus.NotSelected, freshStore.status(context))
    }

    @Test
    fun copyExportStreamCopiesLargeContentWithBoundedBuffer() {
        assertTrue(DOWNLOAD_EXPORT_BUFFER_SIZE in (8 * 1024)..(64 * 1024))
        val payload = ByteArray(DOWNLOAD_EXPORT_BUFFER_SIZE * 3 + 137) { index ->
            (index % 251).toByte()
        }
        val output = ByteArrayOutputStream()
        copyExportStream(ByteArrayInputStream(payload), output)
        assertArrayEquals(payload, output.toByteArray())
    }

    @Test
    fun exportDocumentsCopiesVideoAndManifestWithNames() {
        val videoFile = temporaryFolder.newFile("video.mp4").apply {
            writeBytes(ByteArray(DOWNLOAD_EXPORT_BUFFER_SIZE * 2 + 19) { index -> (index % 251).toByte() })
        }
        val manifestJson = "{\"taskId\":\"task-1\"}".toByteArray()
        val videoName = buildVideoDocumentName("测试标题", "task-1", "video/mp4")
        val manifestName = buildManifestDocumentName("测试标题", "task-1")
        val sink = FakeDocumentSink()

        val result = exportDocuments(
            treeUri = Uri.parse("content://test/tree"),
            videoFile = videoFile,
            videoMimeType = "video/mp4",
            videoDocumentName = videoName,
            manifestJson = manifestJson,
            manifestDocumentName = manifestName,
            sink = sink,
        )

        assertEquals(DownloadExportResult.Success(listOf(videoName, manifestName)), result)
        assertEquals(listOf(videoName, manifestName), sink.createdNames)
        assertEquals(2, sink.createdUris.size)
        assertArrayEquals(videoFile.readBytes(), sink.contents.getValue(sink.createdUris[0]).toByteArray())
        assertArrayEquals(manifestJson, sink.contents.getValue(sink.createdUris[1]).toByteArray())
        assertTrue(sink.deletedUris.isEmpty())
    }

    @Test
    fun exportDocumentsSkipsOptionalManifest() {
        val videoFile = temporaryFolder.newFile("video.mp4").apply { writeBytes(ByteArray(128) { 1 }) }
        val videoName = buildVideoDocumentName("测试标题", "task-1", "video/mp4")
        val sink = FakeDocumentSink()

        val result = exportDocuments(
            treeUri = Uri.parse("content://test/tree"),
            videoFile = videoFile,
            videoMimeType = "video/mp4",
            videoDocumentName = videoName,
            manifestJson = null,
            manifestDocumentName = null,
            sink = sink,
        )

        assertEquals(DownloadExportResult.Success(listOf(videoName)), result)
        assertEquals(listOf(videoName), sink.createdNames)
        assertTrue(sink.deletedUris.isEmpty())
    }

    @Test
    fun exportDocumentsReturnsFileMissingWithoutCreatingDocument() {
        val missing = File(temporaryFolder.root, "missing.mp4")
        val sink = FakeDocumentSink()

        val result = exportDocuments(
            treeUri = Uri.parse("content://test/tree"),
            videoFile = missing,
            videoMimeType = "video/mp4",
            videoDocumentName = "missing-task.mp4",
            manifestJson = null,
            manifestDocumentName = null,
            sink = sink,
        )

        assertEquals(DownloadExportResult.FileMissing, result)
        assertTrue(sink.createdUris.isEmpty())
        assertTrue(sink.deletedUris.isEmpty())
    }

    @Test
    fun exportDocumentsDeletesPartialDocumentWhenCopyFails() {
        val videoFile = temporaryFolder.newFile("video.mp4").apply {
            writeBytes(ByteArray(DOWNLOAD_EXPORT_BUFFER_SIZE * 2) { index -> (index % 251).toByte() })
        }
        val sink = FakeDocumentSink(failWriteAfterBytes = 1_024L)

        val result = exportDocuments(
            treeUri = Uri.parse("content://test/tree"),
            videoFile = videoFile,
            videoMimeType = "video/mp4",
            videoDocumentName = "video-task1.mp4",
            manifestJson = "{}".toByteArray(),
            manifestDocumentName = "video-task1.biliglass.json",
            sink = sink,
        )

        assertTrue(result is DownloadExportResult.Failed)
        assertEquals(1, sink.createdUris.size)
        assertEquals(sink.createdUris, sink.deletedUris)
    }

    @Test
    fun exportDocumentsCleansUpCreatedDocumentsWhenManifestFails() {
        val videoFile = temporaryFolder.newFile("video.mp4").apply { writeBytes(ByteArray(4_096) { 7 }) }
        val sink = FakeDocumentSink(failCreateNumber = 2)

        val result = exportDocuments(
            treeUri = Uri.parse("content://test/tree"),
            videoFile = videoFile,
            videoMimeType = "video/mp4",
            videoDocumentName = "video-task1.mp4",
            manifestJson = "{}".toByteArray(),
            manifestDocumentName = "video-task1.biliglass.json",
            sink = sink,
        )

        assertTrue(result is DownloadExportResult.Failed)
        assertEquals(1, sink.createdUris.size)
        assertEquals(sink.createdUris, sink.deletedUris)
    }

    @Test
    fun exporterReturnsNoPermissionBeforeReadingFiles() {
        val context: Context = RuntimeEnvironment.getApplication()
        val manifestStore = DownloadManifestStore(
            mediaRoot = temporaryFolder.newFolder("media"),
            manifestDir = temporaryFolder.newFolder("manifests"),
        )
        val exporter = DownloadExporter(
            context,
            manifestStore,
            FakeExportPermissions(persisted = false),
        )
        val task = DownloadTask(
            id = "task-1",
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1TEST",
            title = "测试",
            state = DownloadTaskState.Completed,
            createdAt = 1L,
            updatedAt = 2L,
        )

        val result = exporter.export(
            treeUri = Uri.parse("content://test/tree"),
            task = task,
            manifest = null,
            localVideoFile = null,
        )

        assertEquals(DownloadExportResult.NoPermission, result)
    }

    private class FakeExportPermissions(
        var persisted: Boolean = false,
        var takeFailure: Exception? = null,
    ) : ExportDirectoryPermissions {
        var takeCalls = 0

        override fun takePersistable(context: Context, uri: Uri) {
            takeCalls++
            takeFailure?.let { throw it }
            persisted = true
        }

        override fun hasPersisted(context: Context, uri: Uri): Boolean = persisted
    }

    private class FakeDocumentSink(
        private val failCreateNumber: Int? = null,
        private val failWriteAfterBytes: Long? = null,
    ) : ExportDocumentSink {
        val createdNames = mutableListOf<String>()
        val createdUris = mutableListOf<Uri>()
        val deletedUris = mutableListOf<Uri>()
        val contents = mutableMapOf<Uri, ByteArrayOutputStream>()
        private var createAttempts = 0

        override fun createDocument(treeUri: Uri, mimeType: String, displayName: String): Uri? {
            createAttempts++
            if (createAttempts == failCreateNumber) throw IOException("create failed")
            val uri = Uri.parse("content://test/document/$createAttempts")
            createdNames += displayName
            createdUris += uri
            contents[uri] = ByteArrayOutputStream()
            return uri
        }

        override fun openOutputStream(documentUri: Uri): OutputStream? {
            val target = contents[documentUri] ?: return null
            val limit = failWriteAfterBytes ?: return target
            return object : OutputStream() {
                private var written = 0L

                override fun write(b: Int) {
                    if (written >= limit) throw IOException("write failed")
                    target.write(b)
                    written++
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (written + len > limit) {
                        val allowed = (limit - written).toInt().coerceAtLeast(0)
                        if (allowed > 0) target.write(b, off, allowed)
                        written += allowed
                        throw IOException("write failed")
                    }
                    target.write(b, off, len)
                    written += len
                }
            }
        }

        override fun deleteDocument(documentUri: Uri) {
            deletedUris += documentUri
        }
    }
}
