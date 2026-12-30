package dev.biliglass.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.library.FavFolder
import dev.biliglass.data.library.LaterEntry
import dev.biliglass.data.library.LibraryProgressMerger
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.watch.WatchProgress
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private val LaterFilters = listOf(0, 2)

private class LaterTabState {
    val listState = LazyListState()
    var items by mutableStateOf<List<LaterEntry>>(emptyList())
    var count by mutableStateOf(0)
    var page by mutableStateOf(0)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var refreshing by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var appendError by mutableStateOf<String?>(null)
    var selectionMode by mutableStateOf(false)
    var selected by mutableStateOf<Set<Long>>(emptySet())
    var loadedKey by mutableStateOf<String?>(null)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LaterPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    val pageScroll = rememberPageScrollState()
    val repo = remember(app) {
        LibraryRepository(app.apiClient, app.accountStore, File(app.filesDir, "library"), httpClients = app.httpClients)
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val historySnapshot = sessions[AccountRole.History]
    val mainAccountId = main?.accountId
    val mainEpoch = main?.epoch
    val loggedIn = main?.isAuthenticated == true
    val filterTabs = LaterFilters
    var viewedFilter by rememberSaveable { mutableIntStateOf(0) }
    val pagerState = rememberPagerState(
        initialPage = filterTabs.indexOf(viewedFilter).coerceAtLeast(0),
    ) { filterTabs.size }
    val currentFilter = filterTabs.getOrNull(pagerState.currentPage.coerceIn(0, filterTabs.lastIndex)) ?: viewedFilter
    val tabStates = remember(mainAccountId, loggedIn) { mutableMapOf<Int, LaterTabState>() }
    val activeState = if (loggedIn) tabStates.getOrPut(viewedFilter) { LaterTabState() } else null
    val activeItems = activeState?.items.orEmpty()
    val selectionActive = activeState?.selectionMode == true
    val activeLoading = activeState?.loading == true
    val activeRefreshing = activeState?.refreshing == true

    var keywordInput by rememberSaveable { mutableStateOf("") }
    var appliedKeyword by rememberSaveable { mutableStateOf("") }
    var ascending by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var pendingCleanType by remember { mutableStateOf<Int?>(null) }
    var clearTargetFilter by remember { mutableIntStateOf(0) }
    var moreExpanded by remember { mutableStateOf(false) }
    var localProgress by remember { mutableStateOf<List<WatchProgress>>(emptyList()) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var showCopyDialog by remember { mutableStateOf(false) }
    var folderActionIsCopy by remember { mutableStateOf(true) }
    var folderTargetFilter by remember { mutableIntStateOf(0) }
    var copyFolders by remember { mutableStateOf<List<FavFolder>>(emptyList()) }
    var copyFoldersLoading by remember { mutableStateOf(false) }

    fun removeEntries(entries: List<LaterEntry>, state: LaterTabState) {
        if (entries.isEmpty() || busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.removeFromLater(entries.map { it.aid }, AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    val removed = entries.map { it.aid }.toSet()
                    state.items = state.items.filterNot { it.aid in removed }
                    state.count = (state.count - removed.size).coerceAtLeast(0)
                    state.selected = state.selected - removed
                    message = "已移除 ${entries.size} 个视频"
                    if (state.selected.isEmpty()) state.selectionMode = false
                }
                is WriteOutcome.Rejected -> {
                    message = "移除失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "移除结果未确认：${outcome.error.message}，正在重新加载"
                    messageIsError = true
                    reloadTick++
                }
                null -> {
                    message = "移除失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun clearAll(cleanType: Int?, state: LaterTabState) {
        if (busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.clearLater(cleanType, AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    state.selected = emptySet()
                    state.selectionMode = false
                    if (cleanType == null) {
                        state.items = emptyList()
                        state.count = 0
                        state.page = 0
                        state.hasMore = false
                        message = "已清空稍后再看"
                    } else {
                        message = if (cleanType == 1) "已清理失效视频" else "已清除已看完视频"
                        reloadTick++
                    }
                }
                is WriteOutcome.Rejected -> {
                    message = "清空失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "清空结果未确认：${outcome.error.message}"
                    messageIsError = true
                    reloadTick++
                }
                null -> {
                    message = "清空失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun loadMore(targetFilter: Int, state: LaterTabState) {
        if (state.loadingMore || state.loading || !state.hasMore || state.appendError != null) return
        val keyAtStart = state.loadedKey
        val nextPage = state.page + 1
        state.loadingMore = true
        scope.launch {
            val result = try {
                repo.loadLater(
                    page = nextPage,
                    keyword = appliedKeyword,
                    ascending = ascending,
                    role = AccountRole.Main,
                    viewed = targetFilter,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (state.loadedKey != keyAtStart) {
                state.loadingMore = false
                return@launch
            }
            when (result) {
                is ApiResult.Success -> {
                    val merged = LibraryProgressMerger.mergeLater(result.value, localProgress)
                    val existing = state.items.map { it.aid }.toSet()
                    state.items = state.items + merged.items.filterNot { it.aid in existing }
                    state.count = merged.count
                    state.page = merged.page
                    state.hasMore = merged.hasMore
                    state.appendError = null
                }
                is ApiResult.Failure -> state.appendError = result.error.message
                null -> state.appendError = "加载更多失败，请重试"
            }
            state.loadingMore = false
        }
    }

    fun openFolderDialog(isCopy: Boolean, filter: Int, state: LaterTabState) {
        if (state.selected.isEmpty()) {
            message = if (isCopy) "请先选择要复制到收藏夹的视频" else "请先选择要移动到收藏夹的视频"
            messageIsError = true
            return
        }
        if (copyFoldersLoading) return
        folderActionIsCopy = isCopy
        folderTargetFilter = filter
        copyFoldersLoading = true
        message = null
        scope.launch {
            when (val result = runCatching { repo.loadFavFolders(null, AccountRole.Main) }.getOrNull()) {
                is ApiResult.Success -> {
                    copyFolders = result.value
                    showCopyDialog = true
                }
                is ApiResult.Failure -> {
                    message = "收藏夹加载失败：${result.error.message}"
                    messageIsError = true
                }
                null -> {
                    message = "收藏夹加载失败，请重试"
                    messageIsError = true
                }
            }
            copyFoldersLoading = false
        }
    }

    fun closeSearch() {
        searchExpanded = false
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun handleBack() {
        val active = activeState
        when {
            active?.selectionMode == true -> {
                active.selectionMode = false
                active.selected = emptySet()
            }
            searchExpanded -> closeSearch()
            else -> navigator.navigateUp()
        }
    }

    fun enterSelection(aid: Long, state: LaterTabState) {
        if (!loggedIn || state.items.isEmpty()) return
        if (searchExpanded) closeSearch()
        state.selectionMode = true
        state.selected = state.selected + aid
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val next = filterTabs.getOrNull(page) ?: return@collect
            if (viewedFilter != next) viewedFilter = next
        }
    }

    val localProgressOwner = CachePolicy.accountOwner(historySnapshot?.accountId)
    LaunchedEffect(localProgressOwner, historySnapshot?.epoch, main?.epoch, tabStates) {
        if (mainAccountId == null) return@LaunchedEffect
        runCatching {
            app.watchProgressStore.observeRecent(localProgressOwner).collect { local ->
                localProgress = local
                tabStates.values.forEach { state ->
                    if (state.items.isNotEmpty()) {
                        val merged = LibraryProgressMerger.mergeLater(
                            dev.biliglass.data.library.LaterPage(
                                items = state.items,
                                count = state.count,
                                page = state.page.coerceAtLeast(1),
                                hasMore = state.hasMore,
                            ),
                            local,
                        )
                        state.items = merged.items
                    }
                }
            }
        }
    }

    LaunchedEffect(searchExpanded) {
        if (searchExpanded && loggedIn) {
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
        }
    }

    BackHandler(enabled = selectionActive || searchExpanded) { handleBack() }

    val pinnedBar: (@Composable ColumnScope.() -> Unit)? = if (!loggedIn) {
        null
    } else {
        {
            val active = activeState
            if (active?.selectionMode == true) {
                LaterSelectionToolbar(
                    selectedCount = active.selected.size,
                    totalCount = active.items.size,
                    allSelected = active.selected.size == active.items.size && active.items.isNotEmpty(),
                    busy = busy,
                    onToggleSelectAll = {
                        active.selected = if (active.selected.size == active.items.size && active.items.isNotEmpty()) {
                            emptySet()
                        } else {
                            active.items.map { it.aid }.toSet()
                        }
                    },
                    onDone = {
                        if (!busy) {
                            active.selectionMode = false
                            active.selected = emptySet()
                        }
                    },
                )
            } else {
                LaterUnderlineTabs(
                    count = tabStates[0]?.count ?: 0,
                    viewedFilter = currentFilter,
                    onSelect = { next ->
                        val index = filterTabs.indexOf(next)
                        if (index >= 0) {
                            scope.launch {
                                runCatching { pagerState.animateScrollToPage(index) }
                            }
                        }
                    },
                )
            }
        }
    }

    val floatingQueue = remember(activeItems, loggedIn) {
        if (loggedIn) PlaylistQueueBuilder.fromLater(activeItems) else emptyList()
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        pageScroll = pageScroll,
        floatingActionButton = {
            if (loggedIn && !selectionActive && floatingQueue.isNotEmpty()) {
                GlassButton(
                    text = "播放全部",
                    prominent = true,
                    onClick = {
                        scope.launch {
                            launchPlaylistQueue(app, navigator, floatingQueue)
                        }
                    },
                )
            }
        },
        topBar = {
            GlassTopBar(
                title = { Text("稍后再看", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { handleBack() },
                    )
                },
                actionsInCapsule = loggedIn && !selectionActive,
                actions = {
                    if (loggedIn && !selectionActive) {
                        GlassIconButton(
                            icon = if (searchExpanded) BiliIcons.Close else BiliIcons.Search,
                            contentDescription = if (searchExpanded) "关闭搜索" else "搜索稍后再看",
                            onClick = {
                                if (searchExpanded) closeSearch() else searchExpanded = true
                            },
                        )
                        Box {
                            GlassIconButton(
                                icon = BiliIcons.MoreVert,
                                contentDescription = "更多操作",
                                enabled = !busy,
                                onClick = { moreExpanded = true },
                            )
                            GlassDropdownMenu(
                                expanded = moreExpanded,
                                onDismissRequest = { moreExpanded = false },
                            ) {
                                GlassDropdownItem(
                                    text = "倒序（最近添加）",
                                    selected = !ascending,
                                    onClick = {
                                        moreExpanded = false
                                        if (!busy) ascending = false
                                    },
                                )
                                GlassDropdownItem(
                                    text = "正序（最早添加）",
                                    selected = ascending,
                                    onClick = {
                                        moreExpanded = false
                                        if (!busy) ascending = true
                                    },
                                )
                                GlassDropdownItem(
                                    text = "多选",
                                    onClick = {
                                        moreExpanded = false
                                        if (!busy && activeItems.isNotEmpty() && activeState != null) {
                                            if (searchExpanded) closeSearch()
                                            activeState.selected = emptySet()
                                            activeState.selectionMode = true
                                        }
                                    },
                                )
                                GlassDropdownItem(
                                    text = "刷新",
                                    leadingIcon = BiliIcons.Refresh,
                                    onClick = {
                                        moreExpanded = false
                                        if (!activeLoading && !activeRefreshing) reloadTick++
                                    },
                                )
                                if (appliedKeyword.isNotBlank()) {
                                    GlassDropdownItem(
                                        text = "清除搜索",
                                        onClick = {
                                            moreExpanded = false
                                            keywordInput = ""
                                            appliedKeyword = ""
                                        },
                                    )
                                }
                                GlassDropdownItem(
                                    text = "清空失效",
                                    onClick = {
                                        if (!busy) {
                                            moreExpanded = false
                                            pendingCleanType = 1
                                            clearTargetFilter = viewedFilter
                                            confirmClear = true
                                        }
                                    },
                                )
                                GlassDropdownItem(
                                    text = "清除已看",
                                    onClick = {
                                        if (!busy) {
                                            moreExpanded = false
                                            pendingCleanType = 2
                                            clearTargetFilter = viewedFilter
                                            confirmClear = true
                                        }
                                    },
                                )
                                GlassDropdownItem(
                                    text = "清空全部",
                                    destructive = true,
                                    onClick = {
                                        if (!busy) {
                                            moreExpanded = false
                                            pendingCleanType = null
                                            clearTargetFilter = viewedFilter
                                            confirmClear = true
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
                content = {
                    if (searchExpanded && loggedIn && !selectionActive) {
                        LaterSearchRow(
                            value = keywordInput,
                            onValueChange = { keywordInput = it.take(60) },
                            focusRequester = searchFocus,
                            onSubmit = {
                                appliedKeyword = keywordInput.trim()
                                closeSearch()
                            },
                        )
                    }
                },
                pinnedContent = pinnedBar,
            )
        },
        bottomBar = {
            if (loggedIn && selectionActive && activeState != null) {
                LaterSelectionActionBar(
                    selectedCount = activeState.selected.size,
                    busy = busy,
                    copyFoldersLoading = copyFoldersLoading,
                    onRemove = {
                        removeEntries(
                            activeState.items.filter { it.aid in activeState.selected },
                            activeState,
                        )
                    },
                    onCopy = { openFolderDialog(isCopy = true, filter = viewedFilter, state = activeState) },
                    onMove = { openFolderDialog(isCopy = false, filter = viewedFilter, state = activeState) },
                )
            }
        },
    ) { padding ->
        if (!loggedIn) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                LibraryLoginRequiredCard(
                    message = "查看稍后再看列表和本地播放进度。",
                    onLogin = { navigator.navigate(Login) },
                )
            }
        } else {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                key = { page -> filterTabs.getOrNull(page) ?: page },
            ) { page ->
                val filter = filterTabs.getOrNull(page) ?: return@HorizontalPager
                val state = tabStates.getOrPut(filter) { LaterTabState() }
                val isActive = filter == currentFilter
                val pageSemantics = if (isActive) Modifier else Modifier.clearAndSetSemantics { }

                LaunchedEffect(
                    filter,
                    mainAccountId,
                    mainEpoch,
                    loggedIn,
                    appliedKeyword,
                    ascending,
                    reloadTick,
                    isActive,
                ) {
                    if (!isActive || !loggedIn || mainAccountId == null) return@LaunchedEffect
                    val requestKey = listOf(
                        mainAccountId.toString(),
                        mainEpoch?.toString() ?: "",
                        appliedKeyword,
                        ascending.toString(),
                        filter.toString(),
                        reloadTick.toString(),
                    ).joinToString("|")
                    if (state.loadedKey == requestKey) {
                        state.loading = false
                        return@LaunchedEffect
                    }
                    val isRefresh = state.items.isNotEmpty()
                    if (isRefresh) state.refreshing = true else state.loading = true
                    state.error = null
                    state.appendError = null
                    val owner = CachePolicy.accountOwner(historySnapshot?.accountId)
                    val local = runCatching { app.watchProgressStore.recent(owner) }.getOrDefault(emptyList())
                    localProgress = local
                    when (
                        val result = runCatching {
                            repo.loadLater(
                                page = 1,
                                keyword = appliedKeyword,
                                ascending = ascending,
                                role = AccountRole.Main,
                                viewed = filter,
                            )
                        }.getOrNull()
                    ) {
                        is ApiResult.Success -> {
                            val merged = LibraryProgressMerger.mergeLater(result.value, local)
                            state.items = merged.items
                            state.count = merged.count
                            state.page = merged.page
                            state.hasMore = merged.hasMore
                            state.selected = emptySet()
                            state.error = null
                            state.loadedKey = requestKey
                        }
                        is ApiResult.Failure -> {
                            if (state.items.isEmpty()) {
                                state.error = result.error.message
                            } else {
                                message = "刷新失败：${result.error.message}"
                            }
                        }
                        null -> if (state.items.isEmpty()) {
                            state.error = "稍后再看加载失败"
                        } else {
                            message = "刷新失败，请重试"
                        }
                    }
                    state.loading = false
                    state.refreshing = false
                }

                Box(modifier = pageSemantics.fillMaxSize()) {
                    when {
                        state.loading && state.items.isEmpty() -> Box(
                            modifier = Modifier.fillMaxSize().padding(padding),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = colors.accent)
                        }
                        state.error != null && state.items.isEmpty() -> Column(
                            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
                        ) {
                            LibraryErrorCard(
                                message = state.error.orEmpty(),
                                onRetry = {
                                    if (isActive) {
                                        state.loading = true
                                        reloadTick++
                                    } else {
                                        val target = filterTabs.indexOf(filter)
                                        if (target >= 0) {
                                            scope.launch {
                                                runCatching { pagerState.scrollToPage(target) }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        else -> {
                            if (isActive) {
                                LibraryLoadMoreEffect(
                                    listState = state.listState,
                                    itemCount = state.items.size,
                                    hasMore = state.hasMore,
                                    loading = state.loading || state.loadingMore,
                                    hasError = state.appendError != null,
                                    onLoadMore = { loadMore(filter, state) },
                                )
                            }
                            LazyColumn(
                                state = state.listState,
                                modifier = Modifier.fillMaxSize().pageScroll(state.listState),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = padding.calculateTopPadding() + 6.dp,
                                    bottom = padding.calculateBottomPadding() + if (floatingQueue.isNotEmpty() && !selectionActive) {
                                        80.dp
                                    } else {
                                        24.dp
                                    },
                                ),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (appliedKeyword.isNotBlank()) {
                                    item(key = "later_search_filter") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = "搜索：$appliedKeyword",
                                                style = TextStyles.caption,
                                                color = colors.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            GlassChip(
                                                text = "清除搜索",
                                                onClick = {
                                                    keywordInput = ""
                                                    appliedKeyword = ""
                                                },
                                            )
                                        }
                                    }
                                }
                                if (message != null) {
                                    item(key = "later_message") {
                                        Text(
                                            text = message.orEmpty(),
                                            style = TextStyles.caption,
                                            color = if (messageIsError) colors.warning else colors.textSecondary,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        )
                                    }
                                }
                                if (state.items.isEmpty() && !state.loading && state.error == null) {
                                    item(key = "later_empty") {
                                        LibraryEmptyState(
                                            title = if (appliedKeyword.isBlank()) "稍后再看为空" else "没有匹配的视频",
                                            message = if (appliedKeyword.isBlank()) {
                                                "在视频详情页加入稍后再看后会显示在这里。"
                                            } else {
                                                "尝试更换关键词或清除搜索条件。"
                                            },
                                        )
                                    }
                                }
                                items(state.items, key = { it.aid }) { entry ->
                                    val watched = entry.progressSeconds < 0L ||
                                        (entry.effectiveDurationMs > 0L &&
                                            entry.effectiveProgressMs >= entry.effectiveDurationMs)
                                    val progress = if (watched) {
                                        1f
                                    } else {
                                        progressFraction(entry.effectiveProgressMs, entry.effectiveDurationMs)
                                    }
                                    val metaParts = buildList {
                                        if (watched) add("已看完")
                                        else if (entry.effectiveProgressMs > 0L) {
                                            add("观看至 ${formatLibraryDuration(entry.effectiveProgressMs / 1000L)}")
                                        }
                                        if (entry.viewCount > 0L) add("${formatLibraryCount(entry.viewCount)} 播放")
                                        if (entry.isPgc) add("番剧")
                                    }
                                    var rowMenuExpanded by remember(entry.aid) { mutableStateOf(false) }
                                    LibraryRowCard(
                                        title = entry.title,
                                        coverUrl = entry.cover,
                                        durationSeconds = entry.durationSeconds.takeIf { it > 0L },
                                        author = entry.authorName,
                                        meta = metaParts.joinToString(" · "),
                                        progress = progress,
                                        selected = entry.aid in state.selected,
                                        selectionMode = state.selectionMode,
                                        badgeText = if (entry.localUpdatedAt != null) "本地进度" else null,
                                        trailing = if (!state.selectionMode) {
                                            {
                                                Box(contentAlignment = Alignment.Center) {
                                                    GlassIconButton(
                                                        icon = BiliIcons.MoreVert,
                                                        contentDescription = "更多操作",
                                                        enabled = !busy,
                                                        onClick = { rowMenuExpanded = true },
                                                    )
                                                    GlassDropdownMenu(
                                                        expanded = rowMenuExpanded,
                                                        onDismissRequest = { rowMenuExpanded = false },
                                                    ) {
                                                        GlassDropdownItem(
                                                            text = "移除",
                                                            destructive = true,
                                                            onClick = {
                                                                if (!busy) {
                                                                    rowMenuExpanded = false
                                                                    removeEntries(listOf(entry), state)
                                                                }
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            if (state.selectionMode) {
                                                state.selected = if (entry.aid in state.selected) {
                                                    state.selected - entry.aid
                                                } else {
                                                    state.selected + entry.aid
                                                }
                                            } else {
                                                val startMs = if (watched) {
                                                    null
                                                } else {
                                                    entry.effectiveProgressMs.takeIf { ms ->
                                                        ms > 3_000L && (
                                                            entry.effectiveDurationMs <= 0L ||
                                                                ms < entry.effectiveDurationMs - 3_000L
                                                            )
                                                    }
                                                }
                                                navigator.navigate(
                                                    VideoDetail(
                                                        bvid = entry.bvid,
                                                        aid = entry.aid,
                                                        cid = entry.cid,
                                                        startMs = startMs,
                                                    ),
                                                )
                                            }
                                        },
                                        onLongClick = if (loggedIn && state.items.isNotEmpty()) {
                                            { enterSelection(entry.aid, state) }
                                        } else {
                                            null
                                        },
                                    )
                                }
                                item(key = "later_footer") {
                                    LibraryLoadMoreFooter(
                                        loadingMore = state.loadingMore,
                                        appendError = state.appendError,
                                        hasMore = state.hasMore,
                                        onLoadMore = { loadMore(filter, state) },
                                        onRetryAppend = {
                                            state.appendError = null
                                            loadMore(filter, state)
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

    if (confirmClear) {
        LibraryConfirmDialog(
            title = when (pendingCleanType) {
                1 -> "清理失效视频"
                2 -> "清除已看完视频"
                else -> "清空稍后再看"
            },
            message = when (pendingCleanType) {
                1 -> "将清理当前账号全部稍后再看中的失效视频，不受当前搜索或筛选影响，此操作不可撤销。"
                2 -> "将清除当前账号全部稍后再看中已看完的视频，不受当前搜索或筛选影响，此操作不可撤销。"
                else -> "将清空当前账号全部稍后再看内容，不受当前搜索或筛选影响，此操作不可撤销。"
            },
            confirmLabel = when (pendingCleanType) {
                1 -> "清理"
                2 -> "清除"
                else -> "清空"
            },
            onConfirm = {
                confirmClear = false
                val cleanType = pendingCleanType
                tabStates[clearTargetFilter]?.let { clearAll(cleanType, it) }
                pendingCleanType = null
            },
            onDismiss = {
                confirmClear = false
                pendingCleanType = null
            },
            destructive = true,
        )
    }

    if (showCopyDialog) {
        val targetState = tabStates[folderTargetFilter]
        LibraryFolderPickerDialog(
            title = if (folderActionIsCopy) "复制到收藏夹" else "移动到收藏夹",
            folders = copyFolders,
            requiredCount = targetState?.selected?.size ?: 0,
            onDismiss = { showCopyDialog = false },
            onPick = { folder ->
                showCopyDialog = false
                if (targetState != null) {
                    val isCopy = folderActionIsCopy
                    val selectedNow = targetState.selected
                    val resources = selectedNow.sorted().joinToString(",")
                    val remaining = (folder.capacity - folder.mediaCount).coerceAtLeast(0)
                    if (selectedNow.size > remaining) {
                        message = "目标收藏夹「${folder.title}」剩余容量不足（剩余 $remaining 个）"
                        messageIsError = true
                    } else if (resources.isNotBlank() && !busy) {
                        busy = true
                        message = null
                        messageIsError = false
                        scope.launch {
                            val outcome = try {
                                if (isCopy) {
                                    repo.copyLaterToFavorites(resources, folder.id, AccountRole.Main)
                                } else {
                                    repo.moveLaterToFavorites(resources, folder.id, AccountRole.Main)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                null
                            }
                            when (outcome) {
                                is WriteOutcome.Confirmed -> {
                                    if (!isCopy) {
                                        val moved = selectedNow.toSet()
                                        targetState.items = targetState.items.filterNot { it.aid in moved }
                                        targetState.count = (targetState.count - moved.size).coerceAtLeast(0)
                                    }
                                    message = if (isCopy) {
                                        "已复制 ${selectedNow.size} 个视频到「${folder.title}」"
                                    } else {
                                        "已移动 ${selectedNow.size} 个视频到「${folder.title}」"
                                    }
                                    messageIsError = false
                                    targetState.selected = emptySet()
                                    targetState.selectionMode = false
                                }
                                is WriteOutcome.Rejected -> {
                                    message = (if (isCopy) "复制失败：" else "移动失败：") + outcome.error.message
                                    messageIsError = true
                                }
                                is WriteOutcome.Uncertain -> {
                                    message = (if (isCopy) "复制结果未确认：" else "移动结果未确认：") + outcome.error.message
                                    messageIsError = true
                                }
                                null -> {
                                    message = if (isCopy) "复制失败，请重试" else "移动失败，请重试"
                                    messageIsError = true
                                }
                            }
                            busy = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun LaterSearchRow(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(Corners.full)
                .background(colors.searchField)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = BiliIcons.Search,
                contentDescription = null,
                tint = colors.onSearchField,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = "搜索稍后再看",
                                style = TextStyles.bodyCompact,
                                color = colors.onSearchField,
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        GlassButton(
            text = "搜索",
            prominent = false,
            onClick = onSubmit,
        )
    }
}

@Composable
private fun LaterUnderlineTabs(
    count: Int,
    viewedFilter: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val tabs = listOf(0 to "全部($count)", 2 to "未看完")
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            tabs.forEach { (value, label) ->
                val selected = viewedFilter == value
                val interaction = remember(value) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .selectable(
                            selected = selected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(value) },
                        ),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = label,
                        style = TextStyles.label.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (selected) colors.text else colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 7.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(if (selected) colors.emphasis else Color.Transparent, Corners.full),
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun LaterSelectionToolbar(
    selectedCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    busy: Boolean,
    onToggleSelectAll: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "已选 $selectedCount / $totalCount",
            style = TextStyles.label,
            color = colors.text,
            maxLines = 1,
        )
        GlassChip(
            text = if (allSelected) "取消全选" else "全选",
            selected = false,
            onClick = {
                if (totalCount > 0 && !busy) onToggleSelectAll()
            },
        )
        GlassChip(
            text = "完成",
            selected = true,
            onClick = {
                if (!busy) onDone()
            },
        )
    }
}

@Composable
private fun LaterSelectionActionBar(
    selectedCount: Int,
    busy: Boolean,
    copyFoldersLoading: Boolean,
    onRemove: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth().background(colors.sheet)) {
        Divider(color = colors.divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassButton(
                text = "移除所选（$selectedCount）",
                prominent = false,
                enabled = selectedCount > 0 && !busy,
                onClick = onRemove,
            )
            GlassButton(
                text = if (copyFoldersLoading) "加载中…" else "复制",
                prominent = false,
                enabled = selectedCount > 0 && !busy && !copyFoldersLoading,
                onClick = onCopy,
            )
            GlassButton(
                text = if (copyFoldersLoading) "加载中…" else "移动",
                prominent = false,
                enabled = selectedCount > 0 && !busy && !copyFoldersLoading,
                onClick = onMove,
            )
        }
    }
}
