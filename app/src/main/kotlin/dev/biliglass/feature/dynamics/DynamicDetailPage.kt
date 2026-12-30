package dev.biliglass.feature.dynamics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicsRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.DynamicCard
import dev.biliglass.feature.community.openDynamicArticle
import dev.biliglass.feature.interaction.CommentComposer
import dev.biliglass.feature.interaction.CommentFloatingBar
import dev.biliglass.feature.interaction.CommentReplyThreadUi
import dev.biliglass.feature.interaction.CommentSectionHeader
import dev.biliglass.feature.interaction.CommentSubRepliesSheet
import dev.biliglass.feature.interaction.CommentThreadCallbacks
import dev.biliglass.feature.interaction.CommentThreadFloor
import dev.biliglass.feature.interaction.ReplyActionDialogs
import dev.biliglass.feature.interaction.toCommentThreadItem
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.video.CommentReaction
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.TopicDetail
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun DynamicDetailPage(
    dynamicId: String,
    type: Int = 1,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { DynamicsRepository(app.apiClient, app.httpClients) }
    val commentsController = remember(dynamicId, app) {
        DynamicCommentsController(app.commentRepository, scope)
    }
    val commentState by commentsController.state.collectAsStateWithLifecycle()
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainId = sessions[AccountRole.Main]?.accountId
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true

    var item by remember(dynamicId) { mutableStateOf<DynamicItem?>(null) }
    var loading by remember(dynamicId) { mutableStateOf(true) }
    var errorMessage by remember(dynamicId) { mutableStateOf<String?>(null) }
    var actionMessage by remember(dynamicId) { mutableStateOf<String?>(null) }
    var reloadKey by remember(dynamicId) { mutableIntStateOf(0) }
    var showForward by remember(dynamicId) { mutableStateOf(false) }
    var forwardText by remember(dynamicId) { mutableStateOf("") }
    var forwarding by remember(dynamicId) { mutableStateOf(false) }
    var editing by remember(dynamicId) { mutableStateOf(false) }
    var selectedVotes by remember(dynamicId) { mutableStateOf<Set<Int>>(emptySet()) }
    var voteSubmitting by remember(dynamicId) { mutableStateOf(false) }
    var anonymousVote by remember(dynamicId) { mutableStateOf(false) }

    var reportTargetRpid by remember(dynamicId) { mutableStateOf<Long?>(null) }
    var deleteTarget by remember(dynamicId) { mutableStateOf<DynamicDeleteTarget?>(null) }
    var replyTarget by remember(dynamicId) { mutableStateOf<DynamicReplyTarget?>(null) }
    var showRootComposer by remember(dynamicId) { mutableStateOf(false) }
    var sheetRootRpid by remember(dynamicId) { mutableStateOf<Long?>(null) }
    var sheetSort by remember(dynamicId) { mutableIntStateOf(1) }

    val listState = rememberLazyListState()
    val composerOpen = replyTarget != null || (showRootComposer && commentState.oid > 0L && commentState.type > 0)
    val dismissComposer: () -> Unit = {
        if (replyTarget != null) replyTarget = null else showRootComposer = false
    }
    BackHandler(enabled = composerOpen) { dismissComposer() }

    fun leave() {
        if (onBack != null) onBack() else navigator.navigateUp()
    }

    LaunchedEffect(dynamicId, type, reloadKey) {
        loading = true
        errorMessage = null
        when (val result = repo.loadDetail(dynamicId, type)) {
            is ApiResult.Success -> {
                val loaded = result.value
                item = loaded
                commentsController.bindTarget(
                    oid = loaded.commentId ?: 0L,
                    type = loaded.commentType,
                    ownerMid = loaded.author?.mid ?: 0L,
                    initialCount = loaded.stats.commentCount,
                )
            }
            is ApiResult.Failure -> {
                errorMessage = result.error.message
                item = null
            }
        }
        loading = false
    }

    LaunchedEffect(listState, commentState.items.size, commentState.hasMore, commentState.appending, commentState.appendError) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to listState.layoutInfo.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisible, totalItems) ->
                if (totalItems > 0 && lastVisible >= totalItems - 3 && commentState.hasMore && !commentState.appending && commentState.appendError == null) {
                    commentsController.loadMore()
                }
            }
    }

    fun toggleLike() {
        val current = item ?: return
        if (!loggedIn) {
            actionMessage = "请先登录后再点赞"
            return
        }
        scope.launch {
            when (val outcome = repo.like(current.id, !current.stats.liked)) {
                is WriteOutcome.Confirmed -> {
                    val liked = !current.stats.liked
                    val latest = item ?: current
                    item = latest.copy(
                        stats = latest.stats.copy(
                            liked = liked,
                            likeCount = (latest.stats.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                        ),
                    )
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "点赞状态未确认：${outcome.error.message}"
            }
        }
    }

    fun submitVote(voteId: Long, indices: List<Int>, id: String) {
        if (indices.isEmpty()) {
            actionMessage = "请选择投票选项"
            return
        }
        if (!loggedIn) {
            actionMessage = "请先登录后再投票"
            return
        }
        if (voteSubmitting) return
        voteSubmitting = true
        scope.launch {
            when (val outcome = repo.doVote(voteId, indices, anonymous = anonymousVote, dynamicId = id)) {
                is WriteOutcome.Confirmed -> {
                    actionMessage = "投票成功"
                    selectedVotes = emptySet()
                    voteSubmitting = false
                    reloadKey++
                }
                is WriteOutcome.Rejected -> {
                    actionMessage = outcome.error.message
                    voteSubmitting = false
                }
                is WriteOutcome.Uncertain -> {
                    actionMessage = "投票状态未确认，请刷新详情查看，勿重复提交"
                    voteSubmitting = false
                }
            }
        }
    }

    if (editing) {
        val current = item
        if (current != null) {
            DynamicComposePage(
                modifier = modifier,
                editItem = current,
                onBack = { editing = false },
                onPublished = {
                    editing = false
                    reloadKey++
                },
            )
            return
        }
    }

    val deleteConfirmAction: (() -> Unit)? = deleteTarget?.let { target ->
        {
            commentsController.deleteComment(target.rpid, target.rootRpid)
            deleteTarget = null
        }
    }

    ReplyActionDialogs(
        reportVisible = reportTargetRpid != null,
        onDismissReport = { reportTargetRpid = null },
        onReport = { reasonType, reasonDesc, banUid ->
            reportTargetRpid?.let { rpid ->
                commentsController.reportComment(rpid, reasonType, reasonDesc, banUid)
            }
            reportTargetRpid = null
        },
        translationMessage = commentState.translationNotice,
        onDismissTranslation = commentsController::dismissTranslationNotice,
        confirmTitle = if (deleteTarget != null) "删除评论" else null,
        confirmMessage = if (deleteTarget != null) "删除后无法恢复，确定删除这条评论吗？" else null,
        confirmLabel = "删除",
        onConfirm = deleteConfirmAction,
        onDismissConfirm = { deleteTarget = null },
        antiFraudResult = commentState.antiFraudResult,
        onDismissAntiFraud = commentsController::dismissAntiFraud,
    )

    val ownerMid = item?.author?.mid ?: 0L
    val ownerName = item?.author?.name
    val callbacks = remember(commentState.oid, commentState.type, ownerMid, commentState.replyThreads) {
        CommentThreadCallbacks(
            onLike = { commentsController.toggleLike(it.rpid) },
            onDislike = { commentsController.toggleDislike(it.rpid) },
            onReply = { target, rootId ->
                replyTarget = DynamicReplyTarget(
                    root = rootId,
                    parent = target.rpid,
                    replyToName = target.authorName,
                    parentMid = target.mid,
                )
            },
            onDelete = { target, rootId ->
                deleteTarget = DynamicDeleteTarget(
                    rpid = target.rpid,
                    rootRpid = rootId?.takeIf { it > 0L },
                )
            },
            onReport = { reportTargetRpid = it.rpid },
            onTranslate = { commentsController.translateComment(it.rpid) },
            onPin = { commentsController.setPinned(it.rpid, !it.isPinned) },
            onFilterUser = { target ->
                sheetRootRpid = null
                commentsController.filterByUser(target.mid)
            },
            onVerify = { target -> commentsController.verifyStatus(target.rpid) },
            onAuthorClick = { mid -> navigator.navigate(MemberSpace(mid)) },
            onOpenSubReplies = { rootComment ->
                commentsController.loadReplies(rootRpid = rootComment.rpid, append = false, forceReload = true)
            },
            onLoadMoreReplies = { rootId -> commentsController.loadReplies(rootId, append = true) },
            onSeek = {},
            onLoginRequired = { navigator.navigate(Login) },
        )
    }

    val current = item
    val canComment = current != null && !loading && current.commentId != null && current.commentId > 0L && current.commentType > 0 && !commentState.inputDisabled
    val replyPlaceholder = when {
        current == null -> "评论一番"
        current.commentId == null || current.commentId <= 0L || current.commentType <= 0 -> "暂不支持评论"
        commentState.inputDisabled -> commentState.inputHint ?: "暂不支持评论"
        !loggedIn -> "登录后评论"
        else -> "评论一番"
    }

    GlassPageScaffold(
        title = "动态详情",
        modifier = modifier,
        onBack = onBack,
        bottomBar = {
            CommentFloatingBar(
                viewerFace = null,
                viewerName = "我",
                placeholder = replyPlaceholder,
                enabled = canComment || (!loggedIn && current != null && current.commentType > 0),
                onReplyClick = {
                    if (!loggedIn) {
                        navigator.navigate(Login)
                    } else if (canComment) {
                        showRootComposer = true
                    }
                },
                actions = {
                    DynamicFloatingPillAction(
                        icon = if (current?.stats?.liked == true) BiliIcons.FavoriteFill else BiliIcons.Favorite,
                        count = current?.stats?.likeCount ?: 0L,
                        label = if (current?.stats?.liked == true) "取消点赞" else "点赞",
                        selected = current?.stats?.liked == true,
                        enabled = current != null && !loading,
                        onClick = ::toggleLike,
                    )
                    DynamicFloatingPillAction(
                        icon = BiliIcons.Share,
                        count = current?.stats?.forwardCount ?: 0L,
                        label = "转发",
                        selected = showForward,
                        enabled = current != null && !loading,
                        onClick = {
                            val next = !showForward
                            showForward = next
                            if (next) scope.launch { listState.animateScrollToItem(0) }
                        },
                    )
                },
            )
        },
        overlay = {
            val colors = ExtendedTheme.colors
            val sheetRoot = sheetRootRpid?.let { targetId ->
                commentState.items.firstOrNull { it.rpid == targetId }
            }
            if (sheetRoot != null) {
                val rootReaction = commentState.reactions[sheetRoot.rpid] ?: CommentReaction(
                    liked = sheetRoot.liked,
                    disliked = sheetRoot.disliked,
                )
                val rootThreadItem = sheetRoot.toCommentThreadItem(
                    contentOwnerMid = ownerMid,
                    liked = rootReaction.liked,
                    disliked = rootReaction.disliked,
                    pinned = sheetRoot.isUpTop || sheetRoot.rpid in commentState.pinnedIds,
                    translatedMessage = commentState.translations[sheetRoot.rpid],
                )
                val replyThread = commentState.replyThreads[sheetRoot.rpid]
                val sheetReplies = (replyThread?.items ?: sheetRoot.replies).let { list ->
                    val mapped = list.map { child ->
                        val cr = commentState.reactions[child.rpid] ?: CommentReaction(
                            liked = child.liked,
                            disliked = child.disliked,
                        )
                        child.toCommentThreadItem(
                            contentOwnerMid = ownerMid,
                            liked = cr.liked,
                            disliked = cr.disliked,
                            pinned = false,
                            translatedMessage = commentState.translations[child.rpid],
                            replyToName = list.firstOrNull { it.rpid == child.parent }?.member?.uname
                                ?.takeIf { child.parent != 0L && child.parent != sheetRoot.rpid },
                        )
                    }
                    if (sheetSort == 2) mapped.sortedBy { it.ctime } else mapped
                }
                CommentSubRepliesSheet(
                    rootComment = rootThreadItem,
                    replies = sheetReplies,
                    totalCount = replyThread?.count ?: sheetRoot.replyCount.toLong(),
                    loading = replyThread?.loading == true,
                    loadingMore = replyThread?.loadingMore == true,
                    hasMore = replyThread?.hasMore == true,
                    error = replyThread?.error,
                    sort = sheetSort,
                    onSelectSort = { sheetSort = it },
                    contentOwnerMid = ownerMid,
                    accountId = mainId,
                    loggedIn = loggedIn,
                    actionEnabled = !commentState.actionInFlight,
                    maxDurationMs = 0L,
                    viewerFace = null,
                    viewerName = "我",
                    callbacks = callbacks,
                    onLoadMore = { commentsController.loadReplies(sheetRoot.rpid, append = true) },
                    onRetry = {
                        commentsController.loadReplies(sheetRoot.rpid, append = false, forceReload = true)
                    },
                    onReplyRoot = {
                        replyTarget = DynamicReplyTarget(
                            root = sheetRoot.rpid,
                            parent = sheetRoot.rpid,
                            replyToName = sheetRoot.member.uname,
                            parentMid = sheetRoot.mid,
                        )
                    },
                    onDismiss = { sheetRootRpid = null },
                )
            }

            if (composerOpen && current != null && commentState.oid > 0L && commentState.type > 0) {
                val scrimAlpha = if (colors.isNightMode) 0.50f else 0.28f
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = scrimAlpha))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = dismissComposer,
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            ),
                    ) {
                        replyTarget?.let { target ->
                            CommentComposer(
                                oid = commentState.oid,
                                type = commentState.type,
                                root = target.root,
                                parent = target.parent,
                                replyToName = target.replyToName,
                                ownerMid = ownerMid.takeIf { it > 0L },
                                ownerName = ownerName,
                                parentMid = target.parentMid,
                                modifier = Modifier.fillMaxWidth(),
                                onPosted = {
                                    replyTarget = null
                                    val latest = item ?: current
                                    item = latest.copy(
                                        stats = latest.stats.copy(commentCount = latest.stats.commentCount + 1),
                                    )
                                    commentsController.refreshAfterPost(target.root)
                                },
                                onCancel = { replyTarget = null },
                            )
                        } ?: CommentComposer(
                            oid = commentState.oid,
                            type = commentState.type,
                            ownerMid = ownerMid.takeIf { it > 0L },
                            ownerName = ownerName,
                            modifier = Modifier.fillMaxWidth(),
                            onCancel = { showRootComposer = false },
                            onPosted = {
                                showRootComposer = false
                                val latest = item ?: current
                                item = latest.copy(
                                    stats = latest.stats.copy(commentCount = latest.stats.commentCount + 1),
                                )
                                commentsController.refreshAfterPost()
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        val colors = ExtendedTheme.colors
        LazyColumn(
            state = listState,
            contentPadding = padding,
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .testTag("dynamic_detail_list"),
        ) {
            actionMessage?.let { message ->
                item(key = "dynamic_action_message") {
                    Text(
                        text = message,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            when {
                loading -> item(key = "dynamic_loading") {
                    DynamicStateMessage(
                        title = "正在加载动态",
                        message = "正在获取动态详情与评论…",
                    )
                }
                errorMessage != null || current == null -> item(key = "dynamic_error") {
                    DynamicStateMessage(
                        title = "无法加载动态",
                        message = errorMessage ?: "动态不存在或已删除",
                        actionText = "重试",
                        onAction = { reloadKey++ },
                    )
                }
                else -> {
                    item(key = "dynamic_card") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DynamicCard(
                                item = current,
                                onAuthorClick = { mid -> navigator.navigate(MemberSpace(mid)) },
                                onTopicClick = { topic -> navigator.navigate(TopicDetail(topic.id, topic.name)) },
                                onVideoClick = { video ->
                                    when {
                                        video.bvid != null || video.aid != null ->
                                            navigator.navigate(VideoDetail(bvid = video.bvid, aid = video.aid, cid = video.cid))
                                        video.epid != null || video.seasonId != null ->
                                            navigator.navigate(BangumiDetail(epId = video.epid, seasonId = video.seasonId))
                                        !video.jumpUrl.isNullOrBlank() ->
                                            navigator.navigate(Web(video.jumpUrl))
                                    }
                                },
                                onArticleClick = { article ->
                                    openDynamicArticle(navigator, article, fallbackDynamicId = current.forward?.id ?: current.id)
                                },
                                onLike = { toggleLike() },
                                onComment = {
                                    scope.launch { listState.animateScrollToItem(1) }
                                },
                                onForward = {
                                    val shouldShow = !showForward
                                    showForward = shouldShow
                                    if (shouldShow) scope.launch { listState.animateScrollToItem(0) }
                                },
                                onVote = current.vote
                                    ?.takeUnless { vote ->
                                        vote.endTime?.let { it <= System.currentTimeMillis() / 1000L } == true
                                    }
                                    ?.let { vote ->
                                        { option ->
                                            when {
                                                !loggedIn -> actionMessage = "请先登录后再投票"
                                                vote.voted -> actionMessage = "你已参与过该投票"
                                                vote.multiSelect -> {
                                                    selectedVotes = when {
                                                        option.index in selectedVotes -> selectedVotes - option.index
                                                        selectedVotes.size >= vote.choiceCount.coerceAtLeast(1) -> {
                                                            actionMessage = "最多选择 ${vote.choiceCount} 项"
                                                            selectedVotes
                                                        }
                                                        else -> selectedVotes + option.index
                                                    }
                                                }
                                                else -> submitVote(vote.voteId, listOf(option.index), current.id)
                                            }
                                        }
                                    },
                                onReserve = {
                                    val reserve = current.reserve
                                    if (reserve == null) {
                                        actionMessage = "预约信息不可用"
                                    } else if (!loggedIn) {
                                        actionMessage = "请先登录后再预约"
                                    } else {
                                        scope.launch {
                                            when (val outcome = repo.clickReserve(current.id, reserve)) {
                                                is WriteOutcome.Confirmed -> {
                                                    item = current.copy(reserve = outcome.value)
                                                    actionMessage = if (outcome.value.reserved) "预约成功" else "已取消预约"
                                                }
                                                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                is WriteOutcome.Uncertain -> actionMessage = "预约状态未确认，请刷新详情确认"
                                            }
                                        }
                                    }
                                },
                            )
                            current.vote?.let { vote ->
                                val expired = vote.endTime != null && vote.endTime <= System.currentTimeMillis() / 1000L
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (expired) {
                                        Text("投票已截止，仅可查看结果", style = TextStyles.caption, color = colors.textSecondary)
                                    }
                                    if (!expired && !vote.voted && loggedIn) {
                                        GlassChip(
                                            text = if (anonymousVote) "匿名投票：开" else "匿名投票：关",
                                            selected = anonymousVote,
                                            onClick = { anonymousVote = !anonymousVote },
                                        )
                                    }
                                    if (vote.multiSelect && !expired && !vote.voted && loggedIn) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            vote.options.forEach { option ->
                                                GlassChip(
                                                    text = option.text.take(12),
                                                    selected = option.index in selectedVotes,
                                                    onClick = {
                                                        selectedVotes = when {
                                                            option.index in selectedVotes -> selectedVotes - option.index
                                                            selectedVotes.size >= vote.choiceCount.coerceAtLeast(1) -> {
                                                                actionMessage = "最多选择 ${vote.choiceCount} 项"
                                                                selectedVotes
                                                            }
                                                            else -> selectedVotes + option.index
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                        GlassButton(
                                            text = if (voteSubmitting) "提交中…" else "提交多选投票（${selectedVotes.size}/${vote.choiceCount}）",
                                            enabled = !voteSubmitting && selectedVotes.isNotEmpty(),
                                            onClick = {
                                                submitVote(vote.voteId, selectedVotes.sorted(), current.id)
                                            },
                                        )
                                    }
                                }
                            }
                            if (showForward) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(Corners.sm)
                                        .background(colors.inset)
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("转发动态", style = TextStyles.label, color = colors.text)
                                    GlassInputField(
                                        value = forwardText,
                                        onValueChange = { forwardText = it.take(500) },
                                        placeholder = "说点什么（可选）",
                                        singleLine = false,
                                        enabled = !forwarding,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GlassButton(
                                            text = if (forwarding) "转发中…" else "确认转发",
                                            enabled = !forwarding,
                                            onClick = {
                                                if (forwarding) return@GlassButton
                                                if (!loggedIn) {
                                                    actionMessage = "请先登录后再转发"
                                                    return@GlassButton
                                                }
                                                forwarding = true
                                                scope.launch {
                                                    when (val outcome = repo.repost(current.id, dynType = type, text = forwardText)) {
                                                        is WriteOutcome.Confirmed -> {
                                                            showForward = false
                                                            forwardText = ""
                                                            actionMessage = "转发成功"
                                                            reloadKey++
                                                        }
                                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                        is WriteOutcome.Uncertain -> actionMessage = "转发状态未确认，请刷新详情确认"
                                                    }
                                                    forwarding = false
                                                }
                                            },
                                        )
                                        GlassTextButton(text = "取消", onClick = { showForward = false })
                                    }
                                }
                            }
                            val author = current.author
                            if (mainId != null && author != null && author.mid == mainId) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val isTop = author.isTop
                                    GlassButton(
                                        text = "编辑动态",
                                        prominent = false,
                                        onClick = { editing = true },
                                    )
                                    GlassButton(
                                        text = if (isTop) "取消置顶" else "置顶动态",
                                        prominent = false,
                                        onClick = {
                                            scope.launch {
                                                when (val outcome = repo.setTop(current.id, !isTop)) {
                                                    is WriteOutcome.Confirmed -> {
                                                        item = current.copy(author = author.copy(isTop = !isTop))
                                                        actionMessage = if (!isTop) "已置顶" else "已取消置顶"
                                                    }
                                                    is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                    is WriteOutcome.Uncertain -> actionMessage = "置顶状态未确认，请刷新详情"
                                                }
                                            }
                                        },
                                    )
                                    GlassTextButton(
                                        text = "删除动态",
                                        color = colors.warning,
                                        onClick = {
                                            scope.launch {
                                                when (val outcome = repo.delete(current.id)) {
                                                    is WriteOutcome.Confirmed -> leave()
                                                    is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                    is WriteOutcome.Uncertain -> actionMessage = "删除状态未确认，请刷新详情确认"
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "comment_header") {
                        CommentSectionHeader(
                            totalCount = maxOf(commentState.totalCount, current.stats.commentCount),
                            selectedSort = commentState.sort,
                            onSelectSort = commentsController::setSort,
                            selectedFilter = commentState.filter,
                            onSelectFilter = { commentsController.setFilter(it) },
                            showExtendedFilters = true,
                            targetUserMid = commentState.targetMid,
                            onClearTargetUser = commentsController::clearUserFilter,
                        )
                    }

                    commentState.actionMessage?.let { message ->
                        item(key = "dynamic_comment_action_message") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .hyperOsControlSurface(shape = Corners.md)
                                    .clickable(role = Role.Button) { commentsController.clearActionMessage() }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = message,
                                    style = TextStyles.caption,
                                    color = colors.text,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("关闭", style = TextStyles.footnote, color = colors.accent)
                            }
                        }
                    }

                    when {
                        current.commentId == null || current.commentId <= 0L || current.commentType <= 0 -> {
                            item(key = "dynamic_comment_unsupported") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "当前动态暂不支持评论",
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                        commentState.loading && commentState.items.isEmpty() -> {
                            item(key = "dynamic_comment_loading") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(26.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.accent,
                                    )
                                }
                            }
                        }
                        commentState.initialError != null && commentState.items.isEmpty() -> {
                            item(key = "dynamic_comment_error") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = commentState.initialError.orEmpty(),
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    GlassButton(text = "重试", onClick = commentsController::retry)
                                }
                            }
                        }
                        commentState.items.isEmpty() -> {
                            item(key = "dynamic_comment_empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = if (commentState.hasMore) "当前筛选下本页无匹配评论" else "还没有评论，来说点什么吧",
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                    )
                                    if (commentState.hasMore) {
                                        Spacer(Modifier.height(8.dp))
                                        GlassButton(
                                            text = "继续加载更多评论",
                                            onClick = commentsController::loadMore,
                                            prominent = false,
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            items(commentState.items, key = { "dyn_comment_${it.rpid}" }) { comment ->
                                val reaction = commentState.reactions[comment.rpid] ?: CommentReaction(
                                    liked = comment.liked,
                                    disliked = comment.disliked,
                                )
                                val threadItem = remember(
                                    comment,
                                    reaction,
                                    commentState.translations[comment.rpid],
                                    commentState.pinnedIds,
                                    ownerMid,
                                ) {
                                    comment.toCommentThreadItem(
                                        contentOwnerMid = ownerMid,
                                        liked = reaction.liked,
                                        disliked = reaction.disliked,
                                        pinned = comment.isUpTop || comment.rpid in commentState.pinnedIds,
                                        translatedMessage = commentState.translations[comment.rpid],
                                    )
                                }
                                val replyState = commentState.replyThreads[comment.rpid]
                                val replyThread = remember(replyState, commentState.reactions, commentState.translations, ownerMid) {
                                    replyState?.let { rs ->
                                        CommentReplyThreadUi(
                                            items = rs.items.map { child ->
                                                val cr = commentState.reactions[child.rpid] ?: CommentReaction(
                                                    liked = child.liked,
                                                    disliked = child.disliked,
                                                )
                                                child.toCommentThreadItem(
                                                    contentOwnerMid = ownerMid,
                                                    liked = cr.liked,
                                                    disliked = cr.disliked,
                                                    pinned = false,
                                                    translatedMessage = commentState.translations[child.rpid],
                                                    replyToName = rs.items.firstOrNull { it.rpid == child.parent }
                                                        ?.member?.uname
                                                        ?.takeIf { child.parent != 0L && child.parent != comment.rpid },
                                                )
                                            },
                                            loading = rs.loading,
                                            loadingMore = rs.loadingMore,
                                            error = rs.error,
                                            hasMore = rs.hasMore,
                                            count = rs.count,
                                        )
                                    }
                                }
                                CommentThreadFloor(
                                    comment = threadItem,
                                    contentOwnerMid = ownerMid,
                                    accountId = mainId,
                                    loggedIn = loggedIn,
                                    actionEnabled = !commentState.actionInFlight,
                                    replyThread = replyThread,
                                    maxDurationMs = 0L,
                                    callbacks = callbacks,
                                    canPin = true,
                                    canDislike = true,
                                    canTranslate = true,
                                )
                            }
                            item(key = "dynamic_comment_footer") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        commentState.appending -> CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.accent,
                                        )
                                        commentState.appendError != null -> Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(
                                                text = commentState.appendError.orEmpty(),
                                                style = TextStyles.caption,
                                                color = colors.textSecondary,
                                            )
                                            GlassButton(
                                                text = "重试加载更多评论",
                                                onClick = commentsController::retryAppend,
                                                prominent = false,
                                            )
                                        }
                                        commentState.hasMore -> GlassButton(
                                            text = "加载更多评论",
                                            onClick = commentsController::loadMore,
                                            prominent = false,
                                        )
                                        else -> Text(
                                            text = "没有更多评论了",
                                            style = TextStyles.caption,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DynamicFloatingPillAction(
    icon: ImageVector,
    count: Long,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val tint = when {
        !enabled -> colors.textDisabled
        selected -> colors.accent
        else -> colors.text
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .pressScale(interaction)
            .clip(Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = if (count > 0L) "$label，${CountLabel(count)}" else label
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        if (count > 0L) {
            Text(
                text = CountLabel(count),
                style = TextStyles.caption,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DynamicStateMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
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
            GlassTextButton(text = actionText, onClick = onAction)
        }
    }
}

private data class DynamicReplyTarget(
    val root: Long,
    val parent: Long,
    val replyToName: String,
    val parentMid: Long? = null,
)

private data class DynamicDeleteTarget(
    val rpid: Long,
    val rootRpid: Long?,
)
