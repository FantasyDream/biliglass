package dev.biliglass.feature.message

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.Divider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.message.MessageDraftStore
import dev.biliglass.data.message.MessageOutboxStore
import dev.biliglass.data.message.MessageRepository
import dev.biliglass.data.message.MessageSyncManager
import dev.biliglass.data.message.OutgoingKind
import dev.biliglass.data.message.OutgoingMessage
import dev.biliglass.data.message.OutgoingStatus
import dev.biliglass.data.message.ShareCardContent
import dev.biliglass.data.message.SyncAccount
import dev.biliglass.data.message.WhisperMessage
import dev.biliglass.data.message.WhisperMessageType
import dev.biliglass.data.message.WhisperSession
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.Navigator
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface ChatLine {
    data class Server(val message: WhisperMessage) : ChatLine
    data class Outgoing(val message: OutgoingMessage) : ChatLine

    val timestampSeconds: Long
        get() = when (this) {
            is Server -> message.timestampSeconds
            is Outgoing -> message.createdAtMillis / 1000L
        }
}

private val DraftFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private class DraftFlushSnapshot {
    var text: String = ""
    var loaded: Boolean = false
}

@Composable
fun WhisperDetailPage(
    talkerId: Long,
    name: String = "",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val repo = remember { MessageRepository(app.httpClients) }
    val outboxStore = remember { MessageOutboxStore(File(context.filesDir, "message/outbox.json")) }
    val draftStore = remember { MessageDraftStore(File(context.filesDir, "message/drafts.json")) }
    val manager = remember {
        MessageSyncManager(
            gateway = repo,
            outboxStore = outboxStore,
            accountProvider = {
                val snapshot = app.accountStore.snapshot(AccountRole.Main)
                if (snapshot.isAuthenticated && snapshot.accountId != null) SyncAccount(snapshot.accountId, snapshot.epoch) else null
            },
        )
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val accountId = main?.accountId
    val loggedIn = main?.isAuthenticated == true
    val syncState by manager.state.collectAsStateWithLifecycle()
    var serverMessages by remember(talkerId) { mutableStateOf<List<WhisperMessage>>(emptyList()) }
    var hasMore by remember(talkerId) { mutableStateOf(false) }
    var nextEndSeqno by remember(talkerId) { mutableStateOf<Long?>(null) }
    var loading by remember(talkerId) { mutableStateOf(true) }
    var loadingMore by remember(talkerId) { mutableStateOf(false) }
    var errorMessage by remember(talkerId) { mutableStateOf<String?>(null) }
    var actionMessage by remember(talkerId) { mutableStateOf<String?>(null) }
    var draft by remember(talkerId) { mutableStateOf("") }
    var draftLoaded by remember(talkerId) { mutableStateOf(false) }
    var sending by remember(talkerId) { mutableStateOf(false) }
    var uploading by remember(talkerId) { mutableStateOf(false) }
    var session by remember(talkerId) { mutableStateOf<WhisperSession?>(null) }
    var blocked by remember(talkerId) { mutableStateOf(false) }
    var reloadKey by remember(talkerId) { mutableIntStateOf(0) }
    var showShare by remember(talkerId) { mutableStateOf(false) }
    var shareAvId by remember(talkerId) { mutableStateOf("") }
    var shareTitle by remember(talkerId) { mutableStateOf("") }
    var shareCover by remember(talkerId) { mutableStateOf("") }
    var shareAuthor by remember(talkerId) { mutableStateOf("") }
    var shareAuthorId by remember(talkerId) { mutableStateOf("") }
    var shareSource by remember(talkerId) { mutableIntStateOf(5) }
    var shareTargetId by remember(talkerId) { mutableStateOf(talkerId) }
    var recentContacts by remember(talkerId) { mutableStateOf<List<WhisperSession>>(emptyList()) }
    var contactsLoading by remember(talkerId) { mutableStateOf(false) }
    var lastPollHandledAt by remember(talkerId, accountId) { mutableStateOf<Long?>(null) }

    DisposableEffect(manager) {
        onDispose { manager.stopPolling() }
    }

    LaunchedEffect(accountId, main?.epoch, loggedIn) {
        val session = main
        val ownerId = session?.accountId
        if (session == null || ownerId == null) {
            manager.clearMemory()
        } else {
            manager.switchAccount(SyncAccount(ownerId, session.epoch))
            manager.startPolling(scope, 10_000L)
        }
    }

    LaunchedEffect(showShare, accountId) {
        if (!showShare || accountId == null || contactsLoading) return@LaunchedEffect
        contactsLoading = true
        when (val result = repo.loadRecentContacts(12)) {
            is ApiResult.Success -> recentContacts = result.value
            is ApiResult.Failure -> recentContacts = emptyList()
        }
        contactsLoading = false
    }

    LaunchedEffect(syncState.lastSyncAtMillis, talkerId, loggedIn, accountId, main?.epoch) {
        val stamp = syncState.lastSyncAtMillis ?: return@LaunchedEffect
        if (!loggedIn || lastPollHandledAt == stamp) return@LaunchedEffect
        lastPollHandledAt = stamp
        when (val result = repo.loadMessages(talkerId = talkerId, size = 30)) {
            is ApiResult.Success -> {
                serverMessages = dev.biliglass.data.message.MessageDeduplicator.mergeMessages(
                    serverMessages,
                    result.value.messages,
                )
                nextEndSeqno = result.value.nextEndSeqno ?: nextEndSeqno
                val latestAck = result.value.maxSeqno ?: result.value.messages.maxOfOrNull { it.seqno ?: 0L }
                if (latestAck != null && latestAck > 0L) {
                    runCatching { repo.markWhisperRead(talkerId, latestAck) }
                }
            }
            is ApiResult.Failure -> Unit
        }
    }

    LaunchedEffect(accountId, talkerId) {
        draftLoaded = false
        if (accountId != null) {
            draft = draftStore.load(accountId, talkerId)
            draftLoaded = true
        } else {
            draft = ""
        }
    }
    LaunchedEffect(draft, accountId, talkerId, draftLoaded) {
        if (draftLoaded && accountId != null) {
            delay(350)
            draftStore.save(accountId, talkerId, draft)
        }
    }
    val draftFlush = remember(accountId, talkerId) { DraftFlushSnapshot() }
    draftFlush.text = draft
    draftFlush.loaded = draftLoaded
    DisposableEffect(accountId, talkerId) {
        onDispose {
            val flushAccountId = accountId
            if (draftFlush.loaded && flushAccountId != null) {
                DraftFlushScope.launch { draftStore.save(flushAccountId, talkerId, draftFlush.text) }
            }
        }
    }

    LaunchedEffect(talkerId, reloadKey, loggedIn, accountId, main?.epoch) {
        if (!loggedIn || accountId == null) {
            loading = false
            serverMessages = emptyList()
            errorMessage = null
            return@LaunchedEffect
        }
        loading = true
        errorMessage = null
        when (val result = repo.loadMessages(talkerId = talkerId, size = 30)) {
            is ApiResult.Success -> {
                serverMessages = result.value.messages
                hasMore = result.value.hasMore
                nextEndSeqno = result.value.nextEndSeqno
                val ackSeqno = result.value.maxSeqno ?: result.value.messages.maxOfOrNull { it.seqno ?: 0L }
                if (ackSeqno != null && ackSeqno > 0L) {
                    val ack = repo.markWhisperRead(talkerId, ackSeqno)
                    if (ack is WriteOutcome.Confirmed) {
                        session = session?.copy(unreadCount = 0)
                    }
                }
                when (val loadedSessions = repo.loadSessions(folded = false)) {
                    is ApiResult.Success -> {
                        val found = loadedSessions.value.firstOrNull { it.talkerId == talkerId }
                        if (found != null) session = found
                    }
                    is ApiResult.Failure -> Unit
                }
                val baseSession = session ?: WhisperSession(talkerId = talkerId, name = name)
                when (val settings = repo.loadSessionSettings(talkerId)) {
                    is ApiResult.Success -> {
                        session = baseSession.copy(
                            isMuted = settings.value.isMuted,
                            pushEnabled = settings.value.pushEnabled,
                        )
                        blocked = settings.value.isBlocked
                    }
                    is ApiResult.Failure -> Unit
                }
            }
            is ApiResult.Failure -> errorMessage = result.error.message
        }
        loading = false
    }

    fun loadOlder() {
        val endSeqno = nextEndSeqno ?: return
        if (loading || loadingMore || !hasMore) return
        loadingMore = true
        scope.launch {
            when (val result = repo.loadMessages(talkerId = talkerId, size = 30, endSeqno = endSeqno)) {
                is ApiResult.Success -> {
                    serverMessages = dev.biliglass.data.message.MessageDeduplicator.mergeMessages(
                        serverMessages,
                        result.value.messages,
                    )
                    hasMore = result.value.hasMore
                    nextEndSeqno = result.value.nextEndSeqno
                }
                is ApiResult.Failure -> actionMessage = result.error.message
            }
            loadingMore = false
        }
    }

    fun sendDraft() {
        val text = draft.trim()
        if (text.isEmpty() || sending) return
        if (!loggedIn) {
            actionMessage = "请先登录后再发送私信"
            return
        }
        sending = true
        actionMessage = null
        scope.launch {
            val result = manager.sendText(talkerId, text)
            when {
                result == null -> actionMessage = "发送失败：账号未登录或已切换；草稿已保留"
                result.status == OutgoingStatus.Sent -> {
                    draft = ""
                    accountId?.let { ownerId -> draftStore.save(ownerId, talkerId, "") }
                    actionMessage = "消息已发送"
                }
                result.status == OutgoingStatus.Failed -> actionMessage = "发送失败：${result.error ?: "服务拒绝"}；草稿已保留"
                result.status == OutgoingStatus.Unknown -> actionMessage = "发送状态未确认，未自动重发；草稿已保留"
                else -> actionMessage = "消息已加入本地发件箱"
            }
            sending = false
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (uploading) return@rememberLauncherForActivityResult
        uploading = true
        actionMessage = "正在上传图片…"
        scope.launch {
            val bytes = runCatching {
                withContext(Dispatchers.IO) { readWhisperImageBytes(context, uri, 10L * 1024L * 1024L) }
            }.getOrNull()
            if (bytes == null) {
                actionMessage = "图片读取失败或超过 10 MiB"
                uploading = false
                return@launch
            }
            val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val fileName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "image.jpg"
            when (val outcome = repo.uploadImage(bytes, fileName, mime)) {
                is WriteOutcome.Confirmed -> {
                    val sent = manager.sendImage(talkerId, outcome.value, imageType = mime)
                    actionMessage = when (sent?.status) {
                        OutgoingStatus.Sent -> "图片已发送"
                        OutgoingStatus.Failed -> "图片发送失败：${sent.error ?: "服务拒绝"}"
                        OutgoingStatus.Unknown -> "图片发送状态未确认，未自动重发"
                        else -> "图片上传成功"
                    }
                }
                is WriteOutcome.Rejected -> actionMessage = "图片上传被拒绝：${outcome.error.message}"
                is WriteOutcome.Uncertain -> actionMessage = "图片上传状态未确认，请检查网络后重试，勿重复上传"
            }
            uploading = false
        }
    }

    fun sendShare() {
        val targetId = shareAvId.trim()
        if (targetId.isBlank() || shareTitle.isBlank()) {
            actionMessage = "分享卡片需要有效的内容 ID 与标题"
            return
        }
        if (sending || uploading) return
        sending = true
        scope.launch {
            val share = ShareCardContent(
                source = shareSource,
                id = if (shareSource == 5) (targetId.toLongOrNull()?.toString() ?: targetId) else targetId,
                title = shareTitle.trim(),
                headline = if (shareSource == 6) shareTitle.trim() else null,
                thumb = shareCover.trim().takeIf { it.isNotBlank() },
                author = shareAuthor.trim().takeIf { it.isNotBlank() },
                authorId = shareAuthorId.trim().toLongOrNull()?.toString(),
            )
            val result = manager.sendShare(shareTargetId, share)
            val targetName = if (shareTargetId == talkerId) {
                session?.name?.ifBlank { name } ?: name.ifBlank { "UID $talkerId" }
            } else {
                recentContacts.firstOrNull { it.talkerId == shareTargetId }?.name ?: "UID $shareTargetId"
            }
            actionMessage = when (result?.status) {
                OutgoingStatus.Sent -> "分享卡片已发送给 $targetName"
                OutgoingStatus.Failed -> "分享卡片发送失败：${result.error ?: "服务拒绝"}"
                OutgoingStatus.Unknown -> "分享卡片状态未确认，未自动重发"
                else -> "分享卡片已加入发件箱"
            }
            if (result?.status == OutgoingStatus.Sent) {
                showShare = false
                shareAvId = ""
                shareTitle = ""
                shareCover = ""
                shareAuthor = ""
                shareAuthorId = ""
                shareTargetId = talkerId
            }
            sending = false
        }
    }

    val outgoing = syncState.outbox.filter {
        it.talkerId == talkerId && (accountId == null || it.accountId == accountId)
    }
    val serverKeys = serverMessages.mapTo(mutableSetOf()) { it.msgKey }
    val visibleOutgoing = outgoing.filterNot { message ->
        message.status == OutgoingStatus.Sent &&
            message.serverMsgKey != null &&
            message.serverMsgKey in serverKeys
    }
    val lines = buildList {
        serverMessages.forEach { add(ChatLine.Server(it)) }
        visibleOutgoing.forEach { add(ChatLine.Outgoing(it)) }
    }.sortedWith(
        compareBy<ChatLine> { it.timestampSeconds }.thenBy {
            when (it) {
                is ChatLine.Server -> it.message.seqno ?: Long.MIN_VALUE
                is ChatLine.Outgoing -> it.message.createdAtMillis
            }
        },
    )
    val displayName = session?.name?.ifBlank { name } ?: name.ifBlank { "UID $talkerId" }
    var actionsMenuExpanded by remember(talkerId) { mutableStateOf(false) }

    GlassPageScaffold(
        title = displayName,
        modifier = modifier,
        onBack = onBack,
        actionsInCapsule = false,
        actions = {
            GlassIconButton(
                icon = BiliIcons.Share,
                contentDescription = if (showShare) "收起分享" else "分享视频",
                onClick = { showShare = !showShare },
            )
            if (loggedIn) {
                Box {
                    GlassIconButton(
                        icon = BiliIcons.MoreVert,
                        contentDescription = "会话设置",
                        onClick = { actionsMenuExpanded = true },
                    )
                    GlassDropdownMenu(
                        expanded = actionsMenuExpanded,
                        onDismissRequest = { actionsMenuExpanded = false },
                    ) {
                        GlassDropdownItem(
                            text = if (session?.isPinned == true) "取消置顶" else "置顶会话",
                            onClick = {
                                actionsMenuExpanded = false
                                val desired = !(session?.isPinned ?: false)
                                scope.launch {
                                    when (val outcome = repo.setSessionPinned(talkerId, desired)) {
                                        is WriteOutcome.Confirmed -> {
                                            session = session?.copy(isPinned = desired)
                                            actionMessage = if (desired) "已置顶会话" else "已取消置顶"
                                        }
                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                        is WriteOutcome.Uncertain -> actionMessage = "置顶状态未确认，请刷新"
                                    }
                                }
                            },
                        )
                        GlassDropdownItem(
                            text = if (session?.isMuted == true) "关闭免打扰" else "开启免打扰",
                            onClick = {
                                actionsMenuExpanded = false
                                val desired = !(session?.isMuted ?: false)
                                scope.launch {
                                    when (val outcome = repo.setSessionMuted(talkerId, desired)) {
                                        is WriteOutcome.Confirmed -> {
                                            session = session?.copy(isMuted = desired)
                                            actionMessage = if (desired) "已开启免打扰" else "已关闭免打扰"
                                        }
                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                        is WriteOutcome.Uncertain -> actionMessage = "免打扰状态未确认"
                                    }
                                }
                            },
                        )
                        GlassDropdownItem(
                            text = if (blocked) "解除屏蔽" else "屏蔽用户",
                            destructive = true,
                            onClick = {
                                actionsMenuExpanded = false
                                val desired = !blocked
                                scope.launch {
                                    when (val outcome = repo.blockUser(talkerId, desired)) {
                                        is WriteOutcome.Confirmed -> {
                                            blocked = desired
                                            actionMessage = if (desired) "已屏蔽该用户" else "已解除屏蔽"
                                        }
                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                        is WriteOutcome.Uncertain -> actionMessage = "屏蔽状态未确认"
                                    }
                                }
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        if (!loggedIn) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                WhisperEmptyState(
                    title = "登录后查看私信",
                    message = "私信详情与发送接口需要主账号登录。",
                    actionText = "去登录",
                    onAction = { navigator.navigate(Login) },
                )
            }
            return@GlassPageScaffold
        }
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            actionMessage?.let { message ->
                Text(
                    text = message,
                    style = TextStyles.caption,
                    color = if (
                        message.contains("失败") ||
                        message.contains("未确认") ||
                        message.contains("无法")
                    ) {
                        colors.warning
                    } else {
                        colors.textSecondary
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (showShare) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(Corners.md)
                        .background(colors.inset, Corners.md)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val targetName = if (shareTargetId == talkerId) {
                        displayName
                    } else {
                        recentContacts.firstOrNull { it.talkerId == shareTargetId }?.name ?: "UID $shareTargetId"
                    }
                    Text("分享视频卡片 · 发送给 $targetName", style = TextStyles.label, color = colors.text)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(5 to "视频", 6 to "专栏", 11 to "动态", 16 to "番剧").forEach { (source, label) ->
                            GlassChip(
                                text = label,
                                selected = shareSource == source,
                                onClick = { shareSource = source },
                            )
                        }
                    }
                    if (recentContacts.isNotEmpty()) {
                        Text("最近联系人（点击选择发送对象）", style = TextStyles.caption, color = colors.textSecondary)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            recentContacts.forEach { contact ->
                                GlassChip(
                                    text = contact.name.ifBlank { "UID ${contact.talkerId}" },
                                    selected = shareTargetId == contact.talkerId,
                                    onClick = { shareTargetId = contact.talkerId },
                                )
                            }
                        }
                    } else if (contactsLoading) {
                        Text("正在加载最近联系人…", style = TextStyles.caption, color = colors.textSecondary)
                    }
                    GlassInputField(
                        shareAvId,
                        { shareAvId = it.filter { ch -> ch.isDigit() }.take(24) },
                        Modifier.fillMaxWidth(),
                        when (shareSource) {
                            5 -> "视频 AV 号（数字）"
                            6 -> "专栏 CV 号"
                            11 -> "动态 ID"
                            else -> "番剧 EP/SS ID"
                        },
                    )
                    GlassInputField(shareTitle, { shareTitle = it.take(80) }, Modifier.fillMaxWidth(), "卡片标题")
                    GlassInputField(shareCover, { shareCover = it.take(512) }, Modifier.fillMaxWidth(), "封面 URL（可选）")
                    GlassInputField(shareAuthor, { shareAuthor = it.take(40) }, Modifier.fillMaxWidth(), "UP 主名称（可选）")
                    GlassInputField(shareAuthorId, { shareAuthorId = it.filter(Char::isDigit).take(15) }, Modifier.fillMaxWidth(), "UP 主 UID（可选）")
                    GlassButton(text = "发送分享卡片", enabled = !sending && shareAvId.isNotBlank() && shareTitle.isNotBlank(), onClick = { sendShare() })
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasMore) {
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            GlassButton(
                                text = if (loadingMore) "加载中…" else "加载更早消息",
                                prominent = false,
                                enabled = !loadingMore,
                                onClick = { loadOlder() },
                            )
                        }
                    }
                }
                when {
                    loading && lines.isEmpty() -> item { WhisperEmptyState("正在加载私信", "正在拉取最近消息…") }
                    errorMessage != null && lines.isEmpty() -> item {
                        WhisperEmptyState(
                            title = "消息加载失败",
                            message = errorMessage.orEmpty(),
                            actionText = "重试",
                            onAction = { reloadKey++ },
                        )
                    }
                    lines.isEmpty() -> item { WhisperEmptyState("还没有消息", "发送第一条私信开始聊天吧。") }
                    else -> itemsIndexed(lines) { index, line ->
                        val previous = lines.getOrNull(index - 1)
                        val showTime = previous == null || line.timestampSeconds - previous.timestampSeconds >= 300L
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (showTime) {
                                val timeText = formatChatTime(line.timestampSeconds)
                                if (timeText.isNotBlank()) {
                                    Text(
                                        text = timeText,
                                        style = TextStyles.footnote,
                                        color = colors.textSecondary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = if (index == 0) 0.dp else 4.dp, bottom = 2.dp),
                                    )
                                }
                            }
                            when (line) {
                                is ChatLine.Server -> ServerBubble(
                                    message = line.message,
                                    onOpen = { navigateWhisperCard(navigator, line.message) },
                                )
                                is ChatLine.Outgoing -> OutgoingBubble(
                                    outgoing = line.message,
                                    onRetry = {
                                        scope.launch {
                                            val updated = manager.retry(line.message.clientId)
                                            actionMessage = when (updated?.status) {
                                                OutgoingStatus.Sent -> "重试成功，消息已发送"
                                                OutgoingStatus.Failed -> "重试失败：${updated.error ?: "服务拒绝"}"
                                                OutgoingStatus.Unknown -> "重试状态未确认，请检查状态"
                                                else -> "已提交重试"
                                            }
                                        }
                                    },
                                    onCheck = {
                                        scope.launch {
                                            val updated = manager.resolveUnknown(line.message.clientId)
                                            actionMessage = when (updated?.status) {
                                                OutgoingStatus.Sent -> "服务器已确认收到该消息"
                                                OutgoingStatus.Unknown -> "仍未确认该消息，可稍后再次检查或确认未发出后重发"
                                                else -> "已刷新消息状态"
                                            }
                                        }
                                    },
                                    onForceResend = {
                                        scope.launch {
                                            val updated = manager.resolveUnknown(line.message.clientId, resendIfAbsent = true)
                                            actionMessage = when (updated?.status) {
                                                OutgoingStatus.Sent -> "服务器此前未收到，已重新发送成功"
                                                OutgoingStatus.Failed -> "重发失败：${updated.error ?: "服务拒绝"}"
                                                OutgoingStatus.Unknown -> "重发结果未确认，请勿重复点击"
                                                else -> "已确认未发出并重发"
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Column(modifier = Modifier.fillMaxWidth().background(colors.background)) {
                Divider(thickness = 0.5.dp, color = colors.divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassIconButton(
                        icon = WhisperImageIcon,
                        contentDescription = if (uploading) "正在上传图片" else "发送图片",
                        enabled = !uploading && !sending,
                        onClick = { imagePicker.launch("image/*") },
                    )
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it.take(2000) },
                        enabled = !sending,
                        singleLine = false,
                        textStyle = TextStyles.bodyCompact.copy(
                            color = if (sending) colors.textDisabled else colors.text,
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(Corners.full)
                                    .background(colors.searchField, Corners.full)
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (draft.isEmpty()) {
                                        Text(
                                            text = "输入私信内容…",
                                            style = TextStyles.bodyCompact,
                                            color = colors.onSearchField,
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        },
                    )
                    val canSend = !sending && draft.isNotBlank()
                    Box(
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .hyperOsControlSurface(
                                    shape = Corners.full,
                                    selected = canSend,
                                    enabled = canSend,
                                )
                                .clickable(enabled = canSend, role = Role.Button, onClick = { sendDraft() })
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (sending) "发送中" else "发送",
                                style = TextStyles.label,
                                color = if (canSend) colors.onInvertChip else colors.textDisabled,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerBubble(message: WhisperMessage, onOpen: () -> Unit) {
    val colors = ExtendedTheme.colors
    if (message.type == WhisperMessageType.SystemTip || message.type == WhisperMessageType.Recalled) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = if (message.type == WhisperMessageType.Recalled) "消息已撤回" else message.text.ifBlank { "系统提示" },
                style = TextStyles.footnote,
                color = colors.textSecondary,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        return
    }
    val mine = message.isMine
    val shape = if (mine) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    }
    val bubbleColor = if (mine) colors.accent else colors.inset
    val primaryColor = if (mine) colors.onAccent else colors.text
    val secondaryColor = if (mine) colors.onAccent.copy(alpha = 0.72f) else colors.textSecondary
    val interaction = remember(message.msgKey) { MutableInteractionSource() }
    val cardUrl = message.cardUrl?.takeIf { it.isNotBlank() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .clip(shape)
                .background(bubbleColor, shape)
                .then(
                    if (cardUrl != null) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = PressFeedback.overlay(shape),
                            role = Role.Button,
                            onClick = onOpen,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (message.type) {
                WhisperMessageType.Image -> {
                    RemoteImage(
                        url = message.imageUrl,
                        modifier = Modifier.width(200.dp).height(180.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
                WhisperMessageType.ShareCard,
                WhisperMessageType.VideoCard,
                WhisperMessageType.ArticleCard,
                -> ShareBubbleContent(
                    title = message.cardTitle ?: message.text,
                    desc = message.cardDesc,
                    cover = message.cardCover,
                    author = message.cardAuthor,
                    primaryColor = primaryColor,
                    secondaryColor = secondaryColor,
                )
                else -> Text(
                    text = message.text.ifBlank { "[不支持的消息类型]" },
                    style = TextStyles.bodyCompact,
                    color = primaryColor,
                )
            }
        }
    }
}

private fun navigateWhisperCard(navigator: Navigator, message: WhisperMessage) {
    val url = message.cardUrl?.takeIf { it.isNotBlank() } ?: return
    Regex("/video/(BV[0-9A-Za-z]+)").find(url)?.groupValues?.getOrNull(1)?.let {
        navigator.navigate(VideoDetail(bvid = it))
        return
    }
    Regex("/video/av(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(VideoDetail(aid = it))
        return
    }
    Regex("/read/cv(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(ArticleDetail(it))
        return
    }
    Regex("t\\.bilibili\\.com/([0-9A-Za-z_]+)").find(url)?.groupValues?.getOrNull(1)?.let {
        navigator.navigate(DynamicDetail(it))
        return
    }
    Regex("/album/([0-9A-Za-z_]+)").find(url)?.groupValues?.getOrNull(1)?.let {
        navigator.navigate(DynamicDetail(it, type = 2))
        return
    }
    Regex("/bangumi/play/ep(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
        navigator.navigate(BangumiDetail(epId = it))
        return
    }
    navigator.navigate(Web(url))
}

@Composable
private fun OutgoingBubble(
    outgoing: OutgoingMessage,
    onRetry: () -> Unit,
    onCheck: () -> Unit,
    onForceResend: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    val primaryColor = colors.onAccent
    val secondaryColor = colors.onAccent.copy(alpha = 0.72f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .clip(shape)
                .background(colors.accent, shape)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (outgoing.kind) {
                OutgoingKind.Text -> Text(outgoing.text, style = TextStyles.bodyCompact, color = primaryColor)
                OutgoingKind.Image -> {
                    if (outgoing.imageUrl != null) {
                        RemoteImage(
                            url = outgoing.imageUrl,
                            modifier = Modifier.width(200.dp).height(180.dp).clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Text("[图片]", style = TextStyles.bodyCompact, color = primaryColor)
                    }
                }
                OutgoingKind.Share -> {
                    val share = outgoing.share
                    if (share != null) {
                        ShareBubbleContent(
                            title = share.headline ?: share.title,
                            desc = share.title,
                            cover = share.thumb,
                            author = share.author,
                            primaryColor = primaryColor,
                            secondaryColor = secondaryColor,
                        )
                    } else {
                        Text("[分享卡片]", style = TextStyles.bodyCompact, color = primaryColor)
                    }
                }
            }
            when (outgoing.status) {
                OutgoingStatus.Sending, OutgoingStatus.Queued -> Text(
                    text = "发送中…",
                    style = TextStyles.footnote,
                    color = secondaryColor,
                )
                OutgoingStatus.Sent -> Text(
                    text = "已发送",
                    style = TextStyles.footnote,
                    color = secondaryColor,
                )
                OutgoingStatus.Failed -> {
                    Text(
                        text = "发送失败：${outgoing.error ?: "未确认原因"}",
                        style = TextStyles.footnote,
                        color = colors.warning,
                    )
                    BubbleActionButton(text = "重试", onClick = onRetry)
                }
                OutgoingStatus.Unknown -> {
                    Text(
                        text = "发送状态未确认（不会自动重发）",
                        style = TextStyles.footnote,
                        color = colors.warning,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BubbleActionButton(text = "检查状态", onClick = onCheck)
                        BubbleActionButton(text = "确认未发出后重发", onClick = onForceResend)
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleActionButton(
    text: String,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Text(
        text = text,
        style = TextStyles.chip,
        color = colors.onAccent,
        maxLines = 1,
        modifier = Modifier
            .clip(Corners.full)
            .background(colors.onAccent.copy(alpha = 0.14f), Corners.full)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun ShareBubbleContent(
    title: String,
    desc: String?,
    cover: String?,
    author: String?,
    primaryColor: Color,
    secondaryColor: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!cover.isNullOrBlank()) {
            RemoteImage(
                url = cover,
                modifier = Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        Text(
            text = title.ifBlank { "分享内容" },
            style = TextStyles.nameCompact,
            color = primaryColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!desc.isNullOrBlank() && desc != title) {
            Text(
                text = desc,
                style = TextStyles.caption,
                color = secondaryColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!author.isNullOrBlank()) {
            Text(text = author, style = TextStyles.footnote, color = secondaryColor)
        }
    }
}

@Composable
private fun WhisperEmptyState(
    title: String,
    message: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.title,
            color = colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = TextStyles.bodyCompact,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionText != null && onAction != null) {
            GlassButton(
                text = actionText,
                onClick = onAction,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private val WhisperImageIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "WhisperImage",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = PathParser().parsePathString(
                "M6.2,4.8 L17.8,4.8 Q20,4.8 20,7 L20,17 Q20,19.2 17.8,19.2 L6.2,19.2 Q4,19.2 4,17 L4,7 Q4,4.8 6.2,4.8 Z " +
                    "M4.8,16.7 L9,11.8 Q9.6,11 10.3,11.8 L13.7,15.3 L15.3,13.6 Q15.9,12.9 16.6,13.6 L19.4,16.5 " +
                    "M15.6,9.2 A1.2,1.2 0,1 0 18,9.2 A1.2,1.2 0,1 0 15.6,9.2",
            ).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

private fun formatChatTime(seconds: Long): String = runCatching {
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(seconds * 1000L))
}.getOrDefault("")

private fun readWhisperImageBytes(context: android.content.Context, uri: Uri, maxBytes: Long): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取图片")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("图片超过大小上限")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
