package dev.biliglass.feature.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.comments.CommentRecordSettings
import dev.biliglass.data.library.ActivityLogEntry
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.library.ReplyImportResult
import dev.biliglass.data.library.SavedReply
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassCheckbox
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max

private const val MAX_REPLY_BACKUP_BYTES = 2L * 1024L * 1024L

private enum class MineRecordTab(val label: String) {
    Comments("我的评论"),
    Coins("硬币记录"),
    Exp("经验记录"),
}

private class MineLogState {
    var items by mutableStateOf<List<ActivityLogEntry>>(emptyList())
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var reloadTick by mutableIntStateOf(0)
    var page by mutableIntStateOf(1)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MyCommentsPage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val repo = remember(app) {
        LibraryRepository(app.apiClient, app.accountStore, File(app.filesDir, "library"), httpClients = app.httpClients)
    }
    val recordSettings = remember(app) { CommentRecordSettings(File(app.filesDir, "library")) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val loggedIn = main?.isAuthenticated == true
    val accountId = main?.accountId
    val epoch = main?.epoch ?: 0L

    val pagerState = rememberPagerState(initialPage = MineRecordTab.Comments.ordinal) { MineRecordTab.entries.size }
    val activeTab = MineRecordTab.entries[pagerState.currentPage.coerceIn(0, MineRecordTab.entries.lastIndex)]
    val logStates = remember {
        mapOf(
            MineRecordTab.Coins to MineLogState(),
            MineRecordTab.Exp to MineLogState(),
        )
    }

    var replies by remember { mutableStateOf<List<SavedReply>>(emptyList()) }
    var commentsLoading by remember { mutableStateOf(true) }
    var commentsError by remember { mutableStateOf<String?>(null) }
    var commentsReloadTick by remember { mutableIntStateOf(0) }
    var loadedAccountId by remember { mutableStateOf<Long?>(null) }
    var page by remember { mutableStateOf(1) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedRpids by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    var recordEnabled by remember { mutableStateOf(true) }
    var fileBusy by remember { mutableStateOf(false) }
    var filterQuery by remember { mutableStateOf("") }
    var topMenuExpanded by remember { mutableStateOf(false) }

    val normalizedQuery = filterQuery.trim()
    val filteredReplies = if (normalizedQuery.isEmpty()) {
        replies
    } else {
        replies.filter { reply ->
            reply.message.contains(normalizedQuery, ignoreCase = true) ||
                reply.videoTitle?.contains(normalizedQuery, ignoreCase = true) == true
        }
    }
    val pageSize = 20
    val replyPageCount = max(1, (filteredReplies.size + pageSize - 1) / pageSize)
    val safePage = page.coerceIn(1, replyPageCount)
    val pageItems = filteredReplies.drop((safePage - 1) * pageSize).take(pageSize)

    LaunchedEffect(activeTab) {
        topMenuExpanded = false
        message = null
        messageIsError = false
        page = 1
        if (activeTab != MineRecordTab.Comments) {
            selectionMode = false
            selectedRpids = emptySet()
        }
    }

    fun deleteReplies(rpids: Set<Long>) {
        if (rpids.isEmpty()) return
        val ownerId = app.accountStore.snapshot(AccountRole.Main).accountId ?: return
        scope.launch {
            val next = try {
                repo.deleteSavedReplies(rpids)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (app.accountStore.snapshot(AccountRole.Main).accountId != ownerId) return@launch
            if (next != null) {
                replies = next
                selectedRpids = selectedRpids - rpids
                if (selectedRpids.isEmpty()) selectionMode = false
                if (next.isEmpty()) {
                    filterQuery = ""
                    page = 1
                }
                message = "已从本地记录移除 ${rpids.size} 条评论"
                messageIsError = false
            } else {
                message = "删除本地评论记录失败"
                messageIsError = true
            }
        }
    }

    LaunchedEffect(accountId, epoch, activeTab, commentsReloadTick) {
        if (activeTab != MineRecordTab.Comments) return@LaunchedEffect
        if (accountId == null) {
            loadedAccountId = null
            replies = emptyList()
            commentsLoading = false
            commentsError = null
            return@LaunchedEffect
        }
        if (loadedAccountId != accountId) {
            loadedAccountId = accountId
            replies = emptyList()
            page = 1
            selectionMode = false
            selectedRpids = emptySet()
            filterQuery = ""
        }
        commentsLoading = true
        commentsError = null
        try {
            recordEnabled = try {
                recordSettings.isEnabled(accountId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                true
            }
            val result = try {
                repo.loadSavedReplies()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (result == null) {
                commentsError = "本地评论记录读取失败"
            } else {
                replies = result
                val available = result.mapTo(HashSet()) { it.rpid }
                selectedRpids = selectedRpids.intersect(available)
                if (selectedRpids.isEmpty()) selectionMode = false
                if (result.isEmpty()) {
                    filterQuery = ""
                    page = 1
                }
                if (page > max(1, (result.size + pageSize - 1) / pageSize)) page = 1
            }
        } finally {
            commentsLoading = false
        }
    }

    fun exportReplies() {
        if (!loggedIn) return
        scope.launch {
            val payload = runCatching { repo.exportSavedReplies() }.getOrNull().orEmpty()
            if (replies.isEmpty() || payload.isBlank()) {
                message = "暂无可导出的评论记录"
                messageIsError = true
            } else {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("评论备份", payload))
                message = if (clipboard == null) "无法访问剪贴板" else "已导出 ${replies.size} 条评论到剪贴板"
                messageIsError = clipboard == null
            }
        }
    }

    fun importReplies() {
        if (!loggedIn) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (raw.isNullOrBlank()) {
            message = "剪贴板中没有可导入的评论备份"
            messageIsError = true
            return
        }
        scope.launch {
            when (val result = runCatching { repo.importSavedReplies(raw) }.getOrNull()) {
                is ReplyImportResult.Success -> {
                    replies = result.items
                    page = 1
                    filterQuery = ""
                    selectionMode = false
                    selectedRpids = emptySet()
                    message = "已导入 ${result.count} 条评论记录（原子替换本地快照）"
                    messageIsError = false
                }
                is ReplyImportResult.Failure -> {
                    message = result.message
                    messageIsError = true
                }
                null -> {
                    message = "导入失败，请检查备份内容"
                    messageIsError = true
                }
            }
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) {
            message = "已取消导出评论备份"
            messageIsError = false
            return@rememberLauncherForActivityResult
        }
        if (!loggedIn) return@rememberLauncherForActivityResult
        scope.launch {
            fileBusy = true
            try {
                val payload = try {
                    withContext(Dispatchers.IO) { repo.exportSavedReplies() }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
                if (payload.isNullOrBlank()) {
                    message = "导出评论备份失败"
                    messageIsError = true
                    return@launch
                }
                val written = try {
                    writeReplyBackupToUri(context, uri, payload)
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IOException) {
                    message = error.message?.takeIf { it.isNotBlank() } ?: "写入评论备份文件失败"
                    messageIsError = true
                    false
                } catch (_: Throwable) {
                    message = "写入评论备份文件失败"
                    messageIsError = true
                    false
                }
                if (written) {
                    message = "已导出 ${replies.size} 条评论到文件"
                    messageIsError = false
                }
            } finally {
                fileBusy = false
            }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            message = "已取消导入评论备份"
            messageIsError = false
            return@rememberLauncherForActivityResult
        }
        if (!loggedIn) return@rememberLauncherForActivityResult
        scope.launch {
            fileBusy = true
            try {
                val raw = try {
                    readReplyBackupFromUri(context, uri)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IOException) {
                    message = error.message?.takeIf { it.isNotBlank() } ?: "读取评论备份文件失败"
                    messageIsError = true
                    return@launch
                } catch (_: Throwable) {
                    message = "无法读取所选评论备份文件"
                    messageIsError = true
                    return@launch
                }
                if (raw.isBlank()) {
                    message = "所选文件为空，无法导入评论备份"
                    messageIsError = true
                    return@launch
                }
                when (val result = runCatching { repo.importSavedReplies(raw) }.getOrNull()) {
                    is ReplyImportResult.Success -> {
                        replies = result.items
                        page = 1
                        filterQuery = ""
                        selectionMode = false
                        selectedRpids = emptySet()
                        message = "已从文件导入 ${result.count} 条评论记录（原子替换本地快照）"
                        messageIsError = false
                    }
                    is ReplyImportResult.Failure -> {
                        message = result.message
                        messageIsError = true
                    }
                    null -> {
                        message = "文件导入失败，请检查备份内容"
                        messageIsError = true
                    }
                }
            } finally {
                fileBusy = false
            }
        }
    }

    fun exportRepliesToFile() {
        if (!loggedIn) return
        if (replies.isEmpty()) {
            message = "暂无可导出的评论记录"
            messageIsError = true
            return
        }
        runCatching {
            exportFileLauncher.launch("biliglass-replies-${System.currentTimeMillis()}.json")
        }.onFailure {
            message = "无法打开文件选择器"
            messageIsError = true
        }
    }

    fun importRepliesFromFile() {
        if (!loggedIn) return
        runCatching {
            importFileLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
        }.onFailure {
            message = "无法打开文件选择器"
            messageIsError = true
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("我的评论与记录") },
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
                        val activeLogState = logStates[activeTab]
                        val activeLoading = if (activeTab == MineRecordTab.Comments) {
                            commentsLoading
                        } else {
                            activeLogState?.loading == true
                        }
                        GlassIconButton(
                            icon = BiliIcons.Refresh,
                            contentDescription = "刷新",
                            enabled = !activeLoading,
                            onClick = {
                                if (activeTab == MineRecordTab.Comments) {
                                    commentsReloadTick++
                                } else {
                                    activeLogState?.let { it.reloadTick++ }
                                }
                            },
                        )
                        if (activeTab == MineRecordTab.Comments) {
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
                                    if (replies.isNotEmpty()) {
                                        GlassDropdownItem(
                                            text = if (selectionMode) "完成多选" else "多选",
                                            selected = selectionMode,
                                            onClick = {
                                                topMenuExpanded = false
                                                selectionMode = !selectionMode
                                                if (!selectionMode) selectedRpids = emptySet()
                                            },
                                        )
                                        GlassDropdownItem(
                                            text = "导出到剪贴板",
                                            onClick = {
                                                topMenuExpanded = false
                                                exportReplies()
                                            },
                                        )
                                        GlassDropdownItem(
                                            text = if (fileBusy) "导出文件中…" else "导出到文件",
                                            onClick = {
                                                topMenuExpanded = false
                                                if (!fileBusy) exportRepliesToFile()
                                            },
                                        )
                                    }
                                    GlassDropdownItem(
                                        text = "从剪贴板导入",
                                        onClick = {
                                            topMenuExpanded = false
                                            importReplies()
                                        },
                                    )
                                    GlassDropdownItem(
                                        text = if (fileBusy) "导入文件中…" else "从文件导入",
                                        onClick = {
                                            topMenuExpanded = false
                                            if (!fileBusy) importRepliesFromFile()
                                        },
                                    )
                                }
                            }
                        }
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
                    message = "查看本地评论快照、投币和经验记录。",
                    onLogin = { navigator.navigate(Login) },
                )
            }
        } else {
            val bottomInset = padding.calculateBottomPadding()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
            ) {
                MineUnderlineTabs(
                    selected = activeTab,
                    onSelect = { entry ->
                        if (entry != activeTab) {
                            scope.launch { pagerState.animateScrollToPage(entry.ordinal) }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                    key = { pagerIndex -> MineRecordTab.entries[pagerIndex].name },
                ) { pagerIndex ->
                    val pageTab = MineRecordTab.entries[pagerIndex]
                    val pageSemantics = if (pagerIndex == pagerState.currentPage) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics { }
                    }
                    Box(modifier = pageSemantics.fillMaxSize()) {
                        if (pageTab == MineRecordTab.Comments) {
                            val pageAllSelected = pageItems.isNotEmpty() && pageItems.all { it.rpid in selectedRpids }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 2.dp,
                                    bottom = bottomInset + 24.dp,
                                ),
                                verticalArrangement = Arrangement.Top,
                            ) {
                                item(key = "mine_comments_header") {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = "以下评论仅保存在本机，按账号分区，可导出或导入备份。",
                                            style = TextStyles.caption,
                                            color = colors.textSecondary,
                                            modifier = Modifier.padding(top = 8.dp),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("保存本地评论快照", style = TextStyles.bodyCompact, color = colors.text)
                                                Text("仅对新发表成功的评论生效；关闭后不写入本机快照。", style = TextStyles.footnote, color = colors.textSecondary)
                                            }
                                            GlassSwitch(
                                                checked = recordEnabled,
                                                onCheckedChange = { next ->
                                                    recordEnabled = next
                                                    scope.launch {
                                                        try {
                                                            recordSettings.setEnabled(accountId, next)
                                                        } catch (cancelled: CancellationException) {
                                                            throw cancelled
                                                        } catch (_: Throwable) {
                                                            Unit
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        if (replies.isNotEmpty()) {
                                            BasicTextField(
                                                value = filterQuery,
                                                onValueChange = {
                                                    filterQuery = it.take(60)
                                                    page = 1
                                                    selectedRpids = emptySet()
                                                },
                                                singleLine = true,
                                                textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                                                cursorBrush = SolidColor(colors.accent),
                                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                                decorationBox = { inner ->
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(42.dp)
                                                            .clip(Corners.full)
                                                            .background(colors.searchField, Corners.full)
                                                            .padding(horizontal = 14.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Box(
                                                            modifier = Modifier.weight(1f),
                                                            contentAlignment = Alignment.CenterStart,
                                                        ) {
                                                            if (filterQuery.isEmpty()) {
                                                                Text(
                                                                    text = "筛选评论内容或标题",
                                                                    style = TextStyles.bodyCompact,
                                                                    color = colors.onSearchField,
                                                                )
                                                            }
                                                            inner()
                                                        }
                                                        if (filterQuery.isNotEmpty()) {
                                                            Icon(
                                                                imageVector = BiliIcons.Close,
                                                                contentDescription = "清除筛选",
                                                                tint = colors.onSearchField,
                                                                modifier = Modifier
                                                                    .size(18.dp)
                                                                    .clickable(role = Role.Button) {
                                                                        filterQuery = ""
                                                                        page = 1
                                                                        selectedRpids = emptySet()
                                                                    }
                                                                    .padding(2.dp),
                                                            )
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        if (replies.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                Text(
                                                    text = "共 ${filteredReplies.size} 条",
                                                    style = TextStyles.footnote,
                                                    color = colors.textSecondary,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                MineTextAction(
                                                    text = if (selectionMode) "完成多选" else "多选",
                                                    onClick = {
                                                        selectionMode = !selectionMode
                                                        if (!selectionMode) selectedRpids = emptySet()
                                                    },
                                                )
                                            }
                                        }
                                        if (selectionMode) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                Text(
                                                    text = "已选 ${selectedRpids.size} 条",
                                                    style = TextStyles.caption,
                                                    color = colors.textSecondary,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                MineTextAction(
                                                    text = if (pageAllSelected) "取消全选" else "全选本页",
                                                    enabled = pageItems.isNotEmpty(),
                                                    onClick = {
                                                        selectedRpids = if (pageAllSelected) {
                                                            selectedRpids - pageItems.map { it.rpid }.toSet()
                                                        } else {
                                                            selectedRpids + pageItems.map { it.rpid }
                                                        }
                                                    },
                                                )
                                                if (selectedRpids.isNotEmpty()) {
                                                    MineTextAction(
                                                        text = "删除所选（${selectedRpids.size}）",
                                                        color = colors.warning,
                                                        onClick = { confirmDeleteSelected = true },
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                                if (message != null) {
                                    item(key = "mine_message") {
                                        Text(
                                            text = message.orEmpty(),
                                            style = TextStyles.caption,
                                            color = if (messageIsError) colors.warning else colors.textSecondary,
                                        )
                                    }
                                }
                                if (commentsLoading) {
                                    item(key = "mine_loading") {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            CircularProgressIndicator(color = colors.accent)
                                        }
                                    }
                                } else if (commentsError != null) {
                                    item(key = "mine_error") {
                                        MineErrorState(message = commentsError.orEmpty(), onRetry = { commentsReloadTick++ })
                                    }
                                } else if (replies.isEmpty()) {
                                    item(key = "mine_comments_empty") {
                                        MineEmptyState(
                                            title = "暂无本地评论记录",
                                            message = "发表评论成功后会按账号保存在本机；也可从右上角菜单导入已有备份。",
                                        )
                                    }
                                } else if (filteredReplies.isEmpty()) {
                                    item(key = "mine_comments_filter_empty") {
                                        MineEmptyState(
                                            title = "没有匹配的评论记录",
                                            message = "尝试更换关键词或清除筛选条件。",
                                            actionText = "清除筛选",
                                            onAction = {
                                                filterQuery = ""
                                                page = 1
                                                selectedRpids = emptySet()
                                            },
                                        )
                                    }
                                } else {
                                    items(pageItems, key = { it.rpid }) { reply ->
                                        val selected = reply.rpid in selectedRpids
                                        val openVideo: (() -> Unit)? = if (reply.type == 1) {
                                            {
                                                navigator.navigate(
                                                    VideoDetail(
                                                        bvid = reply.bvid,
                                                        aid = reply.oid.takeIf { it > 0L },
                                                        commentRootRpid = reply.root.takeIf { it > 0L } ?: reply.rpid,
                                                        commentDialogRpid = reply.rpid.takeIf { reply.root > 0L && reply.root != reply.rpid },
                                                    ),
                                                )
                                            }
                                        } else {
                                            null
                                        }
                                        CommentRow(
                                            reply = reply,
                                            selected = selected,
                                            selectionMode = selectionMode,
                                            onClick = {
                                                if (selectionMode) {
                                                    selectedRpids = if (selected) {
                                                        selectedRpids - reply.rpid
                                                    } else {
                                                        selectedRpids + reply.rpid
                                                    }
                                                } else if (openVideo != null) {
                                                    openVideo()
                                                } else {
                                                    message = "该评论所属内容类型暂不支持在应用内打开"
                                                    messageIsError = true
                                                }
                                            },
                                            onOpenVideo = openVideo,
                                            onDelete = { deleteReplies(setOf(reply.rpid)) },
                                        )
                                    }
                                    if (replyPageCount > 1) {
                                        item(key = "mine_pagination") {
                                            MinePaginationRow(
                                                page = safePage,
                                                pageCount = replyPageCount,
                                                onPrevious = { page = (safePage - 1).coerceAtLeast(1) },
                                                onNext = { page = (safePage + 1).coerceAtMost(replyPageCount) },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            MineLogPage(
                                tab = pageTab,
                                state = logStates.getValue(pageTab),
                                accountId = accountId,
                                epoch = epoch,
                                active = pagerIndex == pagerState.currentPage,
                                repo = repo,
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 2.dp,
                                    bottom = bottomInset + 24.dp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDeleteSelected) {
        LibraryConfirmDialog(
            title = "删除本地评论记录",
            message = "将从本机快照中删除所选 ${selectedRpids.size} 条评论记录（不会删除服务端评论）。",
            confirmLabel = "删除",
            onConfirm = {
                confirmDeleteSelected = false
                deleteReplies(selectedRpids)
            },
            onDismiss = { confirmDeleteSelected = false },
            destructive = true,
        )
    }
}

@Composable
private fun MineLogPage(
    tab: MineRecordTab,
    state: MineLogState,
    accountId: Long?,
    epoch: Long,
    active: Boolean,
    repo: LibraryRepository,
    contentPadding: PaddingValues,
) {
    val colors = ExtendedTheme.colors
    LaunchedEffect(accountId, epoch, active, state.reloadTick) {
        if (accountId == null) {
            state.items = emptyList()
            state.loading = false
            state.error = null
            return@LaunchedEffect
        }
        if (!active) return@LaunchedEffect
        state.loading = true
        state.error = null
        try {
            val result = try {
                when (tab) {
                    MineRecordTab.Coins -> repo.loadCoinLog(AccountRole.Main)
                    MineRecordTab.Exp -> repo.loadExpLog(AccountRole.Main)
                    MineRecordTab.Comments -> null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            when (result) {
                is ApiResult.Success -> state.items = result.value
                is ApiResult.Failure -> state.error = result.error.message
                null -> state.error = if (tab == MineRecordTab.Coins) "硬币记录加载失败" else "经验记录加载失败"
            }
        } finally {
            state.loading = false
        }
    }

    val pageSize = 20
    val logPageCount = max(1, (state.items.size + pageSize - 1) / pageSize)
    val safePage = state.page.coerceIn(1, logPageCount)
    val pageLogs = state.items.drop((safePage - 1) * pageSize).take(pageSize)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.Top,
    ) {
        item(key = "mine_logs_summary_${tab.name}") {
            Text(
                text = "共 ${state.items.size} 条记录",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
            )
        }
        when {
            state.loading -> item(key = "mine_loading_${tab.name}") {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
            }
            state.error != null -> item(key = "mine_error_${tab.name}") {
                MineErrorState(message = state.error.orEmpty(), onRetry = { state.reloadTick++ })
            }
            state.items.isEmpty() -> item(key = "mine_logs_empty_${tab.name}") {
                MineEmptyState(
                    title = if (tab == MineRecordTab.Coins) "暂无硬币记录" else "暂无经验记录",
                    message = "服务端暂未返回该账号的记录。",
                )
            }
            else -> {
                items(pageLogs.withIndex().toList(), key = { "${tab.name}:$safePage:${it.index}" }) { indexed ->
                    LogRow(entry = indexed.value)
                }
                if (logPageCount > 1) {
                    item(key = "mine_log_pagination_${tab.name}") {
                        MinePaginationRow(
                            page = safePage,
                            pageCount = logPageCount,
                            note = " · 服务端单页结果本地分页",
                            onPrevious = { state.page = (safePage - 1).coerceAtLeast(1) },
                            onNext = { state.page = (safePage + 1).coerceAtMost(logPageCount) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MineUnderlineTabs(
    selected: MineRecordTab,
    onSelect: (MineRecordTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom,
        ) {
            MineRecordTab.entries.forEach { entry ->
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
private fun MineTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color? = null,
) {
    val colors = ExtendedTheme.colors
    val contentColor = when {
        !enabled -> colors.textDisabled
        color != null -> color
        else -> colors.accent
    }
    Text(
        text = text,
        style = TextStyles.chip,
        color = contentColor,
        maxLines = 1,
        modifier = modifier
            .clip(Corners.sm)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

@Composable
private fun CommentRow(
    reply: SavedReply,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onOpenVideo: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember(reply.rpid) { MutableInteractionSource() }
    var menuExpanded by remember(reply.rpid) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (selectionMode) {
                GlassCheckbox(checked = selected, onCheckedChange = null)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners.sm)
                        .background(colors.inset, Corners.sm)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = reply.message.ifBlank { "（空评论）" },
                        style = TextStyles.replyDense,
                        color = colors.text,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val reference = reply.videoTitle?.takeIf { it.isNotBlank() }
                    ?: if (reply.type == 1) "视频 av${reply.oid}" else "类型 ${reply.type} · ${reply.oid}"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners.sm)
                        .background(colors.inset, Corners.sm)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = reference,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (reply.type == 1) {
                        Icon(
                            imageVector = BiliIcons.ChevronRight,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                val meta = buildList {
                    if (reply.root > 0L || reply.parent > 0L) add("楼中楼")
                    if (reply.ctime > 0L) add(formatLibraryDate(reply.ctime))
                    if (reply.like > 0L) add("${reply.like} 赞")
                    if (reply.pictures.isNotEmpty()) add("${reply.pictures.size} 图")
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                }
            }
            if (!selectionMode) {
                Box(contentAlignment = Alignment.Center) {
                    GlassIconButton(
                        icon = BiliIcons.MoreVert,
                        contentDescription = "评论操作",
                        onClick = { menuExpanded = true },
                    )
                    GlassDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (onOpenVideo != null) {
                            GlassDropdownItem(
                                text = "打开视频",
                                onClick = {
                                    menuExpanded = false
                                    onOpenVideo()
                                },
                            )
                        }
                        GlassDropdownItem(
                            text = "删除本地记录",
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
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun LogRow(entry: ActivityLogEntry) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.reason.ifBlank { "记录" },
                    style = TextStyles.bodyCompact,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = entry.time,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                )
            }
            val formattedDelta = entry.delta.trim().let { raw ->
                if (raw.isNotEmpty() && !raw.startsWith("+") && !raw.startsWith("-")) "+$raw" else raw
            }
            Text(
                text = formattedDelta,
                style = TextStyles.name,
                color = if (formattedDelta.startsWith("-")) {
                    colors.warning
                } else {
                    colors.accent
                },
            )
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun MinePaginationRow(
    page: Int,
    pageCount: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    note: String = "",
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MineTextAction(
            text = "上一页",
            enabled = page > 1,
            onClick = onPrevious,
        )
        Text(
            text = "第 $page / $pageCount 页$note",
            style = TextStyles.caption,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        MineTextAction(
            text = "下一页",
            enabled = page < pageCount,
            onClick = onNext,
        )
    }
}

@Composable
private fun MineEmptyState(
    title: String,
    message: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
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
        if (actionText != null && onAction != null) {
            MineTextAction(
                text = actionText,
                onClick = onAction,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun MineErrorState(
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
        MineTextAction(text = "重试", onClick = onRetry)
    }
}

private suspend fun readReplyBackupFromUri(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开所选备份文件")
    input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > MAX_REPLY_BACKUP_BYTES) {
                throw IOException("备份文件超过 2 MiB 大小上限")
            }
            output.write(buffer, 0, read)
        }
        output.toByteArray().decodeToString()
    }
}

private suspend fun writeReplyBackupToUri(context: Context, uri: Uri, payload: String) = withContext(Dispatchers.IO) {
    context.contentResolver.openOutputStream(uri)?.use { output ->
        output.write(payload.toByteArray(Charsets.UTF_8))
    } ?: throw IOException("无法打开导出文件")
}
