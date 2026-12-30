package dev.biliglass.feature.library

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.library.FavFolder
import dev.biliglass.data.library.FavMedia
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun FavoritesPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    val repo = remember(app) {
        LibraryRepository(app.apiClient, app.accountStore, File(app.filesDir, "library"), httpClients = app.httpClients)
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val loggedIn = main?.isAuthenticated == true

    var folders by remember { mutableStateOf<List<FavFolder>>(emptyList()) }
    var foldersLoading by remember { mutableStateOf(true) }
    var foldersRefreshing by remember { mutableStateOf(false) }
    var foldersError by remember { mutableStateOf<String?>(null) }
    var foldersTick by remember { mutableIntStateOf(0) }
    var loadedFoldersAccount by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedFolderId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedFolderTitle by rememberSaveable { mutableStateOf<String?>(null) }

    var selectedFolder by remember {
        mutableStateOf<FavFolder?>(
            selectedFolderId?.let { id ->
                FavFolder(id = id, title = selectedFolderTitle.orEmpty().ifBlank { "收藏夹" })
            },
        )
    }
    var folderInfo by remember { mutableStateOf<FavFolder?>(null) }
    var contentItems by remember { mutableStateOf<List<FavMedia>>(emptyList()) }
    var contentPage by remember { mutableStateOf(0) }
    var contentHasMore by remember { mutableStateOf(false) }
    var contentLoading by remember { mutableStateOf(false) }
    var contentRefreshing by remember { mutableStateOf(false) }
    var contentLoadingMore by remember { mutableStateOf(false) }
    var contentError by remember { mutableStateOf<String?>(null) }
    var contentAppendError by remember { mutableStateOf<String?>(null) }
    var contentTick by remember { mutableIntStateOf(0) }
    var loadedContentFolderId by remember { mutableStateOf<Long?>(null) }
    var keywordInput by remember { mutableStateOf("") }
    var appliedKeyword by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf("mtime") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedResources by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<FavFolder?>(null) }
    var pendingDeleteFolder by remember { mutableStateOf<FavFolder?>(null) }
    var pendingRemoveResource by remember { mutableStateOf<String?>(null) }
    var pendingDeleteResources by remember { mutableStateOf<List<String>?>(null) }
    var showMovePicker by remember { mutableStateOf(false) }
    var moveFolders by remember { mutableStateOf<List<FavFolder>>(emptyList()) }
    var moveFoldersLoading by remember { mutableStateOf(false) }
    var pendingMoveIsCopy by remember { mutableStateOf(false) }
    var showFolderSort by remember { mutableStateOf(false) }
    var showContentSort by remember { mutableStateOf(false) }
    var pendingCleanInvalid by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }

    val contentListState = rememberLazyListState()
    val folderListState = rememberLazyListState()

    fun openFolder(folder: FavFolder) {
        selectedFolderId = folder.id
        selectedFolderTitle = folder.title
        selectedFolder = folder
        folderInfo = folder
        loadedContentFolderId = null
        contentItems = emptyList()
        contentPage = 0
        contentHasMore = false
        contentLoading = false
        contentRefreshing = false
        contentLoadingMore = false
        contentError = null
        contentAppendError = null
        keywordInput = ""
        appliedKeyword = ""
        order = "mtime"
        selectionMode = false
        selectedResources = emptySet()
        pendingRemoveResource = null
        message = null
        messageIsError = false
        searchExpanded = false
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun closeFolder() {
        selectedFolderId = null
        selectedFolderTitle = null
        selectedFolder = null
        folderInfo = null
        contentItems = emptyList()
        contentPage = 0
        contentHasMore = false
        contentLoading = false
        contentRefreshing = false
        contentLoadingMore = false
        contentError = null
        contentAppendError = null
        selectionMode = false
        selectedResources = emptySet()
        pendingRemoveResource = null
        searchExpanded = false
        focusManager.clearFocus()
        keyboard?.hide()
        foldersTick++
    }

    fun closeSearch() {
        searchExpanded = false
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun loadMoreContent() {
        val folder = selectedFolder ?: return
        if (contentLoadingMore || contentLoading || !contentHasMore || contentAppendError != null) return
        val nextPage = contentPage + 1
        contentLoadingMore = true
        scope.launch {
            try {
                val result = try {
                    repo.loadFavContent(
                        mediaId = folder.id,
                        page = nextPage,
                        keyword = appliedKeyword,
                        order = order,
                        role = AccountRole.Main,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (selectedFolder?.id != folder.id) return@launch
                when (result) {
                    is ApiResult.Success -> {
                        val existing = contentItems.map { it.resourceKey }.toSet()
                        contentItems = contentItems + result.value.items.filterNot { it.resourceKey in existing }
                        contentPage = nextPage
                        contentHasMore = result.value.hasMore && result.value.items.isNotEmpty()
                        contentAppendError = null
                    }
                    is ApiResult.Failure -> contentAppendError = result.error.message
                    null -> contentAppendError = "加载更多失败，请重试"
                }
            } finally {
                contentLoadingMore = false
            }
        }
    }

    fun openContentSort() {
        val folder = selectedFolder ?: return
        if (busy) return
        if (appliedKeyword.isNotBlank()) {
            message = "请先清除搜索再调整收藏内容排序"
            messageIsError = true
            return
        }
        val info = folderInfo ?: folder
        if (info.mediaCount > 1000) {
            message = "收藏内容超过 1000 项，暂不支持自定义排序"
            messageIsError = true
            return
        }
        if (!contentHasMore) {
            if (contentItems.size <= 1) {
                message = "收藏内容不足 2 项，无需排序"
                messageIsError = true
            } else {
                showContentSort = true
            }
            return
        }
        busy = true
        message = "正在加载全部收藏内容以便排序…"
        messageIsError = false
        scope.launch {
            var all = contentItems
            var nextPage = contentPage + 1
            var more = contentHasMore
            var failure: String? = null
            while (more && all.size < 1000) {
                val result = try {
                    repo.loadFavContent(
                        mediaId = folder.id,
                        page = nextPage,
                        order = order,
                        role = AccountRole.Main,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                when (result) {
                    is ApiResult.Success -> {
                        val existing = all.map { it.resourceKey }.toSet()
                        all = all + result.value.items.filterNot { it.resourceKey in existing }
                        nextPage++
                        more = result.value.hasMore && result.value.items.isNotEmpty()
                    }
                    is ApiResult.Failure -> {
                        failure = result.error.message
                        break
                    }
                    null -> {
                        failure = "网络异常"
                        break
                    }
                }
            }
            if (failure == null) {
                contentItems = all
                contentPage = (nextPage - 1).coerceAtLeast(1)
                contentHasMore = more
                if (all.size > 1) {
                    showContentSort = true
                } else {
                    message = "收藏内容不足 2 项，无需排序"
                    messageIsError = true
                }
            } else {
                message = "加载全部收藏内容失败：$failure"
                messageIsError = true
            }
            busy = false
        }
    }

    fun removeResources(resources: List<String>) {
        val folder = selectedFolder ?: return
        if (resources.isEmpty() || busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.removeFavResources(folder.id, resources, AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    val removed = resources.toSet()
                    if (selectedFolder?.id == folder.id) {
                        contentItems = contentItems.filterNot { it.resourceKey in removed }
                        selectedResources = selectedResources - removed
                        val info = folderInfo
                        if (info != null) {
                            val updated = info.copy(mediaCount = (info.mediaCount - removed.size).coerceAtLeast(0))
                            folderInfo = updated
                            if (selectedFolder?.id == updated.id) selectedFolder = updated
                        }
                        if (selectedResources.isEmpty()) selectionMode = false
                    }
                    message = "已从收藏夹移除 ${removed.size} 个内容"
                }
                is WriteOutcome.Rejected -> {
                    message = "移除失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "移除结果未确认：${outcome.error.message}，正在刷新"
                    messageIsError = true
                    contentTick++
                }
                null -> {
                    message = "移除失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun moveSelected(target: FavFolder, isCopy: Boolean) {
        val folder = selectedFolder ?: return
        val resources = selectedResources.toList()
        if (resources.isEmpty() || busy) return
        val remaining = (target.capacity - target.mediaCount).coerceAtLeast(0)
        if (resources.size > remaining) {
            message = "目标收藏夹「${target.title}」剩余容量不足（剩余 $remaining 个）"
            messageIsError = true
            return
        }
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.moveFavResources(folder.id, target.id, resources, isCopy = isCopy, role = AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    val moved = resources.toSet()
                    val sameFolder = selectedFolder?.id == folder.id
                    if (sameFolder) {
                        if (!isCopy) {
                            contentItems = contentItems.filterNot { it.resourceKey in moved }
                        }
                        selectedResources = emptySet()
                        selectionMode = false
                        val info = folderInfo
                        if (!isCopy && info != null) {
                            val updated = info.copy(mediaCount = (info.mediaCount - moved.size).coerceAtLeast(0))
                            folderInfo = updated
                            if (selectedFolder?.id == updated.id) selectedFolder = updated
                        }
                        contentTick++
                    }
                    message = if (isCopy) {
                        "已复制 ${moved.size} 个内容到「${target.title}」"
                    } else {
                        "已移动 ${moved.size} 个内容到「${target.title}」"
                    }
                }
                is WriteOutcome.Rejected -> {
                    message = "移动失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "移动结果未确认：${outcome.error.message}，正在刷新当前收藏夹"
                    messageIsError = true
                    contentTick++
                }
                null -> {
                    message = "移动失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    fun loadFoldersForMove(isCopy: Boolean) {
        if (moveFoldersLoading) return
        pendingMoveIsCopy = isCopy
        moveFoldersLoading = true
        message = null
        scope.launch {
            when (val result = runCatching { repo.loadFavFolders(null, AccountRole.Main) }.getOrNull()) {
                is ApiResult.Success -> {
                    moveFolders = result.value
                    showMovePicker = true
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
            moveFoldersLoading = false
        }
    }

    fun cleanInvalid() {
        val folder = selectedFolder ?: return
        if (busy) return
        busy = true
        message = null
        messageIsError = false
        scope.launch {
            val outcome = try {
                repo.cleanInvalidFavResources(folder.id, AccountRole.Main)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    message = "已清理失效收藏内容"
                    messageIsError = false
                    contentTick++
                }
                is WriteOutcome.Rejected -> {
                    message = "清理失败：${outcome.error.message}"
                    messageIsError = true
                }
                is WriteOutcome.Uncertain -> {
                    message = "清理结果未确认：${outcome.error.message}，正在刷新"
                    messageIsError = true
                    contentTick++
                }
                null -> {
                    message = "清理失败，请重试"
                    messageIsError = true
                }
            }
            busy = false
        }
    }

    LaunchedEffect(main?.accountId, main?.epoch, foldersTick) {
        val accountId = main?.accountId
        if (main?.isAuthenticated != true || accountId == null) {
            loadedFoldersAccount = null
            folders = emptyList()
            foldersLoading = false
            foldersRefreshing = false
            foldersError = null
            selectedFolderId = null
            selectedFolderTitle = null
            selectedFolder = null
            return@LaunchedEffect
        }
        if (loadedFoldersAccount != accountId) {
            loadedFoldersAccount = accountId
            folders = emptyList()
            selectedFolderId = null
            selectedFolderTitle = null
            selectedFolder = null
            folderInfo = null
            contentItems = emptyList()
            selectedResources = emptySet()
            selectionMode = false
        }
        val isRefresh = folders.isNotEmpty()
        if (isRefresh) foldersRefreshing = true else foldersLoading = true
        foldersError = null
        val result = try {
            repo.loadCreatedFavFolders(AccountRole.Main)
        } catch (cancelled: CancellationException) {
            foldersLoading = false
            foldersRefreshing = false
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        when (result) {
            is ApiResult.Success -> {
                folders = result.value
                selectedFolderId?.let { id ->
                    val matched = result.value.firstOrNull { it.id == id }
                    if (matched != null) {
                        selectedFolderTitle = matched.title
                        if (folderInfo == null) {
                            selectedFolder = matched
                            folderInfo = matched
                        }
                    }
                }
                foldersError = null
            }
            is ApiResult.Failure -> {
                if (folders.isEmpty()) foldersError = result.error.message else message = "刷新失败：${result.error.message}"
            }
            null -> if (folders.isEmpty()) foldersError = "收藏夹加载失败" else message = "刷新失败，请重试"
        }
        foldersLoading = false
        foldersRefreshing = false
    }

    LaunchedEffect(
        selectedFolder?.id,
        main?.accountId,
        main?.epoch,
        appliedKeyword,
        order,
        contentTick,
    ) {
        val folder = selectedFolder ?: return@LaunchedEffect
        if (main?.isAuthenticated != true) {
            contentLoading = false
            contentRefreshing = false
            contentAppendError = null
            return@LaunchedEffect
        }
        if (loadedContentFolderId != folder.id) {
            loadedContentFolderId = folder.id
            contentItems = emptyList()
            contentPage = 0
            contentHasMore = false
            selectedResources = emptySet()
            selectionMode = false
        }
        val isRefresh = contentItems.isNotEmpty()
        if (isRefresh) contentRefreshing = true else contentLoading = true
        contentError = null
        contentAppendError = null
        val result = try {
            repo.loadFavContent(
                mediaId = folder.id,
                page = 1,
                keyword = appliedKeyword,
                order = order,
                role = AccountRole.Main,
            )
        } catch (cancelled: CancellationException) {
            contentLoading = false
            contentRefreshing = false
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        when (result) {
            is ApiResult.Success -> {
                contentItems = result.value.items
                contentPage = 1
                contentHasMore = result.value.hasMore
                result.value.folder?.let { info ->
                    folderInfo = info
                    if (selectedFolder?.id == info.id) {
                        selectedFolder = info
                        selectedFolderTitle = info.title
                    }
                }
                selectedResources = emptySet()
                contentError = null
            }
            is ApiResult.Failure -> {
                if (contentItems.isEmpty()) contentError = result.error.message else message = "刷新失败：${result.error.message}"
            }
            null -> if (contentItems.isEmpty()) contentError = "收藏夹内容加载失败" else message = "刷新失败，请重试"
        }
        contentLoading = false
        contentRefreshing = false
    }

    LibraryLoadMoreEffect(
        listState = contentListState,
        itemCount = contentItems.size,
        hasMore = contentHasMore,
        loading = contentLoading || contentLoadingMore,
        hasError = contentAppendError != null,
        onLoadMore = ::loadMoreContent,
    )

    BackHandler(enabled = selectedFolder != null || searchExpanded) {
        when {
            searchExpanded -> closeSearch()
            selectedFolder != null -> closeFolder()
        }
    }

    val activeFolder = selectedFolder
    LaunchedEffect(searchExpanded) {
        if (searchExpanded && activeFolder != null) {
            if (keywordInput.isBlank() && appliedKeyword.isNotBlank()) {
                keywordInput = appliedKeyword
            }
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
        }
    }
    val floatingQueue = remember(activeFolder?.id, contentItems) {
        if (activeFolder != null) PlaylistQueueBuilder.fromFavorites(contentItems) else emptyList()
    }
    var headerMenuExpanded by remember(activeFolder?.id) { mutableStateOf(false) }
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        floatingActionButton = {
            if (activeFolder != null && !selectionMode && contentItems.isNotEmpty() && floatingQueue.isNotEmpty()) {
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
                title = {
                    Text(
                        text = if (activeFolder == null) {
                            "收藏夹"
                        } else {
                            folderInfo?.title?.takeIf { it.isNotBlank() } ?: activeFolder.title
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = {
                            if (activeFolder != null) closeFolder() else navigator.navigateUp()
                        },
                    )
                },
                actions = {
                    if (loggedIn) {
                        if (activeFolder == null) {
                            GlassIconButton(
                                icon = BiliIcons.Refresh,
                                contentDescription = "刷新",
                                enabled = !foldersLoading && !foldersRefreshing,
                                onClick = { foldersTick++ },
                            )
                            if (folders.count { !it.isDefault } > 1) {
                                GlassButton(
                                    text = "排序",
                                    prominent = false,
                                    enabled = !busy,
                                    onClick = { showFolderSort = true },
                                )
                            }
                            GlassButton(
                                text = "新建",
                                prominent = false,
                                enabled = !busy,
                                onClick = { showCreateDialog = true },
                            )
                        } else {
                            GlassIconButton(
                                icon = if (searchExpanded) BiliIcons.Close else BiliIcons.Search,
                                contentDescription = if (searchExpanded) "关闭搜索" else "搜索收藏夹内容",
                                onClick = {
                                    if (searchExpanded) closeSearch() else searchExpanded = true
                                },
                            )
                            Box {
                                GlassIconButton(
                                    icon = BiliIcons.MoreVert,
                                    contentDescription = "收藏夹管理",
                                    enabled = !busy,
                                    onClick = { headerMenuExpanded = true },
                                )
                                GlassDropdownMenu(
                                    expanded = headerMenuExpanded,
                                    onDismissRequest = { headerMenuExpanded = false },
                                ) {
                                    GlassDropdownItem(
                                        text = "刷新",
                                        leadingIcon = BiliIcons.Refresh,
                                        onClick = {
                                            headerMenuExpanded = false
                                            if (!contentLoading && !contentRefreshing) contentTick++
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "最近收藏",
                                        selected = order == "mtime",
                                        onClick = {
                                            headerMenuExpanded = false
                                            if (!busy) order = "mtime"
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "最多播放",
                                        selected = order == "view",
                                        onClick = {
                                            headerMenuExpanded = false
                                            if (!busy) order = "view"
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "最近投稿",
                                        selected = order == "pubtime",
                                        onClick = {
                                            headerMenuExpanded = false
                                            if (!busy) order = "pubtime"
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "自定义排序",
                                        onClick = {
                                            headerMenuExpanded = false
                        if (!busy) openContentSort()
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = if (selectionMode) "完成多选" else "多选",
                                        selected = selectionMode,
                                        onClick = {
                                            headerMenuExpanded = false
                                            if (!busy && contentItems.isNotEmpty()) {
                                                selectionMode = !selectionMode
                                                if (!selectionMode) selectedResources = emptySet()
                                            }
                                        },
                                    )
                                    if (appliedKeyword.isNotBlank()) {
                                        GlassDropdownItem(
                                            text = "清除搜索",
                                            onClick = {
                                                headerMenuExpanded = false
                                                keywordInput = ""
                                                appliedKeyword = ""
                                                closeSearch()
                                            },
                                        )
                                    }
                                    GlassDropdownItem(
                                        text = "重命名",
                                        onClick = {
                                            if (!busy) {
                                                headerMenuExpanded = false
                                                editingFolder = folderInfo ?: activeFolder
                                            }
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "清理失效",
                                        onClick = {
                                            val hasContent = contentItems.isNotEmpty() ||
                                                (folderInfo ?: activeFolder).mediaCount > 0
                        if (!busy) {
                            if (hasContent) {
                                headerMenuExpanded = false
                                pendingCleanInvalid = true
                            } else {
                                headerMenuExpanded = false
                                message = "当前收藏夹没有可清理的内容"
                                messageIsError = true
                            }
                                            }
                                        },
                                    )
                                    val isDefaultFolder = (folderInfo ?: activeFolder).isDefault
                                    GlassDropdownItem(
                                        text = "删除收藏夹",
                                        destructive = !isDefaultFolder,
                                        onClick = {
                        if (!busy) {
                            headerMenuExpanded = false
                            if (isDefaultFolder) {
                                message = "默认收藏夹不可删除"
                                messageIsError = true
                            } else {
                                pendingDeleteFolder = folderInfo ?: activeFolder
                            }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                content = {
                    if (loggedIn && activeFolder != null && searchExpanded) {
                        FavoriteSearchRow(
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
            )
        },
    ) { padding ->
        if (!loggedIn) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                LibraryLoginRequiredCard(
                    message = "管理收藏夹，整理喜欢的视频。",
                    onLogin = { navigator.navigate(Login) },
                )
            }
        } else if (activeFolder == null) {
            when {
                foldersLoading && folders.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
                foldersError != null && folders.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    LibraryErrorCard(message = foldersError.orEmpty(), onRetry = { foldersTick++ })
                }
                folders.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    LibraryEmptyState(
                        title = "暂无收藏夹",
                        message = "新建收藏夹后，可在视频详情页把视频收藏到对应收藏夹。",
                        actionText = "新建收藏夹",
                        onAction = { showCreateDialog = true },
                    )
                }
                else -> LazyColumn(
                    state = folderListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (foldersRefreshing) {
                        item(key = "folders_refreshing") {
                            Text(
                                text = "正在刷新收藏夹…",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    if (message != null) {
                        item(key = "folders_message") {
                            Text(
                                text = message.orEmpty(),
                                style = TextStyles.caption,
                                color = if (messageIsError) colors.warning else colors.textSecondary,
                            )
                        }
                    }
                    items(folders, key = { it.id }) { folder ->
                        var folderMenuExpanded by remember(folder.id) { mutableStateOf(false) }
                        val interaction = remember(folder.id) { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Corners.md)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = PressFeedback.overlay(Corners.md),
                                    role = Role.Button,
                                    onClick = { openFolder(folder) },
                                )
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FavoriteFolderCover(
                                coverUrl = folder.cover,
                                modifier = Modifier.width(112.dp).height(63.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = folder.title.ifBlank { "未命名收藏夹" },
                                    style = TextStyles.name.copy(fontWeight = FontWeight.Bold),
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${folder.mediaCount} 个内容 · " +
                                        (if (folder.isPublic) "公开" else "私密"),
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!folder.intro.isNullOrBlank()) {
                                    Text(
                                        text = folder.intro.orEmpty(),
                                        style = TextStyles.footnote,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Box(contentAlignment = Alignment.Center) {
                                GlassIconButton(
                                    icon = BiliIcons.MoreVert,
                                    contentDescription = "更多操作",
                                    enabled = !busy,
                                    onClick = { folderMenuExpanded = true },
                                )
                                GlassDropdownMenu(
                                    expanded = folderMenuExpanded,
                                    onDismissRequest = { folderMenuExpanded = false },
                                ) {
                                    GlassDropdownItem(
                                        text = "重命名",
                                        onClick = {
                                            if (!busy) {
                                                folderMenuExpanded = false
                                                editingFolder = folder
                                            }
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = "删除收藏夹",
                                        destructive = !folder.isDefault,
                                        onClick = {
                        if (!busy) {
                                                folderMenuExpanded = false
                            if (folder.isDefault) {
                                message = "默认收藏夹不可删除"
                                messageIsError = true
                            } else {
                                pendingDeleteFolder = folder
                            }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            when {
                contentLoading && contentItems.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
                contentError != null && contentItems.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 16.dp),
                ) {
                    LibraryErrorCard(message = contentError.orEmpty(), onRetry = { contentTick++ })
                }
                else -> LazyColumn(
                    state = contentListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() +
                            if (floatingQueue.isNotEmpty() && !selectionMode) 80.dp else 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "fav_header") {
                        val info = folderInfo ?: activeFolder
                        Text(
                            text = "${info.mediaCount} 个内容 · " +
                                (if (info.isPublic) "公开" else "私密") +
                                " · " + orderLabel(order),
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                    if (selectionMode) {
                        item(key = "fav_selection") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "已选 ${selectedResources.size}",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                )
                                GlassButton(
                                    text = if (selectedResources.size == contentItems.size && contentItems.isNotEmpty()) {
                                        "取消全选"
                                    } else {
                                        "全选"
                                    },
                                    prominent = false,
                                    enabled = contentItems.isNotEmpty() && !busy,
                                    onClick = {
                                        selectedResources = if (selectedResources.size == contentItems.size) {
                                            emptySet()
                                        } else {
                                            contentItems.map { it.resourceKey }.toSet()
                                        }
                                    },
                                )
                                GlassButton(
                                    text = "删除所选（${selectedResources.size}）",
                                    prominent = false,
                                    enabled = selectedResources.isNotEmpty() && !busy,
                                    onClick = { pendingDeleteResources = selectedResources.toList() },
                                )
                                GlassButton(
                                    text = if (moveFoldersLoading) "加载中…" else "移动所选",
                                    prominent = false,
                                    enabled = selectedResources.isNotEmpty() && !busy && !moveFoldersLoading,
                                    onClick = { loadFoldersForMove(isCopy = false) },
                                )
                                GlassButton(
                                    text = if (moveFoldersLoading) "加载中…" else "复制所选",
                                    prominent = false,
                                    enabled = selectedResources.isNotEmpty() && !busy && !moveFoldersLoading,
                                    onClick = { loadFoldersForMove(isCopy = true) },
                                )
                            }
                        }
                    }
                    if (contentRefreshing) {
                        item(key = "fav_refreshing") {
                            Text(
                                text = "正在刷新收藏夹内容…",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                            )
                        }
                    }
                    if (message != null) {
                        item(key = "fav_message") {
                            Text(
                                text = message.orEmpty(),
                                style = TextStyles.caption,
                                color = if (messageIsError) colors.warning else colors.textSecondary,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            )
                        }
                    }
                    if (contentItems.isEmpty() && !contentLoading && contentError == null) {
                        item(key = "fav_empty") {
                            LibraryEmptyState(
                                title = if (appliedKeyword.isBlank()) "收藏夹为空" else "没有匹配的内容",
                                message = if (appliedKeyword.isBlank()) {
                                    "可在视频详情页收藏视频到这个收藏夹。"
                                } else {
                                    "尝试更换关键词或清除搜索条件。"
                                },
                            )
                        }
                    }
                    items(contentItems, key = { "${it.resourceKey}@${it.favTime}" }) { media ->
                        val meta = buildList {
                            if (media.playCount > 0L) add("${formatLibraryCount(media.playCount)} 播放")
                            if (media.favTime > 0L) add("收藏于 ${formatLibraryDate(media.favTime)}")
                        }.joinToString(" · ")
                        var rowMenuExpanded by remember(media.resourceKey) { mutableStateOf(false) }
                        LibraryRowCard(
                            title = media.title,
                            coverUrl = media.cover,
                            durationSeconds = media.durationSeconds.takeIf { it > 0L },
                            author = media.authorName,
                            meta = meta,
                            selected = media.resourceKey in selectedResources,
                            selectionMode = selectionMode,
                            invalid = media.invalid,
                            trailing = if (!selectionMode) {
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
                                                text = "取消收藏",
                                                destructive = true,
                                                onClick = {
                                                    if (!busy) {
                                                        rowMenuExpanded = false
                                                        pendingRemoveResource = media.resourceKey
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
                                if (selectionMode) {
                                    selectedResources = if (media.resourceKey in selectedResources) {
                                        selectedResources - media.resourceKey
                                    } else {
                                        selectedResources + media.resourceKey
                                    }
                                } else if (media.invalid) {
                                    message = "该收藏内容已失效，可在多选中删除。"
                                    messageIsError = true
                                } else if (!media.bvid.isNullOrBlank() || media.type == 2) {
                                    navigator.navigate(
                                        VideoDetail(
                                            bvid = media.bvid,
                                            aid = media.id.takeIf { media.type == 2 && it > 0L },
                                            cid = media.firstCid,
                                        ),
                                    )
                                } else {
                                    val seasonId = media.seasonId
                                    if (seasonId != null && seasonId > 0L) {
                                        navigator.navigate(BangumiDetail(seasonId = seasonId))
                                    } else {
                                        message = "该收藏类型暂不支持在应用内打开"
                                        messageIsError = true
                                    }
                                }
                            },
                        )
                    }
                    item(key = "fav_footer") {
                        LibraryLoadMoreFooter(
                            loadingMore = contentLoadingMore,
                            appendError = contentAppendError,
                            hasMore = contentHasMore,
                            onLoadMore = ::loadMoreContent,
                            onRetryAppend = {
                                contentAppendError = null
                                loadMoreContent()
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        LibraryFolderEditDialog(
            title = "新建收藏夹",
            confirmLabel = "创建",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, intro, isPublic, cover ->
                showCreateDialog = false
                if (!busy) {
                    busy = true
                    message = null
                    messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.createFavFolder(name, intro, isPublic, cover = cover, role = AccountRole.Main)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                message = "已创建收藏夹「$name」"
                                messageIsError = false
                                foldersTick++
                            }
                            is WriteOutcome.Rejected -> {
                                message = "创建失败：${outcome.error.message}"
                                messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                message = "创建结果未确认：${outcome.error.message}，正在刷新收藏夹"
                                messageIsError = true
                                foldersTick++
                            }
                            null -> {
                                message = "创建失败，请重试"
                                messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
        )
    }

    editingFolder?.let { info ->
        LibraryFolderEditDialog(
            title = "重命名收藏夹",
            initialName = info.title,
            initialIntro = info.intro.orEmpty(),
            initialCover = info.cover.orEmpty(),
            initialPublic = info.isPublic,
            confirmLabel = "保存",
            onDismiss = { editingFolder = null },
            onConfirm = { name, intro, isPublic, cover ->
                editingFolder = null
                if (!busy) {
                    busy = true
                    message = null
                    messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.editFavFolder(
                                mediaId = info.id,
                                title = name,
                                intro = intro,
                                isPublic = isPublic,
                                cover = cover,
                                role = AccountRole.Main,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                val updated = info.copy(title = name, intro = intro, isPublic = isPublic, cover = cover.ifBlank { null })
                                if (selectedFolder?.id == info.id) {
                                    folderInfo = updated
                                    selectedFolder = updated
                                    selectedFolderTitle = updated.title
                                }
                                folders = folders.map { if (it.id == info.id) updated else it }
                                message = "收藏夹已更新"
                                messageIsError = false
                            }
                            is WriteOutcome.Rejected -> {
                                message = "重命名失败：${outcome.error.message}"
                                messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                message = "重命名结果未确认：${outcome.error.message}，正在刷新"
                                messageIsError = true
                                contentTick++
                                foldersTick++
                            }
                            null -> {
                                message = "重命名失败，请重试"
                                messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
        )
    }

    pendingDeleteFolder?.let { folder ->
        LibraryConfirmDialog(
            title = "删除收藏夹",
            message = "将删除收藏夹「${folder.title}」及其中的 ${folder.mediaCount} 个收藏内容，此操作不可撤销。",
            confirmLabel = "删除",
            onConfirm = {
                pendingDeleteFolder = null
                if (!busy) {
                    busy = true
                    message = null
                    messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.deleteFavFolder(listOf(folder.id), listOf(folder), AccountRole.Main)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                folders = folders.filterNot { it.id == folder.id }
                                closeFolder()
                                message = "已删除收藏夹「${folder.title}」"
                                messageIsError = false
                            }
                            is WriteOutcome.Rejected -> {
                                message = "删除失败：${outcome.error.message}"
                                messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                message = "删除结果未确认：${outcome.error.message}，正在刷新"
                                messageIsError = true
                                foldersTick++
                            }
                            null -> {
                                message = "删除失败，请重试"
                                messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
            onDismiss = { pendingDeleteFolder = null },
            destructive = true,
        )
    }

    pendingDeleteResources?.let { resources ->
        LibraryConfirmDialog(
            title = "删除所选收藏",
            message = "将从当前收藏夹移除 ${resources.size} 个内容，此操作不可撤销。",
            confirmLabel = "删除",
            onConfirm = {
                pendingDeleteResources = null
                removeResources(resources)
            },
            onDismiss = { pendingDeleteResources = null },
            destructive = true,
        )
    }

    pendingRemoveResource?.let { resourceKey ->
        LibraryConfirmDialog(
            title = "取消收藏",
            message = "将从当前收藏夹移除该内容，此操作不可撤销。",
            confirmLabel = "移除",
            onConfirm = {
                pendingRemoveResource = null
                removeResources(listOf(resourceKey))
            },
            onDismiss = { pendingRemoveResource = null },
            destructive = true,
        )
    }

    if (pendingCleanInvalid) {
        LibraryConfirmDialog(
            title = "清理失效收藏",
            message = "将清理当前收藏夹中的失效内容，此操作不可撤销。",
            confirmLabel = "清理",
            onConfirm = {
                pendingCleanInvalid = false
                cleanInvalid()
            },
            onDismiss = { pendingCleanInvalid = false },
            destructive = true,
        )
    }

    if (showFolderSort) {
        val defaults = folders.filter { it.isDefault }
        val sortable = folders.filterNot { it.isDefault }
        LibraryReorderDialog(
            title = "收藏夹排序",
            items = sortable,
            itemKey = { it.id },
            itemLabel = { it.title },
            onDismiss = { showFolderSort = false },
            onConfirm = { ordered ->
                showFolderSort = false
                if (!busy) {
                    busy = true
                    message = null
                    messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.sortFavFolders((defaults + ordered).map { it.id }, AccountRole.Main)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                folders = defaults + ordered
                                message = "收藏夹排序已保存"
                                messageIsError = false
                            }
                            is WriteOutcome.Rejected -> {
                                message = "排序失败：${outcome.error.message}"
                                messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                message = "排序结果未确认：${outcome.error.message}，正在刷新"
                                messageIsError = true
                                foldersTick++
                            }
                            null -> {
                                message = "排序失败，请重试"
                                messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
        )
    }

    if (showContentSort) {
        LibraryReorderDialog(
            title = "收藏内容排序",
            items = contentItems,
            itemKey = { it.resourceKey },
            itemLabel = { it.title },
            onDismiss = { showContentSort = false },
            onConfirm = { ordered ->
                showContentSort = false
                val folder = selectedFolder
                val working = contentItems.toMutableList()
                val operations = mutableListOf<String>()
                ordered.forEachIndexed { targetIndex, item ->
                    val oldIndex = working.indexOfFirst { it.resourceKey == item.resourceKey }
                    if (oldIndex >= 0 && oldIndex != targetIndex) {
                        val neighbor = if (oldIndex > targetIndex) {
                            working.getOrNull(targetIndex - 1)
                        } else {
                            working.getOrNull(targetIndex)
                        }
                        val neighborKey = neighbor?.let { "${it.id}:${it.type}" } ?: "0:0"
                        operations += "$neighborKey:${item.id}:${item.type}"
                        working.removeAt(oldIndex)
                        working.add(targetIndex.coerceIn(0, working.size), item)
                    }
                }
                if (folder != null && operations.isNotEmpty() && !busy) {
                    busy = true
                    message = null
                    messageIsError = false
                    scope.launch {
                        val outcome = try {
                            repo.sortFavResources(
                                mediaId = folder.id,
                                operations = operations,
                                expectedOrder = ordered.map { "${it.id}:${it.type}" },
                                role = AccountRole.Main,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                        when (outcome) {
                            is WriteOutcome.Confirmed -> {
                                contentItems = ordered
                                message = "收藏内容排序已保存"
                                messageIsError = false
                            }
                            is WriteOutcome.Rejected -> {
                                message = "排序失败：${outcome.error.message}"
                                messageIsError = true
                            }
                            is WriteOutcome.Uncertain -> {
                                message = "排序结果未确认：${outcome.error.message}，正在刷新"
                                messageIsError = true
                                contentTick++
                            }
                            null -> {
                                message = "排序失败，请重试"
                                messageIsError = true
                            }
                        }
                        busy = false
                    }
                }
            },
        )
    }

    if (showMovePicker) {
        LibraryFolderPickerDialog(
            title = if (pendingMoveIsCopy) "复制到其他收藏夹" else "移动到其他收藏夹",
            folders = moveFolders,
            excludeId = if (pendingMoveIsCopy) null else selectedFolder?.id,
            requiredCount = selectedResources.size,
            onDismiss = { showMovePicker = false },
            onPick = { target ->
                showMovePicker = false
                moveSelected(target, pendingMoveIsCopy)
            },
        )
    }
}

@Composable
private fun FavoriteFolderCover(
    coverUrl: String?,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier.clip(Corners.sm).background(colors.inset),
        contentAlignment = Alignment.Center,
    ) {
        if (coverUrl.isNullOrBlank()) {
            Icon(
                imageVector = BiliIcons.Bookmark,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(26.dp),
            )
        } else {
            val context = LocalContext.current
            val imageLoader = remember(context) { AppImageLoader.get(context) }
            AsyncImage(
                model = coverUrl,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun FavoriteSearchRow(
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
                                text = "搜索收藏夹内容",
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

private fun orderLabel(order: String): String = when (order) {
    "view" -> "最多播放"
    "pubtime" -> "最近投稿"
    else -> "最近收藏"
}
