package dev.biliglass.feature.video

import android.content.Context
import android.view.SurfaceView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.ReplyDto
import dev.biliglass.data.contract.ReplyMemberDto
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.cast.DlnaHandover
import dev.biliglass.data.cast.CastResource
import dev.biliglass.data.comments.CommentFilter
import dev.biliglass.data.comments.CommentItem
import dev.biliglass.data.comments.CommentQueryState
import dev.biliglass.data.comments.AntiFraudResult
import dev.biliglass.data.download.DownloadEnqueueResult
import dev.biliglass.data.download.OfflineDownloadHost
import dev.biliglass.data.download.OfflineDownloadRequestFactory
import dev.biliglass.data.download.OfflineRepository
import dev.biliglass.data.danmaku.DanmakuActionRepository
import dev.biliglass.data.danmaku.DanmakuCsrf
import dev.biliglass.data.danmaku.DanmakuFilter
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuMetrics
import dev.biliglass.data.danmaku.DanmakuProtoCodec
import dev.biliglass.data.danmaku.DanmakuSegmentStateMachine
import dev.biliglass.data.danmaku.DanmakuSegmentStore
import dev.biliglass.data.danmaku.DanmakuSendRequest
import dev.biliglass.data.danmaku.DanmakuSettings
import dev.biliglass.data.danmaku.DanmakuSettingsStore
import dev.biliglass.data.danmaku.DanmakuUserHash
import dev.biliglass.data.interaction.InteractionRepository
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.offline.OfflinePlayableAssets
import dev.biliglass.data.offline.OfflinePlayableResult
import dev.biliglass.data.playback.LastPlayPageResolver
import dev.biliglass.data.playback.PlayUrlCodec
import dev.biliglass.data.playback.PlayUrlQuality
import dev.biliglass.data.playback.PlayUrlRepository
import dev.biliglass.data.playback.PlaybackNetworkQualityPolicy
import dev.biliglass.data.playback.PlaybackLastPageStore
import dev.biliglass.data.playback.PlaybackPreferenceStore
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.data.playback.PlaybackSettingsReconciler
import dev.biliglass.data.playback.PlaybackSettingsSyncStore
import dev.biliglass.data.playback.PlaybackSourceMapper
import dev.biliglass.data.playback.PlaybackProgressPolicy
import dev.biliglass.data.playback.PlaybackProgressRepository
import dev.biliglass.data.playback.PlaybackRepeatMode
import dev.biliglass.data.playback.SkipDecision
import dev.biliglass.data.playback.SkipPolicyController
import dev.biliglass.data.playback.SkipSegment
import dev.biliglass.data.playback.SkipSegmentRepository
import dev.biliglass.data.playback.SkipReportOutcome
import dev.biliglass.data.playback.SkipSettings
import dev.biliglass.data.playback.SponsorBlockViewedTracker
import dev.biliglass.data.playback.SubtitleCue
import dev.biliglass.data.playback.PlayerInfoSource
import dev.biliglass.data.playback.SubtitleRepository
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.playback.SubtitleSettingsStore
import dev.biliglass.data.playback.SubtitleStyleSettings
import dev.biliglass.data.playback.SubtitleTrack
import dev.biliglass.data.playback.SubtitleTrackOrdering
import dev.biliglass.data.playback.SubtitleUrlValidator
import dev.biliglass.data.playback.TranslationOutcome
import dev.biliglass.data.playback.TranslationRepository
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.RecommendFilterDefault
import dev.biliglass.data.video.PgcExtras
import dev.biliglass.data.video.RelatedVideo
import dev.biliglass.data.video.VideoExtras
import dev.biliglass.data.video.VideoExtrasRepository
import dev.biliglass.data.video.VideoContentRepository
import dev.biliglass.data.video.InteractionChoice
import dev.biliglass.data.video.InteractionEdgeInfo
import dev.biliglass.data.video.InteractionBranchCoordinator
import dev.biliglass.data.watch.WatchProgress
import dev.biliglass.feature.video.capture.CaptureController
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.feature.video.player.PlaybackInterval
import dev.biliglass.feature.video.player.VideoHeatCurve
import dev.biliglass.feature.video.player.cachedHeat
import dev.biliglass.feature.video.player.loadVideoHeat
import dev.biliglass.feature.video.player.PlaybackOrder
import dev.biliglass.feature.video.player.PlaybackOptionPolicy
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.PlaybackQueueController
import dev.biliglass.playback.PlaybackQueueItem
import dev.biliglass.playback.PlaybackService
import dev.biliglass.playback.PlaybackServiceBridge
import dev.biliglass.playback.PlaybackSnapshot
import dev.biliglass.playback.PlaybackState
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableNormalizer
import dev.biliglass.playback.PlayableOutcome
import dev.biliglass.playback.TrackSelectionRequest
import dev.biliglass.playback.observeForegroundBufferLow
import dev.biliglass.playback.effects.SuperResolutionController
import dev.biliglass.playback.effects.SuperResolutionDecision
import dev.biliglass.playback.effects.toNormalizationMode
import dev.biliglass.playback.media3.Media3PlaybackEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import dev.biliglass.data.video.CollectionEpisode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File

private const val COMMENT_PAGE_SIZE = 20
private const val DANMAKU_SEGMENT_MS = 6L * 60L * 1000L


internal data class ComputedDanmakuDisplay(
    val displayed: List<DanmakuItem>,
    val metrics: DanmakuMetrics,
)

/** Pure CPU work kept separate so dense long-video segments never filter on the UI dispatcher. */
internal fun computeDanmakuDisplay(
    raw: List<DanmakuItem>,
    settings: DanmakuSettings,
    isFullscreen: Boolean,
    selfHash: String?,
    ownerHash: String?,
): ComputedDanmakuDisplay {
    val layout = settings.layout(isFullscreen)
    val filtered = DanmakuFilter.apply(raw, settings, selfHash, ownerHash)
    val merged = if (layout.mergeDuplicates) {
        DanmakuFilter.mergeDuplicates(filtered.kept)
    } else {
        filtered.kept to 0
    }
    val displayed = DanmakuFilter.applyDensity(merged.first, layout.density)
    val dropped = filtered.dropped + (merged.first.size - displayed.size).coerceAtLeast(0)
    return ComputedDanmakuDisplay(
        displayed = displayed,
        metrics = DanmakuMetrics(
            enqueued = raw.size,
            displayed = displayed.size,
            merged = merged.second,
            dropped = dropped,
        ),
    )
}

private data class SettingsObserverState(
    val playback: dev.biliglass.data.storage.PlaybackSettings,
    val historyPaused: Boolean,
    val danmaku: dev.biliglass.data.storage.DanmakuSettings,
    val privacySaveHistory: Boolean,
    val privacyIncognito: Boolean,
    val replySortType: String,
)

data class VideoDetailUiState(
    val loadingDetail: Boolean = true,
    val detail: VideoDetailDto? = null,
    val detailError: DomainError? = null,
    val extras: VideoExtras = VideoExtras(),
    val collectionStatus: String? = null,
    val extrasLoading: Boolean = false,
    val extrasError: String? = null,
    val selectedPageIndex: Int = 0,
    val loadingPlayback: Boolean = false,
    val playbackError: String? = null,
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val currentPlayable: Playable? = null,
    val comments: List<ReplyDto> = emptyList(),
    val commentCount: Long = 0L,
    val commentPage: Int = 0,
    val commentHasMore: Boolean = false,
    val commentSort: Int = 1,
    val commentFilter: CommentFilter = CommentFilter.All,
    val commentTargetMid: Long? = null,
    val commentNextOffset: String? = null,
    val commentInputDisabled: Boolean = false,
    val commentInputHint: String? = null,
    val commentLoading: Boolean = false,
    val commentAppending: Boolean = false,
    val commentInitialError: String? = null,
    val commentAppendError: String? = null,
    val commentsUnavailable: String? = null,
    val commentReplyStates: Map<Long, CommentReplyUiState> = emptyMap(),
    val commentReactions: Map<Long, CommentReaction> = emptyMap(),
    val commentTranslations: Map<Long, String> = emptyMap(),
    val commentTranslationNotice: String? = null,
    val commentActionMessage: String? = null,
    val commentActionInFlight: Boolean = false,
    val commentAntiFraudResult: AntiFraudResult? = null,
    val commentPinnedIds: Set<Long> = emptySet(),
    val relatedFilteredCount: Int = 0,
    val relatedFilterApplied: Boolean = false,
    val relatedActionMessage: String? = null,
    val interactionLoading: Boolean = false,
    val interactionInfo: InteractionEdgeInfo? = null,
    val interactionError: String? = null,
    val interactionActionMessage: String? = null,
    val interactionPromptVisible: Boolean = false,
    val interactionCanGoBack: Boolean = false,
    val danmaku: List<DanmakuItem> = emptyList(),
    val danmakuCid: Long? = null,
    val danmakuSegment: Int = 1,
    val danmakuLoading: Boolean = false,
    val danmakuError: String? = null,
    val danmakuEnabled: Boolean = true,
    val danmakuSettings: DanmakuSettings = DanmakuSettings(),
    val danmakuMetrics: DanmakuMetrics = DanmakuMetrics(),
    val danmakuSelected: DanmakuItem? = null,
    val danmakuActionMessage: String? = null,
    val danmakuSendInFlight: Boolean = false,
    val danmakuClosedByOwner: Boolean = false,
    val audioOnly: Boolean = false,
    val playbackPreferences: PlaybackPreferences = PlaybackPreferences(),
    val playbackSpeed: Float = 1f,
    val temporarySpeedActive: Boolean = false,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.Off,
    val sleepTimerMinutes: Int? = null,
    val sleepRemainingMs: Long? = null,
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
    val selectedSubtitle: SubtitleTrack? = null,
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val translatedCues: List<SubtitleCue>? = null,
    val subtitleStyle: SubtitleStyleSettings = SubtitleStyleSettings(),
    val subtitleError: String? = null,
    val translationStatus: String? = null,
    val translationAvailable: Boolean? = null,
    val interval: PlaybackInterval? = null,
    val heat: VideoHeatCurve = VideoHeatCurve(),
    val heatLoading: Boolean = false,
    val showHeat: Boolean = true,
    val skipSegments: List<SkipSegment> = emptyList(),
    val skipPrompt: SkipSegment? = null,
    val skipMessage: String? = null,
    val sponsorBusy: Boolean = false,
    val queueItems: List<PlaybackQueueItem> = emptyList(),
    val queueIndex: Int = 0,
    val externalQueueActive: Boolean = false,
    val pendingQueueTarget: PlaybackQueueItem? = null,
    val pendingRelated: Boolean = false,
    val captureStatus: String? = null,
    val captureBusy: Boolean = false,
    val offlineCoverPath: String? = null,
    val downloadMessage: String? = null,
    val showDownloadSelection: Boolean = false,
    val castMessage: String? = null,
    val castResource: CastResource? = null,
    val superResolution: SuperResolutionDecision? = null,
    val isFullscreen: Boolean = false,
    val locked: Boolean = false,
    val controlsVisible: Boolean = true,
)

data class CommentReplyUiState(
    val items: List<ReplyDto> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val count: Long = 0L,
    val error: String? = null,
    val dialogRpid: Long? = null,
)

internal fun shouldAutoSelectPreferredSubtitle(
    style: SubtitleStyleSettings,
    hasSelectedTrack: Boolean,
): Boolean = style.enabled && !hasSelectedTrack

internal fun subtitleStyleAfterSelection(
    current: SubtitleStyleSettings,
    hasTrack: Boolean,
    explicit: Boolean,
): SubtitleStyleSettings = current.copy(
    enabled = if (explicit) hasTrack else current.enabled,
    showTranslation = false,
)

/**
 * Single owner for the detail page and its player UI: loads detail/extras, resolves playurl,
 * subtitles, skip segments, danmaku segments and comments, while keeping one Media3 engine alive
 * across page switches and rotations.
 */
class VideoDetailViewModel(
    private val app: BiliGlassApp,
    private var initial: VideoDetail,
) : ViewModel() {
    val engine: Media3PlaybackEngine = Media3PlaybackEngine(app)

    private val _state = MutableStateFlow(
        VideoDetailUiState(selectedPageIndex = (initial.page - 1).coerceAtLeast(0)),
    )
    val state: StateFlow<VideoDetailUiState> = _state.asStateFlow()

    private val wbiSigner = WbiSigner(app.httpClients)
    private val playerInfo = PlayerInfoSource(app.apiClient, wbiSigner)
    private val extrasRepository = VideoExtrasRepository(app.apiClient, playerInfo = playerInfo)
    private val contentRepository = VideoContentRepository(app.apiClient)
    private val playUrlRepository = PlayUrlRepository(app.apiClient) {
        app.sessionRouter.snapshot(AccountRole.Video).let { "${it.accountId ?: "anon"}:${it.epoch}" }
    }
    private val subtitleRepository = SubtitleRepository(app.apiClient, playerInfo = playerInfo)
    private val translationRepository = TranslationRepository.configured(app.apiClient)
    private val playbackPreferenceStore = PlaybackPreferenceStore.create(app)
    private val lastPageStore = PlaybackLastPageStore.create(app)
    private val playbackSettingsSyncStore = PlaybackSettingsSyncStore.create(app)
    private val subtitleSettingsStore = SubtitleSettingsStore.create(app)
    private val danmakuSettingsStore = DanmakuSettingsStore.create(app)
    private val danmakuSegmentStore = DanmakuSegmentStore(File(app.filesDir, "playback/danmaku"))
    private val skipSegmentRepository = SkipSegmentRepository(
        api = app.apiClient,
        cacheDir = File(app.filesDir, "playback/sponsor_cache"),
    )
    private val danmakuActionRepository = DanmakuActionRepository(app.apiClient) {
        DanmakuCsrf.from(app.sessionRouter.snapshot(AccountRole.Main))
    }
    private val progressRepository = PlaybackProgressRepository(app.watchProgressStore)
    private val progressFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val historyRepository by lazy {
        LibraryRepository(
            api = app.apiClient,
            accountStore = app.accountStore,
            cacheDir = File(app.filesDir, "library"),
            httpClients = app.httpClients,
        )
    }
    private val interactionRepository by lazy {
        InteractionRepository(app.apiClient, app.accountStore)
    }
    private val queueController = PlaybackQueueController(File(app.filesDir, "playback/queue.json"))
    private val captureController = CaptureController(viewModelScope)
    private val skipController = SkipPolicyController()
    private val danmakuSegments = DanmakuSegmentStateMachine()
    private val superResolutionController = SuperResolutionController()
    private val settingsSyncMutex = Mutex()
    private val commentWriteMutex = Mutex()
    private val offlineRepository by lazy { OfflineRepository(OfflineDownloadHost.get(app).manifestStore) }

    private var started = false
    // Cancel work tied to an archive without stopping player/settings observers or progress writes.
    private val videoScope = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
    private var collectionJob: Job? = null
    private var detailJob: Job? = null
    private var extrasJob: Job? = null
    private var playbackJob: Job? = null
    private var commentJob: Job? = null
    private var subtitleTrackJob: Job? = null
    private var subtitleCueJob: Job? = null
    private var translationJob: Job? = null
    private var boundaryJob: Job? = null
    private var heatJob: Job? = null
    private var cachedHeatCid: Long? = null
    private val timelinePrefs = app.getSharedPreferences("video_timeline", Context.MODE_PRIVATE)
    private var skipJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var progressSaveJob: Job? = null
    private var settingsSyncJob: Job? = null
    private val commentReplyJobs = mutableMapOf<Long, Job>()
    private val commentReplyGenerations = mutableMapOf<Long, Int>()
    private var commentGeneration = 0
    private var subtitleGeneration = 0L
    private var subtitleCid = -1L
    @Volatile private var serverHistoryPaused = false
    @Volatile private var preferenceHistoryPaused = false
    @Volatile private var privacySaveHistory = true
    @Volatile private var privacyIncognito = false
    private val historyReportingPaused: Boolean
        get() = serverHistoryPaused || preferenceHistoryPaused
    private fun shouldRecordHistory(): Boolean = privacySaveHistory && !privacyIncognito
    private fun playbackProgressEnabled(): Boolean =
        _state.value.playbackPreferences.rememberProgress && shouldRecordHistory()
    private var lastHeartbeatProgressSeconds = Long.MIN_VALUE
    private var lastHeartbeatAtMs = 0L
    private val playbackRole = AccountRole.Video
    private val fallbackTracker = PlaybackFallbackTracker()
    private var activeToken = 0L
    private var sourceRollback: Pair<Playable, Playable>? = null
    private var activeCid: Long = -1L
    private var activeBvid: String? = null
    private var activeContentKey: String? = null
    private var activePgcEpId: Long? = null
    private var activePgcSeasonId: Long? = null
    private var pgcExtras: PgcExtras? = null
    private var pgcEpId: Long? = initial.pgcEpId
    private var pgcSeasonId: Long? = initial.pgcSeasonId
    private var activeOfflineManifest: OfflineManifest? = null
    private var offlineCoverPath: String? = null
    private var autoFullscreenAppliedCid: Long = -1L
    private var progressSessionOrder = 0L
    private var lastEndedGeneration = -1L
    private val playbackGate = VideoPlaybackGate()
    private var backgroundHandoffRequested = false
    private var surfaceView: SurfaceView? = null
    private var savedSpeedBeforeLongPress = 1f
    private var lastDanmakuSendAtMillis = 0L
    private val reportedSponsorSegments = mutableSetOf<String>()
    private val sponsorViewedTracker = SponsorBlockViewedTracker()
    private var preferredPlaybackLanguage: String? = null
    private var reducedQualityToken = -1L
    private var refreshedPlaybackToken: Long = -1L
    private var initialCommentSeekConsumed = false
    private var initialCommentDialogOpened = false
    private var pendingProgressCid: Long = -1L
    private var pendingProgressPosition: Long = 0L
    private var pendingProgressDuration: Long = 0L
    private var pendingProgressOwner: String = ""
    private var pendingProgressContentId: String = ""
    private var pendingProgressAllowRewind: Boolean = false
    private var lastScheduledProgressMs: Long = -1L
    private var activeProgressOwner: String = "anon"
    @Volatile private var replySortType: String = "time"

    private var danmakuCid: Long? = null
    private var danmakuGeneration = 0L
    private var danmakuPublishGeneration = 0L
    private var danmakuPublishJob: Job? = null
    private var pendingDanmakuRequest: Pair<Long, Int>? = null
    private val danmakuJobs = mutableMapOf<String, Job>()
    private var translationAvailabilityJob: Job? = null
    private var historyPauseStatusRequested = false
    private var interactionCoordinator: InteractionBranchCoordinator? = null
    private var pendingInteractionEdgeId: Long? = null

    internal val isPgcMode: Boolean
        get() = PgcDetailSupport.isPgcMode(initial.pgcEpId, initial.pgcSeasonId)
    private val isOfflineMode: Boolean
        get() = !initial.offlineTaskId.isNullOrBlank()

    init {
        _state.update { it.copy(showHeat = timelinePrefs.getBoolean("show_heat", true)) }
        viewModelScope.launch {
            _state.update { it.copy(superResolution = superResolutionController.request(false)) }
        }
        engine.observeForegroundBufferLow(viewModelScope) { low ->
            runCatching { OfflineDownloadHost.get(app).setForegroundBufferingLow(low) }
        }
        viewModelScope.launch {
            engine.snapshot.collect { snapshot ->
                boundaryJob?.cancel()
                fallbackTracker.update(snapshot)
                _state.update { it.copy(playback = snapshot) }
                val snapshotCid = snapshot.cid
                if (
                    snapshotCid != null &&
                    snapshotCid == activeCid &&
                    snapshot.state in setOf(PlaybackState.Ready, PlaybackState.Playing, PlaybackState.Paused, PlaybackState.Ended)
                ) {
                    ensureDanmakuForPosition(snapshotCid, snapshot.positionMs)
                    val interval = _state.value.interval?.takeIf { it.cid == snapshotCid }
                    val ended = snapshot.state == PlaybackState.Ended
                    if (interval != null && (snapshot.isPlaying || ended)) {
                        val target = interval.redirect(snapshotCid, snapshot.positionMs, ended)
                        if (target != null) {
                            val error = engine.seekTo(target)
                            if (error == null) {
                                if (ended) playWhenVisible()
                                return@collect
                            }
                            _state.update { it.copy(interval = null, playbackError = error.message) }
                        }
                    }
                    if (interval != null && snapshot.isPlaying) scheduleBoundary(interval)
                    // Manual A–B ranges take priority over automatic sponsor and credits skips.
                    if (interval?.loop != true) evaluateSkip(snapshot.positionMs)
                    scheduleProgressSave(snapshotCid, snapshot.positionMs, snapshot.durationMs)
                }
                if (snapshot.state == PlaybackState.Error) {
                    if (isOfflineMode) return@collect
                    if (playbackJob?.isActive == true) return@collect
                    val rollback = sourceRollback
                    if (rollback != null && rollback.first === state.value.currentPlayable &&
                        rollback.first.cid == activeCid && snapshotCid == activeCid) {
                        if (switchPlaybackSource(rollback.first, rollback.second, restoring = true)) return@collect
                    }
                    val cid = snapshotCid ?: activeCid
                    if (cid > 0L && cid == activeCid) fallbackToProgressive(snapshot, activeToken)
                }
                if (snapshot.state == PlaybackState.Ended && snapshotCid == activeCid) {
                    onPlaybackEnded(snapshot)
                }
            }
        }
        viewModelScope.launch {
            playbackPreferenceStore.settings.collect { preferences ->
                engine.setAudioNormalization(
                    preferences.audioNormalization.toNormalizationMode(),
                    preferences.volumeBoost,
                )
                engine.setPlaybackPreferences(preferences)
                _state.update {
                    it.copy(
                        playbackPreferences = preferences,
                        playbackSpeed = if (it.temporarySpeedActive) it.playbackSpeed else preferences.speed,
                        repeatMode = preferences.repeatMode,
                        sleepTimerMinutes = preferences.sleepTimerMinutes,
                    )
                }
            }
        }
        viewModelScope.launch {
            subtitleSettingsStore.settings.collect { settings -> _state.update { it.copy(subtitleStyle = settings) } }
        }
        viewModelScope.launch {
            danmakuSettingsStore.settings.collect { settings ->
                _state.update { it.copy(danmakuSettings = settings, danmakuEnabled = settings.enabled) }
                publishDanmaku()
            }
        }
        viewModelScope.launch {
            queueController.state.collect { queue ->
                _state.update { current ->
                    val external = initial.playlistMode && queue.items.size > 1
                    current.copy(
                        repeatMode = queue.repeatMode,
                        sleepTimerMinutes = queue.timerMinutes,
                        queueItems = queue.items,
                        queueIndex = queue.currentIndex,
                        externalQueueActive = external,
                    )
                }
            }
        }
        viewModelScope.launch {
            captureController.state.collect { capture ->
                _state.update { it.copy(captureStatus = capture.message, captureBusy = capture.busy) }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { playbackPreferenceStore.load() }
                runCatching { subtitleSettingsStore.load() }
                runCatching { danmakuSettingsStore.load() }
                runCatching { queueController.load() }
                runCatching { lastPageStore.load() }
            }
            _state.update {
                it.copy(
                    superResolution = superResolutionController.request(
                        playbackPreferenceStore.settings.value.superResolutionRequested,
                    ),
                )
            }
            runCatching { syncSettingsFromPreferences() }
            startSettingsObserver()
            runCatching { _state.update { it.copy(repeatMode = queueController.state.value.repeatMode) } }
            if (queueController.state.value.timerEndAtMillis != null) startSleepTimerTick()
            preloadInitialPlayback()
            loadDetail()
            refreshHistoryPauseStatus()
            refreshTranslationAvailability()
        }
    }

    /** Starts playurl as soon as identity is known; detail and local progress continue in parallel. */
    private fun preloadInitialPlayback() {
        preloadPlayback(
            bvid = initial.bvid.orEmpty(),
            cid = initial.cid,
            epId = initial.pgcEpId,
            seasonId = initial.pgcSeasonId,
        )
    }

    private fun preloadPlayback(
        bvid: String,
        cid: Long?,
        epId: Long? = null,
        seasonId: Long? = null,
    ) {
        if (isOfflineMode) return
        val preferences = playbackPreferenceStore.settings.value
        val metered = PlaybackNetworkQualityPolicy.isMetered(app)
        val effectiveQuality = PlaybackNetworkQualityPolicy.videoQuality(preferences, metered)
        val settings = preferences.toPlaybackSettings().copy(quality = effectiveQuality)
        val pgc = isPgcMode || (epId ?: 0L) > 0L || (seasonId ?: 0L) > 0L
        if (!pgc && (bvid.isBlank() || (cid ?: 0L) <= 0L)) return
        viewModelScope.launch {
            runCatching {
                if (pgc) {
                    playUrlRepository.preloadPgc(
                        epId = epId,
                        seasonId = seasonId,
                        cid = cid,
                        role = playbackRole,
                        preferredQuality = PlayUrlQuality.qn(effectiveQuality),
                        settings = settings,
                    )
                } else {
                    playUrlRepository.preload(
                        bvid = bvid,
                        cid = cid ?: return@launch,
                        settings = settings,
                        role = playbackRole,
                    )
                }
            }
        }
    }

    private fun refreshTranslationAvailability() {
        if (translationAvailabilityJob?.isActive == true) return
        translationAvailabilityJob = viewModelScope.launch {
            val available = try {
                translationRepository.isAvailable("zh-CN")
            } catch (_: Throwable) {
                false
            }
            _state.update { it.copy(translationAvailable = available) }
        }
    }

    private fun refreshHistoryPauseStatus() {
        if (historyPauseStatusRequested) return
        historyPauseStatusRequested = true
        viewModelScope.launch {
            when (val pause = runCatching {
                historyRepository.loadHistoryPauseStatus(AccountRole.History)
            }.getOrNull()) {
                is ApiResult.Success -> serverHistoryPaused = pause.value
                is ApiResult.Failure -> historyPauseStatusRequested = false
                null -> historyPauseStatusRequested = false
            }
        }
    }

    private suspend fun syncSettingsFromPreferences() {
        val owner = progressOwner()
        val playback = app.preferencesStore.accountSettingsNow(owner).playback
        preferenceHistoryPaused = app.preferencesStore.accountSettingsNow(watchProgressOwner()).historyPaused
        val device = app.preferencesStore.deviceSettingsNow()
        privacySaveHistory = device.privacySaveHistory
        privacyIncognito = device.privacyIncognito
        val danmaku = device.danmaku
        replySortType = device.replySortType
        _state.update {
            it.copy(commentSort = CommentSortPolicy.initialCommentSort(device.commentSortType))
        }
        syncSettings(owner, playback, danmaku)
    }

    private fun startSettingsObserver() {
        settingsSyncJob?.cancel()
        val owner = progressOwner()
        val historyOwner = watchProgressOwner()
        settingsSyncJob = viewModelScope.launch {
            combine(
                app.preferencesStore.accountSettings(owner),
                app.preferencesStore.accountSettings(historyOwner),
                app.preferencesStore.deviceSettings,
            ) { account, historyAccount, device ->
                SettingsObserverState(
                    playback = account.playback,
                    historyPaused = historyAccount.historyPaused,
                    danmaku = device.danmaku,
                    privacySaveHistory = device.privacySaveHistory,
                    privacyIncognito = device.privacyIncognito,
                    replySortType = device.replySortType,
                )
            }
                .distinctUntilChanged()
                .collect { change ->
                    preferenceHistoryPaused = change.historyPaused
                    privacySaveHistory = change.privacySaveHistory
                    privacyIncognito = change.privacyIncognito
                    replySortType = change.replySortType
                    runCatching { syncSettings(owner, change.playback, change.danmaku) }
                }
        }
    }

    private suspend fun syncSettings(
        owner: String,
        playback: dev.biliglass.data.storage.PlaybackSettings,
        danmaku: dev.biliglass.data.storage.DanmakuSettings,
    ) {
        settingsSyncMutex.withLock {
            val source = PlaybackSourceMapper.snapshot(playback, danmaku)
            val previous = playbackSettingsSyncStore.last(owner)
            val currentPlayback = playbackPreferenceStore.settings.value
            val nextPlayback = PlaybackSettingsReconciler.reconcilePlayback(currentPlayback, source, previous)
            if (nextPlayback != currentPlayback) {
                playbackPreferenceStore.update { PlaybackSettingsReconciler.reconcilePlayback(it, source, previous) }
                engine.setPlaybackPreferences(nextPlayback)
                if (nextPlayback.speed != currentPlayback.speed) {
                    queueController.setSpeed(nextPlayback.speed)
                }
                if (nextPlayback.sleepTimerMinutes != currentPlayback.sleepTimerMinutes) {
                    queueController.setSleepTimer(nextPlayback.sleepTimerMinutes)
                    if (nextPlayback.sleepTimerMinutes == null) {
                        sleepTimerJob?.cancel()
                        _state.update { it.copy(sleepTimerMinutes = null, sleepRemainingMs = null) }
                    } else {
                        startSleepTimerTick()
                    }
                }
            }
            val currentDanmaku = danmakuSettingsStore.settings.value
            val nextDanmaku = PlaybackSettingsReconciler.reconcileDanmaku(currentDanmaku, source, previous)
            if (nextDanmaku != currentDanmaku) {
                danmakuSettingsStore.update { nextDanmaku }
            }
            playbackSettingsSyncStore.save(owner, source)
        }
    }

    fun retryDetail() = loadDetail()

    private fun loadDetail() {
        detailJob?.cancel()
        interactionCoordinator = null
        pendingInteractionEdgeId = null
        _state.update { it.copy(loadingDetail = true, detailError = null) }
        if (isOfflineMode) {
            loadOfflineDetail()
            return
        }
        if (isPgcMode) {
            loadPgcDetail()
            return
        }
        detailJob = viewModelScope.launch {
            when (
                val result = app.videoDetailRepository.load(
                    bvid = initial.bvid,
                    aid = initial.aid,
                    role = AccountRole.Main,
                )
            ) {
                is ApiResult.Failure -> _state.update {
                    it.copy(loadingDetail = false, detailError = result.error)
                }
                is ApiResult.Success -> {
                    applyVideoDetail(result.value)
                }
            }
        }
    }

    private suspend fun applyVideoDetail(detail: VideoDetailDto) {
        val storedLastPage = if (!hasExplicitPageSelection()) {
            runCatching { lastPageStore.last(watchProgressOwner(), detail.bvid) }.getOrNull()
        } else {
            null
        }
        val pageIndex = LastPlayPageResolver.resolvePageIndex(
            pageCids = detail.pages.map { it.cid },
            explicitCid = initial.cid,
            explicitPage = initial.page,
            storedCid = storedLastPage?.cid,
        )
        _state.update {
            it.copy(
                loadingDetail = false,
                detailError = null,
                detail = detail,
                selectedPageIndex = pageIndex,
            )
        }
        detail.pages.getOrNull(pageIndex)?.cid?.let { cid ->
            rememberLastPage(detail.bvid, pageIndex, cid)
        }
        loadPostDetail(detail, pageIndex, useInitialStart = true)
        loadExtras(detail)
        loadInteraction(detail.bvid, detail.interactionGraphVersion)
        syncQueue(detail, pageIndex)
    }

    fun selectCollectionEpisode(episode: CollectionEpisode) {
        val current = state.value.detail ?: return
        collectionJob?.cancel()
        _state.update { it.copy(collectionStatus = null) }
        val index = current.pages.indexOfFirst { it.cid == episode.cid }
        if (index >= 0 || episode.sameVideo(current.bvid, current.aid)) {
            selectPage(if (index >= 0) index else episode.page - 1)
            return
        }
        // Keep the previous video usable if the new detail request fails.
        collectionJob = viewModelScope.launch {
            _state.update { it.copy(collectionStatus = "正在加载 " + episode.title) }
            val result = app.videoDetailRepository.load(episode.bvid, episode.aid)
            coroutineContext.ensureActive()
            if (result is ApiResult.Failure) {
                _state.update { it.copy(collectionStatus = "切换失败：" + result.error.message) }
                return@launch
            }
            val next = (result as ApiResult.Success).value
            val cid = episode.cid?.takeIf { id -> next.pages.any { it.cid == id } }
                ?: next.pages.getOrNull(episode.page - 1)?.cid ?: next.cid
            if (cid == null || cid <= 0L) {
                _state.update { it.copy(collectionStatus = "当前视频暂无可用播放源") }
                return@launch
            }
            flushPendingProgress()
            persistLastPlayPageNow()
            videoScope.coroutineContext.cancelChildren()
            engine.pause()
            activeCid = -1L
            activeToken++
            interactionCoordinator = null
            pendingInteractionEdgeId = null
            commentReplyJobs.clear()
            cancelDanmakuWork()
            danmakuCid = null
            resetSubtitles()
            skipController.reset()
            initial = VideoDetail(bvid = next.bvid, aid = next.aid, cid = cid, page = episode.page)
            _state.update { old ->
                VideoDetailUiState(
                    detail = next, loadingDetail = false, loadingPlayback = true,
                    extras = VideoExtras(collections = old.extras.collections),
                    commentSort = old.commentSort, danmakuSettings = old.danmakuSettings,
                    danmakuEnabled = old.danmakuEnabled, playbackPreferences = old.playbackPreferences,
                    playbackSpeed = old.playbackSpeed, repeatMode = old.repeatMode,
                    sleepTimerMinutes = old.sleepTimerMinutes, sleepRemainingMs = old.sleepRemainingMs,
                    subtitleStyle = old.subtitleStyle, translationAvailable = old.translationAvailable,
                    superResolution = old.superResolution, showHeat = old.showHeat,
                    isFullscreen = old.isFullscreen, audioOnly = old.audioOnly,
                )
            }
            applyVideoDetail(next)
        }
    }

    private fun loadPgcDetail() {
        _state.update { it.copy(extrasLoading = false, extrasError = null, commentsUnavailable = null) }
        detailJob = viewModelScope.launch {
            when (val result = extrasRepository.loadPgc(seasonId = pgcSeasonId, epId = pgcEpId)) {
                is ApiResult.Failure -> _state.update {
                    it.copy(loadingDetail = false, detailError = result.error)
                }
                is ApiResult.Success -> {
                    val extras = result.value
                    pgcExtras = extras
                    pgcSeasonId = extras.seasonId?.takeIf { it > 0L } ?: pgcSeasonId
                    val build = PgcDetailSupport.build(
                        extras = extras,
                        fallbackBvid = initial.bvid,
                        fallbackAid = initial.aid,
                        fallbackCid = initial.cid,
                        requestedPage = initial.page,
                        requestedEpId = pgcEpId,
                        requestedSeasonId = pgcSeasonId,
                    )
                    if (build == null) {
                        _state.update {
                            it.copy(
                                loadingDetail = false,
                                detailError = DomainError.ProtocolFailure(
                                    message = extras.safeEmptyReason ?: "暂无可播放分集",
                                    diagnosticId = "pgc-no-episodes",
                                ),
                            )
                        }
                        return@launch
                    }
                    pgcEpId = build.target?.epId ?: pgcEpId
                    pgcSeasonId = build.target?.seasonId ?: pgcSeasonId
                    _state.update {
                        it.copy(
                            loadingDetail = false,
                            detailError = null,
                            detail = build.detail,
                            selectedPageIndex = build.selectedIndex,
                            extras = VideoExtras(safeEmptyReason = "番剧扩展信息由番剧详情页提供"),
                            extrasLoading = false,
                            extrasError = null,
                        )
                    }
                    syncQueue(build.detail, build.selectedIndex)
                    loadPostDetail(build.detail, build.selectedIndex, useInitialStart = true)
                }
            }
        }
    }

    private fun loadOfflineDetail() {
        _state.update {
            it.copy(
                extrasLoading = false,
                extrasError = null,
                extras = VideoExtras(safeEmptyReason = "离线模式不加载在线扩展"),
                commentsUnavailable = "离线模式不加载评论",
                comments = emptyList(),
                commentCount = 0L,
                commentLoading = false,
                commentAppending = false,
                commentInitialError = null,
                commentAppendError = null,
            )
        }
        detailJob = viewModelScope.launch {
            val taskId = initial.offlineTaskId ?: return@launch
            val owner = CachePolicy.accountOwner(app.sessionRouter.snapshot(AccountRole.Main).accountId)
            val result = offlineRepository.loadPlayable(taskId = taskId, owner = owner, verifyIntegrity = true)
            when (result) {
                is OfflinePlayableResult.Failure -> _state.update {
                    it.copy(
                        loadingDetail = false,
                        detailError = DomainError.ProtocolFailure(
                            message = result.message,
                            diagnosticId = "offline-integrity",
                        ),
                    )
                }
                is OfflinePlayableResult.Success -> {
                    val manifest = result.manifest
                    val detail = OfflineDetailSupport.buildDetail(manifest)
                    activeOfflineManifest = manifest
                    activeContentKey = OfflineDetailSupport.contentKey(manifest)
                    offlineCoverPath = result.assets.coverFile?.absolutePath
                    _state.update {
                        it.copy(
                            loadingDetail = false,
                            detailError = null,
                            detail = detail,
                            selectedPageIndex = 0,
                            offlineCoverPath = offlineCoverPath,
                            extras = VideoExtras(viewPoints = manifest.viewPoints, chapters = manifest.chapters),
                            danmaku = emptyList(),
                            danmakuCid = null,
                            danmakuError = null,
                            danmakuLoading = false,
                        )
                    }
                    syncQueue(detail, 0)
                    startOfflinePlayback(
                        playable = result.playable,
                        manifest = manifest,
                        assets = result.assets,
                        useInitialStart = true,
                    )
                }
            }
        }
    }

    private suspend fun startOfflinePlayback(
        playable: Playable,
        manifest: OfflineManifest,
        assets: OfflinePlayableAssets,
        useInitialStart: Boolean,
        startOverrideMs: Long? = null,
    ) {
        flushPendingProgress()
        playbackJob?.cancel()
        playbackGate.cancelResume()
        engine.pause()
        activeBvid = manifest.contentId
        activeCid = manifest.cid
        activeContentKey = OfflineDetailSupport.contentKey(manifest)
        activeProgressOwner = watchProgressOwner()
        activePgcEpId = null
        activePgcSeasonId = null
        pendingProgressCid = -1L
        lastScheduledProgressMs = -1L
        lastEndedGeneration = -1L
        val contentKey = activeContentKey ?: manifest.contentId
        val saved = loadStoredProgress(activeProgressOwner, contentKey, manifest.cid)
        progressSessionOrder = PlaybackProgressPolicy.nextSessionOrder(progressSessionOrder, saved?.sessionOrder)
        val resume = PlaybackProgressPolicy.resumePosition(
            saved?.positionMs ?: 0L,
            saved?.durationMs ?: 0L,
        )
        val startMs = startOverrideMs?.coerceAtLeast(0L) ?: when {
            useInitialStart && initial.startMs != null -> initial.startMs ?: resume
            useInitialStart -> resume
            else -> 0L
        }
        activeToken = fallbackTracker.begin(manifest.cid, startMs)
        val preferences = playbackPreferenceStore.settings.value
        _state.update {
            it.copy(
                loadingPlayback = true,
                playbackError = null,
                skipPrompt = null,
                skipMessage = null,
                currentPlayable = playable,
                offlineCoverPath = offlineCoverPath,
            )
        }
        engine.setPlaybackPreferences(preferences)
        engine.configureTracks(trackRequest(preferences))
        updateVideoMetadata()
        val openError = engine.open(playable, startMs)
        if (openError != null) {
            _state.update { it.copy(loadingPlayback = false, playbackError = openError.message) }
            return
        }
        val prepareError = engine.prepare()
        if (prepareError != null) {
            _state.update { it.copy(loadingPlayback = false, playbackError = prepareError.message) }
            return
        }
        engine.setSpeed(preferences.speed)
        val playError = playWhenVisible()?.message
        _state.update { it.copy(loadingPlayback = false, playbackError = playError) }
        if (playError == null) {
            if (playbackGate.allowed) maybeAutoFullscreen(preferences)
            loadOfflineSubtitles(playable, assets)
            val localClipSegments = withContext(Dispatchers.IO) {
                assets.playInfoFile?.let { file ->
                    runCatching { file.readText() }.getOrNull()?.let { raw ->
                        when (
                            val outcome = PlayableNormalizer.fromPlayUrlResponse(
                                rawJson = raw,
                                contentId = playable.contentId,
                                cid = playable.cid,
                                localManifestId = playable.localManifestId,
                            )
                        ) {
                            is PlayableOutcome.Success -> outcome.playable.clipSegments
                            is PlayableOutcome.Failure -> emptyList<dev.biliglass.playback.PlayableClipSegment>()
                        }
                    }
                }.orEmpty()
            }
            val skipPlayable = if (localClipSegments.isEmpty()) {
                playable
            } else {
                playable.copy(
                    clipSegments = (playable.clipSegments + localClipSegments)
                        .distinctBy { it.startMs to it.endMs },
                )
            }
            loadSkipSegments(skipPlayable, fetchSponsor = false)
            loadOfflineDanmaku(manifest.cid, assets.danmakuFile)
        }
    }

    private fun loadOfflineSubtitles(playable: Playable, assets: OfflinePlayableAssets) {
        resetSubtitles()
        val localAssets = assets.subtitleFiles.mapIndexed { index, file ->
            SubtitleTrack(
                lan = "local-${index + 1}",
                lanDoc = file.nameWithoutExtension,
                localPath = file.absolutePath,
            )
        }
        val tracks = SubtitleTrackOrdering.order(
            (subtitleRepository.tracksFromPlayable(playable) + localAssets)
                .distinctBy { it.localPath ?: it.url ?: it.lan },
        )
        _state.update {
            it.copy(
                subtitleTracks = tracks,
                subtitleError = if (tracks.isEmpty()) "离线内容没有可用字幕" else null,
                selectedSubtitle = null,
                subtitleCues = emptyList(),
                translatedCues = null,
                translationStatus = null,
            )
        }
        if (tracks.isNotEmpty()) selectPreferredSubtitle(tracks)
    }

    private suspend fun loadOfflineDanmaku(cid: Long, file: File?) {
        cancelDanmakuWork()
        danmakuCid = cid
        danmakuGeneration++
        danmakuSegments.reset(cid, danmakuGeneration)
        _state.update {
            it.copy(
                danmaku = emptyList(),
                danmakuCid = cid,
                danmakuSegment = 1,
                danmakuLoading = file?.isFile == true,
                danmakuError = null,
                danmakuClosedByOwner = false,
            )
        }
        if (file == null || !file.isFile) {
            _state.update { it.copy(danmakuLoading = false) }
            return
        }
        val items = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = file.readBytes()
                if (bytes.isEmpty()) emptyList() else runCatching {
                    DanmakuProtoCodec.decodeSegment(bytes)
                }.getOrElse {
                    Json { ignoreUnknownKeys = true }
                        .decodeFromString<List<DanmakuItem>>(bytes.decodeToString())
                }
            }.getOrDefault(emptyList())
        }
        val grouped = items.groupBy { segmentForPosition(it.progressMs) }
        val lastSegment = grouped.keys.maxOrNull()?.coerceAtLeast(1) ?: 1
        for (segment in 1..lastSegment) {
            danmakuSegments.markLoaded(cid, danmakuGeneration, segment, grouped[segment].orEmpty())
        }
        _state.update { it.copy(danmakuLoading = false) }
        publishDanmaku()
    }

    private fun publishChapters(info: VideoExtras) {
        _state.update { current ->
            current.copy(extras = current.extras.copy(viewPoints = info.viewPoints, chapters = info.chapters))
        }
    }

    private fun loadExtras(detail: VideoDetailDto) {
        if (isOfflineMode || isPgcMode) {
            _state.update { it.copy(extrasLoading = false, extrasError = null) }
            return
        }
        extrasJob?.cancel()
        _state.update {
            it.copy(extrasLoading = true, extrasError = null, extras = it.extras.copy(chapterRequestFailed = false))
        }
        extrasJob = videoScope.launch {
            val cid = detail.pages.getOrNull(_state.value.selectedPageIndex)?.cid ?: detail.cid
            val result = extrasRepository.load(bvid = detail.bvid, aid = detail.aid, cid = cid) { info ->
                coroutineContext.ensureActive()
                if (detail.bvid == state.value.detail?.bvid) publishChapters(info)
            }
            coroutineContext.ensureActive()
            if (detail.bvid != _state.value.detail?.bvid) return@launch
            when (result) {
                is ApiResult.Failure -> _state.update {
                    it.copy(extrasLoading = false, extrasError = result.error.message)
                }
                is ApiResult.Success -> {
                    val baseRelated = result.value.related.filterNot { related ->
                        related.bvid == detail.bvid ||
                            (related.bvid == null && related.aid == detail.aid)
                    }
                    val settings = runCatching { app.preferencesStore.deviceSettingsNow() }.getOrNull()
                    val relatedFilterApplied = settings != null &&
                        settings.recommendFilterRelated &&
                        settings.recommendFilterDefault != RecommendFilterDefault.Off
                    val (visibleRelated, filteredCount) = filterRelatedVideos(baseRelated, settings)
                    var extras = result.value.copy(
                        related = visibleRelated,
                        collections = result.value.collections.ifEmpty { state.value.extras.collections },
                    )
                    coroutineContext.ensureActive()
                    // Make native player segments available before the optional AI request completes.
                    _state.update { it.copy(extras = extras, relatedFilteredCount = filteredCount,
                        relatedFilterApplied = relatedFilterApplied, relatedActionMessage = null) }
                    if (extras.aiSummary == null || extras.aiOutline.isEmpty()) {
                        val conclusion = extrasRepository.loadAiConclusion(
                            bvid = detail.bvid,
                            cid = cid,
                            upMid = detail.owner.mid,
                        )
                        if (conclusion is ApiResult.Success) {
                            extras = extras.copy(
                                aiSummary = extras.aiSummary ?: conclusion.value.summary,
                                aiOutline = if (extras.aiOutline.isEmpty()) conclusion.value.outline else extras.aiOutline,
                            )
                        }
                    }
                    coroutineContext.ensureActive()
                    _state.update {
                        it.copy(extrasLoading = false, extrasError = null,
                            extras = it.extras.copy(aiSummary = extras.aiSummary, aiOutline = extras.aiOutline))
                    }
                    val graphVersion = extras.interactionGraphVersion?.takeIf { it > 0L }
                        ?: detail.interactionGraphVersion
                    if (graphVersion != null &&
                        graphVersion > 0L &&
                        _state.value.interactionInfo?.graphVersion != graphVersion &&
                        pendingInteractionEdgeId == null
                    ) {
                        loadInteraction(detail.bvid, graphVersion)
                    }
                }
            }
        }
    }

    fun retryExtras() {
        _state.value.detail?.let(::loadExtras)
    }

    fun retryInteraction() {
        val detail = _state.value.detail ?: return
        loadInteraction(
            bvid = detail.bvid,
            graphVersion = detail.interactionGraphVersion
                ?: _state.value.extras.interactionGraphVersion
                ?: _state.value.interactionInfo?.graphVersion,
            edgeId = pendingInteractionEdgeId,
        )
    }

    private fun loadInteraction(bvid: String, graphVersion: Long?, edgeId: Long? = null) {
        if (isOfflineMode || isPgcMode) return
        if (bvid.isBlank() || graphVersion == null || graphVersion <= 0L) {
            interactionCoordinator = null
            pendingInteractionEdgeId = null
            _state.update {
                it.copy(
                    interactionLoading = false,
                    interactionInfo = null,
                    interactionError = null,
                    interactionPromptVisible = false,
                    interactionCanGoBack = false,
                )
            }
            return
        }
        pendingInteractionEdgeId = edgeId
        _state.update {
            it.copy(
                interactionLoading = true,
                interactionError = null,
                interactionActionMessage = null,
            )
        }
        videoScope.launch {
            when (
                val result = contentRepository.loadInteractionEdges(
                    bvid = bvid,
                    graphVersion = graphVersion,
                    edgeId = edgeId,
                    role = AccountRole.Main,
                )
            ) {
                is ApiResult.Failure -> _state.update {
                    it.copy(interactionLoading = false, interactionError = result.error.message)
                }
                is ApiResult.Success -> _state.update {
                    val prompt = it.interactionPromptVisible ||
                        (it.playback.state == PlaybackState.Ended && result.value.hasChoices)
                    it.copy(
                        interactionLoading = false,
                        interactionInfo = result.value,
                        interactionError = null,
                        interactionCanGoBack = interactionCoordinator?.canGoBack == true,
                        interactionPromptVisible = prompt,
                    )
                }
            }
        }
    }

    fun selectInteractionChoice(choice: InteractionChoice) {
        if (isOfflineMode || isPgcMode) return
        val detail = _state.value.detail ?: return
        val graphVersion = detail.interactionGraphVersion
            ?: _state.value.interactionInfo?.graphVersion
            ?: return
        val coordinator = interactionCoordinator
            ?: InteractionBranchCoordinator(
                graphVersion = graphVersion,
                versionId = _state.value.interactionInfo?.versionId,
            ).also { interactionCoordinator = it }
        when (val result = coordinator.select(choice)) {
            is InteractionBranchCoordinator.BranchResult.Rejected -> {
                _state.update { it.copy(interactionActionMessage = result.reason) }
                return
            }
            is InteractionBranchCoordinator.BranchResult.Selected -> Unit
        }
        val targetCid = choice.cid?.takeIf { it > 0L } ?: return
        val targetBvid = choice.bvid?.takeIf { it.isNotBlank() } ?: detail.bvid
        val targetAid = choice.aid?.takeIf { it > 0L } ?: detail.aid
        _state.update { current ->
            val currentDetail = current.detail ?: return@update current
            current.copy(
                detail = currentDetail.copy(
                    bvid = targetBvid,
                    aid = targetAid,
                    cid = targetCid,
                ),
                interactionPromptVisible = false,
                interactionActionMessage = null,
                interactionCanGoBack = coordinator.canGoBack,
                selectedPageIndex = 0,
                commentsUnavailable = null,
            )
        }
        preloadPlayback(bvid = targetBvid, cid = targetCid)
        loadInteraction(targetBvid, graphVersion, edgeId = choice.id)
        if (choice.aid != null && choice.aid > 0L && choice.aid != detail.aid) {
            loadComments(targetAid, reset = true, sort = _state.value.commentSort)
        }
        loadPlayback(bvid = targetBvid, cid = targetCid, startMs = 0L)
        loadDanmaku(targetCid, 1)
    }

    fun interactionGoBack() {
        if (isOfflineMode || isPgcMode) return
        val coordinator = interactionCoordinator ?: return
        val back = coordinator.back() as? InteractionBranchCoordinator.BranchResult.Selected ?: run {
            _state.update { it.copy(interactionCanGoBack = false) }
            return
        }
        val choice = back.choice
        val targetCid = choice.cid?.takeIf { it > 0L } ?: return
        val detail = _state.value.detail ?: return
        val graphVersion = detail.interactionGraphVersion
            ?: _state.value.interactionInfo?.graphVersion
            ?: return
        val targetBvid = choice.bvid?.takeIf { it.isNotBlank() } ?: detail.bvid
        val targetAid = choice.aid?.takeIf { it > 0L } ?: detail.aid
        _state.update { current ->
            val currentDetail = current.detail ?: return@update current
            current.copy(
                detail = currentDetail.copy(
                    bvid = targetBvid,
                    aid = targetAid,
                    cid = targetCid,
                ),
                interactionPromptVisible = false,
                interactionActionMessage = null,
                interactionCanGoBack = coordinator.canGoBack,
                selectedPageIndex = 0,
                commentsUnavailable = null,
            )
        }
        preloadPlayback(bvid = targetBvid, cid = targetCid)
        loadInteraction(targetBvid, graphVersion, edgeId = choice.id)
        if (choice.aid != null && choice.aid > 0L && choice.aid != detail.aid) {
            loadComments(targetAid, reset = true, sort = _state.value.commentSort)
        }
        loadPlayback(bvid = targetBvid, cid = targetCid, startMs = 0L)
        loadDanmaku(targetCid, 1)
    }

    fun dismissInteractionPrompt() {
        _state.update { it.copy(interactionPromptVisible = false) }
        lastEndedGeneration = -1L
        videoScope.launch {
            engine.seekTo(0L)
            playWhenVisible()
        }
    }

    fun setInteractionMessage(message: String?) {
        _state.update { it.copy(interactionActionMessage = message) }
    }

    fun hideRelatedVideo(related: RelatedVideo) {
        _state.update { state ->
            val key = related.bvid ?: related.aid?.toString() ?: related.title
            state.copy(
                extras = state.extras.copy(
                    related = state.extras.related.filterNot {
                        (it.bvid ?: it.aid?.toString() ?: it.title) == key
                    },
                ),
                relatedActionMessage = "已隐藏该推荐（本地）",
            )
        }
    }

    fun blockRelatedOwner(related: RelatedVideo) {
        val ownerMid = related.ownerMid?.takeIf { it > 0L }
        if (ownerMid == null) {
            _state.update { it.copy(relatedActionMessage = "该推荐缺少 UP 主信息，无法屏蔽，可先选择不感兴趣") }
            return
        }
        videoScope.launch {
            val outcome = try {
                interactionRepository.block(ownerMid, blocked = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                WriteOutcome.Uncertain(
                    DomainError.ProtocolFailure(error.message ?: "屏蔽 UP 主失败", "related-block-exception"),
                    "related-block-exception",
                )
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> _state.update { state ->
                    state.copy(
                        extras = state.extras.copy(
                            related = state.extras.related.filterNot { it.ownerMid == ownerMid },
                        ),
                        relatedActionMessage = "已屏蔽 UP 主并隐藏其相关推荐",
                    )
                }
                is WriteOutcome.Rejected -> _state.update {
                    it.copy(relatedActionMessage = "屏蔽失败：${outcome.error.message}")
                }
                is WriteOutcome.Uncertain -> _state.update {
                    it.copy(relatedActionMessage = "屏蔽结果未确认：${outcome.error.message}，请刷新后核对")
                }
            }
        }
    }

    fun clearRelatedActionMessage() = _state.update { it.copy(relatedActionMessage = null) }

    private fun filterRelatedVideos(
        related: List<RelatedVideo>,
        settings: DeviceSettings?,
    ): Pair<List<RelatedVideo>, Int> {
        if (related.isEmpty() || settings == null) return related to 0
        if (!settings.recommendFilterRelated || settings.recommendFilterDefault == RecommendFilterDefault.Off) {
            return related to 0
        }
        val words = settings.recommendBlockWords
            .split(',', '，', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val regex = settings.recommendBanRegex.trim().takeIf { it.isNotEmpty() }?.let { pattern ->
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        }
        var dropped = 0
        val kept = related.filter { item ->
            val belowDuration = settings.recommendMinDurationSeconds > 0 &&
                item.durationSeconds != null && item.durationSeconds < settings.recommendMinDurationSeconds
            val belowPlay = settings.recommendMinPlay > 0 &&
                item.viewCount > 0L && item.viewCount < settings.recommendMinPlay
            val blockedWord = words.any { item.title.contains(it, ignoreCase = true) } ||
                (regex?.containsMatchIn(item.title) == true)
            val drop = belowDuration || belowPlay || blockedWord
            if (drop) dropped++
            !drop
        }
        return kept to dropped
    }

    private fun syncQueue(detail: VideoDetailDto, pageIndex: Int) {
        if (initial.playlistMode) {
            val existing = queueController.state.value.items
            if (existing.size > 1) {
                val matchedIndex = existing.indexOfFirst { item ->
                    (!detail.bvid.isNullOrBlank() && item.bvid.equals(detail.bvid, ignoreCase = true)) ||
                        (detail.aid > 0L && item.aid == detail.aid)
                }
                if (matchedIndex >= 0) {
                    videoScope.launch { queueController.select(matchedIndex) }
                }
                return
            }
        }
        val queueContentId = detail.bvid.ifBlank {
            activeContentKey ?: activeOfflineManifest?.taskId ?: initial.offlineTaskId ?: "content"
        }
        val items = detail.pages.mapIndexed { index, page ->
            if (isPgcMode) {
                val target = PgcDetailSupport.targetForPage(
                    extras = pgcExtras,
                    pageIndex = index,
                    requestedEpId = pgcEpId,
                    requestedSeasonId = pgcSeasonId,
                    fallbackCid = page.cid.takeIf { it > 0L },
                )
                PlaybackQueueItem(
                    bvid = null,
                    aid = detail.aid,
                    cid = page.cid,
                    title = page.part.ifBlank { detail.title },
                    page = index + 1,
                    durationMs = (page.durationSeconds ?: 0L) * 1000L,
                    epId = target?.epId,
                    seasonId = target?.seasonId,
                    contentId = target?.contentKey,
                )
            } else {
                PlaybackQueueItem(
                    bvid = detail.bvid,
                    aid = detail.aid,
                    cid = page.cid,
                    title = page.part.ifBlank { detail.title },
                    page = index + 1,
                    durationMs = (page.durationSeconds ?: 0L) * 1000L,
                    contentId = queueContentId,
                )
            }
        }
        videoScope.launch { queueController.setItems(items, pageIndex) }
    }

    private fun loadPostDetail(detail: VideoDetailDto, pageIndex: Int, useInitialStart: Boolean) {
        if (isOfflineMode) return
        if (isPgcMode) {
            val pageCid = detail.pages.getOrNull(pageIndex)?.cid?.takeIf { it > 0L }
                ?: detail.cid?.takeIf { it > 0L }
                ?: initial.cid
            val target = PgcDetailSupport.targetForPage(
                extras = pgcExtras,
                pageIndex = pageIndex,
                requestedEpId = pgcEpId,
                requestedSeasonId = pgcSeasonId,
                fallbackCid = pageCid,
            )
            if (target == null) {
                _state.update { it.copy(playbackError = "当前分集暂无可用播放源") }
            } else {
                pgcEpId = target.epId ?: pgcEpId
                pgcSeasonId = target.seasonId ?: pgcSeasonId
                preloadPlayback(
                    bvid = detail.bvid,
                    cid = target.cid,
                    epId = target.epId,
                    seasonId = target.seasonId,
                )
                videoScope.launch {
                    val saved = loadStoredProgress(watchProgressOwner(), target.contentKey, target.cid)
                    val resume = PlaybackProgressPolicy.resumePosition(
                        saved?.positionMs ?: 0L,
                        saved?.durationMs ?: 0L,
                    )
                    val startMs = when {
                        useInitialStart && initial.startMs != null -> initial.startMs ?: resume
                        useInitialStart -> resume
                        else -> 0L
                    }
                    if (_state.value.selectedPageIndex != pageIndex) return@launch
                    loadPlayback(
                        bvid = detail.bvid,
                        cid = target.cid,
                        startMs = startMs,
                        pgcTarget = target,
                        savedSessionOrder = saved?.sessionOrder,
                    )
                    loadDanmaku(target.cid, segmentForPosition(startMs))
                }
            }
            if (detail.aid > 0L) {
                _state.update { it.copy(commentsUnavailable = null) }
                loadComments(detail.aid, reset = true, sort = _state.value.commentSort)
            } else {
                _state.update {
                    it.copy(
                        commentsUnavailable = "番剧当前分集暂无评论区",
                        comments = emptyList(),
                        commentCount = 0L,
                        commentLoading = false,
                        commentAppending = false,
                        commentInitialError = null,
                        commentAppendError = null,
                    )
                }
            }
            return
        }
        val cid = detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid ?: initial.cid
        if (cid != null && cid > 0L) {
            preloadPlayback(bvid = detail.bvid, cid = cid)
            videoScope.launch {
                val saved = loadStoredProgress(watchProgressOwner(), detail.bvid, cid)
                val resume = PlaybackProgressPolicy.resumePosition(
                    saved?.positionMs ?: 0L,
                    saved?.durationMs ?: 0L,
                )
                val startMs = when {
                    useInitialStart && initial.startMs != null -> initial.startMs ?: resume
                    useInitialStart -> resume
                    else -> 0L
                }
                coroutineContext.ensureActive()
                if (state.value.selectedPageIndex != pageIndex) return@launch
                loadPlayback(bvid = detail.bvid, cid = cid, startMs = startMs, savedSessionOrder = saved?.sessionOrder)
                loadDanmaku(cid, segmentForPosition(startMs))
            }
        } else {
            _state.update { it.copy(playbackError = "当前视频暂无可用播放源") }
        }
        _state.update { it.copy(commentsUnavailable = null) }
        loadComments(detail.aid, reset = true, sort = _state.value.commentSort)
    }

    fun selectPage(index: Int) {
        val detail = _state.value.detail ?: return
        if (index !in detail.pages.indices) return
        collectionJob?.cancel()
        _state.update { it.copy(collectionStatus = null) }
        if (index == _state.value.selectedPageIndex) return
        extrasJob?.cancel()
        _state.update {
            it.copy(
                selectedPageIndex = index,
                extras = it.extras.copy(viewPoints = emptyList(), chapters = emptyList(), chapterRequestFailed = false, aiOutline = emptyList(), aiSummary = null),
                danmaku = emptyList(),
                danmakuError = null,
                playbackError = null,
                subtitleTracks = emptyList(),
                selectedSubtitle = null,
                subtitleCues = emptyList(),
                translatedCues = null,
                translationStatus = null,
                skipSegments = emptyList(),
                skipPrompt = null,
                currentPlayable = null,
                danmakuClosedByOwner = false,
            )
        }
        skipController.reset()
        videoScope.launch { queueController.select(index) }
        if (isOfflineMode) return
        if (isPgcMode) {
            val target = PgcDetailSupport.targetForPage(
                extras = pgcExtras,
                pageIndex = index,
                requestedEpId = pgcEpId,
                requestedSeasonId = pgcSeasonId,
                fallbackCid = detail.pages.getOrNull(index)?.cid ?: initial.cid,
            )
            if (target == null) {
                _state.update { it.copy(playbackError = "当前分集暂无可用播放源") }
                return
            }
            pgcEpId = target.epId ?: pgcEpId
            pgcSeasonId = target.seasonId ?: pgcSeasonId
            val targetEpisode = pgcExtras?.episodes?.getOrNull(index)
            val rebuilt = pgcExtras?.takeIf { it.episodes.isNotEmpty() }?.let { extras ->
                PgcDetailSupport.build(
                    extras = extras,
                    fallbackBvid = detail.bvid.ifBlank { initial.bvid },
                    fallbackAid = initial.aid,
                    fallbackCid = target.cid,
                    requestedPage = index + 1,
                    requestedEpId = targetEpisode?.epId?.takeIf { it > 0L } ?: target.epId,
                    requestedSeasonId = pgcSeasonId,
                )
            }
            if (rebuilt != null) {
                _state.update { it.copy(detail = rebuilt.detail) }
            }
            val episodeAid = rebuilt?.detail?.aid?.takeIf { it > 0L }
                ?: targetEpisode?.aid?.takeIf { it > 0L }
                ?: 0L
            if (episodeAid > 0L) {
                _state.update { it.copy(commentsUnavailable = null) }
                loadComments(episodeAid, reset = true, sort = _state.value.commentSort)
            } else {
                _state.update {
                    it.copy(
                        commentsUnavailable = "番剧当前分集暂无评论区",
                        comments = emptyList(),
                        commentCount = 0L,
                        commentLoading = false,
                        commentAppending = false,
                        commentInitialError = null,
                        commentAppendError = null,
                    )
                }
            }
            preloadPlayback(
                bvid = detail.bvid,
                cid = target.cid,
                epId = target.epId,
                seasonId = target.seasonId,
            )
            videoScope.launch {
                val saved = loadStoredProgress(watchProgressOwner(), target.contentKey, target.cid)
                val startMs = PlaybackProgressPolicy.resumePosition(saved?.positionMs ?: 0L, saved?.durationMs ?: 0L)
                if (_state.value.selectedPageIndex != index) return@launch
                loadPlayback(
                    bvid = detail.bvid,
                    cid = target.cid,
                    startMs = startMs,
                    pgcTarget = target,
                    savedSessionOrder = saved?.sessionOrder,
                )
                loadDanmaku(target.cid, segmentForPosition(startMs))
            }
            return
        }
        val cid = detail.pages[index].cid
        rememberLastPage(detail.bvid, index, cid)
        preloadPlayback(bvid = detail.bvid, cid = cid)
        loadExtras(detail)
        videoScope.launch {
            val saved = loadStoredProgress(watchProgressOwner(), detail.bvid, cid)
            val startMs = PlaybackProgressPolicy.resumePosition(saved?.positionMs ?: 0L, saved?.durationMs ?: 0L)
            if (_state.value.selectedPageIndex != index) return@launch
            loadPlayback(bvid = detail.bvid, cid = cid, startMs = startMs, savedSessionOrder = saved?.sessionOrder)
            loadDanmaku(cid, segmentForPosition(startMs))
        }
    }

    private fun progressOwner(): String {
        val snapshot = app.sessionRouter.snapshot(AccountRole.Main)
        return snapshot.accountId?.let { "user:$it" } ?: "anon"
    }

    private fun hasExplicitPageSelection(): Boolean =
        (initial.cid ?: 0L) > 0L || initial.page > 1

    private fun rememberLastPage(bvid: String, pageIndex: Int, cid: Long) {
        if (isOfflineMode || isPgcMode || bvid.isBlank() || cid <= 0L || pageIndex < 0) return
        runCatching { lastPageStore.rememberImmediately(watchProgressOwner(), bvid, cid, pageIndex + 1) }
    }

    private fun rememberLastPageForCid(bvid: String, cid: Long) {
        if (isOfflineMode || isPgcMode || bvid.isBlank() || cid <= 0L) return
        val detail = _state.value.detail ?: return
        val pageIndex = detail.pages.indexOfFirst { it.cid == cid }
        if (pageIndex >= 0) rememberLastPage(bvid, pageIndex, cid)
    }

    private fun persistLastPlayPageNow() {
        if (isOfflineMode || isPgcMode) return
        val detail = _state.value.detail ?: return
        val bvid = activeBvid?.takeIf { it.isNotBlank() && it == detail.bvid }
            ?: detail.bvid.takeIf { it.isNotBlank() }
            ?: initial.bvid?.takeIf { it.isNotBlank() }
            ?: return
        val cid = activeCid.takeIf { id -> id > 0L && detail.pages.any { it.cid == id } }
            ?: detail.pages.getOrNull(_state.value.selectedPageIndex)?.cid
            ?: return
        val pageIndex = detail.pages.indexOfFirst { it.cid == cid }
            .takeIf { it >= 0 }
            ?: _state.value.selectedPageIndex
        runCatching {
            lastPageStore.rememberImmediately(watchProgressOwner(), bvid, cid, pageIndex + 1)
        }
    }

    /** Local watch progress follows the record/heartbeat role, matching the History page partition. */
    private fun watchProgressOwner(): String {
        val snapshot = app.sessionRouter.snapshot(AccountRole.History)
        return snapshot.accountId?.let { "user:$it" } ?: "anon"
    }

    private fun progressContentId(): String? {
        activeContentKey?.takeIf { it.isNotBlank() }?.let { return it }
        activeOfflineManifest?.let { return OfflineDetailSupport.contentKey(it) }
        activeBvid?.takeIf { it.isNotBlank() }?.let { return it }
        _state.value.detail?.bvid?.takeIf { it.isNotBlank() }?.let { return it }
        return initial.bvid?.takeIf { it.isNotBlank() }
    }

    private suspend fun loadStoredProgress(owner: String, contentId: String, cid: Long): WatchProgress? {
        if (!playbackProgressEnabled()) return null
        return runCatching { progressRepository.load(owner, contentId, cid) }.getOrNull()
    }



    private fun loadPlayback(
        bvid: String,
        cid: Long,
        startMs: Long,
        pgcTarget: PgcPlaybackTarget? = null,
        savedSessionOrder: Long? = null,
    ) {
        flushPendingProgress()
        playbackJob?.cancel()
        resetSubtitles()
        playbackGate.cancelResume()
        engine.pause()
        activeBvid = bvid
        if (activeCid != cid) {
            heatJob?.cancel()
            cachedHeatCid = null
            _state.update {
                it.copy(
                    interval = null,
                    heat = VideoHeatCurve(),
                    heatLoading = false,
                    showHeat = timelinePrefs.getBoolean("show_heat", true),
                )
            }
        }
        activeCid = cid
        activePgcEpId = pgcTarget?.epId
        activePgcSeasonId = pgcTarget?.seasonId
        activeContentKey = pgcTarget?.contentKey ?: bvid.takeIf { it.isNotBlank() } ?: "cid:$cid"
        activeProgressOwner = watchProgressOwner()
        if (pgcTarget == null) rememberLastPageForCid(bvid, cid)
        lastHeartbeatProgressSeconds = Long.MIN_VALUE
        lastHeartbeatAtMs = 0L
        pendingProgressCid = -1L
        lastScheduledProgressMs = -1L
        progressSessionOrder = PlaybackProgressPolicy.nextSessionOrder(progressSessionOrder, savedSessionOrder)
        lastEndedGeneration = -1L
        sourceRollback = null
        activeToken = fallbackTracker.begin(cid, startMs)
        _state.update {
            it.copy(loadingPlayback = true, playbackError = null, skipPrompt = null, skipMessage = null)
        }
        val token = activeToken
        playbackJob = videoScope.launch {
            val firstError = tryPlay(bvid, cid, startMs, progressive = false, token = token)
            if (token != activeToken) return@launch
            if (firstError == null) {
                _state.update { it.copy(loadingPlayback = false, playbackError = null) }
                return@launch
            }
            fallbackTracker.markProgressiveAttempted(cid)
            val fallbackError = tryPlay(bvid, cid, startMs, progressive = true, token = token)
            if (token != activeToken) return@launch
            _state.update {
                it.copy(loadingPlayback = false, playbackError = fallbackError)
            }
        }
    }

    private fun fallbackToProgressive(snapshot: PlaybackSnapshot, token: Long) {
        if (token != activeToken) return
        val cid = snapshot.cid ?: return
        if (cid != activeCid) return
        val bvid = activeBvid ?: return
        val error = snapshot.error
        val playable = _state.value.currentPlayable
        val sourceKey = playable?.sourceKind?.stableKey
        if (sourceKey == MediaSourceKind.Dash.stableKey && PlaybackRefreshPolicy.shouldFallbackToProgressive(sourceKey, error, false)) {
            val startMs = fallbackTracker.fallbackStart(snapshot, token)
            if (startMs != null) {
                _state.update { it.copy(loadingPlayback = true, playbackError = null) }
                playbackJob?.cancel()
                playbackJob = videoScope.launch {
                    val fallbackError = tryPlay(bvid, cid, startMs = startMs, progressive = true, token = token)
                    if (token != activeToken) return@launch
                    _state.update { it.copy(loadingPlayback = false, playbackError = fallbackError) }
                }
                return
            }
        }
        // A progressive response may point to the same expired high-quality rendition.
        // Re-request a lower DASH track once, never persist a change to the user's preference.
        if (playable != null && reducedQualityToken != token && activePgcEpId == null &&
            PlaybackRefreshPolicy.needsRefresh(error, false) &&
            PlaybackNetworkQualityPolicy.videoQuality(playbackPreferenceStore.settings.value,
                PlaybackNetworkQualityPolicy.isMetered(app)) == PlaybackQuality.Auto
        ) {
            reducedQualityToken = token
            _state.update { it.copy(loadingPlayback = true, playbackError = null) }
            playbackJob = videoScope.launch {
                val failure = tryPlay(bvid, cid, snapshot.positionMs.coerceAtLeast(0L), false, token,
                    qualityOverride = PlaybackQuality.Q360p)
                if (activeToken == token) _state.update { it.copy(loadingPlayback = false, playbackError = failure) }
            }
            return
        }
        if (PlaybackRefreshPolicy.needsRefresh(error, refreshedPlaybackToken == token) && playable != null) {
            refreshedPlaybackToken = token
            refreshPlayback(
                bvid = bvid,
                cid = cid,
                startMs = snapshot.positionMs.coerceAtLeast(0L),
                token = token,
                source = playable,
                forceProgressive = playable.sourceKind == MediaSourceKind.Progressive,
            )
        }
    }

    fun selectPlaybackLanguage(language: String) {
        val normalized = language.trim()
        if (normalized.isEmpty() || normalized == preferredPlaybackLanguage) return
        if (isOfflineMode) {
            _state.update { it.copy(playbackError = "离线内容不支持切换语言轨") }
            return
        }
        if (app.sessionRouter.snapshot(playbackRole).accountId == null) {
            _state.update { it.copy(playbackError = "账号未登录，无法切换 AI/原声语言轨") }
            return
        }
        val playable = _state.value.currentPlayable ?: return
        val bvid = activeBvid ?: _state.value.detail?.bvid.orEmpty()
        val cid = activeCid.takeIf { it > 0L } ?: _state.value.playback.cid ?: return
        preferredPlaybackLanguage = normalized
        refreshPlayback(
            bvid = bvid,
            cid = cid,
            startMs = _state.value.playback.positionMs.coerceAtLeast(0L),
            token = activeToken,
            source = playable,
            forceProgressive = playable.sourceKind == MediaSourceKind.Progressive,
        )
    }

    private fun refreshPlayback(
        bvid: String,
        cid: Long,
        startMs: Long,
        token: Long,
        source: Playable,
        forceProgressive: Boolean,
    ) {
        _state.update { it.copy(loadingPlayback = true, playbackError = null) }
        playbackJob?.cancel()
        playbackJob = videoScope.launch {
            val error = tryPlay(
                bvid = bvid,
                cid = cid,
                startMs = startMs,
                progressive = forceProgressive,
                token = token,
                refreshSource = source,
            )
            if (token != activeToken) return@launch
            _state.update { it.copy(loadingPlayback = false, playbackError = error) }
        }
    }

    private suspend fun tryPlay(
        bvid: String,
        cid: Long,
        startMs: Long,
        progressive: Boolean,
        token: Long,
        refreshSource: Playable? = null,
        qualityOverride: PlaybackQuality? = null,
    ): String? {
        val preferences = playbackPreferenceStore.settings.value
        val metered = PlaybackNetworkQualityPolicy.isMetered(app)
        val effectiveQuality = qualityOverride ?: PlaybackNetworkQualityPolicy.videoQuality(preferences, metered)
        val effectiveSettings = preferences.toPlaybackSettings().copy(quality = effectiveQuality)
        val pgcEp = activePgcEpId
        val pgcSeason = activePgcSeasonId
        val isPgcPlayback = pgcEp != null || pgcSeason != null
        val result = try {
            if (refreshSource != null) {
                playUrlRepository.refresh(
                    playable = refreshSource,
                    settings = effectiveSettings,
                    role = playbackRole,
                    preferredLanguage = preferredPlaybackLanguage,
                    forceProgressive = progressive,
                )
            } else if (isPgcPlayback) {
                playUrlRepository.loadPgcForStartup(
                    epId = pgcEp,
                    seasonId = pgcSeason,
                    cid = cid,
                    role = playbackRole,
                    preferredQuality = PlayUrlQuality.qn(effectiveQuality),
                    progressive = progressive,
                    preferredLanguage = preferredPlaybackLanguage,
                    settings = effectiveSettings,
                )
            } else if (progressive) {
                playUrlRepository.loadProgressive(
                    bvid = bvid,
                    cid = cid,
                    role = playbackRole,
                    quality = PlayUrlQuality.qn(effectiveQuality),
                    preferredLanguage = preferredPlaybackLanguage,
                    settings = effectiveSettings,
                )
            } else {
                playUrlRepository.loadForStartup(
                    bvid = bvid,
                    cid = cid,
                    settings = effectiveSettings,
                    role = playbackRole,
                    preferredLanguage = preferredPlaybackLanguage,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return error.message ?: "播放加载失败"
        }
        if (token != activeToken) return null
        return when (result) {
            is ApiResult.Failure -> result.error.message
            is ApiResult.Success -> {
                val playable = result.value
                val currentLanguage = playable.currentLanguage?.takeIf { it.isNotBlank() }
                if (preferredPlaybackLanguage == null && currentLanguage != null) {
                    preferredPlaybackLanguage = currentLanguage
                }
                if (token != activeToken) return null
                updateVideoMetadata()
                _state.update { it.copy(currentPlayable = playable) }
                engine.setPlaybackPreferences(preferences)
                engine.configureTracks(trackRequest(preferences, metered).copy(preferredQualityId = PlayUrlQuality.qn(effectiveQuality)))
                val serverResume = playable.lastPlayTimeMs.takeIf { lastPlay ->
                    startMs <= 0L && initial.startMs == null && refreshSource == null &&
                        lastPlay > 0L &&
                        (playable.timeBase.durationMs <= 0L || lastPlay < playable.timeBase.durationMs - 5_000L)
                } ?: 0L
                val effectiveStartMs = if (startMs > 0L) startMs else serverResume
                engine.open(playable, effectiveStartMs.coerceAtLeast(0L))?.let { return it.message }
                if (token != activeToken) return null
                val prepareError = engine.prepare()
                if (token != activeToken) return null
                if (prepareError != null) {
                    prepareError.message
                } else {
                    engine.setSpeed(preferences.speed)
                    val playError = playWhenVisible()?.message
                    if (playError == null) {
                        onPlaybackStarted()
                        if (playbackGate.allowed) maybeAutoFullscreen(preferences)
                    }
                    loadSubtitlesForPlayable(playable, _state.value.detail)
                    loadSkipSegments(
                        playable = playable,
                        bvid = bvid,
                        fetchSponsor = !isPgcPlayback && bvid.startsWith("BV", ignoreCase = true),
                    )
                    playError
                }
            }
        }
    }

    /** Optional network and danmaku work starts only after the player has accepted playback. */
    private fun onPlaybackStarted() {
        startPendingDanmaku()
        requestHeat()
    }

    private fun maybeAutoFullscreen(preferences: PlaybackPreferences) {
        if (!preferences.autoFullscreen) return
        if (_state.value.isFullscreen || autoFullscreenAppliedCid == activeCid) return
        autoFullscreenAppliedCid = activeCid
        setFullscreen(true)
    }

    private fun trackRequest(
        preferences: PlaybackPreferences = _state.value.playbackPreferences,
        metered: Boolean = PlaybackNetworkQualityPolicy.isMetered(app),
    ): TrackSelectionRequest {
        val settings = preferences.toPlaybackSettings()
        val audioQualityId = PlaybackNetworkQualityPolicy.audioQualityId(preferences, metered)
        return TrackSelectionRequest(
            preferredQualityId = PlayUrlQuality.qn(
                PlaybackNetworkQualityPolicy.videoQuality(preferences, metered),
            ),
            preferredCodec = PlayUrlCodec.mediaCodec(settings.codec),
            preferredAudioQualityId = audioQualityId,
            preferredAudioCodec = PlaybackNetworkQualityPolicy.audioCodec(audioQualityId),
        )
    }

    internal fun switchPlaybackSource(original: Playable, target: Playable, restoring: Boolean = false): Boolean {
        val current = state.value
        if (current.currentPlayable !== original || original.cid != activeCid || target.cid != activeCid ||
            isOfflineMode || current.loadingPlayback || playbackJob?.isActive == true) return false
        val resume = engine.playWhenReady || current.playback.isPlaying
        val position = engine.livePositionMs().takeIf { it > 0 } ?: current.playback.positionMs
        val token = activeToken
        val previous = sourceRollback
        sourceRollback = if (restoring) null else target to original
        engine.pause()
        _state.update { it.copy(loadingPlayback = true, playbackError = null) }
        playbackJob = videoScope.launch {
            suspend fun reopen(media: Playable): String? {
                val error = engine.open(media, position.coerceAtLeast(0)) ?: engine.prepare()
                coroutineContext.ensureActive()
                if (token != activeToken) return null
                if (error != null) return error.message
                engine.setSpeed(current.playbackSpeed)
                return if (resume) playWhenVisible()?.message else null
            }
            var selected = target
            var failure = reopen(target)
            if (token != activeToken) return@launch
            if (failure != null && !restoring) {
                sourceRollback = previous
                selected = original
                failure = reopen(original)
            }
            if (token != activeToken) return@launch
            _state.update { it.copy(currentPlayable = selected, loadingPlayback = false, playbackError = failure) }
            if (failure == null && (restoring || selected === original)) {
                android.widget.Toast.makeText(app, "线路不可用，已恢复原地址", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    fun retryPlayback() {
        val detail = _state.value.detail ?: return
        val pageIndex = _state.value.selectedPageIndex
        if (isOfflineMode) {
            val taskId = initial.offlineTaskId ?: return
            val owner = CachePolicy.accountOwner(app.sessionRouter.snapshot(AccountRole.Main).accountId)
            val position = _state.value.playback.positionMs.coerceAtLeast(0L)
            videoScope.launch {
                when (val result = offlineRepository.loadPlayable(taskId, owner, verifyIntegrity = true)) {
                    is OfflinePlayableResult.Failure -> _state.update {
                        it.copy(playbackError = result.message)
                    }
                    is OfflinePlayableResult.Success -> {
                        activeOfflineManifest = result.manifest
                        offlineCoverPath = result.assets.coverFile?.absolutePath
                        startOfflinePlayback(
                            playable = result.playable,
                            manifest = result.manifest,
                            assets = result.assets,
                            useInitialStart = false,
                            startOverrideMs = position,
                        )
                    }
                }
            }
            return
        }
        if (isPgcMode) {
            val target = PgcDetailSupport.targetForPage(
                extras = pgcExtras,
                pageIndex = pageIndex,
                requestedEpId = pgcEpId,
                requestedSeasonId = pgcSeasonId,
                fallbackCid = detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid ?: initial.cid,
            )
            if (target == null) {
                _state.update { it.copy(playbackError = "当前分集暂无可用播放源") }
                return
            }
            pgcEpId = target.epId ?: pgcEpId
            pgcSeasonId = target.seasonId ?: pgcSeasonId
            val startMs = _state.value.playback.positionMs
                .takeIf { _state.value.playback.cid == target.cid }
                ?.coerceAtLeast(0L)
                ?: 0L
            loadPlayback(detail.bvid, target.cid, startMs, pgcTarget = target)
            return
        }
        val cid = detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid ?: initial.cid ?: return
        val startMs = _state.value.playback.positionMs
            .takeIf { _state.value.playback.cid == cid }
            ?.coerceAtLeast(0L)
            ?: 0L
        loadPlayback(detail.bvid, cid, startMs)
    }

    fun togglePlay() {
        val snapshot = _state.value.playback
        val error = when {
            snapshot.state == PlaybackState.Ended -> {
                videoScope.launch {
                    engine.seekTo(0L)
                    playWhenVisible()
                }
                null
            }
            engine.playWhenReady || snapshot.isPlaying || snapshot.state == PlaybackState.Playing -> {
                engine.pause()
                null
            }
            else -> {
                playWhenVisible()
            }
        }
        if (error != null) _state.update { it.copy(playbackError = error.message) }
        if (snapshot.state == PlaybackState.Paused || snapshot.state == PlaybackState.Ready) {
            _state.update { it.copy(playbackError = null) }
        }
    }

    private fun requestHeat(force: Boolean = false) {
        val cid = activeCid
        val state = _state.value
        val aid = state.detail?.aid ?: return
        if (isOfflineMode || cid <= 0L) return
        if (!force && (!state.showHeat || state.heat.samples.isNotEmpty())) return
        if (heatJob?.isActive == true) return
        val bvid = activeBvid
        _state.update { it.copy(heatLoading = true) }
        heatJob = videoScope.launch {
            val heat = withContext(Dispatchers.IO) { loadVideoHeat(aid, cid, bvid) }
            if (activeCid != cid) return@launch
            _state.update {
                it.copy(
                    heat = heat.takeIf { curve -> curve.samples.isNotEmpty() } ?: it.heat,
                    heatLoading = false,
                )
            }
        }
    }

    fun retryHeat() {
        requestHeat(force = true)
    }

    fun toggleHeat() {
        val enabled = !_state.value.showHeat
        timelinePrefs.edit().putBoolean("show_heat", enabled).apply()
        _state.update { it.copy(showHeat = enabled) }
        if (enabled) requestHeat()
    }

    // Normal progress ticks are 500 ms apart. Wake near a range boundary even at 4× speed.
    private fun scheduleBoundary(range: PlaybackInterval) {
        boundaryJob?.cancel()
        boundaryJob = videoScope.launch {
            while (_state.value.interval == range && activeCid == range.cid && engine.snapshot.value.isPlaying) {
                val now = engine.livePositionMs()
                val boundary = if (range.loop) range.endMs else range.startMs
                if (now >= boundary) {
                    val target = range.redirect(activeCid, now, false) ?: return@launch
                    engine.seekTo(target)?.let { error ->
                        _state.update { it.copy(interval = null, playbackError = error.message) }
                    }
                    return@launch
                }
                val remaining = (boundary - now) / engine.snapshot.value.speed.coerceAtLeast(.25f)
                if (remaining > 550f) return@launch
                delay(remaining.toLong().coerceAtLeast(8L))
            }
        }
    }

    fun clearInterval() {
        boundaryJob?.cancel()
        _state.update { it.copy(interval = null) }
    }

    fun setInterval(start: Long, end: Long, loop: Boolean) {
        val playback = _state.value.playback
        if (playback.cid != activeCid || start < 0 || start >= end || end > playback.durationMs) return
        val interval = PlaybackInterval(activeCid, start, end, loop)
        _state.update { it.copy(interval = interval, skipPrompt = null) }
        if (loop) seekToAndPlay(start)
        else if (playback.positionMs in start until end) seekTo(end)
        scheduleBoundary(interval)
    }

    private fun leaveLoopIfNeeded(target: Long) {
        val interval = _state.value.interval ?: return
        if (interval.loop && target !in interval.startMs until interval.endMs) clearInterval()
    }

    fun seekTo(positionMs: Long) {
        leaveLoopIfNeeded(positionMs)
        videoScope.launch {
            engine.seekTo(positionMs.coerceAtLeast(0L))?.let { error ->
                _state.update { it.copy(playbackError = error.message) }
            }
        }
    }

    /** Double-tap seek matches PiliPlus: seek first and continue playback if needed. */
    fun seekToAndPlay(positionMs: Long) {
        leaveLoopIfNeeded(positionMs)
        videoScope.launch {
            val error = engine.seekTo(positionMs.coerceAtLeast(0L))
            if (error != null) {
                _state.update { it.copy(playbackError = error.message) }
                return@launch
            }
            if (!_state.value.playback.isPlaying) {
                playWhenVisible()?.let { playError ->
                    _state.update { it.copy(playbackError = playError.message) }
                }
            }
        }
    }

    fun setSpeed(speed: Float) {
        val safe = speed.coerceIn(0.25f, 4f)
        savedSpeedBeforeLongPress = if (!_state.value.temporarySpeedActive) safe else savedSpeedBeforeLongPress
        engine.setSpeed(safe)?.let { error -> _state.update { it.copy(playbackError = error.message) } }
        _state.update { it.copy(playbackSpeed = safe, temporarySpeedActive = false) }
        viewModelScope.launch {
            playbackPreferenceStore.update { it.copy(speed = safe) }
            queueController.setSpeed(safe)
            if (PlaybackService.isRunning()) PlaybackService.setSpeed(app, safe)
        }
    }

    fun beginTemporarySpeed() {
        if (_state.value.temporarySpeedActive) return
        savedSpeedBeforeLongPress = _state.value.playbackSpeed.coerceAtLeast(0.25f)
        val preferences = _state.value.playbackPreferences
        val target = if (preferences.doubleLongPressSpeed) (savedSpeedBeforeLongPress * 2).coerceIn(.5f, 4f)
            else preferences.longPressSpeed.coerceIn(1f, 4f)
        engine.setSpeed(target)
        _state.update { it.copy(playbackSpeed = target, temporarySpeedActive = true) }
    }

    fun endTemporarySpeed() {
        if (!_state.value.temporarySpeedActive) return
        engine.setSpeed(savedSpeedBeforeLongPress)
        _state.update { it.copy(playbackSpeed = savedSpeedBeforeLongPress, temporarySpeedActive = false) }
    }

    fun setQuality(quality: String) {
        viewModelScope.launch {
            val updated = playbackPreferenceStore.update { it.copy(quality = quality) }
            if (needsStreamReload(updated)) {
                reloadAtCurrentPosition()
            } else {
                engine.configureTracks(trackRequest(updated))?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                }
            }
        }
    }

    fun setCodec(codec: String) {
        val normalized = CodecPreference.fromStableKey(codec)
        val target = PlayUrlCodec.mediaCodec(normalized)
        if (target != null && target !in engine.capabilities.videoCodecs) {
            _state.update {
                it.copy(playbackError = "当前设备缺少 ${normalized.stableKey.uppercase()} 解码器，未切换编码")
            }
            return
        }
        viewModelScope.launch {
            val updated = playbackPreferenceStore.update { it.copy(codec = normalized.stableKey) }
            if (needsStreamReload(updated)) {
                reloadAtCurrentPosition()
            } else {
                engine.configureTracks(trackRequest(updated))?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                }
            }
        }
    }

    fun toggleAudioOnly() {
        engine.audioOnly = !engine.audioOnly
        _state.update { it.copy(audioOnly = engine.audioOnly, controlsVisible = true) }
    }

    fun setAudioQuality(qualityId: Int?) {
        viewModelScope.launch {
            val updated = playbackPreferenceStore.update { it.copy(audioQualityId = qualityId) }
            if (needsStreamReload(updated)) {
                reloadAtCurrentPosition()
            } else {
                engine.configureTracks(trackRequest(updated))?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                }
            }
        }
    }

    private fun needsStreamReload(preferences: PlaybackPreferences): Boolean {
        return PlaybackOptionPolicy.needsStreamReload(_state.value.currentPlayable, preferences)
    }

    private fun reloadAtCurrentPosition() {
        val detail = _state.value.detail ?: return
        if (isOfflineMode) return
        val pageIndex = _state.value.selectedPageIndex.coerceIn(0, (detail.pages.size - 1).coerceAtLeast(0))
        if (isPgcMode) {
            val target = PgcDetailSupport.targetForPage(
                extras = pgcExtras,
                pageIndex = pageIndex,
                requestedEpId = pgcEpId,
                requestedSeasonId = pgcSeasonId,
                fallbackCid = detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid ?: initial.cid,
            )
            if (target == null) {
                _state.update { it.copy(playbackError = "当前分集暂无可用播放源") }
                return
            }
            pgcEpId = target.epId ?: pgcEpId
            pgcSeasonId = target.seasonId ?: pgcSeasonId
            val position = _state.value.playback.positionMs
                .takeIf { _state.value.playback.cid == target.cid }
                ?.coerceAtLeast(0L)
                ?: 0L
            loadPlayback(detail.bvid, target.cid, position, pgcTarget = target)
            return
        }
        val cid = detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid ?: return
        val position = _state.value.playback.positionMs
            .takeIf { _state.value.playback.cid == cid }
            ?.coerceAtLeast(0L)
            ?: 0L
        loadPlayback(detail.bvid, cid, position)
    }

    fun updatePlaybackPreferences(transform: (PlaybackPreferences) -> PlaybackPreferences) {
        viewModelScope.launch { playbackPreferenceStore.update(transform) }
    }

    internal fun setPlaybackOrder(order: PlaybackOrder) {
        val mode = order.repeat
        _state.update { it.copy(repeatMode = mode) }
        viewModelScope.launch {
            queueController.setRepeatMode(mode)
            playbackPreferenceStore.update {
                it.copy(repeatMode = mode, autoPlayNext = order.advance, autoPlayRelated = order == PlaybackOrder.Continuous)
            }
            if (PlaybackService.isRunning()) PlaybackService.setRepeatMode(app, mode)
        }
    }

    fun setSleepTimer(minutes: Int?) {
        viewModelScope.launch {
            queueController.setSleepTimer(minutes)
            playbackPreferenceStore.update { it.copy(sleepTimerMinutes = minutes) }
            if (PlaybackService.isRunning()) PlaybackService.setSleepTimer(app, minutes)
            if (minutes == null || minutes <= 0) {
                sleepTimerJob?.cancel()
                _state.update { it.copy(sleepTimerMinutes = null, sleepRemainingMs = null) }
            } else {
                _state.update { it.copy(sleepTimerMinutes = minutes) }
                startSleepTimerTick()
            }
        }
    }

    private fun startSleepTimerTick() {
        sleepTimerJob?.cancel()
        sleepTimerJob = viewModelScope.launch {
            while (true) {
                val queue = queueController.state.value
                val endAt = queue.timerEndAtMillis ?: break
                val remaining = (endAt - System.currentTimeMillis()).coerceAtLeast(0L)
                _state.update { it.copy(sleepRemainingMs = remaining) }
                if (remaining <= 0L) {
                    playbackGate.cancelResume()
                    engine.pause()
                    queueController.setSleepTimer(null)
                    playbackPreferenceStore.update { it.copy(sleepTimerMinutes = null) }
                    _state.update { it.copy(sleepTimerMinutes = null, sleepRemainingMs = null) }
                    break
                }
                delay(1_000L)
            }
        }
    }

    fun nextPage() {
        val detail = _state.value.detail ?: return
        val next = _state.value.selectedPageIndex + 1
        if (next in detail.pages.indices) {
            selectPage(next)
        } else if (_state.value.externalQueueActive) {
            advanceExternalQueue(forward = true)
        } else if (_state.value.repeatMode == PlaybackRepeatMode.All && detail.pages.isNotEmpty()) {
            selectPage(0)
        }
    }

    fun previousPage() {
        val detail = _state.value.detail ?: return
        val previous = _state.value.selectedPageIndex - 1
        if (previous >= 0) {
            selectPage(previous)
        } else if (_state.value.externalQueueActive) {
            advanceExternalQueue(forward = false)
        } else if (_state.value.repeatMode == PlaybackRepeatMode.All && detail.pages.isNotEmpty()) {
            selectPage(detail.pages.lastIndex)
        }
    }

    fun selectQueueIndex(index: Int) {
        val items = _state.value.queueItems
        if (index !in items.indices) return
        if (index == _state.value.queueIndex) return
        val target = items[index]
        viewModelScope.launch {
            queueController.select(index)
            _state.update { it.copy(pendingQueueTarget = target) }
        }
    }

    fun consumePendingQueueTarget() {
        _state.update { it.copy(pendingQueueTarget = null, pendingRelated = false) }
    }

    private fun advanceExternalQueue(forward: Boolean) {
        val items = _state.value.queueItems
        if (items.size <= 1) return
        val current = _state.value.queueIndex.coerceIn(0, items.lastIndex)
        val targetIndex = when {
            forward && current + 1 in items.indices -> current + 1
            forward && _state.value.repeatMode == PlaybackRepeatMode.All -> 0
            !forward && current - 1 in items.indices -> current - 1
            !forward && _state.value.repeatMode == PlaybackRepeatMode.All -> items.lastIndex
            else -> return
        }
        selectQueueIndex(targetIndex)
    }

    private fun onPlaybackEnded(snapshot: PlaybackSnapshot) {
        if (lastEndedGeneration == snapshot.mediaGeneration) return
        lastEndedGeneration = snapshot.mediaGeneration
        saveCompletedProgress(snapshot)
        if (!playbackGate.allowed || collectionJob?.isActive == true) return
        if (!isPgcMode && !isOfflineMode && _state.value.interactionInfo?.hasChoices == true) {
            _state.update { it.copy(interactionPromptVisible = true, controlsVisible = true) }
            return
        }
        if (_state.value.repeatMode == PlaybackRepeatMode.One) {
            lastEndedGeneration = -1L
            viewModelScope.launch {
                engine.seekTo(0L)
                playWhenVisible()
            }
            return
        }
        val current = _state.value
        val detail = current.detail ?: return
        val prefs = current.playbackPreferences
        val order = PlaybackOrder.resolve(current.repeatMode, prefs.autoPlayNext, prefs.autoPlayRelated)
        if (!order.advance) return
        val next = current.selectedPageIndex + 1
        when {
            next in detail.pages.indices -> selectPage(next)
            current.externalQueueActive -> advanceExternalQueue(forward = true)
            order == PlaybackOrder.Repeat && detail.pages.size > 1 -> selectPage(0)
            order == PlaybackOrder.Repeat -> {
                lastEndedGeneration = -1L
                seekToAndPlay(0L)
            }
            order == PlaybackOrder.Continuous && !isOfflineMode && !isPgcMode -> {
                val related = current.extras.related.firstOrNull {
                    (!it.bvid.isNullOrBlank() || (it.aid ?: 0L) > 0) &&
                        it.bvid != detail.bvid && it.aid != detail.aid
                } ?: return
                _state.update {
                    it.copy(pendingRelated = true, pendingQueueTarget = PlaybackQueueItem(
                        bvid = related.bvid, aid = related.aid, title = related.title,
                    ))
                }
            }
        }
    }

    private fun saveCompletedProgress(snapshot: PlaybackSnapshot) {
        if (!playbackProgressEnabled()) return
        val cid = snapshot.cid ?: return
        if (cid <= 0L || cid != activeCid) return
        val contentId = progressContentId() ?: return
        val durationMs = snapshot.durationMs.coerceAtLeast(snapshot.positionMs).coerceAtLeast(0L)
        if (durationMs <= 0L) return
        progressSaveJob?.cancel()
        progressSaveJob = null
        pendingProgressCid = -1L
        val owner = watchProgressOwner()
        val order = progressSessionOrder
        progressFlushScope.launch {
            progressRepository.save(
                owner = owner,
                contentId = contentId,
                cid = cid,
                positionMs = durationMs,
                durationMs = durationMs,
                sessionOrder = order,
                allowRewind = true,
            )
        }
        reportHistoryProgress(cid, durationMs, durationMs, completed = true)
    }

    private fun flushPendingProgress() {
        val cid = pendingProgressCid
        progressSaveJob?.cancel()
        progressSaveJob = null
        pendingProgressCid = -1L
        if (cid <= 0L || cid != activeCid || pendingProgressContentId.isBlank()) return
        if (!playbackProgressEnabled()) return
        val position = pendingProgressPosition.coerceAtLeast(0L)
        val duration = pendingProgressDuration.coerceAtLeast(0L)
        if (duration <= 0L) return
        val owner = pendingProgressOwner
        val contentId = pendingProgressContentId
        val order = progressSessionOrder
        val allowRewind = pendingProgressAllowRewind
        progressFlushScope.launch {
            progressRepository.save(
                owner = owner,
                contentId = contentId,
                cid = cid,
                positionMs = position,
                durationMs = duration,
                sessionOrder = order,
                allowRewind = allowRewind,
            )
        }
    }

    fun setPlaybackVisibility(pageActive: Boolean, blockBackground: Boolean = false) {
        val resume = playbackGate.setVisibility(pageActive, blockBackground, engine.playWhenReady)
        if (!playbackGate.allowed) {
            engine.pause()
            engine.setLocalMediaControls(false)
            flushPendingProgress()
        } else if (resume) {
            playWhenVisible()
        } else if (!PlaybackService.isRunning()) {
            engine.setLocalMediaControls(true)
        }
    }

    private fun playWhenVisible(): dev.biliglass.playback.MediaError? {
        if (!playbackGate.requestPlay()) return null
        if (PlaybackService.isRunning()) {
            val service = PlaybackServiceBridge.servicePlayback
            val positionMs = service
                ?.takeIf { it.cid == activeCid }
                ?.positionMs
                ?.coerceAtLeast(0L)
            if (positionMs != null) PlaybackService.pause(app)
            PlaybackService.stop(app)
            backgroundHandoffRequested = false
            if (positionMs != null) progressSessionOrder++
            engine.setLocalMediaControls(true)
            videoScope.launch {
                var waitAttempts = 0
                while (PlaybackService.isRunning() && waitAttempts++ < 40) {
                    kotlinx.coroutines.delay(25L)
                }
                if (activeCid <= 0L || !playbackGate.allowed) return@launch
                if (positionMs != null && positionMs > 0L) {
                    engine.seekTo(positionMs)?.let { error ->
                        _state.update { it.copy(playbackError = error.message) }
                        return@launch
                    }
                }
                engine.play()?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                }
            }
            return null
        }
        PlaybackService.stop(app)
        backgroundHandoffRequested = false
        engine.setLocalMediaControls(true)
        return engine.play()
    }

    private fun updateVideoMetadata() {
        val detail = _state.value.detail
        engine.setVideoMetadata(detail?.title.orEmpty(), detail?.owner?.name)
    }

    fun setFullscreen(fullscreen: Boolean) {
        _state.update { it.copy(isFullscreen = fullscreen) }
        publishDanmaku()
    }

    fun setLocked(locked: Boolean) {
        _state.update {
            it.copy(
                locked = locked,
                controlsVisible = if (locked) it.controlsVisible else true,
            )
        }
    }

    fun setControlsVisible(visible: Boolean) {
        _state.update { it.copy(controlsVisible = visible) }
    }

    fun attachVideoSurface(view: SurfaceView?) {
        surfaceView = view
        engine.attachVideoSurfaceView(view)
    }

    fun capturePng(context: Context) = captureController.capturePng(context, surfaceView)

    fun captureGif(context: Context) = captureController.captureGif(context, surfaceView)

    fun cancelCapture() = captureController.cancelCapture()

    fun keepBackgroundPlayback(context: Context, playable: Playable) {
        val positionMs = _state.value.playback.positionMs.coerceAtLeast(0L)
        val started = PlaybackService.start(
            context = context,
            playable = playable,
            title = _state.value.detail?.title.orEmpty(),
            startPositionMs = positionMs,
            epId = activePgcEpId,
            seasonId = activePgcSeasonId,
        )
        if (!started) return
        backgroundHandoffRequested = true
        playbackGate.cancelResume()
        engine.pause()
        engine.setLocalMediaControls(false)
        PlaybackServiceBridge.publishPlayback(
            contentId = playable.contentId,
            cid = playable.cid,
            positionMs = positionMs,
            isPlaying = true,
        )
    }

    /** Hands the active local playback to the media foreground service before going background. */
    fun handoffToBackgroundPlayback(context: Context) {
        if (backgroundHandoffRequested || PlaybackService.isRunning()) return
        val current = _state.value
        val playable = current.currentPlayable ?: return
        if (!(engine.playWhenReady || current.playback.isPlaying || current.playback.state == PlaybackState.Playing)) {
            return
        }
        if (current.playback.state == PlaybackState.Idle || current.playback.state == PlaybackState.Released) return
        val positionMs = engine.livePositionMs()
            .takeIf { it > 0L }
            ?: current.playback.positionMs.coerceAtLeast(0L)
        val started = PlaybackService.start(
            context = context,
            playable = playable,
            title = current.detail?.title.orEmpty(),
            startPositionMs = positionMs,
            epId = activePgcEpId,
            seasonId = activePgcSeasonId,
        )
        if (!started) return
        backgroundHandoffRequested = true
        playbackGate.cancelResume()
        engine.pause()
        engine.setLocalMediaControls(false)
        PlaybackServiceBridge.publishPlayback(
            contentId = playable.contentId,
            cid = playable.cid,
            positionMs = positionMs,
            isPlaying = true,
        )
    }

    /** Reclaims a service-owned video when the detail page returns to the foreground. */
    fun restoreFromBackgroundPlayback() {
        if (!PlaybackService.isRunning()) {
            backgroundHandoffRequested = false
            return
        }
        val service = PlaybackServiceBridge.servicePlayback ?: return
        val playable = _state.value.currentPlayable
        if (activeCid <= 0L || service.cid != activeCid || playable == null || playable.cid != activeCid) return
        backgroundHandoffRequested = false
        val positionMs = service.positionMs.coerceAtLeast(0L)
        val shouldPlay = service.isPlaying
        PlaybackService.pause(app)
        PlaybackService.stop(app)
        progressSessionOrder++
        engine.setLocalMediaControls(true)
        videoScope.launch {
            if (activeCid != service.cid) return@launch
            var waitAttempts = 0
            while (_state.value.playback.state == PlaybackState.Opening && waitAttempts++ < 30) {
                kotlinx.coroutines.delay(100L)
            }
            waitAttempts = 0
            while (PlaybackService.isRunning() && waitAttempts++ < 40) {
                kotlinx.coroutines.delay(25L)
            }
            if (activeCid != service.cid) return@launch
            if (positionMs > 0L) {
                engine.seekTo(positionMs)?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                    return@launch
                }
            }
            if (shouldPlay && playbackGate.allowed) {
                engine.setLocalMediaControls(true)
                engine.play()?.let { error ->
                    _state.update { it.copy(playbackError = error.message) }
                }
            }
        }
    }

    fun clearCaptureMessage() = captureController.clearMessage()

    fun clearDownloadMessage() = _state.update { it.copy(downloadMessage = null) }

    fun dismissDownloadSelection() = _state.update { it.copy(showDownloadSelection = false) }

    fun clearCastMessage() = _state.update { it.copy(castMessage = null) }

    fun dismissCastSheet() = _state.update { it.copy(castResource = null) }

    fun downloadCurrent() {
        val detail = _state.value.detail ?: return
        if (!isPgcMode && !isOfflineMode && detail.pages.isNotEmpty()) {
            if (_state.value.currentPlayable == null) {
                _state.update { it.copy(downloadMessage = "视频尚未准备好，暂时无法缓存") }
            } else {
                _state.update { it.copy(showDownloadSelection = true, downloadMessage = null) }
            }
            return
        }
        enqueueCurrentDownload()
    }

    private fun enqueueCurrentDownload() {
        val detail = _state.value.detail ?: return
        val playable = _state.value.currentPlayable
        if (playable == null) {
            _state.update { it.copy(downloadMessage = "视频尚未准备好，暂时无法缓存") }
            return
        }
        if (isOfflineMode || playable.localManifestId != null) {
            _state.update { it.copy(downloadMessage = "当前已是本地离线内容，无需重复缓存") }
            return
        }
        val owner = CachePolicy.accountOwner(app.sessionRouter.snapshot(AccountRole.Main).accountId)
        val pageIndex = _state.value.selectedPageIndex
        val extras = _state.value.extras.takeIf {
            (detail.pages.getOrNull(pageIndex)?.cid ?: detail.cid) == playable.cid
        }
        val request = OfflineDownloadRequestFactory.fromPlayable(
            playable = playable,
            owner = owner,
            title = detail.title.ifBlank { "视频" },
            partTitle = detail.pages.getOrNull(pageIndex)?.part,
            page = pageIndex + 1,
            coverUrl = detail.pic,
        )?.copy(
            viewPoints = extras?.viewPoints.orEmpty().map { it.copy(cover = null) },
            chapters = extras?.chapters.orEmpty().map { it.copy(cover = null) },
        )
        if (request == null) {
            _state.update {
                it.copy(
                    downloadMessage = if (owner == "anon") {
                        "请先登录并切换可缓存的视频线路"
                    } else {
                        "当前视频暂不支持缓存"
                    },
                )
            }
            return
        }
        _state.update { it.copy(downloadMessage = "正在加入缓存队列…") }
        videoScope.launch {
            val result = try {
                OfflineDownloadHost.get(app).enqueue(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                DownloadEnqueueResult.Rejected(error.message ?: "缓存入队失败")
            }
            _state.update { it.copy(downloadMessage = PlayerDownloadSupport.messageFor(result)) }
        }
    }

    fun requestCast() {
        val playable = _state.value.currentPlayable
        if (playable == null) {
            _state.update { it.copy(castMessage = "视频尚未准备好，暂时无法投屏") }
            return
        }
        val title = _state.value.detail?.title.orEmpty()
        when (val build = PlayerCastResourceFactory.fromPlayable(playable, title)) {
            is CastResourceBuild.Unavailable -> _state.update {
                it.copy(castMessage = build.reason)
            }
            is CastResourceBuild.Ready -> _state.update {
                it.copy(castResource = build.resource, castMessage = null)
            }
        }
    }

    fun onCastHandover(handover: DlnaHandover) {
        _state.update { it.copy(castResource = null) }
        videoScope.launch {
            if (handover.positionMs > 0L) {
                engine.seekTo(handover.positionMs.coerceAtLeast(0L))
            }
            if (handover.wasPlaying) playWhenVisible()
            _state.update {
                it.copy(
                    castMessage = if (handover.remoteStopped) "投屏已结束，已在本地继续播放" else "已收回本地播放",
                )
            }
        }
    }

    fun setCommentSort(sort: Int) {
        if (sort == _state.value.commentSort) return
        val detail = _state.value.detail ?: return
        loadComments(detail.aid, reset = true, sort = sort)
    }

    fun setCommentFilter(filter: CommentFilter, targetMid: Long? = _state.value.commentTargetMid) {
        val normalizedMid = targetMid?.takeIf { it > 0L }
        if (filter == _state.value.commentFilter && normalizedMid == _state.value.commentTargetMid) return
        val detail = _state.value.detail ?: return
        _state.update { it.copy(commentFilter = filter, commentTargetMid = normalizedMid) }
        loadComments(detail.aid, reset = true, sort = _state.value.commentSort)
    }

    fun filterCommentsByUser(mid: Long) {
        if (mid <= 0L) return
        setCommentFilter(CommentFilter.All, mid)
    }

    fun clearCommentUserFilter() {
        setCommentFilter(_state.value.commentFilter, null)
    }

    private fun loadComments(
        oid: Long,
        reset: Boolean,
        sort: Int = _state.value.commentSort,
        keepExisting: Boolean = false,
    ) {
        if (oid <= 0L) {
            _state.update {
                it.copy(
                    commentLoading = false,
                    commentAppending = false,
                    commentInitialError = null,
                    commentAppendError = null,
                    comments = emptyList(),
                    commentCount = 0L,
                )
            }
            return
        }
        if (reset) {
            commentJob?.cancel()
            commentGeneration++
        }
        val generation = commentGeneration
        val offset = if (reset) null else _state.value.commentNextOffset
        val initialSeek = if (reset && !initialCommentSeekConsumed) {
            initial.commentRootRpid?.takeIf { it > 0L }?.also { initialCommentSeekConsumed = true }
        } else {
            null
        }
        val query = CommentQueryState(
            oid = oid,
            type = 1,
            sort = CommentSortPolicy.commentSortForUiSort(sort),
            filter = if (reset) _state.value.commentFilter else _state.value.commentFilter,
            targetMid = _state.value.commentTargetMid,
        )
        _state.update { current ->
            current.copy(
                commentSort = sort,
                commentLoading = reset && !keepExisting,
                commentAppending = !reset,
                commentInitialError = if (reset && !keepExisting) null else current.commentInitialError,
                commentAppendError = null,
                comments = if (reset && !keepExisting) emptyList() else current.comments,
                commentPage = if (reset && !keepExisting) 0 else current.commentPage,
                commentHasMore = if (reset) true else current.commentHasMore,
                commentNextOffset = if (reset) null else current.commentNextOffset,
                commentInputDisabled = if (reset) false else current.commentInputDisabled,
                commentInputHint = if (reset) null else current.commentInputHint,
            )
        }
        val job = videoScope.launch {
            when (val result = app.commentRepository.loadMainFor(query, offset = offset, seekRpid = initialSeek, role = AccountRole.Main)) {
                is ApiResult.Failure -> {
                    if (generation != commentGeneration) return@launch
                    _state.update {
                        when {
                            reset && keepExisting -> it.copy(
                                commentLoading = false,
                                commentActionMessage = "刷新评论失败：${result.error.message}",
                            )
                            reset -> it.copy(commentLoading = false, commentInitialError = result.error.message)
                            else -> it.copy(commentAppending = false, commentAppendError = result.error.message)
                        }
                    }
                }
                is ApiResult.Success -> {
                    if (generation != commentGeneration) return@launch
                    val page = result.value
                    val incoming = (page.topItems + page.items).map(::toReplyDto)
                    val merged = if (reset) {
                        incoming.distinctBy { it.rpid }
                    } else {
                        (_state.value.comments + incoming).distinctBy { it.rpid }
                    }
                    val hasMore = page.hasMore && page.nextOffset != null
                    val topIds = page.topItems.filter { it.isUpTop }.map { it.rpid }.toSet()
                    _state.update {
                        it.copy(
                            commentLoading = false,
                            commentAppending = false,
                            commentInitialError = null,
                            commentAppendError = null,
                            comments = merged,
                            commentCount = page.count,
                            commentPage = if (reset) 1 else it.commentPage + 1,
                            commentHasMore = hasMore,
                            commentNextOffset = page.nextOffset,
                            commentInputDisabled = page.inputDisabled,
                            commentInputHint = page.inputHint,
                            commentPinnedIds = if (reset) topIds else it.commentPinnedIds + topIds,
                            commentsUnavailable = null,
                        )
                    }
                    val dialogTarget = initial.commentDialogRpid?.takeIf { it > 0L }
                    val rootRpid = initial.commentRootRpid?.takeIf { it > 0L }
                    if (!initialCommentDialogOpened && dialogTarget != null && rootRpid != null && dialogTarget != rootRpid) {
                        initialCommentDialogOpened = true
                        loadCommentReplies(rootRpid = rootRpid, append = false, dialogRpid = dialogTarget, forceReload = true)
                    }
                }
            }
        }
        commentJob = job
    }

    fun loadMoreComments() {
        val detail = _state.value.detail ?: return
        val current = _state.value
        if (current.commentLoading || current.commentAppending || !current.commentHasMore) return
        if (current.commentAppendError != null) return
        loadComments(detail.aid, reset = false, sort = current.commentSort)
    }

    fun retryCommentsAppend() {
        val detail = _state.value.detail ?: return
        if (_state.value.commentAppending) return
        loadComments(detail.aid, reset = false, sort = _state.value.commentSort)
    }

    fun retryComments() {
        val detail = _state.value.detail ?: return
        loadComments(detail.aid, reset = true, sort = _state.value.commentSort)
    }

    fun refreshCommentsAfterPost() {
        val detail = _state.value.detail ?: return
        loadComments(detail.aid, reset = true, sort = _state.value.commentSort, keepExisting = true)
    }

    fun loadCommentReplies(
        rootRpid: Long,
        append: Boolean = false,
        dialogRpid: Long? = null,
        forceReload: Boolean = false,
    ) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        if (rootRpid <= 0L) return
        val current = _state.value.commentReplyStates[rootRpid]
        if (append && (current?.loading == true || current?.loadingMore == true || current?.hasMore != true)) return
        if (!append && !forceReload && current?.loading == true) return
        commentReplyJobs[rootRpid]?.cancel()
        val generation = (commentReplyGenerations[rootRpid] ?: 0) + 1
        commentReplyGenerations[rootRpid] = generation
        val targetPage = if (append) (current?.page ?: 0) + 1 else 1
        val activeDialogRpid = when {
            dialogRpid != null -> dialogRpid
            append -> current?.dialogRpid
            forceReload -> null
            else -> current?.dialogRpid
        }
        val resetItems = !append && (forceReload || dialogRpid != null)
        _state.update { state ->
            val base = state.commentReplyStates[rootRpid] ?: CommentReplyUiState()
            state.copy(
                commentReplyStates = state.commentReplyStates + (rootRpid to base.copy(
                    items = if (append) base.items else if (resetItems) emptyList() else base.items,
                    loading = !append,
                    loadingMore = append,
                    error = null,
                    dialogRpid = activeDialogRpid,
                    page = if (append) base.page else 0,
                    hasMore = if (append) base.hasMore else base.hasMore,
                )),
            )
        }
        val job = videoScope.launch {
            val first = try {
                app.commentRepository.loadReplies(
                    oid = oid,
                    root = rootRpid,
                    page = targetPage,
                    pageSize = COMMENT_PAGE_SIZE,
                    type = 1,
                    sort = CommentSortPolicy.replySortParam(replySortType),
                    dialogRpid = activeDialogRpid,
                    role = AccountRole.Main,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure(error.message ?: "回复加载失败", "comment-reply-error"),
                    layer = dev.biliglass.data.network.FailureLayer.Protocol,
                    diagnostic = "comment-reply-error",
                )
            }
            var result = first
            if (!append && activeDialogRpid != null && first is ApiResult.Success) {
                var page = first.value.page
                var items = first.value.items
                var hasMore = first.value.hasMore
                var count = first.value.count
                var root = first.value.root
                var fetchedPages = 1
                while (items.none { it.rpid == activeDialogRpid } && hasMore && fetchedPages < 4) {
                    val nextPage = page + 1
                    val next = try {
                        app.commentRepository.loadReplies(
                            oid = oid,
                            root = rootRpid,
                            page = nextPage,
                            pageSize = COMMENT_PAGE_SIZE,
                            type = 1,
                            sort = CommentSortPolicy.replySortParam(replySortType),
                            dialogRpid = activeDialogRpid,
                            role = AccountRole.Main,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        break
                    }
                    if (next !is ApiResult.Success) break
                    items = (items + next.value.items).distinctBy { it.rpid }
                    page = next.value.page
                    hasMore = next.value.hasMore
                    count = maxOf(count, next.value.count)
                    root = next.value.root ?: root
                    fetchedPages++
                }
                if (fetchedPages > 1) {
                    result = ApiResult.Success(
                        first.value.copy(
                            root = root,
                            items = items,
                            page = page,
                            count = count,
                            hasMore = hasMore,
                        ),
                        httpStatus = first.httpStatus,
                        businessCode = first.businessCode,
                    )
                }
            }
            if (generation != commentReplyGenerations[rootRpid]) return@launch
            when (result) {
                is ApiResult.Failure -> _state.update { state ->
                    val base = state.commentReplyStates[rootRpid] ?: CommentReplyUiState()
                    state.copy(
                        commentReplyStates = state.commentReplyStates + (rootRpid to base.copy(
                            loading = false,
                            loadingMore = false,
                            error = result.error.message,
                        )),
                    )
                }
                is ApiResult.Success -> _state.update { state ->
                    val base = state.commentReplyStates[rootRpid] ?: CommentReplyUiState()
                    val incoming = result.value.items.map { toReplyDto(it) }
                    val merged = (if (append) base.items else emptyList()) + incoming
                    val items = merged.distinctBy { it.rpid }
                    state.copy(
                        commentReplyStates = state.commentReplyStates + (rootRpid to base.copy(
                            items = items,
                            loading = false,
                            loadingMore = false,
                            error = null,
                            page = result.value.page,
                            count = result.value.count,
                            hasMore = result.value.hasMore,
                            dialogRpid = activeDialogRpid,
                        )),
                    )
                }
            }
        }
        commentReplyJobs[rootRpid] = job
    }

    fun loadMoreCommentReplies(rootRpid: Long) {
        loadCommentReplies(rootRpid = rootRpid, append = true)
    }

    fun openReplyDialog(rootRpid: Long, dialogRpid: Long) {
        loadCommentReplies(rootRpid = rootRpid, append = false, dialogRpid = dialogRpid, forceReload = true)
    }

    fun refreshCommentRepliesAfterPost(rootRpid: Long, dialogRpid: Long? = null) {
        loadCommentReplies(rootRpid = rootRpid, append = false, dialogRpid = dialogRpid, forceReload = true)
    }

    fun clearCommentActionMessage() = _state.update { it.copy(commentActionMessage = null) }

    fun dismissCommentTranslationNotice() = _state.update { it.copy(commentTranslationNotice = null) }

    fun dismissCommentAntiFraud() = _state.update { it.copy(commentAntiFraudResult = null) }

    /** Checks anonymous vs logged-in visibility for one comment to detect shadow bans. */
    fun verifyCommentStatus(rpid: Long) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        val reply = findReply(rpid) ?: run {
            _state.update { it.copy(commentActionMessage = "未找到要核查的评论") }
            return
        }
        _state.update {
            it.copy(commentActionInFlight = true, commentActionMessage = "正在核查评论可见性…")
        }
        videoScope.launch {
            commentWriteMutex.withLock {
                val result = try {
                    app.commentRepository.verifyCommentStatus(
                        oid = oid,
                        rpid = rpid,
                        type = 1,
                        root = reply.root,
                        parent = reply.parent,
                        mid = reply.mid,
                        message = reply.message,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure(error.message ?: "评论核查失败", "antifraud-error"),
                        layer = dev.biliglass.data.network.FailureLayer.Protocol,
                        diagnostic = "antifraud-error",
                    )
                }
                _state.update { state ->
                    when (result) {
                        is ApiResult.Success -> state.copy(
                            commentActionInFlight = false,
                            commentActionMessage = null,
                            commentAntiFraudResult = result.value,
                        )
                        is ApiResult.Failure -> state.copy(
                            commentActionInFlight = false,
                            commentActionMessage = "核查失败：${result.error.message}",
                        )
                    }
                }
            }
        }
    }

    fun toggleCommentLike(rpid: Long, target: Boolean? = null) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        val reply = findReply(rpid) ?: return
        val currentReaction = _state.value.commentReactions[rpid] ?: CommentReaction()
        val nextTarget = target ?: !currentReaction.liked
        val transition = CommentActionPolicy.toggleLike(currentReaction, reply.like, nextTarget)
        val originalLike = reply.like
        _state.update {
            it.copy(
                commentReactions = it.commentReactions + (rpid to transition.reaction),
                commentActionMessage = null,
                commentActionInFlight = true,
            )
        }
        updateReplyEverywhere(rpid) { it.copy(like = transition.likeCount) }
        videoScope.launch {
            commentWriteMutex.withLock {
                val outcome = commentWriteCall {
                    app.commentRepository.toggleCommentLike(oid = oid, rpid = rpid, like = nextTarget)
                }
                when (outcome) {
                    is WriteOutcome.Confirmed -> _state.update {
                        it.copy(
                            commentActionInFlight = false,
                            commentActionMessage = if (nextTarget) "已点赞" else "已取消点赞",
                        )
                    }
                    is WriteOutcome.Rejected -> {
                        rollbackCommentReaction(rpid, currentReaction, originalLike)
                        _state.update {
                            it.copy(commentActionInFlight = false, commentActionMessage = outcome.error.message)
                        }
                    }
                    is WriteOutcome.Uncertain -> {
                        rollbackCommentReaction(rpid, currentReaction, originalLike)
                        _state.update {
                            it.copy(
                                commentActionInFlight = false,
                                commentActionMessage = "点赞结果未确认：${outcome.error.message}，请刷新后核对",
                            )
                        }
                    }
                }
            }
        }
    }

    fun toggleCommentDislike(rpid: Long, target: Boolean? = null) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        val reply = findReply(rpid) ?: return
        val currentReaction = _state.value.commentReactions[rpid] ?: CommentReaction()
        val nextTarget = target ?: !currentReaction.disliked
        val transition = CommentActionPolicy.toggleDislike(currentReaction, reply.like, nextTarget)
        val originalLike = reply.like
        _state.update {
            it.copy(
                commentReactions = it.commentReactions + (rpid to transition.reaction),
                commentActionMessage = null,
                commentActionInFlight = true,
            )
        }
        updateReplyEverywhere(rpid) { it.copy(like = transition.likeCount) }
        videoScope.launch {
            commentWriteMutex.withLock {
                val outcome = commentWriteCall {
                    app.commentRepository.toggleCommentDislike(oid = oid, rpid = rpid, dislike = nextTarget)
                }
                when (outcome) {
                    is WriteOutcome.Confirmed -> _state.update {
                        it.copy(
                            commentActionInFlight = false,
                            commentActionMessage = if (nextTarget) "已点踩" else "已取消点踩",
                        )
                    }
                    is WriteOutcome.Rejected -> {
                        rollbackCommentReaction(rpid, currentReaction, originalLike)
                        _state.update {
                            it.copy(commentActionInFlight = false, commentActionMessage = outcome.error.message)
                        }
                    }
                    is WriteOutcome.Uncertain -> {
                        rollbackCommentReaction(rpid, currentReaction, originalLike)
                        _state.update {
                            it.copy(
                                commentActionInFlight = false,
                                commentActionMessage = "点踩结果未确认：${outcome.error.message}，请刷新后核对",
                            )
                        }
                    }
                }
            }
        }
    }

    fun reportComment(
        rpid: Long,
        reasonType: Int,
        reasonDesc: String? = null,
        banUid: Boolean = true,
    ) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        _state.update { it.copy(commentActionInFlight = true, commentActionMessage = "正在提交举报…") }
        videoScope.launch {
            commentWriteMutex.withLock {
                val outcome = commentWriteCall {
                    app.commentRepository.reportComment(
                        oid = oid,
                        rpid = rpid,
                        reasonType = reasonType,
                        reasonDesc = reasonDesc,
                        banUid = banUid,
                    )
                }
                _state.update {
                    it.copy(
                        commentActionInFlight = false,
                        commentActionMessage = when (outcome) {
                            is WriteOutcome.Confirmed -> "举报已提交"
                            is WriteOutcome.Rejected -> outcome.error.message
                            is WriteOutcome.Uncertain -> "举报结果未确认：${outcome.error.message}，请刷新后核对"
                        },
                    )
                }
            }
        }
    }

    fun deleteComment(rpid: Long, rootRpid: Long? = null) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        _state.update { it.copy(commentActionInFlight = true, commentActionMessage = "正在删除评论…") }
        videoScope.launch {
            commentWriteMutex.withLock {
                val outcome = commentWriteCall {
                    app.commentRepository.deleteComment(
                        oid = oid,
                        rpid = rpid,
                        rootRpid = rootRpid,
                    )
                }
                when (outcome) {
                    is WriteOutcome.Confirmed -> {
                        removeReplyEverywhere(rpid)
                        _state.update {
                            it.copy(
                                commentActionInFlight = false,
                                commentActionMessage = "评论已删除",
                                commentCount = (it.commentCount - 1L).coerceAtLeast(0L),
                            )
                        }
                    }
                    is WriteOutcome.Rejected -> _state.update {
                        it.copy(commentActionInFlight = false, commentActionMessage = outcome.error.message)
                    }
                    is WriteOutcome.Uncertain -> _state.update {
                        it.copy(
                            commentActionInFlight = false,
                            commentActionMessage = "删除结果未确认：${outcome.error.message}，请刷新后核对",
                        )
                    }
                }
            }
        }
    }

    fun setCommentPinned(rpid: Long, pinned: Boolean) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        _state.update { it.copy(commentActionInFlight = true, commentActionMessage = "正在更新置顶状态…") }
        videoScope.launch {
            commentWriteMutex.withLock {
                val outcome = commentWriteCall {
                    app.commentRepository.setCommentPinned(oid = oid, rpid = rpid, pinned = pinned)
                }
                _state.update { current ->
                    val pinnedIds = if (outcome is WriteOutcome.Confirmed) {
                        if (pinned) current.commentPinnedIds + rpid else current.commentPinnedIds - rpid
                    } else {
                        current.commentPinnedIds
                    }
                    current.copy(
                        commentActionInFlight = false,
                        commentActionMessage = when (outcome) {
                            is WriteOutcome.Confirmed -> if (pinned) "评论已置顶" else "已取消置顶"
                            is WriteOutcome.Rejected -> outcome.error.message
                            is WriteOutcome.Uncertain -> "置顶结果未确认：${outcome.error.message}，请刷新后核对"
                        },
                        commentPinnedIds = pinnedIds,
                    )
                }
            }
        }
    }

    fun translateComment(rpid: Long) {
        val oid = _state.value.detail?.aid?.takeIf { it > 0L } ?: return
        val existing = _state.value.commentTranslations[rpid]
        if (existing != null) {
            _state.update {
                it.copy(commentTranslations = it.commentTranslations - rpid, commentActionMessage = "已关闭评论翻译")
            }
            return
        }
        _state.update { it.copy(commentActionInFlight = true, commentActionMessage = "正在翻译评论…") }
        videoScope.launch {
            commentWriteMutex.withLock {
                val result = try {
                    app.commentRepository.translateComment(oid = oid, rpid = rpid)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure(error.message ?: "评论翻译失败", "comment-translate-error"),
                        layer = dev.biliglass.data.network.FailureLayer.Protocol,
                        diagnostic = "comment-translate-error",
                    )
                }
                when (result) {
                    is ApiResult.Success -> _state.update {
                        it.copy(
                            commentActionInFlight = false,
                            commentActionMessage = null,
                            commentTranslations = it.commentTranslations + (rpid to result.value),
                        )
                    }
                    is ApiResult.Failure -> _state.update {
                        it.copy(
                            commentActionInFlight = false,
                            commentActionMessage = null,
                            commentTranslationNotice = result.error.message.ifBlank { "评论翻译不可用" },
                        )
                    }
                }
            }
        }
    }

    private suspend fun <T> commentWriteCall(block: suspend () -> WriteOutcome<T>): WriteOutcome<T> =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            WriteOutcome.Uncertain(
                DomainError.ProtocolFailure(error.message ?: "评论操作异常", "comment-write-exception"),
                "comment-write-exception",
            )
        }

    private fun rollbackCommentReaction(rpid: Long, reaction: CommentReaction, like: Long) {
        _state.update { state ->
            val map = if (!reaction.liked && !reaction.disliked) {
                state.commentReactions - rpid
            } else {
                state.commentReactions + (rpid to reaction)
            }
            state.copy(commentReactions = map)
        }
        updateReplyEverywhere(rpid) { it.copy(like = like) }
    }

    private fun findReply(rpid: Long): ReplyDto? {
        findReplyIn(_state.value.comments, rpid)?.let { return it }
        for (replyState in _state.value.commentReplyStates.values) {
            findReplyIn(replyState.items, rpid)?.let { return it }
        }
        return null
    }

    private fun findReplyIn(items: List<ReplyDto>, rpid: Long): ReplyDto? {
        for (reply in items) {
            if (reply.rpid == rpid) return reply
            findReplyIn(reply.replies, rpid)?.let { return it }
        }
        return null
    }

    private fun updateReplyEverywhere(rpid: Long, transform: (ReplyDto) -> ReplyDto) {
        fun mapList(items: List<ReplyDto>): List<ReplyDto> = items.map { reply ->
            val self = if (reply.rpid == rpid) transform(reply) else reply
            val children = mapList(self.replies)
            if (self === reply && children === self.replies) reply else self.copy(replies = children)
        }
        _state.update { state ->
            state.copy(
                comments = mapList(state.comments),
                commentReplyStates = state.commentReplyStates.mapValues { (_, value) ->
                    value.copy(items = mapList(value.items))
                },
            )
        }
    }

    private fun removeReplyEverywhere(rpid: Long) {
        fun filterList(items: List<ReplyDto>): List<ReplyDto> = items.mapNotNull { reply ->
            if (reply.rpid == rpid) return@mapNotNull null
            val children = filterList(reply.replies)
            if (children.size == reply.replies.size) reply else reply.copy(replies = children)
        }
        _state.update { state ->
            state.copy(
                comments = filterList(state.comments),
                commentReplyStates = state.commentReplyStates.mapValues { (_, value) ->
                    value.copy(items = filterList(value.items))
                },
                commentReactions = state.commentReactions - rpid,
                commentTranslations = state.commentTranslations - rpid,
            )
        }
    }

    private fun toReplyDto(item: CommentItem): ReplyDto = ReplyDto(
        rpid = item.rpid,
        oid = item.oid,
        mid = item.mid,
        root = item.root,
        parent = item.parent,
        ctime = item.ctime,
        like = item.like,
        member = ReplyMemberDto(
            mid = item.member.mid,
            uname = item.member.uname,
            face = item.member.face,
        ),
        message = item.message,
        pictures = item.pictures,
        replyCount = item.replyCount,
        replies = item.replies.map { toReplyDto(it) },
    )

    fun setDanmakuEnabled(enabled: Boolean) {
        _state.update { it.copy(danmakuEnabled = enabled) }
        viewModelScope.launch { danmakuSettingsStore.update { it.copy(enabled = enabled) } }
    }

    fun updateDanmakuSettings(transform: (DanmakuSettings) -> DanmakuSettings) {
        _state.update {
            val next = transform(it.danmakuSettings).sanitized()
            it.copy(danmakuSettings = next, danmakuEnabled = next.enabled)
        }
        viewModelScope.launch {
            danmakuSettingsStore.update(transform)
            publishDanmaku()
        }
    }

    private fun segmentForPosition(positionMs: Long): Int =
        (positionMs.coerceAtLeast(0L) / DANMAKU_SEGMENT_MS).toInt() + 1

    private fun loadDanmaku(cid: Long, segment: Int) {
        cancelDanmakuWork()
        danmakuCid = cid
        danmakuGeneration++
        danmakuSegments.reset(cid, danmakuGeneration)
        val requestedSegment = segment.coerceAtLeast(1)
        _state.update {
            it.copy(
                danmaku = emptyList(),
                danmakuCid = cid,
                danmakuSegment = requestedSegment,
                danmakuLoading = true,
                danmakuError = null,
                danmakuClosedByOwner = false,
            )
        }
        pendingDanmakuRequest = cid to requestedSegment
        if (_state.value.loadingPlayback) return
        startPendingDanmaku()
    }

    private fun startPendingDanmaku() {
        val request = pendingDanmakuRequest ?: return
        pendingDanmakuRequest = null
        if (request.first != danmakuCid) return
        ensureDanmakuForPosition(
            cid = request.first,
            positionMs = (request.second.coerceAtLeast(1) - 1) * DANMAKU_SEGMENT_MS,
            force = true,
        )
    }

    private fun ensureDanmakuForPosition(cid: Long, positionMs: Long, force: Boolean = false) {
        if (danmakuCid != cid) return
        if (!force && _state.value.loadingPlayback) return
        if (isOfflineMode) {
            publishDanmaku()
            return
        }
        val generation = danmakuGeneration
        val requests = danmakuSegments.onPosition(cid, positionMs, generation)
        val segment = danmakuSegments.currentSegment()
        if (segment != _state.value.danmakuSegment) {
            _state.update { it.copy(danmakuSegment = segment, danmakuError = null) }
        }
        for (request in requests) loadDanmakuSegment(request.cid, request.segmentIndex, request.generation)
        publishDanmaku()
    }

    private fun loadDanmakuSegment(cid: Long, segment: Int, generation: Long) {
        if (isOfflineMode) return
        if (danmakuCid != cid || generation != danmakuGeneration) return
        val key = "$cid:$generation:$segment"
        if (danmakuJobs[key]?.isActive == true) return
        val job = videoScope.launch {
            val offline = withContext(Dispatchers.IO) { danmakuSegmentStore.load(cid, segment) }
            if (offline != null) {
                if (danmakuSegments.markLoaded(cid, generation, segment, offline)) {
                    _state.update { it.copy(danmakuLoading = false, danmakuError = null) }
                    publishDanmaku()
                    danmakuJobs.remove(key)
                    return@launch
                }
            }
            val result = try {
                app.danmakuRepository.loadSegment(cid = cid, segmentIndex = segment)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("弹幕加载失败", "danmaku-unexpected"),
                    layer = dev.biliglass.data.network.FailureLayer.Protocol,
                    diagnostic = "danmaku-unexpected",
                )
            }
            if (generation != danmakuGeneration || danmakuCid != cid) return@launch
            danmakuJobs.remove(key)
            when (result) {
                is ApiResult.Failure -> {
                    danmakuSegments.markFailed(cid, generation, segment)
                    if (segment == _state.value.danmakuSegment) {
                        _state.update { it.copy(danmakuLoading = false, danmakuError = result.error.message) }
                    }
                }
                is ApiResult.Success -> {
                    val page = result.value
                    val items = page.items
                    withContext(Dispatchers.IO) { danmakuSegmentStore.save(cid, segment, items) }
                    if (generation != danmakuGeneration || danmakuCid != cid) return@launch
                    danmakuSegments.markLoaded(cid, generation, segment, items)
                    _state.update {
                        it.copy(
                            danmakuLoading = false,
                            danmakuError = null,
                            danmakuClosedByOwner = it.danmakuClosedByOwner || page.closedByOwner,
                        )
                    }
                    publishDanmaku()
                }
            }
        }
        danmakuJobs[key] = job
    }

    private fun publishDanmaku() {
        val cid = danmakuCid ?: return
        val generation = danmakuGeneration
        val ui = _state.value
        val segment = ui.danmakuSegment
        if (danmakuSegments.cached(cid, generation, segment) == null && ui.danmaku.isEmpty()) return
        val position = ui.playback.positionMs.takeIf { ui.playback.cid == cid }
            ?: engine.livePositionMs()
        val duration = ui.playback.durationMs
        val heatSeed = if (cid == activeCid && ui.playback.cid == cid && ui.showHeat &&
            ui.heat.samples.isEmpty() && cachedHeatCid != cid && duration in 1..DANMAKU_SEGMENT_MS
        ) {
            danmakuSegments.cached(cid, generation, 1)
        } else {
            null
        }
        val localSelf = ui.danmaku.filter { item ->
            item.isSelf && item.id < 0L &&
                position >= item.progressMs &&
                position - item.progressMs <= 8_000L
        }
        val raw = (danmakuSegments.visibleItems(cid, generation, position) + localSelf)
            .distinctBy { item -> item.id to item.progressMs }
        val settings = ui.danmakuSettings
        val fullscreen = ui.isFullscreen
        val selfHash = app.sessionRouter.snapshot(AccountRole.Main).accountId
            ?.let(DanmakuUserHash::fromMid)
        val ownerHash = ui.detail?.owner?.mid
            ?.takeIf { it > 0L }
            ?.let(DanmakuUserHash::fromMid)
        val displayGeneration = ++danmakuPublishGeneration
        danmakuPublishJob?.cancel()
        danmakuPublishJob = videoScope.launch {
            val (computed, localHeat) = withContext(Dispatchers.Default) {
                val display = computeDanmakuDisplay(raw, settings, fullscreen, selfHash, ownerHash)
                val heat = heatSeed?.let { complete ->
                    cachedHeat(duration, complete.map { it.progressMs })
                }
                display to heat
            }
            if (cid != danmakuCid || generation != danmakuGeneration ||
                displayGeneration != danmakuPublishGeneration
            ) return@launch
            if (localHeat != null) cachedHeatCid = cid
            _state.update { current ->
                if (current.danmakuCid != cid) current else current.copy(
                    danmaku = computed.displayed,
                    danmakuMetrics = computed.metrics,
                    heat = localHeat ?: current.heat,
                    danmakuLoading = current.danmakuLoading && computed.displayed.isEmpty(),
                    danmakuError = if (computed.displayed.isNotEmpty()) null else current.danmakuError,
                )
            }
        }
    }

    fun onDanmakuMetrics(metrics: DanmakuMetrics) {
        _state.update { current ->
            val base = current.danmakuMetrics
            val displayed = metrics.displayed.coerceIn(0, current.danmaku.size)
            val next = base.copy(
                displayed = displayed,
                dropped = maxOf(base.dropped, current.danmaku.size - displayed),
            )
            if (next == base) current else current.copy(danmakuMetrics = next)
        }
    }

    fun retryDanmaku() {
        val cid = _state.value.danmakuCid ?: _state.value.detail?.let { detail ->
            detail.pages.getOrNull(_state.value.selectedPageIndex)?.cid ?: detail.cid
        } ?: return
        loadDanmaku(cid, _state.value.danmakuSegment.coerceAtLeast(1))
    }

    fun onDanmakuSelected(rendered: RenderedDanmaku) {
        if (_state.value.playback.isPlaying) engine.pause()
        _state.update { it.copy(danmakuSelected = rendered.item, danmakuActionMessage = null) }
    }

    fun dismissDanmakuAction() {
        _state.update { it.copy(danmakuSelected = null) }
    }

    fun clearDanmakuActionMessage() {
        _state.update { it.copy(danmakuActionMessage = null) }
    }

    fun likeSelectedDanmaku(liked: Boolean = true) {
        val item = _state.value.danmakuSelected ?: return
        val cid = _state.value.playback.cid ?: _state.value.danmakuCid ?: return
        videoScope.launch {
            val outcome = danmakuActionRepository.like(cid, item.id, liked)
            _state.update {
                it.copy(danmakuActionMessage = writeOutcomeMessage(outcome, if (liked) "已点赞" else "已取消点赞"))
            }
        }
    }

    fun reportSelectedDanmaku() {
        val item = _state.value.danmakuSelected ?: return
        val cid = _state.value.playback.cid ?: _state.value.danmakuCid ?: return
        videoScope.launch {
            val outcome = danmakuActionRepository.report(cid, item.id, reason = 1, content = item.content, block = true)
            _state.update { it.copy(danmakuActionMessage = writeOutcomeMessage(outcome, "举报已提交")) }
        }
    }

    fun blockSelectedDanmaku() {
        val item = _state.value.danmakuSelected ?: return
        videoScope.launch {
            if (item.userHash.isNotBlank()) {
                danmakuSettingsStore.blockUserHash(item.userHash)
            } else if (item.content.isNotBlank()) {
                danmakuSettingsStore.addKeyword(item.content)
            }
            _state.update { it.copy(danmakuSelected = null, danmakuActionMessage = "已屏蔽该弹幕") }
            publishDanmaku()
        }
    }

    fun sendDanmaku(
        message: String,
        mode: Int = 1,
        color: Int = 0xFFFFFF,
        progressMs: Long? = null,
    ) {
        val bvid = activeBvid?.takeIf { it.isNotBlank() }
            ?: _state.value.detail?.bvid?.takeIf { it.isNotBlank() }.orEmpty()
        val cid = _state.value.playback.cid ?: _state.value.danmakuCid ?: 0L
        sendDanmaku(
            DanmakuSendRequest(
                bvid = bvid,
                cid = cid,
                message = message,
                progressMs = progressMs ?: _state.value.playback.positionMs,
                mode = mode,
                color = color,
            ),
        )
    }

    fun sendDanmaku(request: DanmakuSendRequest) {
        if (isOfflineMode) {
            _state.update { it.copy(danmakuActionMessage = "离线模式不支持发送弹幕") }
            return
        }
        if (_state.value.danmakuClosedByOwner) {
            _state.update { it.copy(danmakuActionMessage = "UP 主已关闭该视频的弹幕") }
            return
        }
        val bvid = request.bvid.takeIf { it.isNotBlank() }
            ?: activeBvid?.takeIf { it.isNotBlank() }
            ?: _state.value.detail?.bvid?.takeIf { it.isNotBlank() }
            ?: run {
                _state.update { it.copy(danmakuActionMessage = "当前内容不支持发送弹幕") }
                return
            }
        val cid = request.cid.takeIf { it > 0L }
            ?: _state.value.playback.cid
            ?: _state.value.danmakuCid
            ?: return
        val text = request.message.trim()
        if (text.isEmpty()) return
        if (_state.value.danmakuSendInFlight) return
        val now = System.currentTimeMillis()
        if (now - lastDanmakuSendAtMillis < 1_500L) {
            _state.update { it.copy(danmakuActionMessage = "发送过于频繁，请稍后再试") }
            return
        }
        lastDanmakuSendAtMillis = now
        _state.update { it.copy(danmakuSendInFlight = true, danmakuActionMessage = null) }
        val position = (if (request.progressMs > 0L) request.progressMs else _state.value.playback.positionMs).coerceAtLeast(0L)
        val normalized = request.copy(
            bvid = bvid,
            cid = cid,
            message = text,
            progressMs = position,
            clientOrderId = request.clientOrderId?.takeIf { it.isNotBlank() }
                ?: "dm-$cid-${System.nanoTime()}",
        )
        videoScope.launch {
            val outcome = danmakuActionRepository.send(normalized)
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    if (!outcome.value.visible) {
                        _state.update {
                            it.copy(
                                danmakuSendInFlight = false,
                                danmakuActionMessage = "弹幕已发送，审核通过后可见",
                            )
                        }
                    } else {
                        val local = DanmakuItem(
                            id = -(System.nanoTime() and 0x7FFFFFFF),
                            progressMs = position,
                            mode = normalized.mode,
                            color = normalized.color,
                            content = text,
                            ctime = System.currentTimeMillis() / 1000L,
                            weight = 7,
                            pool = normalized.pool,
                            fontSize = normalized.fontSize,
                            isSelf = true,
                        )
                        _state.update {
                            it.copy(
                                danmaku = (it.danmaku + local).distinctBy { item -> item.id to item.progressMs },
                                danmakuSendInFlight = false,
                                danmakuActionMessage = "弹幕已发送",
                            )
                        }
                    }
                }
                is WriteOutcome.Rejected -> _state.update {
                    it.copy(danmakuSendInFlight = false, danmakuActionMessage = outcome.error.message)
                }
                is WriteOutcome.Uncertain -> _state.update {
                    it.copy(
                        danmakuSendInFlight = false,
                        danmakuActionMessage = "发送结果未确认，请保留草稿并稍后核对",
                    )
                }
            }
        }
    }

    private fun writeOutcomeMessage(outcome: WriteOutcome<*>, success: String): String = when (outcome) {
        is WriteOutcome.Confirmed -> success
        is WriteOutcome.Rejected -> outcome.error.message
        is WriteOutcome.Uncertain -> "操作结果未确认，请稍后核对"
    }

    private fun cancelDanmakuWork() {
        pendingDanmakuRequest = null
        danmakuPublishGeneration++
        danmakuPublishJob?.cancel()
        danmakuPublishJob = null
        danmakuJobs.values.forEach { it.cancel() }
        danmakuJobs.clear()
    }

    private fun subtitleTrackKey(track: SubtitleTrack?): Triple<String, String?, String?>? =
        track?.let { Triple(it.lan, it.url, it.localPath) }

    private fun resetSubtitles() {
        subtitleGeneration++
        subtitleCid = -1L
        subtitleTrackJob?.cancel()
        subtitleCueJob?.cancel()
        translationJob?.cancel()
        _state.update {
            it.copy(
                subtitleTracks = emptyList(),
                selectedSubtitle = null,
                subtitleCues = emptyList(),
                translatedCues = null,
                subtitleError = null,
                translationStatus = null,
                subtitleStyle = it.subtitleStyle.copy(showTranslation = false),
            )
        }
    }

    private fun loadSubtitlesForPlayable(playable: Playable, detail: VideoDetailDto?) {
        if (subtitleCid == playable.cid && _state.value.subtitleTracks.isNotEmpty()) {
            return
        }
        resetSubtitles()
        val requestGen = subtitleGeneration
        val targetCid = playable.cid
        subtitleCid = targetCid
        val embedded = SubtitleTrackOrdering.order(
            subtitleRepository.tracksFromPlayable(playable)
                .filter { track ->
                    track.localPath != null ||
                        SubtitleUrlValidator.matchesVideo(track.url, detail?.aid, targetCid)
                }
                .distinctBy { it.localPath ?: it.url ?: it.lan },
        )
        if (embedded.isNotEmpty()) {
            _state.update { it.copy(subtitleTracks = embedded, subtitleError = null) }
            selectPreferredSubtitle(embedded)
        }
        val remoteBvid = detail?.bvid?.takeIf { it.startsWith("BV", ignoreCase = true) }
            ?: activeBvid?.takeIf { it.startsWith("BV", ignoreCase = true) }
        val remoteAid = detail?.aid?.takeIf { it > 0L }
        if (remoteBvid.isNullOrBlank() && remoteAid == null) {
            _state.update {
                it.copy(
                    subtitleTracks = embedded,
                    subtitleError = if (embedded.isEmpty()) "当前内容没有字幕轨道" else null,
                )
            }
            return
        }
        subtitleTrackJob = videoScope.launch {
            val result = subtitleRepository.loadTracks(
                bvid = remoteBvid,
                aid = remoteAid,
                cid = targetCid,
                role = AccountRole.Main,
                seasonId = activePgcSeasonId,
                epId = activePgcEpId,
                onPlayerInfo = { envelope ->
                    if (isPgcMode && subtitleGeneration == requestGen && activeCid == targetCid) {
                        publishChapters(extrasRepository.playerMetadata(envelope))
                    }
                },
            )
            if (subtitleGeneration != requestGen || activeCid != targetCid) return@launch
            val remote = (result as? ApiResult.Success)?.value.orEmpty()
            val tracks = SubtitleTrackOrdering.order(
                (embedded + remote).distinctBy { Triple(it.lan, it.url, it.localPath) },
            )
            _state.update { current ->
                current.copy(
                    subtitleTracks = tracks,
                    subtitleError = if (tracks.isEmpty() && result is ApiResult.Failure) result.error.message else null,
                )
            }
            if (tracks.isNotEmpty() && shouldAutoSelectPreferredSubtitle(
                    _state.value.subtitleStyle,
                    _state.value.selectedSubtitle != null,
                )
            ) {
                selectPreferredSubtitle(tracks)
            }
        }
    }

    private fun selectPreferredSubtitle(tracks: List<SubtitleTrack>) {
        if (!shouldAutoSelectPreferredSubtitle(
                _state.value.subtitleStyle,
                _state.value.selectedSubtitle != null,
            )
        ) {
            return
        }
        val preferred = _state.value.subtitleStyle.selectedLanguage
        val track = tracks.firstOrNull { it.lan == preferred }
            ?: tracks.firstOrNull { !it.isAi && it.lan.startsWith("zh") }
            ?: tracks.firstOrNull { !it.isAi }
            ?: tracks.firstOrNull()
        if (track != null && subtitleTrackKey(_state.value.selectedSubtitle) != subtitleTrackKey(track)) {
            selectSubtitle(track, persistPreference = false)
        }
    }

    fun selectSubtitle(track: SubtitleTrack?, persistPreference: Boolean = true) {
        if (track == null) {
            subtitleCueJob?.cancel()
            translationJob?.cancel()
            _state.update {
                it.copy(
                    selectedSubtitle = null,
                    subtitleCues = emptyList(),
                    translatedCues = null,
                    translationStatus = null,
                    subtitleStyle = subtitleStyleAfterSelection(
                        current = it.subtitleStyle,
                        hasTrack = false,
                        explicit = persistPreference,
                    ),
                )
            }
            if (persistPreference) {
                viewModelScope.launch {
                    subtitleSettingsStore.update {
                        it.copy(enabled = false, showTranslation = false)
                    }
                }
            }
            return
        }
        subtitleCueJob?.cancel()
        translationJob?.cancel()
        val requestGen = subtitleGeneration
        val requestCid = activeCid
        val trackKey = subtitleTrackKey(track)
        val wasTranslating = _state.value.subtitleStyle.showTranslation
        val retranslateTarget = _state.value.subtitleStyle.translationTargetLanguage ?: "zh-CN"
        _state.update {
            it.copy(
                selectedSubtitle = track,
                subtitleCues = emptyList(),
                translatedCues = null,
                subtitleError = null,
                translationStatus = null,
                subtitleStyle = subtitleStyleAfterSelection(
                    current = it.subtitleStyle,
                    hasTrack = true,
                    explicit = persistPreference,
                ),
            )
        }
        if (persistPreference) {
            viewModelScope.launch {
                subtitleSettingsStore.update {
                    it.copy(
                        enabled = true,
                        selectedLanguage = if (track.localPath == null) track.lan else it.selectedLanguage,
                        showTranslation = false,
                    )
                }
            }
        }
        subtitleCueJob = videoScope.launch {
            when (val result = subtitleRepository.loadCues(track)) {
                is ApiResult.Failure -> {
                    if (subtitleGeneration != requestGen || activeCid != requestCid) return@launch
                    if (subtitleTrackKey(_state.value.selectedSubtitle) != trackKey) return@launch
                    _state.update { it.copy(subtitleError = result.error.message) }
                }
                is ApiResult.Success -> {
                    if (subtitleGeneration != requestGen || activeCid != requestCid) return@launch
                    if (subtitleTrackKey(_state.value.selectedSubtitle) != trackKey) return@launch
                    _state.update { it.copy(subtitleCues = result.value, subtitleError = null) }
                    if (wasTranslating) toggleTranslation(retranslateTarget)
                }
            }
        }
    }

    fun updateSubtitleStyle(transform: (SubtitleStyleSettings) -> SubtitleStyleSettings) {
        val wasEnabled = _state.value.subtitleStyle.enabled
        val next = transform(_state.value.subtitleStyle).sanitized().let { candidate ->
            if (candidate.showTranslation && _state.value.translatedCues == null) {
                candidate.copy(showTranslation = false)
            } else {
                candidate
            }
        }
        _state.update { it.copy(subtitleStyle = next) }
        viewModelScope.launch { subtitleSettingsStore.update { next } }
        if (!wasEnabled && next.enabled && _state.value.selectedSubtitle == null) {
            selectPreferredSubtitle(_state.value.subtitleTracks)
        }
    }

    fun dragSubtitle(offsetX: Float, offsetY: Float) {
        _state.update {
            it.copy(
                subtitleStyle = it.subtitleStyle.copy(offsetX = offsetX, offsetY = offsetY).sanitized(),
            )
        }
    }

    fun commitSubtitlePosition() {
        val current = _state.value.subtitleStyle
        viewModelScope.launch { subtitleSettingsStore.update { current } }
    }

    fun toggleTranslation(targetLanguage: String = "zh-CN") {
        val current = _state.value.subtitleStyle
        val requested = targetLanguage.trim().ifBlank {
            current.translationTargetLanguage ?: "zh-CN"
        }
        if (current.showTranslation && (requested == current.translationTargetLanguage || targetLanguage.isBlank())) {
            translationJob?.cancel()
            translationJob = null
            _state.update { it.copy(subtitleStyle = current.copy(showTranslation = false), translationStatus = null) }
            viewModelScope.launch { subtitleSettingsStore.update { it.copy(showTranslation = false) } }
            return
        }
        val cues = _state.value.subtitleCues
        if (cues.isEmpty()) {
            _state.update {
                it.copy(
                    translationStatus = "当前没有可翻译的字幕",
                    subtitleStyle = it.subtitleStyle.copy(showTranslation = false),
                )
            }
            viewModelScope.launch { subtitleSettingsStore.update { it.copy(showTranslation = false) } }
            return
        }
        translationJob?.cancel()
        val requestGen = subtitleGeneration
        val requestCid = activeCid
        val requestTrackKey = subtitleTrackKey(_state.value.selectedSubtitle)
        _state.update {
            it.copy(
                translatedCues = null,
                translationStatus = "正在翻译为 $requested…",
                subtitleStyle = it.subtitleStyle.copy(
                    showTranslation = false,
                    translationTargetLanguage = requested,
                ),
            )
        }
        translationJob = videoScope.launch {
            val sourceLanguage = _state.value.selectedSubtitle?.lan
            when (val outcome = translationRepository.translate(cues, sourceLanguage, requested)) {
                is TranslationOutcome.Success -> {
                    if (subtitleGeneration != requestGen || activeCid != requestCid) return@launch
                    if (subtitleTrackKey(_state.value.selectedSubtitle) != requestTrackKey) return@launch
                    _state.update {
                        it.copy(
                            translatedCues = outcome.cues,
                            translationStatus = "已翻译为 ${outcome.targetLanguage}",
                            subtitleStyle = it.subtitleStyle.copy(
                                showTranslation = true,
                                translationTargetLanguage = requested,
                            ),
                        )
                    }
                    subtitleSettingsStore.update {
                        it.copy(showTranslation = true, translationTargetLanguage = requested)
                    }
                }
                is TranslationOutcome.Unavailable -> {
                    if (subtitleGeneration != requestGen || activeCid != requestCid) return@launch
                    if (subtitleTrackKey(_state.value.selectedSubtitle) != requestTrackKey) return@launch
                    _state.update {
                        it.copy(
                            translatedCues = null,
                            translationStatus = outcome.reason,
                            subtitleStyle = it.subtitleStyle.copy(showTranslation = false),
                        )
                    }
                    subtitleSettingsStore.update { it.copy(showTranslation = false) }
                }
                is TranslationOutcome.Failure -> {
                    if (subtitleGeneration != requestGen || activeCid != requestCid) return@launch
                    if (subtitleTrackKey(_state.value.selectedSubtitle) != requestTrackKey) return@launch
                    _state.update {
                        it.copy(
                            translatedCues = null,
                            translationStatus = outcome.error.message,
                            subtitleStyle = it.subtitleStyle.copy(showTranslation = false),
                        )
                    }
                    subtitleSettingsStore.update { it.copy(showTranslation = false) }
                }
            }
        }
    }

    private fun loadSkipSegments(playable: Playable, bvid: String = "", fetchSponsor: Boolean = true) {
        skipJob?.cancel()
        skipController.reset()
        reportedSponsorSegments.clear()
        sponsorViewedTracker.reset()
        val preferences = _state.value.playbackPreferences
        // Fetch the full known set once so toggling a category later takes effect without a refetch.
        val categories = (SkipSettings.DEFAULT_CATEGORIES + preferences.skipCategories)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSet()
        skipJob = videoScope.launch {
            val sponsor = if (fetchSponsor && bvid.isNotBlank()) {
                runCatching { skipSegmentRepository.load(bvid, categories) }.getOrNull()
            } else {
                null
            }
            val segments = when (sponsor) {
                is ApiResult.Success -> skipSegmentRepository.mergeWithClips(
                    playable.clipSegments,
                    sponsor.value,
                    playable.timeBase.durationMs,
                )
                else -> skipSegmentRepository.mergeWithClips(playable.clipSegments, emptyList(), playable.timeBase.durationMs)
            }
            if (activeCid == playable.cid) {
                _state.update { it.copy(skipSegments = segments) }
            }
        }
    }

    private fun evaluateSkip(positionMs: Long) {
        val state = _state.value
        if (state.skipSegments.isEmpty()) return
        val settings = SkipSettings(
            autoSkip = state.playbackPreferences.autoSkip,
            notify = state.playbackPreferences.skipNotify,
            categories = state.playbackPreferences.skipCategories.toSet(),
        )
        when (val decision = skipController.evaluate(positionMs, state.skipSegments, settings)) {
            is SkipDecision.SkipTo -> {
                _state.update { it.copy(skipMessage = if (settings.notify) "已跳过${decision.segment.category}片段" else null) }
                videoScope.launch {
                    val seekError = engine.seekTo(decision.positionMs)
                    if (seekError == null) reportSponsorViewed(decision.segment)
                }
                reportSponsorSkip(decision.segment)
            }
            is SkipDecision.Prompt -> _state.update { it.copy(skipPrompt = decision.segment) }
            SkipDecision.None -> Unit
        }
    }

    fun acceptSkipPrompt() {
        val segment = _state.value.skipPrompt ?: return
        skipController.markManualPrompted(segment)
        _state.update { it.copy(skipPrompt = null, skipMessage = "已跳至${segment.category}片尾") }
        videoScope.launch {
            val seekError = engine.seekTo(segment.endMs)
            if (seekError == null) reportSponsorViewed(segment)
        }
        reportSponsorSkip(segment)
    }

    fun dismissSkipPrompt() {
        _state.value.skipPrompt?.let(skipController::markManualPrompted)
        _state.update { it.copy(skipPrompt = null) }
    }

    fun clearSkipMessage() = _state.update { it.copy(skipMessage = null) }

    private fun reportSponsorSkip(segment: SkipSegment) {
        if (segment.uuid.isBlank()) return
        val key = "${activeBvid.orEmpty()}:${activeCid}:${segment.uuid}"
        if (!reportedSponsorSegments.add(key)) return
        val bvid = activeBvid?.takeIf { it.startsWith("BV", ignoreCase = true) } ?: return
        val cid = activeCid.takeIf { it > 0L } ?: return
        val userId = _state.value.playbackPreferences.sponsorBlockUserId.orEmpty()
        if (userId.isBlank()) {
            _state.update { state ->
                state.copy(
                    skipMessage = "已跳过${segment.category}片段；未配置 SponsorBlock 用户 ID，未上报",
                )
            }
            return
        }
        val durationMs = _state.value.playback.durationMs.coerceAtLeast(segment.endMs)
        videoScope.launch {
            val outcome = skipSegmentRepository.report(bvid, cid, durationMs, segment, userId)
            when (outcome) {
                is SkipReportOutcome.Submitted -> _state.update {
                    it.copy(skipMessage = "已跳过${segment.category}片段并上报 SponsorBlock")
                }
                is SkipReportOutcome.Unavailable -> _state.update {
                    it.copy(skipMessage = "已跳过${segment.category}片段；${outcome.reason}")
                }
                is SkipReportOutcome.Failed -> _state.update {
                    it.copy(skipMessage = "已跳过${segment.category}片段；SponsorBlock 上报失败：${outcome.reason}")
                }
            }
        }
    }

    private fun reportSponsorViewed(segment: SkipSegment) {
        if (segment.uuid.isBlank()) return
        val bvid = activeBvid?.takeIf { it.startsWith("BV", ignoreCase = true) } ?: return
        val cid = activeCid.takeIf { it > 0L } ?: return
        if (!sponsorViewedTracker.claim(bvid, cid, segment.uuid)) return
        videoScope.launch {
            runCatching { skipSegmentRepository.markViewed(segment.uuid) }
        }
    }

    fun voteSkipSegment(segment: SkipSegment, upvote: Boolean) {
        if (_state.value.sponsorBusy) return
        if (segment.uuid.isBlank()) {
            _state.update { it.copy(skipMessage = "该片段缺少 UUID，暂不支持投票") }
            return
        }
        videoScope.launch {
            _state.update { it.copy(sponsorBusy = true) }
            val userId = ensureSponsorBlockUserId()
            when (val outcome = skipSegmentRepository.vote(segment.uuid, upvote, userId)) {
                is SkipReportOutcome.Submitted -> {
                    val delta = if (upvote) 1 else -1
                    _state.update { current ->
                        current.copy(
                            sponsorBusy = false,
                            skipSegments = current.skipSegments.map { item ->
                                if (item.uuid == segment.uuid) {
                                    item.copy(votes = (item.votes ?: 0) + delta)
                                } else {
                                    item
                                }
                            },
                            skipMessage = if (upvote) "已赞成该空降片段" else "已反对该空降片段",
                        )
                    }
                }
                is SkipReportOutcome.Unavailable -> _state.update {
                    it.copy(sponsorBusy = false, skipMessage = outcome.reason)
                }
                is SkipReportOutcome.Failed -> _state.update {
                    it.copy(sponsorBusy = false, skipMessage = outcome.reason)
                }
            }
        }
    }

    fun submitSkipSegment(startMs: Long, endMs: Long, category: String) {
        if (_state.value.sponsorBusy) return
        val bvid = activeBvid?.takeIf { it.startsWith("BV", ignoreCase = true) }
        val cid = activeCid.takeIf { it > 0L }
        if (bvid == null || cid == null) {
            _state.update { it.copy(skipMessage = "当前视频暂不支持提交空降片段") }
            return
        }
        if (startMs < 0L || endMs <= startMs) {
            _state.update { it.copy(skipMessage = "请设置有效的开始和结束时间") }
            return
        }
        val durationMs = _state.value.playback.durationMs.coerceAtLeast(endMs)
        val candidate = SkipSegment(
            startMs = startMs,
            endMs = endMs,
            category = category,
            videoDurationMs = durationMs,
        )
        videoScope.launch {
            _state.update { it.copy(sponsorBusy = true) }
            val userId = ensureSponsorBlockUserId()
            when (val outcome = skipSegmentRepository.report(bvid, cid, durationMs, candidate, userId)) {
                is SkipReportOutcome.Submitted -> {
                    _state.update { current ->
                        val added = outcome.segments.ifEmpty { listOf(candidate) }
                        val merged = (current.skipSegments + added)
                            .distinctBy { if (it.uuid.isNotBlank()) it.uuid else "${it.category}:${it.startMs}:${it.endMs}" }
                            .sortedBy { it.startMs }
                        current.copy(
                            sponsorBusy = false,
                            skipSegments = merged,
                            skipMessage = "已提交空降片段",
                        )
                    }
                }
                is SkipReportOutcome.Unavailable -> _state.update {
                    it.copy(sponsorBusy = false, skipMessage = outcome.reason)
                }
                is SkipReportOutcome.Failed -> _state.update {
                    it.copy(sponsorBusy = false, skipMessage = outcome.reason)
                }
            }
        }
    }

    private suspend fun ensureSponsorBlockUserId(): String {
        val existing = _state.value.playbackPreferences.sponsorBlockUserId?.trim().orEmpty()
        if (existing.isNotEmpty()) return existing
        val generated = java.util.UUID.randomUUID().toString().replace("-", "")
        playbackPreferenceStore.update { it.copy(sponsorBlockUserId = generated) }
        return generated
    }

    fun requestSuperResolution(enabled: Boolean) {
        val decision = superResolutionController.request(enabled)
        _state.update { it.copy(superResolution = decision) }
        viewModelScope.launch {
            playbackPreferenceStore.update { it.copy(superResolutionRequested = decision.active) }
        }
    }

    private fun scheduleProgressSave(cid: Long, positionMs: Long, durationMs: Long) {
        if (!playbackProgressEnabled()) return
        if (cid <= 0L || durationMs <= 0L) return
        val contentId = progressContentId() ?: return
        pendingProgressCid = cid
        pendingProgressPosition = positionMs.coerceAtLeast(0L)
        pendingProgressDuration = durationMs.coerceAtLeast(0L)
        pendingProgressOwner = watchProgressOwner()
        pendingProgressContentId = contentId
        val safePosition = positionMs.coerceAtLeast(0L)
        pendingProgressAllowRewind = lastScheduledProgressMs >= 0L && safePosition < lastScheduledProgressMs
        lastScheduledProgressMs = safePosition
        if (progressSaveJob?.isActive == true) return
        progressSaveJob = viewModelScope.launch {
            delay(650L)
            val saveCid = pendingProgressCid
            if (saveCid != activeCid || saveCid <= 0L) return@launch
            progressRepository.save(
                owner = pendingProgressOwner,
                contentId = pendingProgressContentId,
                cid = saveCid,
                positionMs = pendingProgressPosition,
                durationMs = pendingProgressDuration,
                sessionOrder = progressSessionOrder,
                allowRewind = pendingProgressAllowRewind,
            )
            reportHistoryProgress(saveCid, pendingProgressPosition, pendingProgressDuration)
        }
    }

    private fun reportHistoryProgress(
        cid: Long,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean = false,
    ) {
        if (cid <= 0L || historyReportingPaused || !shouldRecordHistory()) return
        val positionSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
        val now = System.currentTimeMillis()
        if (!completed && positionSeconds - lastHeartbeatProgressSeconds < 5L && now - lastHeartbeatAtMs < 5_000L) {
            return
        }
        lastHeartbeatProgressSeconds = positionSeconds
        lastHeartbeatAtMs = now
        val detail = _state.value.detail ?: return
        val videoType = if (activePgcEpId != null || activePgcSeasonId != null) 4 else 3
        val progress = if (completed) -1L else positionSeconds
        viewModelScope.launch {
            if (historyReportingPaused) return@launch
            val prefPaused = runCatching {
                app.preferencesStore.accountSettingsNow(watchProgressOwner()).historyPaused
            }.getOrDefault(false)
            if (prefPaused) {
                preferenceHistoryPaused = true
                return@launch
            }
            runCatching {
                historyRepository.reportHistoryHeartbeat(
                    aid = detail.aid,
                    bvid = activeBvid?.takeIf { it.isNotBlank() } ?: detail.bvid,
                    cid = cid,
                    progressSeconds = progress,
                    epid = activePgcEpId,
                    seasonId = activePgcSeasonId,
                    videoType = videoType,
                    historyPaused = historyReportingPaused,
                )
            }
        }
    }

    override fun onCleared() {
        persistLastPlayPageNow()
        flushPendingProgress()
        detailJob?.cancel()
        extrasJob?.cancel()
        playbackJob?.cancel()
        commentJob?.cancel()
        settingsSyncJob?.cancel()
        commentReplyJobs.values.forEach { it.cancel() }
        commentReplyJobs.clear()
        subtitleTrackJob?.cancel()
        subtitleCueJob?.cancel()
        translationJob?.cancel()
        skipJob?.cancel()
        sleepTimerJob?.cancel()
        progressSaveJob?.cancel()
        cancelDanmakuWork()
        engine.release()
        super.onCleared()
    }
}
