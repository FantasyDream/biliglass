package dev.biliglass.data.download

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.data.offline.LocalMediaValidator
import dev.biliglass.data.offline.OfflineIntegrityIssue
import dev.biliglass.data.offline.OfflineManifest
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

sealed interface DownloadExportResult {
    data class Success(val documentNames: List<String>) : DownloadExportResult

    data object NoPermission : DownloadExportResult

    data object FileMissing : DownloadExportResult

    data class Failed(val message: String) : DownloadExportResult
}

internal const val DOWNLOAD_EXPORT_BUFFER_SIZE = 32 * 1024

private const val DOWNLOAD_EXPORT_MIN_BUFFER_SIZE = 8 * 1024
private const val DOWNLOAD_EXPORT_MAX_BUFFER_SIZE = 64 * 1024
private const val DOWNLOAD_EXPORT_TITLE_MAX_BYTES = 180
private const val MANIFEST_MIME_TYPE = "application/json"
private const val MANIFEST_SUFFIX = ".biliglass.json"

internal interface ExportDocumentSink {
    fun createDocument(treeUri: Uri, mimeType: String, displayName: String): Uri?

    fun openOutputStream(documentUri: Uri): OutputStream?

    fun deleteDocument(documentUri: Uri)
}

internal class SafExportDocumentSink(
    private val resolver: ContentResolver,
) : ExportDocumentSink {
    override fun createDocument(treeUri: Uri, mimeType: String, displayName: String): Uri? =
        DocumentsContract.createDocument(resolver, treeUri, mimeType, displayName)

    override fun openOutputStream(documentUri: Uri): OutputStream? =
        resolver.openOutputStream(documentUri, "w")

    override fun deleteDocument(documentUri: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }
    }
}

class DownloadExporter(
    private val context: Context,
    private val manifestStore: DownloadManifestStore,
    private val permissions: ExportDirectoryPermissions = AndroidExportDirectoryPermissions,
) {
    private val documents = SafExportDocumentSink(context.contentResolver)

    fun export(
        treeUri: Uri,
        task: DownloadTask,
        manifest: OfflineManifest?,
        localVideoFile: File?,
        includeManifestJson: Boolean = true,
    ): DownloadExportResult {
        if (!runCatching { permissions.hasPersisted(context, treeUri) }.getOrDefault(false)) {
            return DownloadExportResult.NoPermission
        }
        val sourceManifest = manifest?.takeIf { it.taskId == task.id }
            ?: manifestStore.loadSync(task.id)
            ?: return DownloadExportResult.FileMissing
        val videoTrack = sourceManifest.videoTrack ?: return DownloadExportResult.FileMissing
        val videoFile = localVideoFile ?: manifestStore.resolveMedia(videoTrack.relativePath)
        if (videoFile == null || !videoFile.isFile) {
            return DownloadExportResult.FileMissing
        }
        val validation = LocalMediaValidator.validate(
            file = videoFile,
            expectedBytes = videoTrack.bytes,
            expectedSha256 = videoTrack.sha256,
            expectedSignature = videoTrack.signature,
            verifyHash = true,
        )
        if (!validation.valid) {
            return if (validation.issue == OfflineIntegrityIssue.MissingFile) {
                DownloadExportResult.FileMissing
            } else {
                DownloadExportResult.Failed("离线视频校验失败：${validation.detail}")
            }
        }
        if (LocalMediaValidator.isErrorDocument(validation.signature)) {
            return DownloadExportResult.Failed("离线视频文件内容无效")
        }
        val manifestJson = if (includeManifestJson) {
            manifestStore.readManifestJson(task.id)
                ?: return DownloadExportResult.Failed("无法读取离线清单")
        } else {
            null
        }
        val title = sourceManifest.title.ifBlank { task.title }
        val mimeType = safeVideoMimeType(videoTrack.mimeType)
        return exportDocuments(
            treeUri = treeUri,
            videoFile = videoFile,
            videoMimeType = mimeType,
            videoDocumentName = buildVideoDocumentName(title, task.id, mimeType),
            manifestJson = manifestJson,
            manifestDocumentName = if (includeManifestJson) buildManifestDocumentName(title, task.id) else null,
            sink = documents,
        )
    }
}

internal fun exportDocuments(
    treeUri: Uri,
    videoFile: File?,
    videoMimeType: String,
    videoDocumentName: String,
    manifestJson: ByteArray?,
    manifestDocumentName: String?,
    sink: ExportDocumentSink,
    bufferSize: Int = DOWNLOAD_EXPORT_BUFFER_SIZE,
): DownloadExportResult {
    if (videoFile == null || !videoFile.isFile) return DownloadExportResult.FileMissing
    val createdDocuments = mutableListOf<Uri>()
    val documentNames = mutableListOf<String>()
    val videoInput = try {
        FileInputStream(videoFile)
    } catch (_: FileNotFoundException) {
        return DownloadExportResult.FileMissing
    }
    try {
        videoInput.use { input ->
            val videoDocument = sink.createDocument(treeUri, videoMimeType, videoDocumentName)
                ?: throw IOException("无法创建导出文件")
            createdDocuments += videoDocument
            val videoOutput = sink.openOutputStream(videoDocument)
                ?: throw IOException("无法打开导出文件")
            videoOutput.use { output ->
                copyExportStream(input, output, bufferSize)
            }
            documentNames += videoDocumentName

            if (manifestJson != null && manifestDocumentName != null) {
                val manifestDocument = sink.createDocument(treeUri, MANIFEST_MIME_TYPE, manifestDocumentName)
                    ?: throw IOException("无法创建离线清单文件")
                createdDocuments += manifestDocument
                val manifestOutput = sink.openOutputStream(manifestDocument)
                    ?: throw IOException("无法打开离线清单文件")
                manifestOutput.use { output ->
                    ByteArrayInputStream(manifestJson).use { manifestInput ->
                        copyExportStream(manifestInput, output, bufferSize)
                    }
                }
                documentNames += manifestDocumentName
            }
        }
        return DownloadExportResult.Success(documentNames)
    } catch (_: SecurityException) {
        cleanupDocuments(sink, createdDocuments)
        return DownloadExportResult.NoPermission
    } catch (error: Exception) {
        cleanupDocuments(sink, createdDocuments)
        return DownloadExportResult.Failed(
            error.message?.takeIf { it.isNotBlank() } ?: "导出失败",
        )
    }
}

internal fun copyExportStream(
    input: InputStream,
    output: OutputStream,
    bufferSize: Int = DOWNLOAD_EXPORT_BUFFER_SIZE,
) {
    require(bufferSize in DOWNLOAD_EXPORT_MIN_BUFFER_SIZE..DOWNLOAD_EXPORT_MAX_BUFFER_SIZE) {
        "export buffer size must be between 8 KiB and 64 KiB"
    }
    val buffer = ByteArray(bufferSize)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read > 0) output.write(buffer, 0, read)
    }
    output.flush()
}

internal fun sanitizeExportTitle(rawTitle: String): String {
    val cleaned = rawTitle
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u007F]"), "_")
        .replace(Regex("\\.{2,}"), "_")
        .replace(Regex("\\s+"), " ")
        .trim()
    val limited = takeExportTitlePrefix(cleaned, DOWNLOAD_EXPORT_TITLE_MAX_BYTES)
        .trim()
        .trim('.', ' ', '_')
    return limited.ifBlank { "biliglass" }
}

internal fun buildVideoDocumentName(title: String, taskId: String, mimeType: String?): String {
    val extension = videoExtension(mimeType)
    return "${sanitizeExportTitle(title)}-${taskIdSuffix(taskId)}.$extension"
}

internal fun buildManifestDocumentName(title: String, taskId: String): String =
    "${sanitizeExportTitle(title)}-${taskIdSuffix(taskId)}$MANIFEST_SUFFIX"

internal fun safeVideoMimeType(mimeType: String?): String {
    val normalized = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return normalized.takeIf { it.matches(Regex("[a-z0-9.+-]+/[a-z0-9.+-]+")) } ?: "video/mp4"
}

private fun taskIdSuffix(taskId: String): String {
    val compact = taskId.filter { char ->
        char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9'
    }
    return compact.takeLast(8).ifEmpty { "task" }
}

private fun takeExportTitlePrefix(value: String, maxUtf8Bytes: Int): String {
    val result = StringBuilder()
    var index = 0
    var usedBytes = 0
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        val byteCount = when {
            codePoint <= 0x7F -> 1
            codePoint <= 0x7FF -> 2
            codePoint <= 0xFFFF -> 3
            else -> 4
        }
        if (usedBytes + byteCount > maxUtf8Bytes) break
        result.appendCodePoint(codePoint)
        index += Character.charCount(codePoint)
        usedBytes += byteCount
    }
    return result.toString()
}

private fun videoExtension(mimeType: String?): String {
    val normalized = safeVideoMimeType(mimeType)
    return when {
        normalized == "video/webm" -> "webm"
        normalized.contains("matroska") || normalized == "video/x-mkv" -> "mkv"
        normalized == "video/quicktime" -> "mov"
        normalized == "video/x-flv" -> "flv"
        normalized.contains("mpegurl") -> "m3u8"
        else -> "mp4"
    }
}

private fun cleanupDocuments(sink: ExportDocumentSink, documents: List<Uri>) {
    documents.asReversed().forEach { document ->
        runCatching { sink.deleteDocument(document) }
    }
}
