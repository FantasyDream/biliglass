package dev.biliglass.feature.discovery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.discovery.RankingCategories
import dev.biliglass.data.discovery.RankingCategory
import dev.biliglass.data.discovery.RankingTab
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.FeedAnchorStore
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.feature.search.canPersistBlockOwner
import dev.biliglass.feature.search.canPersistNotInterested
import dev.biliglass.feature.search.routeFeedItem
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun RankingPage(
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    scaffoldPadding: PaddingValues = PaddingValues(0.dp),
    refreshSignal: Boolean = false,
    onRefreshHandled: () -> Unit = {},
    reselectSignal: Int = 0,
    onReselectHandled: () -> Unit = {},
    anchorStore: FeedAnchorStore? = null,
    onAnchorChanged: ((Int, String?, Int) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    if (embedded) {
        RankingContent(
            modifier = modifier.fillMaxSize(),
            scaffoldPadding = scaffoldPadding,
            refreshSignal = refreshSignal,
            onRefreshHandled = onRefreshHandled,
            reselectSignal = reselectSignal,
            onReselectHandled = onReselectHandled,
            anchorStore = anchorStore,
            onAnchorChanged = onAnchorChanged,
            onBack = onBack,
        )
        return
    }
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("ranking_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("排行榜") },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { if (onBack != null) onBack() else navigator.navigateUp() },
                    )
                },
            )
        },
    ) { padding ->
        RankingContent(
            modifier = Modifier.fillMaxSize(),
            scaffoldPadding = padding,
            refreshSignal = refreshSignal,
            onRefreshHandled = onRefreshHandled,
            reselectSignal = reselectSignal,
            onReselectHandled = onReselectHandled,
            anchorStore = anchorStore,
            onAnchorChanged = onAnchorChanged,
            onBack = null,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RankingContent(
    modifier: Modifier,
    scaffoldPadding: PaddingValues,
    refreshSignal: Boolean,
    onRefreshHandled: () -> Unit,
    reselectSignal: Int,
    onReselectHandled: () -> Unit,
    anchorStore: FeedAnchorStore?,
    onAnchorChanged: ((Int, String?, Int) -> Unit)?,
    onBack: (() -> Unit)?,
) {
    val coroutineScope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    val tabs = RankingTab.entries
    var selectedTabKey by rememberSaveable { mutableStateOf(RankingTab.All.key) }
    var selectedCategoryKey by rememberSaveable { mutableStateOf(RankingCategories.first().key) }
    val selectedCategory = RankingCategories.firstOrNull { it.key == selectedCategoryKey }
        ?: RankingCategories.first()
    val initialPage = tabs.indexOfFirst { it.key == selectedTabKey }.takeIf { it >= 0 } ?: 0
    val pagerState = rememberPagerState(initialPage = initialPage) { tabs.size }
    val currentTab = tabs.getOrNull(pagerState.currentPage.coerceIn(0, tabs.lastIndex)) ?: RankingTab.All
    val settledTab = tabs.getOrNull(pagerState.settledPage.coerceIn(0, tabs.lastIndex)) ?: RankingTab.All
    val fullSiteOnly = settledTab != RankingTab.All

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            tabs.getOrNull(page)?.let { tab ->
                if (selectedTabKey != tab.key) selectedTabKey = tab.key
            }
        }
    }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = scaffoldPadding.calculateTopPadding()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                tabs.forEach { tab ->
                    val selected = tab == currentTab
                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = {
                                    val target = tabs.indexOf(tab)
                                    if (tab != RankingTab.All || selectedCategory.seasonType != null) {
                                        selectedCategoryKey = RankingCategories.first().key
                                    }
                                    if (pagerState.currentPage != target) {
                                        coroutineScope.launch {
                                            runCatching { pagerState.animateScrollToPage(target) }
                                        }
                                    }
                                },
                            )
                            .testTag("ranking_tab_${tab.key}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            style = TextStyles.label.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.text else colors.textSecondary,
                            maxLines = 1,
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(18.dp)
                                    .height(2.dp)
                                    .clip(Corners.full)
                                    .background(colors.accent),
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.divider))
            Spacer(Modifier.height(6.dp))
            if (onBack != null || !fullSiteOnly) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        GlassChip(text = "返回分区", onClick = onBack)
                        if (!fullSiteOnly) Spacer(Modifier.width(8.dp))
                    }
                    if (!fullSiteOnly) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RankingCategories.forEach { category ->
                                GlassChip(
                                    text = category.label,
                                    selected = category.key == selectedCategory.key,
                                    onClick = {
                                        selectedCategoryKey = category.key
                                        if (category.seasonType != null) {
                                            selectedTabKey = RankingTab.All.key
                                            val allIndex = tabs.indexOf(RankingTab.All)
                                            if (allIndex >= 0 && pagerState.currentPage != allIndex) {
                                                coroutineScope.launch {
                                                    runCatching { pagerState.animateScrollToPage(allIndex) }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            beyondViewportPageCount = 1,
            key = { page -> tabs[page].key },
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            val isActive = page == pagerState.currentPage
            val pageSemantics = if (isActive) Modifier else Modifier.clearAndSetSemantics { }
            Box(modifier = pageSemantics.fillMaxSize()) {
                RankingFeedPane(
                    tab = tab,
                    category = if (tab == RankingTab.All) selectedCategory else RankingCategories.first(),
                    modifier = Modifier.fillMaxSize(),
                    scaffoldPadding = scaffoldPadding,
                    refreshSignal = if (isActive) refreshSignal else false,
                    onRefreshHandled = onRefreshHandled,
                    reselectSignal = if (isActive) reselectSignal else 0,
                    onReselectHandled = onReselectHandled,
                    anchorStore = anchorStore,
                    onAnchorChanged = onAnchorChanged,
                    active = isActive,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
private fun RankingFeedPane(
    tab: RankingTab,
    category: RankingCategory,
    modifier: Modifier,
    scaffoldPadding: PaddingValues,
    refreshSignal: Boolean,
    onRefreshHandled: () -> Unit,
    reselectSignal: Int,
    onReselectHandled: () -> Unit,
    anchorStore: FeedAnchorStore?,
    onAnchorChanged: ((Int, String?, Int) -> Unit)?,
    active: Boolean,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val repository = rememberDiscoveryRepository()
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val navigator = LocalNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors

    val effectiveRid = if (tab == RankingTab.All) category.rid else 0
    val stateKey = "${tab.key}:${category.key}:$effectiveRid"
    val defaultStateKey = "${RankingTab.All.key}:${RankingCategories.first().key}:${RankingCategories.first().rid}"
    val localAnchors = remember { mutableMapOf<String, FeedAnchorStore>() }
    val activeAnchor = if (stateKey == defaultStateKey) anchorStore else localAnchors.getOrPut(stateKey) { FeedAnchorStore() }
    val paged = remember(stateKey, repository) {
        DiscoveryPagedState(coroutineScope, pageSize = 20, keyOf = { it.occurrenceId }) { page, limit ->
            repository.ranking(
                tab = tab,
                category = category,
                page = page,
                pageSize = limit,
            )
        }
    }
    val state by paged.state.collectAsStateWithLifecycle()
    var dismissed by remember(stateKey) { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember(stateKey) { mutableStateOf<String?>(null) }
    val visibleItems = remember(state.items, dismissed) {
        if (dismissed.isEmpty()) state.items else state.items.filterNot { it.occurrenceId in dismissed }
    }
    val listState = remember(stateKey) { LazyListState() }
    var restored by remember(paged) { mutableStateOf(false) }

    LaunchedEffect(paged) { paged.start() }
    LaunchedEffect(refreshSignal) {
        if (refreshSignal) {
            repository.invalidateRankingCache()
            paged.refresh()
            onRefreshHandled()
        }
    }
    LaunchedEffect(reselectSignal) {
        if (reselectSignal > 0) {
            val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            if (atTop) {
                repository.invalidateRankingCache()
                paged.refresh()
            } else {
                runCatching { listState.scrollToItem(0) }
            }
            onReselectHandled()
        }
    }
    LaunchedEffect(feedbackError) {
        if (feedbackError != null) {
            delay(3000L)
            feedbackError = null
        }
    }
    LaunchedEffect(paged, visibleItems.isNotEmpty(), restored) {
        if (restored || visibleItems.isEmpty()) return@LaunchedEffect
        val target = activeAnchor?.let {
            resolveDiscoveryAnchor(visibleItems.map { item -> item.occurrenceId }, it.index, it.id, it.offset)
        }
        if (target != null && (target.index != 0 || target.offset != 0)) {
            runCatching { listState.scrollToItem(target.index, target.offset) }
        }
        restored = true
        if (activeAnchor != null) activeAnchor.restored = true
    }
    LaunchedEffect(paged, activeAnchor, visibleItems.size, restored, active) {
        if (!active || activeAnchor == null) return@LaunchedEffect
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.distinctUntilChanged().collect { (index, offset, scrolling) ->
            if (!scrolling && restored && visibleItems.isNotEmpty()) {
                val clamped = index.coerceIn(0, visibleItems.lastIndex)
                activeAnchor.index = clamped
                activeAnchor.id = visibleItems[clamped].occurrenceId
                activeAnchor.offset = offset
                if (activeAnchor === anchorStore) {
                    onAnchorChanged?.invoke(clamped, activeAnchor.id, offset)
                }
            }
        }
    }
    LaunchedEffect(paged, visibleItems.size, state.hasMore, state.appending, state.refreshing, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && visibleItems.isNotEmpty() && last >= visibleItems.size - 4) {
                    paged.loadNext()
                }
            }
    }

    fun submitFeedback(item: dev.biliglass.data.feed.FeedItem, blockOwner: Boolean) {
        val key = item.occurrenceId
        dismissed = dismissed + key
        coroutineScope.launch {
            val result = if (blockOwner) {
                storage.feedbackRepository.blockOwner(item)
            } else {
                storage.feedbackRepository.markNotInterested(item)
            }
            if (result.isFailure) {
                dismissed = dismissed - key
                feedbackError = "反馈保存失败，请重试"
            } else {
                feedbackError = null
            }
        }
    }

    val refreshState = rememberPullRefreshState(
        refreshing = state.refreshing,
        onRefresh = {
            repository.invalidateRankingCache()
            paged.refresh()
        },
    )

    Box(modifier = modifier.pullRefresh(refreshState)) {
        when {
            state.initialLoading && visibleItems.isEmpty() -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = colors.accent)
            }
            state.initialError != null && visibleItems.isEmpty() -> DiscoveryStateBox(
                message = state.initialError?.message ?: "加载失败",
                top = 16.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
            ) {
                GlassButton(text = "重试", onClick = paged::retryInitial)
            }
            visibleItems.isEmpty() -> DiscoveryStateBox(
                message = if (state.hasMore) "当前内容已被过滤" else "暂无榜单内容",
                top = 16.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
            ) {
                if (state.hasMore) {
                    GlassButton(text = "继续加载", onClick = paged::retryAppend)
                } else {
                    GlassButton(text = "刷新", prominent = false, onClick = paged::refresh)
                }
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().pageScroll(listState).testTag("ranking_list_${tab.key}"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(
                    items = visibleItems,
                    key = { _, item -> item.occurrenceId },
                    contentType = { _, _ -> "ranking_row" },
                ) { index, item ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        DiscoveryRankLabel(rank = index + 1)
                        VideoRowCard(
                            item = item,
                            onClick = { routeFeedItem(navigator, item) },
                            modifier = Modifier.weight(1f),
                            onNotInterested = if (item.canPersistNotInterested()) {
                                { submitFeedback(item, blockOwner = false) }
                            } else {
                                null
                            },
                            onBlockOwner = if (item.canPersistBlockOwner()) {
                                { submitFeedback(item, blockOwner = true) }
                            } else {
                                null
                            },
                        )
                    }
                }
                item(key = "ranking_footer", contentType = "footer") {
                    DiscoveryFooter(state = state, onRetryAppend = paged::retryAppend)
                }
            }
        }
        PullRefreshIndicator(
            refreshing = state.refreshing,
            state = refreshState,
            modifier = Modifier.align(Alignment.TopCenter),
            backgroundColor = colors.card,
            contentColor = colors.accent,
        )
        if (feedbackError != null) {
            Text(
                text = feedbackError ?: "",
                style = TextStyles.caption,
                color = colors.accent,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
        }
    }
}
