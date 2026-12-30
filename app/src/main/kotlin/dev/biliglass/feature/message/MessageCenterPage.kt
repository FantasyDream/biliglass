package dev.biliglass.feature.message

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.Divider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.message.MessageCursor
import dev.biliglass.data.message.MessageNoticeKind
import dev.biliglass.data.message.MessageNotification
import dev.biliglass.data.message.MessageOutboxStore
import dev.biliglass.data.message.MessageRepository
import dev.biliglass.data.message.MessageSyncManager
import dev.biliglass.data.message.LikeDetailPage
import dev.biliglass.data.message.SyncAccount
import dev.biliglass.data.message.WhisperSession
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.Navigator
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MessageCenterPage(
    initialTab: String = "reply",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    val repo = remember { MessageRepository(app.httpClients) }
    val outboxStore = remember { MessageOutboxStore(File(context.filesDir, "message/outbox.json")) }
    val manager = remember {
        MessageSyncManager(
            gateway = repo,
            outboxStore = outboxStore,
            accountProvider = {
                val snapshot = app.accountStore.snapshot(AccountRole.Main)
                if (snapshot.isAuthenticated && snapshot.accountId != null) {
                    SyncAccount(snapshot.accountId, snapshot.epoch)
                } else {
                    null
                }
            },
        )
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainSession = sessions[AccountRole.Main]
    val loggedIn = mainSession?.isAuthenticated == true
    val syncState by manager.state.collectAsStateWithLifecycle()
    val device by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    var activeFeed by remember(initialTab) { mutableStateOf(messageFeedFromTab(initialTab)) }
    var items by remember { mutableStateOf<List<MessageNotification>>(emptyList()) }
    var cursor by remember { mutableStateOf<MessageCursor?>(null) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var feedGeneration by remember { mutableIntStateOf(0) }
    var showWhispers by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var likeDetailNotification by remember { mutableStateOf<MessageNotification?>(null) }
    var selectedWhisper by remember { mutableStateOf<WhisperSession?>(null) }

    DisposableEffect(manager) {
        onDispose { manager.stopPolling() }
    }

    LaunchedEffect(mainSession?.accountId, mainSession?.epoch, loggedIn) {
        val session = mainSession
        val accountId = session?.accountId
        if (session == null || accountId == null) {
            manager.clearMemory()
        } else {
            val account = SyncAccount(accountId, session.epoch)
            manager.switchAccount(account)
            manager.refreshOnce()
            manager.startPolling(scope, 15_000L)
        }
    }

    LaunchedEffect(activeFeed, reloadKey, loggedIn, mainSession?.accountId, mainSession?.epoch) {
        feedGeneration += 1
        val feed = activeFeed
        if (!loggedIn || feed == null) {
            items = emptyList()
            cursor = null
            hasMore = false
            loading = false
            errorMessage = null
            return@LaunchedEffect
        }
        loading = true
        loadingMore = false
        errorMessage = null
        items = emptyList()
        cursor = null
        hasMore = false
        when (val result = repo.loadNotifications(feed, cursor = null)) {
            is ApiResult.Success -> {
                var loaded = result.value.items
                if (feed == MessageNoticeKind.System && loaded.isNotEmpty()) {
                    // System notifications expose only a monotonic cursor, so viewing the first
                    // page advances the cursor just like the reference web client does.
                    if (repo.markAllRead(MessageNoticeKind.System, loaded) is WriteOutcome.Confirmed) {
                        loaded = loaded.map { it.copy(isUnread = false) }
                        manager.refreshOnce()
                    }
                }
                items = loaded
                cursor = result.value.cursor
                hasMore = result.value.hasMore
            }
            is ApiResult.Failure -> errorMessage = result.error.message
        }
        loading = false
    }

    if (showWhispers) {
        WhisperListPage(
            modifier = modifier,
            onBack = { showWhispers = false },
        )
        return
    }
    selectedWhisper?.let { session ->
        WhisperDetailPage(
            talkerId = session.talkerId,
            name = session.name,
            modifier = modifier,
            onBack = { selectedWhisper = null },
        )
        return
    }
    if (showSettings) {
        MessageSettingsPage(
            modifier = modifier,
            onBack = { showSettings = false },
        )
        return
    }
    likeDetailNotification?.let { notification ->
        LikeDetailScreen(
            notification = notification,
            repo = repo,
            modifier = modifier,
            onBack = { likeDetailNotification = null },
            onOpenTarget = { navigateNotification(navigator, notification) },
            onOpenUser = { mid -> navigator.navigate(MemberSpace(mid)) },
        )
        return
    }

    fun unreadFor(target: MessageNoticeKind): Int = when (target) {
        MessageNoticeKind.Reply -> syncState.unread.reply
        MessageNoticeKind.Mention -> syncState.unread.mention
        MessageNoticeKind.Like -> syncState.unread.like
        MessageNoticeKind.System -> syncState.unread.system
    }

    fun loadMore() {
        val feed = activeFeed ?: return
        val nextCursor = cursor ?: return
        if (loading || loadingMore || !hasMore) return
        val generation = feedGeneration
        loadingMore = true
        scope.launch {
            try {
                when (val result = repo.loadNotifications(feed, cursor = nextCursor)) {
                    is ApiResult.Success -> {
                        if (generation != feedGeneration || activeFeed != feed) return@launch
                        items = (items + result.value.items).distinctBy { it.kind to it.id }
                        cursor = result.value.cursor
                        hasMore = result.value.hasMore && result.value.items.isNotEmpty()
                    }
                    is ApiResult.Failure -> {
                        if (generation == feedGeneration && activeFeed == feed) {
                            actionMessage = result.error.message
                        }
                    }
                }
            } finally {
                loadingMore = false
            }
        }
    }

    fun markAllRead() {
        if (!loggedIn) return
        scope.launch {
            val current = activeFeed
            val generation = feedGeneration
            val targets = current?.let { listOf(it) } ?: MessageNoticeKind.entries
            var confirmed = 0
            var failure: String? = null
            targets.forEach { target ->
                val outcome = repo.markAllRead(target, if (target == current) items else emptyList())
                when (outcome) {
                    is WriteOutcome.Confirmed -> confirmed++
                    is WriteOutcome.Rejected -> failure = outcome.error.message
                    is WriteOutcome.Uncertain -> failure = "已读状态未确认，请稍后刷新确认"
                }
            }
            if (current != null && confirmed > 0 && generation == feedGeneration && activeFeed == current) {
                items = items.map { it.copy(isUnread = false) }
            }
            if (confirmed > 0) {
                actionMessage = if (current != null) "已将当前分类标记为已读" else "已将通知标记为已读"
                manager.refreshOnce()
            } else if (failure != null) {
                actionMessage = failure
            }
        }
    }

    fun deleteNotification(notification: MessageNotification) {
        scope.launch {
            when (val outcome = repo.deleteNotification(notification.kind, notification.id)) {
                is WriteOutcome.Confirmed -> {
                    items = items.filterNot { it.id == notification.id && it.kind == notification.kind }
                    manager.refreshOnce()
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "删除状态未确认，请刷新确认"
            }
        }
    }

    val blocked = device.message.blockedKeywords
    val visibleItems = items.filterNot { item ->
        blocked.any { keyword -> item.title.contains(keyword, ignoreCase = true) || item.content.contains(keyword, ignoreCase = true) }
    }
    val hiddenCount = items.size - visibleItems.size
    val visibleWhisperSessions = syncState.sessions
        .filter { device.message.showUnfollowed || it.isFollowed }
        .filterNot { session ->
            blocked.any { keyword ->
                session.lastMessagePreview.contains(keyword, ignoreCase = true) ||
                    session.name.contains(keyword, ignoreCase = true)
            }
        }
        .take(6)
    val currentFeed = activeFeed

    GlassPageScaffold(
        title = "消息",
        modifier = modifier,
        onBack = onBack,
        actionsInCapsule = false,
        actions = {
            if (loggedIn) GlassTextButton(text = "全部已读", onClick = { markAllRead() })
            GlassIconButton(BiliIcons.Settings, "消息设置", { showSettings = true })
        },
    ) { padding ->
        if (!loggedIn) {
            dev.biliglass.feature.account.SignInPrompt(
                title = "登录后查看消息",
                message = "查看回复、赞、提及、私信和系统通知。",
                icon = dev.biliglass.designsystem.components.BiliIcons.Comment,
                modifier = Modifier.padding(padding),
                onLogin = { navigator.navigate(Login) },
            )
            return@GlassPageScaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "message_quick_entries") {
                MessageQuickEntryRow(
                    active = activeFeed,
                    unreadCountFor = { target -> if (device.messageShowSourceBadge) unreadFor(target) else 0 },
                    onSelect = { target ->
                        activeFeed = if (activeFeed == target) null else target
                    },
                )
            }
            if (currentFeed == null) {
                item(key = "whisper_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "私信",
                            style = TextStyles.nameCompact,
                            color = colors.text,
                            modifier = Modifier.weight(1f),
                        )
                        if (device.messageShowSourceBadge && syncState.unread.whispers > 0) {
                            Text(
                                text = "${syncState.unread.whispers} 条未读",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                            )
                        }
                        GlassTextButton(
                            text = "全部私信",
                            onClick = { showWhispers = true },
                            color = colors.textSecondary,
                        )
                    }
                }
                actionMessage?.let { message -> item(key = "whisper_action_message") { StatusBanner(message) } }
                if (syncState.lastError != null && actionMessage == null) {
                    item(key = "whisper_sync_error") {
                        StatusBanner("同步提示：${syncState.lastError}", isError = true)
                    }
                }
                if (visibleWhisperSessions.isEmpty()) {
                    item(key = "whisper_empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = if (syncState.accountId == null) "正在同步私信…" else "暂无私信会话",
                                style = TextStyles.bodyCompact,
                                color = colors.textSecondary,
                            )
                            if (syncState.accountId != null) {
                                GlassButton(
                                    text = "打开私信",
                                    prominent = false,
                                    onClick = { showWhispers = true },
                                )
                            }
                        }
                    }
                } else {
                    items(visibleWhisperSessions, key = { "whisper:${it.talkerId}" }) { session ->
                        WhisperSummaryRow(
                            session = session,
                            showUnread = device.messageShowSourceBadge,
                            onClick = { selectedWhisper = session },
                        )
                    }
                }
            } else {
                item(key = "message_feed_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassChip(text = "‹ 私信", onClick = { activeFeed = null })
                        Text(
                            text = messageFeedLabel(currentFeed),
                            style = TextStyles.label,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val feedUnread = if (device.messageShowSourceBadge) unreadFor(currentFeed) else 0
                        if (feedUnread > 0) {
                            Text(
                                text = "$feedUnread 条未读",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
                actionMessage?.let { message -> item(key = "feed_action_message") { StatusBanner(message) } }
                if (hiddenCount > 0) {
                    item(key = "feed_hidden") { StatusBanner("已按屏蔽关键词隐藏 $hiddenCount 条通知") }
                }
                if (syncState.lastError != null && actionMessage == null) {
                    item(key = "feed_sync_error") { StatusBanner("同步提示：${syncState.lastError}", isError = true) }
                }
                if (loading) {
                    item(key = "feed_loading") {
                        EmptyStateCard(title = "正在加载消息", message = "正在获取${currentFeed.label}通知…")
                    }
                } else if (errorMessage != null) {
                    item(key = "feed_error") {
                        EmptyStateCard(
                            title = "消息加载失败",
                            message = errorMessage.orEmpty(),
                            actionText = "重试",
                            onAction = { reloadKey++ },
                        )
                    }
                } else if (visibleItems.isEmpty()) {
                    item {
                        EmptyStateCard(
                            title = "暂无${currentFeed.label}消息",
                            message = if (hiddenCount > 0) "全部消息已被屏蔽关键词隐藏，可在消息设置中调整。" else "有新消息时会显示在这里。",
                        )
                    }
                } else {
                    items(visibleItems, key = { "${it.kind.id}:${it.id}" }) { notification ->
                        NotificationCard(
                            notification = notification,
                            onClick = {
                                if (notification.isUnread) {
                                    scope.launch {
                                        when (val outcome = repo.markNotificationRead(notification)) {
                                            is WriteOutcome.Confirmed -> {
                                                items = items.map {
                                                    if (it.id == notification.id && it.kind == notification.kind) {
                                                        it.copy(isUnread = false)
                                                    } else {
                                                        it
                                                    }
                                                }
                                                manager.refreshOnce()
                                            }
                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                            is WriteOutcome.Uncertain -> actionMessage = "单条已读状态未确认，请稍后刷新确认"
                                        }
                                    }
                                }
                                val isMultiLike = notification.kind == MessageNoticeKind.Like &&
                                    (notification.likeCount ?: 1) > 1
                                if (isMultiLike) {
                                    likeDetailNotification = notification
                                } else {
                                    navigateNotification(navigator, notification)
                                }
                            },
                            onDelete = { deleteNotification(notification) },
                            onToggleNotice = if (notification.kind == MessageNoticeKind.Like) {
                                {
                                    val mute = notification.noticeState != 1
                                    scope.launch {
                                        when (val outcome = repo.setNotificationNotice(notification.id, mute)) {
                                            is WriteOutcome.Confirmed -> {
                                                items = items.map {
                                                    if (it.id == notification.id && it.kind == notification.kind) {
                                                        it.copy(noticeState = if (mute) 1 else 0)
                                                    } else {
                                                        it
                                                    }
                                                }
                                            }
                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                            is WriteOutcome.Uncertain -> actionMessage = "通知设置状态未确认，请稍后刷新确认"
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                    item(key = "feed_footer") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                loadingMore -> Text("正在加载更多…", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                                hasMore -> GlassButton(text = "加载更多", prominent = false, onClick = { loadMore() })
                                else -> Text("已加载全部", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationCard(
    notification: MessageNotification,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onToggleNotice: (() -> Unit)?,
) {
    val colors = ExtendedTheme.colors
    var menuOpen by remember(notification.kind, notification.id) { mutableStateOf(false) }
    val interaction = remember(notification.kind, notification.id) { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CommunityAvatar(notification.avatar ?: notification.imageUrl, notification.title, size = 40.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = notification.title,
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (notification.isUnread) {
                        Text(text = "未读", style = TextStyles.micro, color = colors.textSecondary)
                    }
                }
                Text(
                    text = notification.content.ifBlank { "点击查看详情" },
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val time = notification.timeMillis?.let { formatMessageTime(it) } ?: notification.timeText.orEmpty()
                if (time.isNotBlank()) {
                    Text(time, style = TextStyles.footnote, color = colors.textSecondary)
                }
            }
            Box {
                GlassIconButton(
                    icon = BiliIcons.MoreVert,
                    contentDescription = "更多操作",
                    onClick = { menuOpen = true },
                )
                GlassDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    onToggleNotice?.let { toggle ->
                        GlassDropdownItem(
                            text = if (notification.noticeState == 1) "接收通知" else "不再通知",
                            onClick = {
                                menuOpen = false
                                toggle()
                            },
                        )
                    }
                    GlassDropdownItem(
                        text = "删除",
                        destructive = true,
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
        Divider(
            color = colors.divider,
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = 50.dp),
        )
    }
}

@Composable
private fun MessageQuickEntryRow(
    active: MessageNoticeKind?,
    unreadCountFor: (MessageNoticeKind) -> Int,
    onSelect: (MessageNoticeKind) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        MessageNoticeKind.entries.forEach { kind ->
            val selected = active == kind
            val count = unreadCountFor(kind)
            val interaction = remember(kind) { MutableInteractionSource() }
            val iconTint = if (selected) colors.onInvertChip else colors.text
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(Corners.md)
                    .selectable(
                        selected = selected,
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(Corners.md),
                        role = Role.Tab,
                        onClick = { onSelect(kind) },
                    )
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .hyperOsControlSurface(shape = Corners.full, selected = selected),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (kind) {
                            MessageNoticeKind.Reply -> Icon(
                                imageVector = BiliIcons.Comment,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(20.dp),
                            )
                            MessageNoticeKind.Mention -> Text(
                                text = "@",
                                style = TextStyles.title,
                                color = iconTint,
                            )
                            MessageNoticeKind.Like -> Icon(
                                imageVector = BiliIcons.Favorite,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(20.dp),
                            )
                            MessageNoticeKind.System -> Icon(
                                imageVector = NoticeBellIcon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (count > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 2.dp, y = (-2).dp)
                                .size(14.dp)
                                .clip(Corners.full)
                                .background(colors.background, Corners.full)
                                .padding(3.dp)
                                .clip(Corners.full)
                                .background(colors.emphasis, Corners.full),
                        )
                    }
                }
                Text(
                    text = messageFeedLabel(kind),
                    style = TextStyles.footnote.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (selected) colors.text else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun WhisperSummaryRow(
    session: WhisperSession,
    showUnread: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember(session.talkerId) { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WhisperSessionContent(session = session, showUnread = showUnread)
        }
        Divider(
            color = colors.divider,
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = 56.dp),
        )
    }
}

private val NoticeBellIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "NoticeBell",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = PathParser().parsePathString(
                "M12,4 C9,4 7,6 7,9 L7,14 L5,17 L19,17 L17,14 L17,9 C17,6 15,4 12,4 Z " +
                    "M10,19 C10,20.1 10.9,21 12,21 C13.1,21 14,20.1 14,19",
            ).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

private fun messageFeedLabel(kind: MessageNoticeKind): String = when (kind) {
    MessageNoticeKind.Reply -> "回复我的"
    MessageNoticeKind.Mention -> "@我"
    MessageNoticeKind.Like -> "收到的赞"
    MessageNoticeKind.System -> "系统通知"
}

private fun messageFeedFromTab(tab: String?): MessageNoticeKind? = when (tab?.lowercase(Locale.ROOT)) {
    "reply", "replies", "comment", "comments" -> MessageNoticeKind.Reply
    "at", "mention" -> MessageNoticeKind.Mention
    "like" -> MessageNoticeKind.Like
    "system", "sys" -> MessageNoticeKind.System
    else -> null
}

private fun formatMessageTime(millis: Long): String = runCatching {
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}.getOrDefault("")

private fun navigateNotification(navigator: Navigator, item: MessageNotification) {
    val uri = item.targetUri.orEmpty()
    if (uri.startsWith("?")) return
    val targetId = item.targetId.orEmpty()
    val kind = item.targetKind.orEmpty()
    val combined = "$kind $uri $targetId"
    val commentOid = item.commentOid
    if (commentOid != null && commentOid > 0L) {
        when (item.commentType) {
            1 -> {
                navigator.navigate(
                    VideoDetail(
                        aid = commentOid,
                        commentRootRpid = item.commentRootRpid,
                        commentDialogRpid = item.commentDialogRpid,
                    ),
                )
                return
            }
            11, 17 -> {
                navigator.navigate(DynamicDetail(commentOid.toString()))
                return
            }
            12 -> {
                val enterUri = runCatching { Uri.parse(uri).getQueryParameter("enterUri") }.getOrNull()
                val dynId = Regex("(\\d+)(?:[/?]|$)").find(enterUri.orEmpty())?.groupValues?.getOrNull(1)
                if (dynId != null) navigator.navigate(DynamicDetail(dynId)) else navigator.navigate(ArticleDetail(commentOid))
                return
            }
            else -> if (kind.equals("video", ignoreCase = true) || kind.equals("archive", ignoreCase = true)) {
                navigator.navigate(
                    VideoDetail(
                        aid = commentOid,
                        commentRootRpid = item.commentRootRpid,
                        commentDialogRpid = item.commentDialogRpid,
                    ),
                )
                return
            }
        }
    }
    if (kind.equals("video", ignoreCase = true) || kind.equals("archive", ignoreCase = true)) {
        val direct = targetId.toLongOrNull()
        if (direct != null && direct > 0L) {
            navigator.navigate(VideoDetail(aid = direct))
            return
        }
    }
    if (kind.equals("article", ignoreCase = true) || kind.equals("read", ignoreCase = true)) {
        val direct = targetId.toLongOrNull()
        if (direct != null && direct > 0L) {
            navigator.navigate(ArticleDetail(direct))
            return
        }
    }
    if (kind.equals("dynamic", ignoreCase = true) || kind.equals("opus", ignoreCase = true)) {
        if (targetId.isNotBlank()) {
            navigator.navigate(DynamicDetail(targetId))
            return
        }
    }
    Regex("(?:read/cv|/article/|/cv)(\\d+)").find(combined)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(ArticleDetail(it))
        return
    }
    Regex("(?:video/|aid=|/av)(BV[0-9A-Za-z]+)").find(combined)?.groupValues?.getOrNull(1)?.let {
        navigator.navigate(VideoDetail(bvid = it))
        return
    }
    Regex("\\b(BV[0-9A-Za-z]{6,})\\b").find(combined)?.groupValues?.getOrNull(1)?.let {
        navigator.navigate(VideoDetail(bvid = it))
        return
    }
    Regex("(?:video/av|/av|aid=)(\\d+)").find(combined)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(VideoDetail(aid = it))
        return
    }
    Regex("(?:bilibili://video/|video/)(\\d+)").find(combined)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        if (!combined.contains("BV")) {
            navigator.navigate(VideoDetail(aid = it))
            return
        }
    }
    Regex("(?:t\\.bilibili\\.com/|dynamic/|dyn_id=|id=)([0-9A-Za-z_]+)").find(combined)?.groupValues?.getOrNull(1)?.let {
        if (combined.contains("dynamic") || combined.contains("dyn_id") || uri.contains("t.bilibili.com")) {
            navigator.navigate(DynamicDetail(it))
            return
        }
    }
    Regex("(?:space\\.bilibili\\.com/|member/|mid=)(\\d+)").find(combined)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(MemberSpace(it))
        return
    }
    if (uri.startsWith("http://") || uri.startsWith("https://")) {
        navigator.navigate(Web(uri))
        return
    }
    val userId = item.userMid
    if (userId != null && userId > 0L) navigator.navigate(MemberSpace(userId))
}

@Composable
private fun LikeDetailScreen(
    notification: MessageNotification,
    repo: MessageRepository,
    modifier: Modifier,
    onBack: () -> Unit,
    onOpenTarget: () -> Unit,
    onOpenUser: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var items by remember(notification.id) { mutableStateOf<List<dev.biliglass.data.message.LikeDetailItem>>(emptyList()) }
    var page by remember(notification.id) { mutableIntStateOf(1) }
    var lastMid by remember(notification.id) { mutableStateOf(0L) }
    var hasMore by remember(notification.id) { mutableStateOf(false) }
    var loading by remember(notification.id) { mutableStateOf(true) }
    var loadingMore by remember(notification.id) { mutableStateOf(false) }
    var error by remember(notification.id) { mutableStateOf<String?>(null) }
    var cardTitle by remember(notification.id) { mutableStateOf<String?>(null) }
    var reloadKey by remember(notification.id) { mutableIntStateOf(0) }

    fun apply(result: ApiResult<LikeDetailPage>, append: Boolean) {
        when (result) {
            is ApiResult.Success -> {
                val incoming = result.value.items
                val previousSize = items.size
                items = if (append) (items + incoming).distinctBy { it.user.mid } else incoming
                lastMid = result.value.lastMid
                cardTitle = result.value.title ?: cardTitle
                val total = notification.likeCount
                val grew = !append || items.size > previousSize
                hasMore = incoming.isNotEmpty() && grew && (total == null || items.size < total)
                error = null
            }
            is ApiResult.Failure -> error = result.error.message
        }
    }

    LaunchedEffect(notification.id, reloadKey) {
        loading = true
        error = null
        apply(repo.loadLikeDetail(notification.id, page = 1, lastMid = 0L), append = false)
        loading = false
    }

    GlassPageScaffold(title = "点赞详情", modifier = modifier, onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenTarget) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(cardTitle ?: notification.content.ifBlank { "查看原内容" }, style = TextStyles.nameCompact, color = ExtendedTheme.colors.text)
                        Text("点击查看被赞内容", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                    }
                }
            }
            if (items.isNotEmpty()) {
                error?.let { message -> item { StatusBanner(message, isError = true) } }
            }
            if (loading) {
                item { EmptyStateCard(title = "正在加载", message = "正在获取点赞用户…") }
            } else if (items.isEmpty() && error == null) {
                item { EmptyStateCard(title = "暂无点赞用户", message = "稍后刷新重试。") }
            } else if (items.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "点赞用户加载失败",
                        message = error.orEmpty(),
                        actionText = "重试",
                        onAction = { reloadKey++ },
                    )
                }
            } else {
                items(items, key = { it.user.mid }) { entry ->
                    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = { onOpenUser(entry.user.mid) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CommunityAvatar(entry.user.avatar, entry.user.nickname, size = 40.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.user.nickname, style = TextStyles.nameCompact, color = ExtendedTheme.colors.text)
                                Text("UID ${entry.user.mid}", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                            }
                            entry.likeTimeSeconds?.let { seconds ->
                                Text(
                                    text = formatMessageTime(seconds * 1000L),
                                    style = TextStyles.footnote,
                                    color = ExtendedTheme.colors.textSecondary,
                                )
                            }
                        }
                    }
                }
                if (hasMore) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            GlassButton(
                                text = if (loadingMore) "加载中…" else "加载更多",
                                prominent = false,
                                enabled = !loadingMore,
                                onClick = {
                                    if (loadingMore) return@GlassButton
                                    loadingMore = true
                                    scope.launch {
                                        val next = page + 1
                                        val result = repo.loadLikeDetail(notification.id, page = next, lastMid = lastMid)
                                        if (result is ApiResult.Success) page = next
                                        apply(result, append = true)
                                        loadingMore = false
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
