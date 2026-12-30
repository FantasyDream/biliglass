package dev.biliglass.feature.library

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.library.CollectionVideoEntry
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.library.SubscriptionEntry
import dev.biliglass.data.library.SubscriptionKind
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private data class SubscriptionVideoItem(
    val id: Long,
    val bvid: String?,
    val aid: Long?,
    val title: String,
    val cover: String?,
    val durationSeconds: Long,
    val firstCid: Long? = null,
)

private class SubscriptionListState {
    var items by mutableStateOf<List<SubscriptionEntry>>(emptyList())
    var total by mutableIntStateOf(0)
    var page by mutableIntStateOf(0)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(true)
    var refreshing by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var appendError by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var messageIsError by mutableStateOf(false)
    var reloadTick by mutableIntStateOf(0)
    var generation by mutableIntStateOf(0)
}

private fun SubscriptionEntry.subscriptionKind(): SubscriptionKind = when (kind) {
    "bangumi" -> SubscriptionKind.Bangumi
    "cinema" -> SubscriptionKind.Cinema
    else -> SubscriptionKind.Collection
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubscriptionsPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val repo = remember(app) {
        LibraryRepository(app.apiClient, app.accountStore, File(app.filesDir, "library"), httpClients = app.httpClients)
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val loggedIn = main?.isAuthenticated == true
    val accountId = main?.accountId
    val epoch = main?.epoch ?: 0L
    val listStates = remember { SubscriptionKind.entries.associateWith { SubscriptionListState() } }
    val pagerState = rememberPagerState(initialPage = 0) { SubscriptionKind.entries.size }
    val selectedKind = SubscriptionKind.entries[pagerState.currentPage.coerceIn(0, SubscriptionKind.entries.lastIndex)]

    var busy by remember { mutableStateOf(false) }
    var pendingUnsubscribe by remember { mutableStateOf<SubscriptionEntry?>(null) }

    var detailEntry by remember { mutableStateOf<SubscriptionEntry?>(null) }
    var detailItems by remember { mutableStateOf<List<SubscriptionVideoItem>>(emptyList()) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailLoadingMore by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var detailAppendError by remember { mutableStateOf<String?>(null) }
    var detailPage by remember { mutableStateOf(0) }
    var detailHasMore by remember { mutableStateOf(false) }
    var detailReloadTick by remember { mutableIntStateOf(0) }

    fun loadMore(kind: SubscriptionKind, state: SubscriptionListState) {
        if (state.loadingMore || state.loading || !state.hasMore || state.appendError != null) return
        val nextPage = state.page + 1
        val expectedGeneration = state.generation
        state.loadingMore = true
        scope.launch {
            try {
                val result = try {
                    repo.loadSubscriptions(kind, nextPage, AccountRole.Main)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (state.generation != expectedGeneration) return@launch
                when (result) {
                    is ApiResult.Success -> {
                        val existing = state.items.map { it.id }.toSet()
                        state.items = state.items + result.value.items.filterNot { it.id in existing }
                        state.total = result.value.total
                        state.page = nextPage
                        state.hasMore = result.value.hasMore && result.value.items.isNotEmpty()
                        state.appendError = null
                    }
                    is ApiResult.Failure -> state.appendError = result.error.message
                    null -> state.appendError = "加载更多失败，请重试"
                }
            } finally {
                state.loadingMore = false
            }
        }
    }

    fun loadDetailMore() {
        val entry = detailEntry ?: return
        if (detailLoadingMore || detailLoading || !detailHasMore) return
        val nextPage = detailPage + 1
        detailLoadingMore = true
        detailAppendError = null
        scope.launch {
            try {
                if (entry.type == 11) {
                    val result = try {
                        repo.loadFavContent(entry.id, nextPage, role = AccountRole.Main)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                    if (detailEntry?.id != entry.id) return@launch
                    when (result) {
                        is ApiResult.Success -> {
                            val mapped = result.value.items.map { media ->
                                SubscriptionVideoItem(
                                    id = media.id,
                                    bvid = media.bvid,
                                    aid = media.id.takeIf { media.type == 2 && it > 0L },
                                    title = media.title,
                                    cover = media.cover,
                                    durationSeconds = media.durationSeconds,
                                    firstCid = media.firstCid,
                                )
                            }
                            val existing = detailItems.map { it.id to it.bvid }.toSet()
                            detailItems = detailItems + mapped.filterNot { (it.id to it.bvid) in existing }
                            detailPage = nextPage
                            detailHasMore = result.value.hasMore && result.value.items.isNotEmpty()
                        }
                        is ApiResult.Failure -> detailAppendError = result.error.message
                        null -> detailAppendError = "加载更多失败，请重试"
                    }
                } else {
                    val result = try {
                        repo.loadCollectionVideos(entry.id, nextPage, AccountRole.Main)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                    if (detailEntry?.id != entry.id) return@launch
                    when (result) {
                        is ApiResult.Success -> {
                            val mapped = result.value.items.map { video -> video.toSubscriptionVideoItem() }
                            val existing = detailItems.map { it.id to it.bvid }.toSet()
                            detailItems = detailItems + mapped.filterNot { (it.id to it.bvid) in existing }
                            detailPage = nextPage
                            detailHasMore = result.value.hasMore && result.value.items.isNotEmpty()
                        }
                        is ApiResult.Failure -> detailAppendError = result.error.message
                        null -> detailAppendError = "加载更多失败，请重试"
                    }
                }
            } finally {
                detailLoadingMore = false
            }
        }
    }

    LaunchedEffect(detailEntry?.id, detailEntry?.kind, detailReloadTick, accountId, epoch) {
        val entry = detailEntry ?: return@LaunchedEffect
        detailLoading = true
        detailError = null
        detailAppendError = null
        detailItems = emptyList()
        detailPage = 0
        detailHasMore = false
        if (entry.kind == "bangumi" || entry.kind == "cinema") {
            detailLoading = false
            return@LaunchedEffect
        }
        try {
            if (entry.type == 11) {
                val result = try {
                    repo.loadFavContent(entry.id, 1, role = AccountRole.Main)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (detailEntry?.id != entry.id) return@LaunchedEffect
                when (result) {
                    is ApiResult.Success -> {
                        detailItems = result.value.items.map { media ->
                            SubscriptionVideoItem(
                                id = media.id,
                                bvid = media.bvid,
                                aid = media.id.takeIf { media.type == 2 && it > 0L },
                                title = media.title,
                                cover = media.cover,
                                durationSeconds = media.durationSeconds,
                                firstCid = media.firstCid,
                            )
                        }
                        detailPage = 1
                        detailHasMore = result.value.hasMore && result.value.items.isNotEmpty()
                    }
                    is ApiResult.Failure -> detailError = result.error.message
                    null -> detailError = "合集内容加载失败"
                }
            } else {
                val result = try {
                    repo.loadCollectionVideos(entry.id, 1, AccountRole.Main)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (detailEntry?.id != entry.id) return@LaunchedEffect
                when (result) {
                    is ApiResult.Success -> {
                        detailItems = result.value.items.map { it.toSubscriptionVideoItem() }
                        detailPage = 1
                        detailHasMore = result.value.hasMore && result.value.items.isNotEmpty()
                    }
                    is ApiResult.Failure -> detailError = result.error.message
                    null -> detailError = "合集内容加载失败"
                }
            }
        } finally {
            detailLoading = false
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("订阅") },
                actionsInCapsule = false,
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { navigator.navigateUp() },
                    )
                },
                actions = {
                    if (loggedIn) {
                        val activeState = listStates.getValue(selectedKind)
                        GlassIconButton(
                            icon = BiliIcons.Refresh,
                            contentDescription = "刷新订阅",
                            enabled = !activeState.loading && !activeState.refreshing,
                            onClick = { activeState.reloadTick++ },
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (accountId == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                LibraryLoginRequiredCard(
                    message = "查看订阅的合集、番剧和影视。",
                    onLogin = { navigator.navigate(Login) },
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
            ) {
                SubscriptionUnderlineTabs(
                    selected = selectedKind,
                    enabled = !busy,
                    onSelect = { entry ->
                        if (entry != selectedKind) {
                            scope.launch { pagerState.animateScrollToPage(entry.ordinal) }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    key = { page -> SubscriptionKind.entries[page].name },
                ) { page ->
                    val pageKind = SubscriptionKind.entries[page]
                    val pageState = listStates.getValue(pageKind)
                    val pageSemantics = if (page == pagerState.currentPage) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics { }
                    }
                    Box(modifier = pageSemantics.fillMaxSize()) {
                        SubscriptionKindPage(
                            kind = pageKind,
                            state = pageState,
                            accountId = accountId,
                            epoch = epoch,
                            active = page == pagerState.currentPage,
                            busy = busy,
                            repo = repo,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 2.dp,
                                bottom = padding.calculateBottomPadding() + 24.dp,
                            ),
                            onUnsubscribeRequest = { pendingUnsubscribe = it },
                            onOpenEntry = { entry ->
                                if (entry.kind == "bangumi" || entry.kind == "cinema") {
                                    navigator.navigate(BangumiDetail(seasonId = entry.id))
                                } else {
                                    detailEntry = entry
                                }
                            },
                            onLoadMore = ::loadMore,
                        )
                    }
                }
            }
        }
    }

    pendingUnsubscribe?.let { entry ->
        LibraryConfirmDialog(
            title = "取消订阅",
            message = "确定取消订阅「${entry.title}」吗？",
            confirmLabel = "取消订阅",
            onConfirm = {
                pendingUnsubscribe = null
                if (!busy) {
                    busy = true
                    val targetState = listStates.getValue(entry.subscriptionKind())
                    targetState.message = null
                    targetState.messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.unsubscribe(entry, AccountRole.Main)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                targetState.items = targetState.items.filterNot { it.id == entry.id }
                                targetState.total = (targetState.total - 1).coerceAtLeast(0)
                                targetState.message = "已取消订阅「${entry.title}」"
                                targetState.messageIsError = false
                            }
                            is WriteOutcome.Rejected -> {
                                targetState.message = "取消失败：${outcome.error.message}"
                                targetState.messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                targetState.message = "取消订阅结果未确认：${outcome.error.message}，正在刷新"
                                targetState.messageIsError = true
                                targetState.reloadTick++
                            }
                            null -> {
                                targetState.message = "取消失败，请重试"
                                targetState.messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
            onDismiss = { pendingUnsubscribe = null },
            destructive = true,
        )
    }

    detailEntry?.let { entry ->
        GlassDialog(
            title = entry.title,
            onDismiss = { detailEntry = null },
            scrollable = false,
            actions = {
                GlassButton(
                    text = "关闭",
                    onClick = { detailEntry = null },
                    prominent = false,
                )
                GlassButton(
                    text = "取消订阅",
                    enabled = !busy,
                    destructive = true,
                    onClick = {
                        pendingUnsubscribe = entry
                        detailEntry = null
                    },
                )
            },
        ) {
            when {
                detailLoading -> Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.padding(8.dp), color = colors.accent)
                }
                detailError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(detailError.orEmpty(), style = TextStyles.caption, color = colors.warning)
                    GlassTextButton(text = "重试", onClick = { detailReloadTick++ })
                }
                detailItems.isEmpty() -> Text(
                    text = "该合集暂无可用内容。",
                    style = TextStyles.bodyCompact,
                    color = colors.textSecondary,
                )
                else -> LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(detailItems, key = { "${it.id}@${it.bvid}" }) { video ->
                        SubscriptionVideoRow(
                            video = video,
                            onClick = {
                                detailEntry = null
                                if (video.bvid != null || video.aid != null) {
                                    navigator.navigate(
                                        VideoDetail(
                                            bvid = video.bvid,
                                            aid = video.aid,
                                            cid = video.firstCid,
                                        ),
                                    )
                                } else {
                                    navigator.navigate(BangumiDetail(seasonId = video.id))
                                }
                            },
                        )
                    }
                    if (detailAppendError != null) {
                        item(key = "detail_append_error") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = detailAppendError.orEmpty(),
                                    style = TextStyles.caption,
                                    color = colors.warning,
                                )
                                GlassButton(
                                    text = "重试",
                                    prominent = false,
                                    onClick = {
                                        detailAppendError = null
                                        loadDetailMore()
                                    },
                                )
                            }
                        }
                    } else if (detailHasMore) {
                        item(key = "detail_more") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (detailLoadingMore) {
                                    CircularProgressIndicator(modifier = Modifier.padding(8.dp), color = colors.accent)
                                } else {
                                    GlassButton(
                                        text = "加载更多",
                                        prominent = false,
                                        onClick = ::loadDetailMore,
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
private fun SubscriptionKindPage(
    kind: SubscriptionKind,
    state: SubscriptionListState,
    accountId: Long?,
    epoch: Long,
    active: Boolean,
    busy: Boolean,
    repo: LibraryRepository,
    contentPadding: PaddingValues,
    onUnsubscribeRequest: (SubscriptionEntry) -> Unit,
    onOpenEntry: (SubscriptionEntry) -> Unit,
    onLoadMore: (SubscriptionKind, SubscriptionListState) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val listState = rememberLazyListState()

    LaunchedEffect(accountId, epoch, kind, state.reloadTick, active) {
        if (accountId == null) {
            state.generation += 1
            state.items = emptyList()
            state.total = 0
            state.page = 0
            state.hasMore = false
            state.loading = false
            state.refreshing = false
            state.loadingMore = false
            state.error = null
            state.appendError = null
            return@LaunchedEffect
        }
        if (!active) return@LaunchedEffect
        state.generation += 1
        val expectedGeneration = state.generation
        val isRefresh = state.items.isNotEmpty()
        if (isRefresh) state.refreshing = true else state.loading = true
        state.error = null
        state.appendError = null
        try {
            val result = try {
                repo.loadSubscriptions(kind, 1, AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (state.generation != expectedGeneration) return@LaunchedEffect
            when (result) {
                is ApiResult.Success -> {
                    state.items = result.value.items
                    state.total = result.value.total
                    state.page = 1
                    state.hasMore = result.value.hasMore && result.value.items.isNotEmpty()
                    state.error = null
                    state.message = null
                    state.messageIsError = false
                }
                is ApiResult.Failure -> {
                    if (state.items.isEmpty()) {
                        state.error = result.error.message
                    } else {
                        state.message = "刷新失败：${result.error.message}"
                        state.messageIsError = true
                    }
                }
                null -> if (state.items.isEmpty()) {
                    state.error = "订阅列表加载失败"
                } else {
                    state.message = "刷新失败，请重试"
                    state.messageIsError = true
                }
            }
        } finally {
            state.loading = false
            state.refreshing = false
        }
    }

    LibraryLoadMoreEffect(
        listState = listState,
        itemCount = state.items.size,
        hasMore = state.hasMore,
        loading = state.loading || state.loadingMore,
        hasError = state.appendError != null,
        onLoadMore = { onLoadMore(kind, state) },
    )

    when {
        state.loading && state.items.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = colors.accent)
        }
        state.error != null && state.items.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            SubscriptionsErrorState(message = state.error.orEmpty(), onRetry = { state.reloadTick++ })
        }
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.Top,
        ) {
            item(key = "subs_summary_${kind.name}") {
                Text(
                    text = "共 ${state.total} 个${kind.label}订阅",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
            }
            if (state.refreshing) {
                item(key = "subs_refreshing") {
                    Text(
                        text = "正在刷新订阅…",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
            if (state.message != null) {
                item(key = "subs_message") {
                    Text(
                        text = state.message.orEmpty(),
                        style = TextStyles.caption,
                        color = if (state.messageIsError) colors.warning else colors.textSecondary,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
            }
            if (state.items.isEmpty() && !state.loading && state.error == null) {
                item(key = "subs_empty") {
                    SubscriptionsEmptyState(
                        title = "暂无${kind.label}订阅",
                        message = when (kind) {
                            SubscriptionKind.Collection -> "在哔哩哔哩收藏合集或播单后，会显示在这里。"
                            SubscriptionKind.Bangumi -> "追番后会显示在这里，点击可进入番剧详情。"
                            SubscriptionKind.Cinema -> "追剧后会显示在这里，点击可进入影视详情。"
                        },
                    )
                }
            }
            items(state.items, key = { it.id }) { entry ->
                val meta = buildList {
                    if (entry.isFinished) add("已完结")
                    if (entry.mediaCount > 0) add("${entry.mediaCount} 个内容")
                    if (entry.viewCount > 0L) add("${formatLibraryCount(entry.viewCount)} 播放")
                    if (entry.subtitle != null) add(entry.subtitle)
                    if (entry.updatedAt > 0L) add("更新于 ${formatLibraryDate(entry.updatedAt)}")
                }.joinToString(" · ")
                SubscriptionRow(
                    entry = entry,
                    meta = meta,
                    busy = busy,
                    onUnsubscribeRequest = { onUnsubscribeRequest(entry) },
                    onClick = { onOpenEntry(entry) },
                )
            }
            item(key = "subs_footer") {
                LibraryLoadMoreFooter(
                    loadingMore = state.loadingMore,
                    appendError = state.appendError,
                    hasMore = state.hasMore,
                    onLoadMore = { onLoadMore(kind, state) },
                    onRetryAppend = {
                        state.appendError = null
                        onLoadMore(kind, state)
                    },
                )
            }
        }
    }
}

@Composable
private fun SubscriptionUnderlineTabs(
    selected: SubscriptionKind,
    enabled: Boolean,
    onSelect: (SubscriptionKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            SubscriptionKind.entries.forEach { entry ->
                val isSelected = entry == selected
                val interaction = remember(entry) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = null,
                            enabled = enabled,
                            role = Role.Tab,
                            onClick = { onSelect(entry) },
                        ),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = entry.label,
                        style = TextStyles.label.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) colors.text else colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 7.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(
                                if (isSelected) colors.emphasis else Color.Transparent,
                                Corners.full,
                            ),
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun SubscriptionRow(
    entry: SubscriptionEntry,
    meta: String,
    busy: Boolean,
    onClick: () -> Unit,
    onUnsubscribeRequest: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember(entry.id) { MutableInteractionSource() }
    var rowMenuExpanded by remember(entry.id) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(interaction)
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryFolderCover(
                coverUrl = entry.cover,
                modifier = Modifier.width(112.dp).height(63.dp),
                fallbackText = entry.title,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.title.ifBlank { "未命名订阅" },
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!entry.authorName.isNullOrBlank()) {
                    Text(
                        text = entry.authorName,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
                        text = "取消订阅",
                        destructive = true,
                        onClick = {
                            if (!busy) {
                                rowMenuExpanded = false
                                onUnsubscribeRequest()
                            }
                        },
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun SubscriptionVideoRow(
    video: SubscriptionVideoItem,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember(video.id, video.bvid) { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(interaction)
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                LibraryFolderCover(
                    coverUrl = video.cover,
                    modifier = Modifier.width(96.dp).height(54.dp),
                    fallbackText = video.title,
                )
                if (video.durationSeconds > 0L) {
                    Text(
                        text = formatLibraryDuration(video.durationSeconds),
                        style = TextStyles.micro,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(Corners.xs)
                            .background(Color.Black.copy(alpha = 0.66f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = video.title.ifBlank { "未命名内容" },
                    style = TextStyles.bodyCompact,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = if (!video.bvid.isNullOrBlank()) video.bvid else video.aid?.let { "av$it" }
                if (!meta.isNullOrBlank()) {
                    Text(
                        text = meta,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = BiliIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun SubscriptionsEmptyState(
    title: String,
    message: String,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.title,
            color = colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = TextStyles.bodyCompact,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SubscriptionsErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            style = TextStyles.bodyCompact,
            color = colors.warning,
            textAlign = TextAlign.Center,
        )
        GlassButton(text = "重试", prominent = false, onClick = onRetry)
    }
}

private fun CollectionVideoEntry.toSubscriptionVideoItem(): SubscriptionVideoItem =
    SubscriptionVideoItem(
        id = id,
        bvid = bvid,
        aid = id.takeIf { it > 0L },
        title = title,
        cover = cover,
        durationSeconds = durationSeconds,
    )
