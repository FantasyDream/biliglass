package dev.biliglass.feature.search

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import dev.biliglass.feature.shell.LocalWindowLayout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchScope
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.glass.TranslucentSurface
import dev.biliglass.designsystem.scaffold.ChromeStyle
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.LocalChromeStyle
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.scaffold.rememberScrollProgress
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.Motion
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.MemberSearch
import dev.biliglass.navigation.ScopedSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchPage(
    initialKeyword: String,
    modifier: Modifier = Modifier,
    initialType: SearchContentType? = null,
    initialOrder: SearchOrder? = null,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val factory = remember(app) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchViewModel(app) as T
        }
    }
    val viewModel: SearchViewModel = viewModel(key = "search_page", factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val searchTypes = SearchContentType.entries
    val pagerState = rememberPagerState(
        initialPage = searchTypes.indexOf(initialType ?: state.type).coerceAtLeast(0),
    ) { searchTypes.size }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = ExtendedTheme.colors
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val coroutineScope = rememberCoroutineScope()
    val resultsState = rememberLazyListState()
    val discoveryState = rememberLazyListState()
    val suggestionState = rememberLazyListState()
    val searchScroll = rememberPageScrollState()
    var inputFocused by remember { mutableStateOf(false) }
    var filterHeight by remember { mutableStateOf(48.dp) }
    val chromeFloating = LocalChromeStyle.current == ChromeStyle.Floating
    var lastObservedQuery by remember { mutableStateOf(state.submitted) }
    var exactHandled by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        initialType?.let(viewModel::setType)
        initialOrder?.let(viewModel::setOrder)
        viewModel.initialize(initialKeyword)
        if (initialKeyword.isBlank() && viewModel.state.value.query.isBlank()) {
            delay(120L)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(state.type) {
        val target = searchTypes.indexOf(state.type).coerceAtLeast(0)
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            runCatching { pagerState.scrollToPage(target) }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val type = searchTypes.getOrNull(page) ?: return@collect
            if (viewModel.state.value.type != type) {
                viewModel.setType(type)
            }
        }
    }
    LaunchedEffect(state.submitted) {
        if (state.submitted != lastObservedQuery) {
            lastObservedQuery = state.submitted
            runCatching { resultsState.scrollToItem(0) }
        }
    }
    LaunchedEffect(state.submitted, state.type) {
        val submitted = state.submitted
        if (submitted.isBlank()) {
            exactHandled = null
            return@LaunchedEffect
        }
        val key = "${state.type.wire}:$submitted"
        if (exactHandled == key) return@LaunchedEffect
        exactSearchDestination(submitted, state.type)?.let { destination ->
            exactHandled = key
            navigator.navigate(destination)
        }
    }
    LaunchedEffect(
        state.type,
        state.order,
        state.durationFilter,
        state.zoneFilter,
        state.pubTime,
        state.userOrder,
        state.userType,
        state.articleZone,
    ) {
        runCatching { resultsState.scrollToItem(0) }
    }

    fun hideKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun submitKeyword(word: String) {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) {
            viewModel.clear()
            focusRequester.requestFocus()
            keyboard?.show()
            return
        }
        val destination = exactSearchDestination(trimmed, viewModel.state.value.type)
        viewModel.submit(trimmed)
        if (destination != null) {
            exactHandled = "${viewModel.state.value.type.wire}:$trimmed"
            hideKeyboard()
            navigator.navigate(destination)
            return
        }
        hideKeyboard()
    }

    val useDock = LocalWindowLayout.current.showBottomBar && LocalWindowLayout.current.heightDp >= 480f
    val close: () -> Unit = {
        hideKeyboard()
        navigator.navigateUp()
    }
    val field: @Composable () -> Unit = {
        TranslucentSurface(
            shape = Corners.full,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = BiliIcons.Search,
                contentDescription = null,
                tint = colors.onSearchField,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = state.query,
                onValueChange = viewModel::updateQuery,
                singleLine = true,
                textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitKeyword(state.query) }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { inputFocused = it.isFocused }
                    .testTag("search_input"),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.query.isEmpty()) {
                            Text(
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                text = state.defaultWord?.let { "搜索：$it" } ?: "搜索视频、番剧、UP 主",
                                style = TextStyles.bodyCompact,
                                color = colors.onSearchField,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (state.query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                viewModel.clear()
                                focusRequester.requestFocus()
                                keyboard?.show()
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.Close,
                        contentDescription = "清空搜索",
                        tint = colors.searchField,
                        modifier = Modifier.size(18.dp).background(colors.textSecondary, Corners.full).padding(3.dp),
                    )
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        }
    }
    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("search_page"),
        backgroundColor = Color.Transparent,
        pageScroll = searchScroll,
        topBar = {
            if (!useDock) {
                GlassTopBar(
                    title = field,
                    navigationIcon = { GlassIconButton(BiliIcons.ArrowBack, "返回", close) },
                )
            }
        },
        bottomBar = {
            if (useDock) {
                SearchDock(onClose = close, field = field)
            }
        },
    ) { padding ->
        val bottomInset = padding.calculateBottomPadding()
        val contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            start = padding.calculateStartPadding(LocalLayoutDirection.current),
            end = padding.calculateEndPadding(LocalLayoutDirection.current),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .imePadding(),
        ) {
            val query = state.query.trim()
            when {
                query.isEmpty() && state.submitted.isEmpty() -> SearchDiscovery(
                    state = state,
                    listState = discoveryState,
                    bottomPadding = bottomInset,
                    onSubmit = ::submitKeyword,
                    onRemoveHistory = viewModel::removeHistory,
                    onClearHistory = viewModel::clearHistory,
                    onRotateHot = viewModel::rotateHot,
                    onRefreshRecommend = viewModel::rotateRecommend,
                    onScopeSearch = { scope -> navigator.navigate(ScopedSearch(scope.name)) },
                )
                query != state.submitted -> SearchSuggestions(
                    state = state,
                    listState = suggestionState,
                    query = query,
                    bottomPadding = bottomInset,
                    onSubmit = ::submitKeyword,
                    onFill = { suggestion ->
                        viewModel.updateQuery(suggestion)
                        focusRequester.requestFocus()
                    },
                )
                else -> {
                    val hasEnoughContent by remember(resultsState) {
                        derivedStateOf {
                            if (state.initialLoading || state.results.isEmpty()) return@derivedStateOf false
                            val info = resultsState.layoutInfo
                            val total = info.totalItemsCount
                            total > 0 && (info.visibleItemsInfo.size < total || resultsState.firstVisibleItemScrollOffset > 0)
                        }
                    }
                    var topReset by remember { mutableIntStateOf(0) }
                    LaunchedEffect(resultsState) {
                        snapshotFlow {
                            resultsState.firstVisibleItemIndex == 0 && resultsState.firstVisibleItemScrollOffset == 0
                        }.distinctUntilChanged().collect { atTop ->
                            if (atTop) topReset++
                        }
                    }
                    val hide = key(
                        state.submitted,
                        state.type,
                        state.results.isNotEmpty(),
                        state.order,
                        state.durationFilter,
                        state.zoneFilter,
                        state.pubTime,
                        state.userOrder,
                        state.userType,
                        state.articleZone,
                        topReset,
                    ) {
                        rememberScrollProgress(
                            away = 56.dp,
                            snapping = true,
                            toggle = false,
                            page = searchScroll,
                            enabled = {
                                !state.initialLoading &&
                                    state.results.isNotEmpty() &&
                                    !inputFocused &&
                                    state.query.trim() == state.submitted &&
                                    chromeFloating &&
                                    state.type.hasSecondaryFilters &&
                                    hasEnoughContent
                            },
                        )
                    }
                    val filterHidden by remember(hide) { derivedStateOf { hide.value >= 0.999f } }
                    val secondaryFilters: @Composable (Modifier) -> Unit = { filterModifier ->
                        SearchSecondaryFilters(
                            state = state,
                            onOrder = viewModel::setOrder,
                            onDuration = viewModel::setDuration,
                            onZone = viewModel::setZone,
                            onPubTime = viewModel::setPubTime,
                            onApplyVideoFilters = viewModel::applyVideoFilters,
                            onUserOrder = viewModel::setUserOrder,
                            onUserType = viewModel::setUserType,
                            onArticleZone = viewModel::setArticleZone,
                            onReset = viewModel::resetFilters,
                            modifier = filterModifier,
                        )
                    }
                    Column(modifier = Modifier.fillMaxSize().testTag("search_filters")) {
                        SearchTypeTabs(
                            state = state,
                            selectedType = searchTypes.getOrNull(
                                pagerState.currentPage.coerceIn(0, searchTypes.lastIndex),
                            ) ?: state.type,
                            onType = { type ->
                                val index = searchTypes.indexOf(type)
                                if (index >= 0) {
                                    coroutineScope.launch {
                                        runCatching { pagerState.animateScrollToPage(index) }
                                    }
                                }
                            },
                            compactFilterCount = if (filterHidden) state.activeFilterCount() else 0,
                            onCompactFilterClick = {
                                topReset++
                                coroutineScope.launch {
                                    runCatching { resultsState.animateScrollToItem(0) }
                                }
                            },
                        )
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            beyondViewportPageCount = 1,
                            key = { page -> searchTypes.getOrNull(page)?.wire ?: page },
                        ) { page ->
                            val pageType = searchTypes.getOrNull(page) ?: SearchContentType.Video
                            val pageSemantics = if (page == pagerState.currentPage) {
                                Modifier
                            } else {
                                Modifier.clearAndSetSemantics { }
                            }
                            Box(modifier = pageSemantics.fillMaxSize()) {
                                if (pageType != state.type) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(color = colors.accent)
                                    }
                                } else {
                                    when {
                                        state.initialLoading -> Column(
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            secondaryFilters(Modifier)
                                            Box(
                                                modifier = Modifier.fillMaxWidth().weight(1f),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                CircularProgressIndicator(color = colors.accent)
                                            }
                                        }
                                        state.initialError != null && state.results.isEmpty() -> Column(
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            secondaryFilters(Modifier)
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                Text(
                                                    text = state.initialError ?: "搜索失败",
                                                    style = TextStyles.body,
                                                    color = colors.text,
                                                )
                                                GlassButton(text = "重试", onClick = { viewModel.retryInitial() })
                                            }
                                        }
                                        state.results.isEmpty() -> Column(
                                            modifier = Modifier.fillMaxSize(),
                                        ) {
                                            secondaryFilters(Modifier)
                                            Column(
                                                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                val label = if (state.type == SearchContentType.Video) "视频" else state.type.label
                                                Text(
                                                    text = "没有找到与“${state.submitted}”相关的$label",
                                                    style = TextStyles.body,
                                                    color = colors.text,
                                                )
                                                Spacer(Modifier.height(8.dp))
                                                Text(
                                                    text = if (state.hasActiveFilters) "当前筛选条件下无结果" else "可以换个关键词再试",
                                                    style = TextStyles.caption,
                                                    color = colors.textSecondary,
                                                )
                                                if (state.hasActiveFilters) {
                                                    GlassButton(
                                                        text = "清空筛选",
                                                        onClick = { viewModel.resetFilters() },
                                                    )
                                                }
                                                GlassButton(
                                                    text = "编辑关键词",
                                                    prominent = false,
                                                    onClick = {
                                                        focusRequester.requestFocus()
                                                        keyboard?.show()
                                                    },
                                                )
                                            }
                                        }
                                        else -> Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                                            SearchResults(
                                                state = state,
                                                listState = resultsState,
                                                topPadding = if (state.type.hasSecondaryFilters) filterHeight else 0.dp,
                                                bottomPadding = bottomInset,
                                                modifier = Modifier.fillMaxSize(),
                                                onOpenVideo = { item -> routeFeedItem(navigator, item) },
                                                onLoadMore = viewModel::loadMore,
                                                onRetryAppend = viewModel::retryAppend,
                                                onNotInterested = { item ->
                                                    coroutineScope.launch {
                                                        if (storage.feedbackRepository.markNotInterested(item).isSuccess) {
                                                            viewModel.dismissResult(item.occurrenceId)
                                                        }
                                                    }
                                                },
                                                onBlockOwner = { item ->
                                                    coroutineScope.launch {
                                                        if (storage.feedbackRepository.blockOwner(item).isSuccess) {
                                                            viewModel.dismissResult(item.occurrenceId)
                                                        }
                                                    }
                                                },
                                                onSearchSpace = { item ->
                                                    item.ownerMid?.takeIf { it > 0L }?.let { mid ->
                                                        navigator.navigate(
                                                            MemberSearch(
                                                                mid = mid,
                                                                name = item.ownerName,
                                                                keyword = if (item.isUserResult) "" else state.submitted,
                                                            ),
                                                        )
                                                    }
                                                },
                                            )
                                            if (state.type.hasSecondaryFilters && !filterHidden) {
                                                val density = LocalDensity.current
                                                secondaryFilters(
                                                    Modifier
                                                        .align(Alignment.TopStart)
                                                        .onGloballyPositioned { coordinates ->
                                                            filterHeight = with(density) {
                                                                coordinates.size.height.toDp()
                                                            }
                                                        }
                                                        .graphicsLayer {
                                                            val hidden = hide.value
                                                            translationY = -hidden * filterHeight.toPx()
                                                            alpha = 1f - hidden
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
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchDiscovery(
    state: SearchUiState,
    listState: LazyListState,
    bottomPadding: Dp,
    onSubmit: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onRotateHot: () -> Unit,
    onRefreshRecommend: () -> Unit,
    onScopeSearch: (SearchScope) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var historyExpanded by rememberSaveable { mutableStateOf(false) }
    val visibleHistory = if (historyExpanded) state.history else state.history.take(MaxCollapsedHistory)
    val hasMoreHistory = state.history.size > MaxCollapsedHistory

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().pageScroll(listState).testTag("search_discovery"),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        if (!state.defaultWord.isNullOrBlank()) {
            item(key = "default_word") {
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "猜你想搜",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    SearchPillButton(
                        text = state.defaultWord,
                        onClick = { onSubmit(state.defaultWord) },
                        textStyle = TextStyles.bodyCompact,
                        modifier = Modifier.testTag("search_default_word"),
                    )
                }
            }
        }
        item(key = "hot_header") {
            SectionHeader(
                title = "大家都在搜",
                action = "换一换",
                onAction = onRotateHot,
            )
        }
        if (state.hotError != null && state.hotWords.isNotEmpty()) {
            item(key = "hot_fallback_hint") {
                Text(
                    text = "热搜暂时不可用，已展示推荐词",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (state.hotLoading && state.visibleHot.isEmpty()) {
            item(key = "hot_loading") {
                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent,
                    )
                }
            }
        } else if (state.visibleHot.isEmpty()) {
            item(key = "hot_empty") {
                Text(
                    text = state.hotError?.let { "热搜暂时不可用，直接输入关键词即可搜索" }
                        ?: "暂无热搜，直接输入关键词即可搜索",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        } else {
            itemsIndexed(
                items = state.visibleHot.chunked(2),
                key = { index, row -> "hot_row:$index:${row.joinToString("|")}" },
            ) { rowIndex, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEachIndexed { column, word ->
                        val rank = rowIndex * 2 + column + 1
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "搜索 $word",
                                    onClick = { onSubmit(word) },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$rank",
                                style = TextStyles.caption.copy(
                                    fontWeight = if (rank <= 3) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (rank <= 3) colors.text else colors.textDisabled,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = word,
                                style = TextStyles.bodyCompact,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (state.history.isNotEmpty()) {
            item(key = "history_divider") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .height(0.5.dp)
                        .background(colors.divider),
                )
            }
            item(key = "history_header") {
                SectionHeader(
                    title = "搜索历史",
                    action = "清空",
                    onAction = onClearHistory,
                )
            }
            item(key = "history_chips") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .animateContentSize(Motion.settle()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visibleHistory.forEach { word ->
                        HistoryChip(
                            word = word,
                            onSearch = { onSubmit(word) },
                            onDelete = { onRemoveHistory(word) },
                        )
                    }
                }
            }
            if (hasMoreHistory) {
                item(key = "history_toggle") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = if (historyExpanded) "收起搜索历史" else "展开全部搜索历史",
                                onClick = { historyExpanded = !historyExpanded },
                            )
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (historyExpanded) "收起" else "展开全部（${state.history.size}）",
                            style = TextStyles.label,
                            color = colors.accent,
                        )
                    }
                }
            }
        }
        item(key = "scope_header") {
            SectionHeader(title = "范围搜索")
        }
        item(key = "scope_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchScope.entries.forEach { scope ->
                    SearchPillButton(
                        text = scope.label,
                        onClick = { onScopeSearch(scope) },
                        textStyle = TextStyles.label,
                        modifier = Modifier.testTag("search_scope_${scope.name.lowercase()}"),
                    )
                }
            }
        }
        if (state.recommendLoading || state.recommendError != null || state.recommendWords.isNotEmpty()) {
            item(key = "recommend_header") {
                SectionHeader(
                    title = "搜索发现",
                    action = "换一批",
                    onAction = onRefreshRecommend,
                )
            }
            when {
                state.recommendLoading && state.recommendWords.isEmpty() -> item(key = "recommend_loading") {
                    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    }
                }
                state.recommendError != null && state.recommendWords.isEmpty() -> item(key = "recommend_error") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = state.recommendError,
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                        SearchPillButton(text = "重试", onClick = onRefreshRecommend)
                    }
                }
                else -> item(key = "recommend_words") {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .testTag("search_recommend"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.recommendWords.take(8).forEach { word ->
                            SearchPillButton(
                                text = word,
                                onClick = { onSubmit(word) },
                                textStyle = TextStyles.bodyCompact,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryChip(
    word: String,
    onSearch: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val press = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .padding(bottom = 6.dp)
            .height(34.dp)
            .hyperOsControlSurface(shape = Corners.full),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .height(34.dp)
                .widthIn(min = 44.dp)
                .combinedClickable(
                    interactionSource = press,
                    indication = PressFeedback.overlay(Corners.full),
                    role = Role.Button,
                    onClickLabel = "再次搜索 $word",
                    onLongClickLabel = "删除历史 $word",
                    onLongClick = onDelete,
                    onClick = onSearch,
                )
                .padding(start = 12.dp, end = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = word,
                style = TextStyles.caption,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 224.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(Corners.full)
                .clickable(role = Role.Button, onClick = onDelete)
                .semantics { contentDescription = "删除历史：$word" },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material.Icon(
                imageVector = BiliIcons.Close,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = TextStyles.name,
            color = colors.text,
            modifier = Modifier.weight(1f),
        )
        if (action != null && onAction != null) {
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .widthIn(min = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = action,
                        onClick = onAction,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = action,
                    style = TextStyles.label,
                    color = colors.accent,
                )
            }
        }
    }
}

@Composable
private fun SearchSuggestions(
    state: SearchUiState,
    listState: LazyListState,
    query: String,
    bottomPadding: Dp,
    onSubmit: (String) -> Unit,
    onFill: (String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().pageScroll(listState).testTag("search_suggestions"),
        contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
    ) {
        item(key = "search_exact") {
            SuggestionRow(
                icon = BiliIcons.Search,
                text = AnnotatedString("搜索“$query”"),
                emphasized = true,
                onClickLabel = "直接搜索“$query”",
                onClick = { onSubmit(query) },
            )
        }
        items(state.suggestions, key = { "suggest:$it" }) { suggestion ->
            SuggestionRow(
                icon = if (LocalWindowLayout.current.showBottomBar && LocalWindowLayout.current.heightDp >= 480f) BiliIcons.FillBelow else BiliIcons.FillAbove,
                text = highlightSuggestion(suggestion, query),
                emphasized = false,
                onClickLabel = "填入 $suggestion",
                onClick = { onFill(suggestion) },
                trailing = {
                    SearchSubmitIconButton(
                        icon = BiliIcons.Search,
                        contentDescription = "搜索 $suggestion",
                        onClick = { onSubmit(suggestion) },
                    )
                },
            )
        }
        if (state.suggestions.isEmpty()) {
            item(key = "suggest_hint") {
                Text(
                    text = "按键盘搜索键搜索“$query”，或点第一行直接搜索",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun SuggestionRow(
    icon: ImageVector,
    text: AnnotatedString,
    emphasized: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = onClickLabel,
                    onClick = onClick,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) colors.accent else colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = text,
                style = if (emphasized) TextStyles.label else TextStyles.bodyCompact,
                color = if (emphasized) colors.accent else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        trailing?.invoke()
    }
}

private fun highlightSuggestion(text: String, query: String): AnnotatedString {
    val pattern = query.trim()
    if (pattern.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        while (cursor < text.length) {
            val match = text.indexOf(pattern, startIndex = cursor, ignoreCase = true)
            if (match < 0) {
                append(text.substring(cursor))
                break
            }
            if (match > cursor) append(text.substring(cursor, match))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(text.substring(match, match + pattern.length))
            }
            cursor = match + pattern.length
        }
    }
}

private const val MaxCollapsedHistory = 6

@Composable
private fun SearchResults(
    state: SearchUiState,
    listState: LazyListState,
    topPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    onOpenVideo: (dev.biliglass.data.feed.FeedItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetryAppend: () -> Unit,
    onNotInterested: ((dev.biliglass.data.feed.FeedItem) -> Unit)? = null,
    onBlockOwner: ((dev.biliglass.data.feed.FeedItem) -> Unit)? = null,
    onSearchSpace: ((dev.biliglass.data.feed.FeedItem) -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    LaunchedEffect(listState, state.results.size, state.page, state.numPages, state.appendError) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (
                    last >= 0 &&
                    state.results.isNotEmpty() &&
                    listState.layoutInfo.totalItemsCount > 0 &&
                    last >= state.results.size - 2 &&
                    state.page < state.numPages &&
                    state.appendError == null &&
                    !state.loadingMore
                ) {
                    onLoadMore()
                }
            }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().pageScroll(listState).testTag("search_results"),
        contentPadding = PaddingValues(
            start = 16.dp,
            top = topPadding,
            end = 16.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "search_summary") {
            Box(
                modifier = Modifier.fillMaxWidth().height(26.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = when {
                        state.numResults >= 1000 -> "超过 1000 个结果"
                        state.hasActiveFilters -> "筛选后 ${state.numResults} 个结果"
                        else -> "找到 ${state.numResults} 个结果"
                    },
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
            }
        }
        items(state.results, key = { it.occurrenceId }) { item ->
            VideoRowCard(
                item = item,
                onClick = { onOpenVideo(item) },
                onNotInterested = onNotInterested?.takeIf { item.canPersistNotInterested() }
                    ?.let { callback -> { callback(item) } },
                onBlockOwner = onBlockOwner?.takeIf { item.canPersistBlockOwner() }
                    ?.let { callback -> { callback(item) } },
                onSearchOwner = onSearchSpace?.takeIf { (item.ownerMid ?: 0L) > 0L }?.let { callback ->
                    { callback(item) }
                },
            )
        }
        item(key = "search_footer") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    state.loadingMore -> CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent,
                    )
                    state.appendError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.appendError,
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                        GlassButton(
                            text = "重试加载第 ${state.page + 1} 页",
                            prominent = false,
                            onClick = onRetryAppend,
                        )
                    }
                    state.page < state.numPages -> GlassButton(
                        text = "加载更多",
                        prominent = false,
                        onClick = onLoadMore,
                    )
                    else -> Text(
                        text = "没有更多了",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}
