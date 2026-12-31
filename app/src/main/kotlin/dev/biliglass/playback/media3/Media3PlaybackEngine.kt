package dev.biliglass.playback.media3

import android.content.Context
import android.media.MediaCodecList
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.playback.AbstractPlaybackEngine
import dev.biliglass.playback.BackendEvent
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaError
import dev.biliglass.playback.MediaErrorMapper
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlaybackBackend
import dev.biliglass.data.playback.PlaybackBufferConfig
import dev.biliglass.data.playback.PlaybackBufferPolicy
import dev.biliglass.playback.PlaybackCapabilities
import dev.biliglass.playback.effects.AudioNormalizationAudioProcessor
import dev.biliglass.playback.effects.NormalizationConfig
import dev.biliglass.playback.effects.NormalizationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Media3PlaybackEngine(
    context: Context,
    capabilities: PlaybackCapabilities = AndroidPlaybackCapabilities.probe(),
    clock: () -> Long = System::currentTimeMillis,
) : AbstractPlaybackEngine(
    backend = Media3PlaybackBackend(context.applicationContext),
    clock = clock,
    capabilities = capabilities,
) {
    /** Attaches or detaches the single shared video surface. Must be called from the UI thread. */
    fun attachVideoSurfaceView(view: SurfaceView?) {
        (backend as? Media3PlaybackBackend)?.setVideoSurfaceView(view)
    }

    /** Live position for UI overlays (danmaku); safe to call from the main thread. */
    fun livePositionMs(): Long = backend.positionMs().coerceAtLeast(0L)

    var audioOnly: Boolean
        get() = (backend as Media3PlaybackBackend).audioOnly
        set(value) { (backend as Media3PlaybackBackend).audioOnly = value }

    var muted: Boolean
        get() = (backend as Media3PlaybackBackend).muted
        set(value) { (backend as Media3PlaybackBackend).muted = value }

    fun setLocalMediaControls(enabled: Boolean) {
        (backend as Media3PlaybackBackend).setLocalMediaControls(enabled)
    }

    fun setVideoMetadata(title: String, author: String?, artworkUri: String? = null) {
        (backend as Media3PlaybackBackend).setVideoMetadata(title, author, artworkUri)
    }

    val playWhenReady: Boolean get() = (backend as Media3PlaybackBackend).playWhenReady

    /** Applies loudness/limiter settings to the live Media3 audio pipeline. */
    fun setAudioNormalization(
        mode: NormalizationMode,
        volumeBoost: Float,
        targetRmsDbfs: Float = -16f,
        ceilingDbfs: Float = -1.5f,
    ) {
        (backend as? Media3PlaybackBackend)?.setNormalizationConfig(
            NormalizationConfig(
                mode = mode,
                targetRmsDbfs = targetRmsDbfs,
                ceilingDbfs = ceilingDbfs,
                volumeBoost = volumeBoost,
            ),
        )
    }

    /** Stores player construction settings (buffer/decoder); applied on the next prepare/creation. */
    fun setPlaybackPreferences(preferences: PlaybackPreferences) {
        (backend as? Media3PlaybackBackend)?.setPlaybackPreferences(preferences)
    }
}

private data class Media3PlayerConfig(
    val loadControl: PlaybackBufferConfig?,
    val hardwareDecoding: String,
)

@OptIn(markerClass = [UnstableApi::class])
internal fun buildDefaultLoadControl(config: PlaybackBufferConfig): LoadControl =
    DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            config.minBufferMs,
            config.maxBufferMs,
            config.bufferForPlaybackMs,
            config.bufferForPlaybackAfterRebufferMs,
        )
        .build()

object AndroidPlaybackCapabilities {
    fun probe(): PlaybackCapabilities {
        val supportedMimes = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS)
                .codecInfos
                .asSequence()
                .filterNot { it.isEncoder }
                .flatMap { it.supportedTypes.asSequence() }
                .map { it.lowercase().substringBefore(';').trim() }
                .toSet()
        }.getOrNull() ?: return PlaybackCapabilities.All
        return PlaybackCapabilities(
            videoCodecs = PlaybackCapabilities.DefaultVideoCodecs.filterTo(linkedSetOf()) { codec ->
                supportedMimes.any { mime -> codec.acceptsDecoderMime(mime) }
            },
            audioCodecs = PlaybackCapabilities.DefaultAudioCodecs.filterTo(linkedSetOf()) { codec ->
                supportedMimes.any { mime -> codec.acceptsDecoderMime(mime) }
            },
        )
    }

    private fun MediaCodec.acceptsDecoderMime(mime: String): Boolean = mime in when (this) {
        MediaCodec.Avc -> setOf("video/avc", "video/h264")
        MediaCodec.Hevc -> setOf("video/hevc", "video/h265")
        MediaCodec.Av1 -> setOf("video/av01")
        MediaCodec.Vp9 -> setOf("video/x-vnd.on2.vp9")
        MediaCodec.Aac -> setOf("audio/mp4a-latm")
        MediaCodec.Opus -> setOf("audio/opus")
        MediaCodec.Eac3 -> setOf("audio/eac3", "audio/eac3-joc")
        MediaCodec.Flac -> setOf("audio/flac")
        is MediaCodec.Unknown -> emptySet()
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class Media3PlaybackBackend(
    private val context: Context,
) : PlaybackBackend {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaControls get() = (context as BiliGlassApp).videoMediaControls
    private var sourceFactory = Media3SourceFactory(context)
    @Volatile
    private var normalizationConfig = NormalizationConfig()
    @Volatile
    private var bufferSeconds = 16f
    @Volatile
    private var liveBufferSeconds = 0f
    @Volatile
    private var hardwareDecoding = "auto"
    private val audioProcessor = AudioNormalizationAudioProcessor { normalizationConfig }
    @Volatile
    private var trackSelector: Media3TrackSelector? = null
    private var player: ExoPlayer? = null
    var audioOnly = false
        set(value) {
            field = value
            player?.let { ensureTrackSelector().apply(it, selectedVideo, selectedAudio, value) }
        }
    var muted = false
        set(value) {
            field = value
            player?.volume = if (value) 0f else 1f
        }
    private var listener: (BackendEvent) -> Unit = {}
    private var progressRunnable: Runnable? = null
    private var selectedVideo: MediaTrack? = null
    private var selectedAudio: MediaTrack? = null
    private var activePlayable: Playable? = null
    @Volatile
    private var released = false
    @Volatile
    private var releaseRequested = false
    @Volatile
    private var lastPositionMs = 0L
    @Volatile
    private var lastDurationMs = 0L
    @Volatile
    private var lastBufferedPositionMs = 0L
    private var pendingSurfaceView: SurfaceView? = null
    private var playerConfig: Media3PlayerConfig? = null
    @Volatile
    private var localMediaSessionRequested = false

    val playWhenReady: Boolean get() = player?.playWhenReady == true

    fun setVideoMetadata(title: String, author: String?, artworkUri: String? = null) {
        sourceFactory = Media3SourceFactory(context, videoMetadata(title, author, artworkUri))
    }

    fun setLocalMediaControls(enabled: Boolean) {
        localMediaSessionRequested = enabled
        runOnMain {
            val current = player ?: return@runOnMain
            if (enabled && !releaseRequested) mediaControls.attach(current)
            else mediaControls.detach(current)
        }
    }

    fun setVideoSurfaceView(view: SurfaceView?) {
        pendingSurfaceView = view
        runOnMain {
            player?.setVideoSurfaceView(view)
        }
    }

    fun setNormalizationConfig(config: NormalizationConfig) {
        normalizationConfig = config
    }

    fun setPlaybackPreferences(preferences: PlaybackPreferences) {
        bufferSeconds = preferences.bufferSeconds
        liveBufferSeconds = preferences.liveBufferSeconds
        hardwareDecoding = preferences.hardwareDecoding
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (releaseRequested) return
            updateCachedPositions()
            when (playbackState) {
                Player.STATE_READY -> emit(BackendEvent.Ready(durationMs()))
                Player.STATE_ENDED -> emit(BackendEvent.Ended)
                Player.STATE_BUFFERING -> emit(
                    BackendEvent.Progress(lastPositionMs, lastBufferedPositionMs),
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (releaseRequested) return
            updateCachedPositions()
            emit(BackendEvent.PlayingChanged(isPlaying))
            if (isPlaying) startProgressTicker() else stopProgressTicker()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (releaseRequested) return
            stopProgressTicker()
            emit(BackendEvent.Error(Media3ErrorMapper.map(error)))
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (releaseRequested) return
            emit(BackendEvent.TracksChanged(selectedVideo?.stableId, selectedAudio?.stableId))
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            if (releaseRequested) return
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            emit(
                BackendEvent.VideoSizeChanged(
                    width = videoSize.width,
                    height = videoSize.height,
                    pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
                    rotationDegrees = videoSize.unappliedRotationDegrees,
                ),
            )
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (releaseRequested) return
            updateCachedPositions()
            emit(BackendEvent.Progress(lastPositionMs, lastBufferedPositionMs))
        }
    }

    override fun setListener(listener: (BackendEvent) -> Unit) {
        this.listener = listener
    }

    override suspend fun prepare(
        playable: Playable,
        video: MediaTrack?,
        audio: MediaTrack?,
        startPositionMs: Long,
    ): MediaError? {
        if (releaseRequested) return MediaError.Cancelled("引擎已释放", "released")
        return withContext(Dispatchers.Main.immediate) {
            if (releaseRequested) return@withContext MediaError.Cancelled("引擎已释放", "released")
            val sourceOutcome = sourceFactory.create(playable, video, audio)
            if (sourceOutcome is MediaSourceOutcome.Failure) {
                return@withContext sourceOutcome.error
            }
            val desiredConfig = desiredPlayerConfig(playable)
            val activePlayer = try {
                when {
                    player == null -> createPlayer(desiredConfig).also {
                        player = it
                        playerConfig = desiredConfig
                    }
                    playerConfig != desiredConfig -> rebuildPlayer(desiredConfig)
                    else -> player!!
                }
            } catch (_: Throwable) {
                return@withContext MediaError.Unknown("播放器初始化失败", "player-init")
            }
            selectedVideo = video
            selectedAudio = audio
            activePlayable = playable
            try {
                val source = (sourceOutcome as MediaSourceOutcome.Success).source
                val safeStart = startPositionMs.coerceAtLeast(0L)
                lastPositionMs = safeStart
                lastDurationMs = playable.timeBase.durationMs.coerceAtLeast(0L)
                lastBufferedPositionMs = safeStart
                activePlayer.setMediaSource(source, safeStart)
                ensureTrackSelector().apply(activePlayer, video, audio, audioOnly)
                activePlayer.prepare()
                null
            } catch (_: Throwable) {
                MediaError.Unsupported("播放地址或媒体源无效", "invalid-media-source", "invalid-media-source")
            }
        }
    }

    override fun play() {
        runOnMain {
            if (!releaseRequested) player?.play()
        }
    }

    override fun pause() {
        runOnMain {
            if (releaseRequested) return@runOnMain
            updateCachedPositions()
            player?.pause()
            stopProgressTicker()
        }
    }

    override suspend fun seekTo(positionMs: Long) {
        withContext(Dispatchers.Main.immediate) {
            if (releaseRequested) return@withContext
            lastPositionMs = positionMs.coerceAtLeast(0L)
            player?.seekTo(lastPositionMs)
        }
    }

    override fun setSpeed(speed: Float) {
        runOnMain {
            if (!releaseRequested) player?.setPlaybackSpeed(speed)
        }
    }

    override fun selectTracks(video: MediaTrack?, audio: MediaTrack?) {
        applyTrackSelection(video, audio)
    }

    override fun applyTrackSelection(video: MediaTrack?, audio: MediaTrack?): MediaError? {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnMain { applyTrackSelectionOnMain(video, audio) }
            return null
        }
        return applyTrackSelectionOnMain(video, audio)
    }

    private fun applyTrackSelectionOnMain(video: MediaTrack?, audio: MediaTrack?): MediaError? {
        if (releaseRequested) return MediaError.Cancelled("引擎已释放", "released")
        val previousVideo = selectedVideo
        val previousAudio = selectedAudio
        val activePlayer = player
        val playable = activePlayable
        if (activePlayer == null || playable == null) {
            selectedVideo = video
            selectedAudio = audio
            activePlayer?.let { ensureTrackSelector().apply(it, video, audio, audioOnly) }
            return null
        }
        if (previousVideo == video && previousAudio == audio) {
            ensureTrackSelector().apply(activePlayer, video, audio, audioOnly)
            return null
        }
        // Source manifests are generated from the selected tracks, so switching quality, codec
        // or audio rebuilds only the MediaSource and keeps the ExoPlayer/surface. A failure keeps
        // the previous tracks and live source untouched instead of applying an unusable selection.
        val rebuilt = sourceFactory.create(playable, video, audio)
        if (rebuilt is MediaSourceOutcome.Failure) return rebuilt.error
        val source = (rebuilt as MediaSourceOutcome.Success).source
        return try {
            val position = activePlayer.currentPosition.coerceAtLeast(0L)
            selectedVideo = video
            selectedAudio = audio
            activePlayer.setMediaSource(source, position)
            ensureTrackSelector().apply(activePlayer, video, audio, audioOnly)
            activePlayer.prepare()
            null
        } catch (_: Throwable) {
            selectedVideo = previousVideo
            selectedAudio = previousAudio
            MediaError.Unsupported("切换轨道失败，已保留原轨道", "track-switch-failed", "track-switch-failed")
        }
    }

    override fun release() {
        releaseRequested = true
        val cleanup = {
            if (!released) {
                released = true
                stopProgressTicker()
                listener = {}
                val selector = trackSelector
                val playbackLooper = player?.let { activePlayer ->
                    runCatching { activePlayer.playbackLooper }.getOrNull()
                }
                if (selector != null) {
                    if (playbackLooper != null && playbackLooper != Looper.myLooper()) {
                        // DefaultTrackSelector verifies it is released on the playback thread.
                        Handler(playbackLooper).post { runCatching { selector.release() } }
                    } else {
                        runCatching { selector.release() }
                    }
                }
                trackSelector = null
                releasePlayer()
                selectedVideo = null
                selectedAudio = null
                activePlayable = null
                playerConfig = null
                lastPositionMs = 0L
                lastDurationMs = 0L
                lastBufferedPositionMs = 0L
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup() else mainHandler.post(cleanup)
    }

    override fun positionMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) updateCachedPositions()
        return lastPositionMs.coerceAtLeast(0L)
    }

    override fun durationMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) updateCachedPositions()
        return lastDurationMs.coerceAtLeast(0L)
    }

    override fun bufferedPositionMs(): Long {
        if (Looper.myLooper() == Looper.getMainLooper()) updateCachedPositions()
        return lastBufferedPositionMs.coerceAtLeast(0L)
    }

    private fun desiredPlayerConfig(playable: Playable): Media3PlayerConfig {
        val isLive = playable.sourceKind == MediaSourceKind.LiveFlv
        val loadControl = PlaybackBufferPolicy.config(
            bufferSeconds = bufferSeconds,
            liveBufferSeconds = liveBufferSeconds,
            live = isLive,
        )
        return Media3PlayerConfig(
            loadControl = loadControl,
            hardwareDecoding = hardwareDecoding.trim().lowercase().ifEmpty { "auto" },
        )
    }

    private fun createPlayer(config: Media3PlayerConfig): ExoPlayer {
        val builder = ExoPlayer.Builder(context)
            .setRenderersFactory(EffectsRenderersFactory(context, audioProcessor, config.hardwareDecoding))
            .setTrackSelector(ensureTrackSelector().selector)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLooper(Looper.getMainLooper())
        config.loadControl?.let { builder.setLoadControl(buildDefaultLoadControl(it)) }
        return builder.build()
            .also {
                it.volume = if (muted) 0f else 1f
                it.setVideoSurfaceView(pendingSurfaceView)
                it.setHandleAudioBecomingNoisy(true)
                it.addListener(playerListener)
                if (localMediaSessionRequested) mediaControls.attach(it)
            }
    }

    private fun rebuildPlayer(config: Media3PlayerConfig): ExoPlayer {
        stopProgressTicker()
        if (localMediaSessionRequested) player?.let(mediaControls::detach)
        val oldPlayer = player
        val oldSelector = trackSelector
        val playbackLooper = oldPlayer?.let { activePlayer ->
            runCatching { activePlayer.playbackLooper }.getOrNull()
        }
        if (oldSelector != null) {
            if (playbackLooper != null && playbackLooper != Looper.myLooper()) {
                Handler(playbackLooper).post { runCatching { oldSelector.release() } }
            } else {
                runCatching { oldSelector.release() }
            }
        }
        trackSelector = null
        if (oldPlayer != null) {
            runCatching { oldPlayer.removeListener(playerListener) }
            runCatching { oldPlayer.setVideoSurfaceView(null) }
            runCatching { oldPlayer.stop() }
            runCatching { oldPlayer.release() }
        }
        player = null
        val fresh = createPlayer(config)
        player = fresh
        playerConfig = config
        return fresh
    }

    private fun releasePlayer() {
        stopProgressTicker()
        if (localMediaSessionRequested) player?.let(mediaControls::detach)
        player?.let { activePlayer ->
            activePlayer.removeListener(playerListener)
            runCatching { activePlayer.setVideoSurfaceView(null) }
            runCatching { activePlayer.stop() }
            runCatching { activePlayer.release() }
        }
        player = null
        playerConfig = null
        pendingSurfaceView = null
    }

    private fun ensureTrackSelector(): Media3TrackSelector {
        trackSelector?.let { return it }
        return Media3TrackSelector(context).also { trackSelector = it }
    }

    private fun startProgressTicker() {
        stopProgressTicker()
        val ticker = object : Runnable {
            override fun run() {
                if (releaseRequested) return
                val activePlayer = player ?: return
                if (!activePlayer.isPlaying) return
                updateCachedPositions()
                emit(BackendEvent.Progress(lastPositionMs, lastBufferedPositionMs))
                progressRunnable = this
                mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
            }
        }
        progressRunnable = ticker
        mainHandler.postDelayed(ticker, PROGRESS_INTERVAL_MS)
    }

    private fun stopProgressTicker() {
        progressRunnable?.let(mainHandler::removeCallbacks)
        progressRunnable = null
    }

    private fun updateCachedPositions() {
        val activePlayer = player ?: return
        lastPositionMs = activePlayer.currentPosition.coerceAtLeast(0L)
        lastDurationMs = activePlayer.duration.takeIf { it > 0L } ?: 0L
        lastBufferedPositionMs = activePlayer.bufferedPosition.coerceAtLeast(0L)
    }

    private fun emit(event: BackendEvent) {
        if (!releaseRequested) listener(event)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post {
                if (!releaseRequested) block()
            }
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 500L
    }
}

internal object Media3ErrorMapper {
    fun map(error: PlaybackException): MediaError =
        map(error.errorCode, error.cause, error.errorCodeName)

    fun map(errorCode: Int, cause: Throwable? = null, diagnosticId: String? = null): MediaError {
        findHttpStatus(cause)?.let { status -> return MediaErrorMapper.fromHttpStatus(status) }
        val diagnostic = diagnosticId?.takeIf { it.isNotBlank() } ?: "media3:$errorCode"
        return when (errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                MediaError.Network("媒体请求返回异常状态", diagnosticId = diagnostic)
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_TIMEOUT,
            -> MediaError.Network("媒体请求超时", timeout = true, diagnosticId = diagnostic)
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                MediaError.Network("媒体网络连接失败", diagnosticId = diagnostic)
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                MediaError.Permission("没有读取媒体的权限", diagnosticId = diagnostic)
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                MediaError.Storage("媒体文件不存在", diagnostic)
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
                MediaError.Unsupported("不允许明文 HTTP 播放", "cleartext-not-permitted", diagnostic)
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
                MediaError.Unsupported("媒体范围超出文件大小", "range-out-of-bounds", diagnostic)
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            -> MediaError.Unsupported("媒体封装或清单损坏", "malformed-media", diagnostic)
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            -> MediaError.Unsupported("不支持的媒体封装", "unsupported-container", diagnostic)
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
            -> MediaError.Unsupported("当前设备不支持该音视频编码", "unsupported-codec", diagnostic)
            PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED,
            PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED,
            -> MediaError.Expired("播放授权已过期", null, diagnostic)
            PlaybackException.ERROR_CODE_PREMIUM_ACCOUNT_REQUIRED,
            PlaybackException.ERROR_CODE_CONCURRENT_STREAM_LIMIT,
            PlaybackException.ERROR_CODE_PARENTAL_CONTROL_RESTRICTED,
            PlaybackException.ERROR_CODE_NOT_AVAILABLE_IN_REGION,
            PlaybackException.ERROR_CODE_SKIP_LIMIT_REACHED,
            PlaybackException.ERROR_CODE_SETUP_REQUIRED,
            PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
            PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
            -> MediaError.Permission("没有播放权限", diagnosticId = diagnostic)
            PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
            PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
            -> MediaError.Unsupported("当前设备不支持该 DRM 方案", "drm-unsupported", diagnostic)
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_REMOTE_ERROR,
            -> cause?.let(MediaErrorMapper::fromThrowable)
                ?: MediaError.Network("媒体请求失败", diagnosticId = diagnostic)
            else -> MediaError.Unknown("媒体播放错误", diagnostic)
        }
    }

    private fun findHttpStatus(cause: Throwable?): Int? {
        var current = cause
        val seen = mutableSetOf<Throwable>()
        while (current != null && seen.add(current)) {
            if (current is HttpDataSource.InvalidResponseCodeException) return current.responseCode
            current = current.cause
        }
        return null
    }
}
