package dev.biliglass.feature.shell

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.PgcKind
import dev.biliglass.data.feed.RecommendSource
import dev.biliglass.data.message.MessageUnreadCenter
import dev.biliglass.data.storage.AppNavigationStyle
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.scaffold.ChromeStyle
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.LocalBrowsingChrome
import dev.biliglass.designsystem.scaffold.LocalChromeStyle
import dev.biliglass.designsystem.scaffold.rememberBrowsingChromeState
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.scaffold.LocalChromePadding
import dev.biliglass.designsystem.preview.LocalPeekHostState
import dev.biliglass.designsystem.preview.PeekHost
import dev.biliglass.designsystem.preview.rememberPeekHostState
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.feature.account.LoginScreen
import dev.biliglass.feature.account.AccountManagementPage
import dev.biliglass.feature.dynamics.ArticleDetailPage
import dev.biliglass.feature.dynamics.ArticleListPage
import dev.biliglass.feature.dynamics.DynamicComposePage
import dev.biliglass.feature.dynamics.DynamicDetailPage
import dev.biliglass.feature.dynamics.DynamicsPage
import dev.biliglass.feature.dynamics.TopicDetailPage
import dev.biliglass.feature.download.DownloadsPage
import dev.biliglass.feature.discovery.EsportsPage
import dev.biliglass.feature.discovery.FilterSettingsScreen
import dev.biliglass.feature.discovery.PgcTimelinePage
import dev.biliglass.feature.discovery.PopularSeriesPage
import dev.biliglass.feature.discovery.PreciousPage
import dev.biliglass.feature.discovery.RankingPage
import dev.biliglass.feature.library.FavoritesPage
import dev.biliglass.feature.library.HistoryPage
import dev.biliglass.feature.library.LaterPage
import dev.biliglass.feature.library.MyCommentsPage
import dev.biliglass.feature.library.SubscriptionsPage
import dev.biliglass.feature.live.LiveDiscoveryPage
import dev.biliglass.feature.live.LiveSearchPage
import dev.biliglass.feature.live.LiveRoomRoute
import dev.biliglass.feature.member.MemberSpacePage
import dev.biliglass.feature.member.MemberFavoriteDetailRoute
import dev.biliglass.feature.message.MessageCenterPage
import dev.biliglass.feature.message.WhisperDetailPage
import dev.biliglass.feature.settings.SettingsRoute
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchScope
import dev.biliglass.feature.feed.FeedAnchorConfig
import dev.biliglass.feature.home.HomePage
import dev.biliglass.feature.home.HomeState
import dev.biliglass.feature.home.HomeStateSaver
import dev.biliglass.feature.home.HomeTab
import dev.biliglass.feature.home.LocalHomeState
import dev.biliglass.feature.mine.MinePage
import dev.biliglass.feature.search.SearchPage
import dev.biliglass.feature.search.ScopedSearchScreen
import dev.biliglass.feature.search.SpaceSearchScreen
import dev.biliglass.feature.video.PgcDetailRoute
import dev.biliglass.feature.video.ClassroomPage
import dev.biliglass.feature.video.MusicPage
import dev.biliglass.feature.video.VideoDetailRoute
import dev.biliglass.navigation.AppNavDisplay
import dev.biliglass.navigation.AccountManagement
import dev.biliglass.navigation.ArticleCollection
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.ComposeDynamic
import dev.biliglass.navigation.B23Resolver
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.ClassroomDetail
import dev.biliglass.navigation.Downloads
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.Destination
import dev.biliglass.navigation.DiscoveryFilterSettings
import dev.biliglass.navigation.Esports
import dev.biliglass.navigation.DynamicsRoot
import dev.biliglass.navigation.Favorites
import dev.biliglass.navigation.FavoriteDetail
import dev.biliglass.navigation.History
import dev.biliglass.navigation.HomeRoot
import dev.biliglass.navigation.Later
import dev.biliglass.navigation.LinkGate
import dev.biliglass.navigation.LinkResolution
import dev.biliglass.navigation.LinkResolver
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LiveRoot
import dev.biliglass.navigation.LiveSearch
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.MemberSearch
import dev.biliglass.navigation.MessageCenter
import dev.biliglass.navigation.MusicDetail
import dev.biliglass.navigation.MineRoot
import dev.biliglass.navigation.MyComments
import dev.biliglass.navigation.PgcTimeline
import dev.biliglass.navigation.PopularSeries
import dev.biliglass.navigation.Precious
import dev.biliglass.navigation.ProvideNavigator
import dev.biliglass.navigation.Ranking
import dev.biliglass.navigation.RootTab
import dev.biliglass.navigation.Search
import dev.biliglass.navigation.ScopedSearch
import dev.biliglass.navigation.Settings
import dev.biliglass.navigation.ShellNavigator
import dev.biliglass.navigation.Subscriptions
import dev.biliglass.navigation.TopicDetail
import dev.biliglass.navigation.UnknownLinkPolicy
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import dev.biliglass.navigation.WhisperDetail
import dev.biliglass.navigation.rememberRootBackStack
import dev.biliglass.navigation.searchDestinationFor
import dev.biliglass.platform.android.SystemBrowser

val LocalWindowLayout = compositionLocalOf { WindowLayout.forSize(360f, 800f) }
internal val LocalShellBrowsingEnabled = compositionLocalOf<Boolean?> { null }
internal val LocalFullscreenPlayback = compositionLocalOf<(Boolean) -> Unit> { {} }

private val RailTotalWidth = 92.dp

@Composable
fun MainShell(
    modifier: Modifier = Modifier,
    initialLink: String? = null,
    onLinkConsumed: () -> Unit = {},
    initialRootTabId: String? = null,
    initialHomeTabId: String? = null,
    initialFeedAnchor: FeedAnchorConfig? = null,
    navigationStyle: AppNavigationStyle = AppNavigationStyle.Auto,
    tabConfig: ShellTabConfig = ShellTabConfig(),
    linkUnknownPolicy: UnknownLinkPolicy = UnknownLinkPolicy.Web,
    onNavigationPreferenceChanged: ((rootTabId: String, homeTabId: String) -> Unit)? = null,
    onFeedAnchorChanged: ((index: Int, id: String?, offset: Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val config = remember(tabConfig) { tabConfig.migratedLegacy() }
    val homeStack = rememberRootBackStack(HomeRoot)
    val liveStack = rememberRootBackStack(LiveRoot)
    val dynamicsStack = rememberRootBackStack(DynamicsRoot)
    val mineStack = rememberRootBackStack(MineRoot)
    val visibleRootTabs = remember(config) { config.visibleRootTabs() }
    val restoredRootTabId = rememberSaveable { mutableStateOf<String?>(null) }
    val rootStacks = remember(homeStack, liveStack, dynamicsStack, mineStack) {
        mapOf(
            RootTab.Home.id to homeStack,
            RootTab.Live.id to liveStack,
            RootTab.Dynamics.id to dynamicsStack,
            RootTab.Mine.id to mineStack,
        )
    }
    val navigator = remember(homeStack, liveStack, dynamicsStack, mineStack) {
        ShellNavigator(
            stacks = rootStacks,
            visibleTabs = visibleRootTabs,
            initialTab = visibleRootTabs.firstOrNull { it.id == restoredRootTabId.value }
                ?: visibleRootTabs.firstOrNull { it.id == initialRootTabId }
                ?: visibleRootTabs.firstOrNull { it.id == config.resolvedDefaultRootId() }
                ?: visibleRootTabs.firstOrNull()
                ?: RootTab.Home,
        )
    }
    val browsing = rememberBrowsingChromeState()
    var dynamicsPublishedToken by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(navigator.activeTabId) {
        restoredRootTabId.value = navigator.activeTabId
        browsing.reset()
    }
    LaunchedEffect(visibleRootTabs, config.resolvedDefaultRootId()) {
        navigator.updateTabs(visibleRootTabs, config.resolvedDefaultRootId())
    }
    var lastDefaultRootId by remember { mutableStateOf(config.resolvedDefaultRootId()) }
    LaunchedEffect(config.resolvedDefaultRootId()) {
        val nextDefault = config.resolvedDefaultRootId()
        if (nextDefault != lastDefaultRootId) {
            lastDefaultRootId = nextDefault
            // Settings is pushed above a root; keep the user in Settings while editing.
            if (navigator.activeStack.size <= 1 && navigator.visibleTabs.any { it.id == nextDefault }) {
                navigator.selectTab(nextDefault)
            }
        }
    }
    val deviceSettings by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val unread by MessageUnreadCenter.state.collectAsStateWithLifecycle()
    val mineBadge = if (deviceSettings.messageShowSourceBadge) unread.total else 0
    val navItems = navigator.visibleTabs
        .mapNotNull { tab -> RootNavItems.firstOrNull { it.id == tab.id } }
        .map { item -> if (item.id == RootTab.Mine.id) item.copy(badge = mineBadge) else item }
    val selectedIndex = navItems.indexOfFirst { it.id == navigator.activeTabId }.coerceAtLeast(0)
    val homeTabs = remember(config) {
        config.visibleHomeIds().mapNotNull(HomeTab::fromId).ifEmpty { HomeTab.visible }
    }
    val resolvedHomeTabId = remember(initialHomeTabId, config, homeTabs) {
        initialHomeTabId?.takeIf { id -> homeTabs.any { it.id == id } }
            ?: config.resolvedDefaultHomeId().takeIf { id -> homeTabs.any { it.id == id } }
            ?: homeTabs.first().id
    }
    val homeState = rememberSaveable(saver = HomeStateSaver) {
        HomeState().apply {
            selectedTabIndex = homeTabs.indexOfFirst { it.id == resolvedHomeTabId }.coerceAtLeast(0)
            selectedTabId = resolvedHomeTabId
            initialFeedAnchor?.let { anchor ->
                val store = anchorFor(resolvedHomeTabId)
                store.index = anchor.index.coerceAtLeast(0)
                store.id = anchor.id
                store.offset = anchor.offset.coerceAtLeast(0)
            }
        }
    }
    var lastInitialHomeTabId by remember { mutableStateOf(initialHomeTabId) }
    LaunchedEffect(homeTabs) {
        if (homeTabs.none { it.id == homeState.selectedTabId }) {
            val fallbackIndex = homeTabs.indexOfFirst { it.id == resolvedHomeTabId }.takeIf { it >= 0 } ?: 0
            homeState.selectedTabIndex = fallbackIndex
            homeState.selectedTabId = homeTabs.getOrNull(fallbackIndex)?.id
        }
    }
    LaunchedEffect(initialHomeTabId, homeTabs) {
        val configured = initialHomeTabId
        if (configured != null && configured != lastInitialHomeTabId) {
            val index = homeTabs.indexOfFirst { it.id == configured }
            if (index >= 0) {
                homeState.selectedTabIndex = index
                homeState.selectedTabId = configured
            }
        }
        lastInitialHomeTabId = configured
    }
    var lastNavigationPreference by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(navigator.activeTabId, homeState.selectedTabId) {
        val homeId = homeState.selectedTabId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val key = "${navigator.activeTabId}:$homeId"
        when {
            lastNavigationPreference == null -> lastNavigationPreference = key
            lastNavigationPreference != key -> {
                lastNavigationPreference = key
                onNavigationPreferenceChanged?.invoke(navigator.activeTabId, homeId)
            }
        }
    }
    val reselectState = remember { mutableStateOf(RootReselectEvent(RootTab.Home.id)) }
    val linkGate = remember { LinkGate() }
    val peekHost = rememberPeekHostState()
    val chromeFloating = LocalChromeStyle.current == ChromeStyle.Floating
    val motion = LocalMotionConfig.current
    var fullscreenPlayback by remember { mutableStateOf(false) }

    LaunchedEffect(initialLink) {
        val link = initialLink
        if (link == null) {
            linkGate.reset()
            return@LaunchedEffect
        }
        if (!linkGate.shouldHandle(link)) {
            onLinkConsumed()
            return@LaunchedEffect
        }
        var resolution = LinkResolver.resolve(link, linkUnknownPolicy)
        if (resolution is LinkResolution.ControlledWeb && B23Resolver.isShortLink(resolution.url)) {
            val resolved = B23Resolver.resolve(resolution.url)
            if (!resolved.isNullOrBlank()) {
                resolution = LinkResolver.resolve(resolved, linkUnknownPolicy)
            }
        }
        when (resolution) {
            is LinkResolution.Open -> {
                val destination = resolution.destination
                when (destination) {
                    HomeRoot -> navigator.selectTab(RootTab.Home.id)
                    LiveRoot -> navigator.selectTab(RootTab.Live.id)
                    DynamicsRoot -> navigator.selectTab(RootTab.Dynamics.id)
                    MineRoot -> navigator.selectTab(RootTab.Mine.id)
                    is LiveSearch -> {
                        navigator.selectTab(RootTab.Live.id)
                        navigator.navigate(destination)
                    }
                    else -> {
                        navigator.selectTab(RootTab.Home.id)
                        navigator.navigate(destination)
                    }
                }
            }
            is LinkResolution.ControlledWeb -> {
                navigator.selectTab(RootTab.Home.id)
                navigator.navigate(Web(resolution.url))
            }
            is LinkResolution.External -> {
                if (!SystemBrowser.open(context, resolution.url)) {
                    Toast.makeText(context, "无法打开外部链接", Toast.LENGTH_SHORT).show()
                }
            }
            is LinkResolution.Rejected -> {
                if (resolution.reason !in setOf("empty", "malformed", "no-scheme")) {
                    Toast.makeText(context, "无法打开此链接", Toast.LENGTH_SHORT).show()
                }
            }
        }
        onLinkConsumed()
    }

    val onSelect: (Int) -> Unit = { index ->
        val item = navItems.getOrNull(index)
        if (item != null && item.id != navigator.activeTabId) {
            browsing.reset()
            navigator.selectTab(item.id)
        }
    }
    val onReselected: (Int) -> Unit = { index ->
        val item = navItems.getOrNull(index) ?: navItems[selectedIndex]
        if (item.id != navigator.activeTabId) {
            browsing.reset()
            navigator.selectTab(item.id)
        } else if (navigator.activeStack.size > 1) {
            navigator.popToRoot()
        } else {
            browsing.expand()
            reselectState.value = RootReselectEvent(item.id, reselectState.value.token + 1)
        }
    }
    val openSearch: () -> Unit = {
        navigator.navigate(searchDestinationFor(navigator.activeTabId))
    }

    ProvideNavigator(navigator) {
        CompositionLocalProvider(
            LocalHomeState provides homeState,
            LocalRootReselect provides reselectState,
            LocalPeekHostState provides peekHost,
            LocalFullscreenPlayback provides { active -> fullscreenPlayback = active },
        ) {
            BoxWithConstraints(
                modifier = modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true },
            ) {
                    val layout = WindowLayout.forSize(maxWidth.value, maxHeight.value, navigationStyle)
                    val activeStack = navigator.activeStack
                    val isRootPage = activeStack.size <= 1
                    val showBottomBar = layout.showBottomBar && isRootPage && !fullscreenPlayback
                    val showRail = layout.showRail && !fullscreenPlayback && (isRootPage || layout.widthClass != WidthClass.Compact)
                    val shellScroll = rememberPageScrollState()
                    val browsingCapable = layout.showBottomBar &&
                        chromeFloating
                    val paused = !isRootPage || peekHost.hasActive
                    LaunchedEffect(paused) { browsing.freeze(paused) }
                    LaunchedEffect(browsingCapable) {
                        if (!browsingCapable) browsing.reset()
                    }
                    val rootBottom = if (layout.showBottomBar) {
                        FloatingNavFootprint + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    } else 0.dp
                    CompositionLocalProvider(
                        LocalWindowLayout provides layout,
                        LocalBrowsingChrome provides browsing,
                        LocalShellBrowsingEnabled provides browsingCapable,
                    ) {
                        GlassScaffold(
                            modifier = Modifier.fillMaxSize(),
                            backgroundColor = Color.Transparent,
                            pageScroll = shellScroll,
                            sampleContent = false,
                            shareContentHaze = true,
                            bottomBar = {
                                AnimatedVisibility(
                                    visible = showBottomBar,
                                    enter = fadeIn(motion.fadeIn()),
                                    exit = fadeOut(motion.fadeOut()),
                                ) {
                                    val interactive = showBottomBar
                                    FloatingNavBar(
                                        foldFraction = { browsing.fold },
                                        mergeFraction = { 0f },
                                        onExpand = { if (interactive) browsing.expand() },
                                        onSearch = { if (interactive) openSearch() },
                                        items = navItems,
                                        selectedIndex = selectedIndex,
                                        onSelect = { index -> if (interactive) onSelect(index) },
                                        onReselected = { index -> if (interactive) onReselected(index) },
                                        modifier = if (interactive) {
                                            Modifier
                                        } else {
                                            Modifier.clearAndSetSemantics { }
                                        },
                                    )
                                }
                            },
                            overlay = {
                                if (showRail) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        NavigationRail(
                                            items = navItems,
                                            selectedIndex = selectedIndex,
                                            onSelect = onSelect,
                                            onReselected = onReselected,
                                            onSearch = openSearch,
                                            modifier = Modifier.align(Alignment.CenterStart),
                                        )
                                    }
                                }
                                PeekHost(state = peekHost, modifier = Modifier.fillMaxSize())
                            },
                        ) { _ ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = if (showRail) RailTotalWidth else 0.dp),
                            ) {
                                AppNavDisplay(
                                    stacks = rootStacks,
                                    activeTabId = navigator.activeTab.id,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    twoPane = layout.twoPane && showRail,
                                ) { destination ->
                                    // Keep the outgoing root's scroll bounds stable while a detail slides over it.
                                    val bottom = when (destination) {
                                        HomeRoot, LiveRoot, MineRoot, DynamicsRoot -> rootBottom
                                        else -> 0.dp
                                    }
                                    CompositionLocalProvider(LocalChromePadding provides PaddingValues(bottom = bottom)) {
                                        DestinationContent(
                                            destination = destination,
                                            onFeedAnchorChanged = onFeedAnchorChanged,
                                            homeTabs = homeTabs,
                                            resolvedHomeTabId = resolvedHomeTabId,
                                            recommendSource = config.recommendSource,
                                            dynamicsPublishedToken = dynamicsPublishedToken,
                                            onDynamicPublished = {
                                                dynamicsPublishedToken++
                                                navigator.navigateUp()
                                            },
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

@Composable
private fun DestinationContent(
    destination: Destination,
    onFeedAnchorChanged: ((Int, String?, Int) -> Unit)?,
    homeTabs: List<HomeTab>,
    resolvedHomeTabId: String,
    recommendSource: RecommendSource,
    dynamicsPublishedToken: Int,
    onDynamicPublished: () -> Unit,
) {
    val navigator = LocalNavigator.current
    when (destination) {
        HomeRoot -> HomePage(
            onOpenVideo = { item ->
                navigator.navigate(VideoDetail(bvid = item.bvid, aid = item.aid, cid = item.cid))
            },
            onAnchorChanged = onFeedAnchorChanged,
            tabs = homeTabs,
            initialTabId = resolvedHomeTabId,
            recommendSource = recommendSource,
        )
        LiveRoot -> LiveDiscoveryPage(modifier = Modifier.fillMaxSize())
        is LiveSearch -> LiveSearchPage(keyword = destination.keyword)
        DynamicsRoot -> DynamicsPage(publishedToken = dynamicsPublishedToken)
        ComposeDynamic -> DynamicComposePage(
            onBack = { navigator.navigateUp() },
            onPublished = { onDynamicPublished() },
        )
        is ArticleCollection -> ArticleListPage(
            listId = destination.listId,
            onBack = { navigator.navigateUp() },
        )
        MineRoot -> MinePage(onOpenLogin = { navigator.navigate(Login) })
        is VideoDetail -> VideoDetailRoute(destination)
        is Web -> WebPage(destination.url, destination.task)
        is Search -> SearchPage(
            initialKeyword = destination.keyword,
            initialType = SearchContentType.fromWire(destination.type),
            initialOrder = SearchOrder.entries.firstOrNull { it.wire == destination.order },
        )
        is ScopedSearch -> ScopedSearchScreen(
            initialScope = SearchScope.entries.firstOrNull { it.name.equals(destination.scope, ignoreCase = true) }
                ?: SearchScope.Favorites,
            initialKeyword = destination.keyword,
        )
        is Login -> LoginScreen()
        is BangumiDetail -> PgcDetailRoute(destination)
        is ClassroomDetail -> ClassroomPage(seasonId = destination.seasonId, epId = destination.epId)
        is MusicDetail -> MusicPage(destination.musicId)
        is LiveRoom -> LiveRoomRoute(destination)
        is MemberSpace -> MemberSpacePage(mid = destination.mid, initialTab = destination.tab)
        Settings -> SettingsRoute()
        History -> HistoryPage()
        Favorites -> FavoritesPage()
        Later -> LaterPage()
        Subscriptions -> SubscriptionsPage()
        Downloads -> DownloadsPage(
            onPlayOffline = { request ->
                navigator.navigate(
                    VideoDetail(
                        bvid = request.bvid,
                        cid = request.cid,
                        page = request.page,
                        offlineTaskId = request.taskId,
                    ),
                )
            },
        )
        MyComments -> MyCommentsPage()
        AccountManagement -> AccountManagementPage()
        is ArticleDetail -> ArticleDetailPage(cvid = destination.cvid)
        is TopicDetail -> TopicDetailPage(topicId = destination.topicId, name = destination.name)
        is DynamicDetail -> DynamicDetailPage(dynamicId = destination.dynamicId, type = destination.type)
        is MessageCenter -> MessageCenterPage(initialTab = destination.tab)
        is WhisperDetail -> WhisperDetailPage(talkerId = destination.mid, name = destination.name)
        Ranking -> RankingPage()
        Precious -> PreciousPage()
        PopularSeries -> PopularSeriesPage()
        is PgcTimeline -> PgcTimelinePage(
            kind = if (destination.kind == "cinema") PgcKind.Cinema else PgcKind.Bangumi,
        )
        Esports -> EsportsPage()
        DiscoveryFilterSettings -> FilterSettingsScreen()
        is MemberSearch -> SpaceSearchScreen(
            mid = destination.mid,
            name = destination.name,
            initialKeyword = destination.keyword,
        )
        is FavoriteDetail -> MemberFavoriteDetailRoute(mediaId = destination.mediaId)
    }
}
