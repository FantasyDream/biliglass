package dev.biliglass.playback

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.app.Notification
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.biliglass.BiliGlassApp
import dev.biliglass.playback.media3.playbackActivity
import dev.biliglass.playback.media3.playbackArtworkLoader
import dev.biliglass.playback.media3.videoMetadata
import androidx.media3.session.DefaultMediaNotificationProvider
import dev.biliglass.data.playback.PlaybackRepeatMode
import dev.biliglass.data.playback.PlaybackBufferPolicy
import dev.biliglass.data.playback.PlaybackNetworkQualityPolicy
import dev.biliglass.data.playback.PlaybackPreferenceStore
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.data.playback.PlayUrlCodec
import dev.biliglass.data.playback.PlayUrlQuality
import dev.biliglass.data.playback.PlaybackProgressPolicy
import dev.biliglass.data.playback.PlaybackProgressRepository
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.network.ApiResult
import dev.biliglass.playback.effects.AudioNormalizationAudioProcessor
import dev.biliglass.playback.effects.NormalizationConfig
import dev.biliglass.playback.effects.toNormalizationMode
import dev.biliglass.playback.media3.Media3SourceFactory
import dev.biliglass.playback.media3.Media3ErrorMapper
import dev.biliglass.playback.media3.MediaSourceOutcome
import dev.biliglass.playback.media3.EffectsRenderersFactory
import dev.biliglass.playback.media3.AndroidPlaybackCapabilities
import dev.biliglass.playback.media3.buildDefaultLoadControl
import dev.biliglass.platform.android.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Owns the explicit background queue. The detail page detaches its media controls before handoff.
 */
@OptIn(markerClass = [UnstableApi::class])
class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var queueController: PlaybackQueueController
    private var timerJob: Job? = null
    private var progressTickerJob: Job? = null
    private var startupJob: Job? = null
    private var bridgeJob: Job? = null
    private var stopJob: Job? = null
    private var progressRepository: PlaybackProgressRepository? = null
    private lateinit var playbackPreferenceStore: PlaybackPreferenceStore
    private val deviceCapabilities by lazy { AndroidPlaybackCapabilities.probe() }
    private var progressSessionOrder = 0L
    private var placeholderForeground = false
    @Volatile
    private var activeCid = -1L
    @Volatile
    private var activeContentId: String? = null
    private var networkRetryCid = -1L
    private var networkRetryAttempts = 0
    @Volatile
    private var bridgeLoadRequested = false
    @Volatile
    private var transitionInFlight = false
    @Volatile
    private var normalizationConfig = NormalizationConfig()
    private val audioProcessor = AudioNormalizationAudioProcessor { normalizationConfig }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            val index = player?.currentMediaItemIndex ?: return
            val previousState = queueController.state.value
            val previousItem = previousState.current
            val finishedItem = previousItem != null &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK &&
                (index != previousState.currentIndex || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            if (finishedItem) {
                serviceScope.launch { runCatching { persistItemProgress(previousItem, completed = true) } }
            }
            progressSessionOrder++
            if (index != previousState.currentIndex) transitionInFlight = true
            serviceScope.launch {
                try {
                    queueController.select(index)
                    syncActiveItemFromQueue()
                } finally {
                    transitionInFlight = false
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            publishPlaybackSnapshot()
            if (isPlaying) {
                networkRetryAttempts = 0
                startProgressTicker()
            } else {
                progressTickerJob?.cancel()
                progressTickerJob = null
                serviceScope.launch { if (!transitionInFlight) runCatching { persistProgress() } }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            publishPlaybackSnapshot()
            if (playbackState == Player.STATE_ENDED) {
                serviceScope.launch { runCatching { persistProgress(completed = true) } }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            publishPlaybackSnapshot()
        }

        override fun onPlayerError(error: PlaybackException) {
            publishPlaybackSnapshot()
            retryPlaybackAfterNetworkError(error)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running.value = true
        progressRepository = (application as? BiliGlassApp)?.watchProgressStore?.let {
            PlaybackProgressRepository(it)
        }
        playbackPreferenceStore = PlaybackPreferenceStore.create(this)
        queueController = PlaybackQueueController(File(filesDir, "playback/queue.json"))
        val initialPreferences = playbackPreferenceStore.peek()
        val playerBuilder = ExoPlayer.Builder(this)
            .setRenderersFactory(
                EffectsRenderersFactory(this, audioProcessor, initialPreferences.hardwareDecoding),
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true)
        PlaybackBufferPolicy.vod(initialPreferences.bufferSeconds)?.let { buffer ->
            playerBuilder.setLoadControl(buildDefaultLoadControl(buffer))
        }
        val engine = playerBuilder
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
            }
        player = engine
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).setNotificationId(FOREGROUND_NOTIFICATION_ID).build(),
        )
        mediaSession = MediaSession.Builder(this, engine)
            .setId("background-queue")
            .setBitmapLoader(playbackArtworkLoader(this))
            .setSessionActivity(playbackActivity(this))
            .build().also { addSession(it) }
        serviceScope.launch {
            playbackPreferenceStore.settings.collect { preferences ->
                normalizationConfig = NormalizationConfig(
                    mode = preferences.audioNormalization.toNormalizationMode(),
                    volumeBoost = preferences.volumeBoost,
                )
            }
        }
        startupJob = serviceScope.launch {
            runCatching { queueController.load() }
            runCatching {
                val preferences = refreshPreferencesFromDisk() ?: PlaybackPreferences()
                if (!bridgeLoadRequested && !PlaybackServiceBridge.hasEntries()) {
                    restorePersistedPlayback(engine, preferences)
                }
            }
            val restored = queueController.state.value
            engine.setPlaybackSpeed(restored.speed)
            engine.repeatMode = repeatModeFor(restored.repeatMode)
            if (restored.timerEndAtMillis != null) startSleepTimerTicker()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val activePlayer = player
        when (intent?.action) {
            ACTION_LOAD -> {
                stopJob?.cancel()
                ensureForegroundPlaceholder()
                bridgeLoadRequested = true
                bridgeJob?.cancel()
                val entries = PlaybackServiceBridge.consume()
                if (entries.isNotEmpty()) {
                    bridgeJob = serviceScope.launch {
                        startupJob?.join()
                        runCatching { refreshPreferencesFromDisk() }
                        if (isActive) loadBridgePlaylist(entries)
                    }
                } else {
                    clearPlaceholderForegroundIfIdle()
                }
            }
            ACTION_PLAY -> {
                stopJob?.cancel()
                ensureForegroundPlaceholder()
                activePlayer?.play()
                if (activePlayer == null || activePlayer.mediaItemCount == 0) {
                    clearPlaceholderForegroundIfIdle()
                }
            }
            ACTION_PAUSE -> activePlayer?.pause()
            ACTION_NEXT -> activePlayer?.let(::skipNext)
            ACTION_PREVIOUS -> activePlayer?.let(::skipPrevious)
            ACTION_SEEK -> activePlayer?.let {
                it.seekTo(intent.getLongExtra(EXTRA_POSITION_MS, 0L).coerceAtLeast(0L))
                publishPlaybackSnapshot()
            }
            ACTION_SPEED -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1f).takeIf { it.isFinite() }?.coerceIn(0.25f, 4f) ?: 1f
                activePlayer?.setPlaybackSpeed(speed)
                serviceScope.launch { queueController.setSpeed(speed) }
            }
            ACTION_REPEAT -> activePlayer?.let {
                it.repeatMode = intent.getIntExtra(EXTRA_REPEAT, Player.REPEAT_MODE_OFF)
                val mode = when (it.repeatMode) {
                    Player.REPEAT_MODE_ONE -> PlaybackRepeatMode.One
                    Player.REPEAT_MODE_ALL -> PlaybackRepeatMode.All
                    else -> PlaybackRepeatMode.Off
                }
                serviceScope.launch { queueController.setRepeatMode(mode) }
            }
            ACTION_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_TIMER_MINUTES, 0).takeIf { it > 0 }
                serviceScope.launch {
                    runCatching { refreshPreferencesFromDisk() }
                    queueController.setSleepTimer(minutes)
                    playbackPreferenceStore.update { it.copy(sleepTimerMinutes = minutes) }
                    if (minutes == null) {
                        timerJob?.cancel()
                        timerJob = null
                    } else {
                        startSleepTimerTicker()
                    }
                }
            }
            ACTION_STOP -> {
                bridgeJob?.cancel()
                activePlayer?.pause()
                timerJob?.cancel()
                timerJob = null
                stopJob?.cancel()
                stopJob = serviceScope.launch {
                    runCatching { persistProgress() }
                    if (!isActive) return@launch
                    // Media3 starts the service again for notification updates. Its startId can
                    // supersede ACTION_STOP while progress is being saved.
                    activePlayer?.clearMediaItems()
                    stopForegroundCompat()
                    pauseAllPlayersAndStopSelf()
                }
            }
        }
        return START_STICKY
    }

    private fun ensureForegroundPlaceholder() {
        if (placeholderForeground) return
        val notification = buildPlaceholderNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    FOREGROUND_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification)
            }
            placeholderForeground = true
        }
    }

    private fun clearPlaceholderForegroundIfIdle() {
        if (isPlaybackOngoing()) return
        stopForegroundCompat()
        if (player?.mediaItemCount == 0) stopSelf()
    }

    private fun stopForegroundCompat() {
        if (!placeholderForeground) return
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        placeholderForeground = false
    }

    private fun buildPlaceholderNotification(): Notification {
        return NotificationCompat.Builder(this, NotificationChannels.PLAYBACK_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("正在准备播放")
            .setContentText("BiliGlass 后台播放")
            .setContentIntent(playbackActivity(this))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private suspend fun refreshPreferencesFromDisk(): PlaybackPreferences? {
        val loaded = runCatching { playbackPreferenceStore.load() }.getOrNull() ?: return null
        normalizationConfig = NormalizationConfig(
            mode = loaded.audioNormalization.toNormalizationMode(),
            volumeBoost = loaded.volumeBoost,
        )
        return loaded
    }

    private fun loadBridgePlaylist(entries: List<PlaybackServiceBridge.Entry>) {
        val activePlayer = player ?: return
        if (entries.isEmpty()) return
        val request = selectionRequest(playbackPreferenceStore.settings.value)
        val prepared = entries.mapNotNull { entry ->
            val sourceFactory = Media3SourceFactory(this, videoMetadata(entry.title, entry.author, entry.artworkUri))
            val outcome = PlayableSelector.select(entry.playable, request)
            if (outcome !is SelectionOutcome.Success) return@mapNotNull null
            val (video, audio) = backgroundTracks(outcome.selection)
            when (val created = sourceFactory.create(entry.playable, video, audio)) {
                is MediaSourceOutcome.Success -> entry to created.source
                is MediaSourceOutcome.Failure -> null
            }
        }
        if (prepared.isEmpty()) {
            clearPlaceholderForegroundIfIdle()
            return
        }
        activePlayer.setMediaSources(prepared.map { it.second }, 0, prepared.first().first.startPositionMs.coerceAtLeast(0L))
        activePlayer.prepare()
        activePlayer.play()
        val firstEntry = prepared.first().first
        activeCid = firstEntry.playable.cid
        activeContentId = firstEntry.playable.contentId
        networkRetryCid = activeCid
        networkRetryAttempts = 0
        publishPlaybackSnapshot(prepared.first().first.startPositionMs.coerceAtLeast(0L), false)
        val items = prepared.mapIndexed { index, (entry, _) ->
            val contentId = entry.playable.contentId
            PlaybackQueueRecovery.itemFromPlayable(
                playable = entry.playable,
                title = entry.title,
                author = entry.author,
                artworkUri = entry.artworkUri,
                page = index + 1,
                index = index + 1,
            ).copy(
                epId = entry.epId ?: contentId.removePrefix("ep:").toLongOrNull()
                    .takeIf { contentId.startsWith("ep:") },
                seasonId = entry.seasonId ?: contentId.removePrefix("season:").toLongOrNull()
                    .takeIf { contentId.startsWith("season:") },
                contentId = contentId,
            )
        }
        serviceScope.launch {
            queueController.setItems(items, currentIndex = 0)
            progressSessionOrder++
            val restored = queueController.state.value
            activePlayer.setPlaybackSpeed(restored.speed)
            activePlayer.repeatMode = repeatModeFor(restored.repeatMode)
            if (restored.timerEndAtMillis != null) startSleepTimerTicker()
        }
    }

    private fun skipNext(activePlayer: ExoPlayer) {
        when {
            activePlayer.hasNextMediaItem() -> activePlayer.seekToNextMediaItem()
            activePlayer.repeatMode == Player.REPEAT_MODE_ALL && activePlayer.mediaItemCount > 0 ->
                activePlayer.seekTo(0, 0L)
        }
    }

    /**
     * Rebuilds the last persisted queue item after process recreation. A fresh signed URL is
     * requested when the stored URL is absent or expired; stale metadata never starts playback.
     */
    private fun selectionRequest(preferences: PlaybackPreferences): TrackSelectionRequest {
        val settings = preferences.toPlaybackSettings()
        val metered = PlaybackNetworkQualityPolicy.isMetered(this)
        val audioQualityId = PlaybackNetworkQualityPolicy.audioQualityId(preferences, metered)
        return deviceCapabilities.toSelectionRequest(
            preferredQualityId = PlayUrlQuality.qn(
                PlaybackNetworkQualityPolicy.videoQuality(preferences, metered),
            ),
            preferredCodec = PlayUrlCodec.mediaCodec(settings.codec),
        ).copy(
            preferredAudioQualityId = audioQualityId,
            preferredAudioCodec = PlaybackNetworkQualityPolicy.audioCodec(audioQualityId),
        )
    }

    private suspend fun restorePersistedPlayback(engine: ExoPlayer, preferences: PlaybackPreferences) {
        if (engine.mediaItemCount > 0) return
        val queue = queueController.state.value
        val item = queue.current ?: return
        val now = System.currentTimeMillis()
        val direct = PlaybackQueueRecovery.playableFromItem(item, now)
        val playable = direct ?: fetchPersistedPlayable(item, preferences.toPlaybackSettings()) ?: return
        val selection = PlayableSelector.select(
            playable = playable,
            request = selectionRequest(preferences),
        )
        if (selection !is SelectionOutcome.Success) return
        val (video, audio) = backgroundTracks(selection.selection)
        val source = when (
            val created = Media3SourceFactory(this, videoMetadata(item.title, item.author, item.artworkUri)).create(
                playable,
                video,
                audio,
            )
        ) {
            is MediaSourceOutcome.Success -> created.source
            is MediaSourceOutcome.Failure -> return
        }
        val progressKey = PlaybackQueueProgressKey.contentId(item)
        val saved = runCatching {
            progressRepository?.load(
                owner = progressOwner(),
                contentId = progressKey,
                cid = item.cid,
            )
        }.getOrNull()
        progressSessionOrder = maxOf(progressSessionOrder, saved?.sessionOrder ?: 0L)
        val resumeMs = PlaybackProgressPolicy.resumePosition(
            saved?.positionMs ?: 0L,
            saved?.durationMs ?: 0L,
        )
        engine.setMediaSource(source, resumeMs)
        engine.prepare()
        activeCid = item.cid
        activeContentId = item.contentId ?: item.bvid
        publishPlaybackSnapshot(resumeMs, engine.playWhenReady)
        if (direct == null) {
            val primary = playable.videoTracks.firstOrNull { it.primaryUrl != null }
                ?: playable.audioTracks.firstOrNull { it.primaryUrl != null }
            val refreshedItems = queue.items.toMutableList()
            if (queue.currentIndex in refreshedItems.indices) {
                refreshedItems[queue.currentIndex] = item.copy(
                    mediaUrl = primary?.primaryUrl,
                    mediaMimeType = primary?.mimeType,
                    mediaSourceKind = playable.sourceKind.stableKey,
                    mediaMuxedAudio = primary?.muxedAudio,
                    headers = playable.headers,
                    expiresAtMillis = playable.expiresAtMillis,
                )
            }
            queueController.setItems(refreshedItems, queue.currentIndex)
        }
    }

    private suspend fun fetchPersistedPlayable(
        item: PlaybackQueueItem,
        settings: PlaybackSettings,
    ): Playable? {
        val app = application as? BiliGlassApp ?: return null
        val preferences = playbackPreferenceStore.settings.value
        val metered = PlaybackNetworkQualityPolicy.isMetered(this)
        val effectiveQuality = PlaybackNetworkQualityPolicy.videoQuality(preferences, metered)
        val effectiveSettings = settings.copy(
            quality = effectiveQuality,
        )
        val contentId = item.contentId.orEmpty()
        val isPgc = item.epId != null || item.seasonId != null ||
            contentId.startsWith("ep:") || contentId.startsWith("season:")
        val result = if (isPgc) {
            app.playUrlRepository.loadPgc(
                epId = item.epId ?: contentId.takeIf { it.startsWith("ep:") }?.removePrefix("ep:")?.toLongOrNull(),
                seasonId = item.seasonId ?: contentId.takeIf { it.startsWith("season:") }?.removePrefix("season:")?.toLongOrNull(),
                cid = item.cid.takeIf { it > 0L },
                role = AccountRole.Video,
                preferredQuality = PlayUrlQuality.qn(effectiveQuality),
                settings = effectiveSettings,
            )
        } else {
            val bvid = item.bvid ?: contentId.takeIf { it.startsWith("BV", ignoreCase = true) }
            if (bvid.isNullOrBlank() || item.cid <= 0L) return null
            app.playUrlRepository.load(
                bvid = bvid,
                cid = item.cid,
                settings = effectiveSettings,
                role = AccountRole.Video,
            )
        }
        return (result as? ApiResult.Success)?.value
    }

    private fun skipPrevious(activePlayer: ExoPlayer) {
        when {
            activePlayer.hasPreviousMediaItem() -> activePlayer.seekToPreviousMediaItem()
            activePlayer.repeatMode == Player.REPEAT_MODE_ALL && activePlayer.mediaItemCount > 0 ->
                activePlayer.seekTo(activePlayer.mediaItemCount - 1, 0L)
        }
    }

    private fun startSleepTimerTicker() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive) {
                if (queueController.state.value.timerEndAtMillis == null) break
                if (queueController.timerExpired()) {
                    player?.pause()
                    queueController.setSleepTimer(null)
                    runCatching { refreshPreferencesFromDisk() }
                    playbackPreferenceStore.update { it.copy(sleepTimerMinutes = null) }
                    break
                }
                delay(1_000L)
            }
        }
    }

    private fun startProgressTicker() {
        progressTickerJob?.cancel()
        progressTickerJob = serviceScope.launch {
            while (isActive) {
                delay(1_000L)
                publishPlaybackSnapshot()
                if (!transitionInFlight) runCatching { persistProgress() }
            }
        }
    }

    private suspend fun persistProgress(completed: Boolean = false) {
        val item = queueController.state.value.current ?: return
        persistItemProgress(item, completed)
        publishPlaybackSnapshot()
    }

    private suspend fun persistItemProgress(item: PlaybackQueueItem, completed: Boolean) {
        val activePlayer = player ?: return
        val repository = progressRepository ?: return
        val cid = item.cid.takeIf { it > 0L } ?: return
        val contentId = PlaybackQueueProgressKey.contentId(item)
        val durationMs = if (completed) {
            item.durationMs.takeIf { it > 0L }
                ?: activePlayer.duration.takeIf { it > 0L }
                ?: return
        } else {
            activePlayer.duration.takeIf { it > 0L }
                ?: item.durationMs.takeIf { it > 0L }
                ?: return
        }
        val positionMs = if (completed) {
            durationMs
        } else {
            activePlayer.currentPosition.coerceAtLeast(0L)
        }
        val owner = progressOwner()
        val existing = runCatching { repository.load(owner, contentId, cid) }.getOrNull()
        val order = maxOf(progressSessionOrder, existing?.sessionOrder ?: 0L)
        repository.save(
            owner = owner,
            contentId = contentId,
            cid = cid,
            positionMs = positionMs,
            durationMs = durationMs,
            sessionOrder = order,
            allowRewind = true,
        )
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        serviceScope.launch { runCatching { persistProgress() } }
        val activePlayer = player
        if (activePlayer == null || !activePlayer.playWhenReady || activePlayer.playbackState == Player.STATE_IDLE) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun progressOwner(): String {
        val app = application as? BiliGlassApp ?: return "anon"
        return app.sessionRouter.snapshot(AccountRole.History).accountId
            ?.let { "user:$it" }
            ?: "anon"
    }

    private fun repeatModeFor(mode: PlaybackRepeatMode): Int = when (mode) {
        PlaybackRepeatMode.Off -> Player.REPEAT_MODE_OFF
        PlaybackRepeatMode.One -> Player.REPEAT_MODE_ONE
        PlaybackRepeatMode.All -> Player.REPEAT_MODE_ALL
    }

    /** Background playback only needs the separate audio track when the source provides one. */
    private fun backgroundTracks(selection: SelectedTracks): Pair<MediaTrack?, MediaTrack?> =
        if (selection.audio != null) null to selection.audio else selection.video to selection.audio

    private fun syncActiveItemFromQueue() {
        val item = queueController.state.value.current ?: return
        if (item.cid > 0L) activeCid = item.cid
        activeContentId = item.contentId ?: item.bvid
        publishPlaybackSnapshot()
    }

    private fun publishPlaybackSnapshot(
        positionOverride: Long? = null,
        playingOverride: Boolean? = null,
    ) {
        val activePlayer = player ?: return
        val item = queueController.state.value.current
        val cid = activeCid.takeIf { it > 0L } ?: item?.cid?.takeIf { it > 0L } ?: return
        PlaybackServiceBridge.publishPlayback(
            contentId = activeContentId ?: item?.contentId ?: item?.bvid,
            cid = cid,
            positionMs = positionOverride ?: activePlayer.currentPosition.coerceAtLeast(0L),
            isPlaying = playingOverride ?: activePlayer.isPlaying,
        )
    }

    private fun retryPlaybackAfterNetworkError(error: PlaybackException) {
        val mapped = Media3ErrorMapper.map(error)
        if (mapped !is MediaError.Network && mapped !is MediaError.Expired) return
        val activePlayer = player ?: return
        val cid = activeCid
        if (cid <= 0L) return
        if (networkRetryCid != cid) {
            networkRetryCid = cid
            networkRetryAttempts = 0
        }
        if (networkRetryAttempts >= MAX_NETWORK_RETRIES) return
        networkRetryAttempts++
        val position = activePlayer.currentPosition.coerceAtLeast(0L)
        serviceScope.launch {
            runCatching { refreshPreferencesFromDisk() }
            val item = queueController.state.value.current ?: return@launch
            val settings = playbackPreferenceStore.settings.value.toPlaybackSettings()
            val fresh = runCatching { fetchPersistedPlayable(item, settings) }.getOrNull() ?: return@launch
            val selection = PlayableSelector.select(
                playable = fresh,
                request = selectionRequest(playbackPreferenceStore.settings.value),
            )
            if (selection !is SelectionOutcome.Success) return@launch
            val (video, audio) = backgroundTracks(selection.selection)
            val created = Media3SourceFactory(this@PlaybackService, videoMetadata(item.title, item.author, item.artworkUri))
                .create(fresh, video, audio)
            if (created !is MediaSourceOutcome.Success) return@launch
            val currentPlayer = player ?: return@launch
            if (currentPlayer !== activePlayer || activeCid != cid) return@launch
            activePlayer.setMediaSource(created.source, position)
            activePlayer.prepare()
            activePlayer.play()
            publishPlaybackSnapshot(position, true)
        }
    }



    override fun onDestroy() {
        running.value = false
        PlaybackServiceBridge.clearPlayback()
        stopForegroundCompat()
        timerJob?.cancel()
        timerJob = null
        progressTickerJob?.cancel()
        progressTickerJob = null
        startupJob?.cancel()
        startupJob = null
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private val running = kotlinx.coroutines.flow.MutableStateFlow(false)
        val runningState: kotlinx.coroutines.flow.StateFlow<Boolean> = running

        fun isRunning(): Boolean = running.value

        const val ACTION_LOAD = "dev.biliglass.playback.action.LOAD"
        const val ACTION_PLAY = "dev.biliglass.playback.action.PLAY"
        const val ACTION_PAUSE = "dev.biliglass.playback.action.PAUSE"
        const val ACTION_NEXT = "dev.biliglass.playback.action.NEXT"
        const val ACTION_PREVIOUS = "dev.biliglass.playback.action.PREVIOUS"
        const val ACTION_SEEK = "dev.biliglass.playback.action.SEEK"
        const val ACTION_SPEED = "dev.biliglass.playback.action.SPEED"
        const val ACTION_REPEAT = "dev.biliglass.playback.action.REPEAT"
        const val ACTION_SLEEP_TIMER = "dev.biliglass.playback.action.SLEEP_TIMER"
        const val ACTION_STOP = "dev.biliglass.playback.action.STOP"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_REPEAT = "repeat"
        const val EXTRA_TIMER_MINUTES = "timer_minutes"
        private const val FOREGROUND_NOTIFICATION_ID = 1001
        private const val MAX_NETWORK_RETRIES = 2
        private val FOREGROUND_ACTIONS = setOf(ACTION_LOAD, ACTION_PLAY)

        fun command(context: Context, action: String, configure: Intent.() -> Unit = {}): Boolean {
            if (action !in FOREGROUND_ACTIONS && !isRunning()) return false
            val intent = Intent(context, PlaybackService::class.java).setAction(action).apply(configure)
            return runCatching {
                if (action in FOREGROUND_ACTIONS) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            }.isSuccess
        }

        fun start(context: Context, entries: List<PlaybackServiceBridge.Entry>): Boolean {
            if (entries.isEmpty()) return false
            PlaybackServiceBridge.setEntries(entries)
            val started = command(context, ACTION_LOAD)
            if (!started) PlaybackServiceBridge.consume()
            else running.value = true
            return started
        }

        fun start(
            context: Context,
            playable: Playable,
            title: String = "",
            startPositionMs: Long = 0L,
            epId: Long? = null,
            seasonId: Long? = null,
            author: String? = null,
            artworkUri: String? = null,
        ): Boolean = start(
                context,
                listOf(
                    PlaybackServiceBridge.Entry(
                        playable = playable,
                        title = title,
                        author = author,
                        artworkUri = artworkUri,
                        startPositionMs = startPositionMs.coerceAtLeast(0L),
                        epId = epId,
                        seasonId = seasonId,
                    ),
                ),
            )

        fun play(context: Context) = command(context, ACTION_PLAY)

        fun pause(context: Context) = command(context, ACTION_PAUSE)

        fun next(context: Context) = command(context, ACTION_NEXT)

        fun previous(context: Context) = command(context, ACTION_PREVIOUS)

        fun seek(context: Context, positionMs: Long) = command(context, ACTION_SEEK) {
            putExtra(EXTRA_POSITION_MS, positionMs.coerceAtLeast(0L))
        }

        fun stop(context: Context) {
            PlaybackServiceBridge.consume()
            PlaybackServiceBridge.clearPlayback()
            if (isRunning()) command(context, ACTION_STOP)
        }

        fun setSpeed(context: Context, speed: Float) = command(context, ACTION_SPEED) {
            putExtra(EXTRA_SPEED, speed)
        }

        fun setRepeatMode(context: Context, mode: PlaybackRepeatMode) = command(context, ACTION_REPEAT) {
            putExtra(
                EXTRA_REPEAT,
                when (mode) {
                    PlaybackRepeatMode.Off -> Player.REPEAT_MODE_OFF
                    PlaybackRepeatMode.One -> Player.REPEAT_MODE_ONE
                    PlaybackRepeatMode.All -> Player.REPEAT_MODE_ALL
                },
            )
        }

        fun setSleepTimer(context: Context, minutes: Int?) = command(context, ACTION_SLEEP_TIMER) {
            putExtra(EXTRA_TIMER_MINUTES, minutes ?: 0)
        }
    }
}
