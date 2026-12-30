package dev.biliglass.feature.video.player

import android.app.Activity
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Paint
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import dev.biliglass.data.danmaku.DanmakuItem
import dev.biliglass.data.danmaku.DanmakuSendRequest
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.playback.AudioNormalizationMode
import dev.biliglass.data.playback.PlaybackLanguagePolicy
import dev.biliglass.data.playback.PlaybackRepeatMode
import dev.biliglass.data.playback.SkipSegment
import dev.biliglass.data.playback.SubtitleImportStore
import dev.biliglass.data.playback.SubtitleTrack
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSlider
import dev.biliglass.designsystem.components.GlassTextField
import dev.biliglass.designsystem.glass.DarkMediaGlassTheme
import dev.biliglass.designsystem.glass.darkMediaGlassSurface
import dev.biliglass.designsystem.glass.liquidGlassSurface
import dev.biliglass.designsystem.glass.mediaChromeColors
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.cast.CastSheet
import dev.biliglass.feature.video.DanmakuCanvas
import dev.biliglass.feature.video.DanmakuHitTester
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.playback.PlaybackService
import dev.biliglass.playback.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class PlayerPanel {
    None,
    More,
    Timeline,
    Tools,
    Advanced,
    Captions,
    Speed,
    Quality,
    Audio,
    Subtitles,
    Effects,
    Timer,
    Loop,
}

internal class PlayerOverlayController(
    initialLocalSubtitles: List<SubtitleTrack>,
    internal val onPickSubtitle: () -> Unit,
    internal val onDeleteLocalSubtitle: (SubtitleTrack) -> Unit,
) {
    private var parentPanel by mutableStateOf(PlayerPanel.None)
    val canGoBack: Boolean get() = parentPanel != PlayerPanel.None

    fun openSetting(target: PlayerPanel) {
        parentPanel = activePanel
        activePanel = target
    }

    fun backFromSetting() {
        activePanel = parentPanel
        parentPanel = if (activePanel == PlayerPanel.Captions) PlayerPanel.More else PlayerPanel.None
    }

    var activePanel by mutableStateOf(PlayerPanel.None)
    var showDanmakuSettings by mutableStateOf(false)
    var showSubtitleStyle by mutableStateOf(false)
    var showSendDanmaku by mutableStateOf(false)
    var resumeAfterSend by mutableStateOf(false)
    var sendBlockedNotice by mutableStateOf(false)
    var danmakuDraft by mutableStateOf("")
    var danmakuMode by mutableStateOf(1)
    var danmakuColor by mutableStateOf(0xFFFFFF)
    var danmakuFontSize by mutableStateOf(25)
    var danmakuPool by mutableStateOf(0)
    var danmakuColorful by mutableStateOf(false)
    var danmakuCheckboxType by mutableStateOf<Int?>(null)
    var danmakuAdvancedParams by mutableStateOf("")
    var danmakuClientOrderId by mutableStateOf(UUID.randomUUID().toString())
    var localSubtitles by mutableStateOf(initialLocalSubtitles)
    var subtitleImportMessage by mutableStateOf<String?>(null)

    fun togglePanel(target: PlayerPanel) {
        parentPanel = PlayerPanel.None
        activePanel = if (activePanel == target) PlayerPanel.None else target
    }

    fun closePanel() {
        parentPanel = PlayerPanel.None
        activePanel = PlayerPanel.None
    }

    fun openSendDanmaku(state: VideoDetailUiState, viewModel: VideoDetailViewModel) {
        if (state.danmakuClosedByOwner) {
            sendBlockedNotice = true
            return
        }
        val isPlaying = state.playback.isPlaying || state.playback.state == PlaybackState.Playing
        viewModel.clearDanmakuActionMessage()
        danmakuClientOrderId = UUID.randomUUID().toString()
        resumeAfterSend = isPlaying
        if (isPlaying) viewModel.togglePlay()
        showSendDanmaku = true
    }
}

@Composable
internal fun rememberPlayerOverlayController(
    viewModel: VideoDetailViewModel,
    state: VideoDetailUiState,
): PlayerOverlayController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val subtitleImportStore = remember(context) { SubtitleImportStore.create(context) }
    val currentState = rememberUpdatedState(state)
    lateinit var controller: PlayerOverlayController
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val fileName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "subtitle.srt"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val bytes = runCatching {
                    resolver.openInputStream(uri)?.use { stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > SubtitleImportStore.MAX_IMPORT_BYTES) return@use null
                            output.write(buffer, 0, read)
                        }
                        output.toByteArray()
                    }
                }.getOrNull()
                if (bytes == null) null else subtitleImportStore.importBytes(fileName, bytes)
            }
            when (result) {
                null -> controller.subtitleImportMessage = "字幕文件过大或无法读取"
                is ApiResult.Success -> {
                    controller.localSubtitles = subtitleImportStore.listLocal()
                    controller.subtitleImportMessage = "已导入本地字幕：${result.value.lanDoc ?: fileName}"
                    viewModel.selectSubtitle(result.value)
                }
                is ApiResult.Failure -> controller.subtitleImportMessage = result.error.message.ifBlank { "字幕导入失败" }
            }
        }
    }
    val currentViewModel = rememberUpdatedState(viewModel)
    controller = remember(viewModel, subtitleImportStore) {
        PlayerOverlayController(
            initialLocalSubtitles = subtitleImportStore.listLocal(),
            onPickSubtitle = { subtitlePicker.launch(arrayOf("*/*")) },
            onDeleteLocalSubtitle = { track ->
                if (subtitleImportStore.delete(track)) {
                    controller.localSubtitles = subtitleImportStore.listLocal()
                    controller.subtitleImportMessage = "已删除本地字幕"
                    if (currentState.value.selectedSubtitle?.localPath == track.localPath) {
                        currentViewModel.value.selectSubtitle(null)
                    }
                }
            },
        )
    }
    LaunchedEffect(state.locked) {
        if (state.locked) controller.closePanel()
    }
    return controller
}

@Composable
internal fun PlayerSurfaceSection(
    viewModel: VideoDetailViewModel,
    state: VideoDetailUiState,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit,
    inPip: Boolean,
    modifier: Modifier = Modifier,
    overlayController: PlayerOverlayController = rememberPlayerOverlayController(viewModel, state),
    onSelectPlaybackLanguage: ((String) -> Unit)? = null,
    onSendDanmakuRequest: ((DanmakuSendRequest) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val clipboard = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }
    val thumbnailProvider = remember(context) { AndroidSeekPreviewThumbnailProvider(context) }
    var previewThumbnail by remember { mutableStateOf<SeekPreviewThumbnail?>(null) }
    val density = LocalDensity.current
    val colors = ExtendedTheme.colors
    val mediaColors = remember(colors) { mediaChromeColors(colors) }
    val isPlaying = state.playback.isPlaying || state.playback.state == PlaybackState.Playing
    val durationMs = state.timelineDurationMs
    val positionMs = state.playback.positionMs.coerceAtLeast(0L)
    val hasError = state.playbackError != null || state.playback.state == PlaybackState.Error
    val isLoading = state.loadingPlayback || state.playback.state == PlaybackState.Opening
    var dragPreview by remember { mutableStateOf<Long?>(null) }
    var seekFeedback by remember(state.playback.cid) { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(seekFeedback) {
        if (seekFeedback != null) { delay(800); seekFeedback = null }
    }
    var preciseSeek by remember { mutableStateOf(false) }
    var timelineOpen by remember(state.playback.cid, inPip) { mutableStateOf(false) }
    var timelineInitialSection by remember(state.playback.cid, inPip) { mutableStateOf("时间轴") }
    val openTimeline: (String) -> Unit = { section ->
        timelineInitialSection = section
        timelineOpen = true
    }
    var zoom by remember(state.playback.cid, state.playbackPreferences.pinchZoom) { mutableStateOf(1f) }
    var pan by remember(state.playback.cid, state.playbackPreferences.pinchZoom) { mutableStateOf(Offset.Zero) }
    var muted by remember(viewModel) { mutableStateOf(viewModel.engine.muted) }
    val toggleMute: () -> Unit = {
        muted = !muted
        viewModel.engine.muted = muted
    }
    val showControls = state.controlsVisible || isLoading || hasError || dragPreview != null
    var cancelDragRequested by remember { mutableStateOf(false) }
    var verticalHint by remember { mutableStateOf<String?>(null) }
    var pressActive by remember { mutableStateOf(false) }
    var pressMoved by remember { mutableStateOf(false) }
    var longPressActive by remember { mutableStateOf(false) }
    val currentState = rememberUpdatedState(state)
    val currentDuration = rememberUpdatedState(durationMs)
    val currentToggleFullscreen = rememberUpdatedState(onToggleFullscreen)
    var mouseTap by remember(state.playback.cid, state.locked, inPip, overlayController.activePanel) {
        mutableStateOf<Pair<Long, Offset>?>(null)
    }
    LaunchedEffect(mouseTap) {
        val tap = mouseTap ?: return@LaunchedEffect
        delay(300L)
        if (tap == mouseTap) {
            mouseTap = null
            viewModel.togglePlay()
        }
    }
    val aspectRatioMode = VideoAspectRatioMode.fromKey(state.playbackPreferences.videoAspectRatio)
    val pageAspect = state.detail?.pages?.getOrNull(state.selectedPageIndex)?.let {
        PlayerAspectRatioPolicy.dimensionAspect(it.width, it.height)
    }
    val videoAspect = PlayerAspectRatioPolicy.videoAspect(
        state.currentPlayable,
        state.playback.videoAspect,
        pageAspect,
    )
    var rotation by remember(state.playback.cid) { mutableStateOf(0) }

    LaunchedEffect(dragPreview != null, state.currentPlayable, state.playbackPreferences.showSeekPreview) {
        previewThumbnail = null
        if (dragPreview == null || !state.playbackPreferences.showSeekPreview) return@LaunchedEffect
        delay(90)
        // Conflate incoming positions without starving an in-flight network sprite fetch.
        snapshotFlow { dragPreview }.conflate().collect { target ->
            if (target != null) {
                previewThumbnail = thumbnailProvider.load(state.currentPlayable, target, state.detail?.bvid)
                delay(70)
            }
        }
    }

    LaunchedEffect(overlayController.sendBlockedNotice) {
        if (overlayController.sendBlockedNotice) {
            delay(2_500L)
            overlayController.sendBlockedNotice = false
        }
    }

    val timeout = state.playbackPreferences.controlsTimeoutSeconds
    LaunchedEffect(isPlaying, state.controlsVisible, dragPreview, state.locked, isLoading, hasError, timeout, overlayController.activePanel, timelineOpen) {
        if (isPlaying && state.controlsVisible && dragPreview == null && !isLoading && !hasError &&
            overlayController.activePanel == PlayerPanel.None && !timelineOpen && timeout > 0) {
            delay(timeout * 1_000L)
            viewModel.setControlsVisible(false)
        }
    }
    LaunchedEffect(isPlaying, state.locked) {
        if (!isPlaying || state.locked) viewModel.setControlsVisible(true)
    }
    LaunchedEffect(pressActive, pressMoved, state.locked, isPlaying) {
        if (pressActive && !pressMoved && !state.locked && isPlaying) {
            delay(state.playbackPreferences.longPressDelayMs.toLong())
            if (pressActive && !pressMoved && !longPressActive && isPlaying) {
                longPressActive = true
                viewModel.beginTemporarySpeed()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (longPressActive) viewModel.endTemporarySpeed()
        }
    }

    val interaction = LocalPlayerInteraction.current?.takeIf {
        state.currentPlayable?.localManifestId == null && (state.detail?.aid ?: 0L) > 0L
    }
    BoxWithConstraints(
        modifier = modifier.clipToBounds()
            .videoShortcuts(viewModel, state, overlayController, activity, audioManager,
                !inPip && !timelineOpen && overlayController.activePanel == PlayerPanel.None &&
                    !overlayController.showSendDanmaku && !overlayController.showDanmakuSettings, toggleMute,
                onCoin = interaction?.let { it::openCoinPanel },
                onFavorite = interaction?.let { it::openFavoritePanel },
                onViewLater = interaction?.let { it::toggleLater },
                onRelationMenu = interaction?.let { it::openMoreMenu },
                onTriple = interaction?.let { it::toggleTriple },
                onLike = interaction?.let { it::toggleLike },
            )
            .background(Color.Black)
            .testTag("player_section"),
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val activeTrack = state.currentPlayable?.videoTracks?.let { tracks ->
            tracks.firstOrNull { it.stableId == state.playback.videoTrackId } ?: tracks.firstOrNull()
        }
        val sideways = !inPip && rotation % 180 != 0
        val frame = PlayerAspectRatioPolicy.resolve(
            mode = if (inPip) VideoAspectRatioMode.Fit else aspectRatioMode,
            containerWidthPx = (if (sideways) heightPx else widthPx).toInt().coerceAtLeast(1),
            containerHeightPx = (if (sideways) widthPx else heightPx).toInt().coerceAtLeast(1),
            videoAspect = videoAspect,
            sourceWidth = activeTrack?.width,
            sourceHeight = activeTrack?.height,
        )
        val surfaceWidth = with(density) { frame.widthPx.toDp() }
        val surfaceHeight = with(density) { frame.heightPx.toDp() }
        val useStackedControls = state.isFullscreen || maxWidth < 320.dp
        val keepScreenOn = state.playback.isPlaying || state.playback.playWhenReady
        AndroidView(
            modifier = Modifier
                .requiredSize(surfaceWidth, surfaceHeight)
                .graphicsLayer {
                    rotationZ = if (inPip) 0f else rotation.toFloat()
                    val factor = if (inPip) 1f else zoom
                    scaleX = if (state.playbackPreferences.mirrorHorizontal) -factor else factor
                    scaleY = if (state.playbackPreferences.mirrorVertical) -factor else factor
                    translationX = if (inPip) 0f else pan.x
                    translationY = if (inPip) 0f else pan.y
                }
                .align(Alignment.Center)
                .testTag("player_surface"),
            factory = { ctx ->
                SurfaceView(ctx).also { view ->
                    view.setZOrderMediaOverlay(false)
                    viewModel.attachVideoSurface(view)
                }
            },
            update = { view -> view.keepScreenOn = keepScreenOn },
            onRelease = { view -> view.keepScreenOn = false },
        )
        DisposableEffect(Unit) {
            onDispose { viewModel.attachVideoSurface(null) }
        }
        if (inPip) return@BoxWithConstraints
        if (state.audioOnly) {
            // A disabled video renderer can leave its last frame on the SurfaceView.
            Box(Modifier.fillMaxSize().background(Color.Black))
            coil3.compose.AsyncImage(
                model = state.detail?.pic, contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.42f },
            )
            if (!showControls && !isLoading) {
                Text(
                    text = "正在听视频 · 仅播放音频",
                    color = Color.White,
                    style = TextStyles.footnote,
                    modifier = Modifier.align(Alignment.Center)
                        .clip(Corners.full)
                        .background(Color.Black.copy(alpha = .62f))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        } else if (state.danmakuEnabled) {
            DanmakuCanvas(
                items = state.danmaku,
                isPlaying = isPlaying,
                mediaPositionMs = positionMs,
                positionProvider = { viewModel.engine.livePositionMs() },
                layout = state.danmakuSettings.layout(state.isFullscreen),
                onMetrics = viewModel::onDanmakuMetrics,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = if (showControls && !state.locked) .28f else 1f
                },
            )
        }
        SubtitleOverlay(
            cues = state.subtitleCues,
            translatedCues = state.translatedCues,
            style = state.subtitleStyle,
            isFullscreen = state.isFullscreen,
            isPlaying = isPlaying,
            mediaPositionMs = positionMs,
            positionProvider = { viewModel.engine.livePositionMs() },
            onOffsetChange = { x, y -> viewModel.updateSubtitleStyle { it.copy(offsetX = x, offsetY = y) } },
            onDragEnd = viewModel::commitSubtitlePosition,
            modifier = Modifier.fillMaxSize(),
        )

        if (!state.locked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.locked, widthPx, heightPx) {
                        val touchSlop = viewConfiguration.touchSlop
                        var previousTapAt = 0L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (down.isConsumed) return@awaitEachGesture
                            val mouse = down.type == androidx.compose.ui.input.pointer.PointerType.Mouse
                            pressActive = !mouse
                            pressMoved = false
                            longPressActive = false
                            cancelDragRequested = false
                            val gesture = PlayerGestureController(
                                doubleTapSeekMs = currentState.value.playbackPreferences.seekStepSeconds * 1000L,
                                doubleTapSeekEnabled = currentState.value.playbackPreferences.doubleTapSeek && currentState.value.playbackPreferences.gestureSeek,
                            )
                            val startState = currentState.value
                            val startPosition = startState.playback.positionMs.coerceAtLeast(0L)
                            val duration = currentDuration.value
                            var mode = 0 // undecided, drag, long-press
                            var axis: GestureDragAxis? = null
                            var total = androidx.compose.ui.geometry.Offset.Zero
                            var seekPreview: Long? = null
                            var pendingFullscreen: Boolean? = null
                            var cancelGesture = false
                            val brightnessStart = currentBrightness(activity)
                            val volumeMax = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
                            val volumeStart = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                            val subtitleStyleStart = startState.subtitleStyle
                            val subtitleActive = startState.subtitleCues.any { startPosition in it.startMs until it.endMs }
                            val draggingSubtitle = subtitleActive && SubtitleGesturePolicy.isWithinSubtitleBand(
                                touchX = down.position.x,
                                touchY = down.position.y,
                                widthPx = widthPx,
                                heightPx = heightPx,
                                style = subtitleStyleStart,
                                isFullscreen = startState.isFullscreen,
                                density = density.density,
                            )
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (startState.playbackPreferences.pinchZoom && event.changes.count { it.pressed } >= 2) {
                                        mode = 3
                                        pressMoved = true
                                        cancelGesture = true
                                        dragPreview = null
                                        val scale = (zoom * event.calculateZoom()).coerceIn(.75f, 4f)
                                        val limitX = ((frame.widthPx * scale - widthPx) / 2f).coerceAtLeast(0f)
                                        val limitY = ((frame.heightPx * scale - heightPx) / 2f).coerceAtLeast(0f)
                                        val offset = pan + event.calculatePan()
                                        pan = Offset(offset.x.coerceIn(-limitX, limitX), offset.y.coerceIn(-limitY, limitY))
                                        zoom = scale
                                        verticalHint = "缩放 ${(zoom * 100).roundToInt()}%"
                                        event.changes.forEach { it.consume() }
                                        continue
                                    }
                                    if (mode == 3) {
                                        if (abs(zoom - 1f) < .06f) {
                                            zoom = 1f
                                            pan = Offset.Zero
                                        }
                                        verticalHint = null
                                        viewModel.setControlsVisible(true)
                                        break
                                    }
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (longPressActive && mode == 0) mode = 2
                                    if (!change.pressed) break
                                    if (change.isConsumed && mode == 0) {
                                        cancelGesture = true
                                        break
                                    }
                                    val delta = change.positionChange()
                                    total += delta
                                    if (mode == 0 && total.getDistance() > touchSlop) {
                                        pressMoved = true
                                        axis = if (draggingSubtitle) GestureDragAxis.Vertical else dominantDragAxis(total.x, total.y)
                                        if (axis == null) continue
                                        mode = 1
                                        if (axis == GestureDragAxis.Horizontal && !draggingSubtitle) viewModel.setControlsVisible(true)
                                    }
                                    if (mode == 1) {
                                        change.consume()
                                        if (draggingSubtitle) {
                                            val nextX = (subtitleStyleStart.offsetX + total.x / widthPx.coerceAtLeast(1f)).coerceIn(-0.45f, 0.45f)
                                            val nextY = (subtitleStyleStart.offsetY + total.y / heightPx.coerceAtLeast(1f)).coerceIn(-0.45f, 0.45f)
                                            viewModel.dragSubtitle(nextX, nextY)
                                            verticalHint = "调整字幕位置"
                                        } else {
                                            when (axis) {
                                                GestureDragAxis.Horizontal -> {
                                                    if (duration > 0L && startState.playbackPreferences.gestureSeek) {
                                                        cancelDragRequested = cancelScrubAt(change.position.x, change.position.y, widthPx, heightPx)
                                                        verticalHint = if (cancelDragRequested) "松开取消进度调整" else null
                                                        if (cancelDragRequested) {
                                                            dragPreview = null
                                                            continue
                                                        }
                                                        val prefs = startState.playbackPreferences
                                                        seekPreview = dragTarget(startPosition, duration, total.x / widthPx.coerceAtLeast(1f),
                                                            prefs.relativeSlide, prefs.slidePercent, prefs.slideSeconds)
                                                        dragPreview = seekPreview
                                                    }
                                                }
                                                GestureDragAxis.Vertical -> {
                                                    val fraction = (-total.y / heightPx.coerceAtLeast(1f)).coerceIn(-1f, 1f)
                                                    val region = verticalGestureRegion(down.position.x, widthPx,
                                                        down.type == androidx.compose.ui.input.pointer.PointerType.Mouse)
                                                    val prefs = startState.playbackPreferences
                                                    if (region == VerticalGestureRegion.Fullscreen) {
                                                        pendingFullscreen = fullscreenGestureTarget(total.y, heightPx,
                                                            startState.isFullscreen, prefs.gestureReverse)
                                                        verticalHint = when (pendingFullscreen) {
                                                            true -> "松手进入全屏"
                                                            false -> "松手退出全屏"
                                                            null -> null
                                                        }
                                                    } else if (region == VerticalGestureRegion.Brightness && prefs.gestureBrightness) {
                                                        val target = (brightnessStart + fraction).coerceIn(0.01f, 1f)
                                                        applyBrightness(activity, target)
                                                        verticalHint = "亮度 ${(target * 100).toInt()}%"
                                                    } else if (region == VerticalGestureRegion.Volume && prefs.gestureVolume) {
                                                        val target = (volumeStart + fraction * volumeMax).coerceIn(0f, volumeMax.toFloat())
                                                        audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, target.toInt(), 0)
                                                        verticalHint = "音量 ${(target / volumeMax * 100).toInt()}%"
                                                    }
                                                }
                                                null -> Unit
                                            }
                                        }
                                    } else if (mode == 2) {
                                        change.consume()
                                    }
                                }
                            } finally {
                                pressActive = false
                                if (longPressActive || mode == 2) {
                                    longPressActive = false
                                    viewModel.endTemporarySpeed()
                                }
                            }
                            if (mode == 1) {
                                if (draggingSubtitle) viewModel.commitSubtitlePosition()
                                val targetSeek = seekPreview
                                if (axis == GestureDragAxis.Horizontal && !cancelGesture && !cancelDragRequested && targetSeek != null) {
                                    viewModel.seekTo(targetSeek)
                                }
                                if (axis == GestureDragAxis.Vertical && !cancelGesture && !cancelDragRequested) {
                                    val target = pendingFullscreen
                                    if (target != null && target != startState.isFullscreen) {
                                        currentToggleFullscreen.value()
                                    }
                                }
                                dragPreview = null
                                cancelDragRequested = false
                                verticalHint = null
                            } else if (mode == 0 && !cancelGesture && !pressMoved) {
                                val current = currentState.value
                                if (mouse) {
                                    val now = SystemClock.uptimeMillis()
                                    val first = mouseTap
                                    if (first != null && now - first.first <= 300 &&
                                        (down.position - first.second).getDistance() <= touchSlop * 2) {
                                        mouseTap = null
                                        currentToggleFullscreen.value()
                                    } else {
                                        mouseTap = now to down.position
                                    }
                                    return@awaitEachGesture
                                }
                                val danmakuHit = if (current.danmakuEnabled && current.danmaku.isNotEmpty()) {
                                    val layout = current.danmakuSettings.layout(current.isFullscreen)
                                    val textSizePx = with(density) { layout.fontSizeSp.sp.toPx() }
                                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textSizePx }
                                    val rendered = DanmakuHitTester.render(
                                        items = current.danmaku.take(layout.maxOnScreen),
                                        positionMs = viewModel.engine.livePositionMs(),
                                        viewportWidthPx = widthPx,
                                        viewportHeightPx = heightPx,
                                        layout = layout,
                                        measureWidth = { paint.measureText(it) },
                                        textHeightPx = textSizePx * 1.2f,
                                    )
                                    DanmakuHitTester.hit(rendered, down.position.x, down.position.y)
                                } else {
                                    null
                                }
                                if (danmakuHit != null && current.controlsVisible && SystemClock.uptimeMillis() - previousTapAt > 350L) {
                                    viewModel.onDanmakuSelected(danmakuHit)
                                    previousTapAt = 0L
                                } else {
                                    val now = SystemClock.uptimeMillis()
                                    if (now - previousTapAt <= 350L) {
                                        when (val action = gesture.onDoubleTap(down.position.x, widthPx, current.playback.isPlaying)) {
                                            is GestureAction.SeekBy -> {
                                                if (current.playbackPreferences.gestureSeek) {
                                                    val target = (startPosition + action.deltaMs).coerceIn(0L, duration.coerceAtLeast(0L))
                                                    seekFeedback = (target - startPosition) to now
                                                    viewModel.seekToAndPlay(target)
                                                }
                                                viewModel.setControlsVisible(true)
                                            }
                                            is GestureAction.TogglePlay -> viewModel.togglePlay()
                                            else -> viewModel.setControlsVisible(true)
                                        }
                                        previousTapAt = 0L
                                    } else {
                                        previousTapAt = now
                                        viewModel.setControlsVisible(!current.controlsVisible)
                                    }
                                }
                            }
                        }
                    },
            )
        }

        if (state.locked) {
            Box(Modifier.fillMaxSize().clickable { viewModel.setControlsVisible(!state.controlsVisible) })
            if (state.controlsVisible || !isPlaying) {
                TransportAction("解锁", TransportGlyph.unlock,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp)
                        .background(Color.Black.copy(alpha = .5f), CircleShape)) { viewModel.setLocked(false) }
            }
        }

        val chapterMarks = rememberChapterMarks(state)
        val marks = rememberTimeline(state, chapterMarks)
        val hasChapters = chapterMarks.isNotEmpty()
        val hasMenu = durationMs > 0L || marks.isNotEmpty() || (state.detail?.pages?.size ?: 0) > 1 ||
            (state.externalQueueActive && state.queueItems.size > 1)
        val wide = maxWidth >= 560.dp
        val allowSend = maxWidth >= 390.dp && !(maxWidth >= 790.dp && state.isFullscreen && state.playbackPreferences.bottomControls.isEmpty())
        val subtitleInBar = BottomControl.Subtitle in bottomControls(state.playbackPreferences.bottomControls, state.isFullscreen && maxWidth >= 640.dp)
        val tiny = maxWidth < 345.dp
        val tall = maxHeight >= 280.dp
        val compactTimeline = maxHeight < 222.dp
        val persistent = state.playbackPreferences.run {
            persistentProgress && when (progressVisibility) {
                "fullscreen" -> state.isFullscreen
                "inline" -> !state.isFullscreen
                else -> true
            }
        }
        val chrome = showControls && !state.locked && !timelineOpen && !state.temporarySpeedActive
        if (chrome) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .8f), Color.Transparent)))
                    .padding(start = if (wide) 12.dp else 2.dp, end = if (wide) 12.dp else 2.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransportAction("返回", BiliIcons.ArrowBack, onClick = onBack)
                if (state.isFullscreen && wide) {
                    Text(state.detail?.title.orEmpty(), color = Color.White, fontSize = 15.sp, maxLines = 1,
                        fontWeight = FontWeight.Medium, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                    if (state.playbackPreferences.showPlayerClock) PlayerClock()
                    if (state.playbackPreferences.showBatteryLevel) BatteryLevelBadge(Modifier.padding(horizontal = 10.dp))
                } else Spacer(Modifier.weight(1f))
                if (!tiny || muted || !hasMenu) {
                    TransportAction(if (muted) "取消静音" else "静音",
                        if (muted) TransportGlyph.muted else TransportGlyph.volume, active = muted, onClick = toggleMute)
                }
                if (!tiny || zoom == 1f) {
                    TransportAction("投屏", PlayerActionIcons.Cast) { viewModel.requestCast() }
                }
                if (state.audioOnly) {
                    TransportAction("恢复画面", TransportGlyph.pip, active = true) { viewModel.toggleAudioOnly() }
                } else if (!tiny && activity != null && PictureInPictureController.isSupported(activity)) {
                    TransportAction("画中画", TransportGlyph.pip) { PictureInPictureController.enter(activity, videoAspect) }
                }
                if (state.subtitleTracks.isNotEmpty() && !tiny && !subtitleInBar) {
                    TransportAction(
                        "字幕",
                        PlayerActionIcons.Subtitles,
                        active = state.selectedSubtitle != null && state.subtitleStyle.enabled,
                    ) {
                        overlayController.togglePanel(PlayerPanel.Subtitles)
                    }
                }
                if (allowSend) {
                    TransportAction("发弹幕", BiliIcons.Edit) { overlayController.openSendDanmaku(state, viewModel) }
                }
                TransportAction("更多", BiliIcons.MoreVert) { overlayController.togglePanel(PlayerPanel.More) }
            }
            if (state.isFullscreen) {
                TransportAction("锁定屏幕", PlayerActionIcons.Lock,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp)
                        .background(Color.Black.copy(alpha = .36f), CircleShape)) { viewModel.setLocked(true) }
            }
            if (zoom != 1f) {
                TransportAction("还原画面", text = "还原", modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(end = 10.dp).background(Color.Black.copy(alpha = .5f), Corners.full)) {
                    zoom = 1f
                    pan = Offset.Zero
                }
            }
        }

        if (state.danmakuError != null && state.danmakuEnabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 64.dp, end = 8.dp)
                    .clip(Corners.full)
                    .background(Color.Black.copy(alpha = 0.7f))
                    .clickable(role = Role.Button) { viewModel.retryDanmaku() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text("弹幕加载失败 · 重试", style = TextStyles.footnote, color = Color.White)
            }
        }
        if (overlayController.sendBlockedNotice) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 108.dp, end = 8.dp)
                    .clip(Corners.md)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text("UP 主已关闭该视频的弹幕", style = TextStyles.footnote, color = Color.White)
            }
        }

        when {
            isLoading -> if (state.audioOnly) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                    )
                    Text(
                        text = "正在听视频 · 仅播放音频",
                        color = Color.White,
                        style = TextStyles.footnote,
                        modifier = Modifier.clip(Corners.full)
                            .background(Color.Black.copy(alpha = .62f))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            } else CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(34.dp),
                color = Color.White,
                strokeWidth = 2.5.dp,
            )
            hasError -> Column(
                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = state.playbackError ?: state.playback.error?.message ?: "播放失败",
                    style = TextStyles.caption,
                    color = Color.White,
                )
                Spacer(Modifier.height(8.dp))
                GlassButton(text = "重试播放", onClick = { viewModel.retryPlayback() })
            }
            chrome && dragPreview == null && verticalHint == null && !state.interactionPromptVisible ->
                CenterTransport(state, viewModel, Modifier.align(Alignment.Center)
                    .padding(bottom = if (compactTimeline) 46.dp else if (!tall) 48.dp else 0.dp),
                    compact = compactTimeline)
        }

        seekFeedback?.first?.takeIf { it != 0L && !state.locked && dragPreview == null }?.let { delta ->
            Text(
                (if (delta > 0) "快进 " else "后退 ") + "${abs(delta) / 1000} 秒",
                color = Color.White, style = TextStyles.caption,
                modifier = Modifier.align(if (delta > 0) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 16.dp).clip(Corners.full).background(Color.Black.copy(.7f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        dragPreview?.let { previewMs ->
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(Corners.md)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                previewThumbnail?.let { preview ->
                    if (preview.bitmap != null) {
                        Image(
                            bitmap = preview.bitmap.asImageBitmap(),
                            contentDescription = "拖动预览缩略图",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(96.dp, 54.dp).clip(Corners.sm),
                        )
                    } else {
                        preview.reason?.let { reason ->
                            Text(
                                text = reason,
                                style = TextStyles.footnote,
                                color = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.widthIn(max = 132.dp),
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f, fill = false)) {
                    Text(formatTime(previewMs), style = TextStyles.label, color = Color.White)
                    val chapter = chapterMarks.lastOrNull { it.position <= previewMs }?.title
                    val note = if (preciseSeek) "精细定位" else chapter ?: "上滑精细定位"
                    Text(note, color = Color.White.copy(alpha = .76f), style = TextStyles.footnote,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .clickable(role = Role.Button) { cancelDragRequested = true; dragPreview = null }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", style = TextStyles.caption, color = mediaColors.accent)
                }
            }
        }
        verticalHint?.let { hint ->
            Text(
                text = hint,
                style = TextStyles.caption,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(Corners.full)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        if (state.temporarySpeedActive) {
            Text(
                text = "${"%.1f".format(state.playbackSpeed)}x 倍速中 · 松手恢复",
                style = TextStyles.caption,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp)
                    .clip(Corners.full)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        if (chrome || dragPreview != null) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .52f), Color.Black.copy(alpha = .86f))))
                    .padding(horizontal = if (wide) 20.dp else 8.dp)
                    .padding(top = if (tall) 22.dp else 8.dp, bottom = if (tall) 2.dp else 0.dp),
            ) {
                PlayerTimeline(state, marks, dragPreview, true, onPreview = {
                    dragPreview = it
                    viewModel.setControlsVisible(true)
                }, onSeek = viewModel::seekTo, modifier = Modifier.padding(horizontal = 8.dp),
                    onPrecision = { preciseSeek = it }, compact = compactTimeline)
                BottomTransport(
                    state, viewModel, overlayController, dragPreview ?: positionMs, hasChapters,
                    openTimeline, onToggleFullscreen,
                    rotateScreen = { activity?.let { PictureInPictureController.toggleOrientation(it) } },
                    rotateVideo = { delta -> rotation = if (delta == 0) 0 else (rotation + delta + 360) % 360 },
                )
            }
        } else if (persistent && !state.locked && !timelineOpen) {
            PlayerTimeline(
                state, marks, null, false, {}, viewModel::seekTo,
                Modifier.align(Alignment.BottomCenter),
            )
        }

        state.skipMessage?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = if (useStackedControls) 122.dp else 74.dp)
                    .clip(Corners.full)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable { viewModel.clearSkipMessage() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(message, style = TextStyles.footnote, color = Color.White)
            }
        }
        state.skipPrompt?.let { segment ->
            SkipPromptBar(
                segment = segment,
                onSkip = viewModel::acceptSkipPrompt,
                onDismiss = viewModel::dismissSkipPrompt,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (useStackedControls) 124.dp else 76.dp),
            )
        }
        if (state.interactionPromptVisible) {
            val question = state.interactionInfo?.questions?.firstOrNull { it.choices.isNotEmpty() }
            if (question != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (useStackedControls) 124.dp else 76.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(Corners.md)
                        .background(Color.Black.copy(alpha = 0.84f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = question.question.ifBlank { "选择接下来的剧情" },
                        style = TextStyles.nameCompact,
                        color = Color.White,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        question.choices.forEach { choice ->
                            val label = choice.option.ifBlank { "选项" }
                            GlassChip(
                                text = if (choice.isUnavailable) "$label（不可用）" else label,
                                selected = false,
                                onClick = if (choice.isUnavailable) null else {
                                    { viewModel.selectInteractionChoice(choice) }
                                },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.interactionCanGoBack) {
                            GlassButton(
                                text = "返回上一节点",
                                onClick = viewModel::interactionGoBack,
                                prominent = false,
                            )
                        }
                        GlassButton(
                            text = "重新播放",
                            onClick = viewModel::dismissInteractionPrompt,
                            prominent = false,
                        )
                    }
                }
            }
        }
        state.captureStatus?.let { status ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp)
                    .clip(Corners.md)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable {
                        if (state.captureBusy) viewModel.cancelCapture() else viewModel.clearCaptureMessage()
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    if (state.captureBusy) "$status（点击取消）" else status,
                    style = TextStyles.footnote,
                    color = Color.White,
                )
            }
        }
        state.downloadMessage?.let { status ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 92.dp)
                    .clip(Corners.md)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable { viewModel.clearDownloadMessage() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(status, style = TextStyles.footnote, color = Color.White)
            }
        }
        state.castMessage?.let { status ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 128.dp)
                    .clip(Corners.md)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable { viewModel.clearCastMessage() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(status, style = TextStyles.footnote, color = Color.White)
            }
        }

        if (timelineOpen) TimelineMenu(
            state = state,
            chapters = chapterMarks,
            marks = marks,
            vm = viewModel,
            initialSection = timelineInitialSection,
        ) { timelineOpen = false }
        if (state.isFullscreen && overlayController.activePanel != PlayerPanel.None && !state.locked) {
            androidx.activity.compose.BackHandler { overlayController.closePanel() }
            PlayerFullscreenPanelDrawer(
                controller = overlayController,
                state = state,
                viewModel = viewModel,
                onSelectPlaybackLanguage = onSelectPlaybackLanguage,
            )
        }
    }

    if (inPip) return
    if (overlayController.showDanmakuSettings) {
        DanmakuSettingsDialog(
            settings = state.danmakuSettings,
            isFullscreen = state.isFullscreen,
            onUpdate = viewModel::updateDanmakuSettings,
            onDismiss = { overlayController.showDanmakuSettings = false },
        )
    }
    if (overlayController.showSubtitleStyle) {
        SubtitleStylePanel(
            style = state.subtitleStyle,
            isFullscreen = state.isFullscreen,
            translationAvailable = state.translationAvailable,
            targetLanguages = state.currentPlayable?.languages.orEmpty()
                .map { it.lang to (it.title?.takeIf(String::isNotBlank) ?: it.lang) }
                .distinctBy { it.first },
            onUpdate = viewModel::updateSubtitleStyle,
            onToggleTranslation = viewModel::toggleTranslation,
            onDismiss = { overlayController.showSubtitleStyle = false },
        )
    }
    if (overlayController.showSendDanmaku) {
        SendDanmakuDialog(
            inFlight = state.danmakuSendInFlight,
            status = state.danmakuActionMessage,
            draft = overlayController.danmakuDraft,
            mode = overlayController.danmakuMode,
            color = overlayController.danmakuColor,
            fontSize = overlayController.danmakuFontSize,
            pool = overlayController.danmakuPool,
            colorful = overlayController.danmakuColorful,
            checkboxType = overlayController.danmakuCheckboxType,
            advancedParams = overlayController.danmakuAdvancedParams,
            onDraftChange = { overlayController.danmakuDraft = it },
            onModeChange = { overlayController.danmakuMode = it },
            onColorChange = { overlayController.danmakuColor = it },
            onFontSizeChange = { overlayController.danmakuFontSize = it },
            onPoolChange = { overlayController.danmakuPool = it },
            onColorfulChange = { overlayController.danmakuColorful = it },
            onCheckboxTypeChange = { overlayController.danmakuCheckboxType = it },
            onAdvancedParamsChange = { overlayController.danmakuAdvancedParams = it },
            onSend = { message, mode, color, fontSize, pool, colorful, checkboxType, advancedParams ->
                val payload = if (mode == 7 && advancedParams.isNotBlank()) advancedParams.trim() else message
                val cid = state.playback.cid ?: state.danmakuCid ?: 0L
                val bvid = state.detail?.bvid.orEmpty()
                val request = DanmakuSendRequest(
                    bvid = bvid,
                    cid = cid,
                    message = payload,
                    progressMs = state.playback.positionMs.coerceAtLeast(0L),
                    mode = mode,
                    color = color,
                    fontSize = fontSize,
                    pool = pool,
                    colorful = colorful,
                    checkboxType = checkboxType,
                    advancedParams = advancedParams.trim().takeIf { it.isNotEmpty() },
                    clientOrderId = overlayController.danmakuClientOrderId,
                )
                if (onSendDanmakuRequest != null) {
                    onSendDanmakuRequest(request)
                } else {
                    viewModel.sendDanmaku(payload, mode, color)
                }
            },
            onDismiss = {
                overlayController.showSendDanmaku = false
                if (overlayController.resumeAfterSend) {
                    overlayController.resumeAfterSend = false
                    if (!currentState.value.playback.isPlaying) viewModel.togglePlay()
                }
            },
        )
    }
    state.danmakuSelected?.let { item ->
        DanmakuActionDialog(
            item = item,
            message = state.danmakuActionMessage,
            onCopy = {
                clipboard?.setPrimaryClip(ClipData.newPlainText("弹幕", item.content))
                viewModel.dismissDanmakuAction()
            },
            onLike = { viewModel.likeSelectedDanmaku(true) },
            onReport = viewModel::reportSelectedDanmaku,
            onBlock = viewModel::blockSelectedDanmaku,
            onDismiss = viewModel::dismissDanmakuAction,
        )
    }
    state.castResource?.let { resource ->
        Dialog(
            onDismissRequest = viewModel::dismissCastSheet,
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .liquidGlassSurface(shape = Corners.xl, color = ExtendedTheme.colors.sheet, elevation = 20.dp)
                    .padding(8.dp),
            ) {
                CastSheet(
                    resource = resource,
                    onDismiss = viewModel::dismissCastSheet,
                    onHandover = viewModel::onCastHandover,
                )
            }
        }
    }
}

@Composable
private fun SkipPromptBar(
    segment: SkipSegment,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(Corners.full)
            .background(Color.Black.copy(alpha = 0.82f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("跳过${segment.category}片段？", style = TextStyles.caption, color = Color.White)
        MediaControlButton(label = "跳过片段", text = "跳过", onClick = onSkip)
        MediaControlButton(label = "不跳过", text = "忽略", onClick = onDismiss)
    }
}

@Composable
internal fun PlayerPortraitPanelSheet(
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val panel = controller.activePanel
    if (panel == PlayerPanel.None || state.locked) return
    PlayerPortraitSettingsPanel(
        panel = panel,
        controller = controller,
        state = state,
        viewModel = viewModel,
        onSelectPlaybackLanguage = onSelectPlaybackLanguage,
        modifier = modifier,
    )
}

@Composable
private fun PlayerFullscreenPanelDrawer(
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
) {
    val panel = controller.activePanel
    if (panel == PlayerPanel.None || state.locked) return
    PlayerFullscreenSettingsDrawer(
        panel = panel,
        controller = controller,
        state = state,
        viewModel = viewModel,
        onSelectPlaybackLanguage = onSelectPlaybackLanguage,
    )
}

private fun formatSpeedNumber(speed: Float): String =
    if (abs(speed - speed.roundToInt()) < 0.01f) "${speed.roundToInt()}" else "%.2f".format(speed).trimEnd('0').trimEnd('.')

internal fun formatSpeedLabel(speed: Float): String =
    if (abs(speed - 1f) < 0.01f) "倍速" else "${formatSpeedNumber(speed)}x"

internal object PlayerActionIcons {
    val AudioTrack: ImageVector by lazy { PlayerPanelIcons.AudioTrack }
    val Subtitles: ImageVector by lazy {
        stroke(
            "Subtitles",
            "M6,5.8 L18,5.8 Q20,5.8 20,7.8 L20,16.2 Q20,18.2 18,18.2 L6,18.2 Q4,18.2 4,16.2 L4,7.8 Q4,5.8 6,5.8 Z " +
                "M7.2,12.4 Q9,12 10.8,12.4 M13.2,12.4 Q15,12 16.8,12.4 M7.2,15 Q10.4,14.6 13.6,15",
        )
    }
    val TextStyle: ImageVector by lazy { PlayerPanelIcons.TextStyle }
    val Lock: ImageVector by lazy { PlayerPanelIcons.Lock }
    val Camera: ImageVector by lazy { PlayerPanelIcons.Camera }
    val Gif: ImageVector by lazy { PlayerPanelIcons.Gif }
    val Download: ImageVector by lazy { PlayerPanelIcons.Download }
    val Cast: ImageVector by lazy { PlayerPanelIcons.Cast }
    val Equalizer: ImageVector by lazy { PlayerPanelIcons.Equalizer }
    val Timer: ImageVector by lazy { PlayerPanelIcons.Timer }
    val Repeat: ImageVector by lazy { PlayerPanelIcons.Repeat }
    val Headphones: ImageVector by lazy { PlayerPanelIcons.Headphones }
    val Stop: ImageVector by lazy { PlayerPanelIcons.Stop }

    private fun stroke(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}

@Composable
private fun DanmakuActionDialog(
    item: DanmakuItem,
    message: String?,
    onCopy: () -> Unit,
    onLike: () -> Unit,
    onReport: () -> Unit,
    onBlock: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassDialog(
        title = "弹幕操作",
        onDismiss = onDismiss,
        actions = {
            GlassButton(text = "关闭", onClick = onDismiss, prominent = false)
        },
    ) {
        Text(item.content, style = TextStyles.bodyCompact, color = colors.text)
        message?.let { Text(it, style = TextStyles.footnote, color = colors.accent) }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(text = "复制", onClick = onCopy)
            GlassButton(text = "点赞", onClick = onLike, prominent = false)
            GlassButton(text = "举报", onClick = onReport, prominent = false, destructive = true)
            GlassButton(text = "屏蔽", onClick = onBlock, prominent = false, destructive = true)
        }
    }
}

@Composable
private fun SendDanmakuDialog(
    inFlight: Boolean,
    status: String?,
    draft: String,
    mode: Int,
    color: Int,
    fontSize: Int,
    pool: Int,
    colorful: Boolean,
    checkboxType: Int?,
    advancedParams: String,
    onDraftChange: (String) -> Unit,
    onModeChange: (Int) -> Unit,
    onColorChange: (Int) -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onPoolChange: (Int) -> Unit,
    onColorfulChange: (Boolean) -> Unit,
    onCheckboxTypeChange: (Int?) -> Unit,
    onAdvancedParamsChange: (String) -> Unit,
    onSend: (String, Int, Int, Int, Int, Boolean, Int?, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    LaunchedEffect(status) {
        if (status == "弹幕已发送") {
            onDraftChange("")
            onDismiss()
        }
    }
    GlassDialog(
        title = "发送弹幕",
        onDismiss = onDismiss,
        actions = {
            GlassButton(text = "取消", onClick = onDismiss, prominent = false)
            GlassButton(
                text = if (inFlight) "发送中…" else "发弹幕",
                onClick = {
                    if (draft.isNotBlank() && !inFlight) {
                        onSend(draft, mode, color, fontSize, pool, colorful, checkboxType, advancedParams)
                    }
                },
                enabled = draft.isNotBlank() && !inFlight,
            )
        },
    ) {
            GlassTextField(
                value = draft,
                onValueChange = { onDraftChange(it.take(100)) },
                placeholder = "输入弹幕内容（最多 100 字）",
                modifier = Modifier.semantics { contentDescription = "弹幕内容" },
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassChip(text = "滚动", selected = mode == 1, onClick = { onModeChange(1) })
                GlassChip(text = "顶部", selected = mode == 5, onClick = { onModeChange(5) })
                GlassChip(text = "底部", selected = mode == 4, onClick = { onModeChange(4) })
                GlassChip(text = "逆向", selected = mode == 6, onClick = { onModeChange(6) })
                GlassChip(text = "高级", selected = mode == 7, onClick = { onModeChange(7) })
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(
                    0xFFFFFF to Color(0xFFFFFFFF),
                    0xFE0302 to Color(0xFFFE0302),
                    0xFF7204 to Color(0xFFFF7204),
                    0xFFFF00 to Color(0xFFFFD600),
                    0x00CD00 to Color(0xFF00CD00),
                    0x00A2FF to Color(0xFF00A2FF),
                    0x89D5FF to Color(0xFF89D5FF),
                    0xCC0273 to Color(0xFFCC0273),
                ).forEach { (value, swatch) ->
                    val selected = color == value
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(swatch, CircleShape)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) colors.accent else colors.divider,
                                shape = CircleShape,
                            )
                            .clickable { onColorChange(value) },
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("😀", "😂", "👍", "🔥", "❤️", "🎉").forEach { emoji ->
                    GlassChip(
                        text = emoji,
                        onClick = { onDraftChange((draft + emoji).take(100)) },
                    )
                }
            }
            Text("字号 / 弹幕池 / 彩色", style = TextStyles.caption, color = colors.textSecondary)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(18 to "小", 25 to "标准", 36 to "大").forEach { (value, label) ->
                    GlassChip(text = "字号$label", selected = fontSize == value, onClick = { onFontSizeChange(value) })
                }
                listOf(0 to "普通池", 1 to "字幕池", 2 to "特殊池").forEach { (value, label) ->
                    GlassChip(text = label, selected = pool == value, onClick = { onPoolChange(value) })
                }
                GlassChip(text = "彩色", selected = colorful, onClick = { onColorfulChange(!colorful) })
            }
            if (mode == 7) {
                GlassTextField(
                    value = advancedParams,
                    onValueChange = { onAdvancedParamsChange(it.take(1000)) },
                    placeholder = "高级弹幕 JSON（可选）",
                    modifier = Modifier.semantics { contentDescription = "高级弹幕 JSON" },
                )
            }
            status?.let { message -> Text(message, style = TextStyles.footnote, color = colors.textSecondary) }
        }
}

@Composable
private fun MediaControlButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    text: String? = null,
    selected: Boolean = false,
    withBackground: Boolean = true,
    iconSize: Dp = 22.dp,
) {
    val colors = ExtendedTheme.colors
    val background = when {
        !withBackground -> if (selected) Color.White.copy(alpha = 0.20f) else Color.Transparent
        selected -> Color.White.copy(alpha = 0.24f)
        else -> Color.Black.copy(alpha = 0.42f)
    }
    Box(
        modifier = modifier
            .height(44.dp)
            .widthIn(min = 44.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val pillShape = if (text != null) Corners.full else CircleShape
        Box(
            modifier = Modifier
                .then(
                    if (text != null) {
                        Modifier.height(28.dp)
                    } else {
                        Modifier.size(34.dp)
                    },
                )
                .clip(pillShape)
                .background(background, pillShape)
                .padding(horizontal = if (text != null) 9.dp else 0.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                icon != null -> Icon(imageVector = icon, contentDescription = null, tint = colors.mediaContent, modifier = Modifier.size(iconSize))
                text != null -> Text(text, style = TextStyles.footnote, color = colors.mediaContent, maxLines = 1)
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun currentBrightness(activity: Activity?): Float {
    val raw = activity?.window?.attributes?.screenBrightness ?: -1f
    return if (raw in 0f..1f) raw else 0.5f
}

private fun applyBrightness(activity: Activity?, value: Float) {
    val window = activity?.window ?: return
    val attributes = window.attributes
    attributes.screenBrightness = value.coerceIn(0.01f, 1f)
    window.attributes = attributes
}

internal fun formatTime(ms: Long): String {
    val total = ms.coerceAtLeast(0L) / 1000L
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}

@Composable
private fun BatteryLevelBadge(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var percent by remember { mutableStateOf(readBatteryPercent(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            percent = readBatteryPercent(context)
            delay(30_000L)
        }
    }
    val level = percent ?: return
    Text(
        text = "$level%",
        style = TextStyles.footnote,
        color = Color.White,
        maxLines = 1,
        modifier = modifier,
    )
}

private fun readBatteryPercent(context: Context): Int? {
    val sticky = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    if (sticky != null) {
        val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) {
            return ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
        }
    }
    val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
    return runCatching { manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
        .getOrNull()
        ?.takeIf { it in 0..100 }
}
