package dev.biliglass.feature.member

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.member.FollowGroup
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.member.RelationListKind
import dev.biliglass.data.member.RelationUser
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCheckbox
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val PlusIcon: ImageVector by lazy {
    ImageVector.Builder("Plus", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString("M12,5 L12,19 M5,12 L19,12").toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

private class RelationTabState {
    val listState = LazyListState()
    var items by mutableStateOf<List<RelationUser>>(emptyList())
    var page by mutableIntStateOf(1)
    var hasMore by mutableStateOf(false)
    var total by mutableStateOf<Long?>(null)
    var loading by mutableStateOf(true)
    var loadingMore by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var loadedKey by mutableStateOf<String?>(null)
    var retryKey by mutableIntStateOf(0)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RelationListPage(
    targetMid: Long? = null,
    initialKind: RelationListKind = RelationListKind.Following,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { MemberRepository(app.apiClient, app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val myId = sessions[AccountRole.Main]?.accountId
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    val effectiveMid = targetMid ?: myId
    val isSelf = targetMid == null || targetMid == myId
    val tabs = RelationListKind.entries
    val pagerState = rememberPagerState(
        initialPage = tabs.indexOf(initialKind).coerceAtLeast(0),
    ) { tabs.size }
    val currentTab = tabs.getOrNull(pagerState.currentPage.coerceIn(0, tabs.lastIndex)) ?: initialKind
    val kind = tabs.getOrNull(pagerState.settledPage.coerceIn(0, tabs.lastIndex)) ?: initialKind
    var keyword by remember { mutableStateOf("") }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var groups by remember { mutableStateOf<List<FollowGroup>>(emptyList()) }
    var selectedGroup by remember { mutableStateOf<FollowGroup?>(null) }
    var newGroupName by remember { mutableStateOf("") }
    var groupBusy by remember { mutableStateOf(false) }
    var renameGroupName by remember { mutableStateOf("") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedMids by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var batchBusy by remember { mutableStateOf(false) }
    var followOrder by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var actionsMenuExpanded by remember { mutableStateOf(false) }
    var showRenameGroupDialog by remember { mutableStateOf(false) }
    var totalsByKind by remember { mutableStateOf<Map<RelationListKind, Long?>>(emptyMap()) }
    val tabStates = remember(effectiveMid, loggedIn) { mutableMapOf<RelationListKind, RelationTabState>() }
    val searchFocus = remember { FocusRequester() }

    val showGroups = loggedIn && kind == RelationListKind.Following && isSelf
    val followingItems = tabStates[RelationListKind.Following]?.items.orEmpty()

    LaunchedEffect(initialKind) {
        val target = tabs.indexOf(initialKind).coerceAtLeast(0)
        if (pagerState.currentPage != target) {
            runCatching { pagerState.scrollToPage(target) }
        }
    }

    LaunchedEffect(showSearch) {
        if (showSearch) {
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
        }
    }

    LaunchedEffect(showGroups, reloadKey) {
        if (!showGroups) {
            groups = emptyList()
            selectedGroup = null
            return@LaunchedEffect
        }
        when (val result = repo.loadFollowGroups()) {
            is ApiResult.Success -> groups = result.value
            is ApiResult.Failure -> actionMessage = result.error.message
        }
    }

    LaunchedEffect(selectedGroup?.tagId) {
        renameGroupName = selectedGroup?.name.orEmpty()
    }

    fun loadMore(targetKind: RelationListKind, state: RelationTabState) {
        if (state.loading || state.loadingMore || !state.hasMore) return
        val group = selectedGroup
        val mid = effectiveMid
        if (targetKind != RelationListKind.Blacklist && mid == null) return
        state.loadingMore = true
        scope.launch {
            val nextPage = state.page + 1
            val keywordForRequest = if (
                targetKind == RelationListKind.Following && group == null && keyword.isNotBlank()
            ) {
                keyword.trim()
            } else {
                null
            }
            val result = when {
                targetKind == RelationListKind.Blacklist -> repo.loadBlacklist(nextPage, 50)
                targetKind == RelationListKind.Following && group != null ->
                    repo.loadTagMembers(group.tagId, nextPage, 20)
                targetKind == RelationListKind.Following && mid != null ->
                    repo.loadFollowings(mid, nextPage, 20, keywordForRequest, orderType = followOrder)
                targetKind == RelationListKind.Fans && mid != null -> repo.loadFans(mid, nextPage, 20)
                targetKind == RelationListKind.Common && mid != null ->
                    repo.loadCommonFollowings(mid, nextPage, 20)
                else -> null
            }
            if (result == null) {
                state.loadingMore = false
                return@launch
            }
            when (result) {
                is ApiResult.Success -> {
                    state.items = (state.items + result.value.items).distinctBy { it.mid }
                    state.page = nextPage
                    state.hasMore = result.value.hasMore && result.value.items.isNotEmpty()
                    state.total = result.value.total
                    totalsByKind = totalsByKind + (targetKind to (result.value.total ?: totalsByKind[targetKind]))
                }
                is ApiResult.Failure -> actionMessage = result.error.message
            }
            state.loadingMore = false
        }
    }

    fun updateUser(mid: Long, transform: (RelationUser) -> RelationUser) {
        tabStates.values.forEach { state ->
            if (state.items.any { it.mid == mid }) {
                state.items = state.items.map { if (it.mid == mid) transform(it) else it }
            }
        }
    }

    fun followUser(user: RelationUser, follow: Boolean) {
        if (!loggedIn) {
            navigator.navigate(Login)
            return
        }
        scope.launch {
            when (val outcome = repo.follow(user.mid, follow)) {
                is WriteOutcome.Confirmed -> {
                    updateUser(user.mid) { it.copy(isFollowing = follow) }
                    actionMessage = if (follow) "已关注 ${user.name}" else "已取消关注 ${user.name}"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "关注状态未确认，请刷新列表"
            }
        }
    }

    fun specialUser(user: RelationUser, special: Boolean) {
        if (!loggedIn) return
        scope.launch {
            when (val outcome = repo.setSpecialFollow(user.mid, special)) {
                is WriteOutcome.Confirmed -> {
                    updateUser(user.mid) { it.copy(isSpecialFollowed = special) }
                    actionMessage = if (special) "已设为特别关注" else "已取消特别关注"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "特别关注状态未确认"
            }
        }
    }

    fun blockUser(user: RelationUser, blocked: Boolean) {
        if (!loggedIn) return
        scope.launch {
            when (val outcome = repo.block(user.mid, blocked)) {
                is WriteOutcome.Confirmed -> {
                    if (blocked) {
                        tabStates.values.forEach { state ->
                            state.items = state.items.filterNot { it.mid == user.mid }
                        }
                    } else {
                        updateUser(user.mid) { it.copy(attribute = 0) }
                    }
                    actionMessage = if (blocked) "已拉黑 ${user.name}" else "已解除拉黑"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "拉黑状态未确认"
            }
        }
    }

    fun removeFan(user: RelationUser) {
        if (!loggedIn) return
        scope.launch {
            when (val outcome = repo.removeFan(user.mid)) {
                is WriteOutcome.Confirmed -> {
                    updateUser(user.mid) { it.copy(isFollowedBy = false) }
                    actionMessage = "已移除粉丝 ${user.name}"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "移除粉丝状态未确认"
            }
        }
    }

    suspend fun assignGroup(mids: List<Long>, group: FollowGroup, add: Boolean): List<Long> {
        val failures = mutableListOf<Long>()
        for (userMid in mids) {
            val existing = when (val tags = repo.loadUserTagIds(userMid)) {
                is ApiResult.Success -> tags.value
                is ApiResult.Failure -> {
                    failures += userMid
                    continue
                }
            }
            val next = if (add) (existing + group.tagId).distinct() else existing - group.tagId
            if (next == existing) continue
            when (val outcome = repo.setUserTags(userMid, next)) {
                is WriteOutcome.Confirmed -> Unit
                is WriteOutcome.Rejected, is WriteOutcome.Uncertain -> failures += userMid
            }
        }
        return failures
    }

    fun moveGroup(index: Int, delta: Int) {
        if (groupBusy) return
        val target = index + delta
        if (index !in groups.indices || target !in groups.indices) return
        groupBusy = true
        scope.launch {
            val ids = groups.map { it.tagId }.toMutableList()
            val moved = ids.removeAt(index)
            ids.add(target, moved)
            when (val outcome = repo.sortFollowTags(ids)) {
                is WriteOutcome.Confirmed -> {
                    when (val loaded = repo.loadFollowGroups()) {
                        is ApiResult.Success -> {
                            groups = loaded.value
                            selectedGroup = selectedGroup?.let { current ->
                                loaded.value.firstOrNull { it.tagId == current.tagId } ?: current
                            }
                        }
                        is ApiResult.Failure -> actionMessage = loaded.error.message
                    }
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "分组排序状态未确认"
            }
            groupBusy = false
        }
    }

    fun deleteGroup(group: FollowGroup) {
        if (groupBusy) return
        groupBusy = true
        scope.launch {
            when (val outcome = repo.deleteFollowTag(group.tagId)) {
                is WriteOutcome.Confirmed -> {
                    selectedGroup = null
                    actionMessage = "分组已删除"
                    when (val loaded = repo.loadFollowGroups()) {
                        is ApiResult.Success -> groups = loaded.value
                        is ApiResult.Failure -> Unit
                    }
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "删除分组状态未确认"
            }
            groupBusy = false
        }
    }

    var showCreateGroupDialog by remember { mutableStateOf(false) }
    if (showCreateGroupDialog) {
        GlassDialog(
            title = "新建关注分组",
            onDismiss = { if (!groupBusy) showCreateGroupDialog = false },
            dismissEnabled = !groupBusy,
            actions = {
                GlassButton(
                    text = "取消",
                    enabled = !groupBusy,
                    prominent = false,
                    onClick = { showCreateGroupDialog = false },
                )
                GlassButton(
                    text = if (groupBusy) "处理中…" else "创建",
                    enabled = !groupBusy && newGroupName.isNotBlank(),
                    onClick = {
                        val name = newGroupName.trim()
                        if (name.isNotEmpty()) {
                            groupBusy = true
                            scope.launch {
                                when (val outcome = repo.createFollowTag(name)) {
                                    is WriteOutcome.Confirmed -> {
                                        newGroupName = ""
                                        showCreateGroupDialog = false
                                        actionMessage = "分组已创建"
                                        when (val loaded = repo.loadFollowGroups()) {
                                            is ApiResult.Success -> groups = loaded.value
                                            is ApiResult.Failure -> Unit
                                        }
                                    }
                                    is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                    is WriteOutcome.Uncertain -> actionMessage = "分组创建状态未确认"
                                }
                                groupBusy = false
                            }
                        }
                    },
                )
            },
        ) {
            GlassInputField(
                value = newGroupName,
                onValueChange = { newGroupName = it.take(16) },
                placeholder = "分组名称（最多 16 字）",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    selectedGroup?.let { group ->
        if (showRenameGroupDialog) {
            GlassDialog(
                title = "重命名分组",
                onDismiss = { if (!groupBusy) showRenameGroupDialog = false },
                dismissEnabled = !groupBusy,
                actions = {
                    GlassButton(
                        text = "取消",
                        enabled = !groupBusy,
                        prominent = false,
                        onClick = { showRenameGroupDialog = false },
                    )
                    GlassButton(
                        text = if (groupBusy) "处理中…" else "保存",
                        enabled = !groupBusy && renameGroupName.isNotBlank(),
                        onClick = {
                            val name = renameGroupName.trim()
                            if (name.isNotEmpty()) {
                                groupBusy = true
                                scope.launch {
                                    when (val outcome = repo.updateFollowTag(group.tagId, name)) {
                                        is WriteOutcome.Confirmed -> {
                                            actionMessage = "分组已改名"
                                            when (val loaded = repo.loadFollowGroups()) {
                                                is ApiResult.Success -> {
                                                    groups = loaded.value
                                                    selectedGroup = loaded.value.firstOrNull { it.tagId == group.tagId }
                                                }
                                                is ApiResult.Failure -> Unit
                                            }
                                            showRenameGroupDialog = false
                                        }
                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                        is WriteOutcome.Uncertain -> actionMessage = "分组改名状态未确认"
                                    }
                                    groupBusy = false
                                }
                            }
                        },
                    )
                },
            ) {
                GlassInputField(
                    value = renameGroupName,
                    onValueChange = { renameGroupName = it.take(16) },
                    placeholder = "分组名称（最多 16 字）",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    GlassPageScaffold(
        title = "关系列表",
        modifier = modifier,
        onBack = onBack,
        actionsInCapsule = false,
        actions = {
            GlassIconButton(
                icon = BiliIcons.Search,
                contentDescription = if (showSearch) "收起搜索" else "搜索",
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) keyword = ""
                },
            )
            if (showGroups) {
                GlassIconButton(
                    icon = PlusIcon,
                    contentDescription = "新建关注分组",
                    onClick = { showCreateGroupDialog = true },
                )
            }
            Box {
                GlassIconButton(
                    icon = BiliIcons.MoreVert,
                    contentDescription = "列表菜单",
                    onClick = { actionsMenuExpanded = true },
                )
                GlassDropdownMenu(
                    expanded = actionsMenuExpanded,
                    onDismissRequest = { actionsMenuExpanded = false },
                ) {
                    if (kind == RelationListKind.Following) {
                        GlassDropdownItem(
                            text = "最近关注",
                            selected = followOrder.isEmpty(),
                            onClick = {
                                followOrder = ""
                                actionsMenuExpanded = false
                            },
                        )
                        GlassDropdownItem(
                            text = "最常访问",
                            selected = followOrder == "attention",
                            onClick = {
                                followOrder = "attention"
                                actionsMenuExpanded = false
                            },
                        )
                    }
                    if (showGroups) {
                        GlassDropdownItem(
                            text = if (selectionMode) "退出批量选择" else "批量选择",
                            selected = selectionMode,
                            onClick = {
                                selectionMode = !selectionMode
                                if (!selectionMode) selectedMids = emptySet()
                                actionsMenuExpanded = false
                            },
                        )
                    }
                    selectedGroup?.let { group ->
                        val index = groups.indexOfFirst { it.tagId == group.tagId }
                        GlassDropdownItem(
                            text = "重命名分组",
                            onClick = {
                                actionsMenuExpanded = false
                                showRenameGroupDialog = true
                            },
                        )
                        if (index > 0) {
                            GlassDropdownItem(
                                text = "上移分组",
                                onClick = {
                                    actionsMenuExpanded = false
                                    moveGroup(index, -1)
                                },
                            )
                        }
                        if (index in 0 until groups.lastIndex) {
                            GlassDropdownItem(
                                text = "下移分组",
                                onClick = {
                                    actionsMenuExpanded = false
                                    moveGroup(index, 1)
                                },
                            )
                        }
                        GlassDropdownItem(
                            text = "删除分组",
                            destructive = true,
                            onClick = {
                                actionsMenuExpanded = false
                                deleteGroup(group)
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        val safeStart = padding.calculateStartPadding(layoutDirection)
        val safeEnd = padding.calculateEndPadding(layoutDirection)
        val bottomPadding = padding.calculateBottomPadding() + 12.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = safeStart,
                    top = padding.calculateTopPadding(),
                    end = safeEnd,
                ),
        ) {
            if (showSearch) {
                GlassInputField(
                    value = keyword,
                    onValueChange = { keyword = it.take(60) },
                    placeholder = "搜索用户名或签名",
                    leadingIcon = BiliIcons.Search,
                    focusRequester = searchFocus,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            InkUnderlineTabBar(
                labels = tabs.map { item ->
                    val count = totalsByKind[item]
                    if (count != null) "${item.label} (${CountLabel(count)})" else item.label
                },
                selectedIndex = tabs.indexOf(currentTab),
                onSelect = { index ->
                    if (index in tabs.indices) {
                        scope.launch {
                            runCatching { pagerState.animateScrollToPage(index) }
                        }
                    }
                },
            )
            if (showGroups && groups.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassChip(
                        text = "全部关注",
                        selected = selectedGroup == null,
                        onClick = { selectedGroup = null },
                    )
                    groups.forEach { group ->
                        GlassChip(
                            text = "${group.name} (${group.count})",
                            selected = selectedGroup?.tagId == group.tagId,
                            onClick = { selectedGroup = if (selectedGroup?.tagId == group.tagId) null else group },
                        )
                    }
                }
            }
            if (selectionMode && showGroups) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassChip(
                        text = "全选本页",
                        onClick = { selectedMids = followingItems.map { it.mid }.toSet() },
                    )
                    val group = selectedGroup
                    GlassChip(
                        text = if (group != null) "移入 ${group.name}" else "先选分组",
                        selected = false,
                        onClick = {
                            if (group == null || selectedMids.isEmpty() || batchBusy) {
                                if (group == null) actionMessage = "请先选择一个分组"
                                return@GlassChip
                            }
                            batchBusy = true
                            scope.launch {
                                val targets = selectedMids.toList()
                                val failed = assignGroup(targets, group, add = true)
                                actionMessage = if (failed.isEmpty()) {
                                    "已将 ${targets.size} 人移入 ${group.name}"
                                } else {
                                    val names = failed.take(3).joinToString("、") { failedMid ->
                                        followingItems.firstOrNull { it.mid == failedMid }?.name ?: failedMid.toString()
                                    }
                                    "已移入 ${targets.size - failed.size} 人，${failed.size} 人失败（$names）"
                                }
                                selectedMids = emptySet()
                                batchBusy = false
                                reloadKey++
                            }
                        },
                    )
                    GlassChip(
                        text = "移出当前分组",
                        onClick = {
                            val targetGroup = group ?: return@GlassChip
                            if (selectedMids.isEmpty() || batchBusy) return@GlassChip
                            batchBusy = true
                            scope.launch {
                                val targets = selectedMids.toList()
                                val failed = assignGroup(targets, targetGroup, add = false)
                                actionMessage = if (failed.isEmpty()) {
                                    "已将 ${targets.size} 人移出 ${targetGroup.name}"
                                } else {
                                    val names = failed.take(3).joinToString("、") { failedMid ->
                                        followingItems.firstOrNull { it.mid == failedMid }?.name ?: failedMid.toString()
                                    }
                                    "已移出 ${targets.size - failed.size} 人，${failed.size} 人失败（$names）"
                                }
                                selectedMids = emptySet()
                                batchBusy = false
                                reloadKey++
                            }
                        },
                    )
                    if (selectedMids.isNotEmpty()) {
                        Text(
                            "已选 ${selectedMids.size} 人",
                            style = TextStyles.footnote,
                            color = ExtendedTheme.colors.textSecondary,
                        )
                    }
                }
            }
            actionMessage?.let { message ->
                StatusBanner(message, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                beyondViewportPageCount = 1,
                key = { page -> tabs.getOrNull(page)?.id ?: page },
            ) { page ->
                val pageKind = tabs.getOrNull(page) ?: return@HorizontalPager
                val state = tabStates.getOrPut(pageKind) { RelationTabState() }
                val isActive = pageKind == currentTab
                val pageNeedsLogin = !loggedIn && (pageKind == RelationListKind.Blacklist ||
                    pageKind == RelationListKind.Common || targetMid == null)
                val requestKey = when (pageKind) {
                    RelationListKind.Following -> listOf(
                        effectiveMid?.toString() ?: "self",
                        selectedGroup?.tagId?.toString() ?: "all",
                        if (selectedGroup == null) followOrder else "",
                        if (selectedGroup == null) keyword.trim() else "",
                        reloadKey.toString(),
                        state.retryKey.toString(),
                    ).joinToString("|")
                    else -> listOf(
                        pageKind.id,
                        effectiveMid?.toString() ?: "self",
                        reloadKey.toString(),
                        state.retryKey.toString(),
                    ).joinToString("|")
                }

                LaunchedEffect(
                    pageKind,
                    effectiveMid,
                    loggedIn,
                    keyword,
                    selectedGroup?.tagId,
                    followOrder,
                    reloadKey,
                    state.retryKey,
                    isActive,
                    targetMid,
                ) {
                    if (!isActive) return@LaunchedEffect
                    if (pageNeedsLogin || (pageKind != RelationListKind.Blacklist && effectiveMid == null)) {
                        state.loading = false
                        state.items = emptyList()
                        state.hasMore = false
                        state.errorMessage = null
                        state.loadedKey = requestKey
                        return@LaunchedEffect
                    }
                    if (state.loadedKey == requestKey) {
                        state.loading = false
                        return@LaunchedEffect
                    }
                    if (
                        pageKind == RelationListKind.Following &&
                        selectedGroup == null &&
                        keyword.isNotBlank()
                    ) {
                        delay(250)
                    }
                    state.loading = true
                    state.errorMessage = null
                    actionMessage = null
                    val group = selectedGroup
                    val mid = effectiveMid
                    val keywordForRequest = if (
                        pageKind == RelationListKind.Following && group == null && keyword.isNotBlank()
                    ) {
                        keyword.trim()
                    } else {
                        null
                    }
                    val result = when {
                        pageKind == RelationListKind.Blacklist -> repo.loadBlacklist(1, 50)
                        pageKind == RelationListKind.Following && group != null ->
                            repo.loadTagMembers(group.tagId, 1, 20)
                        pageKind == RelationListKind.Following && mid != null ->
                            repo.loadFollowings(mid, 1, 20, keywordForRequest, orderType = followOrder)
                        pageKind == RelationListKind.Fans && mid != null -> repo.loadFans(mid, 1, 20)
                        pageKind == RelationListKind.Common && mid != null ->
                            repo.loadCommonFollowings(mid, 1, 20)
                        else -> null
                    }
                    if (result == null) {
                        state.loading = false
                        return@LaunchedEffect
                    }
                    when (result) {
                        is ApiResult.Success -> {
                            state.items = result.value.items
                            state.page = 1
                            state.hasMore = result.value.hasMore
                            state.total = result.value.total
                            state.loadedKey = requestKey
                            totalsByKind = totalsByKind + (pageKind to (result.value.total ?: totalsByKind[pageKind]))
                        }
                        is ApiResult.Failure -> {
                            state.items = emptyList()
                            state.hasMore = false
                            state.errorMessage = result.error.message
                            state.loadedKey = requestKey
                        }
                    }
                    state.loading = false
                }

                val pageSemantics = if (isActive) Modifier else Modifier.clearAndSetSemantics { }
                Box(modifier = pageSemantics.fillMaxSize()) {
                    when {
                        pageNeedsLogin -> Box(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            EmptyStateCard(
                                title = "登录后查看关系列表",
                                message = "黑名单与个人关注关系需要主账号登录。",
                                actionText = "去登录",
                                onAction = { navigator.navigate(Login) },
                            )
                        }
                        state.loading -> Box(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            EmptyStateCard(
                                title = "正在加载",
                                message = "正在获取关系列表…",
                            )
                        }
                        state.errorMessage != null -> Box(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            EmptyStateCard(
                                title = "关系列表加载失败",
                                message = state.errorMessage.orEmpty(),
                                actionText = "重试",
                                onAction = { state.retryKey++ },
                            )
                        }
                        else -> {
                            val visible = if (keyword.isBlank()) {
                                state.items
                            } else {
                                state.items.filter {
                                    it.name.contains(keyword, true) || it.sign.contains(keyword, true)
                                }
                            }
                            LazyColumn(
                                state = state.listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = bottomPadding),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (visible.isEmpty()) {
                                    item(key = "empty") {
                                        EmptyStateCard(
                                            title = "暂无用户",
                                            message = if (keyword.isNotBlank()) {
                                                "没有匹配“$keyword”的用户"
                                            } else {
                                                "这个列表目前为空。"
                                            },
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    }
                                } else {
                                    items(visible, key = { it.mid }) { user ->
                                        RelationUserCard(
                                            user = user,
                                            kind = pageKind,
                                            selectedGroup = selectedGroup,
                                            selectionMode = selectionMode && pageKind == RelationListKind.Following,
                                            selected = selectionMode && user.mid in selectedMids,
                                            onClick = {
                                                if (selectionMode && pageKind == RelationListKind.Following) {
                                                    selectedMids = if (user.mid in selectedMids) {
                                                        selectedMids - user.mid
                                                    } else {
                                                        selectedMids + user.mid
                                                    }
                                                } else {
                                                    navigator.navigate(MemberSpace(user.mid))
                                                }
                                            },
                                            onFollow = { followUser(user, !user.isFollowing) },
                                            onSpecial = { specialUser(user, !user.isSpecialFollowed) },
                                            onRemoveFan = { removeFan(user) },
                                            onBlock = { blockUser(user, pageKind != RelationListKind.Blacklist) },
                                            onAssignGroup = {
                                                val group = selectedGroup
                                                if (group != null) {
                                                    scope.launch {
                                                        when (val tags = repo.loadUserTagIds(user.mid)) {
                                                            is ApiResult.Success -> {
                                                                val alreadyIn = group.tagId in tags.value
                                                                val next = if (alreadyIn) {
                                                                    tags.value - group.tagId
                                                                } else {
                                                                    (tags.value + group.tagId).distinct()
                                                                }
                                                                when (val outcome = repo.setUserTags(user.mid, next)) {
                                                                    is WriteOutcome.Confirmed -> {
                                                                        actionMessage = if (alreadyIn) {
                                                                            "已将 ${user.name} 移出 ${group.name}"
                                                                        } else {
                                                                            "已将 ${user.name} 加入 ${group.name}"
                                                                        }
                                                                        reloadKey++
                                                                    }
                                                                    is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                                    is WriteOutcome.Uncertain -> actionMessage = "分组更新状态未确认"
                                                                }
                                                            }
                                                            is ApiResult.Failure -> actionMessage = "读取用户分组失败：${tags.error.message}"
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                item(key = "footer") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        when {
                                            state.loadingMore -> Text(
                                                "正在加载更多…",
                                                style = TextStyles.caption,
                                                color = ExtendedTheme.colors.textSecondary,
                                            )
                                            state.hasMore -> GlassButton(
                                                text = "加载更多",
                                                prominent = false,
                                                onClick = { loadMore(pageKind, state) },
                                            )
                                            else -> Text(
                                                text = state.total?.let { "共 $it 人" } ?: "已加载全部",
                                                style = TextStyles.caption,
                                                color = ExtendedTheme.colors.textSecondary,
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

@Composable
private fun RelationUserCard(
    user: RelationUser,
    kind: RelationListKind,
    selectedGroup: FollowGroup?,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onFollow: () -> Unit,
    onSpecial: () -> Unit,
    onRemoveFan: () -> Unit,
    onBlock: () -> Unit,
    onAssignGroup: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    var menuExpanded by remember(user.mid) { mutableStateOf(false) }
    val interaction = remember(user.mid) { MutableInteractionSource() }
    val isBlacklist = kind == RelationListKind.Blacklist
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.md),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selectionMode) {
            GlassCheckbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(32.dp),
            )
        }
        MemberAvatar(user.face, user.name, size = 44.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = user.name,
                    style = TextStyles.nameCompact,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val tag = when {
                    user.isSpecialFollowed && user.isFollowedBy && user.isFollowing -> "特别关注 · 互关"
                    user.isSpecialFollowed -> "特别关注"
                    user.isFollowedBy && user.isFollowing -> "互关"
                    else -> null
                }
                if (tag != null) {
                    Text(
                        text = tag,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = user.sign.ifBlank { "UID ${user.mid}" },
                style = TextStyles.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!selectionMode) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (isBlacklist) {
                    GlassChip(
                        text = "移除黑名单",
                        selected = false,
                        onClick = onBlock,
                    )
                } else {
                    GlassChip(
                        text = if (user.isFollowing) "已关注" else "关注",
                        selected = !user.isFollowing,
                        onClick = onFollow,
                    )
                }
                Box {
                    GlassIconButton(
                        icon = BiliIcons.MoreVert,
                        contentDescription = "更多操作",
                        onClick = { menuExpanded = true },
                        tint = colors.textSecondary,
                    )
                    GlassDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (isBlacklist) {
                            GlassDropdownItem(
                                text = "移除黑名单",
                                onClick = {
                                    menuExpanded = false
                                    onBlock()
                                },
                            )
                        } else {
                            if (user.isFollowing) {
                                GlassDropdownItem(
                                    text = if (user.isSpecialFollowed) "取消特别关注" else "设为特别关注",
                                    selected = user.isSpecialFollowed,
                                    onClick = {
                                        menuExpanded = false
                                        onSpecial()
                                    },
                                )
                            }
                            if (selectedGroup != null && kind == RelationListKind.Following) {
                                GlassDropdownItem(
                                    text = "${selectedGroup.name}（加入/移出）",
                                    onClick = {
                                        menuExpanded = false
                                        onAssignGroup()
                                    },
                                )
                            }
                            if (kind == RelationListKind.Fans && user.isFollowedBy) {
                                GlassDropdownItem(
                                    text = "移除粉丝",
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        onRemoveFan()
                                    },
                                )
                            }
                            GlassDropdownItem(
                                text = if (user.isFollowing) "取消关注" else "关注",
                                onClick = {
                                    menuExpanded = false
                                    onFollow()
                                },
                            )
                            GlassDropdownItem(
                                text = "拉黑",
                                destructive = true,
                                onClick = {
                                    menuExpanded = false
                                    onBlock()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
