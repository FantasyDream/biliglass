package dev.biliglass.data.download

import dev.biliglass.data.offline.LocalMediaValidator
import dev.biliglass.data.offline.OfflineAssetStore
import dev.biliglass.data.offline.OfflineAuditReport
import dev.biliglass.data.offline.OfflineIntegrityIssue
import dev.biliglass.data.offline.OfflineIssue
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflineManifestTrack
import dev.biliglass.data.offline.OfflineMediaItem
import dev.biliglass.data.offline.OfflinePaths
import dev.biliglass.data.offline.OfflinePlayableResult
import dev.biliglass.data.offline.OfflinePlaybackRequest
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableValidator
import dev.biliglass.playback.TrackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Reads published offline manifests and exposes local-file playable models. */
class OfflineRepository(
    private val manifestStore: dev.biliglass.data.offline.DownloadManifestStore,
    val assetStore: OfflineAssetStore = OfflineAssetStore(manifestStore),
) {
    suspend fun list(
        owner: String,
        verifyHashes: Boolean = false,
    ): List<OfflineMediaItem> = withContext(Dispatchers.IO) {
        listSync(owner, verifyHashes)
    }

    fun listSync(
        owner: String,
        verifyHashes: Boolean = false,
    ): List<OfflineMediaItem> = manifestStore.listSync()
        .asSequence()
        .filter { it.owner == owner }
        .map { inspect(it, verifyHashes) }
        .filter { it.valid }
        .sortedByDescending { it.completedAt }
        .toList()

    suspend fun get(
        taskId: String,
        owner: String,
        verifyHashes: Boolean = true,
    ): OfflineMediaItem? = withContext(Dispatchers.IO) {
        val manifest = manifestStore.loadSync(taskId) ?: return@withContext null
        if (manifest.owner != owner) return@withContext null
        inspect(manifest, verifyHashes)
    }

    suspend fun audit(owner: String): OfflineAuditReport = withContext(Dispatchers.IO) {
        val manifests = manifestStore.listSync()
        val items = mutableListOf<OfflineMediaItem>()
        val issues = mutableListOf<OfflineIssue>()
        manifests.filter { it.owner == owner }.forEach { manifest ->
            val item = inspect(manifest, verifyHashes = true)
            items.add(item)
            issues.addAll(item.issues)
        }
        val referenced = manifests.flatMap(::manifestPaths)
            .mapNotNull(OfflinePaths::normalize)
            .toSet()
        val completedRoot = File(manifestStore.mediaRoot, "completed")
        val root = runCatching { manifestStore.mediaRoot.canonicalFile }.getOrNull()
        val orphans = if (completedRoot.isDirectory && root != null) {
            runCatching {
                completedRoot.walkTopDown()
                    .filter { it.isFile }
                    .mapNotNull { file ->
                        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
                        val relative = runCatching { canonical.relativeTo(root) }.getOrNull() ?: return@mapNotNull null
                        if (relative.path.startsWith("..")) return@mapNotNull null
                        OfflinePaths.normalize(relative.invariantSeparatorsPath)
                    }
                    .filter { it !in referenced }
                    .sorted()
                    .toList()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        OfflineAuditReport(
            owner = owner,
            items = items.sortedByDescending { it.completedAt },
            issues = issues,
            orphanFiles = orphans,
            totalBytes = items.filter { it.valid }.sumOf { it.totalBytes },
        )
    }

    suspend fun loadPlayable(
        taskId: String,
        owner: String,
        verifyIntegrity: Boolean = true,
    ): OfflinePlayableResult = withContext(Dispatchers.IO) {
        val manifest = manifestStore.load(taskId)
            ?: return@withContext OfflinePlayableResult.Failure("离线清单不存在", OfflineIntegrityIssue.MissingFile)
        if (manifest.owner != owner) {
            return@withContext OfflinePlayableResult.Failure("账号不匹配，无法播放该离线内容")
        }
        val videoTrack = manifest.videoTrack
            ?: return@withContext OfflinePlayableResult.Failure("清单缺少视频轨道", OfflineIntegrityIssue.MissingVideo)
        val videoFile = verifyAndResolve(videoTrack, verifyIntegrity)
        if (videoFile is TrackValidation.Failure) {
            return@withContext OfflinePlayableResult.Failure(videoFile.message, videoFile.issue)
        }
        val audioTrack = manifest.audioTrack
        val audioFile = if (audioTrack != null) {
            when (val result = verifyAndResolve(audioTrack, verifyIntegrity)) {
                is TrackValidation.Failure -> return@withContext OfflinePlayableResult.Failure(result.message, result.issue)
                is TrackValidation.Success -> result.file
            }
        } else {
            null
        }
        val videoPath = (videoFile as TrackValidation.Success).file
        val videoUrl = localFileUrl(videoPath)
        val audioUrl = audioFile?.let(::localFileUrl)
        val videoMediaTrack = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.LocalFile,
            codec = codecFor(videoTrack, audio = false),
            mimeType = videoTrack.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4",
            urls = listOf(videoUrl),
            codecs = videoTrack.codec,
            qualityId = videoTrack.qualityId,
            bandwidth = 0L,
            width = videoTrack.width,
            height = videoTrack.height,
            muxedAudio = audioTrack == null,
        )
        val tracks = mutableListOf(videoMediaTrack)
        if (audioTrack != null && audioUrl != null) {
            tracks.add(
                MediaTrack(
                    kind = TrackKind.Audio,
                    sourceKind = MediaSourceKind.LocalFile,
                    codec = codecFor(audioTrack, audio = true),
                    mimeType = audioTrack.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4",
                    urls = listOf(audioUrl),
                    codecs = audioTrack.codec,
                    qualityId = audioTrack.qualityId,
                    bandwidth = 0L,
                    channels = audioTrack.channels,
                    sampleRate = audioTrack.sampleRate,
                    muxedAudio = false,
                ),
            )
        }
        val durationMs = manifest.durationMs.takeIf { it > 0L }
            ?: maxOf(
                videoTrack.durationMs ?: 0L,
                audioTrack?.durationMs ?: 0L,
            )
        val playable = Playable(
            contentId = manifest.contentId,
            cid = manifest.cid,
            sourceKind = MediaSourceKind.LocalFile,
            tracks = tracks,
            headers = emptyMap(),
            expiresAtMillis = null,
            localManifestId = manifest.taskId,
            manifestUrl = null,
            timeBase = MediaTimeBase(
                durationMs = durationMs,
                videoDurationMs = videoTrack.durationMs ?: durationMs,
                audioDurationMs = audioTrack?.durationMs ?: durationMs,
            ),
        )
        PlayableValidator.validate(playable)?.let { error ->
            return@withContext OfflinePlayableResult.Failure(error.message, OfflineIntegrityIssue.Unreadable)
        }
        OfflinePlayableResult.Success(
            playable = playable,
            manifest = manifest,
            assets = assetStore.assetsFor(manifest, verifyIntegrity = verifyIntegrity),
        )
    }

    fun toPlaybackRequest(result: OfflinePlayableResult.Success): OfflinePlaybackRequest? {
        val video = result.playable.videoTracks.firstOrNull()?.primaryUrl ?: return null
        val audio = result.playable.audioTracks.firstOrNull()?.primaryUrl
        return OfflinePlaybackRequest(
            taskId = result.manifest.taskId,
            bvid = result.manifest.contentId.takeIf { it.startsWith("BV", ignoreCase = true) },
            cid = result.manifest.cid,
            page = result.manifest.page,
            title = result.manifest.title,
            videoFileUri = video,
            audioFileUri = audio,
            manifestId = result.manifest.taskId,
            playable = result.playable,
        )
    }

    private fun inspect(manifest: OfflineManifest, verifyHashes: Boolean): OfflineMediaItem {
        val issues = mutableListOf<OfflineIssue>()
        if (manifest.videoTrack == null) {
            issues.add(
                OfflineIssue(manifest.taskId, null, OfflineIntegrityIssue.MissingVideo, "清单缺少视频轨道"),
            )
        }
        manifest.tracks.forEach { track ->
            val file = manifestStore.resolveMedia(track.relativePath)
            if (file == null) {
                issues.add(
                    OfflineIssue(manifest.taskId, track.trackId, OfflineIntegrityIssue.InvalidPath, "文件路径越界"),
                )
                return@forEach
            }
            val validation = LocalMediaValidator.validate(
                file = file,
                expectedBytes = track.bytes,
                expectedSha256 = track.sha256,
                expectedSignature = track.signature,
                verifyHash = verifyHashes,
            )
            if (!validation.valid) {
                issues.add(
                    OfflineIssue(
                        manifest.taskId,
                        track.trackId,
                        validation.issue ?: OfflineIntegrityIssue.Unreadable,
                        validation.detail,
                    ),
                )
            } else if (track.kind != DownloadTrackKind.Subtitle.stableKey &&
                LocalMediaValidator.isErrorDocument(validation.signature)
            ) {
                issues.add(
                    OfflineIssue(
                        manifest.taskId,
                        track.trackId,
                        OfflineIntegrityIssue.HashMismatch,
                        "文件内容是错误页或非媒体文本",
                    ),
                )
            }
        }
        val requiredValid = issues.none { issue ->
            val track = issue.trackId?.let { id -> manifest.tracks.firstOrNull { it.trackId == id } }
            val optional = track?.kind?.let(DownloadTrackKind::fromStableKey) in setOf(
                DownloadTrackKind.Cover,
                DownloadTrackKind.Danmaku,
                DownloadTrackKind.Subtitle,
            )
            !optional
        }
        val totalBytes = manifest.tracks.sumOf { it.bytes.coerceAtLeast(0L) }
        return OfflineMediaItem(
            taskId = manifest.taskId,
            owner = manifest.owner,
            title = manifest.title,
            partTitle = manifest.partTitle,
            contentId = manifest.contentId,
            cid = manifest.cid,
            page = manifest.page,
            coverUrl = manifest.coverUrl,
            durationMs = manifest.durationMs,
            totalBytes = totalBytes,
            completedAt = manifest.completedAt,
            selectedVideoQuality = manifest.selectedVideoQuality,
            selectedAudioQuality = manifest.selectedAudioQuality,
            videoCodec = manifest.videoCodec,
            audioCodec = manifest.audioCodec,
            manifest = manifest,
            valid = requiredValid,
            issues = issues,
            coverFile = manifest.coverRelativePath
                ?.let(manifestStore::resolveMedia)
                ?.takeIf { it.isFile },
        )
    }

    private sealed interface TrackValidation {
        data class Success(val file: File) : TrackValidation
        data class Failure(val message: String, val issue: OfflineIntegrityIssue) : TrackValidation
    }

    private fun verifyAndResolve(track: OfflineManifestTrack, verifyIntegrity: Boolean): TrackValidation {
        val file = manifestStore.resolveMedia(track.relativePath)
            ?: return TrackValidation.Failure("离线文件路径无效", OfflineIntegrityIssue.InvalidPath)
        val validation = LocalMediaValidator.validate(
            file = file,
            expectedBytes = track.bytes,
            expectedSha256 = track.sha256,
            expectedSignature = track.signature,
            verifyHash = verifyIntegrity,
        )
        if (!validation.valid) {
            return TrackValidation.Failure(
                "离线文件校验失败：${track.trackId} (${validation.detail})",
                validation.issue ?: OfflineIntegrityIssue.Unreadable,
            )
        }
        if (LocalMediaValidator.isErrorDocument(validation.signature)) {
            return TrackValidation.Failure(
                "离线文件内容不是有效媒体：${track.trackId}",
                OfflineIntegrityIssue.HashMismatch,
            )
        }
        return TrackValidation.Success(file)
    }

    private fun codecFor(track: OfflineManifestTrack, audio: Boolean): MediaCodec {
        val rawCodec = track.codec?.trim()?.lowercase().orEmpty()
        val explicit = when {
            rawCodec == "avc" || rawCodec.startsWith("avc") || rawCodec.startsWith("h264") -> MediaCodec.Avc
            rawCodec == "hevc" || rawCodec.startsWith("hvc") || rawCodec.startsWith("hev") ||
                rawCodec.startsWith("h265") -> MediaCodec.Hevc
            rawCodec == "av1" || rawCodec.startsWith("av01") -> MediaCodec.Av1
            rawCodec == "vp9" || rawCodec.startsWith("vp09") -> MediaCodec.Vp9
            rawCodec == "aac" || rawCodec.startsWith("mp4a") || rawCodec.startsWith("aac") -> MediaCodec.Aac
            rawCodec == "eac3" || rawCodec == "ec-3" -> MediaCodec.Eac3
            rawCodec == "opus" || rawCodec.startsWith("opus") -> MediaCodec.Opus
            rawCodec == "flac" || rawCodec.startsWith("flac") -> MediaCodec.Flac
            else -> null
        }
        if (explicit != null) return explicit
        val mime = track.mimeType?.takeIf { it.isNotBlank() }
            ?: if (audio) "audio/mp4" else "video/mp4"
        val inferred = MediaCodec.fromFields(mime, track.codec, null)
        return if (inferred is MediaCodec.Unknown) {
            if (audio) MediaCodec.Aac else MediaCodec.Avc
        } else {
            inferred
        }
    }

    private fun manifestPaths(manifest: OfflineManifest): List<String> = buildList {
        manifest.tracks.forEach { add(it.relativePath) }
        manifest.coverRelativePath?.let(::add)
        manifest.danmakuRelativePath?.let(::add)
        manifest.playInfoRelativePath?.let(::add)
        addAll(manifest.subtitleRelativePaths)
    }

    private fun localFileUrl(file: File): String {
        val raw = file.toURI().toASCIIString()
        return if (raw.startsWith("file:/") && !raw.startsWith("file:///")) {
            "file:///" + raw.removePrefix("file:/")
        } else {
            raw
        }
    }
}
