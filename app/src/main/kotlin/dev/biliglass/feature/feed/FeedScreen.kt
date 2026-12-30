package dev.biliglass.feature.feed

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.interaction.InteractionFolder
import dev.biliglass.data.interaction.InteractionRepository
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionSnapshot
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.scaffold.PullRefreshBox
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalTextScale
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.search.canPersistBlockOwner
import dev.biliglass.feature.search.canPersistNotInterested
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Paginated feed with independent per-viewmodel state. Recommendation uses the compact two-column
 * grid; hot and future discovery channels reuse the same pagination contract with row cards.
 */
@Composable
fun FeedScreen(
    viewModel: FeedViewModel,
    onOpenVideo: (FeedItem) -> Unit,
    scaffoldPadding: PaddingValues,
    anchorStore: FeedAnchorStore,
    modifier: Modifier = Modifier,
    layoutMode: FeedLayoutMode = FeedLayoutMode.Grid,
    testTag: String = "home_feed",
    header: (@Composable () -> Unit)? = null,
    refreshSignal: Boolean = false,
    onRefreshHandled: () -> Unit = {},
    onAnchorChanged: ((Int, String?, Int) -> Unit)? = null,
    onPersistNotInterested: (suspend (FeedItem) -> Result<Unit>)? = null,
    onPersistBlockOwner: (suspend (FeedItem) -> Result<Unit>)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val app = context.applicationContext as? BiliGlassApp
    val navigator = LocalNavigator.current
    val latestNavigator = rememberUpdatedState(navigator)
    val deviceSettingsFlow = remember(app) {
        app?.preferencesStore?.deviceSettings ?: MutableStateFlow(DeviceSettings())
    }
    val deviceSettings by deviceSettingsFlow.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val sessionsFlow: StateFlow<Map<AccountRole, SessionSnapshot>> = remember(app) {
        app?.accountStore?.sessions ?: MutableStateFlow<Map<AccountRole, SessionSnapshot>>(emptyMap())
    }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val mainSession = sessions[AccountRole.Main]
    val loggedIn = mainSession?.isAuthenticated == true
    val mainAccountId = mainSession?.accountId
    val interactionRepository = remember(app) {
        app?.let { InteractionRepository(it.apiClient, it.accountStore) }
    }
    val libraryRepository = remember(app) {
        app?.let {
            LibraryRepository(
                api = it.apiClient,
                accountStore = it.accountStore,
                cacheDir = File(it.filesDir, "library"),
                httpClients = it.httpClients,
            )
        }
    }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var restored by remember(viewModel) { mutableStateOf(false) }
    var dismissedIds by remember(viewModel) { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember(viewModel) { mutableStateOf<String?>(null) }
    var favoriteTarget by remember(viewModel) { mutableStateOf<FeedItem?>(null) }
    var favoriteFolders by remember(viewModel) { mutableStateOf<List<InteractionFolder>?>(null) }
    var favoriteSelection by remember(viewModel) { mutableStateOf<Set<Long>>(emptySet()) }
    var favoriteLoading by remember(viewModel) { mutableStateOf(false) }
    var favoriteError by remember(viewModel) { mutableStateOf<String?>(null) }
    var favoriteSaving by remember(viewModel) { mutableStateOf(false) }
    var favoriteMessage by remember(viewModel) { mutableStateOf<String?>(null) }
    var favoriteReloadKey by remember(viewModel) { mutableStateOf(0) }
    val visibleItems = remember(state.items, dismissedIds) {
        if (dismissedIds.isEmpty()) state.items else state.items.filterNot { it.occurrenceId in dismissedIds }
    }
    val headerOffset = if (header != null) 1 else 0
    val largeText = LocalTextScale.current > 1.3f

    LaunchedEffect(feedbackError) {
        if (feedbackError != null) {
            delay(3000L)
            feedbackError = null
        }
    }

    fun handleFeedback(item: FeedItem, blockOwner: Boolean) {
        val key = item.occurrenceId
        val persist = if (blockOwner) onPersistBlockOwner else onPersistNotInterested
        if (persist == null) return
        dismissedIds = dismissedIds + key
        coroutineScope.launch {
            val result = runCatching { persist(item) }.getOrElse { Result.failure(it) }
            if (result.isFailure) {
                dismissedIds = dismissedIds - key
                feedbackError = "反馈保存失败，请重试"
            } else {
                feedbackError = null
            }
        }
    }

    fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun requireLogin(): Boolean {
        if (loggedIn) return true
        showToast("请先登录")
        latestNavigator.value.navigate(Login)
        return false
    }

    fun handleLater(item: FeedItem) {
        if (!requireLogin()) return
        val repository = libraryRepository ?: return
        coroutineScope.launch {
            val inLater = try {
                when (val check = repository.isInLater(aid = item.aid, bvid = item.bvid)) {
                    is ApiResult.Success -> check.value
                    is ApiResult.Failure -> {
                        showToast("稍后再看状态查询失败：${check.error.message}")
                        return@launch
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                showToast(error.message?.takeIf { it.isNotBlank() } ?: "稍后再看状态查询失败")
                return@launch
            }
            val outcome = try {
                if (inLater) {
                    repository.removeFromLaterVideo(aid = item.aid, bvid = item.bvid)
                } else {
                    repository.addToLater(aid = item.aid, bvid = item.bvid)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                showToast(error.message?.takeIf { it.isNotBlank() } ?: "稍后再看操作失败，请重试")
                return@launch
            }
            val message = when (outcome) {
                is WriteOutcome.Confirmed -> if (inLater) "已从稍后再看移除" else "已加入稍后再看"
                is WriteOutcome.Rejected -> outcome.error.message
                is WriteOutcome.Uncertain ->
                    (if (inLater) "移除稍后再看结果未确认：" else "加入稍后再看结果未确认：") +
                        outcome.error.message
            }
            showToast(message)
        }
    }

    fun openFavoriteDialog(item: FeedItem) {
        if (!requireLogin()) return
        favoriteFolders = null
        favoriteSelection = emptySet()
        favoriteError = null
        favoriteMessage = null
        favoriteSaving = false
        favoriteLoading = true
        favoriteReloadKey = 0
        favoriteTarget = item
    }

    fun confirmFavorite() {
        val target = favoriteTarget ?: return
        val repository = interactionRepository ?: return
        if (favoriteSaving) return
        val folders = favoriteFolders.orEmpty()
        val addIds = folders.filter { it.id in favoriteSelection && !it.contains }.map { it.id }
        val removeIds = folders.filter { it.id !in favoriteSelection && it.contains }.map { it.id }
        if (addIds.isEmpty() && removeIds.isEmpty()) {
            favoriteTarget = null
            return
        }
        favoriteSaving = true
        favoriteMessage = null
        coroutineScope.launch {
            val outcome = try {
                repository.favorite(
                    aid = target.aid,
                    bvid = target.bvid,
                    addMediaIds = addIds,
                    removeMediaIds = removeIds,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                favoriteSaving = false
                favoriteMessage = error.message?.takeIf { it.isNotBlank() } ?: "收藏失败，请重试"
                return@launch
            }
            favoriteSaving = false
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    favoriteTarget = null
                    showToast(if (outcome.value) "已收藏" else "已取消收藏")
                }
                is WriteOutcome.Rejected -> favoriteMessage = outcome.error.message
                is WriteOutcome.Uncertain -> favoriteMessage = "收藏结果未确认：${outcome.error.message}"
            }
        }
    }

    fun shareVideo(item: FeedItem) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, videoShareLink(item))
        }
        val opened = runCatching {
            context.startActivity(Intent.createChooser(intent, "分享视频"))
        }.isSuccess
        if (!opened) showToast("无法调起系统分享")
    }

    fun peekActionsFor(item: FeedItem): VideoPeekActions {
        val hasVideoId = (item.aid ?: 0L) > 0L || !item.bvid.isNullOrBlank()
        val ownerMid = item.ownerMid?.takeIf { it > 0L }
        return VideoPeekActions(
            onOpen = { onOpenVideo(item) },
            onLater = if (hasVideoId) {
                { handleLater(item) }
            } else {
                null
            },
            onFavorite = if (hasVideoId) {
                { openFavoriteDialog(item) }
            } else {
                null
            },
            onShare = { shareVideo(item) },
            onSearchOwner = ownerMid?.let { mid ->
                {
                    latestNavigator.value.navigate(
                        MemberSearch(mid = mid, name = item.ownerName),
                    )
                }
            },
            onNotInterested = onPersistNotInterested?.takeIf { item.canPersistNotInterested() }?.let {
                { handleFeedback(item, blockOwner = false) }
            },
            onBlockOwner = onPersistBlockOwner?.takeIf { item.canPersistBlockOwner() }?.let {
                { handleFeedback(item, blockOwner = true) }
            },
            onLoginRequired = { latestNavigator.value.navigate(Login) },
        )
    }

    LaunchedEffect(favoriteTarget, favoriteReloadKey) {
        val target = favoriteTarget ?: return@LaunchedEffect
        val repository = interactionRepository
        if (repository == null) {
            favoriteLoading = false
            favoriteError = "收藏夹不可用"
            return@LaunchedEffect
        }
        favoriteLoading = true
        favoriteError = null
        try {
            when (val result = repository.favoriteFolders(aid = target.aid, bvid = target.bvid)) {
                is ApiResult.Success -> {
                    favoriteFolders = result.value
                    favoriteSelection = result.value.filter { it.contains }.map { it.id }.toSet()
                }
                is ApiResult.Failure -> {
                    favoriteFolders = null
                    favoriteError = result.error.message
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            favoriteFolders = null
            favoriteError = error.message?.takeIf { it.isNotBlank() } ?: "收藏夹加载失败"
        } finally {
            favoriteLoading = false
        }
    }

    if (refreshSignal) {
        LaunchedEffect(refreshSignal) {
            viewModel.refresh()
            onRefreshHandled()
        }
    }

    // Restore the channel's own anchor once its first page is available.
    LaunchedEffect(viewModel, visibleItems.isNotEmpty(), restored) {
        if (restored || visibleItems.isEmpty()) return@LaunchedEffect
        val target = resolveAnchor(visibleItems, anchorStore.index, anchorStore.id, anchorStore.offset)
        if (target.index != 0 || target.offset != 0) {
            val targetIndex = target.index + headerOffset
            if (layoutMode == FeedLayoutMode.Grid) {
                gridState.scrollToItem(targetIndex, target.offset)
            } else {
                listState.scrollToItem(targetIndex, target.offset)
            }
        }
        restored = true
        anchorStore.restored = true
    }

    // Save the anchor whenever the active list settles; each channel has its own store.
    LaunchedEffect(viewModel, layoutMode, visibleItems.size) {
        val scrolling = {
            if (layoutMode == FeedLayoutMode.Grid) gridState.isScrollInProgress else listState.isScrollInProgress
        }
        val firstIndex = {
            if (layoutMode == FeedLayoutMode.Grid) gridState.firstVisibleItemIndex else listState.firstVisibleItemIndex
        }
        val firstOffset = {
            if (layoutMode == FeedLayoutMode.Grid) gridState.firstVisibleItemScrollOffset else listState.firstVisibleItemScrollOffset
        }
        snapshotFlow { Triple(firstIndex(), firstOffset(), scrolling()) }
            .distinctUntilChanged()
            .collect { (index, offset, isScrolling) ->
                if (!isScrolling && visibleItems.isNotEmpty() && restored) {
                    val clamped = (index - headerOffset).coerceAtLeast(0).coerceIn(0, visibleItems.lastIndex)
                    anchorStore.index = clamped
                    anchorStore.id = visibleItems[clamped].occurrenceId
                    anchorStore.offset = if (index < headerOffset) 0 else offset
                    onAnchorChanged?.invoke(clamped, anchorStore.id, anchorStore.offset)
                }
            }
    }

    // Single near-end trigger for the next page; the controller itself is single-flight.
    LaunchedEffect(viewModel, layoutMode, visibleItems.size, state.hasMore, state.appending, state.refreshing) {
        snapshotFlow {
            if (layoutMode == FeedLayoutMode.Grid) {
                gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            } else {
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            }
        }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && visibleItems.isNotEmpty() && last >= headerOffset + visibleItems.size - 5) {
                    viewModel.loadNext()
                }
            }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthDp = maxWidth.value
        val gutterValue = gutterFor(widthDp)
        val gutter = gutterValue.dp
        PullRefreshBox(
            refreshing = state.refreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize(),
            indicatorTop = scaffoldPadding.calculateTopPadding() + 8.dp,
            indicatorBackground = ExtendedTheme.colors.card,
            indicatorContent = ExtendedTheme.colors.accent,
        ) {
            when {
                state.initialLoading && visibleItems.isEmpty() -> {
                    Box(
                        Modifier.fillMaxSize().padding(
                            top = scaffoldPadding.calculateTopPadding(),
                            bottom = scaffoldPadding.calculateBottomPadding(),
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = ExtendedTheme.colors.accent)
                    }
                }
                state.initialError != null && visibleItems.isEmpty() -> {
                    CenteredState(
                        message = state.initialError?.message ?: "加载失败",
                        top = scaffoldPadding.calculateTopPadding(),
                        bottom = scaffoldPadding.calculateBottomPadding(),
                    ) {
                        GlassButton(text = "重试", onClick = { viewModel.retryInitial() })
                    }
                }
                visibleItems.isEmpty() -> {
                    CenteredState(
                        message = if (state.hasMore) "当前内容已被过滤" else "暂无内容",
                        top = scaffoldPadding.calculateTopPadding(),
                        bottom = scaffoldPadding.calculateBottomPadding(),
                    ) {
                        if (state.hasMore) {
                            GlassButton(text = "继续加载", onClick = { viewModel.retryAppend() })
                        } else {
                            GlassButton(text = "刷新", onClick = { viewModel.refresh() }, prominent = false)
                        }
                    }
                }
                layoutMode == FeedLayoutMode.Grid -> {
                    val columns = gridColumnsFor(
                        widthDp = widthDp,
                        gutterDp = gutterValue,
                        minCardWidthDp = deviceSettings.cardWidthDp.takeIf { it > 0 }?.toFloat() ?: 156f,
                        largeText = largeText,
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier
                            .fillMaxSize()
                            .pageScroll(gridState)
                            .testTag(testTag),
                        contentPadding = PaddingValues(
                            start = gutter,
                            end = gutter,
                            top = scaffoldPadding.calculateTopPadding() + 12.dp,
                            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (header != null) {
                            item(
                                key = "feed_header",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "feed_header",
                            ) { header() }
                        }
                        items(
                            items = visibleItems,
                            key = { it.occurrenceId },
                            contentType = { "feed_card_${it.kind.name}" },
                        ) { item ->
                            VideoCard(
                                item = item,
                                onClick = { onOpenVideo(item) },
                                onNotInterested = onPersistNotInterested?.takeIf { item.canPersistNotInterested() }?.let {
                                    { handleFeedback(item, blockOwner = false) }
                                },
                                onBlockOwner = onPersistBlockOwner?.takeIf { item.canPersistBlockOwner() }?.let {
                                    { handleFeedback(item, blockOwner = true) }
                                },
                                peekActions = peekActionsFor(item),
                                accountId = mainAccountId,
                            )
                        }
                        item(
                            key = "feed_footer",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "feed_footer",
                        ) {
                            FeedFooter(state = state, onRetry = { viewModel.retryAppend() })
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .pageScroll(listState)
                            .testTag(testTag),
                        contentPadding = PaddingValues(
                            start = gutter,
                            end = gutter,
                            top = scaffoldPadding.calculateTopPadding() + 12.dp,
                            bottom = scaffoldPadding.calculateBottomPadding() + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (header != null) {
                            item(key = "feed_header", contentType = "feed_header") { header() }
                        }
                        items(
                            items = visibleItems,
                            key = { it.occurrenceId },
                            contentType = { "feed_row_${it.kind.name}" },
                        ) { item ->
                            VideoRowCard(
                                item = item,
                                onClick = { onOpenVideo(item) },
                                onNotInterested = onPersistNotInterested?.takeIf { item.canPersistNotInterested() }?.let {
                                    { handleFeedback(item, blockOwner = false) }
                                },
                                onBlockOwner = onPersistBlockOwner?.takeIf { item.canPersistBlockOwner() }?.let {
                                    { handleFeedback(item, blockOwner = true) }
                                },
                                peekActions = peekActionsFor(item),
                                accountId = mainAccountId,
                            )
                        }
                        item(key = "feed_footer", contentType = "feed_footer") {
                            FeedFooter(state = state, onRetry = { viewModel.retryAppend() })
                        }
                    }
                }
            }
            val banner = feedbackError ?: state.initialError
                ?.takeIf { visibleItems.isNotEmpty() }
                ?.message
            if (banner != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = scaffoldPadding.calculateBottomPadding() + 8.dp,
                        )
                        .clip(Corners.lg)
                        .background(ExtendedTheme.colors.card)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = banner,
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.accent,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.initialError != null && feedbackError == null) {
                        GlassButton(
                            text = "重试",
                            onClick = { viewModel.retryInitial() },
                            prominent = false,
                        )
                    }
                }
            }
        }
    }

    val favoriteDialogTarget = favoriteTarget
    if (favoriteDialogTarget != null) {
        FavoriteFolderDialog(
            folders = favoriteFolders,
            selection = favoriteSelection,
            loading = favoriteLoading,
            saving = favoriteSaving,
            error = favoriteError,
            message = favoriteMessage,
            onToggle = { id ->
                favoriteSelection = if (id in favoriteSelection) {
                    favoriteSelection - id
                } else {
                    favoriteSelection + id
                }
            },
            onRetry = { favoriteReloadKey++ },
            onDismiss = {
                if (!favoriteSaving) favoriteTarget = null
            },
            onConfirm = { confirmFavorite() },
        )
    }
}

@Composable
private fun FavoriteFolderDialog(
    folders: List<InteractionFolder>?,
    selection: Set<Long>,
    loading: Boolean,
    saving: Boolean,
    error: String?,
    message: String?,
    onToggle: (Long) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    dev.biliglass.designsystem.components.GlassDialog(
        title = "选择收藏夹",
        subtitle = "勾选加入收藏夹，取消勾选将移出",
        onDismiss = onDismiss,
        dismissEnabled = !saving,
        scrollable = false,
        actions = {
            GlassButton(text = "取消", enabled = !saving, prominent = false, onClick = onDismiss)
            GlassButton(
                text = if (saving) "提交中…" else "确认",
                enabled = !saving && !loading && error == null && !folders.isNullOrEmpty(),
                onClick = onConfirm,
            )
        },
    ) {
        when {
            loading -> Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = colors.accent)
            }
            error != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "收藏夹加载失败：$error",
                    style = TextStyles.caption,
                    color = colors.warning,
                )
                GlassButton(text = "重试", prominent = false, onClick = onRetry)
            }
            folders.isNullOrEmpty() -> Text(
                text = "暂无可用收藏夹，请先在收藏夹页面创建。",
                style = TextStyles.caption,
                color = colors.textSecondary,
            )
            else -> {
                val list = folders.orEmpty()
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(list, key = { it.id }) { folder ->
                        val checked = folder.id in selection
                        val canToggle = !saving && (checked || !folder.isFull)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(enabled = canToggle) { onToggle(folder.id) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            dev.biliglass.designsystem.components.GlassCheckbox(
                                checked = checked,
                                onCheckedChange = null,
                                enabled = canToggle,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.title,
                                    style = TextStyles.bodyCompact,
                                    color = if (canToggle) colors.text else colors.textDisabled,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${folder.mediaCount} 个内容 · " +
                                        (if (folder.isPublic) "公开" else "私密") +
                                        if (!checked && folder.isFull) " · 已满" else "",
                                    style = TextStyles.footnote,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        message?.let { text ->
            Text(text = text, style = TextStyles.caption, color = colors.warning)
        }
    }
}

@Composable
private fun CenteredState(
    message: String,
    top: Dp,
    bottom: Dp,
    action: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = top, bottom = bottom, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = TextStyles.body,
            color = ExtendedTheme.colors.textSecondary,
        )
        Spacer(Modifier.heightIn(min = 12.dp))
        action()
    }
}

@Composable
private fun FeedFooter(state: FeedUiState, onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouchTarget).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            state.appending -> CircularProgressIndicator(
                modifier = Modifier.heightIn(max = 28.dp),
                strokeWidth = 2.dp,
                color = ExtendedTheme.colors.accent,
            )
            state.appendError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = state.appendError.message,
                    style = TextStyles.caption,
                    color = ExtendedTheme.colors.textSecondary,
                )
                GlassButton(text = "重试", onClick = onRetry, prominent = false)
            }
            state.cursorStalled -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("加载受阻，游标未推进", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                GlassButton(text = "重试", onClick = onRetry, prominent = false)
            }
            state.canRetryAppend -> GlassButton(text = "继续加载", onClick = onRetry, prominent = false)
            !state.hasMore -> Text(
                text = "没有更多了",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
        }
    }
}
