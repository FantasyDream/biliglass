package dev.biliglass.feature.live

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import dev.biliglass.data.live.LiveChatMessage
import dev.biliglass.data.live.LiveConnectionPhase
import dev.biliglass.data.live.LiveConnectionStatus
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.glass.DarkMediaGlassTheme
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.delay
import kotlin.math.abs

@OptIn(markerClass = [UnstableApi::class])
@Composable
internal fun LivePlayerStage(
    controller: LiveRoomController,
    state: LiveRoomUiState,
    settings: LiveSettingsData,
    chatMessages: List<LiveChatMessage>,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    rightInset: Dp = 0.dp,
    connection: LiveConnectionStatus? = null,
    chatRailVisible: Boolean = false,
    onToggleChatRail: (() -> Unit)? = null,
    onToggleFullscreen: () -> Unit = {},
    onExitFullscreen: () -> Unit = {},
    inPip: Boolean = false,
    sleepTimerDeadlineMillis: Long? = null,
    onSetSleepTimerDeadline: ((Long?) -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findLiveActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val fit = settings.videoFitMode
    val hasError = state.streamError != null || state.playbackError != null
    val isWaiting = state.loadingStream || state.preparing
    val showPlaybackIssue = hasError || state.preparing || state.loadingStream
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var controlsLocked by rememberSaveable { mutableStateOf(false) }
    var streamPanelTab by remember { mutableStateOf<Int?>(null) }
    var verticalHint by remember { mutableStateOf<String?>(null) }
    var verticalProgress by remember { mutableStateOf<Float?>(null) }
    var fullscreenTarget by remember { mutableStateOf<Boolean?>(null) }
    var sleepTimerDialogVisible by rememberSaveable { mutableStateOf(false) }
    var localSleepDeadlineMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var sleepNowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var keyboardHint by remember { mutableStateOf<String?>(null) }
    var keyboardHintJob by remember { mutableStateOf<Job?>(null) }
    val effectiveSleepDeadline = (sleepTimerDeadlineMillis ?: localSleepDeadlineMillis)?.takeIf { it > 0L }
    val sleepRemainingSeconds = liveSleepTimerRemainingSeconds(effectiveSleepDeadline, sleepNowMillis)
    val sleepTimerActive = effectiveSleepDeadline != null && sleepRemainingSeconds > 0L
    val timerAccessibilityLabel = if (sleepTimerActive) {
        "定时关闭，剩余 " + formatLiveSleepTimerRemaining(sleepRemainingSeconds)
    } else {
        "定时关闭"
    }
    val currentSettings = rememberUpdatedState(settings)
    val currentState = rememberUpdatedState(state)
    val currentToggleFullscreen = rememberUpdatedState(onToggleFullscreen)
    val currentExitFullscreen = rememberUpdatedState(onExitFullscreen)
    val currentIsFullscreen = rememberUpdatedState(isFullscreen)

    fun updateSleepDeadline(deadline: Long?) {
        localSleepDeadlineMillis = deadline
        onSetSleepTimerDeadline?.invoke(deadline)
    }

    fun showPlayerHint(text: String) {
        keyboardHint = text
        keyboardHintJob?.cancel()
        keyboardHintJob = scope.launch {
            delay(1_400L)
            if (keyboardHint == text) keyboardHint = null
        }
    }

    fun handlePlayerKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return false
        val shortcut = livePlayerShortcut(event.key.toLivePlayerKey() ?: return false) ?: return false
        when (shortcut) {
            LivePlayerShortcut.PlayPause -> {
                val resuming = currentState.value.pausedByUser
                controlsVisible = true
                controller.togglePlayPause()
                showPlayerHint(if (resuming) "继续播放直播" else "已暂停直播")
            }
            LivePlayerShortcut.Fullscreen -> {
                if (controlsLocked) {
                    controlsLocked = false
                    controlsVisible = true
                    showPlayerHint("已解锁屏幕")
                } else if (currentIsFullscreen.value) {
                    currentExitFullscreen.value()
                } else {
                    currentToggleFullscreen.value()
                }
            }
            LivePlayerShortcut.Danmaku -> {
                val next = !currentSettings.value.danmakuOverlayEnabled
                controlsVisible = true
                controller.updateSettings { it.copy(danmakuOverlayEnabled = next) }
                showPlayerHint(if (next) "画面弹幕已打开" else "画面弹幕已关闭")
            }
            LivePlayerShortcut.Mute -> {
                val manager = audioManager ?: return true
                val muted = runCatching { manager.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)
                manager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (muted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                    0,
                )
                showPlayerHint(if (muted) "已取消静音" else "已静音")
            }
            LivePlayerShortcut.Lock -> {
                if (currentIsFullscreen.value) {
                    controlsLocked = !controlsLocked
                    controlsVisible = true
                    showPlayerHint(if (controlsLocked) "屏幕已锁定" else "屏幕已解锁")
                } else {
                    showPlayerHint("锁定控件仅在画面全屏开启")
                }
            }
            LivePlayerShortcut.Refresh -> {
                controlsVisible = true
                controller.retryPlayback()
                showPlayerHint("正在刷新直播")
            }
            LivePlayerShortcut.VolumeUp,
            LivePlayerShortcut.VolumeDown,
            -> {
                val manager = audioManager ?: return true
                val maximum = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val target = liveKeyboardVolumeTarget(
                    current = current,
                    maximum = maximum,
                    increase = shortcut == LivePlayerShortcut.VolumeUp,
                )
                if (runCatching { manager.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)) {
                    manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                }
                manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                showPlayerHint("音量 " + liveKeyboardVolumePercent(target, maximum) + "%")
            }
            LivePlayerShortcut.Timer -> {
                controlsLocked = false
                controlsVisible = true
                streamPanelTab = null
                sleepTimerDialogVisible = true
            }
            LivePlayerShortcut.Exit -> {
                if (controlsLocked) {
                    controlsLocked = false
                    controlsVisible = true
                    showPlayerHint("已解锁屏幕")
                } else if (currentIsFullscreen.value) {
                    currentExitFullscreen.value()
                } else {
                    return false
                }
            }
        }
        return true
    }

    val liveStartSec = state.room?.liveTimeSec ?: state.playInfo?.liveTimeSec
    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    LaunchedEffect(liveStartSec) {
        if (liveStartSec == null) return@LaunchedEffect
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            delay(30_000L)
        }
    }
    val liveElapsed = liveStartSec?.let { (nowSec - it).coerceAtLeast(0L) }

    LaunchedEffect(effectiveSleepDeadline) {
        val deadline = effectiveSleepDeadline ?: return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            sleepNowMillis = now
            if (now >= deadline) {
                if (!currentState.value.pausedByUser) controller.togglePlayPause()
                showPlayerHint("定时关闭时间已到，直播已暂停")
                updateSleepDeadline(null)
                break
            }
            delay((deadline - now).coerceIn(200L, 1_000L))
        }
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(state.pausedByUser, hasError, state.loadingStream, state.isPlaying, controlsVisible, streamPanelTab, controlsLocked, sleepTimerDialogVisible, state.isBuffering) {
        if (controlsLocked) return@LaunchedEffect
        if (!state.isPlaying || state.pausedByUser || hasError || state.loadingStream || state.isBuffering) {
            controlsVisible = true
            return@LaunchedEffect
        }
        if (controlsVisible && streamPanelTab == null && !sleepTimerDialogVisible) {
            delay(3_500L)
            if (currentState.value.isPlaying && !currentState.value.pausedByUser && streamPanelTab == null && !sleepTimerDialogVisible) {
                controlsVisible = false
            }
        }
    }
    LaunchedEffect(controlsLocked, isFullscreen) {
        if (!isFullscreen) controlsLocked = false
    }
    DisposableEffect(Unit) {
        onDispose {
            verticalHint = null
            fullscreenTarget = null
            keyboardHintJob?.cancel()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .background(Color.Black)
            .testTag(if (isFullscreen) "live_fullscreen_player" else "live_player_stage")
            .onPreviewKeyEvent { handlePlayerKey(it) }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val compact = !isFullscreen && maxWidth < 440.dp
        val stageInsets = if (isFullscreen) 8.dp else 2.dp

        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = if (currentSettings.value.mirrorHorizontal) -1f else 1f }
                .testTag("live_player"),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = fit.resizeMode
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    player = controller.exoPlayer()
                }
            },
            update = { view ->
                view.player = controller.exoPlayer()
                view.resizeMode = fit.resizeMode
                view.visibility = if (state.audioOnly) View.INVISIBLE else View.VISIBLE
                view.keepScreenOn = state.isPlaying
            },
            onRelease = { view ->
                view.keepScreenOn = false
                view.player = null
            },
        )

        if (inPip) return@BoxWithConstraints
        if (settings.danmakuOverlayEnabled && !state.audioOnly && !controlsLocked) {
            LiveDanmakuOverlay(
                messages = chatMessages,
                settings = settings,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = if (isFullscreen) 58.dp else 24.dp,
                        bottom = if (isFullscreen) 86.dp else 58.dp,
                    ),
            )
        }

        if (!controlsLocked && streamPanelTab == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(widthPx, heightPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startSettings = currentSettings.value
                            val startState = currentState.value
                            val startBrightness = liveWindowBrightness(activity)
                            val volumeMax = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
                            val volumeStart = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                            val slop = viewConfiguration.touchSlop
                            var total = Offset.Zero
                            var dragging = false
                            var cancelled = false
                            var region: LiveGestureRegion? = null
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    if (change.isConsumed && !dragging) {
                                        cancelled = true
                                        break
                                    }
                                    total += change.positionChange()
                                    if (!dragging && total.getDistance() > slop) {
                                        dragging = true
                                        region = liveGestureRegion(down.position.x, widthPx)
                                        verticalHint = null
                                        verticalProgress = null
                                        controlsVisible = true
                                    }
                                    if (!dragging) continue
                                    change.consume()
                                    if (region == LiveGestureRegion.Center) {
                                        if (!startSettings.centerFullscreenGestureEnabled) continue
                                        val target = liveFullscreenGestureTarget(
                                            deltaY = total.y,
                                            height = heightPx,
                                            isFullscreen = currentIsFullscreen.value,
                                        )
                                        fullscreenTarget = target
                                        verticalHint = when (target) {
                                            true -> "松手进入全屏"
                                            false -> "松手退出全屏"
                                            null -> null
                                        }
                                        verticalProgress = if (target == null) null else 1f
                                    } else {
                                        val fraction = (-total.y / heightPx).coerceIn(-1f, 1f)
                                        when (region) {
                                            LiveGestureRegion.Brightness -> if (startSettings.gestureBrightnessEnabled) {
                                                val target = (startBrightness + fraction).coerceIn(0.01f, 1f)
                                                setLiveWindowBrightness(activity, target)
                                                verticalHint = "亮度 ${(target * 100).toInt()}%"
                                                verticalProgress = target
                                            }
                                            LiveGestureRegion.Volume -> if (startSettings.gestureVolumeEnabled) {
                                                val target = (volumeStart + fraction * volumeMax)
                                                    .coerceIn(0f, volumeMax.toFloat())
                                                audioManager?.setStreamVolume(
                                                    AudioManager.STREAM_MUSIC,
                                                    target.toInt(),
                                                    0,
                                                )
                                                val percent = (target / volumeMax * 100).toInt()
                                                verticalHint = "音量 ${percent}%"
                                                verticalProgress = target / volumeMax
                                            }
                                            LiveGestureRegion.Center, null -> Unit
                                        }
                                    }
                                }
                            } finally {
                                if (dragging) {
                                    val target = fullscreenTarget
                                    if (region == LiveGestureRegion.Center && target != null) {
                                        if (target) {
                                            currentToggleFullscreen.value()
                                        } else {
                                            currentExitFullscreen.value()
                                        }
                                    }
                                    verticalHint = null
                                    verticalProgress = null
                                    fullscreenTarget = null
                                } else if (!cancelled) {
                                    runCatching { focusRequester.requestFocus() }
                                    controlsVisible = !controlsVisible
                                }
                            }
                        }
                    }
                    .testTag("live_player_gesture"),
            )
        }

        if (controlsVisible && !controlsLocked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(if (isFullscreen) 82.dp else 60.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.78f),
                            0.58f to Color.Black.copy(alpha = 0.34f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp + rightInset, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isFullscreen) {
                    LivePlayerMediaButton(
                        icon = BiliIcons.ArrowBack,
                        label = "退出全屏",
                        onClick = onExitFullscreen,
                    )
                    LiveStageAvatar(face = state.room?.face, name = state.room?.uname)
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = state.title.ifBlank { state.room?.uname?.takeIf { it.isNotBlank() } ?: "直播间" },
                            style = TextStyles.nameCompact,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = liveStageMeta(
                                state = state,
                                connection = connection,
                                elapsedSec = liveElapsed,
                                sleepRemainingSeconds = sleepRemainingSeconds.takeIf { sleepTimerActive },
                            ),
                            style = TextStyles.footnote,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (isFullscreen && onToggleChatRail != null) {
                    LivePlayerMediaButton(
                        icon = BiliIcons.Comment,
                        label = if (chatRailVisible) "收起聊天" else "展开聊天",
                        selected = chatRailVisible,
                        onClick = onToggleChatRail,
                    )
                }
                LivePlayerMediaButton(
                    icon = LivePlayerIcons.Timer,
                    label = timerAccessibilityLabel,
                    selected = sleepTimerActive,
                    onClick = {
                        streamPanelTab = null
                        sleepTimerDialogVisible = true
                    },
                )
                if (!state.audioOnly && activity != null && dev.biliglass.feature.video.player.PictureInPictureController.isSupported(activity)) {
                    LivePlayerMediaButton(
                        icon = dev.biliglass.feature.video.player.TransportGlyph.pip,
                        label = "直播画中画",
                        onClick = { dev.biliglass.feature.video.player.PictureInPictureController.enter(activity, state.videoAspect) },
                    )
                }
                // The room header already exposes settings outside fullscreen.
                if (isFullscreen) {
                    LivePlayerMediaButton(
                        icon = BiliIcons.Settings,
                        label = "直播设置",
                        onClick = onOpenSettings,
                    )
                }
            }
        }

        if (controlsLocked) {
            LivePlayerMediaButton(
                icon = LivePlayerIcons.Unlock,
                label = "解锁屏幕",
                onClick = {
                    controlsLocked = false
                    controlsVisible = true
                },
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
            )
        }

        val streamNotice = state.streamNotice?.takeIf { it.isNotBlank() && !state.pausedByUser }
        val buffering = !showPlaybackIssue && state.isBuffering && !state.pausedByUser
        if (buffering) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = LiveBerry,
                    strokeWidth = 2.5.dp,
                )
                Text(streamNotice ?: "正在缓冲直播", style = TextStyles.footnote, color = Color.White.copy(alpha = 0.9f))
            }
        } else if (state.loadingStream) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(34.dp),
                    color = LiveBerry,
                    strokeWidth = 2.5.dp,
                )
                Text(streamNotice ?: "正在连接直播线路", style = TextStyles.footnote, color = Color.White.copy(alpha = 0.82f))
            }
        } else if (hasError) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = state.streamError ?: state.playbackError ?: "直播播放失败",
                    style = TextStyles.bodyCompact,
                    color = Color.White,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LivePlaybackAction(text = "重新加载", onClick = controller::retryPlayback)
                    if (state.variants.size > 1) {
                        LivePlayerTextAction(text = "切换线路", onClick = { streamPanelTab = 1 })
                    }
                }
            }
        } else if (state.preparing) {
            Text(
                text = "主播正在准备直播",
                style = TextStyles.bodyCompact,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        } else if (state.audioOnly) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = LivePlayerIcons.AudioOnly,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
                Text("仅播放直播音频", style = TextStyles.label, color = Color.White)
                LivePlaybackAction(text = "恢复画面", onClick = controller::toggleAudioOnly)
            }
        } else if (state.pausedByUser) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(LiveBerry, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = controller::returnToLive,
                        )
                        .semantics { contentDescription = "回到直播" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LivePlayerIcons.Play,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Text("已暂停 · 点击继续直播", style = TextStyles.footnote, color = Color.White)
            }
        }

        if (controlsVisible && !controlsLocked && !showPlaybackIssue && !state.isBuffering && !state.audioOnly && !state.pausedByUser) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f), CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { controlsVisible = true; controller.togglePlayPause() },
                    )
                    .semantics { contentDescription = if (state.isPlaying) "暂停直播" else "播放直播" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (state.isPlaying) LivePlayerIcons.Pause else LivePlayerIcons.Play,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(25.dp),
                )
            }
        }

        (verticalHint ?: keyboardHint)?.let { hint ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.74f))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(hint, style = TextStyles.caption, color = Color.White)
                verticalProgress?.let { progress ->
                    Box(
                        modifier = Modifier
                            .width(118.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                                .height(3.dp)
                                .background(LiveBerry, CircleShape),
                        )
                    }
                }
            }
        }

        if (sleepTimerActive && !controlsVisible && !controlsLocked) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 12.dp + rightInset)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.48f))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = LivePlayerIcons.Timer,
                    contentDescription = null,
                    tint = LiveBerry,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "定时 " + formatLiveSleepTimerRemaining(sleepRemainingSeconds),
                    style = TextStyles.footnote,
                    color = Color.White,
                )
            }
        }

        streamNotice?.takeUnless { buffering || showPlaybackIssue || state.audioOnly }?.let { notice ->
            Text(
                text = notice,
                style = TextStyles.footnote,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = 12.dp,
                        bottom = if (controlsVisible && !controlsLocked) 74.dp else 18.dp,
                    )
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }

        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(100)),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            val qualities = livePlayerQualityChoices(state)
            val currentQuality = state.selectedQuality
                ?: state.variants.getOrNull(state.selectedVariantIndex)?.currentQn
            val qualityLabel = qualities.firstOrNull { it.qn == currentQuality }?.label
                ?: currentQuality?.let(::liveQnLabel)
                ?: "画质"
            val variant = state.variants.getOrNull(state.selectedVariantIndex)
            val lineLabel = if (compact) "线路" else liveVariantShortLabel(variant)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.36f to Color.Black.copy(alpha = 0.42f),
                            1f to Color.Black.copy(alpha = 0.84f),
                        ),
                    )
                    .padding(
                        start = stageInsets,
                        end = stageInsets + rightInset,
                        top = 18.dp,
                        bottom = if (isFullscreen) 8.dp else 2.dp,
                    ),
            ) {
                if (isFullscreen) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiveOnAirDot(active = state.isPlaying && !state.pausedByUser && !state.audioOnly)
                        Text(
                            text = buildList {
                                add(if (state.pausedByUser) "已暂停" else if (state.audioOnly) "仅音频" else "直播中")
                                add(qualityLabel)
                                variant?.let { add("${it.formatName.ifBlank { "flv" }.uppercase()} ${it.codecName.ifBlank { "自动" }.uppercase()}") }
                                add("地址 ${state.selectedUrlIndex + 1}/${(variant?.urls?.size ?: 1).coerceAtLeast(1)}")
                            }.joinToString(" · "),
                            style = TextStyles.footnote,
                            color = Color.White.copy(alpha = 0.84f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    LivePlayerMediaButton(
                        icon = if (state.isPlaying && !state.pausedByUser) LivePlayerIcons.Pause else LivePlayerIcons.Play,
                        label = if (state.isPlaying && !state.pausedByUser) "暂停直播" else "播放直播",
                        onClick = controller::togglePlayPause,
                    )
                    LivePlayerMediaButton(
                        icon = BiliIcons.Refresh,
                        label = "刷新播放",
                        onClick = controller::retryPlayback,
                    )
                    LivePlayerMediaButton(
                        text = qualityLabel,
                        label = "切换清晰度，当前${qualityLabel}",
                        selected = false,
                        onClick = { streamPanelTab = 0 },
                    )
                    LivePlayerMediaButton(
                        text = lineLabel,
                        label = "切换线路",
                        onClick = { streamPanelTab = 1 },
                    )
                    if (!compact || isFullscreen) {
                        LivePlayerMediaButton(
                            icon = LivePlayerIcons.Aspect,
                            label = "画面比例，${fit.label}",
                            onClick = onOpenSettings,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    LivePlayerMediaButton(
                        icon = if (settings.danmakuOverlayEnabled) LivePlayerIcons.Danmaku else LivePlayerIcons.DanmakuOff,
                        label = if (settings.danmakuOverlayEnabled) "关闭画面弹幕" else "打开画面弹幕",
                        selected = settings.danmakuOverlayEnabled,
                        onClick = {
                            controller.updateSettings {
                                it.copy(danmakuOverlayEnabled = !it.danmakuOverlayEnabled)
                            }
                        },
                    )
                    if (isFullscreen) {
                        LivePlayerMediaButton(
                            icon = if (state.audioOnly) LivePlayerIcons.AudioOnly else LivePlayerIcons.Volume,
                            label = if (state.audioOnly) "恢复直播画面" else "仅播放音频",
                            selected = state.audioOnly,
                            onClick = controller::toggleAudioOnly,
                        )
                        LivePlayerMediaButton(
                            icon = if (controlsLocked) LivePlayerIcons.Unlock else LivePlayerIcons.Lock,
                            label = if (controlsLocked) "解锁屏幕" else "锁定屏幕",
                            onClick = { controlsLocked = !controlsLocked },
                        )
                        LivePlayerMediaButton(
                            icon = LivePlayerIcons.FullscreenExit,
                            label = "退出全屏",
                            onClick = onExitFullscreen,
                        )
                    } else {
                        LivePlayerMediaButton(
                            icon = LivePlayerIcons.Fullscreen,
                            label = "全屏观看",
                            onClick = onToggleFullscreen,
                        )
                    }
                }
            }
        }
    }

    BackHandler(enabled = controlsLocked) {
        controlsLocked = false
        controlsVisible = true
    }
    if (sleepTimerDialogVisible) {
        val onSetTimerMinutes: (Int) -> Unit = { minutes ->
            val deadline = nextLiveSleepTimerDeadline(System.currentTimeMillis(), minutes)
            updateSleepDeadline(deadline)
            showPlayerHint(
                if (deadline == null) {
                    "已取消定时关闭"
                } else {
                    "将在 " + formatLiveSleepTimerOption(minutes) + " 后自动暂停"
                },
            )
        }
        if (isFullscreen) {
            DarkMediaGlassTheme {
                LiveSleepTimerDialog(
                    deadlineEpochMillis = effectiveSleepDeadline,
                    onDismiss = { sleepTimerDialogVisible = false },
                    onSetTimerMinutes = onSetTimerMinutes,
                )
            }
        } else {
            LiveSleepTimerDialog(
                deadlineEpochMillis = effectiveSleepDeadline,
                onDismiss = { sleepTimerDialogVisible = false },
                onSetTimerMinutes = onSetTimerMinutes,
            )
        }
    }
    streamPanelTab?.let { initialTab ->
        if (isFullscreen) {
            DarkMediaGlassTheme {
                LiveStreamPickerDialog(
                    state = state,
                    settings = settings,
                    initialTab = initialTab,
                    onDismiss = { streamPanelTab = null },
                    onSelectQuality = { qn ->
                        streamPanelTab = null
                        controller.selectQuality(qn)
                    },
                    onSelectVariant = { variantIndex, urlIndex ->
                        streamPanelTab = null
                        controller.selectVariant(variantIndex, urlIndex)
                    },
                )
            }
        } else {
            LiveStreamPickerDialog(
                state = state,
                settings = settings,
                initialTab = initialTab,
                onDismiss = { streamPanelTab = null },
                onSelectQuality = { qn ->
                    streamPanelTab = null
                    controller.selectQuality(qn)
                },
                onSelectVariant = { variantIndex, urlIndex ->
                    streamPanelTab = null
                    controller.selectVariant(variantIndex, urlIndex)
                },
            )
        }
    }
}

@Composable
private fun LiveStageAvatar(
    face: String?,
    name: String?,
) {
    Box(
        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (!face.isNullOrBlank()) {
            AsyncImage(
                model = face,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name?.trim()?.take(1).orEmpty().ifBlank { "播" },
                style = TextStyles.caption,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun LiveOnAirDot(active: Boolean) {
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(if (active) LiveBerry else Color.White.copy(alpha = 0.5f), CircleShape),
    )
}

@Composable
internal fun LivePlayerMediaButton(
    icon: ImageVector? = null,
    text: String? = null,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.35f)
        selected -> LiveBerry
        else -> Color.White
    }
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .widthIn(min = if (text != null) 52.dp else 44.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .padding(horizontal = if (text != null) 9.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when {
                icon != null -> Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
                text != null -> Text(
                    text = text,
                    style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .width(14.dp)
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(LiveBerry, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun LivePlaybackAction(
    text: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 72.dp)
            .clip(CircleShape)
            .background(Color.White, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = TextStyles.label, color = Color.Black, maxLines = 1)
    }
}

@Composable
internal fun LivePlayerTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val color = if (accent) LiveBerry else Color.White
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .widthIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = TextStyles.label, color = color, maxLines = 1)
    }
}

private fun liveStageMeta(
    state: LiveRoomUiState,
    connection: LiveConnectionStatus?,
    elapsedSec: Long?,
    sleepRemainingSeconds: Long? = null,
): String = buildList {
    state.room?.uname?.takeIf { it.isNotBlank() }?.let(::add)
    (state.watchedText ?: state.onlineCount?.let { "${formatLiveCompactCount(it)} 在线" })?.let(::add)
    elapsedSec?.let { add("开播 ${formatLiveElapsed(it)}") }
    sleepRemainingSeconds?.let { add("定时 ${formatLiveSleepTimerRemaining(it)}") }
    if (connection != null && connection.phase != LiveConnectionPhase.Authenticated) {
        add(
            when (connection.phase) {
                LiveConnectionPhase.Idle -> "弹幕未连接"
                LiveConnectionPhase.Connecting -> "弹幕连接中"
                LiveConnectionPhase.Reconnecting -> "弹幕重连中"
                LiveConnectionPhase.Closed -> "弹幕已断开"
                LiveConnectionPhase.Failed -> "弹幕连接失败"
                LiveConnectionPhase.Authenticated -> "弹幕已连接"
            },
        )
    }
}.joinToString(" · ")


private tailrec fun Context.findLiveActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findLiveActivity()
    else -> null
}

private fun liveWindowBrightness(activity: Activity?): Float {
    val raw = activity?.window?.attributes?.screenBrightness ?: -1f
    return if (raw in 0f..1f) raw else 0.5f
}

private fun setLiveWindowBrightness(activity: Activity?, value: Float) {
    val window = activity?.window ?: return
    val attributes = window.attributes
    attributes.screenBrightness = value.coerceIn(0.01f, 1f)
    window.attributes = attributes
}

private fun Key.toLivePlayerKey(): LivePlayerKey? = when (this) {
    Key.Spacebar -> LivePlayerKey.Space
    Key.K -> LivePlayerKey.K
    Key.MediaPlayPause -> LivePlayerKey.MediaPlayPause
    Key.DirectionUp -> LivePlayerKey.Up
    Key.DirectionDown -> LivePlayerKey.Down
    Key.F -> LivePlayerKey.F
    Key.D -> LivePlayerKey.D
    Key.M -> LivePlayerKey.M
    Key.L -> LivePlayerKey.L
    Key.Q -> LivePlayerKey.Q
    Key.R -> LivePlayerKey.R
    Key.T -> LivePlayerKey.T
    Key.Escape -> LivePlayerKey.Escape
    else -> null
}
