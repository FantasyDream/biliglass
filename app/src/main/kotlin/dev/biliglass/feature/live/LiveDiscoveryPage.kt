package dev.biliglass.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import dev.biliglass.feature.shell.LocalShellBrowsingEnabled
import dev.biliglass.navigation.RootTab
import dev.biliglass.feature.shell.OnRootReselect
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.session.AccountRole
import dev.biliglass.navigation.Login
import dev.biliglass.data.live.LiveArea
import dev.biliglass.data.live.LivePage
import dev.biliglass.data.live.LiveRepository
import dev.biliglass.data.live.LiveRoomCard
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.scaffold.BindBrowsingChrome
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTab
import dev.biliglass.designsystem.scaffold.GlassTabRow
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.LocalBrowsingChrome
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.scaffold.TabText
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LiveDiscoveryMode { Recommend, Following, Area }

internal val LiveDiscoveryMode.pageIndex: Int
    get() = when (this) {
        LiveDiscoveryMode.Recommend -> 0
        LiveDiscoveryMode.Following -> 1
        LiveDiscoveryMode.Area -> 2
    }

internal fun liveDiscoveryModeForPage(index: Int): LiveDiscoveryMode = when (index) {
    1 -> LiveDiscoveryMode.Following
    2 -> LiveDiscoveryMode.Area
    else -> LiveDiscoveryMode.Recommend
}

internal data class LiveDiscoveryPagerSync(
    val requestGeneration: Long = 0L,
    val pendingMode: LiveDiscoveryMode? = null,
) {
    fun request(mode: LiveDiscoveryMode): LiveDiscoveryPagerSync = copy(
        requestGeneration = requestGeneration + 1L,
        pendingMode = mode,
    )

    fun finish(
        generation: Long,
        requestedMode: LiveDiscoveryMode,
        currentMode: LiveDiscoveryMode,
    ): LiveDiscoveryPagerSync {
        if (
            generation != requestGeneration ||
            pendingMode != requestedMode ||
            currentMode != requestedMode
        ) {
            return this
        }
        return copy(pendingMode = null)
    }

    fun modeToApply(
        currentMode: LiveDiscoveryMode,
        settledMode: LiveDiscoveryMode,
        isScrollInProgress: Boolean,
    ): LiveDiscoveryMode? {
        if (pendingMode != null || isScrollInProgress || currentMode == settledMode) return null
        return settledMode
    }
}

data class LiveDiscoveryModeCache(
    val cards: List<LiveRoomCard> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val refreshError: String? = null,
    val selectedArea: LiveArea? = null,
    val selectedChild: LiveArea? = null,
    val loaded: Boolean = false,
)

data class LiveDiscoveryUiState(
    val areas: List<LiveArea> = emptyList(),
    val mode: LiveDiscoveryMode = LiveDiscoveryMode.Recommend,
    val selectedArea: LiveArea? = null,
    val selectedChild: LiveArea? = null,
    val cards: List<LiveRoomCard> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val refreshError: String? = null,
    val areasError: String? = null,
    val loaded: Boolean = false,
    val modeCaches: Map<LiveDiscoveryMode, LiveDiscoveryModeCache> = emptyMap(),
)

private fun LiveDiscoveryUiState.toActiveModeCache(): LiveDiscoveryModeCache = LiveDiscoveryModeCache(
    cards = cards,
    page = page,
    hasMore = hasMore,
    loading = loading,
    refreshing = refreshing,
    loadingMore = loadingMore,
    error = error,
    refreshError = refreshError,
    selectedArea = selectedArea,
    selectedChild = selectedChild,
    loaded = loaded,
)

private fun LiveDiscoveryUiState.pageStateFor(mode: LiveDiscoveryMode): LiveDiscoveryModeCache {
    if (mode == this.mode) return toActiveModeCache()
    val cached = modeCaches[mode]
    return if (
        cached != null &&
        (cached.loaded || cached.loading || cached.refreshing || cached.loadingMore || cached.error != null)
    ) {
        cached
    } else {
        LiveDiscoveryModeCache(loading = true)
    }
}

private fun LiveDiscoveryModeCache.applyTo(state: LiveDiscoveryUiState): LiveDiscoveryUiState = state.copy(
    cards = cards,
    page = page,
    hasMore = hasMore,
    loading = loading,
    refreshing = refreshing,
    loadingMore = loadingMore,
    error = error,
    refreshError = refreshError,
    selectedArea = selectedArea,
    selectedChild = selectedChild,
    loaded = loaded,
)

class LiveDiscoveryViewModel(
    private val repository: LiveRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LiveDiscoveryUiState())
    val state: StateFlow<LiveDiscoveryUiState> = _state.asStateFlow()

    private val loadJobs = mutableMapOf<LiveDiscoveryMode, Job>()
    private val appendJobs = mutableMapOf<LiveDiscoveryMode, Job>()
    private val generations = mutableMapOf<LiveDiscoveryMode, Int>()
    private var initialized = false

    private var followingAccount: String? = null

    fun setFollowingAccount(account: String?) {
        if (followingAccount == account) return
        followingAccount = account
        val mode = LiveDiscoveryMode.Following
        generations[mode] = (generations[mode] ?: 0) + 1
        loadJobs.remove(mode)?.cancel()
        appendJobs.remove(mode)?.cancel()
        updateMode(mode) { LiveDiscoveryModeCache() }
        if (account != null && _state.value.mode == mode) reload(mode)
    }

    fun loadInitial() {
        if (initialized) return
        initialized = true
        reloadAreas()
        reload(LiveDiscoveryMode.Recommend)
    }

    private fun reloadAreas() {
        viewModelScope.launch {
            when (val areas = repository.loadAreas()) {
                is ApiResult.Success -> _state.update { it.copy(areas = areas.value, areasError = null) }
                is ApiResult.Failure -> _state.update {
                    if (it.areas.isEmpty()) it.copy(areasError = friendlyMessage(areas.error)) else it
                }
            }
        }
    }

    fun retryAreas() = reloadAreas()

    fun selectRecommend() = selectMode(LiveDiscoveryMode.Recommend)

    fun selectFollowing() = selectMode(LiveDiscoveryMode.Following)

    fun selectAreaMode() = selectMode(LiveDiscoveryMode.Area)

    fun selectMode(mode: LiveDiscoveryMode) {
        var shouldLoad = false
        _state.update { state ->
            if (state.mode == mode) return@update state
            val caches = state.modeCaches + (state.mode to state.toActiveModeCache())
            val cachedTarget = caches[mode]
            val target = cachedTarget ?: LiveDiscoveryModeCache()
            shouldLoad = cachedTarget == null ||
                (!target.loaded && !target.loading && target.error == null)
            target.applyTo(state).copy(
                mode = mode,
                modeCaches = caches + (mode to target),
            )
        }
        if (shouldLoad) reload(mode)
    }

    fun selectArea(area: LiveArea, child: LiveArea? = null) {
        val mode = LiveDiscoveryMode.Area
        _state.update { state ->
            val caches = if (state.mode != mode) {
                state.modeCaches + (state.mode to state.toActiveModeCache())
            } else {
                state.modeCaches
            }
            state.copy(
                mode = mode,
                selectedArea = area,
                selectedChild = child,
                modeCaches = caches,
            )
        }
        reload(mode)
    }

    fun refresh() {
        val current = _state.value
        if (!current.canStartRefresh) return
        reloadAreas()
        reload(current.mode, preserveContent = current.cards.isNotEmpty())
    }

    fun loadMore() {
        val current = _state.value
        if (!current.canLoadNextPage) return
        val mode = current.mode
        val nextPage = current.page + 1
        val activeGeneration = generations[mode] ?: 0
        val area = current.selectedArea
        val child = current.selectedChild
        updateMode(mode) { it.copy(loadingMore = true, error = null, refreshError = null) }
        appendJobs[mode]?.cancel()
        appendJobs[mode] = viewModelScope.launch {
            val result = loadPage(mode, nextPage, area, child)
            if (activeGeneration != (generations[mode] ?: 0)) return@launch
            when (result) {
                is ApiResult.Failure -> updateMode(mode) {
                    it.copy(loadingMore = false, error = friendlyMessage(result.error))
                }
                is ApiResult.Success -> updateMode(mode) { state ->
                    val existing = state.cards.mapTo(HashSet()) { it.roomId }
                    val appended = result.value.items.filter { existing.add(it.roomId) }
                    state.copy(
                        cards = state.cards + appended,
                        page = result.value.page,
                        hasMore = result.value.hasMore && appended.isNotEmpty(),
                        loadingMore = false,
                        error = null,
                        loaded = true,
                    )
                }
            }
        }
    }

    fun retry() {
        val current = _state.value
        if (!current.canStartRefresh) return
        reload(current.mode)
    }

    private fun reload(mode: LiveDiscoveryMode, preserveContent: Boolean = false) {
        if (mode == LiveDiscoveryMode.Following && followingAccount == null) return
        val current = _state.value
        val data = current.pageStateFor(mode)
        val keepContent = preserveContent && data.cards.isNotEmpty()
        val activeGeneration = (generations[mode] ?: 0) + 1
        generations[mode] = activeGeneration
        loadJobs[mode]?.cancel()
        appendJobs[mode]?.cancel()
        appendJobs.remove(mode)
        updateMode(mode) { existing ->
            if (keepContent) {
                existing.copy(
                    loading = false,
                    refreshing = true,
                    loadingMore = false,
                    error = null,
                    refreshError = null,
                )
            } else {
                existing.copy(
                    loading = true,
                    refreshing = false,
                    loadingMore = false,
                    error = null,
                    refreshError = null,
                    cards = emptyList(),
                    page = 1,
                    hasMore = false,
                    loaded = false,
                )
            }
        }
        val request = _state.value.pageStateFor(mode)
        val area = request.selectedArea
        val child = request.selectedChild
        loadJobs[mode] = viewModelScope.launch {
            val result = loadPage(mode, 1, area, child)
            if (activeGeneration != (generations[mode] ?: 0)) return@launch
            when (result) {
                is ApiResult.Failure -> {
                    val message = friendlyMessage(result.error)
                    updateMode(mode) { existing ->
                        if (keepContent) {
                            existing.copy(refreshing = false, refreshError = message)
                        } else {
                            existing.copy(loading = false, error = message)
                        }
                    }
                }
                is ApiResult.Success -> updateMode(mode) { existing ->
                    existing.copy(
                        cards = result.value.items.distinctBy { card -> card.roomId },
                        page = result.value.page,
                        hasMore = result.value.hasMore && result.value.items.isNotEmpty(),
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = null,
                        refreshError = null,
                        loaded = true,
                    )
                }
            }
        }
    }

    private fun updateMode(
        mode: LiveDiscoveryMode,
        transform: (LiveDiscoveryModeCache) -> LiveDiscoveryModeCache,
    ) {
        _state.update { state ->
            val existing = if (state.mode == mode) {
                state.toActiveModeCache()
            } else {
                state.modeCaches[mode] ?: LiveDiscoveryModeCache()
            }
            val updated = transform(existing)
            val caches = state.modeCaches + (mode to updated)
            if (state.mode == mode) {
                updated.applyTo(state).copy(modeCaches = caches)
            } else {
                state.copy(modeCaches = caches)
            }
        }
    }

    private suspend fun loadPage(
        mode: LiveDiscoveryMode,
        page: Int,
        area: LiveArea?,
        child: LiveArea?,
    ): ApiResult<LivePage<LiveRoomCard>> = when (mode) {
        LiveDiscoveryMode.Recommend -> repository.loadRecommendations(page = page)
        LiveDiscoveryMode.Following -> repository.loadFollowing(page = page)
        LiveDiscoveryMode.Area -> repository.loadRecommendations(
            page = page,
            areaId = child?.id,
            parentAreaId = area?.id,
        )
    }

    private fun friendlyMessage(error: DomainError): String = when (error) {
        is DomainError.LoginExpired -> "请先登录后查看关注直播"
        is DomainError.Verification -> "请求被风控验证拦截，请稍后重试"
        else -> error.message
    }
}

@Composable
fun LiveDiscoveryRoute(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("直播", style = TextStyles.title) },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { navigator.navigateUp() },
                    )
                },
            )
        },
    ) { padding ->
        LiveDiscoveryPage(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
        )
    }
}

private val LiveModeLabels = setOf("推荐", "关注", "分区")

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun LiveDiscoveryPage(
    modifier: Modifier = Modifier,
    onOpenSearch: (() -> Unit)? = null,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val repository = remember(app) { LiveRepository(app.apiClient) }
    val factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LiveDiscoveryViewModel(repository) as T
        }
    }
    val viewModel: LiveDiscoveryViewModel = viewModel(key = "live_discovery", factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val account = sessions[AccountRole.Main]?.takeIf { it.isAuthenticated }?.accountId?.toString()
    LaunchedEffect(viewModel, account) { viewModel.setFollowingAccount(account) }
    val pagerState = rememberPagerState(initialPage = state.mode.pageIndex) { LiveDiscoveryMode.entries.size }
    val recommendGridState = rememberLazyGridState()
    val followingGridState = rememberLazyGridState()
    val areaGridState = rememberLazyGridState()
    fun gridStateFor(mode: LiveDiscoveryMode) = when (mode) {
        LiveDiscoveryMode.Recommend -> recommendGridState
        LiveDiscoveryMode.Following -> followingGridState
        LiveDiscoveryMode.Area -> areaGridState
    }
    var pagerSync by remember { mutableStateOf(LiveDiscoveryPagerSync()) }
    val pageScrollState = rememberPageScrollState()
    val browsing = LocalBrowsingChrome.current
    val displayAreas = remember(state.areas) {
        state.areas
            .filterNot { it.name.trim() in LiveModeLabels }
            .distinctBy { it.id }
    }
    val bottomPullThresholdPx = with(LocalDensity.current) { LiveDiscoveryPullRefreshThreshold.toPx() }
    val bottomPullState = remember(bottomPullThresholdPx, state.mode) { LiveDiscoveryPullUpState(bottomPullThresholdPx) }
    var bottomPullProgress by remember(bottomPullState) { mutableFloatStateOf(0f) }
    val bottomPullReady = bottomPullProgress >= 1f
    var bottomRefreshRequested by remember(state.mode) { mutableStateOf(false) }
    val canPullToRefresh = rememberUpdatedState(state.canRefreshFromBottom)
    val mode = state.mode
    LiveGridPrefetch(
        grid = gridStateFor(mode),
        cards = state.cards,
        enabled = state.canPrefetch && pagerState.settledPage == mode.pageIndex,
    ) {
        if (viewModel.state.value.mode == mode && viewModel.state.value.canPrefetch) viewModel.loadMore()
    }
    val refreshFromBottom = rememberUpdatedState(viewModel::refresh)
    val topRefreshing = state.refreshing && !bottomRefreshRequested
    val pullRefreshState = rememberPullRefreshState(
        refreshing = topRefreshing,
        onRefresh = { viewModel.refresh() },
    )
    val bottomPullConnection = remember(bottomPullState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && bottomPullState.isPulling) {
                    bottomPullState.reset()
                    bottomPullProgress = 0f
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y >= 0f) {
                    if (available.y > 0f && bottomPullState.isPulling) {
                        bottomPullState.reset()
                        bottomPullProgress = 0f
                    }
                    return Offset.Zero
                }
                if (!canPullToRefresh.value) {
                    if (bottomPullState.isPulling) {
                        bottomPullState.reset()
                        bottomPullProgress = 0f
                    }
                    return Offset.Zero
                }
                bottomPullState.pull(-available.y)
                bottomPullProgress = bottomPullState.progress
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val shouldRefresh = bottomPullState.takeRelease() && canPullToRefresh.value
                bottomPullProgress = 0f
                if (shouldRefresh) {
                    bottomRefreshRequested = true
                    refreshFromBottom.value()
                }
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(state.mode, state.canStartRefresh, bottomRefreshRequested) {
        if (!state.canStartRefresh && bottomPullState.isPulling) {
            bottomPullState.reset()
            bottomPullProgress = 0f
        }
        if (bottomRefreshRequested && state.canStartRefresh) {
            bottomRefreshRequested = false
            if (state.refreshError == null && state.cards.isNotEmpty()) {
                gridStateFor(state.mode).scrollToItem(0)
                browsing?.expand()
            }
        }
    }

    LaunchedEffect(viewModel) { viewModel.loadInitial() }
    // Only a tab tap drives animation. Drag settlement updates data, never starts a second scroll.
    LaunchedEffect(pagerSync.requestGeneration) {
        val requestedMode = pagerSync.pendingMode ?: return@LaunchedEffect
        val generation = pagerSync.requestGeneration
        val targetPage = requestedMode.pageIndex
        if (pagerState.settledPage == targetPage && !pagerState.isScrollInProgress) {
            pagerSync = pagerSync.finish(
                generation = generation,
                requestedMode = requestedMode,
                currentMode = viewModel.state.value.mode,
            )
            return@LaunchedEffect
        }
        try {
            pagerState.animateScrollToPage(targetPage)
        } finally {
            pagerSync = pagerSync.finish(
                generation = generation,
                requestedMode = requestedMode,
                currentMode = viewModel.state.value.mode,
            )
        }
    }
    LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress, pagerSync.pendingMode) {
        val settledMode = liveDiscoveryModeForPage(pagerState.settledPage)
        val modeToApply = pagerSync.modeToApply(
            currentMode = viewModel.state.value.mode,
            settledMode = settledMode,
            isScrollInProgress = pagerState.isScrollInProgress,
        )
        if (modeToApply != null) viewModel.selectMode(modeToApply)
    }
    val selectMode: (LiveDiscoveryMode) -> Unit = { mode ->
        if (viewModel.state.value.mode != mode) viewModel.selectMode(mode)
        pagerSync = pagerSync.request(mode)
    }
    val visibleMode = pagerSync.pendingMode ?: liveDiscoveryModeForPage(pagerState.currentPage)
    OnRootReselect(RootTab.Live, pageScrollState, viewModel::refresh)

    BindBrowsingChrome(
        page = pageScrollState,
        key = "live",
        browsing = browsing,
        travelDp = 56.dp,
        enabled = LocalShellBrowsingEnabled.current ?: (browsing?.enabled == true),
        frozen = false,
    )

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("live_discovery"),
        backgroundColor = Color.Transparent,
        pageScroll = pageScrollState,
        topBar = {
            GlassTopBar(
                title = null,
                actionsInCapsule = false,
                pinnedContent = {
                    val colors = ExtendedTheme.colors
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(
                            Triple(LiveDiscoveryMode.Recommend, "推荐", "live_mode_recommend"),
                            Triple(LiveDiscoveryMode.Following, "关注", "live_mode_following"),
                            Triple(LiveDiscoveryMode.Area, "分区", "live_mode_area"),
                        ).forEach { (mode, label, tag) ->
                            val selected = visibleMode == mode
                            Box(
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(Corners.sm)
                                    .selectable(selected = selected, role = Role.Tab) { selectMode(mode) }
                                    .padding(horizontal = 12.dp)
                                    .testTag(tag),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = TextStyles.body.copy(
                                        fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                                    ),
                                    color = if (selected) colors.text else colors.textSecondary,
                                    maxLines = 1,
                                )
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(bottom = 4.dp)
                                            .width(14.dp)
                                            .height(2.5.dp)
                                            .clip(Corners.full)
                                            .background(colors.text),
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val topPadding = padding.calculateTopPadding()
        val bottomPadding = padding.calculateBottomPadding()
        val areaError = state.areasError?.takeIf { it.isNotBlank() && state.areas.isEmpty() }
        val bottomRefreshing = bottomRefreshRequested && state.refreshing
        Box(modifier = Modifier.fillMaxSize().pullRefresh(pullRefreshState)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { page -> liveDiscoveryModeForPage(page).name },
            ) { page ->
                val pageMode = liveDiscoveryModeForPage(page)
                val pageState = state.pageStateFor(pageMode)
                val pageGridState = gridStateFor(pageMode)
                val pageSemantics = if (pageMode == visibleMode) Modifier else Modifier.clearAndSetSemantics { }
                Box(modifier = pageSemantics.fillMaxSize()) {
                    when {
                        pageMode == LiveDiscoveryMode.Following && account == null -> Box(
                            modifier = Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
                        ) {
                            LiveMessageState(
                                message = "登录后查看关注直播",
                                actionText = "去登录",
                                onAction = { navigator.navigate(Login) },
                            )
                        }
                        (pageState.loading || pageState.refreshing) && pageState.cards.isEmpty() -> Column(
                            modifier = Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
                        ) {
                            LiveAreaErrorBanner(message = areaError, onRetry = viewModel::retryAreas)
                            if (pageMode == LiveDiscoveryMode.Area) {
                                LiveAreaStrip(
                                    areas = displayAreas,
                                    selectedArea = pageState.selectedArea,
                                    onSelect = { viewModel.selectArea(it) },
                                )
                            }
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = ExtendedTheme.colors.accent)
                            }
                        }
                        pageState.error != null && pageState.cards.isEmpty() -> Column(
                            modifier = Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
                        ) {
                            LiveAreaErrorBanner(message = areaError, onRetry = viewModel::retryAreas)
                            if (pageMode == LiveDiscoveryMode.Area) {
                                LiveAreaStrip(
                                    areas = displayAreas,
                                    selectedArea = pageState.selectedArea,
                                    onSelect = { viewModel.selectArea(it) },
                                )
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                LiveMessageState(
                                    message = pageState.error,
                                    actionText = "重试",
                                    onAction = viewModel::retry,
                                )
                            }
                        }
                        pageState.cards.isEmpty() -> Column(
                            modifier = Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
                        ) {
                            LiveAreaErrorBanner(message = areaError, onRetry = viewModel::retryAreas)
                            if (pageMode == LiveDiscoveryMode.Area) {
                                LiveAreaStrip(
                                    areas = displayAreas,
                                    selectedArea = pageState.selectedArea,
                                    onSelect = { viewModel.selectArea(it) },
                                )
                            }
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth()
                                    .nestedScroll(bottomPullConnection)
                                    .verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = when (pageMode) {
                                        LiveDiscoveryMode.Following -> "关注的直播间暂未开播"
                                        else -> "当前分区暂无直播"
                                    },
                                    style = TextStyles.body,
                                    color = ExtendedTheme.colors.text,
                                )
                            }
                        }
                        else -> LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 156.dp),
                            state = pageGridState,
                            modifier = Modifier
                                .fillMaxSize()
                                .pageScroll(pageGridState)
                                .nestedScroll(bottomPullConnection)
                                .testTag("live_room_grid"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = topPadding + 8.dp,
                                bottom = bottomPadding + 16.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (areaError != null) {
                                item(key = "live_area_error", span = { GridItemSpan(maxLineSpan) }) {
                                    LiveAreaErrorBanner(
                                        message = areaError,
                                        onRetry = viewModel::retryAreas,
                                        horizontalPadding = 0.dp,
                                    )
                                }
                            }
                            if (pageMode == LiveDiscoveryMode.Area) {
                                if (displayAreas.isNotEmpty()) {
                                    item(key = "live_area_strip", span = { GridItemSpan(maxLineSpan) }) {
                                        LiveAreaStrip(
                                            areas = displayAreas,
                                            selectedArea = pageState.selectedArea,
                                            onSelect = { viewModel.selectArea(it) },
                                            horizontalPadding = 0.dp,
                                        )
                                    }
                                }
                                val selectedArea = pageState.selectedArea
                                if (selectedArea != null && selectedArea.children.isNotEmpty()) {
                                    item(
                                        key = "live_child_areas_${selectedArea.id}",
                                        span = { GridItemSpan(maxLineSpan) },
                                    ) {
                                        LiveChildAreaRow(
                                            children = selectedArea.children,
                                            selected = pageState.selectedChild,
                                            onAll = { viewModel.selectArea(selectedArea) },
                                            onSelect = { viewModel.selectArea(selectedArea, it) },
                                            horizontalPadding = 0.dp,
                                        )
                                    }
                                }
                            }
                            items(items = pageState.cards, key = { it.roomId }) { room ->
                                LiveRoomCardItem(
                                    room = room,
                                    onClick = { navigator.navigate(LiveRoom(room.roomId)) },
                                )
                            }
                            if (pageState.error != null && !pageState.loadingMore) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = "加载更多失败：${pageState.error}",
                                            style = TextStyles.footnote,
                                            color = ExtendedTheme.colors.warning,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        GlassButton(text = "重试", onClick = viewModel::loadMore, prominent = false)
                                    }
                                }
                            }
                            if (pageState.refreshError != null && !pageState.refreshing) {
                                item(key = "live_refresh_error", span = { GridItemSpan(maxLineSpan) }) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = "刷新失败：${pageState.refreshError}",
                                            style = TextStyles.footnote,
                                            color = ExtendedTheme.colors.warning,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        GlassButton(text = "重试", onClick = viewModel::refresh, prominent = false)
                                    }
                                }
                            }
                            if (pageState.loadingMore) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = ExtendedTheme.colors.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            PullRefreshIndicator(
                refreshing = topRefreshing,
                state = pullRefreshState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topPadding + 8.dp),
                backgroundColor = ExtendedTheme.colors.card,
                contentColor = ExtendedTheme.colors.accent,
            )
            if (bottomPullProgress > 0f || bottomRefreshing) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 16.dp, end = 16.dp, bottom = bottomPadding + 12.dp)
                        .clip(Corners.full)
                        .background(ExtendedTheme.colors.card)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("live_pull_refresh_hint"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (bottomRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = ExtendedTheme.colors.accent,
                            strokeWidth = 2.dp,
                        )
                    }
                    Text(
                        text = when {
                            bottomRefreshing -> "正在刷新"
                            bottomPullReady -> "松开刷新"
                            else -> "继续上拉刷新"
                        },
                        style = TextStyles.footnote,
                        color = if (bottomRefreshing || bottomPullReady) {
                            ExtendedTheme.colors.accent
                        } else {
                            ExtendedTheme.colors.textSecondary
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveAreaErrorBanner(
    message: String?,
    onRetry: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    if (message == null) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "分区加载失败：$message",
            style = TextStyles.footnote,
            color = ExtendedTheme.colors.warning,
            modifier = Modifier.weight(1f),
        )
        GlassTextButton(text = "重试", onClick = onRetry)
    }
}

@Composable
private fun LiveAreaStrip(
    areas: List<LiveArea>,
    selectedArea: LiveArea?,
    onSelect: (LiveArea) -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    if (areas.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = horizontalPadding, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        areas.forEach { area ->
            GlassChip(
                text = area.name,
                selected = selectedArea?.id == area.id,
                onClick = { onSelect(area) },
                modifier = Modifier.testTag("live_area_${area.id}"),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun LiveChildAreaRow(
    children: List<LiveArea>,
    selected: LiveArea?,
    onAll: () -> Unit,
    onSelect: (LiveArea) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val filtered = remember(children) {
        children.filterNot { child ->
            child.id == 0L || child.name == "全部" || child.name.startsWith("全部")
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassChip(text = "全部", selected = selected == null, onClick = onAll)
        filtered.forEach { child ->
            GlassChip(text = child.name, selected = selected?.id == child.id, onClick = { onSelect(child) })
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
internal fun LiveRoomCardItem(
    room: LiveRoomCard,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.md),
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(Corners.sm)
                .background(colors.inset),
        ) {
            if (!room.cover.isNullOrBlank()) {
                AsyncImage(
                    model = room.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val overlayText = room.watchedText?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                if (raw.contains("看过") || raw.contains("在线") || raw.contains("人气")) raw else "${raw}人看过"
            }
                ?: room.online?.let { "${formatLiveCount(it)}人气" }
            if (overlayText != null && room.liveStatus != 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(Corners.xs)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = overlayText,
                        style = TextStyles.footnote,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
            if (room.liveStatus == 0) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("未开播", style = TextStyles.label, color = Color.White)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = room.title,
            style = TextStyles.videoTitle,
            color = colors.text,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            room.uname.takeIf { it.isNotBlank() },
            room.areaName?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
internal fun LiveMessageState(
    message: String,
    actionText: String,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message, style = TextStyles.body, color = ExtendedTheme.colors.text)
        Spacer(Modifier.height(16.dp))
        GlassButton(text = actionText, onClick = onAction)
    }
}

private fun formatLiveCount(count: Long): String = when {
    count >= 100_000_000L -> "${formatOneDecimal(count / 100_000_000.0)}亿"
    count >= 10_000L -> "${formatOneDecimal(count / 10_000.0)}万"
    else -> count.toString()
}

private fun formatOneDecimal(value: Double): String {
    val scaled = kotlin.math.floor(value * 10.0 + 0.5).toLong()
    return if (scaled % 10L == 0L) (scaled / 10L).toString() else "${scaled / 10L}.${scaled % 10L}"
}

private val LiveDiscoveryPullRefreshThreshold = 72.dp
private const val LiveDiscoveryPullOverscrollCap = 1.5f

internal val LiveDiscoveryUiState.canStartRefresh: Boolean
    get() = !loading && !refreshing && !loadingMore

internal val LiveDiscoveryUiState.canLoadNextPage: Boolean
    get() = canStartRefresh && hasMore

internal class LiveDiscoveryPullUpState(thresholdPx: Float) {
    private val threshold = thresholdPx.also { require(it > 0f) { "Pull threshold must be positive" } }

    var pullDistance: Float = 0f
        private set

    val isPulling: Boolean
        get() = pullDistance > 0f

    val isReady: Boolean
        get() = pullDistance >= threshold

    val progress: Float
        get() = (pullDistance / threshold).coerceIn(0f, 1f)

    fun pull(upwardDelta: Float) {
        if (!upwardDelta.isFinite() || upwardDelta <= 0f) return
        pullDistance = (pullDistance + upwardDelta).coerceAtMost(threshold * LiveDiscoveryPullOverscrollCap)
    }

    fun reset() {
        pullDistance = 0f
    }

    fun takeRelease(): Boolean {
        val shouldRefresh = isReady
        pullDistance = 0f
        return shouldRefresh
    }
}

internal val LiveDiscoveryUiState.canRefreshFromBottom: Boolean
    get() = canStartRefresh && !hasMore

internal val LiveDiscoveryUiState.canPrefetch: Boolean
    get() = canLoadNextPage && error == null && cards.isNotEmpty()
