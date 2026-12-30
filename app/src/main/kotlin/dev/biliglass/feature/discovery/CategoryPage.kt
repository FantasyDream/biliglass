package dev.biliglass.feature.discovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryCategories
import dev.biliglass.data.discovery.DiscoveryCategory
import dev.biliglass.data.discovery.DiscoveryRepository
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassAnchoredPopover
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassPopoverItem
import dev.biliglass.designsystem.components.GlassToolAction
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.feed.FeedAnchorStore
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.feature.search.canPersistBlockOwner
import dev.biliglass.feature.search.canPersistNotInterested
import dev.biliglass.feature.search.routeFeedItem
import dev.biliglass.navigation.Esports
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps each embedded category channel's pages alive while Home leaves composition. */
internal class HomeCategoryViewModel(
    private val repository: DiscoveryRepository,
) : ViewModel() {
    private val pagedByCategory = mutableMapOf<String, DiscoveryPagedState<FeedItem>>()

    fun pagedFor(category: DiscoveryCategory): DiscoveryPagedState<FeedItem> =
        pagedByCategory.getOrPut(category.key) {
            DiscoveryPagedState(viewModelScope, pageSize = 15, keyOf = { it.occurrenceId }) { page, limit ->
                repository.category(category = category, page = page, pageSize = limit)
            }
        }
}

@Composable
fun CategoryPage(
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
        CategoryContent(
            modifier = modifier.fillMaxSize(),
            scaffoldPadding = scaffoldPadding,
            refreshSignal = refreshSignal,
            onRefreshHandled = onRefreshHandled,
            reselectSignal = reselectSignal,
            onReselectHandled = onReselectHandled,
            anchorStore = anchorStore,
            onAnchorChanged = onAnchorChanged,
        )
        return
    }
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("category_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("分区") },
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
        CategoryContent(
            modifier = Modifier.fillMaxSize(),
            scaffoldPadding = padding,
            refreshSignal = refreshSignal,
            onRefreshHandled = onRefreshHandled,
            reselectSignal = reselectSignal,
            onReselectHandled = onReselectHandled,
            anchorStore = anchorStore,
            onAnchorChanged = onAnchorChanged,
        )
    }
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
private fun CategoryContent(
    modifier: Modifier,
    scaffoldPadding: PaddingValues,
    refreshSignal: Boolean,
    onRefreshHandled: () -> Unit,
    reselectSignal: Int,
    onReselectHandled: () -> Unit,
    anchorStore: FeedAnchorStore?,
    onAnchorChanged: ((Int, String?, Int) -> Unit)?,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val repository = rememberDiscoveryRepository()
    val factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HomeCategoryViewModel(repository) as T
        }
    }
    val categoryViewModel: HomeCategoryViewModel = viewModel(
        key = "home_category_paged",
        factory = factory,
    )
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val navigator = LocalNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors

    var selectedCategoryKey by rememberSaveable { mutableStateOf(DiscoveryCategories.first().key) }
    val selectedCategory = DiscoveryCategories.firstOrNull { it.key == selectedCategoryKey }
        ?: DiscoveryCategories.first()
    var showCategoryPanel by rememberSaveable { mutableStateOf(false) }
    var feedbackError by remember { mutableStateOf<String?>(null) }

    val homeState = dev.biliglass.feature.home.LocalHomeState.current
    val localAnchors = remember { mutableMapOf<String, FeedAnchorStore>() }
    val activeAnchor = localAnchors.getOrPut(selectedCategory.key) {
        if (selectedCategory.key == DiscoveryCategories.first().key && anchorStore != null) {
            anchorStore
        } else if (anchorStore != null) {
            homeState.anchorFor("category:${selectedCategory.key}")
        } else {
            FeedAnchorStore()
        }
    }
    val paged = categoryViewModel.pagedFor(selectedCategory)
    val state by paged.state.collectAsStateWithLifecycle()
    var dismissed by remember(paged) { mutableStateOf(emptySet<String>()) }
    val visibleItems = remember(state.items, dismissed) {
        if (dismissed.isEmpty()) state.items else state.items.filterNot { it.occurrenceId in dismissed }
    }
    val listState = rememberLazyListState()
    var restored by remember(paged) { mutableStateOf(false) }
    val headerCount = 1

    LaunchedEffect(paged) { paged.start() }
    LaunchedEffect(refreshSignal) {
        if (refreshSignal) {
            paged.refresh()
            onRefreshHandled()
        }
    }
    LaunchedEffect(reselectSignal) {
        if (reselectSignal > 0) {
            listState.scrollToItem(0)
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
        val target = resolveDiscoveryAnchor(visibleItems.map { it.occurrenceId }, activeAnchor.index, activeAnchor.id, activeAnchor.offset)
        if (activeAnchor.id == null && activeAnchor.index == 0 && activeAnchor.offset == 0) {
            listState.scrollToItem(0)
        } else {
            listState.scrollToItem(target.index + headerCount, target.offset)
        }
        restored = true
        activeAnchor.restored = true
    }
    LaunchedEffect(paged, visibleItems.size, restored) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.distinctUntilChanged().collect { (index, offset, scrolling) ->
            if (!scrolling && restored && visibleItems.isNotEmpty()) {
                val clamped = (index - headerCount).coerceIn(0, visibleItems.lastIndex)
                activeAnchor.index = clamped
                activeAnchor.id = if (index < headerCount) null else visibleItems[clamped].occurrenceId
                activeAnchor.offset = if (index < headerCount) 0 else offset
                if (selectedCategory.key == DiscoveryCategories.first().key) {
                    onAnchorChanged?.invoke(clamped, activeAnchor.id, activeAnchor.offset)
                }
            }
        }
    }
    LaunchedEffect(paged, visibleItems.size, state.hasMore, state.appending, state.refreshing) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && visibleItems.isNotEmpty() && last >= headerCount + visibleItems.size - 4) {
                    paged.loadNext()
                }
            }
    }

    fun submitFeedback(item: FeedItem, blockOwner: Boolean) {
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
        onRefresh = { paged.refresh() },
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .pullRefresh(refreshState),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().pageScroll(listState).testTag("category_list_${selectedCategory.key}"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = scaffoldPadding.calculateTopPadding() + 4.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "category_strip", contentType = "category_strip") {
                CategoryStrip(
                    selectedKey = selectedCategory.key,
                    allExpanded = showCategoryPanel,
                    onSelect = { selectedCategoryKey = it },
                    onToggleAll = { showCategoryPanel = !showCategoryPanel },
                    onDismissAll = { showCategoryPanel = false },
                    onEsports = { navigator.navigate(Esports) },
                )
            }
            when {
                state.initialLoading && visibleItems.isEmpty() -> item(key = "category_loading", contentType = "state") {
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                }
                state.initialError != null && visibleItems.isEmpty() -> item(key = "category_error", contentType = "state") {
                    CategoryStateItem(message = state.initialError?.message ?: "加载失败") {
                        GlassButton(text = "重试", onClick = paged::retryInitial)
                    }
                }
                visibleItems.isEmpty() -> item(key = "category_empty", contentType = "state") {
                    CategoryStateItem(message = if (state.hasMore) "当前内容已被过滤" else "暂无分区内容") {
                        if (state.hasMore) {
                            GlassButton(text = "继续加载", onClick = paged::retryAppend)
                        } else {
                            GlassButton(text = "刷新", prominent = false, onClick = paged::refresh)
                        }
                    }
                }
                else -> {
                    items(
                        items = visibleItems,
                        key = { it.occurrenceId },
                        contentType = { "category_row" },
                    ) { item ->
                        VideoRowCard(
                            item = item,
                            onClick = { routeFeedItem(navigator, item) },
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
                    item(key = "category_footer", contentType = "footer") {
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
        if (feedbackError != null) {
            Text(
                text = feedbackError ?: "",
                style = TextStyles.caption,
                color = colors.accent,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = scaffoldPadding.calculateBottomPadding() + 12.dp),
            )
        }
    }

    if (showCategoryPanel) {
        // Anchored popover is rendered inside CategoryStrip.
    }

}

@Composable
private fun CategoryStrip(
    selectedKey: String,
    allExpanded: Boolean,
    onSelect: (String) -> Unit,
    onToggleAll: () -> Unit,
    onDismissAll: () -> Unit,
    onEsports: () -> Unit,
) {
    // This strip is also composed off-screen while the pager preloads its neighbours.
    // Request visibility only on a user selection, or the parent pager can move to this page.
    val scope = rememberCoroutineScope()
    val requesters = remember { DiscoveryCategories.associate { it.key to BringIntoViewRequester() } }
    fun select(key: String) {
        onSelect(key)
        scope.launch { requesters.getValue(key).bringIntoView() }
    }
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DiscoveryCategories.forEach { category ->
                    val selected = category.key == selectedKey
                    Column(
                        modifier = Modifier
                            .height(40.dp)
                            .bringIntoViewRequester(requesters.getValue(category.key))
                            .selectable(selected = selected, role = Role.Tab) { select(category.key) }
                            .testTag("category_tab_${category.key}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = category.label,
                            style = TextStyles.bodyCompact.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.text else colors.textSecondary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .width(16.dp)
                                .height(2.dp)
                                .clip(Corners.full)
                                .background(if (selected) colors.text else Color.Transparent),
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    GlassToolAction(
                        text = "全部",
                        leadingIcon = BiliIcons.GridAll,
                        selected = allExpanded,
                        onClick = onToggleAll,
                        modifier = Modifier.testTag("category_all_entry"),
                    )
                    GlassAnchoredPopover(
                        expanded = allExpanded,
                        onDismissRequest = onDismissAll,
                        offset = androidx.compose.ui.unit.DpOffset(0.dp, 38.dp),
                        minWidth = 160.dp,
                        maxWidth = 220.dp,
                        maxHeight = 360.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .testTag("category_all_panel"),
                        ) {
                            DiscoveryCategories.forEachIndexed { index, category ->
                                GlassPopoverItem(
                                    text = category.label,
                                    selected = category.key == selectedKey,
                                    showDivider = index < DiscoveryCategories.lastIndex,
                                    onClick = {
                                        select(category.key)
                                        onDismissAll()
                                    },
                                    modifier = Modifier.testTag("category_panel_item_${category.key}"),
                                )
                            }
                        }
                    }
                }
                GlassToolAction(
                    text = "赛事",
                    leadingIcon = BiliIcons.Trophy,
                    onClick = onEsports,
                    modifier = Modifier.testTag("category_esports_entry"),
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
private fun CategoryStateItem(
    message: String,
    action: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp)
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = discoveryMessage(message),
            textAlign = TextAlign.Center,
            style = TextStyles.body,
            color = ExtendedTheme.colors.textSecondary,
        )
        action()
    }
}

@Composable
internal fun DiscoveryPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color = ExtendedTheme.colors.text,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .pressScale(interaction)
            .hyperOsControlSurface(shape = Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                androidx.compose.material.Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = textColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = TextStyles.label,
                color = textColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CategoryPickerDialog(
    selectedKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val selectedIndex = DiscoveryCategories.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (selectedIndex - 1).coerceAtLeast(0),
    )
    LaunchedEffect(selectedIndex) {
        listState.scrollToItem((selectedIndex - 1).coerceAtLeast(0))
    }
    GlassDialog(
        title = "全部分区",
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("category_all_panel"),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            items(DiscoveryCategories, key = { it.key }) { category ->
                val selected = category.key == selectedKey
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (selected) {
                                colors.text.copy(alpha = if (colors.isNightMode) 0.08f else 0.05f)
                            } else {
                                Color.Transparent
                            },
                        )
                        .clickable { onSelect(category.key) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("category_panel_item_${category.key}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = category.label,
                        style = TextStyles.bodyCompact,
                        color = if (selected) colors.accent else colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        Text(
                            text = "当前",
                            style = TextStyles.footnote,
                            color = colors.accent,
                        )
                    }
                }
            }
        }
    }
}
