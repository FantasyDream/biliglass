package dev.biliglass.feature.home

import dev.biliglass.designsystem.scaffold.selectTabPage
import dev.biliglass.designsystem.theme.LocalMotionConfig
import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.feature.shell.LocalShellBrowsingEnabled
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.data.discovery.DiscoveryRuntime
import dev.biliglass.data.discovery.DiscoveryRuntimeSnapshot
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.discovery.FilterContext
import dev.biliglass.data.discovery.PgcKind
import dev.biliglass.data.discovery.keepContent
import dev.biliglass.data.feed.FeedFilter
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.RecommendSource
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.recommendFilterFlow
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassToolAction
import dev.biliglass.designsystem.scaffold.BindBrowsingChrome
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.LocalBrowsingChrome
import dev.biliglass.designsystem.scaffold.LocalPagerGestureInProgress
import dev.biliglass.designsystem.scaffold.PagerTabRow
import dev.biliglass.designsystem.scaffold.PagerTabLabel
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.discovery.CategoryPage
import dev.biliglass.feature.discovery.PgcIndexPage
import dev.biliglass.feature.feed.FeedLayoutMode
import dev.biliglass.feature.feed.FeedScreen
import dev.biliglass.feature.feed.FeedViewModel
import dev.biliglass.feature.shell.LocalRootReselect
import dev.biliglass.feature.shell.LocalWindowLayout
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.PopularSeries
import dev.biliglass.navigation.Precious
import dev.biliglass.navigation.Ranking
import dev.biliglass.navigation.RootTab
import dev.biliglass.navigation.Search
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class HomeTab(val id: String, val label: String) {
    Recommend("recommend", "推荐"),
    Hot("hot", "热门"),
    Category("category", "分区"),
    Bangumi("bangumi", "番剧"),
    Cinema("cinema", "影视"),
    ;

    companion object {
        /** Stable IDs that have a real data path. Unconnected tabs stay hidden until wired. */
        val visible: List<HomeTab> = listOf(Recommend, Hot, Category, Bangumi, Cinema)

        fun fromId(id: String): HomeTab? = entries.firstOrNull { it.id == id }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomePage(
    onOpenVideo: (FeedItem) -> Unit,
    modifier: Modifier = Modifier,
    onAnchorChanged: ((Int, String?, Int) -> Unit)? = null,
    tabs: List<HomeTab> = HomeTab.visible,
    initialTabId: String? = null,
    recommendSource: RecommendSource = RecommendSource.Web,
) {
    val navigator = LocalNavigator.current
    val app = LocalContext.current.applicationContext as BiliGlassApp
    val resolvedTabs = remember(tabs) { tabs.ifEmpty { HomeTab.visible } }
    val tabIds = remember(resolvedTabs) { resolvedTabs.map { it.id } }
    val homeState = LocalHomeState.current
    val initialIndex = remember(initialTabId, resolvedTabs) {
        (initialTabId ?: homeState.selectedTabId)?.let { id ->
            resolvedTabs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        }
            ?: homeState.selectedTabIndex.coerceIn(0, resolvedTabs.lastIndex)
    }
    val selectedIndex = homeState.selectedTabIndex.coerceIn(0, resolvedTabs.lastIndex)
    val tabMotion = LocalMotionConfig.current
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, resolvedTabs.lastIndex)) { resolvedTabs.size }
    val pagerPosition: () -> Float = { pagerState.currentPage + pagerState.currentPageOffsetFraction }
    val horizontalPaging by remember(pagerState) {
        derivedStateOf {
            isHomeHorizontalPaging(
                isScrollInProgress = pagerState.isScrollInProgress,
                pageOffsetFraction = pagerState.currentPageOffsetFraction,
            )
        }
    }
    val pageScroll = rememberPageScrollState()
    val browsing = LocalBrowsingChrome.current
    val scope = rememberCoroutineScope()
    val reselectEvent by LocalRootReselect.current
    var lastInitialTabId by remember { mutableStateOf(initialTabId) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val index = page.coerceIn(0, resolvedTabs.lastIndex)
            homeState.selectedTabIndex = index
            homeState.selectedTabId = resolvedTabs.getOrNull(index)?.id
        }
    }
    LaunchedEffect(tabIds, initialTabId) {
        val initialChanged = initialTabId != lastInitialTabId
        lastInitialTabId = initialTabId
        val candidates = if (initialChanged) {
            listOf(initialTabId, homeState.selectedTabId)
        } else {
            listOf(homeState.selectedTabId, initialTabId)
        }
        val target = candidates.firstNotNullOfOrNull { id ->
            id?.let { resolvedTabs.indexOfFirst { tab -> tab.id == it }.takeIf { index -> index >= 0 } }
        } ?: homeState.selectedTabIndex.coerceIn(0, resolvedTabs.lastIndex)
        if (homeState.selectedTabIndex != target) {
            homeState.selectedTabIndex = target
        }
        homeState.selectedTabId = resolvedTabs.getOrNull(target)?.id
        if (pagerState.currentPage != target) {
            runCatching { pagerState.scrollToPage(target) }
        }
    }
    LaunchedEffect(reselectEvent) {
        val event = reselectEvent
        if (event.rootId != RootTab.Home.id || event.token <= homeState.lastReselectToken) return@LaunchedEffect
        homeState.lastReselectToken = event.token
        val tab = resolvedTabs.getOrNull(selectedIndex) ?: return@LaunchedEffect
        val now = SystemClock.elapsedRealtime()
        val doubleTap = isHomeDoubleReselect(now, homeState.lastReselectAtMillis)
        homeState.lastReselectAtMillis = now
        if (doubleTap) {
            if (now - homeState.lastReselectRefreshAtMillis > HomeReselectDoubleTapMillis) {
                homeState.lastReselectRefreshAtMillis = now
                homeState.requestRefresh(tab.id)
            }
        } else if (tab == HomeTab.Recommend || tab == HomeTab.Hot) {
            if ((pageScroll.scrolled ?: 0) > 0) pageScroll.scrollToTop()
        } else {
            homeState.requestReselect(tab.id)
        }
    }

    BindBrowsingChrome(
        page = pageScroll,
        key = "home:${resolvedTabs[selectedIndex].id}",
        browsing = browsing,
        travelDp = 56.dp,
        enabled = LocalShellBrowsingEnabled.current ?: (browsing?.enabled == true),
        frozen = horizontalPaging,
    )

    val density = LocalDensity.current
    val currentTab = resolvedTabs.getOrNull(selectedIndex) ?: HomeTab.Recommend
    val compactTitle = if (currentTab == HomeTab.Recommend) "首页" else "首页 · ${currentTab.label}"
    val captionAlpha by remember(pageScroll, density) {
        derivedStateOf {
            val dDp = (pageScroll.scrolled ?: 0).coerceAtLeast(0) / density.density
            ((dDp - 32f) / 26f).coerceIn(0f, 1f)
        }
    }
    val bigTitleAlpha by remember(pageScroll, density) {
        derivedStateOf {
            val dDp = (pageScroll.scrolled ?: 0).coerceAtLeast(0) / density.density
            1f - ((dDp - 10f) / 30f).coerceIn(0f, 1f)
        }
    }
    val onSelectTab: (Int, HomeTab) -> Unit = { index, _ ->
        if (index != selectedIndex || pagerState.isScrollInProgress) {
            scope.launch { pagerState.selectTabPage(index, tabMotion) }
        } else if ((pageScroll.scrolled ?: 0) > 0) {
            scope.launch { pageScroll.scrollToTop() }
        }
    }
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        pageScroll = pageScroll,
        topBar = {
            GlassTopBar(
                title = null,
                actionsInCapsule = false,
                modifier = Modifier.testTag("home_top_bar"),
                actions = {
                    if (!LocalWindowLayout.current.showBottomBar) {
                        GlassIconButton(
                            BiliIcons.Search,
                            "搜索",
                            { navigator.navigate(Search()) },
                        )
                    }
                },
                pinnedContent = {
                    HomeRootHeader(
                        tabs = resolvedTabs,
                        selectedIndex = selectedIndex,
                        horizontalPadding = 12.dp,
                        pagerPosition = pagerPosition,
                        onSelect = onSelectTab,
                    )
                },
            )
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        val pagePadding = PaddingValues(
            start = padding.calculateLeftPadding(layoutDirection),
            end = padding.calculateRightPadding(layoutDirection),
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding(),
        )
        Box(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalPagerGestureInProgress provides pagerState.isScrollInProgress) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    key = { page -> resolvedTabs[page].id },
                ) { page ->
                    val tab = resolvedTabs[page]
                    val pageAnchorChanged = if (page == selectedIndex) onAnchorChanged else null
                    val refreshSignal = homeState.refreshRequested(tab.id)
                    val onRefreshHandled = { homeState.consumeRefresh(tab.id) }
                    // Keep adjacent pages warm without exposing off-screen actions to accessibility.
                    val pageSemantics = if (page == selectedIndex) Modifier else Modifier.clearAndSetSemantics { }
                    Box(pageSemantics.fillMaxSize()) {
                        when (tab) {
                            HomeTab.Recommend, HomeTab.Hot -> HomeFeedChannel(
                                tab = tab,
                                onOpenVideo = onOpenVideo,
                                scaffoldPadding = pagePadding,
                                anchorStore = homeState.anchorFor(tab.id),
                                refreshSignal = refreshSignal,
                                onRefreshHandled = onRefreshHandled,
                                onAnchorChanged = pageAnchorChanged,
                                recommendSource = recommendSource,
                            )
                            HomeTab.Category -> CategoryPage(
                                modifier = Modifier.fillMaxSize(),
                                embedded = true,
                                scaffoldPadding = pagePadding,
                                refreshSignal = refreshSignal,
                                onRefreshHandled = onRefreshHandled,
                                reselectSignal = homeState.reselectRequested(tab.id),
                                onReselectHandled = { homeState.consumeReselect(tab.id) },
                                anchorStore = homeState.anchorFor(tab.id),
                                onAnchorChanged = pageAnchorChanged,
                            )
                            HomeTab.Bangumi -> PgcIndexPage(
                                kind = PgcKind.Bangumi,
                                modifier = Modifier.fillMaxSize(),
                                embedded = true,
                                scaffoldPadding = pagePadding,
                                refreshSignal = refreshSignal,
                                onRefreshHandled = onRefreshHandled,
                                reselectSignal = homeState.reselectRequested(tab.id),
                                onReselectHandled = { homeState.consumeReselect(tab.id) },
                                anchorStore = homeState.anchorFor(tab.id),
                                onAnchorChanged = pageAnchorChanged,
                            )
                            HomeTab.Cinema -> PgcIndexPage(
                                kind = PgcKind.Cinema,
                                modifier = Modifier.fillMaxSize(),
                                embedded = true,
                                scaffoldPadding = pagePadding,
                                refreshSignal = refreshSignal,
                                onRefreshHandled = onRefreshHandled,
                                reselectSignal = homeState.reselectRequested(tab.id),
                                onReselectHandled = { homeState.consumeReselect(tab.id) },
                                anchorStore = homeState.anchorFor(tab.id),
                                onAnchorChanged = pageAnchorChanged,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeRootHeader(
    tabs: List<HomeTab>,
    selectedIndex: Int,
    horizontalPadding: androidx.compose.ui.unit.Dp,
    pagerPosition: () -> Float,
    onSelect: (Int, HomeTab) -> Unit,
) {
    PagerTabRow(
        tabCount = tabs.size,
        selectedIndex = selectedIndex,
        pagerPosition = pagerPosition,
        onSelect = { index -> tabs.getOrNull(index)?.let { tab -> onSelect(index, tab) } },
        modifier = Modifier.fillMaxWidth().testTag("home_tabs"),
        horizontalPadding = horizontalPadding,
        tabTag = { index -> "home_subtab_${tabs[index].id}" },
    ) { index, _, emphasis ->
        PagerTabLabel(tabs[index].label, emphasis)
    }
}

internal fun isHomeHorizontalPaging(isScrollInProgress: Boolean, pageOffsetFraction: Float): Boolean =
    isScrollInProgress || kotlin.math.abs(pageOffsetFraction) > 0.001f

@Composable
private fun HomeFeedChannel(
    tab: HomeTab,
    onOpenVideo: (FeedItem) -> Unit,
    scaffoldPadding: PaddingValues,
    anchorStore: dev.biliglass.feature.feed.FeedAnchorStore,
    refreshSignal: Boolean,
    onRefreshHandled: () -> Unit,
    onAnchorChanged: ((Int, String?, Int) -> Unit)?,
    recommendSource: RecommendSource = RecommendSource.Web,
) {
    val app = LocalContext.current.applicationContext as BiliGlassApp
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val factory = remember(app) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                FeedViewModel(app.feedRepository) as T
        }
    }
    val viewModel: FeedViewModel = viewModel(key = "home_feed_${tab.id}", factory = factory)
    val homeState = LocalHomeState.current
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val role = if (tab == HomeTab.Hot) AccountRole.Main else AccountRole.Recommend
    val queryKey = when {
        tab == HomeTab.Hot -> "hot"
        recommendSource == RecommendSource.Web -> "recommend"
        else -> "recommend:${recommendSource.key}"
    }
    val scope = sessions[role]?.scope(queryKey) ?: RequestScope(role = role.key, queryKey = queryKey)
    LaunchedEffect(scope) { viewModel.start(scope) }
    val filterFlow = remember(app) {
        app.preferencesStore.recommendFilterFlow().map<DiscoveryFilter, DiscoveryFilter?> { it }
    }
    val filterConfig by filterFlow.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val feedbackState by storage.feedbackRepository.state.collectAsStateWithLifecycle()
    val filterContext = if (tab == HomeTab.Hot) FilterContext.Hot else FilterContext.Recommend
    LaunchedEffect(filterConfig, feedbackState) {
        val filter = filterConfig ?: return@LaunchedEffect
        val snapshot = DiscoveryRuntimeSnapshot(filter = filter, feedback = feedbackState)
        viewModel.setFilter(FeedFilter { item -> keepContent(item, filterContext, snapshot) })
    }
    LaunchedEffect(filterConfig) {
        val filter = filterConfig ?: return@LaunchedEffect
        DiscoveryRuntime.updateFilter(filter)
        if (homeState.recordFilter(tab.id, filter)) {
            viewModel.refresh()
        }
    }

    val header: (@Composable () -> Unit)? = if (tab == HomeTab.Hot) {
        {
                val navigator = LocalNavigator.current
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassToolAction(
                        leadingIcon = BiliIcons.BarChart,
                        text = "排行榜",
                        selected = true,
                        onClick = { navigator.navigate(Ranking) },
                        modifier = Modifier.testTag("hot_entry_ranking"),
                    )
                    GlassToolAction(
                        leadingIcon = BiliIcons.Calendar,
                        text = "每周必看",
                        selected = true,
                        onClick = { navigator.navigate(PopularSeries) },
                        modifier = Modifier.testTag("hot_entry_popular"),
                    )
                    GlassToolAction(
                        leadingIcon = BiliIcons.Star,
                        text = "入站必刷",
                        selected = true,
                        onClick = { navigator.navigate(Precious) },
                        modifier = Modifier.testTag("hot_entry_precious"),
                    )
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(ExtendedTheme.colors.divider))
            }
        }
    } else {
        null
    }

    FeedScreen(
        viewModel = viewModel,
        onOpenVideo = onOpenVideo,
        scaffoldPadding = scaffoldPadding,
        anchorStore = anchorStore,
        layoutMode = if (tab == HomeTab.Hot) FeedLayoutMode.HorizontalRows else FeedLayoutMode.Grid,
        testTag = if (tab == HomeTab.Hot) "home_feed_hot" else "home_feed",
        header = header,
        refreshSignal = refreshSignal,
        onRefreshHandled = onRefreshHandled,
        onAnchorChanged = onAnchorChanged,
        onPersistNotInterested = { item -> storage.feedbackRepository.markNotInterested(item).map { Unit } },
        onPersistBlockOwner = { item -> storage.feedbackRepository.blockOwner(item).map { Unit } },
    )
}

@Composable
private fun HotEntryCard(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val shape = SmoothCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .pressScale(interaction)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(shape),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.text,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = TextStyles.label.copy(fontWeight = FontWeight.Medium),
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val HotRankingIcon: ImageVector by lazy { BiliIcons.BarChart }

private val HotWeeklyIcon: ImageVector by lazy { BiliIcons.Calendar }

private val HotPreciousIcon: ImageVector by lazy { BiliIcons.Star }
