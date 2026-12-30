package dev.biliglass.data.download

import dev.biliglass.BiliGlassApp
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.offline.DiskSpaceChecker
import dev.biliglass.data.offline.DownloadConcurrencyPolicy
import dev.biliglass.data.offline.DownloadManifestStore
import dev.biliglass.data.offline.HttpRangeDownloader
import dev.biliglass.data.offline.LocalMediaValidator
import dev.biliglass.data.offline.OfflineDownloadIdentity
import dev.biliglass.data.offline.OfflineDownloadRequest
import dev.biliglass.data.offline.OfflineDownloadSidecar
import dev.biliglass.data.offline.OfflineFileOps
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflineManifestTrack
import dev.biliglass.data.offline.OfflinePaths
import dev.biliglass.data.offline.OfflineTrackRuntime
import dev.biliglass.data.offline.OfflineTrackSource
import dev.biliglass.data.offline.RangeDownloadOutcome
import dev.biliglass.data.offline.RangeDownloadRequest
import dev.biliglass.data.offline.RangeFailureReason
import dev.biliglass.data.offline.sha256Hex
import dev.biliglass.data.playback.PlayUrlRepository
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.video.Chapter
import dev.biliglass.data.video.ViewPoint
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class DownloadFailureReason(val label: String) {
    Network("网络中断"),
    DiskFull("存储空间不足"),
    Expired("下载地址已过期"),
    Forbidden("没有下载权限或地址失效"),
    AccountMismatch("账号已切换，任务已暂停"),
    Integrity("文件校验失败"),
    NotFound("下载内容不存在"),
    Unknown("下载失败"),
    Cancelled("已取消"),
}

data class DownloadTaskProgress(
    val taskId: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val activeTrackId: String? = null,
    val failureReason: DownloadFailureReason? = null,
    val failureMessage: String? = null,
)

data class DownloadListItem(
    val task: DownloadTask,
    val manifest: OfflineManifest? = null,
    val partTitle: String? = null,
    val coverUrl: String? = null,
    val coverFile: File? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val activeTrackId: String? = null,
    val failureReason: DownloadFailureReason? = null,
    val failureMessage: String? = null,
) {
    val taskId: String get() = task.id
    val state: DownloadTaskState get() = task.state
    val fraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

sealed interface DownloadEnqueueResult {
    data class Enqueued(val taskId: String) : DownloadEnqueueResult
    data class Existing(val taskId: String, val state: DownloadTaskState) : DownloadEnqueueResult
    data class Rejected(val message: String) : DownloadEnqueueResult
}

fun interface DownloadLinkResolver {
    suspend fun resolve(request: OfflineDownloadRequest): OfflineDownloadRequest?
}

class PlayableDownloadResolver(
    private val playUrlRepository: PlayUrlRepository,
    private val role: AccountRole = AccountRole.Video,
) : DownloadLinkResolver {
    override suspend fun resolve(request: OfflineDownloadRequest): OfflineDownloadRequest? {
        if (request.contentId.isBlank() || request.cid <= 0L) return null
        val result = playUrlRepository.load(
            bvid = request.contentId,
            cid = request.cid,
            role = role,
            preferredQuality = request.selectedVideoQuality ?: 80,
        )
        val playable = (result as? ApiResult.Success)?.value ?: return null
        val subtitleCount = request.tracks.count { it.kind == DownloadTrackKind.Subtitle.stableKey }
        val danmakuCount = request.tracks.count { it.kind == DownloadTrackKind.Danmaku.stableKey }
        val resolvedCoverUrl = request.coverUrl
            ?: request.tracks.firstOrNull { it.kind == DownloadTrackKind.Cover.stableKey }?.url
        return OfflineDownloadRequestFactory.fromPlayable(
            playable = playable,
            owner = request.owner,
            title = request.title,
            partTitle = request.partTitle,
            contentKind = request.contentKind,
            page = request.page,
            coverUrl = resolvedCoverUrl,
            playInfoJson = request.playInfoJson,
            preferredVideoQualityId = request.selectedVideoQuality,
            preferredVideoCodec = request.videoCodec,
            preferredAudioQualityId = request.selectedAudioQuality,
            preferredAudioCodec = request.audioCodec,
            includeSubtitles = subtitleCount > 0,
            includeDanmaku = danmakuCount > 0,
            danmakuSegmentCount = danmakuCount.takeIf { it > 0 },
            durationMsOverride = request.durationMs.takeIf { it > 0L },
        )?.copy(
            selectedAudioQuality = request.selectedAudioQuality,
            viewPoints = request.viewPoints,
            chapters = request.chapters,
        )
    }
}

object OfflineDownloadRequestFactory {
    private val videoCodecOrder = listOf(MediaCodec.Avc, MediaCodec.Hevc, MediaCodec.Av1, MediaCodec.Vp9)
    private val audioCodecOrder = listOf(MediaCodec.Aac, MediaCodec.Opus, MediaCodec.Flac, MediaCodec.Eac3)

    fun fromPlayable(
        playable: Playable,
        owner: String,
        title: String,
        partTitle: String? = null,
        contentKind: String = "video",
        page: Int = 1,
        coverUrl: String? = null,
        playInfoJson: String? = null,
        preferredVideoQualityId: Int? = null,
        preferredVideoCodec: String? = null,
        preferredAudioQualityId: Int? = null,
        preferredAudioCodec: String? = null,
        includeSubtitles: Boolean = true,
        includeDanmaku: Boolean = true,
        danmakuSegmentCount: Int? = null,
        durationMsOverride: Long? = null,
        extraTracks: List<OfflineTrackSource> = emptyList(),
    ): OfflineDownloadRequest? {
        if (owner.isBlank() || playable.contentId.isBlank() || playable.cid <= 0L) return null
        val durationMs = durationMsOverride?.takeIf { it > 0L } ?: playable.timeBase.durationMs
        val videoPool = playable.videoTracks.filter(OfflineAssetPlanner::isDownloadableOfflineTrack)
        val requestedVideos = videoPool.filter { track ->
            (preferredVideoQualityId == null || track.qualityId == preferredVideoQualityId) &&
                OfflineAssetPlanner.codecNameEquals(track, preferredVideoCodec)
        }
        val video = requestedVideos.ifEmpty { videoPool }
            .sortedWith(
                compareByDescending<MediaTrack> { it.qualityId ?: -1 }
                    .thenBy { videoCodecOrder.indexOf(it.codec).let { index -> if (index < 0) videoCodecOrder.size else index } }
                    .thenByDescending { it.bandwidth },
            )
            .firstOrNull() ?: return null
        val videoUrl = video.primaryUrl.orEmpty()
        val audio = if (video.muxedAudio) {
            null
        } else {
            val audioPool = playable.audioTracks
                .filter { OfflineAssetPlanner.isDownloadableOfflineTrack(it) && it.primaryUrl != videoUrl }
            val requestedAudios = audioPool.filter { track ->
                (preferredAudioQualityId == null || track.qualityId == preferredAudioQualityId) &&
                    OfflineAssetPlanner.codecNameEquals(track, preferredAudioCodec)
            }
            requestedAudios.ifEmpty { audioPool }
                .sortedWith(
                    compareByDescending<MediaTrack> { it.qualityId ?: -1 }
                        .thenBy { audioCodecOrder.indexOf(it.codec).let { index -> if (index < 0) audioCodecOrder.size else index } }
                        .thenByDescending { it.bandwidth },
                )
                .firstOrNull()
        }
        val tracks = mutableListOf<OfflineTrackSource>()
        tracks.add(
            OfflineTrackSource(
                trackId = OfflineDownloadIdentity.trackId(
                    DownloadTrackKind.Video,
                    video.codecs ?: video.codec.name,
                    video.qualityId,
                ),
                kind = DownloadTrackKind.Video.stableKey,
                url = videoUrl,
                fallbackUrls = video.fallbackUrls,
                headers = playable.headers,
                expectedBytes = 0L,
                qualityId = video.qualityId,
                codec = video.codecs ?: video.codec.name,
                mimeType = video.mimeType,
                width = video.width,
                height = video.height,
                durationMs = durationMs.takeIf { it > 0L },
            ),
        )
        audio?.let { track ->
            tracks.add(
                OfflineTrackSource(
                    trackId = OfflineDownloadIdentity.trackId(
                        DownloadTrackKind.Audio,
                        track.codecs ?: track.codec.name,
                        track.qualityId,
                    ),
                    kind = DownloadTrackKind.Audio.stableKey,
                    url = track.primaryUrl,
                    fallbackUrls = track.fallbackUrls,
                    headers = playable.headers,
                    expectedBytes = 0L,
                    qualityId = track.qualityId,
                    codec = track.codecs ?: track.codec.name,
                    mimeType = track.mimeType,
                    sampleRate = track.sampleRate,
                    channels = track.channels,
                    durationMs = durationMs.takeIf { it > 0L },
                ),
            )
        }
        coverUrl?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { url ->
            tracks.add(
                OfflineTrackSource(
                    trackId = "cover",
                    kind = DownloadTrackKind.Cover.stableKey,
                    url = url,
                    headers = playable.headers,
                ),
            )
        }
        if (includeSubtitles) {
            tracks.addAll(OfflineAssetPlanner.subtitleTracks(playable))
        }
        if (includeDanmaku) {
            tracks.addAll(
                OfflineAssetPlanner.danmakuTracks(
                    cid = playable.cid,
                    contentId = playable.contentId,
                    durationMs = durationMs,
                    segmentCount = danmakuSegmentCount,
                ),
            )
        }
        if (extraTracks.isNotEmpty()) tracks.addAll(extraTracks)
        return OfflineDownloadRequest(
            owner = owner,
            contentKind = contentKind,
            contentId = playable.contentId,
            cid = playable.cid,
            page = page,
            title = title,
            partTitle = partTitle,
            coverUrl = coverUrl,
            durationMs = durationMs,
            selectedVideoQuality = video.qualityId,
            selectedAudioQuality = audio?.qualityId,
            videoCodec = video.codecs ?: video.codec.name,
            audioCodec = audio?.let { it.codecs ?: it.codec.name },
            tracks = tracks,
            playInfoJson = playInfoJson,
        )
    }
}

/**
 * Persistent download queue: at most [DownloadConcurrencyPolicy.maxConcurrent] tasks run at a
 * time, each task is single-flight, and completed media is published only after validation.
 */
class DownloadManager(
    private val store: DownloadLocalStore,
    val manifestStore: DownloadManifestStore,
    private val downloader: HttpRangeDownloader,
    private val concurrencyPolicy: DownloadConcurrencyPolicy = DownloadConcurrencyPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val ownerProvider: () -> String,
    private val ownerChanges: Flow<String>? = null,
    private val resolver: DownloadLinkResolver? = null,
    scope: CoroutineScope? = null,
    private val diskSpaceChecker: DiskSpaceChecker = DiskSpaceChecker.Default,
    private val metadataResolver: OfflineDownloadMetadataResolver? = null,
) {
    private val ownsScope = scope == null
    private val managerScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val pendingQueue = ArrayDeque<String>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val taskMutexes = ConcurrentHashMap<String, Mutex>()
    private val taskGenerations = ConcurrentHashMap<String, Long>()
    private val enqueueMutex = Mutex()
    private var ownerObserver: Job? = null
    @Volatile private var foregroundBufferLow = false

    private val _progress = MutableStateFlow<Map<String, DownloadTaskProgress>>(emptyMap())
    val progress: StateFlow<Map<String, DownloadTaskProgress>> = _progress.asStateFlow()
    private val _items = MutableStateFlow<List<DownloadListItem>>(emptyList())
    val items: StateFlow<List<DownloadListItem>> = _items.asStateFlow()

    fun setForegroundBufferingLow(low: Boolean) {
        foregroundBufferLow = low
        schedule()
    }

    suspend fun recover(): List<DownloadListItem> {
        val owner = ownerProvider()
        val result = recoverForOwner(owner)
        startOwnerObserver()
        return result
    }

    suspend fun refresh(): List<DownloadListItem> {
        val owner = ownerProvider()
        refreshItemsInternal(owner)
        return _items.value
    }

    suspend fun enqueue(request: OfflineDownloadRequest): DownloadEnqueueResult = enqueueMutex.withLock {
        if (request.owner.isBlank() || request.contentId.isBlank() || request.cid <= 0L) {
            return@withLock DownloadEnqueueResult.Rejected("下载参数无效")
        }
        if (request.owner != ownerProvider()) {
            return@withLock DownloadEnqueueResult.Rejected("当前账号与下载账号不一致")
        }
        startOwnerObserver()
        if (request.title.isBlank()) {
            return@withLock DownloadEnqueueResult.Rejected("下载标题不能为空")
        }
        val normalizedTracks = normalizeTracks(request.tracks)
        if (normalizedTracks.isEmpty()) {
            return@withLock DownloadEnqueueResult.Rejected("没有可下载的轨道")
        }
        val normalized = request.copy(
            tracks = normalizedTracks,
            viewPoints = request.viewPoints.map { it.copy(cover = null) },
            chapters = request.chapters.map { it.copy(cover = null) },
        )
        val taskId = OfflineDownloadIdentity.taskIdFor(normalized)
        val existing = store.task(taskId)
        if (existing != null) {
            val state = if (existing.state == DownloadTaskState.Completed && manifestStore.loadSync(taskId) == null) {
                store.setTaskState(taskId, DownloadTaskState.NeedsRepair, clock())
                DownloadTaskState.NeedsRepair
            } else {
                existing.state
            }
            return@withLock DownloadEnqueueResult.Existing(taskId, state)
        }
        val now = clock()
        val tempDirRel = CachePolicy.downloadTempDir(taskId)
        val finalDirRel = finalDirectoryRelative(normalized.contentKind, normalized.contentId, taskId)
        store.saveTask(
            id = taskId,
            owner = normalized.owner,
            contentKind = normalized.contentKind,
            contentId = normalized.contentId,
            title = normalized.title,
            state = DownloadTaskState.Queued,
            now = now,
        )
        val runtimeTracks = mutableListOf<OfflineTrackRuntime>()
        normalized.tracks.forEach { source ->
            val fileName = OfflinePaths.fileNameFor(source)
            val tempRel = "$tempDirRel/$fileName"
            val finalRel = "$finalDirRel/$fileName"
            store.saveTrack(
                taskId = taskId,
                trackId = source.trackId,
                kind = DownloadTrackKind.fromStableKey(source.kind),
                tempRelativePath = tempRel,
                finalRelativePath = null,
                expectedBytes = source.expectedBytes.coerceAtLeast(0L),
                downloadedBytes = 0L,
                state = DownloadTrackState.Pending,
                now = now,
            )
            runtimeTracks.add(
                OfflineTrackRuntime(
                    trackId = source.trackId,
                    tempRelativePath = tempRel,
                    finalRelativePath = finalRel,
                ),
            )
        }
        manifestStore.saveSidecar(
            OfflineDownloadSidecar(
                taskId = taskId,
                owner = normalized.owner,
                request = normalized,
                tracks = runtimeTracks,
                updatedAt = now,
            ),
        )
        _progress.update { current ->
            current + (taskId to DownloadTaskProgress(taskId = taskId))
        }
        enqueuePending(taskId)
        refreshItemsInternal(ownerProvider())
        schedule()
        DownloadEnqueueResult.Enqueued(taskId)
    }

    suspend fun pause(taskId: String): Boolean {
        val task = lockFor(taskId).withLock {
            val current = store.task(taskId) ?: return@withLock null
            if (current.state == DownloadTaskState.Completed) return@withLock null
            if (current.owner != ownerProvider()) return@withLock null
            val nextGeneration = taskGenerations.getOrDefault(taskId, 0L) + 1L
            taskGenerations[taskId] = nextGeneration
            removePending(taskId)
            store.setTaskState(taskId, DownloadTaskState.Paused, clock())
            _progress.update { map ->
                val progress = map[taskId] ?: DownloadTaskProgress(taskId)
                map + (taskId to progress.copy(bytesPerSecond = 0L, failureReason = null, failureMessage = null))
            }
            requestCancelActiveJob(taskId)
            current
        } ?: return false
        refreshItemsInternal(task.owner)
        return true
    }

    suspend fun resume(taskId: String): Boolean = queueExisting(taskId)

    suspend fun retry(taskId: String): Boolean = queueExisting(taskId)

    suspend fun cancel(taskId: String): Boolean {
        val task = store.task(taskId) ?: return false
        if (task.state == DownloadTaskState.Completed) return false
        if (task.owner != ownerProvider()) return false
        taskGenerations[taskId] = taskGenerations.getOrDefault(taskId, 0L) + 1L
        removePending(taskId)
        cancelActiveJobAndWait(taskId)
        val latest = store.task(taskId) ?: return false
        if (latest.state == DownloadTaskState.Completed) return false
        lockFor(taskId).withLock {
            val tempDir = manifestStore.resolveMedia(CachePolicy.downloadTempDir(taskId))
            tempDir?.deleteRecursively()
            val finalDir = manifestStore.resolveMedia(finalDirectoryRelative(latest.contentKind, latest.contentId, taskId))
            finalDir?.deleteRecursively()
            pruneEmptyCompletedParents(finalDir?.parentFile)
            manifestStore.delete(taskId)
            store.deleteTask(taskId)
            _progress.update { it - taskId }
            refreshItemsInternal(latest.owner)
        }
        return true
    }

    suspend fun delete(taskId: String): Boolean {
        val task = store.task(taskId) ?: return false
        if (task.owner != ownerProvider()) return false
        taskGenerations[taskId] = taskGenerations.getOrDefault(taskId, 0L) + 1L
        removePending(taskId)
        cancelActiveJobAndWait(taskId)
        lockFor(taskId).withLock {
            val tempDir = manifestStore.resolveMedia(CachePolicy.downloadTempDir(taskId))
            tempDir?.deleteRecursively()
            val finalDir = manifestStore.resolveMedia(finalDirectoryRelative(task.contentKind, task.contentId, taskId))
            finalDir?.deleteRecursively()
            pruneEmptyCompletedParents(finalDir?.parentFile)
            manifestStore.delete(taskId)
            store.deleteTask(taskId)
            _progress.update { it - taskId }
            refreshItemsInternal(task.owner)
        }
        return true
    }

    suspend fun clearCompleted(owner: String = ownerProvider()): Int {
        var count = 0
        store.tasks(owner)
            .filter { it.state == DownloadTaskState.Completed }
            .forEach { task -> if (delete(task.id)) count++ }
        return count
    }

    fun close() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        synchronized(queueLock) { pendingQueue.clear() }
        ownerObserver?.cancel()
        ownerObserver = null
        if (ownsScope) managerScope.cancel()
    }

    private fun startOwnerObserver() {
        val changes = ownerChanges ?: return
        if (ownerObserver != null) return
        ownerObserver = managerScope.launch {
            changes.map { it }.distinctUntilChanged().collect { newOwner ->
                pauseTasksNotOwned(newOwner)
                recoverForOwner(newOwner)
            }
        }
    }

    private suspend fun pauseTasksNotOwned(newOwner: String) {
        val candidates = linkedSetOf<String>()
        activeJobs.keys.forEach { candidates.add(it) }
        val drained = synchronized(queueLock) {
            candidates.addAll(pendingQueue)
            val ids = pendingQueue.toList()
            pendingQueue.clear()
            ids
        }
        store.allTasks()
            .filter { it.owner != newOwner && it.state in setOf(DownloadTaskState.Queued, DownloadTaskState.Downloading) }
            .forEach { candidates.add(it.id) }
        val now = clock()
        candidates.forEach { taskId ->
            val task = store.task(taskId) ?: return@forEach
            if (task.owner == newOwner) return@forEach
            if (task.state != DownloadTaskState.Completed) {
                taskGenerations[taskId] = taskGenerations.getOrDefault(taskId, 0L) + 1L
                val sidecar = manifestStore.loadSidecar(taskId)
                if (sidecar != null) {
                    manifestStore.saveSidecar(
                        sidecar.copy(
                            failureReason = DownloadFailureReason.AccountMismatch.name,
                            failureMessage = DownloadFailureReason.AccountMismatch.label,
                            updatedAt = now,
                        ),
                    )
                }
                store.setTaskState(taskId, DownloadTaskState.NeedsPermission, now)
                _progress.update { map ->
                    val current = map[taskId] ?: DownloadTaskProgress(taskId)
                    map + (taskId to current.copy(
                        bytesPerSecond = 0L,
                        failureReason = DownloadFailureReason.AccountMismatch,
                        failureMessage = DownloadFailureReason.AccountMismatch.label,
                    ))
                }
                activeJobs.remove(taskId)?.cancel()
            }
        }
        drained.forEach { id ->
            val task = store.task(id)
            if (task != null && task.owner == newOwner && task.state == DownloadTaskState.Queued) {
                enqueuePending(id)
            }
        }
        refreshItemsInternal(newOwner)
    }

    private suspend fun recoverForOwner(owner: String): List<DownloadListItem> {
        val root = manifestStore.mediaRoot
        val authorized = root.isDirectory || root.mkdirs()
        if (authorized) {
            manifestStore.manifestDir.mkdirs()
            manifestStore.stateDir.mkdirs()
            store.tasks(owner).forEach { task ->
                if (task.state == DownloadTaskState.Queued || task.state == DownloadTaskState.Downloading) {
                    restoreInterruptedPublish(task)
                }
            }
        }
        store.recover(
            owner = owner,
            rootAuthorized = authorized,
            files = RootedDownloadFileSystem(root),
            now = clock(),
        )
        if (authorized) {
            manifestStore.listSync()
                .filter { it.owner == owner }
                .forEach { manifest -> reconcileManifest(manifest) }
            store.tasks(owner).forEach { task ->
                if (task.state == DownloadTaskState.Completed && manifestStore.loadSync(task.id) == null) {
                    store.setTaskState(task.id, DownloadTaskState.NeedsRepair, clock())
                }
            }
            store.tasks(owner).forEach { task ->
                if (activeJobs.containsKey(task.id)) return@forEach
                when (task.state) {
                    DownloadTaskState.Queued,
                    DownloadTaskState.Downloading,
                    -> {
                        if (task.state != DownloadTaskState.Queued) {
                            store.setTaskState(task.id, DownloadTaskState.Queued, clock())
                        }
                        enqueuePending(task.id)
                    }
                    else -> Unit
                }
            }
        }
        refreshItemsInternal(owner)
        schedule()
        return _items.value
    }

    /** If the process died after moving temp→final but before publishing the manifest, roll back. */
    private fun restoreInterruptedPublish(task: DownloadTask) {
        if (manifestStore.loadSync(task.id) != null) return
        if (manifestStore.loadSidecarSync(task.id) == null) return
        val tempDir = manifestStore.resolveMedia(CachePolicy.downloadTempDir(task.id)) ?: return
        val finalDir = manifestStore.resolveMedia(
            finalDirectoryRelative(task.contentKind, task.contentId, task.id),
        ) ?: return
        if (tempDir.exists() || !finalDir.isDirectory) return
        OfflineFileOps.moveAtomic(finalDir, tempDir)
    }

    private suspend fun reconcileManifest(manifest: OfflineManifest) {
        val existing = store.task(manifest.taskId)
        if (existing != null && existing.owner != manifest.owner) return
        val now = clock()
        if (existing == null) {
            store.saveTask(
                id = manifest.taskId,
                owner = manifest.owner,
                contentKind = manifest.contentKind,
                contentId = manifest.contentId,
                title = manifest.title,
                state = DownloadTaskState.Completed,
                now = manifest.completedAt.takeIf { it > 0L } ?: now,
            )
        } else {
            store.setTaskState(manifest.taskId, DownloadTaskState.Completed, now)
        }
        manifest.tracks.forEach { track ->
            store.saveTrack(
                taskId = manifest.taskId,
                trackId = track.trackId,
                kind = DownloadTrackKind.fromStableKey(track.kind),
                tempRelativePath = null,
                finalRelativePath = track.relativePath,
                expectedBytes = track.bytes,
                downloadedBytes = track.bytes,
                state = DownloadTrackState.Completed,
                now = now,
            )
        }
        store.pruneTracks(manifest.taskId, manifest.tracks.map { it.trackId })
        manifestStore.deleteSidecar(manifest.taskId)
        _progress.update { it - manifest.taskId }
    }

    private suspend fun queueExisting(taskId: String): Boolean {
        var task = store.task(taskId) ?: return false
        val currentOwner = ownerProvider()
        if (task.owner != currentOwner) {
            val now = clock()
            val sidecar = manifestStore.loadSidecar(taskId)
            if (sidecar != null) {
                manifestStore.saveSidecar(
                    sidecar.copy(
                        failureReason = DownloadFailureReason.AccountMismatch.name,
                        failureMessage = DownloadFailureReason.AccountMismatch.label,
                        updatedAt = now,
                    ),
                )
            }
            store.setTaskState(taskId, DownloadTaskState.NeedsPermission, now)
            refreshItemsInternal(task.owner)
            return false
        }
        if (task.state == DownloadTaskState.Completed) return false
        val active = activeJobs[taskId]
        if (active != null) {
            if (task.state == DownloadTaskState.Queued || task.state == DownloadTaskState.Downloading) {
                return true
            }
            if (currentCoroutineContext()[Job] !== active) {
                try {
                    active.join()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    Unit
                }
                activeJobs.remove(taskId, active)
            }
            task = store.task(taskId) ?: return false
            if (task.state == DownloadTaskState.Completed) return false
        }
        if (pendingContains(taskId)) return true
        if (manifestStore.loadSidecar(taskId) == null) {
            store.setTaskState(taskId, DownloadTaskState.NeedsRepair, clock())
            _progress.update { map ->
                val current = map[taskId] ?: DownloadTaskProgress(taskId)
                map + (taskId to current.copy(
                    failureReason = DownloadFailureReason.Integrity,
                    failureMessage = "缺少续传信息，请重新添加下载",
                ))
            }
            refreshItemsInternal(task.owner)
            return false
        }
        store.setTaskState(taskId, DownloadTaskState.Queued, clock())
        val sidecar = manifestStore.loadSidecar(taskId)
        if (sidecar != null && (sidecar.failureReason != null || sidecar.failureMessage != null)) {
            manifestStore.saveSidecar(sidecar.copy(failureReason = null, failureMessage = null, updatedAt = clock()))
        }
        _progress.update { map ->
            val current = map[taskId] ?: DownloadTaskProgress(taskId)
            map + (taskId to current.copy(failureReason = null, failureMessage = null, bytesPerSecond = 0L))
        }
        enqueuePending(taskId)
        refreshItemsInternal(task.owner)
        schedule()
        return true
    }

    private fun schedule() {
        synchronized(queueLock) {
            val limit = concurrencyPolicy.effectiveLimit(foregroundBufferLow)
            while (activeJobs.size < limit && pendingQueue.isNotEmpty()) {
                val taskId = pendingQueue.removeFirst()
                if (activeJobs.containsKey(taskId)) continue
                val job = managerScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        runTask(taskId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        val task = store.task(taskId)
                        if (task != null && task.state != DownloadTaskState.Completed) {
                            markTaskState(
                                taskId = taskId,
                                owner = task.owner,
                                state = DownloadTaskState.Failed,
                                reason = DownloadFailureReason.Unknown,
                                message = "下载任务异常终止",
                                generation = taskGenerations[taskId] ?: 0L,
                            )
                        }
                    }
                }
                activeJobs[taskId] = job
                job.invokeOnCompletion {
                    activeJobs.remove(taskId, job)
                    schedule()
                }
                job.start()
            }
        }
    }

    private suspend fun runTask(taskId: String) {
        currentCoroutineContext().ensureActive()
        val task = store.task(taskId) ?: return
        if (task.state != DownloadTaskState.Queued && task.state != DownloadTaskState.Downloading) return
        if (task.owner != ownerProvider()) {
            markTaskState(
                taskId,
                task.owner,
                DownloadTaskState.NeedsPermission,
                DownloadFailureReason.AccountMismatch,
                DownloadFailureReason.AccountMismatch.label,
                taskGenerations[taskId] ?: 0L,
            )
            return
        }
        val generation = taskGenerations.getOrDefault(taskId, 0L)
        val loadedSidecar = manifestStore.loadSidecar(taskId)
        if (loadedSidecar == null) {
            markTaskState(
                taskId,
                task.owner,
                DownloadTaskState.Failed,
                DownloadFailureReason.Integrity,
                "缺少下载配置",
                generation,
            )
            return
        }
        var sidecar: OfflineDownloadSidecar = loadedSidecar
        store.setTaskState(taskId, DownloadTaskState.Downloading, clock())
        updateProgress(taskId, sidecar) { it.copy(failureReason = null, failureMessage = null, bytesPerSecond = 0L) }
        refreshItemsInternal(task.owner)

        val tempDirRel = CachePolicy.downloadTempDir(taskId)
        val finalDirRel = finalDirectoryRelative(task.contentKind, task.contentId, taskId)
        var lastPersistAt = 0L

        for (initialSource in sidecar.request.tracks) {
            if (!isCurrent(taskId, generation)) return
            if (ownerProvider() != task.owner) {
                markTaskState(
                    taskId,
                    task.owner,
                    DownloadTaskState.NeedsPermission,
                    DownloadFailureReason.AccountMismatch,
                    DownloadFailureReason.AccountMismatch.label,
                    generation,
                )
                return
            }
            var source = sidecar.request.tracks.firstOrNull { it.trackId == initialSource.trackId } ?: initialSource
            var attemptCount = 0
            var trackDone = false
            while (!trackDone) {
                currentCoroutineContext().ensureActive()
                if (!isCurrent(taskId, generation)) return
                attemptCount++
                val runtimeMap = sidecar.tracks.associateBy { it.trackId }.toMutableMap()
                var runtime = runtimeMap[source.trackId]
                    ?: OfflineTrackRuntime(
                        trackId = source.trackId,
                        tempRelativePath = "$tempDirRel/${OfflinePaths.fileNameFor(source)}",
                        finalRelativePath = "$finalDirRel/${OfflinePaths.fileNameFor(source)}",
                    )
                val tempRel = runtime.tempRelativePath ?: "$tempDirRel/${OfflinePaths.fileNameFor(source)}"
                val finalRel = runtime.finalRelativePath ?: "$finalDirRel/${OfflinePaths.fileNameFor(source)}"
                val tempFile = manifestStore.resolveMedia(tempRel)
                if (tempFile == null) {
                    markTaskState(
                        taskId,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "临时文件路径无效",
                        generation,
                    )
                    return
                }
                if (isRuntimeComplete(source, runtime, tempFile)) {
                    trackDone = true
                    continue
                }
                val urls = source.allUrls
                val expired = urls.isNotEmpty() && urls.all { isExpiredUrl(it, clock()) }
                var observedEtag: String? = runtime.etag
                val outcome = if (expired) {
                    RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.RemoteRejected,
                        message = "下载地址已过期",
                        retryable = true,
                    )
                } else if (urls.isEmpty()) {
                    RangeDownloadOutcome.Failure(RangeFailureReason.InvalidRequest, "轨道缺少下载地址")
                } else {
                    var lastTime = 0L
                    var lastBytes = if (tempFile.isFile) tempFile.length() else 0L
                    var speed = 0L
                    val completedTrackIds = sidecar.tracks
                        .filter { it.trackId != source.trackId && it.completed }
                        .mapTo(HashSet()) { it.trackId }
                    val baseCompleted = sidecar.tracks
                        .filter { it.trackId != source.trackId && it.completed }
                        .sumOf { it.downloadedBytes.coerceAtLeast(0L) }
                    val pendingExpected = sidecar.request.tracks
                        .filter { it.trackId != source.trackId && it.trackId !in completedTrackIds }
                        .sumOf { it.expectedBytes.coerceAtLeast(0L) }
                    downloader.download(
                        request = RangeDownloadRequest(
                            urls = urls,
                            destination = tempFile,
                            headers = source.headers,
                            expectedBytes = source.expectedBytes,
                            existingEtag = runtime.etag,
                            reserveBytes = concurrencyPolicy.reserveBytes,
                            diskSpaceChecker = diskSpaceChecker,
                        ),
                        onEtag = { etag -> observedEtag = etag },
                    ) { downloaded, total ->
                        val now = clock()
                        if (lastTime > 0L && now > lastTime) {
                            val elapsed = now - lastTime
                            if (elapsed >= 200L) {
                                speed = ((downloaded - lastBytes) * 1000L / elapsed).coerceAtLeast(0L)
                                lastBytes = downloaded
                                lastTime = now
                            }
                        } else {
                            lastTime = now
                            lastBytes = downloaded
                        }
                        val currentTotal = total.takeIf { it > 0L }
                            ?: source.expectedBytes.takeIf { it > 0L }
                            ?: downloaded
                        val taskTotal = baseCompleted + currentTotal + pendingExpected
                        _progress.update { map ->
                            map + (
                                taskId to DownloadTaskProgress(
                                    taskId = taskId,
                                    downloadedBytes = baseCompleted + downloaded,
                                    totalBytes = if (taskTotal > 0L) taskTotal else baseCompleted + downloaded,
                                    bytesPerSecond = speed,
                                    activeTrackId = source.trackId,
                                )
                            )
                        }
                        val nowPersist = clock()
                        if (nowPersist - lastPersistAt >= 500L) {
                            lastPersistAt = nowPersist
                            managerScope.launch {
                                if (isCurrent(taskId, generation)) {
                                    runCatching {
                                        store.saveTrack(
                                            taskId = taskId,
                                            trackId = source.trackId,
                                            kind = DownloadTrackKind.fromStableKey(source.kind),
                                            tempRelativePath = tempRel,
                                            finalRelativePath = null,
                                            expectedBytes = source.expectedBytes.coerceAtLeast(0L),
                                            downloadedBytes = downloaded.coerceAtLeast(0L),
                                            state = DownloadTrackState.Downloading,
                                            now = clock(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!isCurrent(taskId, generation)) return
                when (outcome) {
                    is RangeDownloadOutcome.Completed -> {
                        val result = outcome.result
                        runtime = runtime.copy(
                            etag = result.etag,
                            totalBytes = result.totalBytes,
                            downloadedBytes = result.bytesWritten,
                            tempRelativePath = tempRel,
                            finalRelativePath = finalRel,
                            completed = true,
                        )
                        runtimeMap[source.trackId] = runtime
                        sidecar = sidecar.copy(
                            tracks = runtimeMap.values.toList(),
                            failureReason = null,
                            failureMessage = null,
                            updatedAt = clock(),
                        )
                        manifestStore.saveSidecar(sidecar)
                        store.saveTrack(
                            taskId = taskId,
                            trackId = source.trackId,
                            kind = DownloadTrackKind.fromStableKey(source.kind),
                            tempRelativePath = tempRel,
                            finalRelativePath = null,
                            expectedBytes = source.expectedBytes.takeIf { it > 0L } ?: result.totalBytes,
                            downloadedBytes = result.bytesWritten,
                            state = DownloadTrackState.Downloading,
                            now = clock(),
                        )
                        trackDone = true
                    }
                    is RangeDownloadOutcome.Failure -> {
                        val failedBytes = if (tempFile.isFile) tempFile.length().coerceAtLeast(0L) else runtime.downloadedBytes
                        val nextEtag = observedEtag?.takeIf { it.isNotBlank() } ?: runtime.etag
                        if (runtime.etag != nextEtag || runtime.downloadedBytes != failedBytes) {
                            runtime = runtime.copy(
                                etag = nextEtag,
                                downloadedBytes = failedBytes,
                                tempRelativePath = tempRel,
                                finalRelativePath = finalRel,
                            )
                            runtimeMap[source.trackId] = runtime
                            sidecar = sidecar.copy(
                                tracks = runtimeMap.values.toList(),
                                updatedAt = clock(),
                            )
                            manifestStore.saveSidecar(sidecar)
                        }
                        val mapped = mapFailureReason(outcome)
                        val trackKind = DownloadTrackKind.fromStableKey(source.kind)
                        val optional = trackKind in OPTIONAL_DOWNLOAD_TRACK_KINDS
                        if ((mapped == DownloadFailureReason.Expired || mapped == DownloadFailureReason.Forbidden) &&
                            sidecar.refreshCount < 1 && resolver != null && attemptCount <= 2
                        ) {
                            val refreshed = resolver.resolve(sidecar.request)
                            if (refreshed != null) {
                                val nextTracks = refreshed.tracks.map { fresh ->
                                    val existingRuntime = runtimeMap[fresh.trackId]
                                        ?: runtimeMap.values.firstOrNull { it.trackId == fresh.trackId }
                                    val fileName = OfflinePaths.fileNameFor(fresh)
                                    existingRuntime ?: OfflineTrackRuntime(
                                        trackId = fresh.trackId,
                                        tempRelativePath = "$tempDirRel/$fileName",
                                        finalRelativePath = "$finalDirRel/$fileName",
                                    )
                                }
                                sidecar = sidecar.copy(
                                    request = refreshed,
                                    tracks = nextTracks,
                                    refreshCount = sidecar.refreshCount + 1,
                                    updatedAt = clock(),
                                )
                                manifestStore.saveSidecar(sidecar)
                                source = refreshed.tracks.firstOrNull { it.trackId == source.trackId }
                                    ?: refreshed.tracks.firstOrNull { it.kind == source.kind }
                                    ?: source
                                continue
                            }
                        }
                        if (optional && mapped != DownloadFailureReason.DiskFull) {
                            val failedBytes = if (tempFile.isFile) tempFile.length().coerceAtLeast(0L) else 0L
                            runtime = runtime.copy(
                                etag = observedEtag?.takeIf { it.isNotBlank() } ?: runtime.etag,
                                failed = true,
                                failureMessage = outcome.message,
                                downloadedBytes = failedBytes,
                            )
                            runtimeMap[source.trackId] = runtime
                            sidecar = sidecar.copy(
                                tracks = runtimeMap.values.toList(),
                                updatedAt = clock(),
                            )
                            manifestStore.saveSidecar(sidecar)
                            store.saveTrack(
                                taskId = taskId,
                                trackId = source.trackId,
                                kind = trackKind,
                                tempRelativePath = tempRel,
                                finalRelativePath = null,
                                expectedBytes = source.expectedBytes.coerceAtLeast(0L),
                                downloadedBytes = failedBytes,
                                state = DownloadTrackState.Failed,
                                now = clock(),
                            )
                            trackDone = true
                            continue
                        }
                        val nextState = if (mapped == DownloadFailureReason.DiskFull) {
                            DownloadTaskState.Paused
                        } else {
                            DownloadTaskState.Failed
                        }
                        markTaskState(
                            taskId = taskId,
                            owner = task.owner,
                            state = nextState,
                            reason = mapped,
                            message = outcome.message,
                            generation = generation,
                        )
                        return
                    }
                }
            }
        }
        sidecar = enrichMetadata(sidecar, task.id, generation)
        if (!isCurrent(taskId, generation)) return
        publish(task, sidecar, generation)
    }

    /**
     * Player metadata is optional enrichment. A failed request or malformed payload must leave the
     * downloaded media eligible to publish with whatever chapter data was already supplied.
     */
    private suspend fun enrichMetadata(
        sidecar: OfflineDownloadSidecar,
        taskId: String,
        generation: Long,
    ): OfflineDownloadSidecar {
        val request = sidecar.request
        var viewPoints = request.viewPoints.map { it.copy(cover = null) }
        var chapters = request.chapters.map { it.copy(cover = null) }
        if (viewPoints.isEmpty() || chapters.isEmpty()) {
            val extras = metadataResolver?.let { resolver ->
                try {
                    resolver.resolve(request.contentId, request.cid, AccountRole.Video)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
            if (extras != null) {
                if (viewPoints.isEmpty()) {
                    viewPoints = extras.viewPoints.map { it.copy(cover = null) }
                }
                if (chapters.isEmpty()) {
                    chapters = extras.chapters.map { it.copy(cover = null) }
                }
            }
        }
        val normalizedRequest = request.copy(
            viewPoints = viewPoints,
            chapters = chapters,
        )
        if (normalizedRequest == request) return sidecar
        val enriched = sidecar.copy(
            request = normalizedRequest,
            updatedAt = clock(),
        )
        if (isCurrent(taskId, generation)) {
            try {
                manifestStore.saveSidecar(enriched)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // The in-memory sidecar is sufficient to publish; retry can recover from disk later.
            }
        }
        return enriched
    }

    private suspend fun publish(
        task: DownloadTask,
        sidecar: OfflineDownloadSidecar,
        generation: Long,
    ) {
        lockFor(task.id).withLock {
            if (!isCurrent(task.id, generation)) return
            if (ownerProvider() != task.owner) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.NeedsPermission,
                    DownloadFailureReason.AccountMismatch,
                    DownloadFailureReason.AccountMismatch.label,
                    generation,
                )
                return
            }
            val now = clock()
            val tempDirRel = CachePolicy.downloadTempDir(task.id)
            val finalDirRel = finalDirectoryRelative(task.contentKind, task.contentId, task.id)
            val tempDir = manifestStore.resolveMedia(tempDirRel)
            val finalDir = manifestStore.resolveMedia(finalDirRel)
            if (tempDir == null || !tempDir.isDirectory) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.Failed,
                    DownloadFailureReason.Integrity,
                    "临时下载目录不存在",
                    generation,
                )
                return
            }
            if (finalDir == null) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.Failed,
                    DownloadFailureReason.Integrity,
                    "离线目录无效",
                    generation,
                )
                return
            }
            if (finalDir.exists()) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.NeedsRepair,
                    DownloadFailureReason.Integrity,
                    "目标目录已存在，请删除后重试",
                    generation,
                )
                return
            }
            val runtimeById = sidecar.tracks.associateBy { it.trackId }
            val manifestTracks = mutableListOf<OfflineManifestTrack>()
            val downloadedFiles = mutableMapOf<String, File>()
            sourceLoop@ for (source in sidecar.request.tracks) {
                val trackKind = DownloadTrackKind.fromStableKey(source.kind)
                val optional = trackKind in OPTIONAL_DOWNLOAD_TRACK_KINDS
                val runtime = runtimeById[source.trackId]
                if (optional && runtime?.failed == true) {
                    saveFailedOptionalTrack(task.id, source, trackKind, now)
                    continue@sourceLoop
                }
                val tempRel = runtime?.tempRelativePath ?: "$tempDirRel/${OfflinePaths.fileNameFor(source)}"
                val tempFile = manifestStore.resolveMedia(tempRel)
                if (tempFile == null || !tempFile.isFile) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "离线文件缺失：${source.trackId}",
                        generation,
                    )
                    return
                }
                val length = tempFile.length()
                if (source.expectedBytes > 0L && length != source.expectedBytes) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "文件长度校验失败：${source.trackId}",
                        generation,
                    )
                    return
                }
                if (length <= 0L) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "离线文件为空：${source.trackId}",
                        generation,
                    )
                    return
                }
                val validation = LocalMediaValidator.validate(
                    file = tempFile,
                    expectedBytes = length,
                    expectedSha256 = null,
                    verifyHash = false,
                )
                if (!validation.valid) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        validation.detail,
                        generation,
                    )
                    return
                }
                val signature = LocalMediaValidator.detectSignature(tempFile)
                val allowJsonSubtitle = trackKind == DownloadTrackKind.Subtitle &&
                    tempFile.extension.equals("json", ignoreCase = true)
                if (LocalMediaValidator.isErrorDocument(signature) && !allowJsonSubtitle) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "下载内容不是有效媒体，可能为登录页或错误响应：${source.trackId}",
                        generation,
                    )
                    return
                }
                val sha256 = runCatching { tempFile.sha256Hex() }.getOrNull()
                if (sha256 == null) {
                    if (optional) {
                        saveFailedOptionalTrack(task.id, source, trackKind, now)
                        continue@sourceLoop
                    }
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "无法计算文件校验和",
                        generation,
                    )
                    return
                }
                manifestTracks.add(
                    OfflineManifestTrack(
                        trackId = source.trackId,
                        kind = source.kind,
                        relativePath = "$finalDirRel/${tempFile.name}",
                        bytes = length,
                        sha256 = sha256,
                        qualityId = source.qualityId,
                        codec = source.codec,
                        mimeType = source.mimeType,
                        width = source.width,
                        height = source.height,
                        sampleRate = source.sampleRate,
                        channels = source.channels,
                        durationMs = source.durationMs,
                        signature = signature,
                    ),
                )
                downloadedFiles[source.trackId] = tempFile
            }
            if (manifestTracks.none { it.kind == DownloadTrackKind.Video.stableKey }) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.Failed,
                    DownloadFailureReason.Integrity,
                    "离线清单缺少视频轨道",
                    generation,
                )
                return
            }
            val danmakuTracks = manifestTracks.filter { it.kind == DownloadTrackKind.Danmaku.stableKey }
            val danmakuRelative: String? = when {
                danmakuTracks.isEmpty() -> null
                danmakuTracks.size == 1 -> danmakuTracks.single().relativePath
                else -> {
                    val mergedFile = File(tempDir, "danmaku.so")
                    val merged = runCatching {
                        mergedFile.outputStream().use { output ->
                            danmakuTracks.forEach { track ->
                                val segment = downloadedFiles[track.trackId]
                                    ?: error("missing danmaku segment ${track.trackId}")
                                segment.inputStream().use { input -> input.copyTo(output) }
                            }
                        }
                        mergedFile.length() > 0L
                    }.getOrDefault(false)
                    val mergedSha = if (merged) runCatching { mergedFile.sha256Hex() }.getOrNull() else null
                    if (merged && mergedSha != null) {
                        val segmentIds = danmakuTracks.mapTo(HashSet()) { it.trackId }
                        manifestTracks.removeAll { it.kind == DownloadTrackKind.Danmaku.stableKey }
                        manifestTracks.add(
                            OfflineManifestTrack(
                                trackId = "danmaku-merged",
                                kind = DownloadTrackKind.Danmaku.stableKey,
                                relativePath = "$finalDirRel/${mergedFile.name}",
                                bytes = mergedFile.length(),
                                sha256 = mergedSha,
                                mimeType = "application/octet-stream",
                                signature = LocalMediaValidator.detectSignature(mergedFile),
                            ),
                        )
                        segmentIds.forEach { id ->
                            downloadedFiles.remove(id)?.delete()
                        }
                        "$finalDirRel/${mergedFile.name}"
                    } else {
                        runCatching { mergedFile.delete() }
                        danmakuTracks.first().relativePath
                    }
                }
            }
            var playInfoRelative: String? = null
            sidecar.request.playInfoJson?.let { raw ->
                val playInfoFile = File(tempDir, "playinfo.json")
                val written = runCatching { playInfoFile.writeText(raw) }.isSuccess
                if (!written) {
                    markTaskState(
                        task.id,
                        task.owner,
                        DownloadTaskState.Failed,
                        DownloadFailureReason.Integrity,
                        "无法写入离线取流信息",
                        generation,
                    )
                    return
                }
                playInfoRelative = "$finalDirRel/playinfo.json"
            }
            if (!OfflineFileOps.moveAtomic(tempDir, finalDir)) {
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.NeedsRepair,
                    DownloadFailureReason.Integrity,
                    "离线文件发布失败",
                    generation,
                )
                return
            }
            val manifest = OfflineManifest(
                taskId = task.id,
                owner = sidecar.owner,
                contentKind = sidecar.request.contentKind,
                contentId = sidecar.request.contentId,
                cid = sidecar.request.cid,
                page = sidecar.request.page,
                title = sidecar.request.title,
                partTitle = sidecar.request.partTitle,
                coverUrl = sidecar.request.coverUrl,
                durationMs = sidecar.request.durationMs,
                selectedVideoQuality = sidecar.request.selectedVideoQuality,
                selectedAudioQuality = sidecar.request.selectedAudioQuality,
                videoCodec = sidecar.request.videoCodec,
                audioCodec = sidecar.request.audioCodec,
                createdAt = task.createdAt,
                completedAt = now,
                tracks = manifestTracks,
                coverRelativePath = manifestTracks.firstOrNull { it.kind == DownloadTrackKind.Cover.stableKey }?.relativePath,
                danmakuRelativePath = danmakuRelative,
                subtitleRelativePaths = manifestTracks.filter { it.kind == DownloadTrackKind.Subtitle.stableKey }.map { it.relativePath },
                playInfoRelativePath = playInfoRelative,
                viewPoints = sidecar.request.viewPoints,
                chapters = sidecar.request.chapters,
            )
            val manifestSaved = runCatching { manifestStore.save(manifest) }.isSuccess
            if (!manifestSaved) {
                OfflineFileOps.moveAtomic(finalDir, tempDir)
                markTaskState(
                    task.id,
                    task.owner,
                    DownloadTaskState.NeedsRepair,
                    DownloadFailureReason.Integrity,
                    "离线清单发布失败",
                    generation,
                )
                return
            }
            taskGenerations[task.id] = taskGenerations.getOrDefault(task.id, 0L) + 1L
            store.setTaskState(task.id, DownloadTaskState.Completed, now)
            manifestTracks.forEach { track ->
                store.saveTrack(
                    taskId = task.id,
                    trackId = track.trackId,
                    kind = DownloadTrackKind.fromStableKey(track.kind),
                    tempRelativePath = null,
                    finalRelativePath = track.relativePath,
                    expectedBytes = track.bytes,
                    downloadedBytes = track.bytes,
                    state = DownloadTrackState.Completed,
                    now = now,
                )
            }
            store.pruneTracks(task.id, manifestTracks.map { it.trackId })
            manifestStore.deleteSidecar(task.id)
            _progress.update { it - task.id }
            refreshItemsInternal(task.owner)
        }
    }

    private suspend fun saveFailedOptionalTrack(
        taskId: String,
        source: OfflineTrackSource,
        kind: DownloadTrackKind,
        now: Long,
    ) {
        store.saveTrack(
            taskId = taskId,
            trackId = source.trackId,
            kind = kind,
            tempRelativePath = null,
            finalRelativePath = null,
            expectedBytes = source.expectedBytes.coerceAtLeast(0L),
            downloadedBytes = 0L,
            state = DownloadTrackState.Failed,
            now = now,
        )
    }

    private suspend fun markTaskState(
        taskId: String,
        owner: String,
        state: DownloadTaskState,
        reason: DownloadFailureReason,
        message: String,
        generation: Long,
    ) {
        if (!isCurrent(taskId, generation)) return
        val task = store.task(taskId) ?: return
        if (task.owner != owner) return
        val now = clock()
        val sidecar = manifestStore.loadSidecar(taskId)
        if (sidecar != null) {
            manifestStore.saveSidecar(
                sidecar.copy(
                    failureReason = reason.name,
                    failureMessage = message,
                    updatedAt = now,
                ),
            )
        }
        store.setTaskState(taskId, state, now)
        _progress.update { map ->
            val current = map[taskId] ?: DownloadTaskProgress(taskId)
            map + (taskId to current.copy(
                bytesPerSecond = 0L,
                failureReason = reason,
                failureMessage = message,
            ))
        }
        refreshItemsInternal(owner)
    }

    private suspend fun refreshItemsInternal(owner: String) {
        if (owner != ownerProvider()) return
        val tasks = store.tasks(owner)
        val items = tasks.map { task ->
            val manifest = if (task.state == DownloadTaskState.Completed) manifestStore.loadSync(task.id) else null
            val sidecar = manifestStore.loadSidecarSync(task.id)
            val progress = _progress.value[task.id]
            val tracks = try {
                store.tracks(task.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                emptyList()
            }
            val manifestBytes = manifest?.tracks?.sumOf { it.bytes } ?: 0L
            val downloaded = when {
                manifest != null -> manifestBytes
                progress != null && progress.downloadedBytes > 0L -> progress.downloadedBytes
                else -> tracks.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
            }
            val total = when {
                manifest != null -> manifestBytes
                progress != null && progress.totalBytes > 0L -> progress.totalBytes
                else -> tracks.sumOf { it.expectedBytes.coerceAtLeast(0L) }
            }
            val failureReason = progress?.failureReason ?: sidecar?.failureReason?.let { key ->
                DownloadFailureReason.entries.firstOrNull { it.name == key }
            }
            DownloadListItem(
                task = task,
                manifest = manifest,
                partTitle = manifest?.partTitle ?: sidecar?.request?.partTitle,
                coverUrl = manifest?.coverUrl ?: sidecar?.request?.coverUrl,
                coverFile = manifest?.coverRelativePath
                    ?.let { manifestStore.resolveMedia(it) }
                    ?.takeIf { it.isFile },
                downloadedBytes = downloaded,
                totalBytes = total,
                bytesPerSecond = progress?.bytesPerSecond ?: 0L,
                activeTrackId = progress?.activeTrackId,
                failureReason = failureReason,
                failureMessage = progress?.failureMessage ?: sidecar?.failureMessage,
            )
        }
        _items.value = items
    }

    private fun updateProgress(
        taskId: String,
        sidecar: OfflineDownloadSidecar,
        transform: (DownloadTaskProgress) -> DownloadTaskProgress,
    ) {
        val completed = sidecar.tracks.filter { it.completed }.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
        val expected = sidecar.request.tracks.sumOf { it.expectedBytes.coerceAtLeast(0L) }
        _progress.update { map ->
            val current = map[taskId] ?: DownloadTaskProgress(
                taskId = taskId,
                downloadedBytes = completed,
                totalBytes = expected,
            )
            map + (taskId to transform(current))
        }
    }

    private fun mapFailureReason(outcome: RangeDownloadOutcome.Failure): DownloadFailureReason =
        when (outcome.reason) {
            RangeFailureReason.Network, RangeFailureReason.Http -> DownloadFailureReason.Network
            RangeFailureReason.RemoteRejected -> if (outcome.message.contains("过期")) {
                DownloadFailureReason.Expired
            } else {
                DownloadFailureReason.Forbidden
            }
            RangeFailureReason.NotFound -> DownloadFailureReason.NotFound
            RangeFailureReason.DiskFull -> DownloadFailureReason.DiskFull
            RangeFailureReason.SizeMismatch, RangeFailureReason.Integrity -> DownloadFailureReason.Integrity
            RangeFailureReason.Cancelled -> DownloadFailureReason.Cancelled
            RangeFailureReason.InvalidRequest -> DownloadFailureReason.Unknown
        }

    private fun isRuntimeComplete(source: OfflineTrackSource, runtime: OfflineTrackRuntime, file: File): Boolean {
        if (!runtime.completed || !file.isFile) return false
        val length = file.length()
        if (length <= 0L) return false
        if (source.expectedBytes > 0L && length != source.expectedBytes) return false
        if (runtime.totalBytes > 0L && length != runtime.totalBytes) return false
        return true
    }

    private fun isExpiredUrl(url: String, nowMillis: Long): Boolean {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return false
        val deadline = query.split('&').firstNotNullOfOrNull { part ->
            val key = part.substringBefore('=', "").lowercase()
            if (key != "deadline" && key != "expires") return@firstNotNullOfOrNull null
            val raw = part.substringAfter('=', "").toLongOrNull() ?: return@firstNotNullOfOrNull null
            if (raw < 10_000_000_000L) raw * 1000L else raw
        } ?: return false
        return nowMillis >= deadline
    }

    private fun normalizeTracks(tracks: List<OfflineTrackSource>): List<OfflineTrackSource> {
        val usedIds = HashSet<String>()
        val usedNames = HashSet<String>()
        val result = mutableListOf<OfflineTrackSource>()
        tracks.forEachIndexed { index, source ->
            if (source.allUrls.isEmpty()) return@forEachIndexed
            var trackId = source.trackId.ifBlank { "track-$index" }
            var suffix = 2
            while (!usedIds.add(trackId)) {
                trackId = "${source.trackId.ifBlank { "track" }}-${suffix++}"
            }
            var fileName = OfflinePaths.fileNameFor(source.copy(trackId = trackId))
            while (!usedNames.add(fileName)) {
                val dot = fileName.lastIndexOf('.')
                fileName = if (dot > 0) {
                    "${fileName.substring(0, dot)}-${suffix++}${fileName.substring(dot)}"
                } else {
                    "${fileName}-${suffix++}"
                }
            }
            result.add(source.copy(trackId = trackId, fileName = fileName))
        }
        return result
    }

    private fun finalDirectoryRelative(contentKind: String, contentId: String, taskId: String): String =
        CachePolicy.downloadFinalDir(contentKind, contentId).trimEnd('/') + "/" + taskId

    private fun lockFor(taskId: String): Mutex = taskMutexes.computeIfAbsent(taskId) { Mutex() }

    private fun pruneEmptyCompletedParents(start: File?) {
        val stopAt = runCatching {
            File(manifestStore.mediaRoot, "completed").canonicalFile
        }.getOrNull() ?: return
        var current = start
        while (current != null) {
            val canonical = runCatching { current.canonicalFile }.getOrNull() ?: return
            if (canonical == stopAt || !canonical.path.startsWith(stopAt.path + File.separator)) return
            if (!canonical.isDirectory || canonical.listFiles()?.isNotEmpty() == true) return
            if (!canonical.delete()) return
            current = canonical.parentFile
        }
    }

    private fun isCurrent(taskId: String, generation: Long): Boolean =
        (taskGenerations[taskId] ?: 0L) == generation

    private fun enqueuePending(taskId: String) {
        synchronized(queueLock) {
            if (taskId !in pendingQueue && !activeJobs.containsKey(taskId)) pendingQueue.addLast(taskId)
        }
    }

    private fun removePending(taskId: String) {
        synchronized(queueLock) { pendingQueue.remove(taskId) }
    }

    private fun pendingContains(taskId: String): Boolean = synchronized(queueLock) { taskId in pendingQueue }

    private fun requestCancelActiveJob(taskId: String) {
        activeJobs[taskId]?.cancel()
    }

    private suspend fun cancelActiveJobAndWait(taskId: String) {
        val job = activeJobs[taskId] ?: return
        job.cancel()
        runCatching { job.join() }
    }

    companion object {
        fun forApp(
            app: BiliGlassApp,
            scope: CoroutineScope? = null,
            solver: DownloadLinkResolver? = PlayableDownloadResolver(app.playUrlRepository),
        ): DownloadManager {
            val filesDir = app.filesDir
            val mediaRoot = File(filesDir, "media")
            val manifestStore = DownloadManifestStore(
                mediaRoot = mediaRoot,
                manifestDir = File(filesDir, "offline/manifests"),
            )
            val downloader = HttpRangeDownloader({ app.httpClients.download })
            val ownerChanges = app.accountStore.sessions
                .map { CachePolicy.accountOwner(it[AccountRole.Main]?.accountId) }
                .distinctUntilChanged()
            return DownloadManager(
                store = app.downloadLocalStore,
                manifestStore = manifestStore,
                downloader = downloader,
                ownerProvider = { CachePolicy.accountOwner(app.sessionRouter.snapshot(AccountRole.Main).accountId) },
                ownerChanges = ownerChanges,
                resolver = solver,
                scope = scope,
                metadataResolver = playerDownloadMetadataResolver(app.apiClient, app.httpClients),
            )
        }
    }
}

/** Process-wide queue host so leaving the downloads page does not stop active tasks. */
object OfflineDownloadHost {
    @Volatile private var instance: DownloadManager? = null

    fun get(app: BiliGlassApp): DownloadManager = synchronized(this) {
        instance ?: DownloadManager.forApp(app).also { instance = it }
    }
}
