package dev.biliglass.data.download

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import dev.biliglass.BuildConfig
import dev.biliglass.data.download.DownloadTrackKind
import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.data.offline.LocalMediaValidator
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflineManifestTrack
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only Storage Access Framework provider for published offline videos and manifests.
 * Stable document IDs are derived from validated task IDs; raw filesystem paths are never accepted.
 */
class OfflineDocumentsProvider : DocumentsProvider() {
    private lateinit var manifestStore: DownloadManifestStore

    override fun onCreate(): Boolean {
        val appContext = context ?: return false
        manifestStore = DownloadManifestStore(
            mediaRoot = File(appContext.filesDir, "media"),
            manifestDir = File(appContext.filesDir, "offline/manifests"),
        )
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val columns = projection ?: DEFAULT_ROOT_PROJECTION
        val cursor = MatrixCursor(columns)
        val appContext = context ?: return cursor
        if (!isEnabled(appContext)) return cursor
        val row = cursor.newRow()
        columns.forEach { column ->
            val value: Any? = when (column) {
                DocumentsContract.Root.COLUMN_ROOT_ID -> ROOT_ID
                DocumentsContract.Root.COLUMN_DOCUMENT_ID -> ROOT_ID
                DocumentsContract.Root.COLUMN_TITLE -> "BiliGlass 离线"
                DocumentsContract.Root.COLUMN_SUMMARY -> "已下载的视频与离线清单"
                DocumentsContract.Root.COLUMN_ICON -> appContext.applicationInfo.icon
                DocumentsContract.Root.COLUMN_FLAGS ->
                    DocumentsContract.Root.FLAG_LOCAL_ONLY or
                        DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD or
                        DocumentsContract.Root.FLAG_SUPPORTS_RECENTS or
                        DocumentsContract.Root.FLAG_SUPPORTS_SEARCH
                DocumentsContract.Root.COLUMN_MIME_TYPES -> "video/*\napplication/json"
                DocumentsContract.Root.COLUMN_AVAILABLE_BYTES ->
                    runCatching { appContext.filesDir.usableSpace }.getOrDefault(0L).coerceAtLeast(0L)
                else -> null
            }
            row.add(column, value)
        }
        return cursor
    }

    override fun queryRecentDocuments(rootId: String, projection: Array<out String>?): Cursor {
        val columns = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(columns)
        if (!providerEnabled()) return cursor
        if (rootId != ROOT_ID) throw FileNotFoundException("$rootId not found")
        validManifests()
            .sortedByDescending { it.completedAt }
            .take(MAX_RECENT_DOCUMENTS)
            .forEach { manifest ->
                val descriptor = videoDescriptor(manifest) ?: return@forEach
                val row = cursor.newRow()
                columns.forEach { column -> row.add(column, descriptor.value(column)) }
            }
        return cursor
    }

    override fun querySearchDocuments(
        rootId: String,
        query: String,
        projection: Array<out String>?,
    ): Cursor {
        val columns = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(columns)
        if (!providerEnabled()) return cursor
        if (rootId != ROOT_ID) throw FileNotFoundException("$rootId not found")
        val needle = query.trim()
        if (needle.isEmpty()) return cursor
        validManifests()
            .filter { manifest ->
                manifest.title.contains(needle, ignoreCase = true) ||
                    manifest.partTitle?.contains(needle, ignoreCase = true) == true ||
                    manifest.contentId.contains(needle, ignoreCase = true) ||
                    manifest.taskId.contains(needle, ignoreCase = true)
            }
            .sortedByDescending { it.completedAt }
            .forEach { manifest ->
                val descriptors = listOfNotNull(
                    videoDescriptor(manifest),
                    manifestDescriptor(manifest),
                )
                descriptors.forEach { descriptor ->
                    val row = cursor.newRow()
                    columns.forEach { column -> row.add(column, descriptor.value(column)) }
                }
            }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        if (!providerEnabled()) throw FileNotFoundException("offline documents provider is disabled")
        val columns = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(columns)
        val descriptor = describeDocument(documentId) ?: throw FileNotFoundException("$documentId not found")
        val row = cursor.newRow()
        columns.forEach { column -> row.add(column, descriptor.value(column)) }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(columns)
        if (!providerEnabled()) return cursor
        val descriptors = when (parentDocumentId) {
            ROOT_ID -> listOf(
                DirectoryDescriptor(VIDEOS_DIR_ID, "视频", "已校验的离线视频"),
                DirectoryDescriptor(MANIFESTS_DIR_ID, "清单", "离线媒体与资源清单"),
            )
            VIDEOS_DIR_ID -> validManifests().mapNotNull { manifest ->
                val file = videoFile(manifest) ?: return@mapNotNull null
                val track = manifest.videoTrack ?: return@mapNotNull null
                FileDescriptor(
                    documentId = VIDEO_PREFIX + manifest.taskId,
                    displayName = displayNameFor(manifest, file),
                    mimeType = mimeTypeFor(track, file),
                    size = file.length(),
                    lastModified = manifest.completedAt,
                )
            }
            MANIFESTS_DIR_ID -> validManifests().map { manifest ->
                val manifestFile = manifestStore.manifestFile(manifest.taskId).takeIf { it.isFile }
                FileDescriptor(
                    documentId = MANIFEST_PREFIX + manifest.taskId,
                    displayName = manifestDisplayName(manifest),
                    mimeType = "application/json",
                    size = manifestFile?.length() ?: 0L,
                    lastModified = manifest.completedAt,
                )
            }
            else -> throw FileNotFoundException("$parentDocumentId not found")
        }
        descriptors.forEach { descriptor ->
            val row = cursor.newRow()
            columns.forEach { column -> row.add(column, descriptor.value(column)) }
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        if (!providerEnabled()) throw FileNotFoundException("offline documents provider is disabled")
        if (mode != "r" && mode != "rt") {
            throw UnsupportedOperationException("Offline documents are read-only")
        }
        return when {
            documentId.startsWith(VIDEO_PREFIX) -> {
                val taskId = taskIdFrom(documentId, VIDEO_PREFIX)
                val manifest = manifestStore.loadSync(taskId)
                    ?: throw FileNotFoundException("$documentId not found")
                val file = videoFile(manifest) ?: throw FileNotFoundException("$documentId not found")
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            documentId.startsWith(MANIFEST_PREFIX) -> {
                val taskId = taskIdFrom(documentId, MANIFEST_PREFIX)
                val manifest = manifestStore.loadSync(taskId)
                    ?: throw FileNotFoundException("$documentId not found")
                if (videoFile(manifest) == null) throw FileNotFoundException("$documentId not found")
                val file = manifestStore.manifestFile(taskId).takeIf { it.isFile }
                    ?: throw FileNotFoundException("$documentId not found")
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("$documentId not found")
        }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        if (!providerEnabled()) return false
        return when (parentDocumentId) {
            ROOT_ID -> documentId == VIDEOS_DIR_ID || documentId == MANIFESTS_DIR_ID ||
                (documentId.startsWith(VIDEO_PREFIX) && manifestForDocument(documentId, VIDEO_PREFIX) != null) ||
                (documentId.startsWith(MANIFEST_PREFIX) && manifestForDocument(documentId, MANIFEST_PREFIX) != null)
            VIDEOS_DIR_ID -> documentId.startsWith(VIDEO_PREFIX) &&
                manifestForDocument(documentId, VIDEO_PREFIX) != null
            MANIFESTS_DIR_ID -> documentId.startsWith(MANIFEST_PREFIX) &&
                manifestForDocument(documentId, MANIFEST_PREFIX) != null
            else -> false
        }
    }

    override fun getDocumentType(documentId: String): String {
        if (!providerEnabled()) throw FileNotFoundException("offline documents provider is disabled")
        return describeDocument(documentId)?.mimeType ?: throw FileNotFoundException("$documentId not found")
    }

    private fun providerEnabled(): Boolean {
        val appContext = context ?: return false
        return isEnabled(appContext)
    }

    private fun describeDocument(documentId: String): DocumentDescriptor? = when (documentId) {
        ROOT_ID -> DirectoryDescriptor(ROOT_ID, "BiliGlass 离线", "离线存储根目录")
        VIDEOS_DIR_ID -> DirectoryDescriptor(VIDEOS_DIR_ID, "视频", "已校验的离线视频")
        MANIFESTS_DIR_ID -> DirectoryDescriptor(MANIFESTS_DIR_ID, "清单", "离线媒体与资源清单")
        else -> when {
            documentId.startsWith(VIDEO_PREFIX) -> {
                val manifest = manifestForDocument(documentId, VIDEO_PREFIX) ?: return null
                val file = videoFile(manifest) ?: return null
                val track = manifest.videoTrack ?: return null
                FileDescriptor(
                    documentId = documentId,
                    displayName = displayNameFor(manifest, file),
                    mimeType = mimeTypeFor(track, file),
                    size = file.length(),
                    lastModified = manifest.completedAt,
                )
            }
            documentId.startsWith(MANIFEST_PREFIX) -> {
                val manifest = manifestForDocument(documentId, MANIFEST_PREFIX) ?: return null
                if (videoFile(manifest) == null) return null
                val file = manifestStore.manifestFile(manifest.taskId).takeIf { it.isFile } ?: return null
                FileDescriptor(
                    documentId = documentId,
                    displayName = manifestDisplayName(manifest),
                    mimeType = "application/json",
                    size = file.length(),
                    lastModified = manifest.completedAt,
                )
            }
            else -> null
        }
    }

    private fun manifestForDocument(documentId: String, prefix: String): OfflineManifest? {
        val taskId = runCatching { taskIdFrom(documentId, prefix) }.getOrNull() ?: return null
        val manifest = manifestStore.loadSync(taskId) ?: return null
        return manifest.takeIf { videoFile(it)?.isFile == true }
    }

    private fun validManifests(): List<OfflineManifest> = manifestStore.listSync()
        .filter { manifest -> validPrimaryTrack(manifest) }

    private fun validPrimaryTrack(manifest: OfflineManifest): Boolean {
        return videoFile(manifest) != null
    }

    private fun videoFile(manifest: OfflineManifest): File? {
        val track = manifest.videoTrack ?: return null
        val file = manifestStore.resolveMedia(track.relativePath)?.takeIf { it.isFile } ?: return null
        val length = runCatching { file.length() }.getOrNull() ?: return null
        if (track.bytes > 0L && length != track.bytes) return null
        if (track.bytes <= 0L && length <= 0L) return null
        val signature = LocalMediaValidator.detectSignature(file)
        if (LocalMediaValidator.isErrorDocument(signature)) return null
        if (!track.signature.isNullOrBlank() && track.signature != "unknown" && signature != track.signature) {
            return null
        }
        return file
    }

    private fun videoDescriptor(manifest: OfflineManifest): FileDescriptor? {
        val file = videoFile(manifest) ?: return null
        val track = manifest.videoTrack ?: return null
        return FileDescriptor(
            documentId = VIDEO_PREFIX + manifest.taskId,
            displayName = displayNameFor(manifest, file),
            mimeType = mimeTypeFor(track, file),
            size = file.length(),
            lastModified = manifest.completedAt,
        )
    }

    private fun manifestDescriptor(manifest: OfflineManifest): FileDescriptor? {
        if (videoFile(manifest) == null) return null
        val file = manifestStore.manifestFile(manifest.taskId).takeIf { it.isFile } ?: return null
        return FileDescriptor(
            documentId = MANIFEST_PREFIX + manifest.taskId,
            displayName = manifestDisplayName(manifest),
            mimeType = "application/json",
            size = file.length(),
            lastModified = manifest.completedAt,
        )
    }

    private fun taskIdFrom(documentId: String, prefix: String): String {
        if (!documentId.startsWith(prefix)) throw FileNotFoundException("invalid document id")
        val taskId = documentId.removePrefix(prefix)
        if (taskId.isBlank() || taskId.contains('/') || taskId.contains('\\') || taskId == ".." || taskId == ".") {
            throw FileNotFoundException("invalid document id")
        }
        return taskId
    }

    private fun displayNameFor(manifest: OfflineManifest, file: File): String {
        val title = buildString {
            append(manifest.title)
            manifest.partTitle?.takeIf { it.isNotBlank() && it != manifest.title }?.let { append(" - ").append(it) }
        }
        val base = sanitizeName(title).ifBlank { "offline-video" }
        val extension = file.extension.takeIf { it.isNotBlank() } ?: "mp4"
        return "$base.$extension"
    }

    private fun manifestDisplayName(manifest: OfflineManifest): String {
        val base = sanitizeName(manifest.title).ifBlank { manifest.taskId }
        return "$base.manifest.json"
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim()
        return if (cleaned.length <= 100) cleaned else cleaned.take(100)
    }

    private fun mimeTypeFor(track: OfflineManifestTrack, file: File): String {
        track.mimeType?.takeIf { it.contains('/') }?.let { return it }
        val extension = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: when (extension) {
                "flv" -> "video/x-flv"
                "mp4", "m4s" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                else -> "application/octet-stream"
            }
    }

    private sealed interface DocumentDescriptor {
        val documentId: String
        val displayName: String
        val mimeType: String
        fun value(column: String): Any?
    }

    private data class DirectoryDescriptor(
        override val documentId: String,
        override val displayName: String,
        val summary: String,
    ) : DocumentDescriptor {
        override val mimeType: String = DocumentsContract.Document.MIME_TYPE_DIR

        override fun value(column: String): Any? = when (column) {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID -> documentId
            DocumentsContract.Document.COLUMN_DISPLAY_NAME -> displayName
            DocumentsContract.Document.COLUMN_MIME_TYPE -> DocumentsContract.Document.MIME_TYPE_DIR
            DocumentsContract.Document.COLUMN_FLAGS -> 0
            DocumentsContract.Document.COLUMN_SIZE -> 0L
            DocumentsContract.Document.COLUMN_LAST_MODIFIED -> 0L
            else -> null
        }
    }

    private data class FileDescriptor(
        override val documentId: String,
        override val displayName: String,
        override val mimeType: String,
        val size: Long,
        val lastModified: Long,
    ) : DocumentDescriptor {
        override fun value(column: String): Any? = when (column) {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID -> documentId
            DocumentsContract.Document.COLUMN_DISPLAY_NAME -> displayName
            DocumentsContract.Document.COLUMN_MIME_TYPE -> mimeType
            DocumentsContract.Document.COLUMN_SIZE -> size
            DocumentsContract.Document.COLUMN_LAST_MODIFIED -> lastModified
            DocumentsContract.Document.COLUMN_FLAGS -> 0
            else -> null
        }
    }

    companion object {
        val SUGGESTED_AUTHORITY = "${BuildConfig.APPLICATION_ID}.offline.documents"
        private const val PREFERENCES_NAME = "offline_documents_provider"
        private const val KEY_ENABLED = "enabled"
        @Volatile
        private var processEnabled: Boolean? = null
        private const val MAX_RECENT_DOCUMENTS = 64
        private const val ROOT_ID = "root"
        private const val VIDEOS_DIR_ID = "videos"
        private const val MANIFESTS_DIR_ID = "manifests"
        private const val VIDEO_PREFIX = "video/"
        private const val MANIFEST_PREFIX = "manifest/"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_MIME_TYPES,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_ICON,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_SUMMARY,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID,
            DocumentsContract.Root.COLUMN_AVAILABLE_BYTES,
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        /** Defaults to disabled to match PiliPlus; every provider entry point re-checks the flag. */
        fun isEnabled(context: Context): Boolean = processEnabled ?: runCatching {
            val appContext = context.applicationContext
            appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)
        }.getOrDefault(false)

        fun setEnabled(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            processEnabled = enabled
            runCatching {
                appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_ENABLED, enabled)
                    .commit()
            }
            runCatching {
                val component = ComponentName(appContext, OfflineDocumentsProvider::class.java)
                val state = if (enabled) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                appContext.packageManager.setComponentEnabledSetting(
                    component,
                    state,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
