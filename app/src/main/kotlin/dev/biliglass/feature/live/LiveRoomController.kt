package dev.biliglass.feature.live

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import dev.biliglass.playback.PlaybackService
import dev.biliglass.playback.media3.videoMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.playback.PlaybackPreferenceStore
import dev.biliglass.playback.effects.AudioNormalizationAudioProcessor
import dev.biliglass.playback.effects.NormalizationConfig
import dev.biliglass.playback.effects.NormalizationMode
import dev.biliglass.playback.media3.EffectsRenderersFactory
import dev.biliglass.data.live.LiveConnectionPhase
import dev.biliglass.data.live.LiveConnectionStatus
import dev.biliglass.data.live.LiveContributionRankItem
import dev.biliglass.data.live.LiveContributionRankType
import dev.biliglass.data.live.LiveBlockRules
import dev.biliglass.data.live.LiveEvent
import dev.biliglass.data.live.LiveMedal
import dev.biliglass.data.live.LiveMessageClient
import dev.biliglass.data.live.LiveMessageType
import dev.biliglass.data.live.LivePlayInfo
import dev.biliglass.data.live.LiveRepository
import dev.biliglass.data.live.LiveRoomActionRepository
import dev.biliglass.data.live.LiveRoomInfo
import dev.biliglass.data.live.LiveSendOutcome
import dev.biliglass.data.live.LiveStreamVariant
import dev.biliglass.data.live.LiveUserMedalInfo
import dev.biliglass.data.live.LiveChatStore
import dev.biliglass.data.live.SuperChatMessage
import dev.biliglass.data.live.SuperChatSource
import dev.biliglass.data.live.SuperChatStore
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.NetworkHeaders
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

internal class LivePlaybackGate(initiallyActive: Boolean = true) {
    private var pageActive = initiallyActive
    private var sourceReady = false
    private var userPaused = false

    val shouldPlay: Boolean
        get() = pageActive && sourceReady && !userPaused

    val canControl: Boolean get() = pageActive && sourceReady

    val isUserPaused: Boolean
        get() = userPaused

    fun setUserPaused(paused: Boolean) {
        userPaused = paused
    }

    fun setPageActive(active: Boolean) {
        pageActive = active
    }

    fun setSourceReady(ready: Boolean) {
        sourceReady = ready
    }
}

data class LiveRoomUiState(
    val room: LiveRoomInfo? = null,
    val title: String = "",
    val onlineCount: Long? = null,
    val watchedText: String? = null,
    val followed: Boolean? = null,
    val playInfo: LivePlayInfo? = null,
    val variants: List<LiveStreamVariant> = emptyList(),
    val selectedVariantIndex: Int = 0,
    val selectedUrlIndex: Int = 0,
    val selectedQuality: Int? = null,
    val loadingRoom: Boolean = true,
    val loadingStream: Boolean = true,
    val roomError: String? = null,
    val streamError: String? = null,
    val streamNotice: String? = null,
    val playbackError: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val videoAspect: Float = 16f / 9f,
    val pausedByUser: Boolean = false,
    val audioOnly: Boolean = false,
    val preparing: Boolean = false,
    val loggedIn: Boolean = false,
    val ownUid: Long = 0L,
    val sending: Boolean = false,
    val sendMessage: String? = null,
    val shieldMessage: String? = null,
    val sentCount: Int = 0,
    val emotes: List<dev.biliglass.data.live.LiveEmote> = emptyList(),
    val userMedal: LiveUserMedalInfo? = null,
    val medalBusy: Boolean = false,
    val followBusy: Boolean = false,
    val cloudBlockedKeywords: List<String> = emptyList(),
    val cloudBlockedUids: List<Long> = emptyList(),
    val contributionRankType: LiveContributionRankType = LiveContributionRankType.Online,
    val contributionRank: List<LiveContributionRankItem> = emptyList(),
    val contributionRankLoading: Boolean = false,
    val contributionRankError: String? = null,
)

@OptIn(markerClass = [UnstableApi::class])
class LiveRoomController(
    private val app: BiliGlassApp,
    val roomId: Long,
    private val playbackPreferences: PlaybackPreferenceStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository = LiveRepository(app.apiClient)
    private val actions = LiveRoomActionRepository(app.apiClient, app.sessionRouter)
    private val client = LiveMessageClient(
        okHttpClient = app.httpClients.api.newBuilder()
            .readTimeout(0L, TimeUnit.MILLISECONDS)
            .build(),
        scope = clientScope,
        heartbeatIntervalMillis = 30_000L,
    )
    val chatStore = LiveChatStore()
    val superChatStore = SuperChatStore()
    val settingsStore = LiveSettingsStore(File(app.filesDir, "live/live_settings.json"))
    val settings: StateFlow<LiveSettingsData> = settingsStore.state
    val chatMessages: StateFlow<List<dev.biliglass.data.live.LiveChatMessage>> = chatStore.visibleMessages
    val superChatActive: StateFlow<List<SuperChatMessage>> = superChatStore.active
    val superChatPinned: StateFlow<SuperChatMessage?> = superChatStore.pinned
    private val _fullscreenSuperChat = MutableStateFlow<SuperChatMessage?>(null)
    val fullscreenSuperChat: StateFlow<SuperChatMessage?> = _fullscreenSuperChat.asStateFlow()

    private val _state = MutableStateFlow(
        LiveRoomUiState(title = "直播间 $roomId"),
    )
    val state: StateFlow<LiveRoomUiState> = _state.asStateFlow()
    private val _connection = MutableStateFlow(LiveConnectionStatus(roomId = roomId))
    val connection: StateFlow<LiveConnectionStatus> = _connection.asStateFlow()

    private var started = false
    private var streamGeneration = 0
    private var danmuGeneration = 0
    private var currentVariant: LiveStreamVariant? = null
    private var currentUrlAttempt = 0
    private var currentMediaId: String? = null
    @Volatile private var isFullscreenActive = false
    @Volatile private var audioNormalizationConfig = NormalizationConfig(
        mode = NormalizationMode.Off,
        volumeBoost = quantizeLivePlayerVolumeBoost(playbackPreferences.settings.value.volumeBoost),
    )
    private val audioNormalizationProcessor = AudioNormalizationAudioProcessor { audioNormalizationConfig }
    private var player: ExoPlayer? = null
    private val playbackGate = LivePlaybackGate()
    private var lastAccountUid: Long? = null
    private var cloudBlockRules: LiveBlockRules = LiveBlockRules()
    private var currentRoomId: Long = roomId

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playbackGate.canControl) return
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                playbackGate.setUserPaused(!playWhenReady)
                _state.update { it.copy(pausedByUser = !playWhenReady) }
            }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _state.update { it.copy(videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    pausedByUser = if (isPlaying) false else it.pausedByUser,
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { current ->
                current.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    streamNotice = if (playbackState == Player.STATE_READY) null else current.streamNotice,
                )
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlaybackError()
        }
    }

    fun start() {
        if (started) return
        started = true
        applyLocalFilters()
        val snapshot = app.sessionRouter.snapshot(AccountRole.Main)
        lastAccountUid = snapshot.accountId ?: 0L
        _state.update {
            it.copy(
                loggedIn = snapshot.isAuthenticated,
                ownUid = lastAccountUid ?: 0L,
                audioOnly = settingsStore.state.value.audioOnly,
            )
        }
        scope.launch {
            var stalledSince = 0L
            var lastPosition = -1L
            var previousSource: String? = null
            while (isActive) {
                delay(2500)
                val active = player
                val position = active?.currentPosition ?: -1L
                val now = android.os.SystemClock.elapsedRealtime()
                val observing = active != null && playbackGate.shouldPlay && active.playWhenReady &&
                    active.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    !state.value.loadingStream && (active.playbackState == Player.STATE_BUFFERING || active.isPlaying)
                if (!observing || previousSource != currentMediaId || position != lastPosition) {
                    stalledSince = now
                } else if (now - stalledSince >= 20_000L) {
                    stalledSince = now
                    handlePlaybackError()
                }
                previousSource = currentMediaId
                lastPosition = position
            }
        }
        scope.launch { client.status.collect { _connection.value = it } }
        scope.launch { client.events.collect { onEvent(it) } }
        scope.launch {
            settingsStore.state.collect {
                applyLocalFilters()
                if (!it.fullScreenSuperChatEnabled) _fullscreenSuperChat.value = null
            }
        }
        scope.launch {
            playbackPreferences.settings.collect { preferences ->
                applyVolumeBoost(preferences.volumeBoost)
            }
        }
        scope.launch {
            app.accountStore.sessions.collect { sessions ->
                val current = sessions[AccountRole.Main]
                val uid = current?.accountId ?: 0L
                _state.update {
                    it.copy(loggedIn = current?.isAuthenticated == true, ownUid = uid)
                }
                if (lastAccountUid != null && lastAccountUid != uid) {
                    lastAccountUid = uid
                    updateCloudRules(LiveBlockRules())
                    _fullscreenSuperChat.value = null
                    connectDanmu()
                    scope.launch { loadResources() }
                    scope.launch { loadUserMedalInfo() }
                } else {
                    lastAccountUid = uid
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_000L)
                val now = System.currentTimeMillis() / 1000L
                superChatStore.expire(now)
                val active = _fullscreenSuperChat.value
                if (active != null && !active.isActiveAt(now)) {
                    _fullscreenSuperChat.value = null
                }
            }
        }
        scope.launch { loadRoomInfo() }
        scope.launch { loadResources() }
        scope.launch { connectDanmu() }
        loadStream(
            qn = settingsStore.state.value.preferredQn,
            initial = true,
            onlyAudio = settingsStore.state.value.audioOnly,
        )
    }

    fun release() {
        if (!started && player == null) {
            scope.cancel()
            clientScope.cancel()
            return
        }
        started = false
        streamGeneration++
        danmuGeneration++
        rankGeneration++
        rankJob?.cancel()
        rankJob = null
        runCatching { client.close() }
        clientScope.cancel()
        releasePlayer()
        chatStore.clear()
        superChatStore.clear()
        _fullscreenSuperChat.value = null
        scope.cancel()
    }

    fun setPageActive(active: Boolean) {
        playbackGate.setPageActive(active)
        val activePlayer = player ?: return
        syncMediaControls(activePlayer)
    }

    private fun syncMediaControls(activePlayer: ExoPlayer) {
        if (playbackGate.canControl) {
            if (playbackGate.shouldPlay && PlaybackService.isRunning()) PlaybackService.stop(app)
            app.videoMediaControls.attach(activePlayer)
        } else {
            app.videoMediaControls.detach(activePlayer)
        }
        activePlayer.playWhenReady = playbackGate.shouldPlay
    }

    fun setFullscreenActive(active: Boolean) {
        isFullscreenActive = active
        if (!active) _fullscreenSuperChat.value = null
    }

    fun dismissFullscreenSuperChat() {
        _fullscreenSuperChat.value = null
    }

    fun exoPlayer(): ExoPlayer = ensurePlayer()

    fun selectVariant(index: Int, urlIndex: Int = 0) {
        val variant = _state.value.variants.getOrNull(index) ?: return
        val safeUrlIndex = urlIndex.takeIf { variant.urls.getOrNull(it) != null } ?: 0
        val url = variant.urls.getOrNull(safeUrlIndex) ?: return
        streamGeneration++
        playbackGate.setUserPaused(false)
        _state.update {
            it.copy(
                selectedVariantIndex = index,
                selectedUrlIndex = safeUrlIndex,
                selectedQuality = variant.currentQn.takeIf { qn -> qn > 0 } ?: it.selectedQuality,
                streamError = null,
                streamNotice = null,
                playbackError = null,
                pausedByUser = false,
            )
        }
        scope.launch {
            settingsStore.update {
                it.copy(
                    preferredProtocol = variant.protocolName.takeIf(String::isNotBlank),
                    preferredFormat = variant.formatName.takeIf(String::isNotBlank),
                    preferredCodec = variant.codecName.takeIf(String::isNotBlank),
                )
            }
        }
        playVariant(variant, url, safeUrlIndex)
    }

    fun togglePlayPause() {
        val active = ensurePlayer()
        val pause = !_state.value.pausedByUser
        playbackGate.setUserPaused(pause)
        if (pause) {
            runCatching { active.pause() }
            _state.update { it.copy(pausedByUser = true, streamNotice = "已暂停直播") }
        } else {
            playbackGate.setSourceReady(true)
            runCatching { active.playWhenReady = playbackGate.shouldPlay }
            _state.update { it.copy(pausedByUser = false, streamNotice = null) }
        }
    }

    fun returnToLive() {
        val active = ensurePlayer()
        playbackGate.setUserPaused(false)
        playbackGate.setSourceReady(true)
        runCatching {
            active.seekToDefaultPosition()
            active.playWhenReady = playbackGate.shouldPlay
        }
        _state.update { it.copy(pausedByUser = false, playbackError = null, streamNotice = null) }
    }

    fun toggleAudioOnly() {
        val next = !_state.value.audioOnly
        _state.update {
            it.copy(
                audioOnly = next,
                pausedByUser = false,
                playbackError = null,
                streamNotice = if (next) "已切换为仅播放音频" else "已恢复直播画面",
            )
        }
        playbackGate.setUserPaused(false)
        scope.launch { settingsStore.update { it.copy(audioOnly = next) } }
        loadStream(qn = _state.value.selectedQuality, initial = true, onlyAudio = next)
    }

    fun updatePlayerVolumeBoost(volumeBoost: Float) {
        val sanitized = quantizeLivePlayerVolumeBoost(volumeBoost)
        applyVolumeBoost(sanitized)
        scope.launch(Dispatchers.IO) {
            playbackPreferences.update { it.copy(volumeBoost = sanitized) }
        }
    }

    fun updateSettings(transform: (LiveSettingsData) -> LiveSettingsData) {
        scope.launch { settingsStore.update(transform) }
    }

    fun selectQuality(qn: Int) {
        val previous = _state.value.selectedQuality
        val previousIndex = _state.value.selectedVariantIndex
        playbackGate.setUserPaused(false)
        _state.update { it.copy(selectedQuality = qn, pausedByUser = false, streamNotice = null) }
        val activeGeneration = ++streamGeneration
        val activeRoomId = currentRoomId
        val onlyAudio = _state.value.audioOnly
        scope.launch {
            when (val result = repository.loadPlayInfo(activeRoomId, qn = qn, onlyAudio = onlyAudio)) {
                is ApiResult.Failure -> {
                    if (!started || activeGeneration != streamGeneration || activeRoomId != currentRoomId) return@launch
                    _state.update {
                        it.copy(
                            selectedQuality = previous,
                            selectedVariantIndex = previousIndex,
                            streamNotice = "切换清晰度失败：${result.error.message}",
                        )
                    }
                }
                is ApiResult.Success -> {
                    if (!started || activeGeneration != streamGeneration || activeRoomId != currentRoomId) return@launch
                    applyPlayInfo(result.value, preferredQn = qn)
                    scope.launch {
                        settingsStore.update { it.copy(preferredQn = qn) }
                    }
                }
            }
        }
    }

    fun retryPlayback() {
        val qn = _state.value.selectedQuality
        playbackGate.setUserPaused(false)
        _state.update {
            it.copy(
                playbackError = null,
                streamError = null,
                streamNotice = null,
                pausedByUser = false,
            )
        }
        loadStream(qn = qn, initial = true, onlyAudio = _state.value.audioOnly)
    }

    fun retryRoomInfo() {
        _state.update { it.copy(loadingRoom = true, roomError = null) }
        scope.launch { loadRoomInfo() }
    }

    fun sendDanmaku(
        text: String,
        replyMid: Long = 0L,
        replyDmid: String = "",
        replyUname: String = "",
    ) {
        val activeRoomId = currentRoomId
        sendDanmakuInternal {
            actions.sendDanmaku(
                roomId = activeRoomId,
                message = text,
                replyMid = replyMid,
                replyDmid = replyDmid,
                replyUname = replyUname,
            )
        }
    }

    fun sendEmote(emote: dev.biliglass.data.live.LiveEmote) {
        if (emote.pkgType == 3) {
            _state.update { it.copy(sendMessage = "该表情需要插入文本后作为弹幕发送") }
            return
        }
        val unique = emote.unique.trim()
        if (unique.isEmpty()) {
            _state.update { it.copy(sendMessage = "该表情缺少唯一标识，暂不支持发送") }
            return
        }
        val activeRoomId = currentRoomId
        sendDanmakuInternal {
            actions.sendDanmaku(
                roomId = activeRoomId,
                message = unique,
                dmType = 1,
                emoticonOptions = "[object Object]",
            )
        }
    }

    fun toggleFollow() {
        if (_state.value.followBusy) return
        val uid = _state.value.room?.uid?.takeIf { it > 0L } ?: return
        if (!isAuthenticated()) {
            _state.update { it.copy(shieldMessage = "请先登录后关注主播") }
            return
        }
        val target = !(_state.value.followed ?: false)
        _state.update { it.copy(followBusy = true, followed = target) }
        scope.launch {
            when (val result = actions.modifyFollow(uid, target)) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        followBusy = false,
                        followed = target,
                        shieldMessage = if (target) "已关注主播" else "已取消关注",
                    )
                }
                is ApiResult.Failure -> _state.update {
                    it.copy(
                        followBusy = false,
                        followed = !target,
                        shieldMessage = "关注操作失败：${result.error.message}",
                    )
                }
            }
        }
    }

    fun toggleMedal() {
        if (_state.value.medalBusy) return
        if (!isAuthenticated()) {
            _state.update { it.copy(shieldMessage = "请先登录后佩戴粉丝勋章") }
            return
        }
        val info = _state.value.userMedal
        val anchorMedal = info?.anchorMedal
        val medalId = anchorMedal?.medalId
        if (anchorMedal == null || medalId == null || medalId <= 0L) {
            _state.update { it.copy(shieldMessage = "当前账号在本房间没有可佩戴的粉丝勋章") }
            return
        }
        val wearing = info.wearingAnchor
        _state.update { it.copy(medalBusy = true) }
        scope.launch {
            val result = if (wearing) actions.takeOffFansMedal() else actions.wearFansMedal(medalId)
            when (result) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            medalBusy = false,
                            userMedal = info.copy(currentWorn = if (wearing) null else anchorMedal),
                            shieldMessage = if (wearing) "已取下粉丝勋章" else "已佩戴粉丝勋章",
                        )
                    }
                    loadUserMedalInfo()
                }
                is ApiResult.Failure -> _state.update {
                    it.copy(medalBusy = false, shieldMessage = "勋章操作失败：${result.error.message}")
                }
            }
        }
    }

    fun addBlockedKeyword(keyword: String) {
        val value = keyword.trim()
        if (value.isEmpty()) return
        if (isAuthenticated()) {
            cloudBlockRules = cloudBlockRules.copy(
                keywords = (cloudBlockRules.keywords + value).distinct(),
            )
            publishCloudRules()
        }
        scope.launch {
            settingsStore.addBlockedKeyword(value)
            applyLocalFilters()
            if (isAuthenticated()) {
                when (val result = actions.addShieldKeyword(value)) {
                    is ApiResult.Success -> _state.update { it.copy(shieldMessage = "已同步到账号云端屏蔽词") }
                    is ApiResult.Failure -> _state.update {
                        it.copy(shieldMessage = "已在本地生效，云端同步失败：${result.error.message}")
                    }
                }
            } else {
                _state.update { it.copy(shieldMessage = "未登录，屏蔽词仅在本地生效") }
            }
        }
    }

    fun removeBlockedKeyword(keyword: String) {
        val value = keyword.trim()
        cloudBlockRules = cloudBlockRules.copy(
            keywords = cloudBlockRules.keywords.filterNot { it.equals(value, ignoreCase = true) },
        )
        publishCloudRules()
        scope.launch {
            settingsStore.removeBlockedKeyword(value)
            applyLocalFilters()
            if (isAuthenticated()) {
                when (val result = actions.removeShieldKeyword(value)) {
                    is ApiResult.Success -> _state.update { it.copy(shieldMessage = "已从账号云端移除屏蔽词") }
                    is ApiResult.Failure -> _state.update {
                        it.copy(shieldMessage = "已在本地移除，云端同步失败：${result.error.message}")
                    }
                }
            }
        }
    }

    fun blockUser(uid: Long) {
        if (uid <= 0L) return
        if (isAuthenticated()) {
            cloudBlockRules = cloudBlockRules.copy(blockedUids = cloudBlockRules.blockedUids + uid)
            publishCloudRules()
        }
        scope.launch {
            settingsStore.blockUser(uid)
            applyLocalFilters()
            if (isAuthenticated()) {
                when (val result = actions.shieldUser(currentRoomId, uid)) {
                    is ApiResult.Success -> _state.update { it.copy(shieldMessage = "已屏蔽用户并同步到云端") }
                    is ApiResult.Failure -> _state.update {
                        it.copy(shieldMessage = "已在本地屏蔽用户，云端同步失败：${result.error.message}")
                    }
                }
            } else {
                _state.update { it.copy(shieldMessage = "未登录，仅在本房间本地屏蔽该用户") }
            }
        }
    }

    fun unblockUser(uid: Long) {
        if (uid <= 0L) return
        cloudBlockRules = cloudBlockRules.copy(blockedUids = cloudBlockRules.blockedUids - uid)
        publishCloudRules()
        scope.launch {
            settingsStore.unblockUser(uid)
            applyLocalFilters()
            if (isAuthenticated()) {
                when (val result = actions.shieldUser(currentRoomId, uid, type = 0)) {
                    is ApiResult.Success -> _state.update { it.copy(shieldMessage = "已解除屏蔽并同步到云端") }
                    is ApiResult.Failure -> _state.update {
                        it.copy(shieldMessage = "已在本地解除屏蔽，云端同步失败：${result.error.message}")
                    }
                }
            }
        }
    }

    fun clearShieldMessage() {
        _state.update { it.copy(shieldMessage = null) }
    }

    fun toggleBlockedType(type: LiveMessageType) {
        scope.launch {
            settingsStore.toggleBlockedType(type)
            applyLocalFilters()
        }
    }

    fun updateSuperChat(
        opacity: Float,
        scale: Float,
        widthFraction: Float,
        fullScreenEnabled: Boolean,
    ) {
        scope.launch {
            settingsStore.updateSuperChat(opacity, scale, widthFraction, fullScreenEnabled)
        }
    }

    private var rankJob: Job? = null
    private var rankGeneration = 0L

    fun selectContributionRank(type: LiveContributionRankType) {
        _state.update { it.copy(contributionRankType = type) }
        loadContributionRank(type)
    }

    fun refreshContributionRank() {
        loadContributionRank(_state.value.contributionRankType)
    }

    private fun loadContributionRank(type: LiveContributionRankType) {
        val ruid = _state.value.room?.uid?.takeIf { it > 0L } ?: return
        val targetRoomId = currentRoomId.takeIf { it > 0L } ?: return
        val generation = ++rankGeneration
        rankJob?.cancel()
        _state.update { current ->
            val rankChanged = current.contributionRankType != type
            current.copy(
                contributionRankType = type,
                contributionRank = if (rankChanged) emptyList() else current.contributionRank,
                contributionRankLoading = true,
                contributionRankError = null,
            )
        }
        rankJob = scope.launch {
            when (val result = repository.loadContributionRank(ruid = ruid, roomId = targetRoomId, type = type)) {
                is ApiResult.Success -> {
                    if (!started || rankGeneration != generation || currentRoomId != targetRoomId) return@launch
                    _state.update {
                        it.copy(
                            contributionRank = result.value,
                            contributionRankLoading = false,
                            contributionRankError = null,
                        )
                    }
                }
                is ApiResult.Failure -> {
                    if (!started || rankGeneration != generation || currentRoomId != targetRoomId) return@launch
                    _state.update {
                        it.copy(
                            contributionRankLoading = false,
                            contributionRankError = result.error.message,
                        )
                    }
                }
            }
        }
    }

    private suspend fun loadRoomInfo() {
        val requestedRoomId = currentRoomId
        when (val result = repository.loadRoomInfo(requestedRoomId)) {
            is ApiResult.Failure -> if (started) _state.update {
                it.copy(loadingRoom = false, roomError = result.error.message)
            }
            is ApiResult.Success -> {
                if (!started) return
                val room = result.value
                val canonicalRoomId = room.roomId.takeIf { it > 0L } ?: requestedRoomId
                val roomIdChanged = canonicalRoomId != currentRoomId
                if (roomIdChanged) currentRoomId = canonicalRoomId
                _state.update {
                    it.copy(
                        room = room,
                        title = room.title,
                        onlineCount = room.online,
                        watchedText = room.watchedText,
                        loadingRoom = false,
                        roomError = null,
                    )
                }
                if (roomIdChanged) {
                    connectDanmu()
                    scope.launch { loadResources() }
                    loadStream(
                        qn = _state.value.selectedQuality ?: settingsStore.state.value.preferredQn,
                        initial = true,
                        onlyAudio = _state.value.audioOnly,
                    )
                }
                if (room.uid > 0L) {
                    scope.launch { loadFollowStatus(room.uid) }
                    scope.launch { loadUserMedalInfo() }
                }
            }
        }
    }

    private suspend fun loadUserMedalInfo() {
        if (!started) return
        val room = _state.value.room ?: return
        if (room.uid <= 0L || !isAuthenticated()) {
            _state.update { it.copy(userMedal = null) }
            return
        }
        val ownUid = app.sessionRouter.snapshot(AccountRole.Main).accountId ?: _state.value.ownUid
        if (ownUid <= 0L) return
        when (val result = actions.loadUserMedal(uid = ownUid, upUid = room.uid)) {
            is ApiResult.Success -> {
                val latestRoom = _state.value.room
                val latestUid = app.sessionRouter.snapshot(AccountRole.Main).accountId ?: 0L
                if (started && isAuthenticated() && latestRoom?.uid == room.uid && latestUid == ownUid) {
                    _state.update { it.copy(userMedal = result.value) }
                }
            }
            is ApiResult.Failure -> Unit
        }
    }

    private suspend fun loadFollowStatus(uid: Long) {
        when (val result = repository.loadFollowStatus(uid)) {
            is ApiResult.Success -> if (started && _state.value.room?.uid == uid) {
                _state.update { it.copy(followed = result.value) }
            }
            is ApiResult.Failure -> Unit
        }
    }

    private suspend fun loadResources() {
        if (!started) return
        val snapshot = app.sessionRouter.snapshot(AccountRole.Main)
        val expectedUid = snapshot.accountId ?: 0L
        val expectedRoomId = currentRoomId
        if (snapshot.isAuthenticated) {
            when (val rules = actions.loadBlockRules(expectedRoomId)) {
                is ApiResult.Success -> {
                    if (started && currentRoomId == expectedRoomId &&
                        (app.sessionRouter.snapshot(AccountRole.Main).accountId ?: 0L) == expectedUid
                    ) {
                        updateCloudRules(rules.value)
                    }
                }
                is ApiResult.Failure -> Unit
            }
        }
        when (val history = actions.loadSuperChatHistory(expectedRoomId)) {
            is ApiResult.Success -> if (started && currentRoomId == expectedRoomId) {
                superChatStore.addAll(history.value, SuperChatSource.History)
            }
            is ApiResult.Failure -> Unit
        }
        when (val emotes = actions.loadEmotes(expectedRoomId)) {
            is ApiResult.Success -> {
                if (started && currentRoomId == expectedRoomId &&
                    (app.sessionRouter.snapshot(AccountRole.Main).accountId ?: 0L) == expectedUid
                ) {
                    _state.update { current ->
                        current.copy(
                            emotes = emotes.value
                                .flatMap { pkg ->
                                    pkg.emotes.map { emote ->
                                        if (emote.pkgType == null) emote.copy(pkgType = pkg.pkgType) else emote
                                    }
                                }
                                .distinctBy { it.unique.ifBlank { it.url } },
                        )
                    }
                }
            }
            is ApiResult.Failure -> Unit
        }
    }

    private suspend fun connectDanmu() {
        val activeGeneration = ++danmuGeneration
        val activeRoomId = currentRoomId
        when (val info = repository.loadDanmuInfo(activeRoomId)) {
            is ApiResult.Success -> {
                if (!started || activeGeneration != danmuGeneration || activeRoomId != currentRoomId) return
                val uid = app.sessionRouter.snapshot(AccountRole.Main).accountId ?: 0L
                client.connect(
                    roomId = activeRoomId,
                    uid = uid,
                    info = info.value,
                    tokenRefresher = { id ->
                        (repository.loadDanmuInfo(id, AccountRole.Main) as? ApiResult.Success)?.value
                    },
                )
            }
            is ApiResult.Failure -> if (started && activeGeneration == danmuGeneration) {
                _connection.value = LiveConnectionStatus(
                    phase = LiveConnectionPhase.Failed,
                    roomId = activeRoomId,
                    lastError = "弹幕连接失败：${info.error.message}",
                )
            }
        }
    }

    private fun onEvent(event: LiveEvent) {
        chatStore.add(event, currentRoomId, _state.value.ownUid.takeIf { it > 0L })
        superChatStore.ingest(event, currentRoomId)
        when (event) {
            is LiveEvent.RoomStats -> _state.update { current ->
                val nextTitle = event.title?.takeIf { it.isNotBlank() } ?: current.title
                current.copy(
                    title = nextTitle,
                    onlineCount = event.online ?: current.onlineCount,
                    watchedText = event.watchedText?.takeIf { it.isNotBlank() } ?: current.watchedText,
                )
            }
            is LiveEvent.SuperChat -> {
                val item = event.item
                val roomMatches = currentRoomId <= 0L || item.roomId == 0L || item.roomId == currentRoomId
                if (roomMatches && isFullscreenActive &&
                    settingsStore.state.value.fullScreenSuperChatEnabled
                ) {
                    val nowSec = System.currentTimeMillis() / 1000L
                    val endSec = minOf(item.endTimeSec, nowSec + FULLSCREEN_SC_MAX_SECONDS)
                    if (endSec > nowSec) {
                        _fullscreenSuperChat.value = item.copy(endTimeSec = endSec)
                    }
                }
            }
            is LiveEvent.LiveStarted -> {
                _state.update { it.copy(preparing = false, streamError = null) }
                if (_state.value.playInfo?.liveStatus != 1) {
                    loadStream(
                        qn = _state.value.selectedQuality,
                        initial = true,
                        onlyAudio = _state.value.audioOnly,
                    )
                }
            }
            LiveEvent.Preparing -> {
                streamGeneration++
                releasePlayer()
                _state.update {
                    it.copy(
                        preparing = true,
                        loadingStream = false,
                        isBuffering = false,
                        playInfo = null,
                        variants = emptyList(),
                        selectedVariantIndex = 0,
                        selectedUrlIndex = 0,
                        pausedByUser = false,
                        streamError = null,
                        playbackError = null,
                    )
                }
            }
            is LiveEvent.MedalChanged -> handleOwnMedalChanged(event.medal)
            else -> Unit
        }
    }

    private fun handleOwnMedalChanged(medal: LiveMedal?) {
        if (medal == null || !isAuthenticated()) return
        val updateRuid = medal.anchorUid ?: return
        val roomAnchorUid = _state.value.room?.uid
        val info = _state.value.userMedal
        if (info == null) {
            if (updateRuid == roomAnchorUid) {
                _state.update {
                    it.copy(
                        userMedal = LiveUserMedalInfo(
                            currentShown = medal,
                            currentWorn = medal,
                            anchorMedal = medal,
                        ),
                    )
                }
            }
            return
        }
        val shownRuid = info.currentShown?.anchorUid
        val wornRuid = info.currentWorn?.anchorUid
        val currentRuid = shownRuid ?: wornRuid
        val shouldUpdate = if (currentRuid == null) {
            updateRuid == roomAnchorUid
        } else {
            currentRuid == updateRuid
        }
        if (!shouldUpdate) return
        _state.update { current ->
            val currentInfo = current.userMedal ?: return@update current
            current.copy(
                userMedal = currentInfo.copy(
                    currentShown = medal,
                    currentWorn = if (wornRuid == null || wornRuid == updateRuid) medal else currentInfo.currentWorn,
                ),
            )
        }
    }

    private fun loadStream(qn: Int?, initial: Boolean, onlyAudio: Boolean = _state.value.audioOnly) {
        val activeGeneration = ++streamGeneration
        val activeRoomId = currentRoomId
        if (initial) {
            _state.update { it.copy(loadingStream = true, streamError = null, playbackError = null) }
        }
        scope.launch {
            when (val result = repository.loadPlayInfo(activeRoomId, qn = qn, onlyAudio = onlyAudio)) {
                is ApiResult.Failure -> {
                    if (!started || activeGeneration != streamGeneration || activeRoomId != currentRoomId) return@launch
                    _state.update {
                        it.copy(
                            loadingStream = false,
                            streamError = result.error.message,
                        )
                    }
                }
                is ApiResult.Success -> {
                    if (!started || activeGeneration != streamGeneration || activeRoomId != currentRoomId) return@launch
                    applyPlayInfo(result.value, preferredQn = qn)
                }
            }
        }
    }

    private suspend fun applyPlayInfo(info: LivePlayInfo, preferredQn: Int?) {
        if (info.roomId > 0L && info.roomId != currentRoomId) {
            currentRoomId = info.roomId
            connectDanmu()
            scope.launch { loadResources() }
        }
        if (info.uid > 0L && _state.value.room?.uid != info.uid) {
            _state.update { current ->
                current.copy(room = current.room?.copy(uid = info.uid) ?: current.room)
            }
        }
        val variants = info.variants
        if (variants.isEmpty()) {
            _state.update {
                it.copy(loadingStream = false, streamError = "未获取到可用的直播线路")
            }
            return
        }
        val chosen = chooseVariant(variants, preferredQn, currentVariant)
        val chosenIndex = variants.indexOf(chosen).coerceAtLeast(0)
        playbackGate.setUserPaused(false)
        _state.update {
            it.copy(
                playInfo = info,
                variants = variants,
                selectedVariantIndex = chosenIndex,
                selectedUrlIndex = 0,
                selectedQuality = chosen.currentQn.takeIf { qn -> qn > 0 } ?: preferredQn,
                loadingStream = false,
                streamError = null,
                playbackError = null,
                streamNotice = null,
                pausedByUser = false,
                preparing = info.liveStatus != 1,
            )
        }
        val url = chosen.primaryUrl
        if (url != null) playVariant(chosen, url, 0)
    }

    private fun chooseVariant(
        variants: List<LiveStreamVariant>,
        preferredQn: Int?,
        previous: LiveStreamVariant? = null,
    ): LiveStreamVariant {
        val pool = if (preferredQn != null) {
            variants.filter { it.currentQn == preferredQn || preferredQn in it.acceptQns }
                .ifEmpty { variants }
        } else {
            variants
        }
        if (previous != null) {
            pool.firstOrNull {
                it.protocolName.equals(previous.protocolName, ignoreCase = true) &&
                    it.formatName.equals(previous.formatName, ignoreCase = true) &&
                    it.codecName.equals(previous.codecName, ignoreCase = true)
            }?.let { return it }
            pool.firstOrNull { it.formatName.equals(previous.formatName, ignoreCase = true) }?.let { return it }
        }
        val settings = settingsStore.state.value
        pool.firstOrNull { liveVariantMatchesPreference(it, settings) }?.let { return it }
        return pool.firstOrNull { it.formatName.equals("flv", ignoreCase = true) } ?: pool.first()
    }

    private fun isAuthenticated(): Boolean =
        app.sessionRouter.snapshot(AccountRole.Main).isAuthenticated

    private fun sendDanmakuInternal(send: suspend () -> LiveSendOutcome) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true, sendMessage = null) }
        scope.launch {
            when (val outcome = send()) {
                LiveSendOutcome.Sent -> _state.update {
                    it.copy(sending = false, sendMessage = null, sentCount = it.sentCount + 1)
                }
                is LiveSendOutcome.RateLimited -> _state.update {
                    it.copy(
                        sending = false,
                        sendMessage = "发送过于频繁，请 ${(outcome.retryAfterMillis / 1000L).coerceAtLeast(1L)} 秒后再试",
                    )
                }
                is LiveSendOutcome.Rejected -> _state.update {
                    it.copy(sending = false, sendMessage = outcome.error.message)
                }
                is LiveSendOutcome.Uncertain -> _state.update {
                    it.copy(sending = false, sendMessage = outcome.message)
                }
            }
        }
    }

    private fun applyLocalFilters() {
        val local = settingsStore.state.value.toChatFilter()
        chatStore.setFilters(
            local.copy(
                keywords = local.keywords + cloudBlockRules.keywords,
                blockedUids = local.blockedUids + cloudBlockRules.blockedUids,
            ),
        )
    }

    private fun updateCloudRules(rules: LiveBlockRules) {
        cloudBlockRules = rules
        publishCloudRules()
        applyLocalFilters()
    }

    private fun publishCloudRules() {
        _state.update { current ->
            current.copy(
                cloudBlockedKeywords = cloudBlockRules.keywords,
                cloudBlockedUids = cloudBlockRules.blockedUids.sorted(),
            )
        }
    }

    private fun playVariant(variant: LiveStreamVariant, url: String, attempt: Int) {
        currentVariant = variant
        currentUrlAttempt = attempt
        _state.update {
            it.copy(
                selectedVariantIndex = variant.index.coerceAtLeast(0),
                selectedUrlIndex = attempt.coerceAtLeast(0),
                playbackError = null,
                streamError = null,
            )
        }
        runCatching {
            val context = app.applicationContext
            val headers = mapOf(
                "Referer" to "https://live.bilibili.com/$currentRoomId",
                "User-Agent" to NetworkHeaders.USER_AGENT,
            )
            val httpFactory = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(10_000)
                .setAllowCrossProtocolRedirects(true)
            val dataSource = DefaultDataSource.Factory(context, httpFactory)
            val mime = if (variant.isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_FLV
            val mediaId = "live:$currentRoomId:${variant.index}:$attempt"
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaId(mediaId)
                .setMediaMetadata(videoMetadata(_state.value.title, _state.value.room?.uname))
                .setMimeType(mime)
                .build()
            val source = if (variant.isHls) {
                HlsMediaSource.Factory(dataSource).createMediaSource(item)
            } else {
                ProgressiveMediaSource.Factory(dataSource).createMediaSource(item)
            }
            val activePlayer = ensurePlayer()
            currentMediaId = mediaId
            activePlayer.setMediaSource(source)
            activePlayer.prepare()
            playbackGate.setSourceReady(true)
            syncMediaControls(activePlayer)
        }.onFailure {
            playbackGate.setSourceReady(false)
            _state.update { current ->
                current.copy(playbackError = "直播源初始化失败，请重试或切换线路")
            }
        }
    }

    private fun handlePlaybackError() {
        val variant = currentVariant
        if (variant != null && currentUrlAttempt + 1 < variant.urls.size) {
            val nextAttempt = currentUrlAttempt + 1
            _state.update { it.copy(streamNotice = "当前地址失败，正在尝试备用线路 ${nextAttempt + 1}") }
            playVariant(variant, variant.urls[nextAttempt], nextAttempt)
            return
        }
        playbackGate.setSourceReady(false)
        player?.pause()
        player?.let(app.videoMediaControls::detach)
        _state.update {
            it.copy(
                isBuffering = false,
                playbackError = "直播播放失败，请重试或切换线路",
            )
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val created = ExoPlayer.Builder(app.applicationContext)
            .setRenderersFactory(EffectsRenderersFactory(app.applicationContext, audioNormalizationProcessor))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().also { exoPlayer ->
            exoPlayer.addListener(playerListener)
            exoPlayer.playWhenReady = playbackGate.shouldPlay
        }
        player = created
        return created
    }

    private fun releasePlayer() {
        val active = player
        player = null
        currentVariant = null
        currentMediaId = null
        playbackGate.setSourceReady(false)
        if (active != null) {
            app.videoMediaControls.detach(active)
            runCatching { active.removeListener(playerListener) }
            runCatching { active.stop() }
            runCatching { active.release() }
        }
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
    }

    private fun applyVolumeBoost(volumeBoost: Float) {
        audioNormalizationConfig = NormalizationConfig(
            mode = NormalizationMode.Off,
            volumeBoost = quantizeLivePlayerVolumeBoost(volumeBoost),
        )
    }

    private companion object {
        const val FULLSCREEN_SC_MAX_SECONDS = 10L
    }
}

