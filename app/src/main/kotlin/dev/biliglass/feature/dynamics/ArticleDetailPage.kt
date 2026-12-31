package dev.biliglass.feature.dynamics

import androidx.compose.ui.text.style.TextOverflow
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.ArticleBlock
import dev.biliglass.data.dynamics.ArticleDetail
import dev.biliglass.data.dynamics.ArticleInlineSpan
import dev.biliglass.data.dynamics.ArticleRepository
import dev.biliglass.data.dynamics.ArticleStats
import dev.biliglass.data.dynamics.DynamicComment
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.community.formatTimestamp
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.MemberSpace
import kotlinx.coroutines.launch

@Composable
fun ArticleDetailPage(
    cvid: Long,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { ArticleRepository(app.apiClient, app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    var article by remember(cvid) { mutableStateOf<ArticleDetail?>(null) }
    var loading by remember(cvid) { mutableStateOf(true) }
    var errorMessage by remember(cvid) { mutableStateOf<String?>(null) }
    var actionMessage by remember(cvid) { mutableStateOf<String?>(null) }
    var comments by remember(cvid) { mutableStateOf<List<DynamicComment>>(emptyList()) }
    var commentPage by remember(cvid) { mutableIntStateOf(1) }
    var hasMoreComments by remember(cvid) { mutableStateOf(false) }
    var commentLoading by remember(cvid) { mutableStateOf(false) }
    var commentText by remember(cvid) { mutableStateOf("") }
    var reloadKey by remember(cvid) { mutableIntStateOf(0) }
    var showListPage by remember(cvid) { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    suspend fun refreshComments(pageNumber: Int) {
        when (val page = repo.loadComments(cvid, pageNumber)) {
            is ApiResult.Success -> {
                comments = if (pageNumber == 1) page.value.items else (comments + page.value.items).distinctBy { it.rpid }
                commentPage = pageNumber
                hasMoreComments = page.value.hasMore
            }
            is ApiResult.Failure -> actionMessage = page.error.message
        }
    }

    LaunchedEffect(cvid, reloadKey) {
        loading = true
        errorMessage = null
        when (val result = repo.load(cvid)) {
            is ApiResult.Success -> {
                article = result.value
                refreshComments(1)
            }
            is ApiResult.Failure -> {
                errorMessage = result.error.message
                article = null
            }
        }
        loading = false
    }

    fun toggleLike() {
        val current = article ?: return
        if (!loggedIn) {
            actionMessage = "请先登录后再点赞"
            return
        }
        scope.launch {
            when (val outcome = repo.like(cvid, current.dynId, !current.stats.liked)) {
                is WriteOutcome.Confirmed -> {
                    val liked = !current.stats.liked
                    article = current.copy(
                        stats = current.stats.copy(
                            liked = liked,
                            likeCount = (current.stats.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                        ),
                    )
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "点赞状态未确认：${outcome.error.message}"
            }
        }
    }

    if (showListPage) {
        val listId = article?.listId
        if (listId != null && listId > 0L) {
            ArticleListPage(
                listId = listId,
                modifier = modifier,
                onBack = { showListPage = false },
            )
            return
        }
    }

    fun toggleFavorite() {
        val current = article ?: return
        if (!loggedIn) {
            actionMessage = "请先登录后再收藏"
            return
        }
        scope.launch {
            when (val outcome = repo.favorite(cvid, !current.stats.favorited)) {
                is WriteOutcome.Confirmed -> {
                    val favorited = !current.stats.favorited
                    article = current.copy(
                        stats = current.stats.copy(
                            favorited = favorited,
                            favoriteCount = (current.stats.favoriteCount + if (favorited) 1 else -1).coerceAtLeast(0),
                        ),
                    )
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "收藏状态未确认：${outcome.error.message}"
            }
        }
    }

    fun shareArticle() {
        val current = article ?: return
        val title = current.title.ifBlank { "专栏 ${current.cvid}" }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "$title\nhttps://www.bilibili.com/read/cv${current.cvid}")
        }
        val opened = runCatching {
            context.startActivity(Intent.createChooser(intent, "分享专栏"))
        }.isSuccess
        if (!opened) actionMessage = "无法调起系统分享"
    }

    fun postComment() {
        val text = commentText.trim()
        if (text.isEmpty()) return
        if (!loggedIn) {
            actionMessage = "请先登录后再发表评论"
            return
        }
        scope.launch {
            when (val outcome = repo.postComment(cvid, text)) {
                is WriteOutcome.Confirmed -> {
                    commentText = ""
                    actionMessage = "评论已发送"
                    refreshComments(1)
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "评论状态未确认，请刷新专栏查看，勿重复发送"
            }
        }
    }

    GlassPageScaffold(title = "专栏详情", modifier = modifier, onBack = onBack) { padding ->
        val colors = ExtendedTheme.colors
        val layoutDirection = LocalLayoutDirection.current
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = padding.calculateLeftPadding(layoutDirection),
                        top = padding.calculateTopPadding(),
                        end = padding.calculateRightPadding(layoutDirection),
                        bottom = padding.calculateBottomPadding() + 72.dp,
                    )
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                actionMessage?.let { message ->
                    Text(
                        text = message,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                when {
                    loading -> ArticleStateMessage(
                        title = "正在加载专栏",
                        message = "正在获取正文与作者信息…",
                    )
                    errorMessage != null || article == null -> ArticleStateMessage(
                        title = "无法加载专栏",
                        message = errorMessage ?: "专栏不存在或已失效",
                        actionText = "重试",
                        onAction = { reloadKey++ },
                    )
                    else -> {
                        val current = article ?: return@Column
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(
                                        enabled = current.authorMid > 0L,
                                        role = Role.Button,
                                        onClick = {
                                            if (current.authorMid > 0L) {
                                                navigator.navigate(MemberSpace(current.authorMid))
                                            }
                                        },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CommunityAvatar(current.authorFace, current.authorName, size = 36.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        text = current.authorName.ifBlank { "未知作者" },
                                        style = TextStyles.nameCompact,
                                        color = colors.text,
                                    )
                                    val meta = current.publishTimeSeconds?.let { formatTimestamp(it) }.orEmpty()
                                    if (meta.isNotBlank()) {
                                        Text(meta, style = TextStyles.footnote, color = colors.textSecondary)
                                    }
                                }
                            }
                            Text(
                                text = current.title.ifBlank { "未命名专栏" },
                                style = TextStyles.display,
                                color = colors.text,
                            )
                            val cover = current.cover?.takeIf { it.isNotBlank() }
                            val firstBlockImage = (current.blocks.firstOrNull() as? ArticleBlock.Image)?.url
                            if (cover != null && cover != firstBlockImage) {
                                RemoteImage(
                                    url = cover,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                                    shape = Corners.md,
                                    fallbackIcon = BiliIcons.Bookmark,
                                )
                            }
                        }
                        Divider(thickness = 0.5.dp, color = colors.divider)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (current.blocks.isEmpty()) {
                                Text(
                                    text = current.contentHtml.ifBlank { "专栏正文为空" },
                                    style = TextStyles.body,
                                    color = colors.text,
                                )
                            } else {
                                current.blocks.forEach { block ->
                                    ArticleBlockView(block)
                                }
                            }
                        }
                        current.listId?.takeIf { it > 0L }?.let {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(Corners.xs)
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { showListPage = true }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "查看所属专栏文集",
                                    style = TextStyles.label,
                                    color = colors.text,
                                )
                                Icon(
                                    imageVector = BiliIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Divider(thickness = 0.5.dp, color = colors.divider)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "评论 ${CountLabel(current.stats.replyCount)}",
                                    style = TextStyles.label,
                                    color = colors.text,
                                )
                                Text(
                                    text = "转发 ${CountLabel(current.stats.shareCount)} · 赞 ${CountLabel(current.stats.likeCount)}",
                                    style = TextStyles.footnote,
                                    color = colors.textSecondary,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassInputField(
                                    value = commentText,
                                    onValueChange = { commentText = it.take(1000) },
                                    placeholder = if (loggedIn) "写下你的评论…" else "登录后评论",
                                    enabled = loggedIn,
                                    singleLine = true,
                                    imeAction = ImeAction.Send,
                                    onImeAction = { if (loggedIn && commentText.isNotBlank()) postComment() },
                                    modifier = Modifier.weight(1f),
                                )
                                GlassTextButton(
                                    text = "发送",
                                    enabled = loggedIn && commentText.isNotBlank(),
                                    onClick = { postComment() },
                                )
                            }
                            if (comments.isEmpty()) {
                                Text(
                                    text = "暂无评论",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(vertical = 16.dp),
                                )
                            }
                            comments.forEach { comment ->
                                ArticleCommentRow(comment)
                            }
                            if (hasMoreComments) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    GlassTextButton(
                                        text = if (commentLoading) "加载中…" else "加载更多评论",
                                        enabled = !commentLoading,
                                        onClick = {
                                            scope.launch {
                                                commentLoading = true
                                                refreshComments(commentPage + 1)
                                                commentLoading = false
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            ArticleActionBar(
                stats = article?.stats ?: ArticleStats(),
                enabled = article != null,
                onShare = { shareArticle() },
                onFavorite = { toggleFavorite() },
                onComment = { scope.launch { scrollState.animateScrollTo(scrollState.maxValue) } },
                onLike = { toggleLike() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ArticleCommentRow(comment: DynamicComment) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CommunityAvatar(comment.authorFace, comment.authorName, size = 30.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        text = comment.authorName.ifBlank { "用户" },
                        style = TextStyles.nameCompact,
                        color = colors.text,
                    )
                    Text(
                        text = comment.timeText,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                }
                Text(comment.message, style = TextStyles.replyDense, color = colors.text)
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun ArticleActionBar(
    stats: ArticleStats,
    enabled: Boolean,
    onShare: () -> Unit,
    onFavorite: () -> Unit,
    onComment: () -> Unit,
    onLike: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().background(colors.background).navigationBarsPadding(),
    ) {
        Divider(thickness = 0.5.dp, color = colors.divider)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArticleBarAction(
                icon = BiliIcons.Share,
                count = stats.shareCount,
                accessibilityLabel = "分享专栏",
                enabled = enabled,
                onClick = onShare,
                modifier = Modifier.weight(1f),
            )
            ArticleBarAction(
                icon = BiliIcons.Star,
                count = stats.favoriteCount,
                accessibilityLabel = if (stats.favorited) "取消收藏专栏" else "收藏专栏",
                selected = stats.favorited,
                enabled = enabled,
                onClick = onFavorite,
                modifier = Modifier.weight(1f),
            )
            ArticleBarAction(
                icon = BiliIcons.Comment,
                count = stats.replyCount,
                accessibilityLabel = "查看评论",
                enabled = enabled,
                onClick = onComment,
                modifier = Modifier.weight(1f),
            )
            ArticleBarAction(
                icon = BiliIcons.ThumbUp,
                count = stats.likeCount,
                accessibilityLabel = if (stats.liked) "取消点赞专栏" else "点赞专栏",
                selected = stats.liked,
                enabled = enabled,
                onClick = onLike,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ArticleBarAction(
    icon: ImageVector,
    count: Long,
    accessibilityLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val tint = when {
        !enabled -> colors.textDisabled
        selected -> colors.accent
        else -> colors.text
    }
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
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
                contentDescription = "$accessibilityLabel，${CountLabel(count)}"
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = accessibilityLabel.removePrefix("取消").removeSuffix("专栏") + " " + CountLabel(count),
            style = TextStyles.micro,
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun ArticleStateMessage(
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

@Composable
private fun ArticleBlockView(block: ArticleBlock) {
    val colors = ExtendedTheme.colors
    when (block) {
        is ArticleBlock.Paragraph -> {
            val text = buildAnnotatedString {
                block.spans.forEach { span -> appendArticleSpan(span, colors.accent) }
            }
            if (text.text.isNotBlank()) {
                Text(text = text, style = TextStyles.body, color = colors.text)
            }
        }
        is ArticleBlock.Heading -> Text(
            text = block.text,
            style = if (block.level <= 2) TextStyles.title else TextStyles.videoTitle,
            color = colors.text,
        )
        is ArticleBlock.Image -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RemoteImage(
                    url = block.url,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    contentScale = ContentScale.Fit,
                    fallbackIcon = BiliIcons.Bookmark,
                    shape = Corners.md,
                )
                if (block.caption?.isNotBlank() == true) {
                    Text(block.caption, style = TextStyles.footnote, color = colors.textSecondary)
                }
            }
        }
        is ArticleBlock.Quote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Corners.xs)
                    .background(colors.inset)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.width(2.dp).height(32.dp).clip(Corners.full).background(colors.accent))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    block.blocks.forEach { ArticleBlockView(it) }
                }
            }
        }
        is ArticleBlock.Code -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Corners.xs)
                    .background(colors.inset)
                    .padding(12.dp),
            ) {
                Text(
                    text = block.text,
                    style = TextStyles.caption.copy(fontFamily = FontFamily.Monospace),
                    color = colors.text,
                )
            }
        }
        ArticleBlock.Divider -> Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendArticleSpan(
    span: ArticleInlineSpan,
    linkColor: Color,
) {
    val style = SpanStyle(
        fontWeight = if (span.bold) FontWeight.Bold else null,
        fontStyle = if (span.italic) FontStyle.Italic else null,
        textDecoration = when {
            span.underline && span.strikethrough -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            span.underline -> TextDecoration.Underline
            span.strikethrough -> TextDecoration.LineThrough
            else -> null
        },
        color = if (!span.link.isNullOrBlank()) linkColor else Color.Unspecified,
    )
    withStyle(style) { append(span.text) }
}
