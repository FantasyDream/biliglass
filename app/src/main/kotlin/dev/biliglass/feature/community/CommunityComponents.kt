package dev.biliglass.feature.community

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.data.dynamics.DynamicArticleCard
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicLiveCard
import dev.biliglass.data.dynamics.DynamicTopic
import dev.biliglass.data.dynamics.DynamicVideoCard
import dev.biliglass.data.dynamics.DynamicVoteOption
import dev.biliglass.data.dynamics.normalizeDynamicMediaUrl
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LinkResolution
import dev.biliglass.navigation.LinkResolver
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Navigator
import dev.biliglass.navigation.UnknownLinkPolicy
import dev.biliglass.navigation.Web
import dev.biliglass.platform.android.SystemBrowser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackIcon: ImageVector = BiliIcons.PlayArrow,
    shape: Shape = Corners.md,
) {
    val context = LocalContext.current
    val loader = remember(context) { AppImageLoader.get(context) }
    val resolvedUrl = normalizeDynamicMediaUrl(url)
    Box(
        modifier = modifier
            .clip(shape)
            .background(ExtendedTheme.colors.chip),
        contentAlignment = Alignment.Center,
    ) {
        if (!resolvedUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(resolvedUrl).crossfade(false).build(),
                imageLoader = loader,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = ExtendedTheme.colors.textSecondary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

fun openDynamicArticle(
    navigator: Navigator,
    article: DynamicArticleCard,
    fallbackDynamicId: String? = null,
) {
    val cvid = article.cvid?.takeIf { it > 0L }
    if (cvid != null) {
        navigator.navigate(ArticleDetail(cvid))
        return
    }
    val rawUrl = article.jumpUrl?.trim()?.takeIf { it.isNotBlank() }
    if (rawUrl != null) {
        val normalized = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        when (val resolved = LinkResolver.resolve(normalized)) {
            is LinkResolution.Open -> {
                navigator.navigate(resolved.destination)
                return
            }
            else -> {
                navigator.navigate(Web(normalized))
                return
            }
        }
    }
    fallbackDynamicId?.takeIf { it.isNotBlank() }?.let { id ->
        navigator.navigate(DynamicDetail(id, type = 1))
    }
}

@Composable
private fun DynamicRemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackIcon: ImageVector = BiliIcons.PlayArrow,
    shape: Shape = Corners.md,
) {
    RemoteImage(
        url = normalizeDynamicMediaUrl(url),
        modifier = modifier,
        contentScale = contentScale,
        fallbackIcon = fallbackIcon,
        shape = shape,
    )
}

@Composable
fun CommunityAvatar(
    face: String?,
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(colors.accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (!face.isNullOrBlank()) {
            RemoteImage(
                url = face,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                fallbackIcon = BiliIcons.Person,
            )
        } else {
            Text(
                text = name.trim().take(1).ifEmpty { "B" },
                style = TextStyles.name,
                color = colors.accent,
            )
        }
    }
}

fun CountLabel(count: Long): String = when {
    count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.toString()
}

internal fun formatDynamicVideoStat(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val numeric = trimmed.toLongOrNull() ?: return trimmed
    return CountLabel(numeric)
}

internal fun shouldShowDynamicHeaderTitle(item: DynamicItem): Boolean {
    val headerTitle = item.title?.trim().orEmpty()
    if (headerTitle.isEmpty()) return false
    val videoTitle = item.video?.title?.trim().orEmpty()
    if (videoTitle.isNotEmpty() && headerTitle == videoTitle) return false
    val articleTitle = item.article?.title?.trim().orEmpty()
    if (articleTitle.isNotEmpty() && headerTitle == articleTitle) return false
    val liveTitle = item.live?.title?.trim().orEmpty()
    if (liveTitle.isNotEmpty() && headerTitle == liveTitle) return false
    return true
}

internal fun dynamicActionLabel(count: Long, fallback: String): String =
    if (count > 0L) CountLabel(count) else fallback

@Composable
fun SocialAction(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .pressScale(interaction)
            .clip(Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        val tint = if (selected) colors.accent else colors.textSecondary
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text = text, style = TextStyles.footnote, color = tint, maxLines = 1)
    }
}

@Composable
fun DynamicCard(
    item: DynamicItem,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onAuthorClick: (Long) -> Unit = {},
    onTopicClick: (DynamicTopic) -> Unit = {},
    onVideoClick: (DynamicVideoCard) -> Unit = {},
    onArticleClick: (DynamicArticleCard) -> Unit = {},
    onLiveClick: ((DynamicLiveCard) -> Unit)? = null,
    onLike: (() -> Unit)? = null,
    onComment: (() -> Unit)? = null,
    onForward: (() -> Unit)? = null,
    onVote: ((DynamicVoteOption) -> Unit)? = null,
    onReserve: (() -> Unit)? = null,
    showActions: Boolean = true,
    compact: Boolean = false,
    depth: Int = 0,
    containerColor: Color? = null,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    var contentExpanded by remember(item.id, item.content) { mutableStateOf(false) }
    var contentOverflow by remember(item.id, item.content) { mutableStateOf(false) }
    fun openUrl(raw: String) {
        when (val resolution = LinkResolver.resolve(raw, UnknownLinkPolicy.Web)) {
            is LinkResolution.Open -> navigator.navigate(resolution.destination)
            is LinkResolution.ControlledWeb -> navigator.navigate(Web(resolution.url))
            is LinkResolution.External -> {
                if (!SystemBrowser.open(context, resolution.url)) {
                    Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
                }
            }
            is LinkResolution.Rejected -> Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
        }
    }
    val flush = depth == 0 && containerColor == null
    GlassCard(
        modifier = modifier
            .fillMaxWidth(),
        onClick = onClick,
        shape = if (flush) SmoothCornerShape(0.dp) else Corners.md,
        color = containerColor ?: if (flush) colors.background else colors.card,
        elevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (flush) Modifier.padding(vertical = 14.dp)
                    else Modifier.padding(if (compact) 10.dp else 12.dp),
                ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
        ) {
            val author = item.author
            if (author != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(
                        enabled = author.mid > 0L,
                        onClick = { if (author.mid > 0L) onAuthorClick(author.mid) },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CommunityAvatar(author.face, author.name, size = if (compact) 30.dp else 38.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = author.name.ifBlank { "未知用户" },
                                style = TextStyles.nameCompact.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            author.badgeText?.takeIf { it.isNotBlank() }?.let { badge ->
                                Text(
                                    text = badge,
                                    style = TextStyles.footnote,
                                    color = colors.accent,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(Corners.full)
                                        .background(colors.accent.copy(alpha = 0.12f))
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        val meta = listOfNotNull(
                            author.pubTime.takeIf { it.isNotBlank() },
                            author.pubAction.takeIf { it.isNotBlank() }
                                ?: author.officialText?.takeIf { it.isNotBlank() }?.take(16),
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = TextStyles.footnote,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (author.isTop) {
                        Text(
                            text = "置顶",
                            style = TextStyles.footnote,
                            color = colors.accent,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(Corners.full)
                                .background(colors.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (shouldShowDynamicHeaderTitle(item)) {
                item.title?.trim()?.let { title ->
                    Text(
                        text = title,
                        style = if (compact) TextStyles.nameCompact else TextStyles.name,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.content.isNotBlank()) {
                val collapsedLines = when {
                    item.video != null && compact -> 2
                    item.video != null -> 3
                    compact -> 3
                    else -> 4
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.content,
                        style = if (compact) TextStyles.replyDense else TextStyles.bodyCompact,
                        color = colors.text,
                        maxLines = if (contentExpanded) Int.MAX_VALUE else collapsedLines,
                        overflow = if (contentExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!contentExpanded) contentOverflow = result.hasVisualOverflow
                        },
                    )
                    if (contentExpanded || contentOverflow) {
                        Text(
                            text = if (contentExpanded) "收起" else "全文",
                            style = TextStyles.label,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(Corners.full)
                                .clickable(role = Role.Button) { contentExpanded = !contentExpanded }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
            item.topic?.takeIf { it.name.isNotBlank() || it.id != null }?.let { topic ->
                val label = if (topic.name.startsWith("#")) topic.name else "#${topic.name}"
                Text(
                    text = label,
                    style = TextStyles.caption,
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(Corners.full)
                        .background(colors.accent.copy(alpha = 0.10f))
                        .clickable(role = Role.Button) { onTopicClick(topic) }
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
            val articleCover = item.article?.cover?.trim()?.takeIf { it.isNotEmpty() }
            val displayImages = if (articleCover != null) {
                item.images.filterNot { it.trim() == articleCover }
            } else {
                item.images
            }
            if (displayImages.isNotEmpty()) {
                DynamicImageGrid(displayImages)
            }
            item.video?.let { video ->
                DynamicVideoPreview(
                    video = video,
                    cardAuthorName = item.author?.name,
                    compact = compact,
                    onClick = { onVideoClick(video) },
                )
            }
            item.live?.let { live ->
                DynamicLivePreview(
                    live = live,
                    compact = compact,
                    onClick = {
                        when {
                            onLiveClick != null -> onLiveClick(live)
                            live.roomId != null && live.roomId > 0L -> navigator.navigate(LiveRoom(live.roomId))
                            !live.jumpUrl.isNullOrBlank() -> openUrl(live.jumpUrl)
                        }
                    },
                )
            }
            item.article?.let { article ->
                DynamicArticlePreview(article, onClick = { onArticleClick(article) })
            }
            item.vote?.let { vote ->
                val voteExpired = vote.endTime?.let {
                    it <= System.currentTimeMillis() / 1000L
                } == true
                val showVoteResults = vote.voted || voteExpired
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners.md)
                        .background(colors.card)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(vote.title.ifBlank { "投票" }, style = TextStyles.nameCompact, color = colors.text)
                    if (vote.description.isNotBlank()) {
                        Text(vote.description, style = TextStyles.caption, color = colors.textSecondary)
                    }
                    vote.options.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(
                                enabled = onVote != null && !vote.voted && !voteExpired,
                                onClick = { onVote?.invoke(option) },
                            ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!option.imageUrl.isNullOrBlank()) {
                                DynamicRemoteImage(
                                    url = option.imageUrl,
                                    modifier = Modifier.width(56.dp).height(40.dp),
                                    fallbackIcon = BiliIcons.PlayArrow,
                                )
                            }
                            Text(
                                text = (if (option.selected) "● " else "○ ") + option.text,
                                style = TextStyles.caption,
                                color = if (option.selected) colors.accent else colors.text,
                                modifier = Modifier.weight(1f),
                            )
                            if (showVoteResults) {
                                Text(CountLabel(option.count), style = TextStyles.footnote, color = colors.textSecondary)
                            }
                        }
                    }
                    Text(
                        buildString {
                            append("共 ").append(CountLabel(vote.totalVotes)).append(" 票")
                            when {
                                vote.voted -> append(" · 已参与")
                                voteExpired -> append(" · 已截止")
                                vote.multiSelect -> append(" · 多选，点击选择")
                                onVote != null -> append(" · 点击选项投票")
                            }
                        },
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                }
            }
            item.reserve?.let { reserve ->
                val desc3Jump = reserve.description3JumpUrl?.takeIf { it.isNotBlank() }
                val buttonJump = reserve.jumpUrl?.takeIf { it.isNotBlank() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners.md)
                        .background(colors.card)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(reserve.title, style = TextStyles.nameCompact, color = colors.text)
                        if (reserve.description.isNotBlank()) {
                            Text(reserve.description, style = TextStyles.caption, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (reserve.description3.isNotBlank()) {
                            Text(
                                text = reserve.description3,
                                style = TextStyles.footnote,
                                color = colors.accent,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (desc3Jump != null) Modifier.clickable { openUrl(desc3Jump) } else Modifier,
                            )
                        }
                    }
                    if (onReserve != null || buttonJump != null) {
                        val label = reserve.jumpText?.takeIf { it.isNotBlank() }
                            ?: if (reserve.reserved) reserve.checkText ?: "已预约" else reserve.uncheckText ?: "预约"
                        GlassButton(
                            text = label,
                            prominent = !reserve.reserved && buttonJump == null,
                            enabled = buttonJump != null || (onReserve != null && !reserve.buttonDisabled),
                            onClick = {
                                if (buttonJump != null) openUrl(buttonJump) else onReserve?.invoke()
                            },
                        )
                    }
                }
            }
            item.forward?.let { forward ->
                if (depth >= 2) {
                    Text(
                        text = "转发内容层级过深，点击查看详情",
                        style = TextStyles.caption,
                        color = colors.accent,
                    )
                } else {
                    DynamicCard(
                        item = forward,
                        onClick = onClick,
                        onAuthorClick = onAuthorClick,
                        onTopicClick = onTopicClick,
                        onVideoClick = onVideoClick,
                        onArticleClick = onArticleClick,
                        onLiveClick = onLiveClick,
                        showActions = false,
                        compact = true,
                        depth = depth + 1,
                        containerColor = colors.card,
                    )
                }
            }
            if (showActions) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SocialAction(
                        icon = BiliIcons.Favorite,
                        text = dynamicActionLabel(item.stats.likeCount, "点赞"),
                        selected = item.stats.liked,
                        enabled = onLike != null,
                        modifier = Modifier.weight(1f),
                        onClick = { onLike?.invoke() },
                    )
                    SocialAction(
                        icon = BiliIcons.Comment,
                        text = dynamicActionLabel(item.stats.commentCount, "评论"),
                        enabled = onComment != null,
                        modifier = Modifier.weight(1f),
                        onClick = { onComment?.invoke() },
                    )
                    SocialAction(
                        icon = BiliIcons.Share,
                        text = dynamicActionLabel(item.stats.forwardCount, "转发"),
                        enabled = onForward != null,
                        modifier = Modifier.weight(1f),
                        onClick = { onForward?.invoke() },
                    )
                }
            }
        }
    }
}

@Composable
private fun DynamicImageGrid(images: List<String>) {
    val shown = images.take(9)
    var viewingIndex by remember(shown) { mutableStateOf<Int?>(null) }
    when (shown.size) {
        0 -> return
        1 -> DynamicRemoteImage(
            url = shown.first(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .aspectRatio(16f / 10f)
                .clickable(role = Role.Image) { viewingIndex = 0 },
        )
        2 -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            shown.forEachIndexed { index, url ->
                DynamicRemoteImage(
                    url = url,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1f)
                        .clickable(role = Role.Image) { viewingIndex = index },
                )
            }
        }
        3 -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            shown.forEachIndexed { index, url ->
                DynamicRemoteImage(
                    url = url,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(1f)
                        .clickable(role = Role.Image) { viewingIndex = index },
                )
            }
        }
        4 -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            shown.chunked(2).forEachIndexed { rowIndex, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEachIndexed { colIndex, url ->
                        val idx = rowIndex * 2 + colIndex
                        DynamicRemoteImage(
                            url = url,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clickable(role = Role.Image) { viewingIndex = idx },
                        )
                    }
                }
            }
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            shown.chunked(3).forEachIndexed { rowIndex, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEachIndexed { colIndex, url ->
                        val idx = rowIndex * 3 + colIndex
                        DynamicRemoteImage(
                            url = url,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clickable(role = Role.Image) { viewingIndex = idx },
                        )
                    }
                    repeat(3 - row.size) {
                        Spacer(Modifier.weight(1f).aspectRatio(1f))
                    }
                }
            }
        }
    }
    val currentIndex = viewingIndex
    if (currentIndex != null) {
        DynamicImageViewerDialog(
            images = shown,
            initialIndex = currentIndex,
            onDismiss = { viewingIndex = null },
        )
    }
}

@Composable
private fun DynamicImageViewerDialog(
    images: List<String>,
    initialIndex: Int,
    onDismiss: () -> Unit,
) {
    val safeIndex = initialIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeIndex, pageCount = { images.size })
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { images[it] },
            ) { page ->
                val normalized = normalizeDynamicMediaUrl(images[page])
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(normalized)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = "图片 ${page + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (images.size > 1) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${images.size}",
                        style = TextStyles.label,
                        color = Color.White,
                        modifier = Modifier
                            .clip(Corners.full)
                            .background(Color.White.copy(alpha = 0.16f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.Close,
                        contentDescription = "关闭图片",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DynamicVideoPreview(
    video: DynamicVideoCard,
    cardAuthorName: String?,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val playLabel = formatDynamicVideoStat(video.playText)
    val danmuLabel = formatDynamicVideoStat(video.danmuText)
    val showVideoAuthor = !video.author.isNullOrBlank() &&
        video.author.trim() != cardAuthorName?.trim()
    val coverShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .pressScale(interaction)
                .clip(coverShape)
                .background(colors.chip),
        ) {
            DynamicRemoteImage(
                url = video.cover,
                modifier = Modifier.fillMaxSize(),
                fallbackIcon = BiliIcons.PlayArrow,
                shape = coverShape,
            )
            video.badgeText?.trim()?.takeIf { it.isNotEmpty() }?.let { badge ->
                val badgeBg = when (badge) {
                    "充电专属" -> Color(0xFFE84C6E)
                    "番剧", "合集", "课堂" -> colors.accent.copy(alpha = 0.90f)
                    else -> Color.Black.copy(alpha = 0.56f)
                }
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 12.dp, end = 14.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(if (compact) 62.dp else 76.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                contentAlignment = Alignment.BottomStart,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (video.durationText.isNotBlank()) {
                            Text(
                                text = video.durationText,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Black.copy(alpha = 0.58f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        if (playLabel != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = BiliIcons.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.92f),
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = playLabel,
                                    color = Color.White.copy(alpha = 0.95f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (danmuLabel != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = BiliIcons.Danmaku,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.90f),
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = danmuLabel,
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = video.title,
                style = (if (compact) TextStyles.nameCompact else TextStyles.videoTitle).copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showVideoAuthor) {
                Text(
                    text = "UP · ${video.author}",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DynamicLivePreview(
    live: DynamicLiveCard,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val coverShape = RoundedCornerShape(12.dp)
    val isLiving = live.liveStatus == 1
    val badgeText = live.badgeText?.trim()?.takeIf { it.isNotEmpty() }
        ?: if (isLiving) "直播中" else "直播结束"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .pressScale(interaction)
                .clip(coverShape)
                .background(colors.chip),
        ) {
            DynamicRemoteImage(
                url = live.cover,
                modifier = Modifier.fillMaxSize(),
                fallbackIcon = BiliIcons.Live,
                shape = coverShape,
            )
            Text(
                text = badgeText,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 12.dp, end = 14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isLiving) Color(0xFFE84C6E) else Color.Black.copy(alpha = 0.56f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
            if (!live.areaName.isNullOrBlank() || !live.watchedText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(if (compact) 56.dp else 68.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                            ),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = live.areaName.orEmpty(),
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (!live.watchedText.isNullOrBlank()) {
                            Text(
                                text = live.watchedText,
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = live.title.ifBlank { "直播间" },
            style = (if (compact) TextStyles.nameCompact else TextStyles.videoTitle).copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DynamicArticlePreview(article: DynamicArticleCard, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Corners.md)
            .background(colors.card)
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.md),
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        if (!article.cover.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2.1f),
            ) {
                DynamicRemoteImage(
                    url = article.cover,
                    modifier = Modifier.fillMaxSize(),
                    fallbackIcon = BiliIcons.Comment,
                    shape = RoundedCornerShape(0.dp),
                )
                Text(
                    text = "专栏",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = article.title.ifBlank { "专栏" },
                style = TextStyles.nameCompact.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (article.summary.isNotBlank()) {
                Text(
                    text = article.summary,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = listOfNotNull(
                article.author,
                formatDynamicVideoStat(article.readText)?.let { "$it 阅读" },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

fun formatTimestamp(seconds: Long?): String {
    val value = seconds?.takeIf { it > 0L } ?: return ""
    return runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(value * 1000L))
    }.getOrDefault("")
}
