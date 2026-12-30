package dev.biliglass.feature.download

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.download.DownloadExportResult
import dev.biliglass.data.download.DownloadExportStore
import dev.biliglass.data.download.DownloadExporter
import dev.biliglass.data.download.DownloadFailureReason
import dev.biliglass.data.download.DownloadListItem
import dev.biliglass.data.download.DownloadTaskState
import dev.biliglass.data.download.ExportDirectorySelectionResult
import dev.biliglass.data.download.ExportDirectoryStatus
import dev.biliglass.data.download.OfflineDownloadHost
import dev.biliglass.data.download.OfflineRepository
import dev.biliglass.data.offline.OfflinePlaybackRequest
import dev.biliglass.data.offline.OfflinePlayableResult
import dev.biliglass.data.offline.OfflineStorageMaintenance
import dev.biliglass.data.offline.OfflineStorageReport
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DownloadFilter(val label: String) {
    All("全部"),
    Active("下载中"),
    Paused("已暂停"),
    Completed("已完成"),
    Failed("失败"),
    Attention("需处理"),
    ;

    fun matches(item: DownloadListItem): Boolean = when (this) {
        All -> true
        Active -> item.state == DownloadTaskState.Queued || item.state == DownloadTaskState.Downloading
        Paused -> item.state == DownloadTaskState.Paused
        Completed -> item.state == DownloadTaskState.Completed
        Failed -> item.state == DownloadTaskState.Failed
        Attention -> item.state == DownloadTaskState.Failed ||
            item.state == DownloadTaskState.NeedsPermission ||
            item.state == DownloadTaskState.NeedsRepair
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsPage(
    modifier: Modifier = Modifier,
    onPlayOffline: (OfflinePlaybackRequest) -> Unit = {},
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val manager = remember(app) { OfflineDownloadHost.get(app) }
    val offlineRepository = remember(manager) { OfflineRepository(manager.manifestStore) }
    val exportStore = remember(app) { DownloadExportStore(app) }
    val exporter = remember(app, manager) { DownloadExporter(app, manager.manifestStore) }
    val storageMaintenance = remember(app) {
        OfflineStorageMaintenance(filesDir = app.filesDir, cacheDir = context.cacheDir)
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val owner = CachePolicy.accountOwner(sessions[AccountRole.Main]?.accountId)
    val items by manager.items.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DownloadFilter.All) }
    val filterTabs = DownloadFilter.entries
    val pagerState = rememberPagerState(
        initialPage = filterTabs.indexOf(filter).coerceAtLeast(0),
    ) { filterTabs.size }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            filterTabs.getOrNull(page)?.let { next ->
                if (filter != next) filter = next
            }
        }
    }
    var initializing by remember { mutableStateOf(true) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var showManagement by remember { mutableStateOf(false) }
    var storageReport by remember { mutableStateOf<OfflineStorageReport?>(null) }
    var exportStatus by remember { mutableStateOf<ExportDirectoryStatus>(exportStore.status(context)) }
    var exportingTaskId by remember { mutableStateOf<String?>(null) }
    var pendingExportTaskId by remember { mutableStateOf<String?>(null) }
    var topMenuExpanded by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    val directoryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            if (pendingExportTaskId != null) {
                pendingExportTaskId = null
                actionMessage = "已取消选择导出目录"
            }
            return@rememberLauncherForActivityResult
        }
        when (val result = exportStore.selectTree(uri)) {
            is ExportDirectorySelectionResult.Success -> {
                exportStatus = exportStore.status(context)
                if (pendingExportTaskId == null) actionMessage = "导出目录已设置"
            }
            is ExportDirectorySelectionResult.Failure -> {
                exportStatus = exportStore.status(context)
                actionMessage = result.message
            }
        }
    }

    fun openDirectoryPicker() {
        directoryPicker.launch((exportStatus as? ExportDirectoryStatus.Revoked)?.uri)
    }

    LaunchedEffect(exportStore, context) {
        exportStatus = exportStore.status(context)
    }

    DisposableEffect(lifecycleOwner, exportStore, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exportStatus = exportStore.status(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(manager) {
        initializing = true
        runCatching { manager.recover() }
            .onFailure { actionMessage = "恢复下载状态失败：${it.message ?: "未知错误"}" }
        initializing = false
    }

    fun refreshStorage() {
        scope.launch {
            storageReport = runCatching {
                withContext(Dispatchers.IO) { storageMaintenance.report() }
            }.getOrNull()
        }
    }

    val storageRefreshKey = items.size to items.filter { it.state == DownloadTaskState.Completed }.sumOf { it.totalBytes }
    LaunchedEffect(storageRefreshKey) { refreshStorage() }

    fun play(item: DownloadListItem) {
        if (item.state != DownloadTaskState.Completed) return
        actionMessage = null
        scope.launch {
            when (val result = offlineRepository.loadPlayable(item.taskId, owner)) {
                is OfflinePlayableResult.Success -> {
                    val request = offlineRepository.toPlaybackRequest(result)
                    if (request == null) {
                        actionMessage = "无法生成离线播放路径"
                    } else {
                        onPlayOffline(request)
                    }
                }
                is OfflinePlayableResult.Failure -> actionMessage = result.message
            }
        }
    }

    fun exportItem(item: DownloadListItem) {
        if (exportingTaskId != null) return
        val ready = exportStatus as? ExportDirectoryStatus.Ready
        if (ready == null) {
            pendingExportTaskId = item.taskId
            actionMessage = when (exportStatus) {
                is ExportDirectoryStatus.Revoked -> "导出目录授权已失效，请重新选择目录"
                else -> "请先选择导出目录"
            }
            openDirectoryPicker()
            return
        }
        val manifest = item.manifest
        if (manifest == null) {
            pendingExportTaskId = null
            actionMessage = "离线清单不存在，无法导出"
            return
        }
        val videoFile = manifest.videoTrack?.relativePath?.let(manager.manifestStore::resolveMedia)
        actionMessage = null
        pendingExportTaskId = null
        exportingTaskId = item.taskId
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    exporter.export(
                        treeUri = ready.uri,
                        task = item.task,
                        manifest = manifest,
                        localVideoFile = videoFile,
                    )
                }
                when (result) {
                    is DownloadExportResult.Success -> {
                        actionMessage = "已导出：${result.documentNames.joinToString("、")}"
                    }
                    DownloadExportResult.NoPermission -> {
                        val refreshedStatus = exportStore.status(context)
                        exportStatus = refreshedStatus
                        if (refreshedStatus is ExportDirectoryStatus.Ready) {
                            pendingExportTaskId = null
                            actionMessage = "导出目录不可写，请重新选择目录"
                        } else {
                            pendingExportTaskId = item.taskId
                            actionMessage = "导出目录授权已失效，请重新选择目录"
                            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                openDirectoryPicker()
                            }
                        }
                    }
                    DownloadExportResult.FileMissing -> {
                        actionMessage = "离线视频文件缺失，无法导出"
                    }
                    is DownloadExportResult.Failed -> {
                        actionMessage = "导出失败：${result.message}"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                actionMessage = "导出失败：${error.message ?: "未知错误"}"
            } finally {
                exportingTaskId = null
            }
        }
    }

    LaunchedEffect(exportStatus, pendingExportTaskId, items) {
        val pendingTaskId = pendingExportTaskId ?: return@LaunchedEffect
        if (exportStatus !is ExportDirectoryStatus.Ready) return@LaunchedEffect
        pendingExportTaskId = null
        val item = items.firstOrNull { it.taskId == pendingTaskId }
        if (item == null) {
            actionMessage = "待导出任务已不存在"
        } else {
            exportItem(item)
        }
    }

    fun runAction(successMessage: String?, action: suspend () -> Boolean) {
        actionMessage = null
        scope.launch {
            val ok = runCatching { action() }.getOrElse {
                actionMessage = it.message ?: "操作失败"
                false
            }
            if (!ok) {
                if (actionMessage == null) actionMessage = "操作失败，请稍后重试"
            } else if (successMessage != null) {
                actionMessage = successMessage
            }
            refreshStorage()
        }
    }

    val noTasks = items.isEmpty()
    val completedCount = items.count { it.state == DownloadTaskState.Completed }
    val failedCount = items.count { it.state == DownloadTaskState.Failed }
    val attentionCount = items.count {
        it.state == DownloadTaskState.Failed ||
            it.state == DownloadTaskState.NeedsPermission ||
            it.state == DownloadTaskState.NeedsRepair
    }
    val totalBytes = items.filter { it.state == DownloadTaskState.Completed }.sumOf { it.totalBytes }
    val currentExportStatus = exportStatus

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("downloads_page"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(
                icon = BiliIcons.ArrowBack,
                contentDescription = "返回",
                onClick = { navigator.navigateUp() },
            )
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("离线下载", style = TextStyles.title, color = colors.text)
                if (!noTasks) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (attentionCount > 0) {
                            Text(
                                text = "需处理 $attentionCount",
                                style = TextStyles.footnote,
                                color = colors.warning,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = "${items.size} 项 · 已完成 ${formatBytes(totalBytes)}",
                            style = TextStyles.footnote,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
            Box {
                GlassIconButton(
                    icon = BiliIcons.MoreVert,
                    contentDescription = "更多操作",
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
                            actionMessage = null
                            scope.launch {
                                runCatching { manager.refresh() }
                                    .onFailure { actionMessage = it.message ?: "刷新失败" }
                            }
                        },
                    )
                    if (!noTasks && completedCount > 0) {
                        GlassDropdownItem(
                            text = "清理已完成（$completedCount）",
                            onClick = {
                                topMenuExpanded = false
                                showClearConfirm = true
                            },
                        )
                    }
                    GlassDropdownItem(
                        text = "清理缓存",
                        onClick = {
                            topMenuExpanded = false
                            if ((storageReport?.cacheBytes ?: 0L) > 0L) {
                                showClearCacheConfirm = true
                            } else {
                                actionMessage = "暂无可清理的缓存"
                            }
                        },
                    )
                    GlassDropdownItem(
                        text = if (currentExportStatus is ExportDirectoryStatus.NotSelected) {
                            "选择导出目录"
                        } else {
                            "更改导出目录"
                        },
                        onClick = {
                            topMenuExpanded = false
                            actionMessage = null
                            openDirectoryPicker()
                        },
                    )
                    GlassDropdownItem(
                        text = "下载管理",
                        leadingIcon = BiliIcons.Settings,
                        onClick = {
                            topMenuExpanded = false
                            showManagement = true
                        },
                    )
                }
            }
        }

        if (!noTasks) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(Corners.full)
                        .background(colors.searchField)
                        .padding(horizontal = 12.dp),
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
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f).testTag("downloads_search"),
                        singleLine = true,
                        textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {}),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text("搜索标题、BV 号或分 P", style = TextStyles.bodyCompact, color = colors.onSearchField)
                                }
                                inner()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        Icon(
                            imageVector = BiliIcons.Close,
                            contentDescription = "清空搜索",
                            tint = colors.onSearchField,
                            modifier = Modifier.size(18.dp).clickable { query = "" }.padding(2.dp),
                        )
                    }
                }
            }

            DownloadFilterTabs(
                selected = filterTabs.getOrNull(pagerState.currentPage.coerceIn(0, filterTabs.lastIndex)) ?: filter,
                labelFor = { option ->
                    when (option) {
                        DownloadFilter.Failed -> if (failedCount > 0) "${option.label} $failedCount" else option.label
                        DownloadFilter.Attention -> if (attentionCount > 0) "${option.label} $attentionCount" else option.label
                        else -> option.label
                    }
                },
                onSelect = { next ->
                    val index = filterTabs.indexOf(next)
                    if (index >= 0) {
                        scope.launch { runCatching { pagerState.animateScrollToPage(index) } }
                    }
                },
            )

            (currentExportStatus as? ExportDirectoryStatus.Revoked)?.let { revoked ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("export_directory_revoked"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "导出目录授权已失效，请重新选择目录",
                        style = TextStyles.caption,
                        color = colors.warning,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "重新选择",
                        style = TextStyles.chip,
                        color = colors.accent,
                        modifier = Modifier
                            .testTag("export_directory_reselect")
                            .clip(Corners.full)
                            .clickable(
                                role = Role.Button,
                                onClick = {
                                    actionMessage = null
                                    directoryPicker.launch(revoked.uri)
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }

        actionMessage?.let { message ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "关闭",
                    style = TextStyles.footnote,
                    color = colors.accent,
                    modifier = Modifier
                        .clip(Corners.full)
                        .clickable(role = Role.Button) { actionMessage = null }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                initializing && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
                items.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "暂无离线下载",
                        style = TextStyles.title,
                        color = colors.text,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "还没有加入队列的离线任务",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "在视频详情页选择清晰度并加入离线下载",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    GlassButton(
                        text = "管理离线存储",
                        prominent = false,
                        onClick = { showManagement = true },
                        modifier = Modifier.testTag("downloads_management_entry"),
                    )
                }
                else -> HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    key = { page -> filterTabs.getOrNull(page)?.name ?: page },
                ) { page ->
                    val pageFilter = filterTabs.getOrNull(page) ?: DownloadFilter.All
                    val pageItems = items.filter { item ->
                        pageFilter.matches(item) && matchesQuery(item, query)
                    }
                    val pageSemantics = if (page == pagerState.currentPage) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics { }
                    }
                    Box(modifier = pageSemantics.fillMaxSize()) {
                        if (pageItems.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = "没有符合筛选条件的任务",
                                    style = TextStyles.body,
                                    color = colors.text,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "尝试调整搜索词或筛选状态",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.height(12.dp))
                                GlassButton(
                                    text = "清除筛选",
                                    prominent = false,
                                    onClick = {
                                        query = ""
                                        val allIndex = filterTabs.indexOf(DownloadFilter.All)
                                        if (allIndex >= 0) {
                                            scope.launch {
                                                runCatching { pagerState.animateScrollToPage(allIndex) }
                                            }
                                        }
                                    },
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().testTag("downloads_list"),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.Top,
                            ) {
                                items(pageItems, key = { it.taskId }) { item ->
                                    DownloadItemCard(
                                        item = item,
                                        onPlay = { play(item) },
                                        onPause = { runAction("已暂停") { manager.pause(item.taskId) } },
                                        onResume = { runAction("已继续") { manager.resume(item.taskId) } },
                                        onRetry = { runAction("已重新加入队列") { manager.retry(item.taskId) } },
                                        onCancel = { runAction("已取消并清理临时文件") { manager.cancel(item.taskId) } },
                                        onDelete = { runAction("已删除") { manager.delete(item.taskId) } },
                                        onExport = { exportItem(item) },
                                        exportBusy = exportingTaskId == item.taskId,
                                        exportEnabled = exportingTaskId == null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        GlassConfirmDialog(
            title = "清理已完成下载",
            message = "将删除 $completedCount 个已完成离线任务及其本地文件，不影响正在下载和已暂停的任务。",
            confirmText = "清理",
            onConfirm = {
                showClearConfirm = false
                runAction(null) { manager.clearCompleted(owner) >= 0 }
            },
            onDismiss = { showClearConfirm = false },
            destructive = true,
        )
    }

    if (showClearCacheConfirm) {
        GlassConfirmDialog(
            title = "清理缓存",
            message = "仅清理图片、在线弹幕分段和跳过片段等临时缓存，不会删除已下载的离线成品、清单或正在下载的临时文件。",
            confirmText = "清理",
            onConfirm = {
                showClearCacheConfirm = false
                actionMessage = null
                scope.launch {
                    val result = runCatching {
                        storageMaintenance.cleanCache()
                    }.getOrElse {
                        actionMessage = it.message ?: "清理缓存失败"
                        null
                    }
                    if (result != null) {
                        actionMessage = "已清理缓存 ${formatBytes(result.freedBytes)}，离线下载未受影响"
                    }
                    refreshStorage()
                }
            },
            onDismiss = { showClearCacheConfirm = false },
            destructive = true,
        )
    }

    if (showManagement) {
        val cacheBytes = storageReport?.cacheBytes ?: 0L
        GlassDialog(
            title = "下载管理",
            onDismiss = { showManagement = false },
            actions = {
                GlassButton(
                    text = "关闭",
                    prominent = false,
                    onClick = { showManagement = false },
                )
            },
        ) {
            Column {
                Text("导出目录", style = TextStyles.bodyCompact, color = colors.text)
                Text(
                    text = when (currentExportStatus) {
                        ExportDirectoryStatus.NotSelected -> "未选择，导出离线成品前需授权目录"
                        is ExportDirectoryStatus.Ready -> "已授权，可导出离线成品与清单"
                        is ExportDirectoryStatus.Revoked -> "授权已失效，请重新选择目录"
                    },
                    style = TextStyles.caption,
                    color = if (currentExportStatus is ExportDirectoryStatus.Revoked) {
                        colors.warning
                    } else {
                        colors.textSecondary
                    },
                )
            }
            GlassButton(
                text = when (currentExportStatus) {
                    ExportDirectoryStatus.NotSelected -> "选择导出目录"
                    else -> "更改导出目录"
                },
                prominent = false,
                onClick = {
                    showManagement = false
                    actionMessage = null
                    openDirectoryPicker()
                },
                modifier = Modifier.testTag("export_directory_action"),
            )
            Column {
                Text("存储", style = TextStyles.bodyCompact, color = colors.text)
                Text(
                    text = "离线成品 ${formatBytes(storageReport?.offlineBytes ?: 0L)} · " +
                        "下载临时 ${formatBytes(storageReport?.temporaryBytes ?: 0L)}",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
                Text(
                    text = "可清理缓存 ${formatBytes(cacheBytes)} · " +
                        "可用空间 ${formatBytes(storageReport?.freeBytes ?: 0L)}",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
            }
            GlassButton(
                text = "清理缓存",
                prominent = false,
                destructive = true,
                onClick = {
                    showManagement = false
                    if (cacheBytes > 0L) {
                        showClearCacheConfirm = true
                    } else {
                        actionMessage = "暂无可清理的缓存"
                    }
                },
                modifier = Modifier.testTag("downloads_management_clear_cache"),
            )
            if (completedCount > 0) {
                GlassButton(
                    text = "清理已完成（$completedCount）",
                    prominent = false,
                    onClick = {
                        showManagement = false
                        showClearConfirm = true
                    },
                )
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    item: DownloadListItem,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    exportBusy: Boolean,
    exportEnabled: Boolean,
) {
    val colors = ExtendedTheme.colors
    val completed = item.state == DownloadTaskState.Completed
    val failed = item.state == DownloadTaskState.Failed ||
        item.state == DownloadTaskState.NeedsPermission ||
        item.state == DownloadTaskState.NeedsRepair
    var menuExpanded by remember(item.taskId) { mutableStateOf(false) }
    val interaction = remember(item.taskId) { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (completed) {
                        Modifier
                            .clip(Corners.sm)
                            .clickable(
                                interactionSource = interaction,
                                indication = PressFeedback.overlay(Corners.sm),
                                role = Role.Button,
                                onClick = onPlay,
                            )
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(112.dp)
                    .height(63.dp)
                    .clip(Corners.sm)
                    .background(colors.inset),
                contentAlignment = Alignment.Center,
            ) {
                val coverModel: Any? = item.coverFile ?: (item.manifest?.coverUrl ?: item.coverUrl)
                    ?.takeIf { it.isNotBlank() }
                Text("离线", style = TextStyles.footnote, color = colors.textSecondary)
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = item.task.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.task.title,
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                item.partTitle?.takeIf { it.isNotBlank() && it != item.task.title }?.let { part ->
                    Text(
                        text = part,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val meta = buildString {
                    append(stateLabel(item))
                    append(" · ")
                    append(formatBytes(item.downloadedBytes))
                    if (item.totalBytes > 0L) append(" / ").append(formatBytes(item.totalBytes))
                    if (item.state == DownloadTaskState.Downloading && item.bytesPerSecond > 0L) {
                        append(" · ").append(formatBytes(item.bytesPerSecond)).append("/s")
                    }
                    item.manifest?.selectedVideoQuality?.let { quality ->
                        append(" · 清晰度 ").append(quality)
                    }
                }
                Text(
                    text = meta,
                    style = TextStyles.footnote,
                    color = if (failed) colors.warning else colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.state == DownloadTaskState.Downloading ||
                    item.state == DownloadTaskState.Queued ||
                    item.state == DownloadTaskState.Paused
                ) {
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(Corners.full)
                            .background(colors.divider, Corners.full),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(item.fraction.coerceIn(0f, 1f))
                                .height(3.dp)
                                .background(colors.accent),
                        )
                    }
                }
                val reason = item.failureReason
                if (reason != null || !item.failureMessage.isNullOrBlank()) {
                    Text(
                        text = listOfNotNull(
                            reason?.takeIf { it != DownloadFailureReason.Cancelled }?.label,
                            item.failureMessage,
                        ).distinct().joinToString(" · "),
                        style = TextStyles.footnote,
                        color = colors.warning,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (item.state) {
                    DownloadTaskState.Queued,
                    DownloadTaskState.Downloading,
                    -> DownloadIconAction(
                        icon = BiliIcons.Pause,
                        contentDescription = "暂停",
                        onClick = onPause,
                    )
                    DownloadTaskState.Paused -> DownloadIconAction(
                        icon = BiliIcons.PlayArrow,
                        contentDescription = "继续",
                        onClick = onResume,
                    )
                    DownloadTaskState.Failed -> DownloadIconAction(
                        icon = BiliIcons.Refresh,
                        contentDescription = "重试",
                        onClick = onRetry,
                    )
                    DownloadTaskState.NeedsPermission,
                    DownloadTaskState.NeedsRepair,
                    -> if (item.failureReason != DownloadFailureReason.AccountMismatch) {
                        DownloadIconAction(
                            icon = BiliIcons.Refresh,
                            contentDescription = "重试",
                            onClick = onRetry,
                        )
                    }
                    DownloadTaskState.Completed -> DownloadIconAction(
                        icon = BiliIcons.PlayArrow,
                        contentDescription = "离线播放",
                        onClick = onPlay,
                    )
                }
                Box(contentAlignment = Alignment.Center) {
                    DownloadIconAction(
                        icon = BiliIcons.MoreVert,
                        contentDescription = "更多操作",
                        onClick = { menuExpanded = true },
                    )
                    GlassDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        when (item.state) {
                            DownloadTaskState.Queued,
                            DownloadTaskState.Downloading,
                            DownloadTaskState.Paused,
                            -> {
                                GlassDropdownItem(
                                    text = "取消并清理临时文件",
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        onCancel()
                                    },
                                )
                            }
                            DownloadTaskState.Failed -> {
                                GlassDropdownItem(
                                    text = "重试",
                                    onClick = {
                                        menuExpanded = false
                                        onRetry()
                                    },
                                )
                                GlassDropdownItem(
                                    text = "删除",
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        onDelete()
                                    },
                                )
                            }
                            DownloadTaskState.NeedsPermission,
                            DownloadTaskState.NeedsRepair,
                            -> {
                                if (item.failureReason != DownloadFailureReason.AccountMismatch) {
                                    GlassDropdownItem(
                                        text = "重试",
                                        onClick = {
                                            menuExpanded = false
                                            onRetry()
                                        },
                                    )
                                }
                                GlassDropdownItem(
                                    text = "删除",
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        onDelete()
                                    },
                                )
                            }
                            DownloadTaskState.Completed -> {
                                GlassDropdownItem(
                                    text = "离线播放",
                                    onClick = {
                                        menuExpanded = false
                                        onPlay()
                                    },
                                )
                                Box(modifier = Modifier.testTag("download_export_${item.taskId}")) {
                                    GlassDropdownItem(
                                        text = when {
                                            exportBusy -> "导出中…"
                                            !exportEnabled -> "导出（等待其他导出）"
                                            else -> "导出"
                                        },
                                        onClick = {
                                            if (!exportBusy && exportEnabled) {
                                                menuExpanded = false
                                                onExport()
                                            }
                                        },
                                    )
                                }
                                GlassDropdownItem(
                                    text = "删除",
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        onDelete()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun DownloadFilterTabs(
    selected: DownloadFilter,
    labelFor: (DownloadFilter) -> String,
    onSelect: (DownloadFilter) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .horizontalScroll(rememberScrollState())
                .padding(start = 4.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            DownloadFilter.entries.forEach { option ->
                val isSelected = selected == option
                val interaction = remember(option) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .height(42.dp)
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(option) },
                        )
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = labelFor(option),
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
private fun DownloadIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.text,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun matchesQuery(item: DownloadListItem, query: String): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return true
    val haystack = listOfNotNull(
        item.task.title,
        item.partTitle,
        item.task.contentId,
        item.manifest?.title,
        item.manifest?.partTitle,
    ).joinToString(" ")
    return haystack.contains(trimmed, ignoreCase = true)
}

private fun stateLabel(item: DownloadListItem): String = when {
    item.failureReason == DownloadFailureReason.AccountMismatch -> "账号不匹配"
    else -> when (item.state) {
        DownloadTaskState.Queued -> "排队中"
        DownloadTaskState.Downloading -> "下载中"
        DownloadTaskState.Paused -> "已暂停"
        DownloadTaskState.Completed -> "已完成"
        DownloadTaskState.Failed -> "失败"
        DownloadTaskState.NeedsPermission -> "需恢复权限"
        DownloadTaskState.NeedsRepair -> "需修复"
    }
}

private fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe >= 1024L * 1024L * 1024L -> "%.2f GB".format(safe / (1024.0 * 1024.0 * 1024.0))
        safe >= 1024L * 1024L -> "%.1f MB".format(safe / (1024.0 * 1024.0))
        safe >= 1024L -> "%.1f KB".format(safe / 1024.0)
        else -> "$safe B"
    }
}
