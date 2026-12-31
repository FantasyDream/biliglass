package dev.biliglass.feature.interaction

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.biliglass.data.comments.CommentFilter
import dev.biliglass.data.comments.CommentItem
import dev.biliglass.data.contract.ReplyDto
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.glass.floatingGlass
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.glass.translucentGlass
import dev.biliglass.designsystem.theme.CapTextScale
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.Motion
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.feed.formatCount
import dev.biliglass.feature.video.CommentActionPolicy
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.openAppLink
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val GutterWidth = 52.dp
private val GutterStart = 4.dp
private val FloorAvatarSize = 36.dp
private val FloorTop = 16.dp
private val FloorBottom = 16.dp
private val NameToBody = 8.dp
private val BodyToTime = 12.dp
private val ToReplies = 16.dp
private val ReplyGap = 16.dp
private val ReplyToTime = 8.dp
private val SubPostAvatarSize = 22.dp
private val RuleWidth = 1.25.dp
private const val RuleAlpha = 0.16f
private val BranchRadius = 12.dp
private val CapsuleHeight = 30.dp
private const val CapsuleAvatars = 3
private val CapsuleAvatarOverlap = 7.dp
private const val FoldOverLines = 8
private const val FoldToLines = 6
private val SortButtonSize = 38.dp
private val ReplyPressPad = 8.dp
private val LinkPressPad = 8.dp

val CommentFloatingCapsuleHeight = 52.dp
val CommentFloatingBarReserve = CommentFloatingCapsuleHeight + 16.dp

@Immutable
data class CommentThreadItem(
    val rpid: Long,
    val oid: Long,
    val mid: Long,
    val root: Long,
    val parent: Long,
    val authorName: String,
    val authorFace: String?,
    val ctime: Long,
    val likeCount: Long,
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val isUp: Boolean = false,
    val isPinned: Boolean = false,
    val isVip: Boolean = false,
    val message: String,
    val translatedMessage: String? = null,
    val pictures: List<String> = emptyList(),
    val replyCount: Int = 0,
    val previewReplies: List<CommentThreadItem> = emptyList(),
    val replyToName: String? = null,
)

@Immutable
data class CommentReplyThreadUi(
    val items: List<CommentThreadItem> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val count: Long = 0L,
)

@Immutable
data class CommentThreadCallbacks(
    val onLike: (CommentThreadItem) -> Unit,
    val onDislike: (CommentThreadItem) -> Unit,
    val onReply: (CommentThreadItem, Long) -> Unit,
    val onDelete: (CommentThreadItem, Long?) -> Unit,
    val onReport: (CommentThreadItem) -> Unit,
    val onTranslate: (CommentThreadItem) -> Unit,
    val onPin: ((CommentThreadItem) -> Unit)? = null,
    val onFilterUser: (CommentThreadItem) -> Unit,
    val onVerify: (CommentThreadItem) -> Unit,
    val onAuthorClick: ((Long) -> Unit)? = null,
    val onOpenSubReplies: (CommentThreadItem) -> Unit,
    val onLoadMoreReplies: (Long) -> Unit,
    val onOpenDialog: ((CommentThreadItem) -> Unit)? = null,
    val onSeek: (Long) -> Unit = {},
    val onLoginRequired: () -> Unit = {},
)

fun ReplyDto.toCommentThreadItem(
    contentOwnerMid: Long,
    liked: Boolean,
    disliked: Boolean,
    pinned: Boolean,
    translatedMessage: String?,
    replyToName: String? = null,
    isVip: Boolean = false,
): CommentThreadItem = CommentThreadItem(
    rpid = rpid,
    oid = oid,
    mid = mid,
    root = root,
    parent = parent,
    authorName = member.uname,
    authorFace = member.face,
    ctime = ctime,
    likeCount = like,
    liked = liked,
    disliked = disliked,
    isUp = contentOwnerMid > 0L && mid == contentOwnerMid,
    isPinned = pinned,
    isVip = isVip,
    message = message,
    translatedMessage = translatedMessage,
    pictures = pictures,
    replyCount = replyCount,
    previewReplies = replies.map { child ->
        child.toCommentThreadItem(
            contentOwnerMid = contentOwnerMid,
            liked = false,
            disliked = false,
            pinned = false,
            translatedMessage = null,
            replyToName = replies.firstOrNull { it.rpid == child.parent }?.member?.uname
                ?.takeIf { child.parent != 0L && child.parent != rpid },
        )
    },
    replyToName = replyToName,
)

fun CommentItem.toCommentThreadItem(
    contentOwnerMid: Long,
    liked: Boolean = this.liked,
    disliked: Boolean = this.disliked,
    pinned: Boolean = this.isUpTop,
    translatedMessage: String? = this.translatedMessage,
    replyToName: String? = null,
): CommentThreadItem = CommentThreadItem(
    rpid = rpid,
    oid = oid,
    mid = mid,
    root = root,
    parent = parent,
    authorName = member.uname,
    authorFace = member.face,
    ctime = ctime,
    likeCount = like,
    liked = liked,
    disliked = disliked,
    isUp = isUp || (contentOwnerMid > 0L && mid == contentOwnerMid),
    isPinned = pinned,
    isVip = isVip,
    message = message,
    translatedMessage = translatedMessage,
    pictures = pictures,
    replyCount = replyCount,
    previewReplies = replies.map { child ->
        child.toCommentThreadItem(
            contentOwnerMid = contentOwnerMid,
            replyToName = replies.firstOrNull { it.rpid == child.parent }?.member?.uname
                ?.takeIf { child.parent != 0L && child.parent != rpid },
        )
    },
    replyToName = replyToName,
)

@Composable
fun CommentSectionHeader(
    totalCount: Long,
    selectedSort: Int,
    onSelectSort: (Int) -> Unit,
    selectedFilter: CommentFilter,
    onSelectFilter: (CommentFilter) -> Unit,
    modifier: Modifier = Modifier,
    showExtendedFilters: Boolean = true,
    targetUserMid: Long? = null,
    onClearTargetUser: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var filterMenuExpanded by remember { mutableStateOf(false) }
    val isLatest = selectedSort == 2
    val extraFilterActive = selectedFilter == CommentFilter.Vip ||
        selectedFilter == CommentFilter.Links ||
        targetUserMid != null

    Column(modifier = modifier.fillMaxWidth().background(colors.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (totalCount > 0L) "评论 ${formatCount(totalCount)}" else "评论",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.weight(1f))
            CapTextScale {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box {
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .size(SortButtonSize)
                                .pressScale(interaction)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = PressFeedback.overlay(CircleShape),
                                    role = Role.DropdownList,
                                    onClickLabel = "切换评论排序",
                                    onClick = { sortMenuExpanded = true },
                                )
                                .semantics {
                                    contentDescription = "评论排序"
                                    stateDescription = if (isLatest) "最新" else "最热"
                                }
                                .testTag("comment_sort_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = BiliIcons.Sort,
                                contentDescription = null,
                                tint = if (isLatest) colors.text else colors.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            if (isLatest) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 7.dp, end = 7.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(colors.emphasis),
                                )
                            }
                        }
                        GlassDropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false },
                        ) {
                            GlassDropdownItem(
                                text = "最热",
                                selected = !isLatest,
                                onClick = {
                                    sortMenuExpanded = false
                                    onSelectSort(1)
                                },
                            )
                            GlassDropdownItem(
                                text = "最新",
                                selected = isLatest,
                                onClick = {
                                    sortMenuExpanded = false
                                    onSelectSort(2)
                                },
                            )
                        }
                    }

                    CommentFilterTabs(
                        labels = listOf("全部", "UP主"),
                        selectedIndex = if (selectedFilter == CommentFilter.Up) 1 else 0,
                        onSelect = { index ->
                            onSelectFilter(if (index == 1) CommentFilter.Up else CommentFilter.All)
                        },
                    )

                    if (showExtendedFilters) {
                        Box {
                            val filterInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(SortButtonSize)
                                    .pressScale(filterInteraction)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = filterInteraction,
                                        indication = PressFeedback.overlay(CircleShape),
                                        role = Role.DropdownList,
                                        onClickLabel = "筛选评论",
                                        onClick = { filterMenuExpanded = true },
                                    )
                                    .semantics { contentDescription = "筛选评论" }
                                    .testTag("comment_filter_button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = BiliIcons.Filter,
                                    contentDescription = null,
                                    tint = if (extraFilterActive) colors.text else colors.textSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                                if (extraFilterActive) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 7.dp, end = 7.dp)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(colors.emphasis),
                                    )
                                }
                            }
                            GlassDropdownMenu(
                                expanded = filterMenuExpanded,
                                onDismissRequest = { filterMenuExpanded = false },
                            ) {
                                CommentFilter.entries.forEach { filter ->
                                    GlassDropdownItem(
                                        text = filter.label,
                                        selected = selectedFilter == filter && targetUserMid == null,
                                        onClick = {
                                            filterMenuExpanded = false
                                            onSelectFilter(filter)
                                        },
                                    )
                                }
                                if (targetUserMid != null && onClearTargetUser != null) {
                                    GlassDropdownItem(
                                        text = "清除仅看该用户",
                                        onClick = {
                                            filterMenuExpanded = false
                                            onClearTargetUser()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (onClose != null) {
                        GlassIconButton(
                            icon = BiliIcons.Close,
                            contentDescription = "关闭评论",
                            onClick = onClose,
                            modifier = Modifier.size(SortButtonSize).testTag("comments_close"),
                        )
                    }
                }
            }
        }

        if (extraFilterActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectedFilter == CommentFilter.Vip || selectedFilter == CommentFilter.Links) {
                    ActiveFilterPill(
                        text = "筛选：${selectedFilter.label} ×",
                        onClick = { onSelectFilter(CommentFilter.All) },
                    )
                }
                if (targetUserMid != null && onClearTargetUser != null) {
                    ActiveFilterPill(
                        text = "只看该用户 ×",
                        onClick = onClearTargetUser,
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentFilterTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val chosen = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .pressScale(interaction)
                    .clip(Corners.sm)
                    .selectable(
                        selected = chosen,
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(Corners.sm),
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 13.5.sp,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (chosen) colors.text else colors.textSecondary,
                    maxLines = 1,
                )
                if (chosen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 2.dp)
                            .width(14.dp)
                            .height(2.dp)
                            .clip(Corners.full)
                            .background(colors.text),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveFilterPill(
    text: String,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .height(28.dp)
            .pressScale(interaction)
            .hyperOsControlSurface(shape = Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
            color = colors.text,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CommentThreadFloor(
    comment: CommentThreadItem,
    contentOwnerMid: Long,
    accountId: Long?,
    loggedIn: Boolean,
    actionEnabled: Boolean,
    replyThread: CommentReplyThreadUi?,
    maxDurationMs: Long,
    callbacks: CommentThreadCallbacks,
    modifier: Modifier = Modifier,
    canPin: Boolean = false,
    canDislike: Boolean = true,
    canTranslate: Boolean = true,
    collapsible: Boolean = true,
) {
    val colors = ExtendedTheme.colors
    val clipboard = LocalClipboardManager.current
    val ruleColor = colors.text.copy(alpha = RuleAlpha)
    var expanded by rememberSaveable(comment.rpid) { mutableStateOf(false) }
    var collapsedToCapsule by rememberSaveable(comment.rpid) { mutableStateOf(false) }
    var rootMenuExpanded by remember { mutableStateOf(false) }

    val loadedReplies = replyThread?.items.orEmpty()
    val previewReplies = comment.previewReplies
    val visibleReplies = remember(expanded, loadedReplies, previewReplies) {
        if (expanded && loadedReplies.isNotEmpty()) loadedReplies else previewReplies.take(2)
    }
    val hasReplies = comment.replyCount > 0 || visibleReplies.isNotEmpty() || loadedReplies.isNotEmpty()
    val showTimelineReplies = !collapsedToCapsule && visibleReplies.isNotEmpty()

    var floorCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val branches = remember { mutableStateMapOf<Long, LayoutCoordinates>() }
    val replyCenter = replyLineCenter()
    val interactive = !loggedIn || actionEnabled
    val requireLogin: (() -> Unit) -> Unit = { action ->
        if (!loggedIn) callbacks.onLoginRequired() else if (actionEnabled) action()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onPlaced { floorCoordinates = it },
    ) {
        if (showTimelineReplies) {
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val path = Path()
                        val stroke = Stroke(RuleWidth.toPx())
                        val x = (GutterStart + GutterWidth / 2).toPx()
                        val endX = (GutterStart + GutterWidth).toPx()
                        val radius = BranchRadius.toPx()
                        val replyCenterPx = replyCenter.toPx()
                        val avatarBottom = (FloorTop + FloorAvatarSize).toPx()
                        onDrawBehind {
                            val floor = floorCoordinates
                            if (floor != null && floor.isAttached && branches.isNotEmpty()) {
                                path.reset()
                                var maxBranchY = 0f
                                branches.values.forEach { replyCoords ->
                                    if (replyCoords.isAttached) {
                                        val y = floor.localPositionOf(replyCoords, Offset.Zero).y + replyCenterPx
                                        if (y > maxBranchY) maxBranchY = y
                                        path.branch(x, y, endX, radius)
                                    }
                                }
                                val trunkBottom = (maxBranchY - radius).coerceAtLeast(avatarBottom)
                                if (trunkBottom > avatarBottom) {
                                    path.moveTo(x, avatarBottom)
                                    path.lineTo(x, trunkBottom)
                                }
                                drawPath(path, ruleColor, style = stroke)
                            }
                        }
                    },
            )
        }

        Column(modifier = Modifier.padding(start = GutterStart, end = 16.dp)) {
            val bodyInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        interactionSource = bodyInteraction,
                        indication = PressFeedback.overlay(Corners.md),
                        onClick = {
                            requireLogin { callbacks.onReply(comment, comment.rpid) }
                        },
                        onLongClick = { rootMenuExpanded = true },
                    ),
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .width(GutterWidth)
                            .padding(top = FloorTop),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        CommunityAvatar(
                            face = comment.authorFace,
                            name = comment.authorName,
                            size = FloorAvatarSize,
                            modifier = if (callbacks.onAuthorClick != null && comment.mid > 0L) {
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { callbacks.onAuthorClick.invoke(comment.mid) }
                            } else {
                                Modifier
                            },
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                top = FloorTop,
                                bottom = if (!hasReplies) FloorBottom else 0.dp,
                            ),
                    ) {
                        CommentAuthorHeader(
                            name = comment.authorName,
                            isUp = comment.isUp,
                            isPinned = comment.isPinned,
                            isVip = comment.isVip,
                            onAuthorClick = if (callbacks.onAuthorClick != null && comment.mid > 0L) {
                                { callbacks.onAuthorClick.invoke(comment.mid) }
                            } else {
                                null
                            },
                        )
                        Spacer(modifier = Modifier.height(NameToBody))
                        CommentMessage(
                            message = comment.message,
                            maxDurationMs = maxDurationMs,
                            onSeek = callbacks.onSeek,
                            style = TextStyles.body,
                        )
                        comment.translatedMessage?.takeIf { it.isNotBlank() }?.let { translated ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = translated,
                                style = TextStyles.reply,
                                color = colors.accent,
                            )
                        }
                        if (comment.pictures.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            CommentPictureStrip(pictures = comment.pictures)
                        }
                        Spacer(modifier = Modifier.height(BodyToTime))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatCommentRelativeTime(comment.ctime),
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            CommentHeartButton(
                                liked = loggedIn && comment.liked,
                                count = comment.likeCount,
                                enabled = interactive,
                                onClick = { requireLogin { callbacks.onLike(comment) } },
                            )
                            Box {
                                val moreInteraction = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .pressScale(moreInteraction)
                                        .clip(CircleShape)
                                        .clickable(
                                            interactionSource = moreInteraction,
                                            indication = PressFeedback.overlay(CircleShape),
                                            role = Role.Button,
                                            onClickLabel = "更多操作",
                                            onClick = { rootMenuExpanded = true },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = BiliIcons.MoreVert,
                                        contentDescription = "更多操作",
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                CommentActionMenu(
                                    expanded = rootMenuExpanded,
                                    onDismiss = { rootMenuExpanded = false },
                                    comment = comment,
                                    rootRpid = comment.rpid,
                                    contentOwnerMid = contentOwnerMid,
                                    accountId = accountId,
                                    loggedIn = loggedIn,
                                    actionEnabled = actionEnabled,
                                    canPin = canPin,
                                    canDislike = canDislike,
                                    canTranslate = canTranslate,
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(comment.message))
                                    },
                                    callbacks = callbacks,
                                )
                            }
                        }
                    }
                }
            }

            if (hasReplies) {
                val displayMode = when {
                    collapsedToCapsule -> ThreadRepliesMode.Capsule
                    visibleReplies.isEmpty() && !expanded -> ThreadRepliesMode.Capsule
                    else -> ThreadRepliesMode.Timeline
                }
                val expandReplies: () -> Unit = {
                    expanded = true
                    val busy = replyThread?.loading == true || replyThread?.loadingMore == true
                    val expectedTotal = maxOf(comment.replyCount.toLong(), replyThread?.count ?: 0L)
                    val incompleteLoadedReplies = loadedReplies.isNotEmpty() &&
                        loadedReplies.size.toLong() < expectedTotal &&
                        replyThread?.hasMore != true
                    if (!busy && (loadedReplies.isEmpty() || incompleteLoadedReplies)) {
                        callbacks.onOpenSubReplies(comment)
                    }
                }
                AnimatedContent(
                    targetState = displayMode,
                    modifier = Modifier.fillMaxWidth(),
                    transitionSpec = {
                        EnterTransition.None togetherWith fadeOut(Motion.fadeOut()) using
                            SizeTransform(clip = true) { _, _ -> Motion.settle(IntSize.VisibilityThreshold) }
                    },
                    contentAlignment = Alignment.TopStart,
                    label = "commentReplies",
                ) { mode ->
                    when (mode) {
                        ThreadRepliesMode.Capsule -> {
                            SubRepliesCapsule(
                                previewAuthors = previewReplies.ifEmpty { loadedReplies }
                                    .distinctBy { it.mid }
                                    .take(CapsuleAvatars),
                                totalReplies = maxOf(comment.replyCount, visibleReplies.size, loadedReplies.size),
                                onClick = {
                                    collapsedToCapsule = false
                                    expandReplies()
                                },
                            )
                        }
                        ThreadRepliesMode.Timeline -> {
                            TimelineSubRepliesBlock(
                                rootComment = comment,
                                visibleReplies = visibleReplies,
                                totalReplyCount = maxOf(comment.replyCount, visibleReplies.size, loadedReplies.size),
                                expanded = expanded,
                                replyThread = replyThread,
                                contentOwnerMid = contentOwnerMid,
                                accountId = accountId,
                                loggedIn = loggedIn,
                                actionEnabled = actionEnabled,
                                maxDurationMs = maxDurationMs,
                                collapsible = collapsible,
                                callbacks = callbacks,
                                onPlaced = { id, coords ->
                                    if (branches[id] !== coords) branches[id] = coords
                                },
                                onExpandRequest = expandReplies,
                                onCollapse = {
                                    expanded = false
                                    collapsedToCapsule = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineSubRepliesBlock(
    rootComment: CommentThreadItem,
    visibleReplies: List<CommentThreadItem>,
    totalReplyCount: Int,
    expanded: Boolean,
    replyThread: CommentReplyThreadUi?,
    contentOwnerMid: Long,
    accountId: Long?,
    loggedIn: Boolean,
    actionEnabled: Boolean,
    maxDurationMs: Long,
    collapsible: Boolean,
    callbacks: CommentThreadCallbacks,
    onPlaced: (Long, LayoutCoordinates) -> Unit,
    onExpandRequest: () -> Unit,
    onCollapse: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val remaining = (totalReplyCount - visibleReplies.size).coerceAtLeast(0)
    val busy = replyThread?.loading == true || replyThread?.loadingMore == true
    val showFooterRow = remaining > 0 || replyThread?.hasMore == true || replyThread?.loading == true ||
        replyThread?.error != null || (expanded && collapsible) || totalReplyCount > visibleReplies.size

    Column(modifier = Modifier.fillMaxWidth().padding(top = ToReplies)) {
        visibleReplies.forEachIndexed { index, child ->
            val isLastItem = index == visibleReplies.lastIndex && !showFooterRow
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { onPlaced(child.rpid, it) },
            ) {
                Spacer(modifier = Modifier.width(GutterWidth))
                SubReplyTimelineLine(
                    reply = child,
                    rootRpid = rootComment.rpid,
                    contentOwnerMid = contentOwnerMid,
                    accountId = accountId,
                    loggedIn = loggedIn,
                    actionEnabled = actionEnabled,
                    maxDurationMs = maxDurationMs,
                    bottomSpace = if (isLastItem) FloorBottom else ReplyGap,
                    callbacks = callbacks,
                )
            }
        }
        if (showFooterRow) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = GutterWidth, bottom = FloorBottom),
            ) {
                val primaryActionText = when {
                    replyThread?.loadingMore == true -> "加载更多回复中…"
                    replyThread?.loading == true -> "加载回复中…"
                    replyThread?.error != null -> "回复加载失败，点击重试"
                    remaining > 0 -> "展开其余 $remaining 条回复"
                    replyThread?.hasMore == true -> "加载更多回复"
                    else -> "查看全部 $totalReplyCount 条回复"
                }
                val primaryColor = if (busy) colors.textSecondary else colors.accent
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (!busy) {
                                Modifier.linkPress {
                                    if (expanded && replyThread?.error != null && replyThread.hasMore) {
                                        callbacks.onLoadMoreReplies(rootComment.rpid)
                                    } else if (expanded && replyThread?.hasMore == true && replyThread.error == null) {
                                        callbacks.onLoadMoreReplies(rootComment.rpid)
                                    } else {
                                        onExpandRequest()
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Text(
                        text = primaryActionText,
                        style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = primaryColor,
                    )
                }
                if (collapsible && visibleReplies.isNotEmpty()) {
                    Text(
                        text = "收起",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .linkPress(onCollapse),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubReplyTimelineLine(
    reply: CommentThreadItem,
    rootRpid: Long,
    contentOwnerMid: Long,
    accountId: Long?,
    loggedIn: Boolean,
    actionEnabled: Boolean,
    maxDurationMs: Long,
    bottomSpace: Dp,
    callbacks: CommentThreadCallbacks,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val clipboard = LocalClipboardManager.current
    var menuExpanded by remember { mutableStateOf(false) }
    val interactive = !loggedIn || actionEnabled
    val requireLogin: (() -> Unit) -> Unit = { action ->
        if (!loggedIn) callbacks.onLoginRequired() else if (actionEnabled) action()
    }
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = bottomSpace)
            .outset(ReplyPressPad)
            .combinedClickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.md),
                onClick = { requireLogin { callbacks.onReply(reply, rootRpid) } },
                onLongClick = { menuExpanded = true },
            )
            .padding(ReplyPressPad),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                val center = replyLineCenter()
                CommunityAvatar(
                    face = reply.authorFace,
                    name = reply.authorName,
                    size = SubPostAvatarSize,
                    modifier = Modifier
                        .overhanging(center)
                        .then(
                            if (callbacks.onAuthorClick != null && reply.mid > 0L) {
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { callbacks.onAuthorClick.invoke(reply.mid) }
                            } else {
                                Modifier
                            },
                        ),
                )
                Spacer(modifier = Modifier.width(8.dp))
                FoldingSubReplyParagraph(
                    reply = reply,
                    maxDurationMs = maxDurationMs,
                    onSeek = callbacks.onSeek,
                    modifier = Modifier.weight(1f),
                )
            }
            if (reply.pictures.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                CommentPictureStrip(
                    pictures = reply.pictures,
                    modifier = Modifier.padding(start = SubPostAvatarSize + 8.dp),
                )
            }
            Row(
                modifier = Modifier.padding(start = SubPostAvatarSize + 8.dp, top = ReplyToTime),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatCommentRelativeTime(reply.ctime),
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CommentHeartButton(
                    liked = loggedIn && reply.liked,
                    count = reply.likeCount,
                    enabled = interactive,
                    onClick = { requireLogin { callbacks.onLike(reply) } },
                )
                Box {
                    val moreInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .pressScale(moreInteraction)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = moreInteraction,
                                indication = PressFeedback.overlay(CircleShape),
                                role = Role.Button,
                                onClickLabel = "更多操作",
                                onClick = { menuExpanded = true },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = BiliIcons.MoreVert,
                            contentDescription = "更多操作",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    CommentActionMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        comment = reply,
                        rootRpid = rootRpid,
                        contentOwnerMid = contentOwnerMid,
                        accountId = accountId,
                        loggedIn = loggedIn,
                        actionEnabled = actionEnabled,
                        canPin = false,
                        canDislike = false,
                        canTranslate = false,
                        onCopy = { clipboard.setText(AnnotatedString(reply.message)) },
                        callbacks = callbacks,
                    )
                }
            }
        }
    }
}

@Composable
private fun FoldingSubReplyParagraph(
    reply: CommentThreadItem,
    maxDurationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    var unfolded by rememberSaveable(reply.rpid) { mutableStateOf(false) }
    var cut by remember(reply.rpid, reply.message) { mutableStateOf<Int?>(null) }
    val checked = remember(reply.rpid, reply.message) { BooleanArray(1) }
    val fullText = remember(reply, maxDurationMs, colors.accent, colors.text, colors.textSecondary) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.textSecondary, fontWeight = FontWeight.SemiBold)) {
                append(reply.authorName.ifBlank { "匿名用户" })
            }
            if (reply.isUp) {
                append(" ")
                withStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.SemiBold)) {
                    append("[UP主]")
                }
            }
            val target = reply.replyToName
            if (!target.isNullOrBlank()) {
                withStyle(SpanStyle(color = colors.textSecondary)) {
                    append(" 回复 @$target")
                }
            }
            withStyle(SpanStyle(color = colors.textSecondary)) {
                append("：")
            }
            append(buildCommentMessage(reply.message, maxDurationMs, colors.accent))
        }
    }
    val folding = !unfolded
    val moreLabel = "展开"
    val shown = remember(fullText, cut, folding, colors.accent) {
        cut?.takeIf { folding }?.let { end ->
            buildAnnotatedString {
                append(fullText.subSequence(0, end))
                append("…")
                val style = TextLinkStyles(SpanStyle(color = colors.accent, fontWeight = FontWeight.SemiBold))
                withLink(LinkAnnotation.Clickable("expand", style) { unfolded = true }) {
                    append(moreLabel)
                }
            }
        } ?: fullText
    }
    val moreWidth = with(LocalDensity.current) { (TextStyles.reply.fontSize * (moreLabel.length + 1.5f)).toPx() }
    val hasSeek = shown.getStringAnnotations("SEEK", 0, shown.length).isNotEmpty()
    val hasLink = shown.getStringAnnotations("LINK", 0, shown.length).isNotEmpty()

    if (!hasSeek && !hasLink) {
        Text(
            text = shown,
            style = TextStyles.reply,
            color = colors.text,
            maxLines = if (folding && cut == null) FoldOverLines + 1 else Int.MAX_VALUE,
            onTextLayout = { layout ->
                if (folding && !checked[0]) {
                    checked[0] = true
                    if (layout.lineCount > FoldOverLines) {
                        val line = FoldToLines - 1
                        val y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2
                        val end = layout.getLineEnd(line, visibleEnd = true)
                        cut = minOf(end, layout.getOffsetForPosition(Offset(layout.size.width - moreWidth, y)))
                    }
                }
            },
            modifier = modifier,
        )
    } else {
        @Suppress("DEPRECATION")
        ClickableText(
            text = shown,
            style = TextStyles.reply.copy(color = colors.text),
            maxLines = if (folding && cut == null) FoldOverLines + 1 else Int.MAX_VALUE,
            onTextLayout = { layout ->
                if (folding && !checked[0]) {
                    checked[0] = true
                    if (layout.lineCount > FoldOverLines) {
                        val line = FoldToLines - 1
                        val y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2
                        val end = layout.getLineEnd(line, visibleEnd = true)
                        cut = minOf(end, layout.getOffsetForPosition(Offset(layout.size.width - moreWidth, y)))
                    }
                }
            },
            onClick = { offset ->
                shown.getStringAnnotations("SEEK", offset, offset).firstOrNull()?.let { ann ->
                    ann.item.toLongOrNull()?.let(onSeek)
                    return@ClickableText
                }
                shown.getStringAnnotations("LINK", offset, offset).firstOrNull()?.let { ann ->
                    openAppLink(context, navigator, ann.item)
                }
            },
            modifier = modifier,
        )
    }
}

@Composable
private fun SubRepliesCapsule(
    previewAuthors: List<CommentThreadItem>,
    totalReplies: Int,
    onClick: () -> Unit,
) {
    @Suppress("UNUSED_PARAMETER")
    val ignored = previewAuthors
    val colors = ExtendedTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = GutterWidth, top = ToReplies, bottom = FloorBottom),
    ) {
        Box(modifier = Modifier.linkPress(onClick)) {
            Text(
                text = if (totalReplies > 0) "展开 $totalReplies 条回复" else "查看回复",
                style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CommentAuthorHeader(
    name: String,
    isUp: Boolean,
    isPinned: Boolean,
    isVip: Boolean,
    onAuthorClick: (() -> Unit)?,
) {
    val colors = ExtendedTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = name.ifBlank { "匿名用户" },
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .then(
                    if (onAuthorClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onAuthorClick)
                    } else {
                        Modifier
                    },
                ),
        )
        if (isPinned) {
            CommentRoleBadge(
                text = "置顶",
                background = colors.emphasis.copy(alpha = if (colors.isNightMode) 0.10f else 0.08f),
                borderColor = colors.emphasis.copy(alpha = 0.24f),
                contentColor = colors.text,
            )
        }
        if (isUp) {
            CommentRoleBadge(
                text = "UP主",
                background = colors.text.copy(alpha = if (colors.isNightMode) 0.07f else 0.055f),
                borderColor = colors.divider,
                contentColor = colors.textSecondary,
            )
        }
        if (isVip && !isUp && !isPinned) {
            CommentRoleBadge(
                text = "VIP",
                background = colors.accent.copy(alpha = if (colors.isNightMode) 0.10f else 0.08f),
                borderColor = colors.accent.copy(alpha = 0.22f),
                contentColor = colors.accent,
            )
        }
    }
}

@Composable
private fun CommentRoleBadge(
    text: String,
    background: Color,
    borderColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(Corners.xs)
            .background(background, Corners.xs)
            .border(0.5.dp, borderColor, Corners.xs)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun CommentPictureStrip(
    pictures: List<String>,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pictures.take(4).forEach { picture ->
            AsyncImage(
                model = ImageRequest.Builder(context).data(picture).build(),
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(96.dp)
                    .clip(Corners.sm)
                    .background(colors.chip),
            )
        }
    }
}

@Composable
fun CommentHeartButton(
    liked: Boolean,
    count: Long,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val targetColor = when {
        !enabled -> colors.textDisabled
        liked -> colors.accent
        else -> colors.textSecondary
    }
    val tint by animateColorAsState(
        targetValue = targetColor,
        animationSpec = Motion.snap(),
        label = "commentHeartColor",
    )
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .pressScale(interaction)
            .clip(Corners.xs)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.xs),
                role = Role.Button,
                onClickLabel = if (liked) "取消点赞" else "点赞",
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        if (count > 0L) {
            Text(
                text = formatCount(count),
                style = TextStyles.footnote,
                color = tint,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = BiliIcons.ThumbUp,
            contentDescription = if (liked) "已赞" else "点赞",
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun CommentActionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    comment: CommentThreadItem,
    rootRpid: Long,
    contentOwnerMid: Long,
    accountId: Long?,
    loggedIn: Boolean,
    actionEnabled: Boolean,
    canPin: Boolean,
    canDislike: Boolean,
    canTranslate: Boolean,
    onCopy: () -> Unit,
    callbacks: CommentThreadCallbacks,
) {
    val interactive = !loggedIn || actionEnabled
    val requireLogin: (() -> Unit) -> Unit = { action ->
        if (!loggedIn) callbacks.onLoginRequired() else if (actionEnabled) action()
    }
    GlassDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        GlassDropdownItem(
            text = "回复",
            onClick = {
                onDismiss()
                requireLogin { callbacks.onReply(comment, rootRpid) }
            },
        )
        GlassDropdownItem(
            text = if (loggedIn && comment.liked) "取消点赞" else "点赞",
            selected = loggedIn && comment.liked,
            onClick = {
                onDismiss()
                requireLogin { callbacks.onLike(comment) }
            },
        )
        if (canDislike) {
            GlassDropdownItem(
                text = if (loggedIn && comment.disliked) "取消点踩" else "点踩",
                selected = loggedIn && comment.disliked,
                onClick = {
                    onDismiss()
                    if (interactive) requireLogin { callbacks.onDislike(comment) }
                },
            )
        }
        GlassDropdownItem(
            text = "复制内容",
            onClick = {
                onDismiss()
                onCopy()
            },
        )
        if (canTranslate) {
            GlassDropdownItem(
                text = "翻译",
                onClick = {
                    onDismiss()
                    callbacks.onTranslate(comment)
                },
            )
        }
        if (callbacks.onOpenDialog != null && comment.root > 0L) {
            GlassDropdownItem(
                text = "查看对话",
                onClick = {
                    onDismiss()
                    callbacks.onOpenDialog.invoke(comment)
                },
            )
        }
        GlassDropdownItem(
            text = "只看 TA",
            onClick = {
                onDismiss()
                callbacks.onFilterUser(comment)
            },
        )
        if (canPin && callbacks.onPin != null && loggedIn && accountId != null && accountId == contentOwnerMid) {
            GlassDropdownItem(
                text = if (comment.isPinned) "取消置顶" else "置顶评论",
                onClick = {
                    onDismiss()
                    callbacks.onPin.invoke(comment)
                },
            )
        }
        if (accountId != null && comment.mid == accountId) {
            GlassDropdownItem(
                text = "反诈核查",
                onClick = {
                    onDismiss()
                    if (actionEnabled) callbacks.onVerify(comment)
                },
            )
        }
        if (loggedIn && CommentActionPolicy.canDelete(comment.mid, contentOwnerMid, accountId)) {
            GlassDropdownItem(
                text = "删除",
                destructive = true,
                onClick = {
                    onDismiss()
                    if (actionEnabled) {
                        callbacks.onDelete(comment, if (comment.root > 0L && comment.root != comment.rpid) rootRpid else null)
                    }
                },
            )
        }
        GlassDropdownItem(
            text = "举报",
            destructive = true,
            onClick = {
                onDismiss()
                requireLogin { callbacks.onReport(comment) }
            },
        )
    }
}

@Composable
fun CommentFloatingBar(
    viewerFace: String?,
    viewerName: String,
    placeholder: String,
    draftText: String = "",
    enabled: Boolean = true,
    onReplyClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    val replyInteraction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(CommentFloatingCapsuleHeight)
                .floatingGlass(Corners.full, barButton = false, pressable = enabled)
                .clip(Corners.full)
                .clickable(
                    enabled = enabled,
                    interactionSource = replyInteraction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "写评论",
                    onClick = onReplyClick,
                )
                .padding(start = 10.dp, end = 16.dp)
                .testTag("comment_composer_trigger"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!viewerFace.isNullOrBlank()) {
                CommunityAvatar(
                    face = viewerFace,
                    name = viewerName,
                    size = 24.dp,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.Comment,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = if (draftText.isBlank()) {
                    AnnotatedString(placeholder)
                } else {
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.Medium)) {
                            append("草稿")
                        }
                        append("  ")
                        append(draftText.replace('\n', ' '))
                    }
                },
                fontSize = 14.sp,
                color = if (enabled) colors.textSecondary else colors.textDisabled,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (actions != null) {
            Row(
                modifier = Modifier
                    .height(CommentFloatingCapsuleHeight)
                    .floatingGlass(Corners.full, barButton = false, pressable = false)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

@Composable
fun CommentSubRepliesSheet(
    rootComment: CommentThreadItem,
    replies: List<CommentThreadItem>,
    totalCount: Long,
    loading: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    sort: Int,
    onSelectSort: (Int) -> Unit,
    contentOwnerMid: Long,
    accountId: Long?,
    loggedIn: Boolean,
    actionEnabled: Boolean,
    maxDurationMs: Long,
    viewerFace: String?,
    viewerName: String,
    callbacks: CommentThreadCallbacks,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onReplyRoot: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val sheetShape = remember { SmoothCornerShape(36.dp, top = true, bottom = false) }
    val scrimAlpha = if (colors.isNightMode) 0.40f else 0.28f
    var sortExpanded by remember { mutableStateOf(false) }
    val displayCount = maxOf(totalCount, replies.size.toLong(), rootComment.replyCount.toLong())

    BackHandler(onBack = onDismiss)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .fillMaxHeight(0.92f)
                .clip(sheetShape)
                .background(colors.sheet, sheetShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(5.dp)
                            .clip(Corners.full)
                            .background(colors.text.copy(alpha = 0.18f)),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 8.dp),
                ) {
                    GlassIconButton(
                        icon = BiliIcons.Close,
                        contentDescription = "关闭回复详情",
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                    Text(
                        text = if (displayCount > 0L) "$displayCount 条回复" else "回复详情",
                        style = TextStyles.title.copy(fontSize = 17.sp),
                        color = colors.text,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = CommentFloatingBarReserve + 12.dp),
                ) {
                    item(key = "sheet_root_${rootComment.rpid}") {
                        CommentThreadFloor(
                            comment = rootComment.copy(previewReplies = emptyList(), replyCount = 0),
                            contentOwnerMid = contentOwnerMid,
                            accountId = accountId,
                            loggedIn = loggedIn,
                            actionEnabled = actionEnabled,
                            replyThread = null,
                            maxDurationMs = maxDurationMs,
                            callbacks = callbacks,
                            collapsible = false,
                        )
                    }
                    item(key = "sheet_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = GutterStart + GutterWidth, end = 16.dp, top = 4.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$displayCount 条回复",
                                style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.text,
                                modifier = Modifier.weight(1f),
                            )
                            Box {
                                val sortInteraction = remember { MutableInteractionSource() }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .pressScale(sortInteraction)
                                        .clip(Corners.full)
                                        .clickable(
                                            interactionSource = sortInteraction,
                                            indication = PressFeedback.overlay(Corners.full),
                                            role = Role.DropdownList,
                                            onClick = { sortExpanded = true },
                                        )
                                        .padding(horizontal = 8.dp),
                                ) {
                                    Text(
                                        text = if (sort == 2) "最早" else "热门",
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                    )
                                    Icon(
                                        imageVector = BiliIcons.UnfoldMore,
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                GlassDropdownMenu(
                                    expanded = sortExpanded,
                                    onDismissRequest = { sortExpanded = false },
                                ) {
                                    GlassDropdownItem(
                                        text = "热门",
                                        selected = sort != 2,
                                        onClick = {
                                            sortExpanded = false
                                            onSelectSort(1)
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "最早",
                                        selected = sort == 2,
                                        onClick = {
                                            sortExpanded = false
                                            onSelectSort(2)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (loading && replies.isEmpty()) {
                        item(key = "sheet_loading") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            }
                        }
                    } else if (error != null && replies.isEmpty()) {
                        item(key = "sheet_error") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(text = error, style = TextStyles.caption, color = colors.textSecondary)
                                Text(
                                    text = "重试",
                                    style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.accent,
                                    modifier = Modifier.linkPress(onRetry),
                                )
                            }
                        }
                    } else {
                        items(replies, key = { "sheet_reply_${it.rpid}" }) { child ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = GutterStart + GutterWidth, end = 16.dp),
                            ) {
                                SubReplyTimelineLine(
                                    reply = child,
                                    rootRpid = rootComment.rpid,
                                    contentOwnerMid = contentOwnerMid,
                                    accountId = accountId,
                                    loggedIn = loggedIn,
                                    actionEnabled = actionEnabled,
                                    maxDurationMs = maxDurationMs,
                                    bottomSpace = ReplyGap,
                                    callbacks = callbacks,
                                )
                            }
                        }
                        if (hasMore) {
                            item(key = "sheet_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = GutterStart + GutterWidth, end = 16.dp, bottom = 16.dp),
                                ) {
                                    Text(
                                        text = if (loadingMore) "正在加载更多回复…" else "加载更多回复",
                                        style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (loadingMore) colors.textSecondary else colors.accent,
                                        modifier = if (!loadingMore) Modifier.linkPress(onLoadMore) else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            CommentFloatingBar(
                viewerFace = viewerFace,
                viewerName = viewerName,
                placeholder = "回复 @${rootComment.authorName.ifBlank { "层主" }}…",
                onReplyClick = onReplyRoot,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
fun CommentMessage(
    message: String,
    maxDurationMs: Long,
    onSeek: (Long) -> Unit,
    style: TextStyle = TextStyles.body,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val annotated = remember(message, maxDurationMs, colors.accent) {
        buildCommentMessage(message, maxDurationMs, colors.accent)
    }
    val hasSeek = annotated.getStringAnnotations("SEEK", 0, annotated.length).isNotEmpty()
    val hasLink = annotated.getStringAnnotations("LINK", 0, annotated.length).isNotEmpty()
    if (!hasSeek && !hasLink) {
        Text(text = annotated, style = style, color = colors.text)
    } else {
        @Suppress("DEPRECATION")
        ClickableText(
            text = annotated,
            style = style.copy(color = colors.text),
            onClick = { offset ->
                annotated.getStringAnnotations("SEEK", offset, offset).firstOrNull()?.let { annotation ->
                    annotation.item.toLongOrNull()?.let(onSeek)
                    return@ClickableText
                }
                annotated.getStringAnnotations("LINK", offset, offset).firstOrNull()?.let { annotation ->
                    openAppLink(context, navigator, annotation.item)
                }
            },
        )
    }
}

private val TimeCodePattern = Regex("""(?<!\d)(\d{1,2}:\d{2}(?::\d{2})?)(?!\d)""")
private val MentionPattern = Regex("""@[^\s:：,，。!！?？]{1,24}""")
private val UrlPattern = Regex(
    """https?://[^\s]+|(?:www\.)?b23\.tv/[A-Za-z0-9]+""",
    RegexOption.IGNORE_CASE,
)
private val EmojiCodeReplacements = listOf(
    "[微笑]" to "😊",
    "[大笑]" to "😄",
    "[笑]" to "😆",
    "[支持]" to "👍",
    "[喜欢]" to "❤️",
    "[打call]" to "🎉",
)

fun buildCommentMessage(
    message: String,
    maxDurationMs: Long,
    accent: Color,
): AnnotatedString {
    val rendered = EmojiCodeReplacements.fold(message) { acc, (code, emoji) -> acc.replace(code, emoji) }
    return buildAnnotatedString {
        var position = 0
        while (position < rendered.length) {
            val rest = rendered.substring(position)
            val link = if (rest.startsWith("http://", true) || rest.startsWith("https://", true) ||
                rest.startsWith("www.", true) || rest.startsWith("b23.tv/", true)
            ) {
                UrlPattern.find(rendered, position)?.takeIf { it.range.first == position }
            } else {
                null
            }
            if (link != null) {
                val raw = link.value
                val start = link.range.first
                val end = link.range.last + 1
                pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                addStringAnnotation("LINK", raw, start, end)
                append(raw)
                pop()
                position = end
                continue
            }
            if (rest.first().isDigit() && maxDurationMs > 0L) {
                val time = TimeCodePattern.find(rendered, position)?.takeIf { it.range.first == position }
                if (time != null) {
                    val raw = time.value
                    val ms = parseTimeCodeMs(raw)
                    val start = time.range.first
                    val end = time.range.last + 1
                    if (ms != null && ms in 0L..maxDurationMs) {
                        pushStyle(
                            SpanStyle(
                                color = accent,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline,
                            ),
                        )
                        addStringAnnotation("SEEK", ms.toString(), start, end)
                        append(raw)
                        pop()
                        position = end
                        continue
                    }
                }
            }
            if (rest.first() == '@') {
                val mention = MentionPattern.find(rendered, position)?.takeIf { it.range.first == position }
                if (mention != null) {
                    val raw = mention.value
                    pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    append(raw)
                    pop()
                    position = mention.range.last + 1
                    continue
                }
            }
            append(rendered[position])
            position++
        }
    }
}

private fun parseTimeCodeMs(raw: String): Long? {
    val parts = raw.split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> (parts[0] * 60L + parts[1]) * 1000L
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
        else -> null
    }
}

fun formatCommentRelativeTime(seconds: Long): String {
    if (seconds <= 0L) return ""
    val nowSec = System.currentTimeMillis() / 1000L
    val diff = (nowSec - seconds).coerceAtLeast(0L)
    return when {
        diff < 60L -> "刚刚"
        diff < 3600L -> "${diff / 60L}分钟前"
        diff < 86400L -> "${diff / 3600L}小时前"
        diff < 86400L * 7L -> "${diff / 86400L}天前"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(seconds * 1000L))
    }
}

private fun Path.branch(x: Float, y: Float, endX: Float, radius: Float) {
    moveTo(x, y - radius)
    arcTo(Rect(x, y - 2 * radius, x + 2 * radius, y), startAngleDegrees = 180f, sweepAngleDegrees = -90f, forceMoveTo = false)
    lineTo(endX, y)
}

@Composable
private fun replyLineCenter(): Dp = with(LocalDensity.current) { (TextStyles.reply.fontSize.toPx() / 2f).toDp() }

private fun Modifier.overhanging(at: Dp? = null): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0))
    layout(placeable.width, 0) {
        placeable.place(0, (at?.roundToPx() ?: 0) - placeable.height / 2)
    }
}

private fun Modifier.outset(pad: Dp): Modifier = layout { measurable, constraints ->
    val px = pad.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            maxWidth = if (constraints.maxWidth == Int.MAX_VALUE) Int.MAX_VALUE else constraints.maxWidth + 2 * px,
            maxHeight = if (constraints.maxHeight == Int.MAX_VALUE) Int.MAX_VALUE else constraints.maxHeight + 2 * px,
        ),
    )
    layout(placeable.width - 2 * px, placeable.height - 2 * px) {
        placeable.place(-px, -px)
    }
}

private fun Modifier.linkPress(onClick: () -> Unit): Modifier = this
    .outset(LinkPressPad)
    .clickable(interactionSource = null, indication = PressFeedback.overlay(Corners.sm), onClick = onClick)
    .padding(LinkPressPad)

private enum class ThreadRepliesMode { Capsule, Timeline }
