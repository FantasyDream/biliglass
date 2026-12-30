package dev.biliglass.data.offline

import dev.biliglass.data.download.DownloadTrackKind
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.video.Chapter
import dev.biliglass.data.video.ViewPoint
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

@Serializable
data class OfflineTrackSource(
    val trackId: String,
    val kind: String,
    val url: String? = null,
    val fallbackUrls: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val expectedBytes: Long = 0L,
    val qualityId: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val durationMs: Long? = null,
    val fileName: String? = null,
) {
    val allUrls: List<String>
        get() = (listOfNotNull(url) + fallbackUrls)
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
}

@Serializable
data class OfflineDownloadRequest(
    val owner: String,
    val contentKind: String = "video",
    val contentId: String,
    val cid: Long,
    val page: Int = 1,
    val title: String,
    val partTitle: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val selectedVideoQuality: Int? = null,
    val selectedAudioQuality: Int? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val tracks: List<OfflineTrackSource>,
    val playInfoJson: String? = null,
    val viewPoints: List<ViewPoint> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
)

@Serializable
data class OfflineManifestTrack(
    val trackId: String,
    val kind: String,
    val relativePath: String,
    val bytes: Long,
    val sha256: String,
    val qualityId: Int? = null,
    val codec: String? = null,
    val mimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val durationMs: Long? = null,
    val signature: String? = null,
)

@Serializable
data class OfflineManifest(
    val version: Int = 1,
    val taskId: String,
    val owner: String,
    val contentKind: String,
    val contentId: String,
    val cid: Long,
    val page: Int = 1,
    val title: String,
    val partTitle: String? = null,
    val coverUrl: String? = null,
    val durationMs: Long = 0L,
    val selectedVideoQuality: Int? = null,
    val selectedAudioQuality: Int? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val createdAt: Long,
    val completedAt: Long,
    val tracks: List<OfflineManifestTrack>,
    val coverRelativePath: String? = null,
    val danmakuRelativePath: String? = null,
    val subtitleRelativePaths: List<String> = emptyList(),
    val playInfoRelativePath: String? = null,
    val viewPoints: List<ViewPoint> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
) {
    val videoTrack: OfflineManifestTrack?
        get() = tracks.firstOrNull { it.kind == DownloadTrackKind.Video.stableKey }
    val audioTrack: OfflineManifestTrack?
        get() = tracks.firstOrNull { it.kind == DownloadTrackKind.Audio.stableKey }
}

@Serializable
data class OfflineTrackRuntime(
    val trackId: String,
    val etag: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val tempRelativePath: String? = null,
    val finalRelativePath: String? = null,
    val completed: Boolean = false,
    val failed: Boolean = false,
    val failureMessage: String? = null,
)

@Serializable
data class OfflineDownloadSidecar(
    val taskId: String,
    val owner: String,
    val request: OfflineDownloadRequest,
    val tracks: List<OfflineTrackRuntime> = emptyList(),
    val refreshCount: Int = 0,
    val failureReason: String? = null,
    val failureMessage: String? = null,
    val updatedAt: Long = 0L,
)

enum class OfflineIntegrityIssue {
    MissingFile,
    SizeMismatch,
    HashMismatch,
    InvalidPath,
    MissingVideo,
    Unreadable,
}

data class OfflineIssue(
    val taskId: String,
    val trackId: String?,
    val issue: OfflineIntegrityIssue,
    val detail: String,
)

data class OfflineAuditReport(
    val owner: String,
    val items: List<OfflineMediaItem>,
    val issues: List<OfflineIssue>,
    val orphanFiles: List<String>,
    val totalBytes: Long,
)

data class OfflineMediaItem(
    val taskId: String,
    val owner: String,
    val title: String,
    val partTitle: String?,
    val contentId: String,
    val cid: Long,
    val page: Int,
    val coverUrl: String?,
    val durationMs: Long,
    val totalBytes: Long,
    val completedAt: Long,
    val selectedVideoQuality: Int?,
    val selectedAudioQuality: Int?,
    val videoCodec: String?,
    val audioCodec: String?,
    val manifest: OfflineManifest,
    val valid: Boolean,
    val issues: List<OfflineIssue>,
    val coverFile: File? = null,
) {
    val hasSeparateAudio: Boolean get() = manifest.audioTrack != null
}

data class OfflinePlayableAssets(
    val coverFile: File? = null,
    val danmakuFile: File? = null,
    val playInfoFile: File? = null,
    val subtitleFiles: List<File> = emptyList(),
)

sealed interface OfflinePlayableResult {
    data class Success(
        val playable: dev.biliglass.playback.Playable,
        val manifest: OfflineManifest,
        val assets: OfflinePlayableAssets,
    ) : OfflinePlayableResult

    data class Failure(
        val message: String,
        val issue: OfflineIntegrityIssue? = null,
    ) : OfflinePlayableResult
}

data class OfflinePlaybackRequest(
    val taskId: String,
    val bvid: String? = null,
    val cid: Long,
    val page: Int = 1,
    val title: String,
    val videoFileUri: String,
    val audioFileUri: String? = null,
    val manifestId: String,
    val playable: dev.biliglass.playback.Playable,
)

object OfflineDownloadIdentity {
    fun taskIdFor(request: OfflineDownloadRequest): String {
        val trackFingerprint = request.tracks.sortedBy { it.trackId }.joinToString(",") { track ->
            "${track.trackId}:${track.kind}:${track.codec.orEmpty()}:${track.qualityId ?: 0}"
        }
        val raw = listOf(
            request.owner,
            request.contentKind,
            request.contentId,
            request.cid.toString(),
            request.page.toString(),
            request.selectedVideoQuality?.toString().orEmpty(),
            request.selectedAudioQuality?.toString().orEmpty(),
            request.videoCodec.orEmpty(),
            request.audioCodec.orEmpty(),
            trackFingerprint,
        ).joinToString("|")
        return "dl-" + sha256Hex(raw.toByteArray()).take(24)
    }

    fun trackId(kind: DownloadTrackKind, codec: String?, qualityId: Int?, suffix: String? = null): String {
        val parts = buildList {
            add(kind.stableKey)
            qualityId?.let { add(it.toString()) }
            codec?.takeIf { it.isNotBlank() }?.let { add(it.replace(Regex("[^A-Za-z0-9._-]"), "_")) }
            suffix?.takeIf { it.isNotBlank() }?.let { add(it.replace(Regex("[^A-Za-z0-9._-]"), "_")) }
        }
        return parts.joinToString("-")
    }
}

object OfflinePaths {
    fun normalize(relative: String?): String? = CachePolicy.normalizeRelativePath(relative)

    fun resolve(root: File, relative: String?): File? {
        val normalized = normalize(relative) ?: return null
        val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(canonicalRoot, normalized).canonicalFile }.getOrNull() ?: return null
        val rootPrefix = canonicalRoot.path + File.separator
        if (!target.path.startsWith(rootPrefix)) return null
        return target
    }

    fun fileNameFor(source: OfflineTrackSource): String {
        source.fileName?.takeIf {
            it.matches(Regex("[A-Za-z0-9._-]+")) && it != "." && it != ".."
        }?.let { return it }
        val extension = extensionFor(source.kind, source.mimeType, source.url, source.codec)
        val base = source.trackId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.isNotEmpty() && it != "." && it != ".." }
            ?: source.kind
        return if (base.endsWith(".$extension")) base else "$base.$extension"
    }

    private fun extensionFor(kind: String, mimeType: String?, url: String?, codec: String?): String {
        val mime = mimeType?.lowercase().orEmpty()
        val path = url.orEmpty().substringBefore('?').substringBefore('#').lowercase()
        return when {
            kind == DownloadTrackKind.Cover.stableKey -> when {
                mime.contains("png") || path.endsWith(".png") -> "png"
                mime.contains("webp") || path.endsWith(".webp") -> "webp"
                else -> "jpg"
            }
            kind == DownloadTrackKind.Danmaku.stableKey -> "so"
            kind == DownloadTrackKind.Subtitle.stableKey -> if (mime.contains("vtt") || path.endsWith(".vtt")) "vtt" else "json"
            mime.contains("mpegurl") || path.endsWith(".m3u8") -> "m3u8"
            mime.contains("flv") || path.endsWith(".flv") -> "flv"
            mime.contains("matroska") || path.endsWith(".mkv") -> "mkv"
            mime.contains("webm") || path.endsWith(".webm") -> "webm"
            kind == DownloadTrackKind.Audio.stableKey -> when {
                mime.contains("flac") || codec?.contains("flac", ignoreCase = true) == true -> "flac"
                mime.contains("opus") || codec?.contains("opus", ignoreCase = true) == true -> "opus"
                mime.contains("mpeg") -> "mp3"
                else -> "m4a"
            }
            path.endsWith(".m4s") -> "m4s"
            kind == DownloadTrackKind.Video.stableKey -> "mp4"
            else -> "bin"
        }
    }
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
