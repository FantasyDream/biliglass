package dev.biliglass.feature.library

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.library.HistoryCursor
import dev.biliglass.data.library.HistoryEntry
import dev.biliglass.data.library.HistoryTab
import dev.biliglass.data.library.LibraryProgressMerger
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.watch.WatchProgress
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.Destination
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.ScopedSearch
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

internal fun historyEntryDestination(entry: HistoryEntry, startMs: Long?): Destination? {
    val business = entry.business.trim().lowercase()
    if (business.contains("article")) {
        val cvid = if (business == "article-list") {
            entry.cid?.takeIf { it > 0L } ?: entry.oid
        } else {
            entry.oid
        }
        return cvid.takeIf { it > 0L }?.let(::ArticleDetail)
    }
    if (business == "live") {
        return entry.oid.takeIf { it > 0L }?.let(::LiveRoom)
    }
    if (business == "pgc") {
        val seasonId = entry.seasonId?.takeIf { it > 0L }
        val epId = entry.epid?.takeIf { it > 0L }
            ?: entry.oid.takeIf { seasonId == null && it > 0L }
        if (epId == null && seasonId == null) return null
        return BangumiDetail(epId = epId, seasonId = seasonId)
    }
    val aid = entry.oid.takeIf { business == "archive" && it > 0L }
    val bvid = entry.bvid?.takeIf { it.isNotBlank() }
    if (aid == null && bvid == null) return null
    return VideoDetail(
        bvid = bvid,
        aid = aid,
        cid = entry.cid,
        page = entry.page ?: 1,
        startMs = startMs,
    )
}

private class HistoryTabState {
    val listState = LazyListState()
    var items by mutableStateOf<List<HistoryEntry>>(emptyList())
    var cursor by mutableStateOf<HistoryCursor?>(null)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var refreshing by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var appendError by mutableStateOf<String?>(null)
    var selectionMode by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val repo = remember(app) {
        LibraryRepository(app.apiClient, app.accountStore, File(app.filesDir, "library"), httpClients = app.httpClients)
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val historySnapshot = sessions[AccountRole.History]
    val mainSnapshot = sessions[AccountRole.Main]
    val effectiveAccountId = historySnapshot?.accountId ?: mainSnapshot?.accountId
    val loggedIn = historySnapshot?.isAuthenticated == true || mainSnapshot?.isAuthenticated == true

    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var topMenuExpanded by remember { mutableStateOf(false) }
    var pauseStatus by remember { mutableStateOf(false) }
    var pauseBusy by remember { mutableStateOf(false) }
    var pauseError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var localProgress by remember { mutableStateOf<List<WatchProgress>>(emptyList()) }
    var historyType by remember { mutableStateOf("all") }
    var tabs by remember { mutableStateOf<List<HistoryTab>>(emptyList()) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val tabStates = remember(effectiveAccountId, loggedIn) { mutableMapOf<String, HistoryTabState>() }

    val displayTabs = remember(tabs, loggedIn) {
        when {
            !loggedIn -> emptyList()
            tabs.isNotEmpty() -> if (tabs.any { it.type == "all" }) {
                tabs
            } else {
                listOf(HistoryTab(type = "all", name = "全部")) + tabs
            }
            else -> listOf(
                HistoryTab(type = "all", name = "全部"),
                HistoryTab(type = "archive", name = "视频"),
                HistoryTab(type = "live", name = "直播"),
                HistoryTab(type = "article", name = "专栏"),
            )
        }
    }
    val pagerState = rememberPagerState(initialPage = 0) { displayTabs.size }
    val latestDisplayTabs by rememberUpdatedState(displayTabs)

    fun entryKey(entry: HistoryEntry): String = "${entry.deleteKey}@${entry.oid}@${entry.viewedAt}"

    fun deleteEntries(entries: List<HistoryEntry>, state: HistoryTabState) {
        if (entries.isEmpty() || busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.deleteHistory(entries.map { it.deleteKey }, AccountRole.History)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    val keys = entries.map { it.deleteKey }.toSet()
                    val owner = CachePolicy.accountOwner(historySnapshot?.accountId)
                    val deletedKeys = entries.map(::entryKey).toSet()
                    runCatching {
                        entries.forEach { entry ->
                            val cid = entry.cid
                            if (cid != null && cid > 0L) {
                                app.watchProgressStore.deleteByCid(owner, cid)
                            } else {
                                app.watchProgressStore.deleteByContentId(owner, entry.bvid ?: entry.oid.toString())
                            }
                        }
                    }
                    state.items = state.items.filterNot { it.deleteKey in keys }
                    localProgress = localProgress.filterNot { progress ->
                        entries.any { entry ->
                            val cid = entry.cid
                            if (cid != null && cid > 0L) {
                                progress.cid == cid
                            } else {
                                progress.contentId == (entry.bvid ?: entry.oid.toString())
                            }
                        }
                    }
                    state.selected = state.selected.filterNot { it in deletedKeys }.toSet()
                    message = "已删除 ${entries.size} 条历史记录"
                    if (state.selected.isEmpty()) state.selectionMode = false
                }
                is WriteOutcome.Rejected -> {
                    message = "删除失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "删除结果未确认：${outcome.error.message}，正在重新加载历史记录"
                    messageIsError = true
                    reloadTick++
                }
                null -> {
                    message = "删除失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun clearAll(state: HistoryTabState) {
        if (busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.clearHistory(AccountRole.History)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    state.items = emptyList()
                    state.cursor = null
                    state.hasMore = false
                    state.selected = emptySet()
                    state.selectionMode = false
                    val owner = CachePolicy.accountOwner(historySnapshot?.accountId)
                    runCatching { app.watchProgressStore.clearOwner(owner) }
                    localProgress = emptyList()
                    message = "已清空观看历史"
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

    fun deleteViewed(state: HistoryTabState) {
        if (busy) return
        val viewed = state.items.filter { it.progressSeconds < 0L }
        if (viewed.isEmpty()) {
            message = "无已看记录"
            messageIsError = false
        } else {
            deleteEntries(viewed, state)
        }
    }

    fun loadMore(targetType: String, state: HistoryTabState) {
        if (state.loadingMore || state.loading || !state.hasMore || state.appendError != null) return
        val nextCursor = state.cursor ?: return
        state.loadingMore = true
        scope.launch {
            val result = try {
                repo.loadHistory(nextCursor, AccountRole.History, type = targetType)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (result) {
                is ApiResult.Success -> {
                    val merged = LibraryProgressMerger.mergeHistory(result.value, localProgress)
                    val existing = state.items.map(::entryKey).toSet()
                    state.items = state.items + merged.items.filterNot { entryKey(it) in existing }
                    state.cursor = merged.cursor
                    state.hasMore = merged.hasMore
                    state.appendError = null
                }
                is ApiResult.Failure -> state.appendError = result.error.message
                null -> state.appendError = "加载更多失败，请重试"
            }
            state.loadingMore = false
        }
    }

    fun togglePause(next: Boolean) {
        if (pauseBusy) return
        pauseBusy = true
        pauseError = null
        val previous = pauseStatus
        pauseStatus = next
        scope.launch {
            val outcome = try {
                repo.setHistoryPause(next, AccountRole.History)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    pauseStatus = outcome.value
                    if (effectiveAccountId != null) {
                        val mainOwner = CachePolicy.accountOwner(effectiveAccountId)
                        runCatching {
                            app.preferencesStore.updateAccount(mainOwner) { it.copy(historyPaused = outcome.value) }
                        }
                    }
                    val historyOwner = CachePolicy.accountOwner(historySnapshot?.accountId)
                    if (historyOwner != CachePolicy.accountOwner(effectiveAccountId)) {
                        runCatching {
                            app.preferencesStore.updateAccount(historyOwner) { it.copy(historyPaused = outcome.value) }
                        }
                    }
                    message = if (outcome.value) "已暂停记录观看历史" else "已恢复记录观看历史"
                    messageIsError = false
                }
                is WriteOutcome.Rejected -> {
                    pauseStatus = previous
                    pauseError = "设置失败：${outcome.error.message}"
                }
                is WriteOutcome.Uncertain -> {
                    pauseStatus = previous
                    pauseError = "暂停状态未确认：${outcome.error.message}"
                }
                null -> {
                    pauseStatus = previous
                    pauseError = "设置失败，请重试"
                }
            }
            pauseBusy = false
        }
    }

    LaunchedEffect(loggedIn) {
        if (!loggedIn) {
            tabs = emptyList()
            historyType = "all"
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val tab = latestDisplayTabs.getOrNull(page) ?: return@collect
            if (historyType != tab.type) historyType = tab.type
        }
    }

    LaunchedEffect(displayTabs) {
        if (displayTabs.isEmpty()) {
            if (historyType != "all") historyType = "all"
            return@LaunchedEffect
        }
        val target = displayTabs.indexOfFirst { it.type == historyType }.takeIf { it >= 0 } ?: 0
        if (pagerState.currentPage != target && !pagerState.isScrollInProgress) {
            runCatching { pagerState.scrollToPage(target) }
        }
        val targetType = displayTabs.getOrNull(target)?.type
        if (targetType != null && historyType != targetType) {
            historyType = targetType
        }
    }

    LaunchedEffect(historyType) {
        tabStates.values.forEach { state ->
            state.selectionMode = false
            state.selected = emptySet()
        }
    }

    LaunchedEffect(effectiveAccountId, historySnapshot?.epoch, mainSnapshot?.epoch, historyType, reloadTick, loggedIn) {
        val accountId = effectiveAccountId
        if (!loggedIn || accountId == null) {
            pauseStatus = false
            pauseBusy = false
            pauseError = null
            return@LaunchedEffect
        }
        if (displayTabs.none { it.type == historyType }) return@LaunchedEffect
        val state = tabStates.getOrPut(historyType) { HistoryTabState() }
        val isRefresh = state.items.isNotEmpty()
        if (isRefresh) state.refreshing = true else state.loading = true
        state.error = null
        state.appendError = null
        pauseError = null
        val owner = CachePolicy.accountOwner(historySnapshot?.accountId)
        val local = runCatching { app.watchProgressStore.recent(owner) }.getOrDefault(emptyList())
        localProgress = local
        when (
            val result = runCatching {
                repo.loadHistory(null, AccountRole.History, type = historyType)
            }.getOrNull()
        ) {
            is ApiResult.Success -> {
                val merged = LibraryProgressMerger.mergeHistory(result.value, local)
                state.items = merged.items
                state.cursor = merged.cursor
                state.hasMore = merged.hasMore
                state.selected = emptySet()
                state.error = null
                if (result.value.tabs.isNotEmpty()) tabs = result.value.tabs
            }
            is ApiResult.Failure -> {
                val reason = if (result.error is DomainError.ProtocolFailure) {
                    "暂时无法读取观看记录"
                } else {
                    result.error.message
                }
                if (state.items.isEmpty()) state.error = reason else state.appendError = reason
            }
            null -> if (state.items.isEmpty()) {
                state.error = "暂时无法读取观看记录"
            } else {
                state.appendError = "刷新失败，请重试"
            }
        }
        when (val pause = runCatching { repo.loadHistoryPauseStatus(AccountRole.History) }.getOrNull()) {
            is ApiResult.Success -> {
                pauseStatus = pause.value
                val mainOwner = CachePolicy.accountOwner(accountId)
                runCatching {
                    app.preferencesStore.updateAccount(mainOwner) { it.copy(historyPaused = pause.value) }
                }
                if (owner != mainOwner) {
                    runCatching {
                        app.preferencesStore.updateAccount(owner) { it.copy(historyPaused = pause.value) }
                    }
                }
            }
            is ApiResult.Failure -> pauseError = "暂停状态加载失败：${pause.error.message}"
            null -> Unit
        }
        state.loading = false
        state.refreshing = false
    }

    val localProgressOwner = CachePolicy.accountOwner(historySnapshot?.accountId)
    LaunchedEffect(localProgressOwner, historySnapshot?.epoch, mainSnapshot?.epoch, tabStates) {
        runCatching {
            app.watchProgressStore.observeRecent(localProgressOwner).collect { local ->
                localProgress = local
                tabStates.values.forEach { state ->
                    if (state.items.isNotEmpty()) {
                        val merged = LibraryProgressMerger.mergeHistory(
                            dev.biliglass.data.library.HistoryPage(
                                items = state.items,
                                cursor = state.cursor ?: HistoryCursor(),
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

    val activeState = if (loggedIn) tabStates.getOrPut(historyType) { HistoryTabState() } else null
    val activeItems = activeState?.items.orEmpty()
    val activeLoading = activeState?.loading == true
    val activeRefreshing = activeState?.refreshing == true
    val activeSelectionMode = activeState?.selectionMode == true

    BackHandler(enabled = activeSelectionMode) {
        activeState?.selectionMode = false
        activeState?.selected = emptySet()
    }

    LaunchedEffect(historyType) {
        tabStates.forEach { (tabType, st) ->
            if (tabType != historyType && st.selectionMode) {
                st.selectionMode = false
                st.selected = emptySet()
            }
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            if (activeSelectionMode && activeState != null) {
                GlassTopBar(
                    title = { Text("已选 ${activeState.selected.size}") },
                    navigationIcon = {
                        GlassIconButton(
                            icon = BiliIcons.Close,
                            contentDescription = "取消多选",
                            onClick = {
                                activeState.selectionMode = false
                                activeState.selected = emptySet()
                            },
                        )
                    },
                    actions = {
                        GlassButton(
                            text = if (activeState.selected.size == activeState.items.size && activeState.items.isNotEmpty()) {
                                "取消全选"
                            } else {
                                "全选已加载"
                            },
                            prominent = false,
                            enabled = activeState.items.isNotEmpty() && !busy,
                            onClick = {
                                activeState.selected = if (activeState.selected.size == activeState.items.size) {
                                    emptySet()
                                } else {
                                    activeState.items.map(::entryKey).toSet()
                                }
                            },
                        )
                    },
                    actionsInCapsule = false,
                )
            } else {
                GlassTopBar(
                    title = { Text("历史记录") },
                    navigationIcon = {
                        GlassIconButton(
                            icon = BiliIcons.ArrowBack,
                            contentDescription = "返回",
                            onClick = { navigator.navigateUp() },
                        )
                    },
                    actions = {
                        if (loggedIn) {
                        GlassIconButton(
                            icon = BiliIcons.Search,
                            contentDescription = "搜索历史记录",
                            onClick = { navigator.navigate(ScopedSearch(scope = "History")) },
                        )
                        Box {
                            GlassIconButton(
                                icon = BiliIcons.MoreVert,
                                contentDescription = "历史记录菜单",
                                onClick = { topMenuExpanded = true },
                            )
                            GlassDropdownMenu(
                                expanded = topMenuExpanded,
                                onDismissRequest = { topMenuExpanded = false },
                            ) {
                                GlassDropdownItem(
                                    text = "刷新",
                                    leadingIcon = BiliIcons.Refresh,
                                    onClick = {
                                        topMenuExpanded = false
                                        if (!activeLoading && !activeRefreshing) reloadTick++
                                    },
                                )
                                GlassDropdownItem(
                                    text = "暂停记录观看历史",
                                    selected = pauseStatus,
                                    onClick = {
                                        topMenuExpanded = false
                                        togglePause(!pauseStatus)
                                    },
                                )
                                GlassDropdownItem(
                                    text = "删除已看",
                                    onClick = {
                                        topMenuExpanded = false
                                        activeState?.let { deleteViewed(it) }
                                    },
                                )
                                GlassDropdownItem(
                                    text = if (activeSelectionMode) "完成多选" else "多选",
                                    selected = activeSelectionMode,
                                    onClick = {
                                        topMenuExpanded = false
                                        if (!busy && activeItems.isNotEmpty() && activeState != null) {
                                            activeState.selectionMode = !activeState.selectionMode
                                            if (!activeState.selectionMode) activeState.selected = emptySet()
                                        }
                                    },
                                )
                                GlassDropdownItem(
                                    text = "清空全部",
                                    destructive = true,
                                    onClick = {
                                        topMenuExpanded = false
                                        if (!busy && activeItems.isNotEmpty()) confirmClear = true
                                    },
                                )
                            }
                        }
                    }
                },
                pinnedContent = if (loggedIn && displayTabs.isNotEmpty()) {
                    {
                        val selectedIndex = pagerState.currentPage.coerceIn(0, displayTabs.lastIndex)
                        HistoryUnderlineTabBar(
                            tabs = displayTabs,
                            selectedType = displayTabs.getOrNull(selectedIndex)?.type ?: historyType,
                            onSelect = { next ->
                                val index = displayTabs.indexOfFirst { it.type == next }
                                if (index >= 0) {
                                    scope.launch {
                                        runCatching { pagerState.animateScrollToPage(index) }
                                    }
                                }
                            },
                        )
                    }
                } else {
                    null
                },
                )
            }
        },
        bottomBar = {
            if (activeSelectionMode && activeState != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已选 ${activeState.selected.size} 项",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    GlassButton(
                        destructive = true,
                        text = "删除选中（${activeState.selected.size}）",
                        prominent = true,
                        enabled = activeState.selected.isNotEmpty() && !busy,
                        onClick = {
                            deleteEntries(
                                activeState.items.filter { entryKey(it) in activeState.selected },
                                activeState,
                            )
                        },
                    )
                }
            }
        },
    ) { padding ->
        if (!loggedIn) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                LibraryLoginRequiredCard(
                    message = "查看观看历史，接着上次的进度播放。",
                    onLogin = { navigator.navigate(Login) },
                )
            }
        } else if (displayTabs.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = colors.accent)
            }
        } else {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                key = { page -> displayTabs.getOrNull(page)?.type ?: page },
            ) { page ->
                val tab = displayTabs.getOrNull(page) ?: return@HorizontalPager
                val state = tabStates.getOrPut(tab.type) { HistoryTabState() }
                val isActive = tab.type == historyType
                val pageSemantics = if (isActive) Modifier else Modifier.clearAndSetSemantics { }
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
                                        val target = displayTabs.indexOfFirst { it.type == tab.type }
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
                                    onLoadMore = { loadMore(tab.type, state) },
                                )
                            }
                            LazyColumn(
                                state = state.listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = padding.calculateTopPadding() + 8.dp,
                                    bottom = padding.calculateBottomPadding() + 24.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (pauseStatus) {
                                    item(key = "history_paused") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 2.dp)
                                                .hyperOsControlSurface(shape = Corners.full)
                                                .heightIn(min = 48.dp)
                                                .clickable(enabled = !pauseBusy, role = Role.Button) { togglePause(false) }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "已暂停记录观看历史",
                                                style = TextStyles.caption,
                                                color = colors.text,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = if (pauseBusy) "处理中…" else "恢复",
                                                style = TextStyles.chip,
                                                color = colors.textSecondary,
                                            )
                                        }
                                    }
                                }
                                if (pauseError != null) {
                                    item(key = "history_pause_error") {
                                        Text(
                                            text = pauseError.orEmpty(),
                                            style = TextStyles.caption,
                                            color = colors.warning,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        )
                                    }
                                }
                                if (message != null) {
                                    item(key = "history_message") {
                                        Text(
                                            text = message.orEmpty(),
                                            style = TextStyles.caption,
                                            color = if (messageIsError) colors.warning else colors.textSecondary,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        )
                                    }
                                }
                                if (state.refreshing) {
                                    item(key = "history_refreshing") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.height(4.dp))
                                            Text("正在刷新…", style = TextStyles.caption, color = colors.textSecondary)
                                        }
                                    }
                                }
                                if (state.items.isEmpty() && !state.loading && state.error == null) {
                                    item(key = "history_empty") {
                                        LibraryEmptyState(
                                            title = "暂无观看记录",
                                            message = "观看视频后会在这里显示历史记录与本地播放进度。",
                                        )
                                    }
                                }
                                items(state.items, key = { entryKey(it) }) { entry ->
                                    val key = entryKey(entry)
                                    val watched = entry.progressSeconds < 0L
                                    val progress = if (watched) {
                                        1f
                                    } else {
                                        progressFraction(entry.effectiveProgressMs, entry.effectiveDurationMs)
                                    }
                                    val upName = entry.authorName?.takeIf { it.isNotBlank() }
                                    val metaParts = buildList {
                                        if (entry.business == "live") add("直播")
                                        if (entry.business == "pgc") add("番剧")
                                        if (watched) {
                                            add("已看完")
                                        } else if (entry.effectiveProgressMs > 0L) {
                                            add("观看至 ${formatLibraryDuration(entry.effectiveProgressMs / 1000L)}")
                                        }
                                        if (entry.viewedAt > 0L) add(formatLibraryDate(entry.viewedAt))
                                    }
                                    LibraryRowCard(
                                        title = entry.title,
                                        coverUrl = entry.cover,
                                        durationSeconds = entry.durationSeconds.takeIf { it > 0L },
                                        author = upName,
                                        meta = metaParts.joinToString(" · "),
                                        progress = progress,
                                        selected = key in state.selected,
                                        selectionMode = state.selectionMode,
                                        badgeText = if (entry.localUpdatedAt != null) "本地进度" else null,
                                        trailing = if (!state.selectionMode) {
                                            {
                                                var itemMenuExpanded by remember(key) { mutableStateOf(false) }
                                                androidx.compose.foundation.layout.Box {
                                                    GlassIconButton(
                                                        icon = BiliIcons.MoreVert,
                                                        contentDescription = "更多操作",
                                                        enabled = !busy,
                                                        onClick = { itemMenuExpanded = true },
                                                    )
                                                    GlassDropdownMenu(
                                                        expanded = itemMenuExpanded,
                                                        onDismissRequest = { itemMenuExpanded = false },
                                                    ) {
                                                        GlassDropdownItem(
                                                            text = "删除记录",
                                                            destructive = true,
                                                            onClick = {
                                                                itemMenuExpanded = false
                                                                deleteEntries(listOf(entry), state)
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
                                                state.selected = if (key in state.selected) {
                                                    state.selected - key
                                                } else {
                                                    state.selected + key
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
                                                historyEntryDestination(entry, startMs)?.let(navigator::navigate)
                                            }
                                        },
                                    )
                                }
                                item(key = "history_footer") {
                                    LibraryLoadMoreFooter(
                                        loadingMore = state.loadingMore,
                                        appendError = state.appendError,
                                        hasMore = state.hasMore,
                                        onLoadMore = { loadMore(tab.type, state) },
                                        onRetryAppend = {
                                            state.appendError = null
                                            loadMore(tab.type, state)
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
            title = "清空历史记录",
            message = "将清空当前历史记录账号下的全部观看历史，此操作不可撤销。",
            confirmLabel = "清空",
            onConfirm = {
                confirmClear = false
                activeState?.let { clearAll(it) }
            },
            onDismiss = { confirmClear = false },
            destructive = true,
        )
    }
}

@Composable
private fun HistoryUnderlineTabBar(
    tabs: List<HistoryTab>,
    selectedType: String,
    onSelect: (String) -> Unit,
) {
    if (tabs.isEmpty()) return
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            tabs.forEach { tab ->
                val selected = tab.type == selectedType
                val interaction = remember(tab.type) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .selectable(
                            selected = selected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(tab.type) },
                        ),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.name.ifBlank { tab.type },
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
