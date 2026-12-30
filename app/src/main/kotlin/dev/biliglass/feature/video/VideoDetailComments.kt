package dev.biliglass.feature.video

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.glass.GlassSource
import dev.biliglass.designsystem.glass.LocalGlassSource
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.interaction.CommentComposer
import dev.biliglass.feature.interaction.CommentFloatingBar
import dev.biliglass.feature.interaction.CommentFloatingBarReserve
import dev.biliglass.feature.interaction.CommentReplyThreadUi
import dev.biliglass.feature.interaction.CommentSectionHeader
import dev.biliglass.feature.interaction.CommentSubRepliesSheet
import dev.biliglass.feature.interaction.CommentThreadCallbacks
import dev.biliglass.feature.interaction.ReplyActionDialogs
import dev.biliglass.feature.interaction.CommentThreadFloor
import dev.biliglass.feature.interaction.toCommentThreadItem
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun CommentsContent(
    detail: VideoDetailDto,
    state: VideoDetailUiState,
    listState: LazyListState,
    viewModel: VideoDetailViewModel,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val totalCount = maxOf(state.commentCount, detail.stat?.reply ?: 0L)
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainSession = sessions[AccountRole.Main]
    val accountId = mainSession?.accountId
    val loggedIn = mainSession?.isAuthenticated == true
    val maxDurationMs = (detail.durationSec?.times(1000L)) ?: state.playback.durationMs.coerceAtLeast(0L)
    var reportTargetRpid by remember { mutableStateOf<Long?>(null) }
    var deleteTarget by remember { mutableStateOf<DeleteTarget?>(null) }
    var replyTarget by remember { mutableStateOf<ReplyTarget?>(null) }
    var showRootComposer by remember(detail.aid) { mutableStateOf(false) }
    var sheetRootRpid by remember(detail.aid) { mutableStateOf<Long?>(null) }
    var sheetSort by remember(detail.aid) { mutableIntStateOf(1) }
    val composerOpen = replyTarget != null || (showRootComposer && detail.aid > 0L)
    val dismissComposer: () -> Unit = {
        if (replyTarget != null) replyTarget = null else showRootComposer = false
    }

    val deepLinkedRoot = remember(state.commentReplyStates) {
        state.commentReplyStates.entries.firstOrNull { it.value.dialogRpid != null }?.key
    }
    LaunchedEffect(deepLinkedRoot) {
        if (deepLinkedRoot != null && sheetRootRpid == null) {
            sheetRootRpid = deepLinkedRoot
        }
    }

    BackHandler(enabled = composerOpen) { dismissComposer() }

    LaunchedEffect(listState, state.comments.size, state.commentHasMore, state.commentAppending, state.commentAppendError) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to listState.layoutInfo.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisible, totalItems) ->
                if (totalItems > 0 && lastVisible >= totalItems - 4 && state.commentHasMore && !state.commentAppending && state.commentAppendError == null) {
                    viewModel.loadMoreComments()
                }
            }
    }

    val deleteConfirmAction: (() -> Unit)? = deleteTarget?.let { target ->
        {
            viewModel.deleteComment(target.rpid, target.rootRpid)
            deleteTarget = null
        }
    }

    ReplyActionDialogs(
        reportVisible = reportTargetRpid != null,
        onDismissReport = { reportTargetRpid = null },
        onReport = { reasonType, reasonDesc, banUid ->
            reportTargetRpid?.let { rpid ->
                viewModel.reportComment(rpid, reasonType, reasonDesc, banUid)
            }
            reportTargetRpid = null
        },
        translationMessage = state.commentTranslationNotice,
        onDismissTranslation = viewModel::dismissCommentTranslationNotice,
        confirmTitle = if (deleteTarget != null) "删除评论" else null,
        confirmMessage = if (deleteTarget != null) "删除后无法恢复，确定删除这条评论吗？" else null,
        confirmLabel = "删除",
        onConfirm = deleteConfirmAction,
        onDismissConfirm = { deleteTarget = null },
        antiFraudResult = state.commentAntiFraudResult,
        onDismissAntiFraud = viewModel::dismissCommentAntiFraud,
    )

    val callbacks = remember(detail.aid, detail.owner.mid, state.commentPinnedIds, state.commentReplyStates) {
        CommentThreadCallbacks(
            onLike = { viewModel.toggleCommentLike(it.rpid) },
            onDislike = { viewModel.toggleCommentDislike(it.rpid) },
            onReply = { target, rootId ->
                replyTarget = ReplyTarget(
                    root = rootId,
                    parent = target.rpid,
                    replyToName = target.authorName,
                    parentMid = target.mid,
                )
            },
            onDelete = { target, rootId ->
                deleteTarget = DeleteTarget(
                    rpid = target.rpid,
                    rootRpid = rootId?.takeIf { it > 0L },
                )
            },
            onReport = { reportTargetRpid = it.rpid },
            onTranslate = { viewModel.translateComment(it.rpid) },
            onPin = { viewModel.setCommentPinned(it.rpid, !it.isPinned) },
            onFilterUser = { target ->
                sheetRootRpid = null
                viewModel.filterCommentsByUser(target.mid)
            },
            onVerify = { target -> viewModel.verifyCommentStatus(target.rpid) },
            onAuthorClick = { mid -> navigator.navigate(MemberSpace(mid)) },
            onOpenSubReplies = { rootComment ->
                viewModel.loadCommentReplies(rootRpid = rootComment.rpid, append = false, forceReload = true)
            },
            onLoadMoreReplies = { rootId -> viewModel.loadMoreCommentReplies(rootId) },
            onOpenDialog = { child ->
                val rootId = if (child.root > 0L) child.root else child.rpid
                sheetRootRpid = rootId
                viewModel.openReplyDialog(rootId, child.rpid)
            },
            onSeek = onSeek,
            onLoginRequired = { navigator.navigate(Login) },
        )
    }

    val hazeState = rememberHazeState()
    val glassSource = remember(hazeState) { GlassSource(hazeState) }
    val inputUnavailableText = when {
        state.commentsUnavailable != null || detail.aid <= 0L -> state.commentsUnavailable ?: "当前内容暂无评论区"
        state.commentInputDisabled -> state.commentInputHint ?: "当前视频暂时关闭了评论输入"
        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
            .testTag("comments_panel"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CommentSectionHeader(
                totalCount = totalCount,
                selectedSort = state.commentSort,
                onSelectSort = viewModel::setCommentSort,
                selectedFilter = state.commentFilter,
                onSelectFilter = { viewModel.setCommentFilter(it) },
                showExtendedFilters = true,
                targetUserMid = state.commentTargetMid,
                onClearTargetUser = viewModel::clearCommentUserFilter,
                onClose = onClose,
            )

            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(hazeState)
                        .testTag("comments_list"),
                    contentPadding = PaddingValues(top = 4.dp, bottom = CommentFloatingBarReserve + 16.dp),
                ) {
                    state.commentActionMessage?.let { message ->
                        item(key = "comment_action_message") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .hyperOsControlSurface(shape = Corners.md)
                                    .clickable(role = Role.Button) { viewModel.clearCommentActionMessage() }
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
                        state.commentsUnavailable != null || detail.aid <= 0L -> item(key = "comment_unavailable") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = state.commentsUnavailable ?: "当前内容暂无评论区",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        state.commentLoading && state.comments.isEmpty() -> item(key = "comment_loading") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            }
                        }
                        state.commentInitialError != null && state.comments.isEmpty() -> item(key = "comment_initial_error") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = state.commentInitialError,
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.height(8.dp))
                                GlassButton(text = "重试", onClick = viewModel::retryComments)
                            }
                        }
                        state.comments.isEmpty() -> item(key = "comment_empty") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = if (state.commentHasMore) "当前筛选下本页无匹配评论" else "还没有评论，来说点什么吧",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                )
                                if (state.commentAppending) {
                                    Spacer(Modifier.height(8.dp))
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.accent,
                                    )
                                } else if (state.commentHasMore) {
                                    Spacer(Modifier.height(8.dp))
                                    GlassButton(
                                        text = "继续加载更多评论",
                                        onClick = viewModel::loadMoreComments,
                                        prominent = false,
                                    )
                                }
                            }
                        }
                        else -> {
                            items(state.comments, key = { it.rpid }) { reply ->
                                val reaction = state.commentReactions[reply.rpid] ?: CommentReaction()
                                val threadItem = remember(
                                    reply,
                                    reaction,
                                    state.commentTranslations[reply.rpid],
                                    reply.rpid in state.commentPinnedIds,
                                    detail.owner.mid,
                                ) {
                                    reply.toCommentThreadItem(
                                        contentOwnerMid = detail.owner.mid,
                                        liked = reaction.liked,
                                        disliked = reaction.disliked,
                                        pinned = reply.rpid in state.commentPinnedIds,
                                        translatedMessage = state.commentTranslations[reply.rpid],
                                    )
                                }
                                val replyUiState = state.commentReplyStates[reply.rpid]
                                val replyThread = remember(replyUiState, state.commentReactions, state.commentTranslations, detail.owner.mid) {
                                    replyUiState?.let { rs ->
                                        CommentReplyThreadUi(
                                            items = rs.items.map { child ->
                                                val childReaction = state.commentReactions[child.rpid] ?: CommentReaction()
                                                child.toCommentThreadItem(
                                                    contentOwnerMid = detail.owner.mid,
                                                    liked = childReaction.liked,
                                                    disliked = childReaction.disliked,
                                                    pinned = false,
                                                    translatedMessage = state.commentTranslations[child.rpid],
                                                    replyToName = rs.items.firstOrNull { it.rpid == child.parent }
                                                        ?.member?.uname
                                                        ?.takeIf { child.parent != 0L && child.parent != reply.rpid },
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
                                    contentOwnerMid = detail.owner.mid,
                                    accountId = accountId,
                                    loggedIn = loggedIn,
                                    actionEnabled = !state.commentActionInFlight,
                                    replyThread = replyThread,
                                    maxDurationMs = maxDurationMs,
                                    callbacks = callbacks,
                                    canPin = true,
                                    canDislike = true,
                                    canTranslate = true,
                                )
                            }
                            item(key = "comment_footer") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        state.commentAppending -> CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.accent,
                                        )
                                        state.commentAppendError != null -> Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text(
                                                text = state.commentAppendError,
                                                style = TextStyles.caption,
                                                color = colors.textSecondary,
                                            )
                                            GlassButton(
                                                text = "重试加载更多评论",
                                                onClick = viewModel::retryCommentsAppend,
                                                prominent = false,
                                            )
                                        }
                                        state.commentHasMore -> GlassButton(
                                            text = "加载更多评论",
                                            onClick = viewModel::loadMoreComments,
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

                CompositionLocalProvider(LocalGlassSource provides glassSource) {
                    CommentFloatingBar(
                        viewerFace = null,
                        viewerName = "我",
                        placeholder = inputUnavailableText ?: "发一条友善的评论…",
                        enabled = inputUnavailableText == null,
                        onReplyClick = { showRootComposer = true },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        val sheetRoot = sheetRootRpid?.let { targetId ->
            state.comments.firstOrNull { it.rpid == targetId }
        }
        if (sheetRoot != null) {
            val sheetReaction = state.commentReactions[sheetRoot.rpid] ?: CommentReaction()
            val rootThreadItem = sheetRoot.toCommentThreadItem(
                contentOwnerMid = detail.owner.mid,
                liked = sheetReaction.liked,
                disliked = sheetReaction.disliked,
                pinned = sheetRoot.rpid in state.commentPinnedIds,
                translatedMessage = state.commentTranslations[sheetRoot.rpid],
            )
            val replyState = state.commentReplyStates[sheetRoot.rpid]
            val sheetReplies = (replyState?.items ?: sheetRoot.replies).let { list ->
                val mapped = list.map { child ->
                    val cr = state.commentReactions[child.rpid] ?: CommentReaction()
                    child.toCommentThreadItem(
                        contentOwnerMid = detail.owner.mid,
                        liked = cr.liked,
                        disliked = cr.disliked,
                        pinned = false,
                        translatedMessage = state.commentTranslations[child.rpid],
                        replyToName = list.firstOrNull { it.rpid == child.parent }?.member?.uname
                            ?.takeIf { child.parent != 0L && child.parent != sheetRoot.rpid },
                    )
                }
                if (sheetSort == 2) mapped.sortedBy { it.ctime } else mapped
            }
            CommentSubRepliesSheet(
                rootComment = rootThreadItem,
                replies = sheetReplies,
                totalCount = replyState?.count ?: sheetRoot.replyCount.toLong(),
                loading = replyState?.loading == true,
                loadingMore = replyState?.loadingMore == true,
                hasMore = replyState?.hasMore == true,
                error = replyState?.error,
                sort = sheetSort,
                onSelectSort = { sheetSort = it },
                contentOwnerMid = detail.owner.mid,
                accountId = accountId,
                loggedIn = loggedIn,
                actionEnabled = !state.commentActionInFlight,
                maxDurationMs = maxDurationMs,
                viewerFace = null,
                viewerName = "我",
                callbacks = callbacks,
                onLoadMore = { viewModel.loadMoreCommentReplies(sheetRoot.rpid) },
                onRetry = {
                    viewModel.loadCommentReplies(rootRpid = sheetRoot.rpid, append = false, forceReload = true)
                },
                onReplyRoot = {
                    replyTarget = ReplyTarget(
                        root = sheetRoot.rpid,
                        parent = sheetRoot.rpid,
                        replyToName = sheetRoot.member.uname,
                        parentMid = sheetRoot.mid,
                    )
                },
                onDismiss = { sheetRootRpid = null },
            )
        }

        if (composerOpen) {
            val scrimAlpha = if (colors.isNightMode) 0.50f else 0.28f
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
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    replyTarget?.let { target ->
                        CommentComposer(
                            oid = detail.aid,
                            type = 1,
                            root = target.root,
                            parent = target.parent,
                            replyToName = target.replyToName,
                            ownerMid = detail.owner.mid,
                            ownerName = detail.owner.name,
                            parentMid = target.parentMid,
                            bvid = detail.bvid,
                            videoTitle = detail.title,
                            modifier = Modifier.fillMaxWidth(),
                            onPosted = {
                                replyTarget = null
                                if (target.root > 0L) viewModel.refreshCommentRepliesAfterPost(target.root)
                                viewModel.refreshCommentsAfterPost()
                            },
                            onCancel = { replyTarget = null },
                        )
                    } ?: CommentComposer(
                        oid = detail.aid,
                        type = 1,
                        ownerMid = detail.owner.mid,
                        ownerName = detail.owner.name,
                        bvid = detail.bvid,
                        videoTitle = detail.title,
                        modifier = Modifier.fillMaxWidth(),
                        onCancel = { showRootComposer = false },
                        onPosted = { _ ->
                            showRootComposer = false
                            viewModel.refreshCommentsAfterPost()
                        },
                    )
                }
            }
        }
    }
}

private data class ReplyTarget(
    val root: Long,
    val parent: Long,
    val replyToName: String,
    val parentMid: Long? = null,
)

private data class DeleteTarget(
    val rpid: Long,
    val rootRpid: Long?,
)
