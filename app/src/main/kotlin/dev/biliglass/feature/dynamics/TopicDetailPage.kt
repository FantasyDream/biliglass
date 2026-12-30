package dev.biliglass.feature.dynamics

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicsRepository
import dev.biliglass.data.dynamics.TopicRepository
import dev.biliglass.data.dynamics.TopicTop
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.DynamicCard
import dev.biliglass.feature.community.openDynamicArticle
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.launch

private class TopicSortFeedState {
    var items by mutableStateOf<List<DynamicItem>>(emptyList())
    var nextOffset by mutableStateOf<String?>(null)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var retryKey by mutableIntStateOf(0)
    var foldLoading by mutableStateOf(false)
    var foldItems by mutableStateOf<List<DynamicItem>>(emptyList())
    var foldError by mutableStateOf<String?>(null)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopicDetailPage(
    topicId: Long?,
    name: String = "",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { TopicRepository(app.apiClient, app.httpClients) }
    val dynamicsRepo = remember { DynamicsRepository(app.apiClient, app.httpClients) }
    var title by remember(topicId, name) { mutableStateOf(name.ifBlank { "话题详情" }) }
    var top by remember(topicId) { mutableStateOf<TopicTop?>(null) }
    var topReloadKey by remember(topicId) { mutableIntStateOf(0) }
    var actionMessage by remember(topicId) { mutableStateOf<String?>(null) }
    var showFold by remember(topicId) { mutableStateOf(false) }
    val sortStates = remember(topicId) { List(2) { TopicSortFeedState() } }
    val pagerState = rememberPagerState(initialPage = 0) { sortStates.size }

    LaunchedEffect(topicId, topReloadKey) {
        val id = topicId
        if (id == null || id <= 0L) return@LaunchedEffect
        when (val topResult = repo.loadTop(id)) {
            is ApiResult.Success -> {
                top = topResult.value
                title = topResult.value.info.name.ifBlank { title }
            }
            is ApiResult.Failure -> Unit
        }
    }

    fun loadMore(state: TopicSortFeedState, sort: Int) {
        val id = topicId ?: return
        val cursor = state.nextOffset ?: return
        if (state.loading || state.loadingMore || !state.hasMore) return
        state.loadingMore = true
        scope.launch {
            when (val feed = repo.loadFeed(id, offset = cursor, sortBy = sort)) {
                is ApiResult.Success -> {
                    state.items = (state.items + feed.value.items).distinctBy { it.id }
                    state.nextOffset = feed.value.offset
                    state.hasMore = feed.value.hasMore && feed.value.items.isNotEmpty()
                }
                is ApiResult.Failure -> actionMessage = feed.error.message
            }
            state.loadingMore = false
        }
    }

    fun retrySort(state: TopicSortFeedState) {
        state.retryKey++
        if (top == null) topReloadKey++
    }

    GlassPageScaffold(title = title, modifier = modifier, onBack = onBack) { padding ->
        if (topicId == null || topicId <= 0L) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                TopicStateMessage(
                    title = "话题不可用",
                    message = "该话题缺少可用的 topic_id，请从话题推荐列表或带 ID 的话题标签进入。",
                )
            }
            return@GlassPageScaffold
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().padding(padding),
            beyondViewportPageCount = 1,
        ) { page ->
            val sort = if (page == 1) 1 else 0
            val state = sortStates[sort]
            val pageId = topicId

            LaunchedEffect(pageId, sort, state.retryKey) {
                if (pageId == null || pageId <= 0L) {
                    state.loading = false
                    return@LaunchedEffect
                }
                state.loading = true
                state.error = null
                when (val feed = repo.loadFeed(pageId, sortBy = sort)) {
                    is ApiResult.Success -> {
                        state.items = feed.value.items
                        state.nextOffset = feed.value.offset
                        state.hasMore = feed.value.hasMore
                        state.error = null
                    }
                    is ApiResult.Failure -> {
                        state.items = emptyList()
                        state.nextOffset = null
                        state.hasMore = false
                        state.error = feed.error.message
                    }
                }
                state.loading = false
            }

            LaunchedEffect(showFold, pageId, sort, state.retryKey) {
                if (!showFold || pageId == null || pageId <= 0L) {
                    state.foldLoading = false
                    return@LaunchedEffect
                }
                state.foldLoading = true
                state.foldError = null
                when (val result = repo.loadFold(pageId, sort)) {
                    is ApiResult.Success -> state.foldItems = result.value
                    is ApiResult.Failure -> state.foldError = result.error.message
                }
                state.foldLoading = false
            }

            val pageSemantics = if (page == pagerState.currentPage) {
                Modifier
            } else {
                Modifier.clearAndSetSemantics { }
            }
            Box(modifier = pageSemantics.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.Top,
                ) {
                    actionMessage?.let { message ->
                        item(key = "topic_action_message") {
                            Text(
                                text = message,
                                style = TextStyles.caption,
                                color = ExtendedTheme.colors.textSecondary,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    top?.let { currentTop ->
                        item(key = "topic_header") {
                            TopicHeader(
                                top = currentTop,
                                onLike = {
                                    scope.launch {
                                        when (val outcome = repo.like(currentTop.info.id ?: return@launch, currentTop.info.isLiked)) {
                                            is WriteOutcome.Confirmed -> {
                                                val liked = !currentTop.info.isLiked
                                                top = currentTop.copy(
                                                    info = currentTop.info.copy(
                                                        isLiked = liked,
                                                        likeCount = (currentTop.info.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                                                    ),
                                                )
                                            }
                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                            is WriteOutcome.Uncertain -> actionMessage = "话题点赞状态未确认"
                                        }
                                    }
                                },
                                onFavorite = {
                                    scope.launch {
                                        when (val outcome = repo.favorite(currentTop.info.id ?: return@launch, currentTop.info.isFavorite)) {
                                            is WriteOutcome.Confirmed -> {
                                                val favorite = !currentTop.info.isFavorite
                                                top = currentTop.copy(
                                                    info = currentTop.info.copy(
                                                        isFavorite = favorite,
                                                        favoriteCount = (currentTop.info.favoriteCount + if (favorite) 1 else -1).coerceAtLeast(0),
                                                    ),
                                                )
                                            }
                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                            is WriteOutcome.Uncertain -> actionMessage = "话题关注状态未确认"
                                        }
                                    }
                                },
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    item(key = "topic_sort_bar") {
                        TopicSortBar(
                            sortBy = sort,
                            showFold = showFold,
                            onSort = { index ->
                                val target = if (index == 1) 1 else 0
                                if (target != pagerState.currentPage) {
                                    scope.launch {
                                        runCatching { pagerState.animateScrollToPage(target) }
                                    }
                                }
                            },
                            onToggleFold = { showFold = !showFold },
                        )
                    }
                    if (showFold) {
                        item(key = "topic_fold") {
                            TopicFoldSection(
                                loading = state.foldLoading,
                                error = state.foldError,
                                items = state.foldItems,
                                onOpen = { foldId -> navigator.navigate(DynamicDetail(foldId, type = 1)) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                    when {
                        state.loading && state.items.isEmpty() -> item(key = "topic_loading") {
                            TopicStateMessage(
                                title = "正在加载话题",
                                message = "正在获取话题资料与动态…",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                            )
                        }
                        state.error != null && state.items.isEmpty() -> item(key = "topic_error") {
                            TopicStateMessage(
                                title = "话题加载失败",
                                message = state.error.orEmpty(),
                                actionText = "重试",
                                onAction = { retrySort(state) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                            )
                        }
                        state.items.isEmpty() -> item(key = "topic_empty") {
                            TopicStateMessage(
                                title = "暂无话题动态",
                                message = "这个话题还没有新动态，稍后再来看看。",
                                actionText = "刷新",
                                onAction = { retrySort(state) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                            )
                        }
                        else -> {
                            items(state.items, key = { it.id }) { item ->
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    DynamicCard(
                                        item = item,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        onClick = { navigator.navigate(DynamicDetail(item.id, type = 1)) },
                                        onAuthorClick = { mid -> navigator.navigate(MemberSpace(mid)) },
                                        onTopicClick = { topic -> navigator.navigate(dev.biliglass.navigation.TopicDetail(topic.id, topic.name)) },
                                        onVideoClick = { video ->
                                            when {
                                                video.bvid != null || video.aid != null ->
                                                    navigator.navigate(VideoDetail(bvid = video.bvid, aid = video.aid, cid = video.cid))
                                                video.epid != null || video.seasonId != null ->
                                                    navigator.navigate(BangumiDetail(epId = video.epid, seasonId = video.seasonId))
                                                !video.jumpUrl.isNullOrBlank() ->
                                                    navigator.navigate(dev.biliglass.navigation.Web(video.jumpUrl))
                                            }
                                        },
                                        onArticleClick = { article ->
                                            openDynamicArticle(navigator, article, fallbackDynamicId = item.forward?.id ?: item.id)
                                        },
                                        onLike = {
                                            scope.launch {
                                                when (val outcome = dynamicsRepo.like(item.id, !item.stats.liked)) {
                                                    is WriteOutcome.Confirmed -> {
                                                        val liked = !item.stats.liked
                                                        state.items = state.items.map { current ->
                                                            if (current.id == item.id) current.copy(
                                                                stats = current.stats.copy(
                                                                    liked = liked,
                                                                    likeCount = (current.stats.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                                                                ),
                                                            ) else current
                                                        }
                                                    }
                                                    is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                    is WriteOutcome.Uncertain -> actionMessage = "操作状态未确认"
                                                }
                                            }
                                        },
                                        onComment = { navigator.navigate(DynamicDetail(item.id, type = 1)) },
                                        onForward = { navigator.navigate(DynamicDetail(item.id, type = 1)) },
                                        onReserve = {
                                            val reserve = item.reserve
                                            if (reserve == null) {
                                                actionMessage = "预约信息不可用"
                                            } else {
                                                scope.launch {
                                                    when (val outcome = dynamicsRepo.clickReserve(item.id, reserve)) {
                                                        is WriteOutcome.Confirmed -> {
                                                            state.items = state.items.map { current ->
                                                                if (current.id == item.id) current.copy(reserve = outcome.value) else current
                                                            }
                                                        }
                                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                        is WriteOutcome.Uncertain -> actionMessage = "预约状态未确认，请刷新后查看"
                                                    }
                                                }
                                            }
                                        },
                                    )
                                    Divider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.5.dp,
                                        color = ExtendedTheme.colors.divider,
                                    )
                                }
                            }
                            item(key = "topic_footer") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        state.loadingMore -> Text(
                                            "正在加载更多…",
                                            style = TextStyles.caption,
                                            color = ExtendedTheme.colors.textSecondary,
                                        )
                                        state.hasMore -> GlassTextButton(text = "加载更多", onClick = { loadMore(state, sort) })
                                        else -> Text(
                                            "已加载全部话题动态",
                                            style = TextStyles.caption,
                                            color = ExtendedTheme.colors.textSecondary,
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
private fun TopicHeader(
    top: TopicTop,
    onLike: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val info = top.info
    val creator = top.creatorName?.takeIf { it.isNotBlank() } ?: info.creatorName?.takeIf { it.isNotBlank() }
    val creatorMid = top.creatorMid ?: info.creatorMid
    Column(
        modifier = modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (creator != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CommunityAvatar(null, creator, size = 28.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "发起人 $creator",
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    creatorMid?.let { mid ->
                        Text(
                            text = "UID $mid",
                            style = TextStyles.micro,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            text = if (info.name.startsWith("#")) info.name else "#${info.name}",
            style = TextStyles.title,
            color = colors.text,
        )
        if (info.description.isNotBlank()) {
            Text(
                text = info.description,
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "浏览 ${CountLabel(info.viewCount)} · 讨论 ${CountLabel(info.discussCount)}",
                style = TextStyles.footnote,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            TopicAction(
                icon = BiliIcons.Favorite,
                text = if (info.isLiked) "已赞 ${CountLabel(info.likeCount)}" else "赞 ${CountLabel(info.likeCount)}",
                selected = info.isLiked,
                onClick = onLike,
            )
            TopicAction(
                icon = BiliIcons.Bookmark,
                text = if (info.isFavorite) "已收藏 ${CountLabel(info.favoriteCount)}" else "收藏 ${CountLabel(info.favoriteCount)}",
                selected = info.isFavorite,
                onClick = onFavorite,
            )
        }
    }
}

@Composable
private fun TopicAction(
    icon: ImageVector,
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val tint = if (selected) colors.accent else colors.textSecondary
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = TextStyles.footnote,
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun TopicSortBar(
    sortBy: Int,
    showFold: Boolean,
    onSort: (Int) -> Unit,
    onToggleFold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TopicSortTab(
                text = "综合排序",
                selected = sortBy == 0,
                onClick = { onSort(0) },
            )
            TopicSortTab(
                text = "最新排序",
                selected = sortBy == 1,
                onClick = { onSort(1) },
            )
            Spacer(Modifier.weight(1f))
            GlassTextButton(
                text = if (showFold) "收起折叠" else "折叠内容",
                color = colors.textSecondary,
                onClick = onToggleFold,
            )
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun TopicSortTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .widthIn(min = 84.dp)
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (selected) colors.accent else colors.textSecondary,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .width(28.dp)
                .height(2.dp)
                .background(if (selected) colors.accent else Color.Transparent, Corners.full),
        )
    }
}

@Composable
private fun TopicFoldSection(
    loading: Boolean,
    error: String?,
    items: List<DynamicItem>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().background(colors.inset).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("折叠动态", style = TextStyles.nameCompact, color = colors.text)
        when {
            loading -> Text("正在加载折叠内容…", style = TextStyles.caption, color = colors.textSecondary)
            error != null -> Text(error, style = TextStyles.caption, color = colors.warning)
            items.isEmpty() -> Text("暂无折叠动态", style = TextStyles.caption, color = colors.textSecondary)
            else -> items.forEachIndexed { index, fold ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpen(fold.id) }
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        fold.author?.name ?: "用户",
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                    Text(
                        fold.content.ifBlank { fold.title ?: "查看动态" },
                        style = TextStyles.replyDense,
                        color = colors.text,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (index < items.lastIndex) {
                    Divider(thickness = 0.5.dp, color = colors.divider)
                }
            }
        }
    }
}

@Composable
private fun TopicStateMessage(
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
