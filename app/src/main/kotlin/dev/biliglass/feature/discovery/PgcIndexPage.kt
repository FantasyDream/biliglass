package dev.biliglass.feature.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryRepository
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.discovery.PgcCondition
import dev.biliglass.data.discovery.PgcConditionOption
import dev.biliglass.data.discovery.PgcIndexQuery
import dev.biliglass.data.discovery.PgcItem
import dev.biliglass.data.discovery.PgcKind
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.watch.WatchProgress
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassAnchoredPopover
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassToolAction
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalTextScale
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.feed.FeedAnchorStore
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.PgcTimeline
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale

/** Keeps embedded PGC channels' pages and filter condition alive across Home navigation. */
internal class HomePgcViewModel(
    private val kind: PgcKind,
    private val repository: DiscoveryRepository,
) : ViewModel() {
    private val pagedByState = mutableMapOf<String, DiscoveryPagedState<PgcItem>>()
    private var conditionJob: Job? = null
    var condition by mutableStateOf<PgcCondition?>(null)
        private set
    var conditionError by mutableStateOf<String?>(null)
        private set

    fun pagedFor(stateKey: String, query: PgcIndexQuery): DiscoveryPagedState<PgcItem> =
        pagedByState.getOrPut(stateKey) {
            DiscoveryPagedState(viewModelScope, pageSize = 21, keyOf = { it.occurrenceId }) { page, limit ->
                repository.pgcIndex(kind = kind, query = query, page = page, pageSize = limit)
            }
        }

    fun ensureCondition() {
        if (condition != null || conditionError != null || conditionJob?.isActive == true) return
        loadCondition()
    }

    fun retryCondition() {
        conditionJob?.cancel()
        conditionError = null
        loadCondition()
    }

    private fun loadCondition() {
        conditionJob = viewModelScope.launch {
            when (val result = repository.pgcCondition(kind)) {
                is ApiResult.Failure -> conditionError = result.error.message
                is ApiResult.Success -> {
                    condition = result.value
                    conditionError = null
                }
            }
        }
    }
}

@Composable
fun PgcIndexPage(
    kind: PgcKind,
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
        PgcIndexContent(
            kind = kind,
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
        modifier = modifier.fillMaxSize().testTag("pgc_index_${kind.name.lowercase()}"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("${kind.label}索引") },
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
        PgcIndexContent(
            kind = kind,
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

@OptIn(ExperimentalMaterialApi::class)
@Composable
private fun PgcIndexContent(
    kind: PgcKind,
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
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val repository = rememberDiscoveryRepository()
    val factory = remember(kind, repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HomePgcViewModel(kind, repository) as T
        }
    }
    val pgcViewModel: HomePgcViewModel = viewModel(
        key = "home_pgc_${kind.name}",
        factory = factory,
    )
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val largeText = LocalTextScale.current > 1.3f

    val condition = pgcViewModel.condition
    val conditionError = pgcViewModel.conditionError
    var query by rememberSaveable(kind.name, stateSaver = PgcQuerySaver) { mutableStateOf(PgcIndexQuery()) }
    var showConditionDialog by remember { mutableStateOf(false) }

    LaunchedEffect(kind, pgcViewModel) { pgcViewModel.ensureCondition() }
    LaunchedEffect(kind, condition) {
        val firstOrder = condition?.orders?.firstOrNull() ?: return@LaunchedEffect
        if (query.orderField == PgcIndexQuery().orderField) {
            query = query.copy(orderField = firstOrder.field, sort = firstOrder.sort)
        }
    }

    val sortOptions = condition?.orders?.takeIf { it.isNotEmpty() } ?: defaultPgcOrders(kind)
    val paramsKey = query.params.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
    val stateKey = "${kind.seasonType}:${query.orderField}:${query.sort}:$paramsKey"
    val paged = pgcViewModel.pagedFor(stateKey, query)
    val state by paged.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    var restored by remember(paged) { mutableStateOf(false) }
    val activeParams = query.params.count { it.value.isNotBlank() && it.value != "-1" }
    val conditionSettled = condition != null || conditionError != null
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val progressOwner = remember(sessions) {
        sessions[AccountRole.History]?.accountId?.let { "user:$it" } ?: "anon"
    }
    val watchProgress by remember(progressOwner) {
        app.watchProgressStore.observeRecent(progressOwner)
    }.collectAsStateWithLifecycle(initialValue = emptyList<WatchProgress>())
    val continueEntries = remember(watchProgress, state.items) {
        val bySeason = state.items.associateBy { it.seasonId }
        watchProgress.mapNotNull { progress ->
            val parts = progress.contentId.split(':')
            if (parts.firstOrNull() != "pgc") return@mapNotNull null
            val seasonId = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
            val item = bySeason[seasonId] ?: return@mapNotNull null
            PgcContinueEntry(item = item, positionMs = progress.positionMs, durationMs = progress.durationMs)
        }.distinctBy { it.item.seasonId }
    }
    var cinemaContinueIndex by rememberSaveable(kind.name) { mutableStateOf(0) }
    val hasContinueSection = continueEntries.isNotEmpty()
    val headerCount = if (hasContinueSection) 2 else 1

    LaunchedEffect(paged, conditionSettled) {
        if (conditionSettled) paged.start()
    }
    LaunchedEffect(refreshSignal) {
        if (refreshSignal) {
            paged.refresh()
            onRefreshHandled()
        }
    }
    LaunchedEffect(reselectSignal) {
        if (reselectSignal > 0) {
            gridState.scrollToItem(0)
            onReselectHandled()
        }
    }
    LaunchedEffect(paged, state.items.isNotEmpty(), restored) {
        if (restored || state.items.isEmpty()) return@LaunchedEffect
        val target = anchorStore?.let {
            resolveDiscoveryAnchor(state.items.map { item -> item.occurrenceId }, it.index, it.id, it.offset)
        }
        if (target != null) {
            gridState.scrollToItem(target.index + headerCount, target.offset)
        }
        restored = true
        if (anchorStore != null) anchorStore.restored = true
    }
    LaunchedEffect(paged, state.items.size, restored) {
        if (anchorStore == null) return@LaunchedEffect
        snapshotFlow {
            Triple(
                gridState.firstVisibleItemIndex,
                gridState.firstVisibleItemScrollOffset,
                gridState.isScrollInProgress,
            )
        }.distinctUntilChanged().collect { (index, offset, scrolling) ->
            if (!scrolling && restored && state.items.isNotEmpty()) {
                val clamped = (index - headerCount).coerceIn(0, state.items.lastIndex)
                anchorStore.index = clamped
                anchorStore.id = state.items[clamped].occurrenceId
                anchorStore.offset = if (index < headerCount) 0 else offset
                onAnchorChanged?.invoke(clamped, anchorStore.id, anchorStore.offset)
            }
        }
    }
    LaunchedEffect(paged, state.items.size, state.hasMore, state.appending, state.refreshing) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && state.items.isNotEmpty() && last >= headerCount + state.items.size - 6) {
                    paged.loadNext()
                }
            }
    }

    val refreshState = rememberPullRefreshState(
        refreshing = state.refreshing,
        onRefresh = { paged.refresh() },
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .pullRefresh(refreshState),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columns = when {
                maxWidth < 320.dp -> 2
                maxWidth >= 720.dp -> 5
                maxWidth >= 600.dp -> 4
                largeText -> 2
                else -> 3
            }
            val cinemaEntry = if (kind == PgcKind.Cinema && hasContinueSection) {
                continueEntries[cinemaContinueIndex % continueEntries.size]
            } else {
                null
            }
            val cinemaPosition = if (cinemaEntry != null) {
                (cinemaContinueIndex % continueEntries.size) + 1
            } else {
                0
            }
            when {
                state.initialLoading && state.items.isEmpty() -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = scaffoldPadding.calculateTopPadding(),
                            bottom = scaffoldPadding.calculateBottomPadding(),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
                state.initialError != null && state.items.isEmpty() -> DiscoveryStateBox(
                    message = state.initialError?.message ?: "加载失败",
                    top = scaffoldPadding.calculateTopPadding() + 16.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                ) {
                    GlassButton(text = "重试", onClick = paged::retryInitial)
                }
                state.items.isEmpty() -> DiscoveryStateBox(
                    message = if (state.hasMore) "当前内容已被过滤" else "暂无${kind.label}内容",
                    top = scaffoldPadding.calculateTopPadding() + 16.dp,
                    bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                ) {
                    if (state.hasMore) {
                        GlassButton(text = "继续加载", onClick = paged::retryAppend)
                    } else {
                        GlassButton(text = "刷新", prominent = false, onClick = paged::refresh)
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().pageScroll(gridState).testTag("pgc_grid_${kind.name.lowercase()}"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = scaffoldPadding.calculateTopPadding() + 4.dp,
                        bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(
                        key = "pgc_tools",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "pgc_tools",
                    ) {
                        PgcToolsHeader(
                            kind = kind,
                            sortOptions = sortOptions,
                            currentField = query.orderField,
                            onSortSelected = { option ->
                                query = query.copy(orderField = option.field, sort = option.sort)
                            },
                            activeFilterCount = activeParams,
                            filterExpanded = showConditionDialog,
                            onToggleFilter = { showConditionDialog = !showConditionDialog },
                            onDismissFilter = { showConditionDialog = false },
                            condition = condition,
                            conditionError = conditionError,
                            onRetryCondition = { pgcViewModel.retryCondition() },
                            currentParams = query.params,
                            onApplyFilter = { params -> query = query.copy(params = params) },
                            onTimeline = { navigator.navigate(PgcTimeline("bangumi")) },
                            onBack = onBack,
                        )
                    }
                    if (kind == PgcKind.Bangumi && hasContinueSection) {
                        val firstEntry = continueEntries.first()
                        item(
                            key = "pgc_bangumi_continue_bar",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "pgc_continue_bar",
                        ) {
                            PgcCompactContinueBar(
                                entry = firstEntry,
                                subtitle = "${firstEntry.episodeLabel.replace("看到", "续看")} · ${firstEntry.clockLabel}",
                                actionLabel = "继续追番 ›",
                                actionIcon = null,
                                rowTag = "pgc_bangumi_continue",
                                actionTag = "pgc_bangumi_continue_action",
                                onOpen = {
                                    navigator.navigate(
                                        BangumiDetail(epId = firstEntry.item.epId, seasonId = firstEntry.item.seasonId),
                                    )
                                },
                                onAction = {
                                    navigator.navigate(
                                        BangumiDetail(epId = firstEntry.item.epId, seasonId = firstEntry.item.seasonId),
                                    )
                                },
                            )
                        }
                    }
                    if (kind == PgcKind.Cinema && cinemaEntry != null) {
                        item(
                            key = "pgc_cinema_continue_card",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "pgc_continue_bar",
                        ) {
                            PgcCompactContinueBar(
                                entry = cinemaEntry,
                                subtitle = "继续观看 · ${cinemaEntry.clockLabel}",
                                actionLabel = "换一部 $cinemaPosition/${continueEntries.size}",
                                actionIcon = BiliIcons.Refresh,
                                rowTag = "pgc_cinema_continue",
                                actionTag = "pgc_cinema_change",
                                onOpen = {
                                    navigator.navigate(
                                        BangumiDetail(epId = cinemaEntry.item.epId, seasonId = cinemaEntry.item.seasonId),
                                    )
                                },
                                onAction = {
                                    cinemaContinueIndex = (cinemaContinueIndex + 1) % continueEntries.size
                                },
                            )
                        }
                    }
                    items(
                        items = state.items,
                        key = { it.occurrenceId },
                        contentType = { "pgc_card" },
                    ) { item ->
                        PgcPosterCard(
                            item = item,
                            onClick = { navigator.navigate(BangumiDetail(epId = item.epId, seasonId = item.seasonId)) },
                        )
                    }
                    item(
                        key = "pgc_footer",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "footer",
                    ) {
                        DiscoveryFooter(state = state, onRetryAppend = paged::retryAppend)
                    }
                }
            }
        }
        PullRefreshIndicator(
            refreshing = state.refreshing,
            state = refreshState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = scaffoldPadding.calculateTopPadding() + 8.dp),
            backgroundColor = colors.card,
            contentColor = colors.accent,
        )
    }

}

private data class PgcContinueEntry(
    val item: PgcItem,
    val positionMs: Long,
    val durationMs: Long,
) {
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    val episodeLabel: String
        get() {
            val show = item.indexShow.orEmpty()
            val number = Regex("(?:更新至|全)\\s*第?\\s*(\\d+)\\s*话").find(show)?.groupValues?.getOrNull(1)
            return when {
                number != null -> "看到第 $number 话"
                durationMs > 0L -> "看到 ${(fraction * 100f).roundToInt()}%"
                else -> "看到上次进度"
            }
        }

    val clockLabel: String get() = formatWatchClock(positionMs)
}

private fun formatWatchClock(positionMs: Long): String {
    val totalSeconds = (positionMs / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
}

@Composable
private fun PgcToolsHeader(
    kind: PgcKind,
    sortOptions: List<PgcConditionOption>,
    currentField: String,
    onSortSelected: (PgcConditionOption) -> Unit,
    activeFilterCount: Int,
    filterExpanded: Boolean,
    onToggleFilter: () -> Unit,
    onDismissFilter: () -> Unit,
    condition: PgcCondition?,
    conditionError: String?,
    onRetryCondition: () -> Unit,
    currentParams: Map<String, String>,
    onApplyFilter: (Map<String, String>) -> Unit,
    onTimeline: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val colors = ExtendedTheme.colors
    val currentSort = sortOptions.firstOrNull { it.field == currentField } ?: sortOptions.firstOrNull()
    var sortExpanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (onBack != null) {
                GlassToolAction(
                    text = "返回",
                    onClick = onBack,
                )
            }
            if (kind == PgcKind.Bangumi) {
                GlassToolAction(
                    text = "番剧时间表",
                    leadingIcon = BiliIcons.Calendar,
                    selected = true,
                    onClick = onTimeline,
                    modifier = Modifier.testTag("pgc_timeline_entry"),
                )
            } else {
                Text(
                    text = "影视片库",
                    style = TextStyles.bodyCompact.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            if (currentSort != null) {
                Box {
                    GlassToolAction(
                        text = currentSort.label,
                        trailingIcon = BiliIcons.ChevronDown,
                        selected = sortExpanded,
                        onClick = { sortExpanded = !sortExpanded },
                        modifier = Modifier.testTag("pgc_sort_entry"),
                    )
                    GlassDropdownMenu(
                        expanded = sortExpanded,
                        onDismissRequest = { sortExpanded = false },
                        offset = androidx.compose.ui.unit.DpOffset(0.dp, 38.dp),
                    ) {
                        sortOptions.forEach { option ->
                            GlassDropdownItem(
                                text = option.label,
                                onClick = {
                                    onSortSelected(option)
                                    sortExpanded = false
                                },
                                selected = option.field == currentField,
                            )
                        }
                    }
                }
            }
            Box {
                GlassToolAction(
                    text = if (activeFilterCount > 0) "筛选($activeFilterCount)" else "筛选",
                    leadingIcon = BiliIcons.Filter,
                    selected = filterExpanded || activeFilterCount > 0,
                    onClick = onToggleFilter,
                    modifier = Modifier.testTag("pgc_filter_entry"),
                )
                PgcFilterPopover(
                    expanded = filterExpanded,
                    condition = condition,
                    conditionError = conditionError,
                    onRetryCondition = onRetryCondition,
                    currentParams = currentParams,
                    onApply = onApplyFilter,
                    onDismiss = onDismissFilter,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.divider),
        )
    }
}

@Composable
private fun PgcFilterPopover(
    expanded: Boolean,
    condition: PgcCondition?,
    conditionError: String?,
    onRetryCondition: () -> Unit,
    currentParams: Map<String, String>,
    onApply: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentParams, expanded) { mutableStateOf(currentParams) }
    GlassAnchoredPopover(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = androidx.compose.ui.unit.DpOffset(0.dp, 38.dp),
        minWidth = 248.dp,
        maxWidth = 312.dp,
        maxHeight = 420.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (condition == null) {
                    if (conditionError != null) {
                        Text(
                            text = conditionError,
                            style = TextStyles.caption,
                            color = ExtendedTheme.colors.textSecondary,
                        )
                        GlassButton(text = "重试", prominent = false, onClick = onRetryCondition)
                    } else {
                        Text(
                            text = "暂无可用筛选条件",
                            style = TextStyles.bodyCompact,
                            color = ExtendedTheme.colors.textSecondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else if (condition.groups.isEmpty()) {
                    Text(
                        text = "暂无可用筛选条件",
                        style = TextStyles.bodyCompact,
                        color = ExtendedTheme.colors.textSecondary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    condition.groups.forEach { group ->
                        val selectedValue = draft[group.field] ?: group.options.first().keyword
                        Text(
                            text = group.label,
                            style = TextStyles.footnote.copy(fontWeight = FontWeight.SemiBold),
                            color = ExtendedTheme.colors.textSecondary,
                        )
                        androidx.compose.foundation.layout.FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            group.options.forEach { option ->
                                GlassChip(
                                    text = option.label,
                                    selected = option.keyword == selectedValue,
                                    onClick = { draft = draft + (group.field to option.keyword) },
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassButton(
                    text = "重置",
                    prominent = false,
                    onClick = {
                        draft = emptyMap()
                        onApply(emptyMap())
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                )
                GlassButton(
                    text = "应用",
                    onClick = {
                        onApply(draft)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PgcCompactContinueBar(
    entry: PgcContinueEntry,
    subtitle: String,
    actionLabel: String,
    actionIcon: androidx.compose.ui.graphics.vector.ImageVector?,
    rowTag: String,
    actionTag: String,
    onOpen: () -> Unit,
    onAction: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clip(Corners.sm)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.sm),
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(vertical = 2.dp)
            .testTag(rowTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(68.dp)
                .height(42.dp)
                .clip(Corners.sm)
                .background(Brush.linearGradient(listOf(colors.card, colors.divider))),
        ) {
            if (!entry.item.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(entry.item.coverUrl)
                        .crossfade(false)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = entry.item.title,
                style = TextStyles.nameCompact.copy(fontWeight = FontWeight.SemiBold),
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PgcProgressBar(fraction = entry.fraction)
        }
        Row(
            modifier = Modifier
                .clip(Corners.sm)
                .clickable(role = Role.Button, onClick = onAction)
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag(actionTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (actionIcon != null) {
                Icon(
                    imageVector = actionIcon,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = actionLabel,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PgcBangumiResumeCard(
    entry: PgcContinueEntry,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val interaction = remember { MutableInteractionSource() }
    val shape = SmoothCornerShape(15.dp)
    Row(
        modifier = Modifier
            .width(186.dp)
            .pressScale(interaction)
            .hyperOsControlSurface(shape = shape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(shape),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(46.dp)
                .aspectRatio(3f / 4f)
                .clip(Corners.sm)
                .background(Brush.linearGradient(listOf(colors.card, colors.divider))),
        ) {
            if (!entry.item.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(entry.item.coverUrl)
                        .crossfade(false)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.item.title,
                style = TextStyles.nameCompact.copy(fontWeight = FontWeight.Bold),
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = entry.episodeLabel,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            PgcProgressBar(fraction = entry.fraction)
        }
    }
}

@Composable
private fun PgcCinemaContinueCard(
    entry: PgcContinueEntry,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(155.dp)
            .pressScale(interaction)
            .clip(Corners.lg)
            .background(Brush.linearGradient(listOf(Color(0xFF1E2637), Color(0xFF11141C))))
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.lg),
                role = Role.Button,
                onClick = onOpen,
            )
            .testTag("pgc_cinema_continue"),
    ) {
        if (!entry.item.coverUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(entry.item.coverUrl)
                    .crossfade(false)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xE6131928),
                            Color(0xB3181313),
                            Color(0x66131928),
                        ),
                    ),
                ),
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.item.title,
                    style = TextStyles.title.copy(
                        fontSize = 22.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "看到 ${entry.clockLabel}",
                    style = TextStyles.footnote,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 1,
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .width(145.dp)
                        .height(3.dp)
                        .clip(Corners.full)
                        .background(Color.White.copy(alpha = 0.35f)),
                ) {
                    val clamped = entry.fraction.coerceIn(0f, 1f)
                    if (clamped > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(clamped)
                                .fillMaxHeight()
                                .background(Color.White),
                        )
                    }
                }
            }
            Spacer(Modifier.width(16.dp))
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f))
                    .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = BiliIcons.PlayArrow,
                    contentDescription = "继续播放",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun PgcProgressBar(
    fraction: Float,
    height: Dp = 3.dp,
    trackColor: Color = ExtendedTheme.colors.divider,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(Corners.full)
            .background(trackColor),
    ) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .background(colors.accent),
            )
        }
    }
}

@Composable
private fun PgcPosterCard(
    item: PgcItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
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
                .aspectRatio(3f / 4f)
                .clip(Corners.md)
                .background(
                    Brush.linearGradient(
                        listOf(colors.card, colors.chip),
                    ),
                ),
        ) {
            if (!item.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(item.coverUrl)
                        .crossfade(false)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = BiliIcons.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            val badge = item.badge?.takeIf { it.isNotBlank() }
            if (badge != null) {
                DiscoveryMediaBadge(
                    text = badge,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                )
            }
            val score = item.score?.takeIf { it.isNotBlank() }
            if (score != null) {
                DiscoveryMediaBadge(
                    text = score,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = TextStyles.videoTitle,
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val status = item.indexShow ?: item.orderLabel
        if (!status.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = status,
                style = TextStyles.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val subtitle = item.subtitle
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PgcFilterDialog(
    kind: PgcKind,
    condition: PgcCondition?,
    conditionError: String?,
    onRetryCondition: () -> Unit,
    currentParams: Map<String, String>,
    onApply: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(currentParams) { mutableStateOf(currentParams) }
    GlassDialog(
        title = "${kind.label}筛选",
        onDismiss = onDismiss,
        actions = {
            GlassButton(
                text = "应用筛选",
                onClick = {
                    onApply(draft)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            )
            GlassButton(
                text = "清空筛选",
                prominent = false,
                onClick = {
                    draft = emptyMap()
                    onApply(emptyMap())
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
            )
        },
    ) {
        if (condition == null) {
            if (conditionError != null) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = conditionError,
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                    GlassButton(text = "重试", prominent = false, onClick = onRetryCondition)
                }
            } else {
                Text(
                    text = "暂无可用筛选条件",
                    style = TextStyles.bodyCompact,
                    color = ExtendedTheme.colors.textSecondary,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
        } else if (condition.groups.isEmpty()) {
            Text(
                text = "暂无可用筛选条件",
                style = TextStyles.bodyCompact,
                color = ExtendedTheme.colors.textSecondary,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                condition.groups.forEach { group ->
                    val selectedValue = draft[group.field] ?: group.options.first().keyword
                    Text(
                        text = group.label,
                        style = TextStyles.label,
                        color = ExtendedTheme.colors.text,
                    )
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        group.options.forEach { option ->
                            GlassChip(
                                text = option.label,
                                selected = option.keyword == selectedValue,
                                onClick = { draft = draft + (group.field to option.keyword) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun defaultPgcOrders(kind: PgcKind): List<PgcConditionOption> =
    if (kind == PgcKind.Bangumi) {
        listOf(
            PgcConditionOption("8", "综合排序"),
            PgcConditionOption("3", "最多追番"),
            PgcConditionOption("2", "最多播放"),
            PgcConditionOption("0", "最近更新"),
            PgcConditionOption("4", "最高评分"),
        )
    } else {
        listOf(
            PgcConditionOption("8", "综合排序"),
            PgcConditionOption("2", "最多播放"),
            PgcConditionOption("0", "最近更新"),
            PgcConditionOption("4", "最高评分"),
        )
    }

private val PgcQuerySaver: Saver<PgcIndexQuery, String> = Saver(
    save = { encodePgcIndexQuery(it) },
    restore = { decodePgcIndexQuery(it) },
)

internal fun encodePgcIndexQuery(query: PgcIndexQuery): String = buildString {
    append(query.orderField)
    append('\u001F')
    append(query.sort)
    query.params.entries.sortedBy { it.key }.forEach { (key, value) ->
        append('\u001E')
        append(key)
        append('\u001D')
        append(value)
    }
}

internal fun decodePgcIndexQuery(raw: String): PgcIndexQuery {
    val parts = raw.split('\u001F', limit = 2)
    val orderField = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "8"
    val tail = parts.getOrNull(1).orEmpty()
    val sort = tail.substringBefore('\u001E').takeIf { it.isNotBlank() } ?: "0"
    val params = tail.substringAfter('\u001E', "")
        .split('\u001E')
        .mapNotNull { entry ->
            val pair = entry.split('\u001D', limit = 2)
            if (pair.size == 2 && pair[0].isNotBlank()) pair[0] to pair[1] else null
        }
        .toMap()
    return PgcIndexQuery(orderField = orderField, sort = sort, params = params)
}
