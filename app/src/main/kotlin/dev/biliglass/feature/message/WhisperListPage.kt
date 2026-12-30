package dev.biliglass.feature.message

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.message.MessageOutboxStore
import dev.biliglass.data.message.MessageRepository
import dev.biliglass.data.message.MessageSessionLocalPrefs
import dev.biliglass.data.message.MessageSessionPrefsStore
import dev.biliglass.data.message.MessageSyncManager
import dev.biliglass.data.message.SyncAccount
import dev.biliglass.data.message.WhisperSession
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class WhisperFilter(val label: String) {
    All("全部"),
    Unread("未读"),
    Muted("免打扰"),
    Folded("已折叠"),
}

@Composable
fun WhisperListPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { MessageRepository(app.httpClients) }
    val outboxStore = remember { MessageOutboxStore(File(context.filesDir, "message/outbox.json")) }
    val sessionPrefsStore = remember { MessageSessionPrefsStore(File(context.filesDir, "message/session_prefs.json")) }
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
    val sessionsState by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainSession = sessionsState[AccountRole.Main]
    val loggedIn = mainSession?.isAuthenticated == true
    val syncState by manager.state.collectAsStateWithLifecycle()
    val device by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    var filter by remember { mutableStateOf(WhisperFilter.All) }
    var foldedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var blockedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<WhisperSession?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var prefsLoadedFor by remember { mutableStateOf<Long?>(null) }

    DisposableEffect(manager) {
        onDispose { manager.stopPolling() }
    }

    LaunchedEffect(mainSession?.accountId, mainSession?.epoch, loggedIn) {
        val session = mainSession
        val accountId = session?.accountId
        if (!loggedIn || session == null || accountId == null) {
            manager.clearMemory()
        } else {
            manager.switchAccount(SyncAccount(accountId, session.epoch))
            manager.refreshOnce()
            manager.startPolling(scope, 15_000L)
        }
    }

    LaunchedEffect(mainSession?.accountId, loggedIn) {
        val accountId = mainSession?.accountId
        if (!loggedIn || accountId == null) {
            foldedIds = emptySet()
            blockedIds = emptySet()
            prefsLoadedFor = null
            return@LaunchedEffect
        }
        if (prefsLoadedFor == accountId) return@LaunchedEffect
        val prefs = sessionPrefsStore.load(accountId)
        foldedIds = prefs.foldedIds
        blockedIds = prefs.blockedIds
        prefsLoadedFor = accountId
    }

    val currentSelected = selected
    if (currentSelected != null) {
        WhisperDetailPage(
            talkerId = currentSelected.talkerId,
            name = currentSelected.name,
            modifier = modifier,
            onBack = { selected = null },
        )
        return
    }
    if (showSettings) {
        MessageSettingsPage(modifier = modifier, onBack = { showSettings = false })
        return
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            manager.refreshOnce()
            refreshing = false
        }
    }

    fun updateAfter(
        action: suspend () -> WriteOutcome<Unit>,
        success: String,
        onConfirmed: () -> Unit = {},
    ) {
        scope.launch {
            when (val outcome = action()) {
                is WriteOutcome.Confirmed -> {
                    onConfirmed()
                    actionMessage = success
                    manager.refreshOnce()
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "$success：状态未确认，请刷新确认"
            }
        }
    }

    val blockedKeywords = device.message.blockedKeywords
    val filteredByPrefs = syncState.sessions
        .filter { device.message.showUnfollowed || it.isFollowed }
        .filterNot { session ->
            blockedKeywords.any { keyword -> session.lastMessagePreview.contains(keyword, ignoreCase = true) }
        }
    val keywordHiddenCount = syncState.sessions.size - filteredByPrefs.size
    val folded = filteredByPrefs.filter { it.talkerId in foldedIds }
    val unfolded = filteredByPrefs.filterNot { it.talkerId in foldedIds }
    val visible = when (filter) {
        WhisperFilter.All -> unfolded
        WhisperFilter.Unread -> unfolded.filter { it.unreadCount > 0 }
        WhisperFilter.Muted -> unfolded.filter { it.isMuted }
        WhisperFilter.Folded -> folded
    }

    GlassPageScaffold(
        title = "私信",
        modifier = modifier,
        onBack = onBack,
        actions = {
            GlassIconButton(
                icon = BiliIcons.Refresh,
                contentDescription = if (refreshing) "刷新中" else "刷新私信",
                onClick = { if (!refreshing) refresh() },
            )
            GlassIconButton(BiliIcons.Settings, "私信设置", { showSettings = true })
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WhisperFilter.entries.forEach { item ->
                        GlassChip(
                            text = when (item) {
                                WhisperFilter.Folded -> "已折叠 (${folded.size})"
                                else -> item.label
                            },
                            selected = filter == item,
                            onClick = { filter = item },
                        )
                    }
                }
            }
            actionMessage?.let { item { StatusBanner(it) } }
            if (syncState.lastError != null && actionMessage == null) {
                item { StatusBanner("同步提示：${syncState.lastError}", isError = true) }
            }
            if (keywordHiddenCount > 0) {
                item { StatusBanner("已按屏蔽关键词或未关注过滤隐藏 $keywordHiddenCount 个会话") }
            }
            if (!loggedIn) {
                item {
                    EmptyStateCard(
                        title = "登录后查看私信",
                        message = "私信会话与消息拉取需要主账号登录。",
                        actionText = "去登录",
                        onAction = { navigator.navigate(Login) },
                    )
                }
            } else if (syncState.accountId == null && syncState.sessions.isEmpty()) {
                item { EmptyStateCard(title = "正在同步私信", message = "正在获取会话列表与未读数…") }
            } else if (visible.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = when (filter) {
                            WhisperFilter.Folded -> "没有折叠的会话"
                            WhisperFilter.Unread -> "没有未读会话"
                            WhisperFilter.Muted -> "没有免打扰会话"
                            WhisperFilter.All -> "暂无私信会话"
                        },
                        message = "会话状态变化后可通过刷新重新同步。",
                        actionText = "刷新",
                        onAction = { refresh() },
                    )
                }
            } else {
                items(visible, key = { it.talkerId }) { session ->
                    WhisperSessionCard(
                        session = session,
                        showUnread = device.messageShowSourceBadge,
                        folded = session.talkerId in foldedIds,
                        blocked = session.talkerId in blockedIds,
                        onClick = { selected = session },
                        onPin = {
                            updateAfter(
                                { repo.setSessionPinned(session.talkerId, !session.isPinned) },
                                if (!session.isPinned) "已置顶会话" else "已取消置顶",
                            )
                        },
                        onMute = {
                            updateAfter(
                                { repo.setSessionMuted(session.talkerId, !session.isMuted) },
                                if (!session.isMuted) "已开启免打扰" else "已关闭免打扰",
                            )
                        },
                        onFold = {
                            foldedIds = if (session.talkerId in foldedIds) foldedIds - session.talkerId else foldedIds + session.talkerId
                            val accountId = mainSession?.accountId
                            if (accountId != null) {
                                scope.launch {
                                    sessionPrefsStore.save(
                                        accountId,
                                        MessageSessionLocalPrefs(foldedIds = foldedIds, blockedIds = blockedIds),
                                    )
                                }
                            }
                        },
                        onBlock = {
                            val targetBlocked = session.talkerId !in blockedIds
                            updateAfter(
                                { repo.blockUser(session.talkerId, targetBlocked) },
                                if (targetBlocked) "已屏蔽该用户" else "已解除屏蔽",
                            ) {
                                blockedIds = if (targetBlocked) blockedIds + session.talkerId else blockedIds - session.talkerId
                                val accountId = mainSession?.accountId
                                if (accountId != null) {
                                    scope.launch {
                                        sessionPrefsStore.save(
                                            accountId,
                                            MessageSessionLocalPrefs(foldedIds = foldedIds, blockedIds = blockedIds),
                                        )
                                    }
                                }
                            }
                        },
                        onDelete = {
                            updateAfter(
                                { repo.deleteSession(session.talkerId) },
                                "已删除会话",
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WhisperSessionCard(
    showUnread: Boolean,
    session: WhisperSession,
    folded: Boolean,
    blocked: Boolean,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onMute: () -> Unit,
    onFold: () -> Unit,
    onBlock: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    var menuOpen by remember(session.talkerId) { mutableStateOf(false) }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        color = if (session.isPinned) colors.card else Color.Transparent,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WhisperSessionContent(
                session = session,
                showUnread = showUnread,
                folded = folded,
                blocked = blocked,
                previewLines = 2,
            )
            Box {
                GlassIconButton(
                    icon = BiliIcons.MoreVert,
                    contentDescription = "会话操作",
                    onClick = { menuOpen = true },
                )
                GlassDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    GlassDropdownItem(
                        text = if (session.isPinned) "取消置顶" else "置顶",
                        onClick = {
                            menuOpen = false
                            onPin()
                        },
                    )
                    GlassDropdownItem(
                        text = if (session.isMuted) "关闭免打扰" else "免打扰",
                        onClick = {
                            menuOpen = false
                            onMute()
                        },
                    )
                    GlassDropdownItem(
                        text = if (folded) "展开会话" else "折叠会话",
                        onClick = {
                            menuOpen = false
                            onFold()
                        },
                    )
                    GlassDropdownItem(
                        text = if (blocked) "解除屏蔽" else "屏蔽",
                        onClick = {
                            menuOpen = false
                            onBlock()
                        },
                    )
                    GlassDropdownItem(
                        text = "删除会话",
                        destructive = true,
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun RowScope.WhisperSessionContent(
    session: WhisperSession,
    showUnread: Boolean,
    folded: Boolean = false,
    blocked: Boolean = false,
    previewLines: Int = 1,
) {
    val colors = ExtendedTheme.colors
    CommunityAvatar(session.face, session.name, size = 44.dp)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = session.name.ifBlank { "UID ${session.talkerId}" },
                style = TextStyles.nameCompact,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            session.lastTimestampSeconds?.let { seconds ->
                Text(
                    text = formatWhisperTime(seconds * 1000L),
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
        val status = buildList {
            if (session.isPinned) add("置顶")
            if (session.isMuted) add("免打扰")
            if (blocked) add("已屏蔽")
            if (folded) add("已折叠")
        }
        if (status.isNotEmpty()) {
            Text(status.joinToString(" · "), style = TextStyles.footnote, color = colors.textSecondary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = session.lastMessagePreview.ifBlank { "暂无消息" },
                style = TextStyles.caption,
                color = colors.textSecondary,
                maxLines = previewLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (showUnread && session.unreadCount > 0) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                        .background(if (session.isMuted) colors.inset else colors.emphasis, Corners.full)
                        .clearAndSetSemantics { contentDescription = "${session.unreadCount} 条未读消息" }
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (session.unreadCount > 99) "99+" else session.unreadCount.toString(),
                        style = TextStyles.footnote,
                        color = if (session.isMuted) colors.textSecondary else colors.onEmphasis,
                    )
                }
            }
        }
    }
}

private fun formatWhisperTime(millis: Long): String = runCatching {
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}.getOrDefault("")
