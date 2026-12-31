package dev.biliglass.feature.live

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.biliglass.feature.video.player.PictureInPictureController
import dev.biliglass.data.playback.PlaybackPreferenceStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.live.LiveChatMessage
import dev.biliglass.data.live.LiveConnectionPhase
import dev.biliglass.data.live.LiveConnectionStatus
import dev.biliglass.data.live.LiveContributionRankItem
import dev.biliglass.data.live.LiveContributionRankType
import dev.biliglass.data.live.LiveEmote
import dev.biliglass.data.live.LiveMessageType
import dev.biliglass.data.live.SuperChatMessage
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.shell.LocalFullscreenPlayback
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LocalNavPageActive
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.playback.PlaybackService
import kotlinx.coroutines.launch

@Composable
fun LiveRoomRoute(
    destination: LiveRoom,
    modifier: Modifier = Modifier,
) {
    LiveRoomPage(roomId = destination.roomId, modifier = modifier)
}

@Composable
fun LiveRoomPage(
    roomId: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val navPageActive = LocalNavPageActive.current
    val hostActivity = remember(context) { context.findActivity() }
    val lifecycleOwner = (hostActivity as? androidx.lifecycle.LifecycleOwner) ?: LocalLifecycleOwner.current
    val preferences = remember(app) { PlaybackPreferenceStore.create(app) }
    LaunchedEffect(preferences) { preferences.load() }
    val playback by preferences.settings.collectAsStateWithLifecycle()
    var inPip by remember(hostActivity) { mutableStateOf(hostActivity?.isInPictureInPictureMode == true) }
    DisposableEffect(hostActivity) {
        val provider = hostActivity as? androidx.core.app.OnPictureInPictureModeChangedProvider
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> {
            inPip = it.isInPictureInPictureMode
        }
        provider?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { provider?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    var hostResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> hostResumed = true
                Lifecycle.Event.ON_STOP -> hostResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val controller = remember(app, roomId, preferences) { LiveRoomController(app, roomId, preferences) }
    val state by controller.state.collectAsStateWithLifecycle()
    val playbackActive = navPageActive && (hostResumed || inPip || playback.backgroundPlayback || state.audioOnly)
    val autoPip = state.isPlaying && !state.audioOnly && playback.autoPictureInPicture
    if (navPageActive && hostActivity != null) {
        DisposableEffect(hostActivity, autoPip, state.videoAspect) {
            PictureInPictureController.setAutoEnterEnabled(hostActivity, autoPip, state.videoAspect)
            val provider = hostActivity as? androidx.core.app.OnUserLeaveHintProvider
            val listener = Runnable {
                if (autoPip && android.os.Build.VERSION.SDK_INT < 31) PictureInPictureController.enter(hostActivity, state.videoAspect)
            }
            provider?.addOnUserLeaveHintListener(listener)
            onDispose {
                provider?.removeOnUserLeaveHintListener(listener)
                PictureInPictureController.setAutoEnterEnabled(hostActivity, false)
            }
        }
    }
    DisposableEffect(controller) {
        controller.setPageActive(playbackActive)
        controller.start()
        onDispose { controller.release() }
    }
    DisposableEffect(controller, playbackActive) {
        controller.setPageActive(playbackActive)
        if (playbackActive && PlaybackService.isRunning()) PlaybackService.stop(app)
        onDispose { }
    }

    val chatMessages by controller.chatMessages.collectAsStateWithLifecycle()
    val superChats by controller.superChatActive.collectAsStateWithLifecycle()
    val pinnedSuperChat by controller.superChatPinned.collectAsStateWithLifecycle()
    val fullscreenSuperChat by controller.fullscreenSuperChat.collectAsStateWithLifecycle()
    val settings by controller.settings.collectAsStateWithLifecycle()
    val connection by controller.connection.collectAsStateWithLifecycle()

    var isFullscreen by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showEmotes by rememberSaveable { mutableStateOf(false) }
    var chatRailVisible by rememberSaveable { mutableStateOf(true) }
    var chatTab by rememberSaveable { mutableIntStateOf(0) }
    var draft by rememberSaveable { mutableStateOf("") }
    var replyMid by rememberSaveable { mutableStateOf<Long?>(null) }
    var replyDmid by rememberSaveable { mutableStateOf("") }
    var replyUname by rememberSaveable { mutableStateOf("") }
    var lastSentCount by rememberSaveable { mutableIntStateOf(0) }
    var sleepTimerDeadlineMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    val view = LocalView.current
    val setFullscreenPlayback = LocalFullscreenPlayback.current

    DisposableEffect(isFullscreen, inPip) {
        setFullscreenPlayback(isFullscreen || inPip)
        onDispose { setFullscreenPlayback(false) }
    }
    LaunchedEffect(state.sentCount) {
        if (state.sentCount > lastSentCount) {
            lastSentCount = state.sentCount
            draft = ""
            replyMid = null
            replyDmid = ""
            replyUname = ""
        }
    }
    BackHandler(enabled = isFullscreen) { isFullscreen = false }
    DisposableEffect(isFullscreen) {
        controller.setFullscreenActive(isFullscreen)
        onDispose { controller.setFullscreenActive(false) }
    }
    DisposableEffect(isFullscreen) {
        val activity = hostActivity
        if (activity == null || !isFullscreen) {
            onDispose { }
        } else {
            val previousOrientation = activity.requestedOrientation
            val insetsController = WindowCompat.getInsetsController(activity.window, view)
            val previousBehavior = insetsController.systemBarsBehavior
            insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                insetsController.systemBarsBehavior = previousBehavior
                activity.requestedOrientation = previousOrientation
            }
        }
    }

    fun mention(uname: String, uid: Long? = null, dmid: String? = null) {
        if (uname.isBlank()) return
        val prefix = if (draft.isBlank() || draft.endsWith(' ')) "@$uname " else " @$uname "
        draft = (draft + prefix).take(40)
        if (uid != null && uid > 0L && !dmid.isNullOrBlank()) {
            replyMid = uid
            replyDmid = dmid
            replyUname = uname
        } else {
            replyMid = null
            replyDmid = ""
            replyUname = ""
        }
    }

    fun mentionMessage(message: LiveChatMessage) {
        mention(message.uname.orEmpty(), message.uid, message.dmid)
    }

    fun sendCurrentDraft() {
        controller.sendDanmaku(
            text = draft,
            replyMid = replyMid ?: 0L,
            replyDmid = replyDmid,
            replyUname = replyUname,
        )
    }

    fun pickEmote(emote: LiveEmote) {
        if (emote.pkgType == 3) {
            val text = emote.emoji?.takeIf { it.isNotBlank() } ?: emote.unique.takeIf { it.isNotBlank() }
            if (text != null) {
                draft = (draft + text).take(40)
            } else {
                controller.sendEmote(emote)
            }
        } else {
            controller.sendEmote(emote)
        }
    }

    if (inPip) {
        LivePlayerStage(
            controller = controller,
            state = state,
            settings = settings,
            chatMessages = emptyList(),
            modifier = Modifier.fillMaxSize(),
            inPip = true,
            sleepTimerDeadlineMillis = sleepTimerDeadlineMillis,
            onSetSleepTimerDeadline = { sleepTimerDeadlineMillis = it },
        )
        return
    }
    var pendingBlock by remember(roomId) { mutableStateOf<Long?>(null) }
    fun requestBlock(uid: Long) {
        if (uid > 0) pendingBlock = uid
    }
    pendingBlock?.let { uid ->
        GlassConfirmDialog(
            title = "屏蔽这位用户？",
            message = "将隐藏 UID $uid 的直播消息。登录后会同步到账号，可在直播设置中解除。",
            confirmText = "屏蔽",
            destructive = true,
            onDismiss = { pendingBlock = null },
            onConfirm = {
                pendingBlock = null
                controller.blockUser(uid)
            },
        )
    }
    if (isFullscreen) {
        LiveFullscreenRoom(
            controller = controller,
            state = state,
            chatMessages = chatMessages,
            superChats = superChats,
            fullscreenSuperChat = fullscreenSuperChat,
            settings = settings,
            connection = connection,
            chatTab = chatTab,
            chatRailVisible = chatRailVisible,
            onToggleChatRail = { chatRailVisible = !chatRailVisible },
            onChatTab = { tab -> chatTab = tab.coerceIn(0, 1) },
            showEmotes = showEmotes,
            onToggleEmotes = { showEmotes = !showEmotes },
            draft = draft,
            onDraftChange = { draft = it },
            onSend = ::sendCurrentDraft,
            onMention = ::mentionMessage,
            onMentionName = { mention(it) },
            onPickEmote = ::pickEmote,
            onDismissSuperChat = controller::dismissFullscreenSuperChat,
            onBlockUser = ::requestBlock,
            onExitFullscreen = { isFullscreen = false },
            onOpenSettings = { showSettings = true },
            sleepTimerDeadlineMillis = sleepTimerDeadlineMillis,
            onSetSleepTimerDeadline = { sleepTimerDeadlineMillis = it },
            modifier = modifier.fillMaxSize(),
        )
    } else {
        val chatTabCount = 3
        val pagerState = rememberPagerState(initialPage = chatTab.coerceIn(0, chatTabCount - 1)) { chatTabCount }
        val scope = rememberCoroutineScope()
        var tabAnimation by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        var rankRefreshRequested by remember { mutableStateOf(false) }

        fun selectChatTab(tab: Int) {
            val target = tab.coerceIn(0, chatTabCount - 1)
            tabAnimation?.cancel()
            tabAnimation = scope.launch { pagerState.animateScrollToPage(target) }
        }

        // The pager owns the visible tab. Persist only its settled page for fullscreen transitions.
        LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress) {
            if (pagerState.isScrollInProgress) return@LaunchedEffect
            val page = pagerState.settledPage.coerceIn(0, chatTabCount - 1)
            if (chatTab != page) chatTab = page
            if (page == 2) {
                if (!rankRefreshRequested && state.contributionRank.isEmpty() && !state.contributionRankLoading) {
                    rankRefreshRequested = true
                    controller.refreshContributionRank()
                }
            } else {
                rankRefreshRequested = false
            }
        }

        Column(
            modifier = modifier
                .fillMaxSize()
                .background(ExtendedTheme.colors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("live_room"),
        ) {
            LiveRoomHeader(
                state = state,
                connection = connection,
                onBack = { navigator.navigateUp() },
                onSettings = { showSettings = true },
                onToggleFollow = controller::toggleFollow,
            )
            state.roomError?.takeIf { it.isNotBlank() }?.let { error ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "直播间信息加载失败：" + error,
                        style = TextStyles.footnote,
                        color = ExtendedTheme.colors.warning,
                        modifier = Modifier.weight(1f),
                    )
                    LiveRoomTextAction(
                        text = "重试",
                        selected = true,
                        onClick = controller::retryRoomInfo,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
            ) {
                LivePlayerStage(
                    controller = controller,
                    state = state,
                    settings = settings,
                    chatMessages = chatMessages,
                    modifier = Modifier.fillMaxSize(),
                    sleepTimerDeadlineMillis = sleepTimerDeadlineMillis,
                    onSetSleepTimerDeadline = { sleepTimerDeadlineMillis = it },
                    onToggleFullscreen = { isFullscreen = true },
                    onOpenSettings = { showSettings = true },
                )
            }
            LiveChatTabBar(
                selected = pagerState.currentPage,
                chatCount = chatMessages.size,
                superChatCount = superChats.size,
                rankCount = state.contributionRank.size,
                onSelect = { selectChatTab(it) },
                modifier = Modifier.fillMaxWidth(),
            )
            val chatListState = rememberLazyListState()
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                key = { page -> "live_chat_tab_" + page },
            ) { page ->
                when (page) {
                    0 -> Column(modifier = Modifier.fillMaxSize()) {
                        pinnedSuperChat?.let { pinned ->
                            SuperChatCard(
                                item = pinned,
                                compact = true,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                onUserClick = { mention(pinned.uname) },
                                onBlockUser = { requestBlock(pinned.uid) },
                            )
                        }
                        if (chatMessages.isEmpty()) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "暂无消息，或已被过滤规则屏蔽",
                                    style = TextStyles.caption,
                                    color = ExtendedTheme.colors.textSecondary,
                                )
                            }
                        } else {
                            LiveChatList(
                                messages = chatMessages,
                                listState = chatListState,
                                dark = false,
                                onMention = ::mentionMessage,
                                onBlockUser = ::requestBlock,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    1 -> SuperChatPanel(
                        queue = superChats,
                        modifier = Modifier.fillMaxSize(),
                        onUserClick = { mention(it.uname) },
                        onBlockUser = { requestBlock(it.uid) },
                    )
                    else -> LiveContributionRankPanel(
                        selectedType = state.contributionRankType,
                        items = state.contributionRank,
                        loading = state.contributionRankLoading,
                        error = state.contributionRankError,
                        onSelectType = controller::selectContributionRank,
                        onRefresh = controller::refreshContributionRank,
                        onUserClick = { uid -> navigator.navigate(MemberSpace(uid)) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            if (state.loggedIn && showEmotes) {
                if (state.emotes.isEmpty()) {
                    Text(
                        "暂无可用表情",
                        style = TextStyles.footnote,
                        color = ExtendedTheme.colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                } else {
                    LiveEmoteStrip(
                        emotes = state.emotes,
                        onPick = ::pickEmote,
                    )
                }
            }
            LiveInputBar(
                draft = draft,
                onDraftChange = { draft = it },
                onSend = ::sendCurrentDraft,
                loggedIn = state.loggedIn,
                sending = state.sending,
                message = state.sendMessage,
                showEmotes = showEmotes,
                onToggleEmotes = { showEmotes = !showEmotes },
                dark = false,
            )
        }
    }

    if (showSettings) {
        LiveRoomSettingsDialog(
            state = state,
            settings = settings,
            onDismiss = { showSettings = false },
            onAddKeyword = controller::addBlockedKeyword,
            onRemoveKeyword = controller::removeBlockedKeyword,
            onBlockUser = controller::blockUser,
            onUnblockUser = controller::unblockUser,
            onToggleType = controller::toggleBlockedType,
            onToggleFollow = controller::toggleFollow,
            onToggleMedal = controller::toggleMedal,
            onUpdateSuperChat = controller::updateSuperChat,
            onUpdateSettings = controller::updateSettings,
            onToggleAudioOnly = controller::toggleAudioOnly,
            playerVolumeBoost = playback.volumeBoost,
            onPlayerVolumeBoostChange = controller::updatePlayerVolumeBoost,
            notice = state.shieldMessage,
            onDismissNotice = controller::clearShieldMessage,
        )
    }
}


@Composable
private fun LiveRoomHeader(
    state: LiveRoomUiState,
    connection: LiveConnectionStatus,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onToggleFollow: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiveRoomIconButton(
            icon = BiliIcons.ArrowBack,
            label = "返回",
            onClick = onBack,
        )
        LiveRoomAvatar(face = state.room?.face, name = state.room?.uname)
        Spacer(Modifier.width(8.dp))
        Column(
            modifier = Modifier.weight(1f).padding(end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = state.title.ifBlank {
                    state.room?.uname?.takeIf { it.isNotBlank() } ?: "直播间"
                },
                style = TextStyles.nameCompact,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                state.room?.uname?.takeIf { it.isNotBlank() }?.let(::add)
                (state.watchedText ?: state.onlineCount?.let { formatLiveCompactCount(it) + " 在线" })?.let(::add)
                if (connection.phase != LiveConnectionPhase.Authenticated) {
                    add(connectionLabel(connection))
                }
            }.joinToString(" · ")
            Text(
                text = meta,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if ((state.room?.uid ?: 0L) > 0L) {
            LiveRoomTextAction(
                text = if (state.followed == true) "已关注" else "关注",
                selected = state.followed == true,
                enabled = !state.followBusy,
                onClick = onToggleFollow,
            )
        }
        LiveRoomIconButton(
            icon = BiliIcons.Settings,
            label = "直播设置",
            onClick = onSettings,
        )
    }
}

@Composable
private fun LiveRoomAvatar(
    face: String?,
    name: String?,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(colors.inset),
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
            val initial = name?.trim()?.take(1).orEmpty()
            if (initial.isNotEmpty()) {
                Text(
                    text = initial,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
            } else {
                Icon(
                    imageVector = BiliIcons.Live,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveChatTabBar(
    selected: Int,
    chatCount: Int,
    superChatCount: Int,
    rankCount: Int = 0,
    showRank: Boolean = true,
    dark: Boolean = false,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val tabs = buildList {
        add(Triple(0, "聊天", chatCount))
        add(Triple(1, "醒目留言", superChatCount))
        if (showRank) add(Triple(2, "贡献榜", rankCount))
    }
    val activeColor = if (dark) Color.White else colors.text
    val inactiveColor = if (dark) Color.White.copy(alpha = 0.62f) else colors.textSecondary
    val hairline = if (dark) Color.White.copy(alpha = 0.12f) else colors.divider
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            tabs.forEach { (index, label, count) ->
                val isSelected = selected == index
                val interaction = remember(index) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        ),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) {
                        Text(
                            text = label,
                            style = TextStyles.label.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (isSelected) activeColor else inactiveColor,
                            maxLines = 1,
                        )
                        if (count > 0) {
                            Text(
                                text = count.toString(),
                                style = TextStyles.footnote,
                                color = if (isSelected) activeColor.copy(alpha = 0.68f) else inactiveColor,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(22.dp)
                            .height(2.dp)
                            .background(if (isSelected) activeColor else Color.Transparent, RoundedCornerShape(1.dp)),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(hairline),
        )
    }
}

@Composable
private fun LiveContributionRankPanel(
    selectedType: LiveContributionRankType,
    items: List<LiveContributionRankItem>,
    loading: Boolean,
    error: String?,
    onSelectType: (LiveContributionRankType) -> Unit,
    onRefresh: () -> Unit,
    onUserClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveContributionRankType.entries.forEach { type ->
                    LiveRoomUnderlineOption(
                        text = type.label,
                        selected = type == selectedType,
                        onClick = { onSelectType(type) },
                    )
                }
            }
            LiveRoomIconButton(
                icon = BiliIcons.Refresh,
                label = "刷新贡献榜",
                onClick = onRefresh,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        when {
            loading && items.isEmpty() -> Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = colors.emphasis)
            }
            error != null && items.isEmpty() -> Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(error, style = TextStyles.caption, color = colors.textSecondary)
                LiveRoomTextAction(
                    text = "重试",
                    selected = true,
                    onClick = onRefresh,
                )
            }
            items.isEmpty() -> Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("暂无榜单数据", style = TextStyles.caption, color = colors.textSecondary)
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(items.size, key = { index -> items[index].uid.toString() + "_" + index }) { index ->
                    val entry = items[index]
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onUserClick(entry.uid) },
                                )
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = (index + 1).toString(),
                                style = TextStyles.nameCompact,
                                color = if (index < 3) colors.emphasis else colors.textSecondary,
                                modifier = Modifier.width(28.dp),
                            )
                            if (!entry.face.isNullOrBlank()) {
                                AsyncImage(
                                    model = entry.face,
                                    contentDescription = entry.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(36.dp).clip(CircleShape).background(colors.inset),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(36.dp).clip(CircleShape).background(colors.inset),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = entry.name.trim().take(1).ifBlank { "用" },
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = entry.name,
                                    style = TextStyles.bodyCompact,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!entry.medalName.isNullOrBlank()) {
                                    val badge = if (entry.medalLevel != null) {
                                        entry.medalName + " " + entry.medalLevel
                                    } else {
                                        entry.medalName
                                    }
                                    Text(
                                        text = badge,
                                        style = TextStyles.footnote,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (entry.score > 0L) {
                                Text(
                                    text = entry.score.toString(),
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(0.5.dp)
                                .background(colors.divider.copy(alpha = 0.55f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveRoomUnderlineOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier
            .widthIn(min = 58.dp)
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) colors.text else colors.textSecondary,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(2.dp)
                .background(if (selected) colors.text else Color.Transparent, RoundedCornerShape(1.dp)),
        )
    }
}

@Composable
private fun LiveChatList(
    messages: List<LiveChatMessage>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    dark: Boolean,
    onMention: (LiveChatMessage) -> Unit,
    onBlockUser: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Follow the newest message until the reader scrolls up. Stable keys keep the
    // reading position even as a full chat buffer drops messages from the head.
    var followLatest by remember(listState) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) followLatest = false
            else if (listState.layoutInfo.totalItemsCount > 0) followLatest = !listState.canScrollForward
        }
    }
    LaunchedEffect(messages.lastOrNull()?.stableKey, followLatest) {
        if (followLatest && messages.isNotEmpty() && !listState.isScrollInProgress) {
            listState.scrollToItem(messages.lastIndex)
        }
    }
    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            items(messages, key = { it.stableKey }) { message ->
                LiveChatRow(
                    message = message,
                    dark = dark,
                    onMention = onMention,
                    onBlockUser = onBlockUser,
                )
            }
        }
        if (!followLatest && listState.canScrollForward && !listState.isScrollInProgress) {
            LivePlayerTextAction(
                text = "回到最新",
                onClick = { followLatest = true },
                accent = true,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun LiveChatRow(
    message: LiveChatMessage,
    dark: Boolean,
    onMention: (LiveChatMessage) -> Unit,
    onBlockUser: (Long) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val baseColor = if (dark) Color.White else colors.text
    val secondary = if (dark) Color.White.copy(alpha = 0.72f) else colors.textSecondary
    val highlight = if (dark) Color.White else colors.accent
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        if (message.type == LiveMessageType.System || message.type == LiveMessageType.Unknown) {
            Text(
                text = message.text,
                style = TextStyles.footnote,
                color = secondary,
                modifier = Modifier.weight(1f),
            )
        } else {
            message.visibleMedalAt(System.currentTimeMillis() / 1000L)?.let { medal ->
                MedalBadge(medal)
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    message.uname?.takeIf { it.isNotBlank() }?.let { uname ->
                        Text(
                            text = uname,
                            style = TextStyles.footnote,
                            color = if (message.isSelf || message.isPaid) highlight else secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).clickable { onMention(message) },
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    message.replyUname?.takeIf { it.isNotBlank() }?.let { replyName ->
                        Text(
                            text = "@$replyName ",
                            style = TextStyles.replyDense,
                            color = highlight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (message.type == LiveMessageType.Gift) {
                    Text(
                        text = message.text.removePrefix("${message.uname.orEmpty()} "),
                        style = TextStyles.caption,
                        color = Color(0xFFFFB74D),
                    )
                } else if (message.type == LiveMessageType.Interact) {
                    Text(
                        text = message.interactType?.label ?: message.text,
                        style = TextStyles.footnote,
                        color = secondary,
                    )
                } else {
                    LiveChatContent(
                        message = message,
                        color = if (message.isSelf) colors.accent else baseColor,
                    )
                }
            }
            val uid = message.uid
            if (!message.isSelf && uid != null && uid > 0L) {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape)
                        .clickable(role = Role.Button) { onBlockUser(uid) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.MoreVert,
                        contentDescription = "屏蔽 ${message.uname ?: uid}",
                        tint = secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChatContent(
    message: LiveChatMessage,
    color: Color,
) {
    message.emote?.let { emote ->
        AsyncImage(
            model = emote.url,
            contentDescription = emote.unique,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(
                if (emote.width > 0 && emote.height > 0) {
                    (emote.width.coerceIn(28, 72) / 2).dp
                } else {
                    36.dp
                },
            ),
        )
        return
    }
    if (message.emotes.isEmpty()) {
        if (message.text.isNotBlank()) {
            Text(
                text = message.text,
                style = TextStyles.replyDense,
                color = color,
            )
        }
        return
    }
    val keys = message.emotes.keys
        .filter { it.isNotEmpty() }
        .sortedByDescending { it.length }
    if (keys.isEmpty()) {
        Text(text = message.text, style = TextStyles.replyDense, color = color)
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val text = message.text
        var cursor = 0
        while (cursor < text.length) {
            var bestPosition = -1
            var bestKey: String? = null
            for (key in keys) {
                val position = text.indexOf(key, cursor)
                if (position >= 0 && (bestPosition < 0 || position < bestPosition ||
                        (position == bestPosition && key.length > (bestKey?.length ?: 0)))
                ) {
                    bestPosition = position
                    bestKey = key
                }
            }
            if (bestPosition < 0 || bestKey == null) {
                Text(
                    text = text.substring(cursor),
                    style = TextStyles.replyDense,
                    color = color,
                )
                break
            }
            val matchedKey = bestKey ?: break
            if (bestPosition > cursor) {
                Text(
                    text = text.substring(cursor, bestPosition),
                    style = TextStyles.replyDense,
                    color = color,
                )
            }
            val emote = message.emotes[matchedKey]
            if (emote != null) {
                val side = if (emote.width > 0 && emote.height > 0) {
                    (emote.width.coerceIn(16, 64) / 2).dp
                } else {
                    22.dp
                }
                AsyncImage(
                    model = emote.url,
                    contentDescription = emote.keyOrUnique(matchedKey),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(side),
                )
            } else {
                Text(text = matchedKey, style = TextStyles.replyDense, color = color)
            }
            cursor = bestPosition + matchedKey.length
        }
    }
}

private fun LiveEmote.keyOrUnique(key: String): String = unique.ifBlank { key }

@Composable
private fun LiveInputBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    loggedIn: Boolean,
    sending: Boolean,
    message: String?,
    showEmotes: Boolean,
    onToggleEmotes: () -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        message?.takeIf { it.isNotBlank() }?.let { notice ->
            Text(
                text = notice,
                style = TextStyles.footnote,
                color = if (dark) LiveBerry else colors.warning,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (!loggedIn) {
            val navigator = LocalNavigator.current
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "登录后参与直播聊天",
                    style = TextStyles.bodyCompact,
                    color = if (dark) Color.White else colors.textSecondary,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                LiveRoomTextAction(
                    text = "去登录",
                    selected = true,
                    dark = dark,
                    onClick = { navigator.navigate(dev.biliglass.navigation.Login) },
                )
            }
            return@Column
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LiveRoomIconButton(
                icon = LivePlayerIcons.Emoji,
                label = if (showEmotes) "收起表情" else "展开表情",
                dark = dark,
                selected = showEmotes,
                onClick = onToggleEmotes,
            )
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = loggedIn,
                singleLine = true,
                textStyle = TextStyles.bodyCompact.copy(color = if (dark) Color.White else colors.text),
                cursorBrush = SolidColor(if (dark) Color.White else colors.emphasis),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (draft.isNotBlank() && !sending) onSend() }),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (dark) Color.White.copy(alpha = 0.13f) else colors.searchField)
                    .padding(horizontal = 14.dp)
                    .testTag("live_message_input"),
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "发送弹幕…",
                                style = TextStyles.bodyCompact,
                                color = if (dark) Color.White.copy(alpha = 0.56f) else colors.onSearchField,
                            )
                        }
                        inner()
                    }
                },
            )
            val canSend = draft.isNotBlank() && !sending
            Box(
                modifier = Modifier
                    .widthIn(min = 52.dp)
                    .heightIn(min = 48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = canSend,
                        role = Role.Button,
                        onClick = onSend,
                    )
                    .semantics { contentDescription = if (sending) "发送中" else "发送弹幕" },
                contentAlignment = Alignment.Center,
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = LiveBerry,
                    )
                } else {
                    Icon(
                        imageVector = LivePlayerIcons.Send,
                        contentDescription = null,
                        tint = when {
                            canSend -> LiveBerry
                            dark -> Color.White.copy(alpha = 0.34f)
                            else -> colors.textDisabled
                        },
                        modifier = Modifier.size(23.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveEmoteStrip(
    emotes: List<LiveEmote>,
    onPick: (LiveEmote) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        emotes.take(60).forEach { emote ->
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onPick(emote) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = emote.url,
                    contentDescription = emote.unique,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveFullscreenRoom(
    controller: LiveRoomController,
    state: LiveRoomUiState,
    chatMessages: List<LiveChatMessage>,
    superChats: List<SuperChatMessage>,
    fullscreenSuperChat: SuperChatMessage?,
    settings: LiveSettingsData,
    connection: LiveConnectionStatus,
    chatTab: Int,
    chatRailVisible: Boolean,
    onToggleChatRail: () -> Unit,
    onChatTab: (Int) -> Unit,
    showEmotes: Boolean,
    onToggleEmotes: () -> Unit,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onMention: (LiveChatMessage) -> Unit,
    onMentionName: (String) -> Unit,
    onPickEmote: (LiveEmote) -> Unit,
    onDismissSuperChat: () -> Unit,
    onBlockUser: (Long) -> Unit,
    onExitFullscreen: () -> Unit,
    onOpenSettings: () -> Unit,
    sleepTimerDeadlineMillis: Long? = null,
    onSetSleepTimerDeadline: ((Long?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("live_fullscreen"),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            val railWidth = if (chatRailVisible) {
                (maxWidth * 0.32f).coerceIn(220.dp, 340.dp)
            } else {
                0.dp
            }
            val playerFraction = if (maxWidth > 0.dp) {
                ((maxWidth - railWidth) / maxWidth).coerceIn(0.4f, 1f)
            } else {
                1f
            }
            val railListState = rememberLazyListState()
            val fullTab = if (chatTab == 1) 1 else 0

            LivePlayerStage(
                controller = controller,
                state = state,
                settings = settings,
                chatMessages = chatMessages,
                modifier = Modifier.fillMaxSize(),
                isFullscreen = true,
                rightInset = if (chatRailVisible) railWidth else 0.dp,
                connection = connection,
                chatRailVisible = chatRailVisible,
                onToggleChatRail = onToggleChatRail,
                onToggleFullscreen = onExitFullscreen,
                onExitFullscreen = onExitFullscreen,
                sleepTimerDeadlineMillis = sleepTimerDeadlineMillis,
                onSetSleepTimerDeadline = onSetSleepTimerDeadline,
                onOpenSettings = onOpenSettings,
            )

            if (settings.fullScreenSuperChatEnabled) {
                fullscreenSuperChat?.let { item ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 18.dp, bottom = 78.dp)
                            .fillMaxWidth((playerFraction * settings.superChatWidthFraction).coerceIn(0.18f, 0.8f))
                            .graphicsLayer {
                                alpha = settings.superChatOpacity
                                scaleX = settings.superChatScale
                                scaleY = settings.superChatScale
                                transformOrigin = TransformOrigin(0f, 1f)
                            },
                    ) {
                        SuperChatCard(
                            item = item,
                            compact = true,
                            modifier = Modifier.fillMaxWidth(),
                            onUserClick = { onMentionName(item.uname) },
                            onBlockUser = { onBlockUser(item.uid) },
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(44.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onDismissSuperChat,
                                )
                                .semantics { contentDescription = "关闭 SuperChat 浮层" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.62f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = BiliIcons.Close,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = chatRailVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(railWidth),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.58f),
                                    Color.Black.copy(alpha = 0.90f),
                                ),
                            ),
                        )
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false).consume()
                            }
                        },
                ) {
                    LiveChatTabBar(
                        selected = fullTab,
                        chatCount = chatMessages.size,
                        superChatCount = superChats.size,
                        showRank = false,
                        dark = true,
                        onSelect = onChatTab,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    if (fullTab == 0) {
                        LiveChatList(
                            messages = chatMessages,
                            listState = railListState,
                            dark = true,
                            onMention = onMention,
                            onBlockUser = onBlockUser,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        SuperChatPanel(
                            queue = superChats,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            onUserClick = { onMentionName(it.uname) },
                            onBlockUser = { onBlockUser(it.uid) },
                        )
                    }
                    if (state.loggedIn && showEmotes) {
                        if (state.emotes.isEmpty()) {
                            Text(
                                "暂无可用表情",
                                style = TextStyles.footnote,
                                color = Color.White.copy(alpha = 0.68f),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        } else {
                            LiveEmoteStrip(
                                emotes = state.emotes,
                                onPick = onPickEmote,
                            )
                        }
                    }
                    LiveInputBar(
                        draft = draft,
                        onDraftChange = onDraftChange,
                        onSend = onSend,
                        loggedIn = state.loggedIn,
                        sending = state.sending,
                        message = state.sendMessage,
                        showEmotes = showEmotes,
                        onToggleEmotes = onToggleEmotes,
                        dark = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveRoomIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    dark: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val tint = when {
        !enabled -> if (dark) Color.White.copy(alpha = 0.32f) else colors.textDisabled
        selected -> LiveBerry
        dark -> Color.White
        else -> colors.text
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun LiveRoomTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    dark: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val color = when {
        !enabled -> if (dark) Color.White.copy(alpha = 0.32f) else colors.textDisabled
        selected -> LiveBerry
        dark -> Color.White
        else -> colors.text
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 52.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = text }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = color,
            maxLines = 1,
        )
    }
}

private fun connectionLabel(status: LiveConnectionStatus): String = when (status.phase) {
    LiveConnectionPhase.Idle -> "未连接弹幕"
    LiveConnectionPhase.Connecting -> "弹幕连接中"
    LiveConnectionPhase.Authenticated -> "弹幕已连接"
    LiveConnectionPhase.Reconnecting -> "弹幕重连中(" + status.attempt + ")"
    LiveConnectionPhase.Closed -> "弹幕已断开"
    LiveConnectionPhase.Failed -> "弹幕连接失败"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
