package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlaybackState {
    Idle,
    Opening,
    Ready,
    Playing,
    Paused,
    Ended,
    Error,
    Released,
}

data class PlaybackSnapshot(
    val state: PlaybackState = PlaybackState.Idle,
    val contentId: String? = null,
    val cid: Long? = null,
    val accountRole: AccountRole? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val speed: Float = 1f,
    val videoTrackId: String? = null,
    val audioTrackId: String? = null,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val error: MediaError? = null,
    val sessionGeneration: Long = 0L,
    val mediaGeneration: Long = 0L,
    /** Aspect ratio reported by the active renderer; null until the first video frame size arrives. */
    val videoAspect: Float? = null,
) {
    val isReleased: Boolean get() = state == PlaybackState.Released
}

sealed interface BackendEvent {
    data class Ready(val durationMs: Long) : BackendEvent
    data class PlayingChanged(val isPlaying: Boolean) : BackendEvent
    data class Progress(val positionMs: Long, val bufferedPositionMs: Long) : BackendEvent
    data object Ended : BackendEvent
    data class Error(val error: MediaError) : BackendEvent
    data class TracksChanged(val videoTrackId: String?, val audioTrackId: String?) : BackendEvent
    data class VideoSizeChanged(
        val width: Int,
        val height: Int,
        val pixelWidthHeightRatio: Float = 1f,
        val rotationDegrees: Int = 0,
    ) : BackendEvent
}

internal fun sanitizeVideoAspect(raw: Float?): Float? =
    raw?.takeIf { it.isFinite() && it in 0.2f..5f }

fun videoAspectFromSize(
    width: Int,
    height: Int,
    pixelWidthHeightRatio: Float = 1f,
    rotationDegrees: Int = 0,
): Float? {
    if (width <= 0 || height <= 0) return null
    val ratio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val swapped = ((rotationDegrees % 180) + 180) % 180 == 90
    val displayWidth = if (swapped) height else width
    val displayHeight = if (swapped) width else height
    return sanitizeVideoAspect(displayWidth * ratio / displayHeight)
}

/** Low-level engine backend; P03 replaces source construction with the shared Media3 factory. */
interface PlaybackBackend {
    fun setListener(listener: (BackendEvent) -> Unit)

    suspend fun prepare(
        playable: Playable,
        video: MediaTrack?,
        audio: MediaTrack?,
        startPositionMs: Long,
    ): MediaError?

    fun play()
    fun pause()
    suspend fun seekTo(positionMs: Long)
    fun setSpeed(speed: Float)
    fun selectTracks(video: MediaTrack?, audio: MediaTrack?)

    /**
     * Applies a track switch and reports a synchronous failure when the backend can reject it
     * before touching the live player. Default implementation keeps legacy backends compatible.
     */
    fun applyTrackSelection(video: MediaTrack?, audio: MediaTrack?): MediaError? {
        selectTracks(video, audio)
        return null
    }

    fun release()
    fun positionMs(): Long
    fun durationMs(): Long
    fun bufferedPositionMs(): Long = 0L
}

interface PlaybackEngine {
    val snapshot: StateFlow<PlaybackSnapshot>

    fun currentSnapshot(): PlaybackSnapshot = snapshot.value

    suspend fun open(playable: Playable, startPositionMs: Long = 0L): MediaError?

    suspend fun prepare(): MediaError?

    fun play(): MediaError?

    fun pause()

    suspend fun seekTo(positionMs: Long): MediaError?

    fun setSpeed(speed: Float): MediaError?

    fun selectTracks(video: MediaTrack?, audio: MediaTrack?): MediaError?

    /** Applies user quality/codec/audio preferences without replacing the active player. */
    fun configureTracks(request: TrackSelectionRequest): MediaError? = null

    fun release()
}

/**
 * Engine state machine shared by the Media3 implementation and contract tests. Backend callbacks
 * are bound to the active generation epoch, so callbacks arriving after release, content change
 * or track change cannot mutate the snapshot.
 */
abstract class AbstractPlaybackEngine(
    protected val backend: PlaybackBackend,
    private val clock: () -> Long = System::currentTimeMillis,
    val capabilities: PlaybackCapabilities = PlaybackCapabilities.All,
) : PlaybackEngine {
    private val lock = Any()
    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    override val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    private var released = false
    private var activeEpoch = 0L
    private var sessionGeneration = 0L
    private var mediaGeneration = 0L
    private var currentPlayable: Playable? = null
    private var selectedVideo: MediaTrack? = null
    private var selectedAudio: MediaTrack? = null
    private var trackRequest: TrackSelectionRequest = TrackSelectionRequest()

    override suspend fun open(playable: Playable, startPositionMs: Long): MediaError? {
        val selection = when (
                val outcome = PlayableSelector.select(playable, effectiveRequest(), clock())
        ) {
            is SelectionOutcome.Failure -> {
                var cancelled = false
                synchronized(lock) {
                    if (released) {
                        cancelled = true
                    } else {
                        sessionGeneration += 1
                        mediaGeneration += 1
                        activeEpoch += 1
                        currentPlayable = null
                        selectedVideo = null
                        selectedAudio = null
                        _snapshot.value = PlaybackSnapshot(
                            state = PlaybackState.Error,
                            error = outcome.error,
                            sessionGeneration = sessionGeneration,
                            mediaGeneration = mediaGeneration,
                        )
                        backend.pause()
                    }
                }
                return if (cancelled) MediaError.Cancelled("引擎已释放", "released") else outcome.error
            }
            is SelectionOutcome.Success -> outcome.selection
        }

        var cancelled: MediaError? = null
        var session = 0L
        var media = 0L
        var pausePrevious = false
        synchronized(lock) {
            if (released) {
                cancelled = MediaError.Cancelled("引擎已释放", "released")
            } else {
                pausePrevious = currentPlayable != null &&
                    _snapshot.value.state in setOf(PlaybackState.Ready, PlaybackState.Playing, PlaybackState.Paused)
                sessionGeneration += 1
                mediaGeneration += 1
                activeEpoch += 1
                session = sessionGeneration
                media = mediaGeneration
                currentPlayable = playable
                selectedVideo = selection.video
                selectedAudio = selection.audio
                _snapshot.value = PlaybackSnapshot(
                    state = PlaybackState.Opening,
                    contentId = playable.contentId,
                    cid = playable.cid,
                    accountRole = playable.accountRole,
                    positionMs = startPositionMs.coerceAtLeast(0L),
                    durationMs = playable.timeBase.durationMs.coerceAtLeast(0L),
                    bufferedPositionMs = 0L,
                    speed = 1f,
                    videoTrackId = selection.video?.stableId,
                    audioTrackId = selection.audio?.stableId,
                    isPlaying = false,
                    playWhenReady = false,
                    error = null,
                    sessionGeneration = session,
                    mediaGeneration = media,
                )
                val capturedEpoch = activeEpoch
                backend.setListener { event -> onBackendEvent(capturedEpoch, event) }
                if (pausePrevious) backend.pause()
            }
        }
        if (cancelled != null) return cancelled
        return null
    }

    override suspend fun prepare(): MediaError? {
        var cancelled: MediaError? = null
        var playable: Playable? = null
        var video: MediaTrack? = null
        var audio: MediaTrack? = null
        var epoch = 0L
        var startPosition = 0L
        synchronized(lock) {
            when {
                released -> cancelled = MediaError.Cancelled("引擎已释放", "released")
                currentPlayable == null -> cancelled = MediaError.Unsupported(
                    "尚未打开内容",
                    "no-playable",
                    "no-playable",
                )
                else -> {
                    playable = currentPlayable
                    video = selectedVideo
                    audio = selectedAudio
                    epoch = activeEpoch
                    startPosition = _snapshot.value.positionMs
                }
            }
        }
        if (cancelled != null) return cancelled
        val activePlayable = playable ?: return MediaError.Unsupported("尚未打开内容", "no-playable", "no-playable")
        val result = backend.prepare(activePlayable, video, audio, startPosition)
        var outcome: MediaError? = null
        synchronized(lock) {
            when {
                released || epoch != activeEpoch -> outcome = MediaError.Cancelled("播放已取消", "stale-prepare")
                result != null -> {
                    _snapshot.value = _snapshot.value.copy(
                        state = PlaybackState.Error,
                        isPlaying = false,
                        error = result,
                    )
                    outcome = result
                }
                else -> {
                    val duration = maxOf(
                        _snapshot.value.durationMs,
                        backend.durationMs().coerceAtLeast(0L),
                        activePlayable.timeBase.durationMs.coerceAtLeast(0L),
                    )
                    _snapshot.value = _snapshot.value.copy(
                        state = PlaybackState.Ready,
                        positionMs = startPosition,
                        durationMs = duration,
                        bufferedPositionMs = backend.bufferedPositionMs().coerceAtLeast(0L),
                        isPlaying = false,
                        playWhenReady = false,
                        error = null,
                    )
                }
            }
        }
        return outcome
    }

    override fun play(): MediaError? {
        var failure: MediaError? = null
        synchronized(lock) {
            val current = _snapshot.value
            when {
                released || current.state == PlaybackState.Released -> failure =
                    MediaError.Cancelled("引擎已释放", "released")
                current.state == PlaybackState.Error -> failure =
                    current.error ?: MediaError.Unknown("播放器处于错误状态", "error-state")
                current.state == PlaybackState.Idle || current.state == PlaybackState.Opening -> failure =
                    MediaError.Unsupported("播放器尚未准备完成", "not-ready", "not-ready")
                else -> {
                    _snapshot.value = current.copy(
                        state = PlaybackState.Playing,
                        isPlaying = true,
                        playWhenReady = true,
                        error = null,
                    )
                    backend.play()
                }
            }
        }
        return failure
    }

    override fun pause() {
        synchronized(lock) {
            if (!released) {
                val current = _snapshot.value
                if (current.state in setOf(PlaybackState.Playing, PlaybackState.Ready, PlaybackState.Paused)) {
                    _snapshot.value = current.copy(
                        state = PlaybackState.Paused,
                        isPlaying = false,
                        playWhenReady = false,
                        positionMs = if (current.state == PlaybackState.Paused) {
                            current.positionMs
                        } else {
                            backend.positionMs().coerceAtLeast(0L)
                        },
                    )
                }
                // Buffering can report isPlaying=false while ExoPlayer still intends to play.
                backend.pause()
            }
        }
    }

    override suspend fun seekTo(positionMs: Long): MediaError? {
        if (positionMs < 0L) {
            return MediaError.Unsupported("无效的拖动位置: $positionMs", "invalid-seek", "invalid-seek")
        }
        var failure: MediaError? = null
        var clamped = 0L
        synchronized(lock) {
            val current = _snapshot.value
            when {
                released || current.state == PlaybackState.Released -> failure =
                    MediaError.Cancelled("引擎已释放", "released")
                current.state == PlaybackState.Idle || current.state == PlaybackState.Opening -> failure =
                    MediaError.Unsupported("播放器尚未准备完成", "not-ready", "not-ready")
                else -> {
                    clamped = if (current.durationMs > 0L) positionMs.coerceAtMost(current.durationMs) else positionMs
                    _snapshot.value = current.copy(
                        positionMs = clamped,
                        state = if (current.state == PlaybackState.Ended) PlaybackState.Ready else current.state,
                    )
                }
            }
        }
        if (failure != null) return failure
        backend.seekTo(clamped)
        return null
    }

    override fun setSpeed(speed: Float): MediaError? {
        if (!speed.isFinite() || speed < 0.25f || speed > 4.0f) {
            return MediaError.Unsupported("不支持的倍速: $speed", "unsupported-speed", "unsupported-speed")
        }
        var failure: MediaError? = null
        synchronized(lock) {
            if (released || _snapshot.value.state == PlaybackState.Released) {
                failure = MediaError.Cancelled("引擎已释放", "released")
            } else {
                _snapshot.value = _snapshot.value.copy(speed = speed)
                backend.setSpeed(speed)
            }
        }
        return failure
    }

    override fun selectTracks(video: MediaTrack?, audio: MediaTrack?): MediaError? {
        var failure: MediaError? = null
        synchronized(lock) {
            val playable = currentPlayable
            when {
                released || _snapshot.value.state == PlaybackState.Released -> failure =
                    MediaError.Cancelled("引擎已释放", "released")
                playable == null -> failure =
                    MediaError.Unsupported("尚未打开内容", "no-playable", "no-playable")
                video == null && audio == null -> failure =
                    MediaError.Unsupported("至少需要选择一个轨道", "no-track-selected", "no-track-selected")
                video != null && (video.kind != TrackKind.Video || video !in playable.tracks) -> failure =
                    MediaError.Unsupported("所选视频轨道不属于当前内容", "invalid-track", "invalid-track")
                audio != null && (audio.kind != TrackKind.Audio || audio !in playable.tracks) -> failure =
                    MediaError.Unsupported("所选音频轨道不属于当前内容", "invalid-track", "invalid-track")
                else -> {
                    val invalid = validateSelectedTrack(video) ?: validateSelectedTrack(audio)
                    if (invalid != null) {
                        failure = invalid
                    } else {
                        val previousVideo = selectedVideo
                        val previousAudio = selectedAudio
                        val previousMediaGeneration = mediaGeneration
                        val previousEpoch = activeEpoch
                        val previousSnapshot = _snapshot.value
                        selectedVideo = video
                        selectedAudio = audio
                        mediaGeneration += 1
                        activeEpoch += 1
                        val epoch = activeEpoch
                        _snapshot.value = previousSnapshot.copy(
                            videoTrackId = video?.stableId,
                            audioTrackId = audio?.stableId,
                            mediaGeneration = mediaGeneration,
                            error = null,
                        )
                        backend.setListener { event -> onBackendEvent(epoch, event) }
                        val applyError = backend.applyTrackSelection(video, audio)
                        if (applyError != null) {
                            selectedVideo = previousVideo
                            selectedAudio = previousAudio
                            mediaGeneration = previousMediaGeneration
                            activeEpoch = previousEpoch
                            _snapshot.value = previousSnapshot
                            val restoredEpoch = activeEpoch
                            backend.setListener { event -> onBackendEvent(restoredEpoch, event) }
                            failure = applyError
                        }
                    }
                }
            }
        }
        return failure
    }

    override fun configureTracks(request: TrackSelectionRequest): MediaError? {
        synchronized(lock) {
            if (released || _snapshot.value.state == PlaybackState.Released) {
                return MediaError.Cancelled("引擎已释放", "released")
            }
            trackRequest = request
            val playable = currentPlayable ?: return null
            return when (val outcome = PlayableSelector.select(playable, effectiveRequest(), clock())) {
                is SelectionOutcome.Failure -> outcome.error
                is SelectionOutcome.Success -> selectTracks(outcome.selection.video, outcome.selection.audio)
            }
        }
    }

    override fun release() {
        synchronized(lock) {
            if (!released) {
                released = true
                activeEpoch += 1
                sessionGeneration += 1
                mediaGeneration += 1
                val current = _snapshot.value
                _snapshot.value = current.copy(
                    state = PlaybackState.Released,
                    isPlaying = false,
                    playWhenReady = false,
                    videoTrackId = null,
                    audioTrackId = null,
                    error = null,
                    sessionGeneration = sessionGeneration,
                    mediaGeneration = mediaGeneration,
                )
                currentPlayable = null
                selectedVideo = null
                selectedAudio = null
                backend.setListener {}
                runCatching { backend.release() }
            }
        }
    }

    private fun validateSelectedTrack(track: MediaTrack?): MediaError? {
        if (track == null) return null
        if (!track.codec.isKnown) {
            return MediaError.Unsupported(
                "不支持的编码: ${track.codec.name}",
                "unsupported-codec",
                "unsupported-codec",
            )
        }
        if (!track.isKindCodecConsistent) {
            return MediaError.Unsupported("轨道类型与编码不匹配", "kind-codec-mismatch", "kind-codec-mismatch")
        }
        if (!track.isMimeCompatible) {
            return MediaError.Unsupported(
                "MIME 与编码不匹配: ${track.mimeType}/${track.codec.name}",
                "mime-codec-mismatch",
                "mime-codec-mismatch",
            )
        }
        if (track.urls.isEmpty() || track.urls.first().isBlank()) {
            return MediaError.Unsupported("轨道缺少播放地址", "missing-url", "missing-url")
        }
        if (!track.hasValidRange) {
            return MediaError.Unsupported("轨道范围无效", "invalid-range", "invalid-range")
        }
        return null
    }

    private fun effectiveRequest(): TrackSelectionRequest {
        val base = capabilities.toSelectionRequest(
            preferredQualityId = trackRequest.preferredQualityId,
            preferredCodec = trackRequest.preferredCodec,
        )
        val videoCodecs = trackRequest.allowedVideoCodecs
            .intersect(base.allowedVideoCodecs)
            .ifEmpty { base.allowedVideoCodecs }
        val audioCodecs = trackRequest.allowedAudioCodecs
            .intersect(base.allowedAudioCodecs)
            .ifEmpty { base.allowedAudioCodecs }
        return base.copy(
            preferredAudioCodec = trackRequest.preferredAudioCodec,
            preferredAudioQualityId = trackRequest.preferredAudioQualityId,
            allowedVideoCodecs = videoCodecs,
            allowedAudioCodecs = audioCodecs,
            allowedMimeTypes = if (trackRequest.allowedMimeTypes.isEmpty()) base.allowedMimeTypes else trackRequest.allowedMimeTypes,
        )
    }

    private fun onBackendEvent(epoch: Long, event: BackendEvent) {
        synchronized(lock) {
            if (released || epoch != activeEpoch) return
            val current = _snapshot.value
            if (current.state == PlaybackState.Released) return
            val next = when (event) {
                is BackendEvent.Ready -> current.copy(
                    state = if (current.state == PlaybackState.Playing) PlaybackState.Playing else PlaybackState.Ready,
                    durationMs = maxOf(current.durationMs, event.durationMs.coerceAtLeast(0L)),
                    bufferedPositionMs = backend.bufferedPositionMs().coerceAtLeast(0L),
                    error = null,
                )
                is BackendEvent.PlayingChanged -> current.copy(
                    state = when {
                        event.isPlaying -> PlaybackState.Playing
                        current.state == PlaybackState.Playing -> PlaybackState.Paused
                        else -> current.state
                    },
                    isPlaying = event.isPlaying,
                    playWhenReady = if (event.isPlaying) true else current.playWhenReady,
                    positionMs = if (current.state == PlaybackState.Opening) {
                        current.positionMs
                    } else {
                        backend.positionMs().coerceAtLeast(0L)
                    },
                )
                is BackendEvent.Progress -> current.copy(
                    positionMs = event.positionMs.coerceAtLeast(0L),
                    bufferedPositionMs = event.bufferedPositionMs.coerceAtLeast(0L),
                )
                BackendEvent.Ended -> current.copy(
                    state = PlaybackState.Ended,
                    isPlaying = false,
                    playWhenReady = false,
                    positionMs = if (current.durationMs > 0L) current.durationMs else current.positionMs,
                )
                is BackendEvent.Error -> current.copy(
                    state = PlaybackState.Error,
                    isPlaying = false,
                    playWhenReady = false,
                    error = event.error,
                )
                is BackendEvent.TracksChanged -> current.copy(
                    videoTrackId = event.videoTrackId,
                    audioTrackId = event.audioTrackId,
                )
                is BackendEvent.VideoSizeChanged -> {
                    val aspect = videoAspectFromSize(
                        width = event.width,
                        height = event.height,
                        pixelWidthHeightRatio = event.pixelWidthHeightRatio,
                        rotationDegrees = event.rotationDegrees,
                    )
                    if (aspect == null) current else current.copy(videoAspect = aspect)
                }
            }
            _snapshot.value = next
        }
    }
}
