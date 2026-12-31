package dev.biliglass.feature.dynamics

import dev.biliglass.designsystem.scaffold.selectTabPage
import dev.biliglass.designsystem.theme.LocalMotionConfig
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.navigation.RootTab
import dev.biliglass.feature.shell.OnRootReselect
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicUp
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.data.dynamics.DynamicsRepository
import dev.biliglass.data.dynamics.TopicInfo
import dev.biliglass.data.dynamics.TopicRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.scaffold.BindBrowsingChrome
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.LocalBrowsingChrome
import dev.biliglass.designsystem.scaffold.LocalPageScroll
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.DynamicCard
import dev.biliglass.feature.community.openDynamicArticle
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.ArticleCollection
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.ComposeDynamic
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.Search
import dev.biliglass.feature.shell.LocalWindowLayout
import dev.biliglass.feature.shell.LocalShellBrowsingEnabled
import dev.biliglass.navigation.TopicDetail
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

internal enum class DynamicsTabTapAction {
    SelectTab,
    SnapCurrentTab,
    ScrollToTop,
    Refresh,
}

internal fun dynamicsTabTapAction(
    requested: DynamicsFeedTab,
    current: DynamicsFeedTab,
    currentPage: Int,
    isScrollInProgress: Boolean,
    scrolledPx: Float?,
): DynamicsTabTapAction = when {
    requested != current -> DynamicsTabTapAction.SelectTab
    currentPage != current.ordinal || isScrollInProgress -> DynamicsTabTapAction.SnapCurrentTab
    (scrolledPx ?: 0f) > 0f -> DynamicsTabTapAction.ScrollToTop
    else -> DynamicsTabTapAction.Refresh
}

internal fun dynamicsArticleListInputVisible(
    tab: DynamicsFeedTab,
    requested: Boolean,
): Boolean = requested && tab == DynamicsFeedTab.Article

internal class DynamicsPageStateHolder : ViewModel() {
    var items by mutableStateOf<List<DynamicItem>>(emptyList())
    var topics by mutableStateOf<List<TopicInfo>>(emptyList())
    var nextOffset by mutableStateOf<String?>(null)
    var hasMore by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var upState by mutableStateOf(DynamicsUpLoadState())
    var upLoadGeneration by mutableIntStateOf(0)
    var upRetryKey by mutableIntStateOf(0)
    var loadedUpRetryKey by mutableIntStateOf(-1)
    val feedRequestClock = DynamicsFeedRequestClock()
    var loadedFeedRequest by mutableStateOf<DynamicsFeedRequest?>(null)
    var reloadKey by mutableIntStateOf(0)
    var loadedReloadKey by mutableIntStateOf(-1)
    var lastPublishedToken by mutableIntStateOf(0)
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun DynamicsPage(
    modifier: Modifier = Modifier,
    publishedToken: Int = 0,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { DynamicsRepository(app.apiClient, app.httpClients, clock = { System.currentTimeMillis() }) }
    val topicRepo = remember { TopicRepository(app.apiClient, app.httpClients) }
    val cache: DynamicsPageStateHolder = viewModel(key = "dynamics_page_cache")
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val device by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val isLoggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    val mainId = sessions[AccountRole.Main]?.accountId
    var tab by rememberSaveable { mutableStateOf(DynamicsFeedTab.fromId(device.dynamicDefaultTab)) }
    val feedTabs = DynamicsFeedTab.entries
    val tabMotion = LocalMotionConfig.current
    val pagerState = rememberPagerState(
        initialPage = tab.ordinal.coerceIn(0, feedTabs.lastIndex),
    ) { feedTabs.size }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var selectedUp by rememberSaveable(
        stateSaver = listSaver<DynamicUp?, String>(
            save = { up -> if (up == null) emptyList() else listOf(up.mid.toString(), up.name) },
            restore = { saved -> saved.firstOrNull()?.toLongOrNull()?.let { DynamicUp(it, saved[1]) } },
        ),
    ) { mutableStateOf<DynamicUp?>(null) }
    var selectedUpOwnerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var articleListInput by remember { mutableStateOf("") }
    var showArticleListInput by remember { mutableStateOf(false) }
    val articleListInputVisible = dynamicsArticleListInputVisible(tab, showArticleListInput)
    val upListState = key(mainId) { rememberLazyListState() }
    val pageScroll = rememberPageScrollState()
    val browsing = LocalBrowsingChrome.current
    val shellBrowsing = LocalShellBrowsingEnabled.current
    val activeSelectedUp = scopedSelectedUp(selectedUp, selectedUpOwnerId, mainId, isLoggedIn)
    val listState = key(mainId, tab, activeSelectedUp?.mid) { rememberLazyListState() }
    val activeFeedQuery = if (isLoggedIn && mainId != null) {
        DynamicsFeedQuery(accountId = mainId, tab = tab, hostMid = activeSelectedUp?.mid)
    } else {
        null
    }
    val feedRequest = cache.feedRequestClock.sync(activeFeedQuery)
    val visibleUpState = visibleDynamicsUpState(cache.upState, mainId, isLoggedIn)
    val feedLoaded = feedRequest != null &&
        cache.loadedFeedRequest == feedRequest &&
        cache.loadedReloadKey == cache.reloadKey
    val visibleItems = if (feedLoaded) cache.items else emptyList()
    val visibleTopics = if (feedLoaded) cache.topics else emptyList()
    var appendFailed by remember(feedRequest) { mutableStateOf(false) }
    val visibleError = if (feedLoaded) cache.errorMessage else null
    val feedLoading = isLoggedIn && feedRequest != null && (loading || !feedLoaded)
    val horizontalPaging by remember(pagerState) {
        derivedStateOf { pagerState.isScrollInProgress || kotlin.math.abs(pagerState.currentPageOffsetFraction) > 0.001f }
    }
    BindBrowsingChrome(
        page = pageScroll,
        key = "dynamics:${tab.name}",
        browsing = browsing,
        travelDp = 56.dp,
        enabled = (shellBrowsing ?: (browsing?.enabled == true)) && isLoggedIn,
        frozen = horizontalPaging || articleListInputVisible,
    )

    LaunchedEffect(publishedToken) {
        if (publishedToken > cache.lastPublishedToken) {
            cache.lastPublishedToken = publishedToken
            cache.feedRequestClock.invalidate()
            cache.reloadKey++
        }
    }

    LaunchedEffect(feedRequest, cache.reloadKey) {
        val request = feedRequest
        val reload = cache.reloadKey
        if (request != null && cache.loadedFeedRequest == request && cache.loadedReloadKey == reload) {
            loading = false
            return@LaunchedEffect
        }
        actionMessage = null
        loadingMore = false
        cache.items = emptyList()
        cache.topics = emptyList()
        cache.nextOffset = null
        cache.hasMore = false
        if (request == null) {
            cache.errorMessage = null
            cache.loadedFeedRequest = null
            cache.loadedReloadKey = -1
            loading = false
            return@LaunchedEffect
        }
        loading = true
        cache.errorMessage = null
        if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
        if (request.query.tab == DynamicsFeedTab.Topic) {
            when (val result = topicRepo.loadRecommended()) {
                is ApiResult.Success -> {
                    if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
                    cache.topics = result.value
                    cache.hasMore = false
                }
                is ApiResult.Failure -> {
                    if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
                    cache.errorMessage = result.error.message
                }
            }
        } else {
            when (val result = repo.loadFeed(request.query.tab, hostMid = request.query.hostMid)) {
                is ApiResult.Success -> {
                    if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
                    cache.items = result.value.items
                    cache.nextOffset = result.value.nextOffset
                    cache.hasMore = result.value.hasMore
                    cache.topics = emptyList()
                }
                is ApiResult.Failure -> {
                    if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
                    cache.hasMore = false
                    cache.errorMessage = result.error.message
                }
            }
        }
        if (!cache.feedRequestClock.isCurrent(request)) return@LaunchedEffect
        cache.loadedFeedRequest = request
        cache.loadedReloadKey = reload
        loading = false
    }

    LaunchedEffect(device.dynamicAutoRefreshMinutes, tab, isLoggedIn) {
        val minutes = device.dynamicAutoRefreshMinutes
        if (minutes <= 0 || !isLoggedIn) return@LaunchedEffect
        while (true) {
            delay(minutes.coerceAtLeast(1) * 60_000L)
            cache.feedRequestClock.invalidate()
            cache.reloadKey++
        }
    }

    LaunchedEffect(isLoggedIn, mainId, cache.upRetryKey) {
        if (!isLoggedIn || mainId == null) {
            cache.upState = DynamicsUpLoadState()
            cache.loadedUpRetryKey = -1
            selectedUp = null
            selectedUpOwnerId = null
            return@LaunchedEffect
        }
        val ownerId = mainId
        if (selectedUpOwnerId != ownerId) {
            selectedUp = null
            selectedUpOwnerId = null
        }
        val retryKey = cache.upRetryKey
        if (
            cache.upState.ownerId == ownerId &&
            cache.loadedUpRetryKey == retryKey &&
            !cache.upState.loading &&
            cache.upState.errorMessage == null
        ) {
            return@LaunchedEffect
        }
        val generation = ++cache.upLoadGeneration
        val previous = cache.upState.takeIf { it.ownerId == ownerId } ?: DynamicsUpLoadState(ownerId = ownerId)
        val initial = previous.copy(loading = true, errorMessage = null)
        cache.upState = initial
        val isCurrent = {
            cache.upLoadGeneration == generation && cache.upState.ownerId == ownerId
        }
        val result = loadDynamicsUpPages(
            initial = initial,
            isCurrent = isCurrent,
            loadPage = { offset -> repo.loadUpList(offset) },
            onUpdate = { next -> if (isCurrent()) cache.upState = next },
        )
        if (isCurrent()) {
            cache.upState = result
            cache.loadedUpRetryKey = retryKey
        }
    }

    fun loadMore() {
        if (feedLoading || loadingMore || !cache.hasMore || tab == DynamicsFeedTab.Topic) return
        val cursor = cache.nextOffset ?: return
        val request = feedRequest ?: return
        if (!cache.feedRequestClock.isCurrent(request) || cache.loadedFeedRequest != request) return
        appendFailed = false
        loadingMore = true
        scope.launch {
            val result = repo.loadFeed(
                tab = request.query.tab,
                cursor = cursor,
                hostMid = request.query.hostMid,
            )
            if (!cache.feedRequestClock.isCurrent(request)) return@launch
            when (result) {
                is ApiResult.Success -> {
                    val merged = (cache.items + result.value.items).distinctBy { it.id }
                    cache.items = merged
                    cache.nextOffset = result.value.nextOffset
                    cache.hasMore = result.value.hasMore && result.value.nextOffset != null &&
                        result.value.nextOffset != cursor && result.value.items.isNotEmpty()
                }
                is ApiResult.Failure -> appendFailed = true
            }
            loadingMore = false
        }
    }

    fun toggleLike(item: DynamicItem) {
        if (!isLoggedIn) {
            navigator.navigate(Login)
            return
        }
        val request = feedRequest
        scope.launch {
            val outcome = repo.like(item.id, !item.stats.liked)
            if (request == null || !cache.feedRequestClock.isCurrent(request)) return@launch
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    val liked = !item.stats.liked
                    cache.items = cache.items.map { current ->
                        if (current.id == item.id) current.copy(
                            stats = current.stats.copy(
                                liked = liked,
                                likeCount = (current.stats.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                            ),
                        ) else current
                    }
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "点赞状态未确认：${outcome.error.message}"
            }
        }
    }

    val refresh: () -> Unit = {
        if (isLoggedIn && !feedLoading && !loadingMore) {
            cache.feedRequestClock.invalidate()
            cache.reloadKey++
        }
    }
    val refreshState = rememberPullRefreshState(refreshing = false, onRefresh = refresh)
    OnRootReselect(RootTab.Dynamics, pageScroll, refresh)
    fun selectTab(selected: DynamicsFeedTab) {
        when (
            dynamicsTabTapAction(
                requested = selected,
                current = tab,
                currentPage = pagerState.currentPage,
                isScrollInProgress = pagerState.isScrollInProgress,
                scrolledPx = pageScroll.scrolled?.toFloat(),
            )
        ) {
            DynamicsTabTapAction.SelectTab -> {
                if (selected != DynamicsFeedTab.Article) {
                    showArticleListInput = false
                }
                scope.launch { pagerState.selectTabPage(selected.ordinal, tabMotion) }
            }
            DynamicsTabTapAction.SnapCurrentTab ->
                scope.launch { pagerState.selectTabPage(tab.ordinal, tabMotion) }
            DynamicsTabTapAction.ScrollToTop ->
                scope.launch { pageScroll.scrollToTop() }
            DynamicsTabTapAction.Refresh -> refresh()
        }
    }
    LaunchedEffect(listState, visibleItems.size, cache.hasMore, loadingMore, feedLoading, visibleError, appendFailed, tab) {
        if (tab == DynamicsFeedTab.Topic || appendFailed) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (
                    last >= 0 &&
                    visibleItems.isNotEmpty() &&
                    cache.hasMore &&
                    !loadingMore &&
                    !feedLoading &&
                    visibleError == null &&
                    last >= visibleItems.size - 3
                ) {
                    loadMore()
                }
            }
    }
    LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress) return@LaunchedEffect
        val settledTab = feedTabs.getOrNull(pagerState.settledPage) ?: return@LaunchedEffect
        if (tab != settledTab) {
            tab = settledTab
            if (settledTab != DynamicsFeedTab.Article) {
                showArticleListInput = false
            }
            cache.feedRequestClock.invalidate()
            loadingMore = false
        }
    }
    LaunchedEffect(tab) {
        if (tab != DynamicsFeedTab.Article) {
            showArticleListInput = false
        }
        val target = tab.ordinal.coerceIn(0, feedTabs.lastIndex)
        if (pagerState.currentPage != target) {
            pagerState.selectTabPage(target, tabMotion)
        }
    }
    GlassScaffold(
        modifier = modifier.fillMaxSize().pullRefresh(
            refreshState,
            enabled = isLoggedIn && !feedLoading && !loadingMore && !articleListInputVisible && !horizontalPaging,
        ),
        backgroundColor = Color.Transparent,
        pageScroll = pageScroll,
        topBar = {
            DynamicsTopBar(
                isLoggedIn = isLoggedIn,
                tab = tab,
                showSearch = !LocalWindowLayout.current.showBottomBar,
                pagerPosition = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                onTab = ::selectTab,
                onRefresh = refresh,
                onPublish = { navigator.navigate(ComposeDynamic) },
                onSearch = { navigator.navigate(Search()) },
            )
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        val pagePadding = PaddingValues(
            start = padding.calculateLeftPadding(layoutDirection),
            top = padding.calculateTopPadding(),
            end = padding.calculateRightPadding(layoutDirection),
            bottom = padding.calculateBottomPadding(),
        )
        val listHeader: @Composable () -> Unit = {
            DynamicsListHeader(
                tab = tab,
                isLoggedIn = isLoggedIn,
                selectedUp = activeSelectedUp,
                upState = visibleUpState,
                upListState = upListState,
                articleListInput = articleListInput,
                showArticleListInput = articleListInputVisible,
                actionMessage = actionMessage,
                onShowAllUps = {
                    if (activeSelectedUp != null) {
                        selectedUp = null
                        selectedUpOwnerId = null
                        cache.feedRequestClock.invalidate()
                        loadingMore = false
                    }
                },
                onSelectUp = { up ->
                    val selection = toggleDynamicsUpSelection(activeSelectedUp, up, mainId)
                    selectedUp = selection.up
                    selectedUpOwnerId = selection.ownerId
                    cache.feedRequestClock.invalidate()
                    loadingMore = false
                },
                onRetryUps = { if (!visibleUpState.loading) cache.upRetryKey++ },
                onToggleArticleListInput = { showArticleListInput = !articleListInputVisible },
                onArticleInputChange = { articleListInput = it.filter(Char::isDigit).take(19) },
                onOpenArticleList = {
                    articleListInput.toLongOrNull()?.takeIf { it > 0L }?.let { navigator.navigate(ArticleCollection(it)) }
                },
            )
        }
        val messageModifier = Modifier.fillMaxSize().padding(pagePadding)
        when {
            !isLoggedIn -> Column(modifier = messageModifier) {
                listHeader()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    dev.biliglass.feature.account.SignInPrompt(
                        title = "登录后查看动态",
                        message = "在这里查看关注的 UP 主发布的新内容。",
                        icon = BiliIcons.Dynamic,
                        onLogin = { navigator.navigate(Login) },
                    )
                }
            }
            else -> HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { page -> feedTabs[page].id },
            ) { page ->
                val pageTab = feedTabs[page]
                if (pageTab != tab) {
                    Box(modifier = messageModifier, contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = ExtendedTheme.colors.accent)
                    }
                } else {
                    when {
                        feedLoading -> Column(modifier = messageModifier) {
                            listHeader()
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = ExtendedTheme.colors.accent)
                            }
                        }
                        visibleError != null && visibleItems.isEmpty() && visibleTopics.isEmpty() -> Column(modifier = messageModifier) {
                            listHeader()
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                DynamicsMessage(
                                    title = "动态加载失败",
                                    message = visibleError.orEmpty(),
                                    actionText = "重试",
                                    onAction = refresh,
                                )
                            }
                        }
                        pageTab == DynamicsFeedTab.Topic -> {
                            if (visibleTopics.isEmpty()) {
                                Column(modifier = messageModifier) {
                                    listHeader()
                                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        DynamicsMessage(
                                            title = "暂无推荐话题",
                                            message = "稍后刷新再看看，或从动态正文的话题标签进入。",
                                            actionText = "刷新",
                                            onAction = refresh,
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().pageScroll(listState),
                                    contentPadding = PaddingValues(
                                        start = pagePadding.calculateLeftPadding(layoutDirection) + 16.dp,
                                        top = pagePadding.calculateTopPadding() + 10.dp,
                                        end = pagePadding.calculateRightPadding(layoutDirection) + 16.dp,
                                        bottom = pagePadding.calculateBottomPadding() + 10.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(0.dp),
                                ) {
                                    if (actionMessage != null) {
                                        item(key = "dynamics_action_message") {
                                            StatusBanner(text = actionMessage.orEmpty(), modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                    items(visibleTopics, key = { it.id ?: it.name.hashCode().toLong() }) { topic ->
                                        TopicListCard(topic = topic, onClick = {
                                            navigator.navigate(TopicDetail(topicId = topic.id, name = topic.name))
                                        })
                                    }
                                }
                            }
                        }
                        visibleItems.isEmpty() -> Column(modifier = messageModifier) {
                            listHeader()
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                DynamicsMessage(
                                    title = "暂无动态",
                                    message = "当前分类没有新内容，可以切换标签或刷新重试。",
                                    actionText = "刷新",
                                    onAction = refresh,
                                )
                            }
                        }
                        else -> LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().pageScroll(listState),
                            contentPadding = pagePadding,
                        ) {
                            item(key = "dynamics_header") {
                                listHeader()
                            }
                            items(visibleItems, key = { it.id }) { item ->
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    DynamicCard(
                                        item = item,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        onClick = {
                                            if (tab == DynamicsFeedTab.Recommend && item.video != null) {
                                                val video = item.video
                                                navigateDynamicVideo(navigator, video)
                                            } else {
                                                navigator.navigate(DynamicDetail(item.id, type = 1))
                                            }
                                        },
                                        onAuthorClick = { mid -> navigator.navigate(MemberSpace(mid)) },
                                        onTopicClick = { topic ->
                                            navigator.navigate(TopicDetail(topicId = topic.id, name = topic.name))
                                        },
                                        onVideoClick = { video ->
                                            navigateDynamicVideo(navigator, video)
                                        },
                                        onArticleClick = { article ->
                                            openDynamicArticle(navigator, article, fallbackDynamicId = item.forward?.id ?: item.id)
                                        },
                                        onLike = { toggleLike(item) },
                                        onComment = { navigator.navigate(DynamicDetail(item.id, type = 1)) },
                                        onForward = { navigator.navigate(DynamicDetail(item.id, type = 1)) },
                                        onReserve = {
                                            val reserve = item.reserve
                                            if (reserve == null) {
                                                actionMessage = "预约信息不可用"
                                            } else if (!isLoggedIn) {
                                                actionMessage = "请先登录后再预约"
                                            } else {
                                                val request = feedRequest
                                                scope.launch {
                                                    when (val outcome = repo.clickReserve(item.id, reserve)) {
                                                        is WriteOutcome.Confirmed -> {
                                                            if (request == null || !cache.feedRequestClock.isCurrent(request)) return@launch
                                                            cache.items = cache.items.map { current ->
                                                                if (current.id == item.id) current.copy(reserve = outcome.value) else current
                                                            }
                                                        }
                                                        is WriteOutcome.Rejected -> {
                                                            if (request == null || !cache.feedRequestClock.isCurrent(request)) return@launch
                                                            actionMessage = outcome.error.message
                                                        }
                                                        is WriteOutcome.Uncertain -> {
                                                            if (request == null || !cache.feedRequestClock.isCurrent(request)) return@launch
                                                            actionMessage = "预约状态未确认，请刷新后查看"
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        showActions = device.dynamicShowInteraction,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                            .height(0.5.dp)
                                            .background(ExtendedTheme.colors.divider),
                                    )
                                }
                            }
                            item(key = "dynamics_footer") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        loadingMore -> Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 1.8.dp,
                                                color = ExtendedTheme.colors.textSecondary,
                                            )
                                            Text("正在加载更多…", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                                        }
                                        appendFailed && cache.hasMore -> GlassTextButton(text = "加载失败，点击重试", onClick = { loadMore() })
                                        cache.hasMore -> Spacer(Modifier.height(8.dp))
                                        else -> Text("已加载全部动态", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // The loading branch already owns the progress indicator after release.
        if (isLoggedIn && !feedLoading) {
            Box(Modifier.fillMaxWidth().padding(top = pagePadding.calculateTopPadding())) {
                PullRefreshIndicator(false, refreshState, Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

@Composable
private fun DynamicsListHeader(
    tab: DynamicsFeedTab,
    isLoggedIn: Boolean,
    selectedUp: DynamicUp?,
    upState: DynamicsUpLoadState,
    upListState: LazyListState,
    articleListInput: String,
    showArticleListInput: Boolean,
    actionMessage: String?,
    onShowAllUps: () -> Unit,
    onSelectUp: (DynamicUp) -> Unit,
    onRetryUps: () -> Unit,
    onToggleArticleListInput: () -> Unit,
    onArticleInputChange: (String) -> Unit,
    onOpenArticleList: () -> Unit,
) {
    if (tab != DynamicsFeedTab.Topic) {
        if (isLoggedIn) {
            DynamicsUpStrip(
                selectedUp = selectedUp,
                upState = upState,
                listState = upListState,
                showArticleListAction = tab == DynamicsFeedTab.Article,
                onShowAllUps = onShowAllUps,
                onSelectUp = onSelectUp,
                onRetry = onRetryUps,
                onToggleArticleListInput = onToggleArticleListInput,
            )
        }
        if (tab == DynamicsFeedTab.Article && showArticleListInput) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassInputField(
                    value = articleListInput,
                    onValueChange = onArticleInputChange,
                    placeholder = "输入专栏文集 ID",
                    modifier = Modifier.weight(1f),
                )
                GlassButton(
                    text = "打开",
                    enabled = articleListInput.toLongOrNull()?.let { it > 0L } == true,
                    onClick = onOpenArticleList,
                )
            }
        }
    }
    actionMessage?.let { message ->
        StatusBanner(
            text = message,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

private fun navigateDynamicVideo(navigator: dev.biliglass.navigation.Navigator, video: dev.biliglass.data.dynamics.DynamicVideoCard) {
    when {
        video.bvid != null || video.aid != null ->
            navigator.navigate(VideoDetail(bvid = video.bvid, aid = video.aid, cid = video.cid))
        video.epid != null || video.seasonId != null ->
            navigator.navigate(BangumiDetail(epId = video.epid, seasonId = video.seasonId))
        !video.jumpUrl.isNullOrBlank() -> navigator.navigate(dev.biliglass.navigation.Web(video.jumpUrl))
    }
}

@Composable
private fun TopicListCard(topic: TopicInfo, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = if (topic.name.startsWith("#")) topic.name else "#${topic.name}",
            style = TextStyles.name,
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (topic.description.isNotBlank()) {
            Text(
                text = topic.description,
                style = TextStyles.caption,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "讨论 ${CountLabel(topic.discussCount)} · 浏览 ${CountLabel(topic.viewCount)} · 收藏 ${CountLabel(topic.favoriteCount)}",
            style = TextStyles.footnote,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DynamicsMessage(
    title: String,
    message: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = TextStyles.title, color = colors.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(message, style = TextStyles.bodyCompact, color = colors.textSecondary, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            GlassButton(text = actionText, onClick = onAction)
        }
    }
}
