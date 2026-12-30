package dev.biliglass.feature.video

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.OnPictureInPictureModeChangedProvider
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.download.OfflineSelectedPage
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.download.OfflineDownloadSelectionSheet
import dev.biliglass.feature.interaction.VideoInteractionDialogs
import dev.biliglass.feature.interaction.rememberVideoInteractionState
import dev.biliglass.feature.shell.LocalFullscreenPlayback
import dev.biliglass.feature.video.player.PictureInPictureController
import dev.biliglass.feature.video.player.LocalPlayerInteraction
import dev.biliglass.feature.video.player.PlayerPanel
import dev.biliglass.feature.video.player.PlayerPortraitPanelSheet
import dev.biliglass.feature.video.player.PlayerSurfaceSection
import dev.biliglass.feature.video.player.rememberPlayerOverlayController
import dev.biliglass.navigation.LocalNavPageActive
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.VideoDetail

@Composable
fun VideoDetailRoute(detail: VideoDetail, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val factory = remember(app, detail) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                VideoDetailViewModel(app, detail) as T
        }
    }
    val vmKey = "video:${detail.bvid.orEmpty()}:${detail.aid ?: 0L}:${detail.cid ?: 0L}:${detail.page}:${detail.pgcEpId ?: 0L}:${detail.pgcSeasonId ?: 0L}:${detail.offlineTaskId.orEmpty()}:${detail.commentRootRpid ?: 0L}:${detail.commentDialogRpid ?: 0L}"
    val viewModel: VideoDetailViewModel = viewModel(key = vmKey, factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val latestState = rememberUpdatedState(state)
    val colors = ExtendedTheme.colors
    val introListState = key(vmKey) { rememberLazyListState() }
    val commentsListState = key(vmKey, state.detail?.aid) { rememberLazyListState() }
    var deviceSettings by remember { mutableStateOf<DeviceSettings?>(null) }
    LaunchedEffect(app) {
        app.preferencesStore.deviceSettings.collect { deviceSettings = it }
    }
    val deepLinkComments = detail.commentRootRpid != null || detail.commentDialogRpid != null
    var showingComments by rememberSaveable(vmKey) { mutableStateOf(deepLinkComments) }
    var initialTabApplied by rememberSaveable(vmKey) { mutableStateOf(deepLinkComments) }
    val activity = remember(context) { context.findActivity() }
    val pageActive = LocalNavPageActive.current
    // A navigation entry also pauses during a push. Only an Activity pause can request PiP.
    val lifecycleOwner = (activity as? androidx.lifecycle.LifecycleOwner) ?: LocalLifecycleOwner.current

    LaunchedEffect(viewModel, pageActive) { if (pageActive) viewModel.start() }
    LaunchedEffect(state.pendingQueueTarget, pageActive) {
        if (!pageActive) return@LaunchedEffect
        val target = state.pendingQueueTarget ?: return@LaunchedEffect
        viewModel.consumePendingQueueTarget()
        navigator.replaceTop(
            VideoDetail(
                bvid = target.bvid,
                aid = target.aid,
                cid = target.cid.takeIf { it > 0L },
                page = target.page,
                playlistMode = !state.pendingRelated,
            ),
        )
    }
    LaunchedEffect(vmKey, deviceSettings?.commentShowByDefault) {
        val loaded = deviceSettings ?: return@LaunchedEffect
        if (initialTabApplied) return@LaunchedEffect
        initialTabApplied = true
        if (loaded.commentShowByDefault && !showingComments) {
            showingComments = true
        }
    }
    val inPip by androidx.compose.runtime.produceState(
        initialValue = activity?.isInPictureInPictureMode == true,
        key1 = activity,
    ) {
        val provider = activity as? OnPictureInPictureModeChangedProvider ?: return@produceState
        val listener = Consumer<PictureInPictureModeChangedInfo> { value = it.isInPictureInPictureMode }
        provider.addOnPictureInPictureModeChangedListener(listener)
        value = activity.isInPictureInPictureMode
        awaitDispose { provider.removeOnPictureInPictureModeChangedListener(listener) }
    }
    val onPlayerBack: () -> Unit = {
        when {
            state.locked -> viewModel.setLocked(false)
            state.isFullscreen -> viewModel.setFullscreen(false)
            showingComments -> showingComments = false
            else -> navigator.navigateUp()
        }
    }
    BackHandler(
        enabled = pageActive && (state.isFullscreen || state.locked || showingComments),
        onBack = onPlayerBack,
    )
    val setFullscreenPlayback = LocalFullscreenPlayback.current
    if (pageActive) {
        DisposableEffect(state.isFullscreen) {
            setFullscreenPlayback(state.isFullscreen)
            onDispose { setFullscreenPlayback(false) }
        }
        val horizontalDefault = state.playbackPreferences.horizontalScreenDefault
        val horizontalVideoLoaded = state.detail != null && state.currentPlayable != null
        val pageAspect = state.detail?.pages?.getOrNull(state.selectedPageIndex)?.let {
            dev.biliglass.feature.video.player.PlayerAspectRatioPolicy.dimensionAspect(it.width, it.height)
        }
        val videoAspect = dev.biliglass.feature.video.player.PlayerAspectRatioPolicy.videoAspect(
            state.currentPlayable,
            state.playback.videoAspect,
            pageAspect,
        )
        val portraitVideo = videoAspect <= 1f
        val orientation = state.playbackPreferences.fullscreenOrientation
        DisposableEffect(activity, state.isFullscreen, horizontalDefault, horizontalVideoLoaded, portraitVideo, orientation) {
            val act = activity
            if (act != null) {
                if (state.isFullscreen) {
                    PictureInPictureController.applyFullscreen(act, true, !portraitVideo, orientation)
                } else {
                    PictureInPictureController.applyFullscreen(act, false)
                    if (horizontalVideoLoaded && horizontalDefault && !portraitVideo) {
                        PictureInPictureController.applyInitialLandscape(act)
                    }
                }
            }
            onDispose {
                if (state.isFullscreen) activity?.let { PictureInPictureController.applyFullscreen(it, false) }
            }
        }
        DisposableEffect(activity) {
            onDispose { activity?.let(PictureInPictureController::resetOrientation) }
        }
        val autoEnter = !state.audioOnly && state.playback.isPlaying && state.playbackPreferences.autoPictureInPicture
        DisposableEffect(activity, autoEnter, videoAspect) {
            activity?.let { PictureInPictureController.setAutoEnterEnabled(it, autoEnter, videoAspect) }
            val provider = activity as? androidx.core.app.OnUserLeaveHintProvider
            val listener = Runnable {
                if (activity != null && autoEnter && android.os.Build.VERSION.SDK_INT < 31) {
                    PictureInPictureController.enter(activity, videoAspect)
                }
            }
            provider?.addOnUserLeaveHintListener(listener)
            onDispose {
                provider?.removeOnUserLeaveHintListener(listener)
                activity?.let { PictureInPictureController.setAutoEnterEnabled(it, false) }
            }
        }
        DisposableEffect(lifecycleOwner, viewModel) {
            val foreground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            viewModel.setPlaybackVisibility(true, !foreground && !inPip && !latestState.value.audioOnly && !latestState.value.playbackPreferences.backgroundPlayback)
            val observer = LifecycleEventObserver { _, event ->
                val current = latestState.value
                val playing = viewModel.engine.playWhenReady || current.playback.isPlaying ||
                    current.playback.state == dev.biliglass.playback.PlaybackState.Playing
                // Permission prompts and split-screen pauses leave the surface visible.
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        val act = activity
                        val inPipNow = act != null && PictureInPictureController.isEnteringPictureInPicture(act)
                        val canAutoPip = current.playbackPreferences.autoPictureInPicture &&
                            !current.audioOnly &&
                            current.playback.isPlaying &&
                            act != null &&
                            PictureInPictureController.isSupported(act)
                        val leavingApp = act == null || (!act.isFinishing && !act.isChangingConfigurations)
                        if (pageActive && leavingApp && VideoBackgroundPlaybackPolicy.shouldHandoff(
                                backgroundPlayback = current.playbackPreferences.backgroundPlayback,
                                audioOnly = current.audioOnly,
                                playing = playing,
                                inPip = inPipNow,
                                autoEnterPip = canAutoPip,
                            )
                        ) {
                            viewModel.handoffToBackgroundPlayback(context)
                        }
                    }
                    Lifecycle.Event.ON_STOP -> {
                        val inPipNow = activity != null &&
                            PictureInPictureController.isEnteringPictureInPicture(activity)
                        if (VideoBackgroundPlaybackPolicy.shouldBlockInBackground(
                                backgroundPlayback = current.playbackPreferences.backgroundPlayback,
                                audioOnly = current.audioOnly,
                                inPip = inPipNow,
                            )
                        ) {
                            viewModel.setPlaybackVisibility(true, blockBackground = true)
                        } else if (pageActive && VideoBackgroundPlaybackPolicy.shouldHandoff(
                                backgroundPlayback = current.playbackPreferences.backgroundPlayback,
                                audioOnly = current.audioOnly,
                                playing = playing,
                                inPip = inPipNow,
                                autoEnterPip = false,
                            )
                        ) {
                            viewModel.handoffToBackgroundPlayback(context)
                        }
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        viewModel.setPlaybackVisibility(true)
                        viewModel.restoreFromBackgroundPlayback()
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                viewModel.setPlaybackVisibility(false)
            }
        }
    }

    val detailDto = state.detail
    if (detailDto == null) {
        GlassScaffold(
            modifier = modifier.fillMaxSize().testTag("video_detail"),
            backgroundColor = colors.background,
            topBar = {
                GlassTopBar(
                    title = { Text("视频") },
                    navigationIcon = {
                        GlassIconButton(
                            icon = BiliIcons.ArrowBack,
                            contentDescription = "返回",
                            onClick = { navigator.navigateUp() },
                        )
                    },
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    state.loadingDetail -> CircularProgressIndicator(color = colors.accent)
                    state.detailError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.detailError?.message ?: "加载失败",
                            style = TextStyles.body,
                            color = colors.text,
                        )
                        Spacer(Modifier.height(12.dp))
                        GlassButton(text = "重试", onClick = { viewModel.retryDetail() })
                    }
                }
            }
        }
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("video_detail"),
    ) {
        val interactionState = rememberVideoInteractionState(
            aid = detailDto.aid,
            bvid = detailDto.bvid,
            ownerMid = detailDto.owner.mid,
            initialLikeCount = detailDto.stat?.like,
            initialCoinCount = detailDto.stat?.coin,
            initialFavoriteCount = detailDto.stat?.favorite,
            initialShareCount = detailDto.stat?.share,
        )
        val playerOverlayController = rememberPlayerOverlayController(
            viewModel = viewModel,
            state = state,
        )
        androidx.compose.runtime.CompositionLocalProvider(LocalPlayerInteraction provides interactionState) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (state.isFullscreen || inPip) Modifier
                        else Modifier
                            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
                    ),
            ) {
                PlayerSurfaceSection(
                    viewModel = viewModel,
                    state = state,
                    onBack = onPlayerBack,
                    inPip = inPip,
                    onToggleFullscreen = { viewModel.setFullscreen(!state.isFullscreen) },
                    overlayController = playerOverlayController,
                    onSelectPlaybackLanguage = viewModel::selectPlaybackLanguage,
                    onSendDanmakuRequest = viewModel::sendDanmaku,
                    modifier = when {
                        state.isFullscreen || inPip -> Modifier.fillMaxSize()
                        else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    },
                )
                if (inPip) return@Column
                if (!state.isFullscreen) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        VideoDetailContentPane(
                            detail = detailDto,
                            state = state,
                            interactionState = interactionState,
                            viewModel = viewModel,
                            showingComments = showingComments,
                            introListState = introListState,
                            commentsListState = commentsListState,
                            isPgc = detail.pgcEpId != null || detail.pgcSeasonId != null,
                            onSelectComments = { showingComments = it },
                            onOpenSendDanmaku = { playerOverlayController.openSendDanmaku(state, viewModel) },
                            onSelectPage = viewModel::selectPage,
                            onSeek = viewModel::seekTo,
                            onRetryExtras = viewModel::retryExtras,
                            onRetryInteraction = viewModel::retryInteraction,
                            onInteractionMessage = viewModel::setInteractionMessage,
                            onSelectInteractionChoice = viewModel::selectInteractionChoice,
                            onHideRelated = viewModel::hideRelatedVideo,
                            onBlockRelatedOwner = viewModel::blockRelatedOwner,
                            onClearRelatedMessage = viewModel::clearRelatedActionMessage,
                            onVoteSkipSegment = viewModel::voteSkipSegment,
                            onSubmitSkipSegment = viewModel::submitSkipSegment,
                            onSelectQueueIndex = viewModel::selectQueueIndex,
                            onPreviousQueue = viewModel::previousPage,
                            onNextQueue = viewModel::nextPage,
                            onOpenVideo = { bvid, aid, cid, page ->
                                navigator.navigate(VideoDetail(bvid = bvid, aid = aid, cid = cid, page = page))
                            },
                            onOpenDownload = viewModel::downloadCurrent,
                            onClearDownloadMessage = viewModel::clearDownloadMessage,
                        )
                        if (playerOverlayController.activePanel != PlayerPanel.None) {
                            PlayerPortraitPanelSheet(
                                controller = playerOverlayController,
                                state = state,
                                viewModel = viewModel,
                                onSelectPlaybackLanguage = viewModel::selectPlaybackLanguage,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        if (inPip) return@Box
        if (state.showDownloadSelection) {
            OfflineDownloadSelectionSheet(
                bvid = detailDto.bvid,
                title = detailDto.title,
                coverUrl = detailDto.pic,
                pages = detailDto.pages.mapIndexed { index, page ->
                    OfflineSelectedPage(
                        page = page.page.takeIf { it > 0 } ?: (index + 1),
                        cid = page.cid,
                        partTitle = page.part,
                        durationMs = page.durationSeconds?.times(1000L),
                    )
                },
                initialSelectedPages = setOf((state.selectedPageIndex + 1).coerceAtLeast(1)),
                onDismiss = viewModel::dismissDownloadSelection,
            )
        }
        VideoInteractionDialogs(interactionState)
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
