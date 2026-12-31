package dev.biliglass.feature.search

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.search.SearchScope
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTab
import dev.biliglass.designsystem.scaffold.GlassTabRow
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.TabText
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSearch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ScopedSearchScreen(
    initialScope: SearchScope,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    initialKeyword: String = "",
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val factory = remember(app, initialScope, initialKeyword) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ScopedSearchViewModel(app, initialScope, initialKeyword) as T
        }
    }
    val viewModel: ScopedSearchViewModel = viewModel(
        key = "scoped_search_${initialScope.name}",
        factory = factory,
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentState by rememberUpdatedState(state)
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val coroutineScope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var dismissedIds by remember(viewModel) { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember(viewModel) { mutableStateOf<String?>(null) }
    val visibleResults = remember(state.results, dismissedIds) {
        if (dismissedIds.isEmpty()) state.results else state.results.filterNot { it.id in dismissedIds }
    }
    if (onBack != null) {
        BackHandler { onBack() }
    }

    LaunchedEffect(state.submitted, state.scope) {
        runCatching { listState.scrollToItem(0) }
        feedbackError = null
    }
    LaunchedEffect(state.scope) {
        dismissedIds = emptySet()
        feedbackError = null
    }
    LaunchedEffect(listState, visibleResults.size, state.hasMore, state.loadingMore, state.appendError) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (
                    last >= 0 && visibleResults.isNotEmpty() && last >= visibleResults.size - 3 &&
                    state.hasMore && !state.loading && !state.loadingMore && state.appendError == null
                ) {
                    viewModel.loadMore()
                }
            }
    }

    fun submit() {
        viewModel.submit(state.keyword)
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun submitFeedback(
        card: dev.biliglass.data.search.SearchCardDto,
        feedItem: dev.biliglass.data.feed.FeedItem,
        blockOwner: Boolean,
    ) {
        val requestScope = state.scope
        val requestSubmitted = state.submitted
        dismissedIds = dismissedIds + card.id
        feedbackError = null
        coroutineScope.launch {
            val result = if (blockOwner) {
                storage.feedbackRepository.blockOwner(feedItem)
            } else {
                storage.feedbackRepository.markNotInterested(feedItem)
            }
            if (result.isFailure &&
                currentState.scope == requestScope &&
                currentState.submitted == requestSubmitted &&
                card.id in dismissedIds
            ) {
                dismissedIds = dismissedIds - card.id
                feedbackError = "反馈保存失败，请重试"
            }
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("scoped_search_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("范围搜索") },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(colors.searchField, Corners.full)
                        .clip(Corners.full)
                        .padding(start = 12.dp),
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
                        value = state.keyword,
                        onValueChange = viewModel::updateKeyword,
                        singleLine = true,
                        textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier.weight(1f).testTag("scoped_search_input"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (state.keyword.isEmpty()) {
                                    Text(
                                        text = "在${state.scope.label}中搜索",
                                        style = TextStyles.bodyCompact,
                                        color = colors.onSearchField,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (state.keyword.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = {
                                        viewModel.updateKeyword("")
                                        viewModel.clearKeyword()
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = BiliIcons.Close,
                                contentDescription = "清空",
                                tint = colors.onSearchField,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        Spacer(Modifier.width(12.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                GlassButton(
                    text = "搜索",
                    onClick = { submit() },
                )
            }

            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                GlassTabRow(
                    selectedTabIndex = state.scope.ordinal,
                    onSelect = { index -> SearchScope.entries.getOrNull(index)?.let(viewModel::setScope) },
                    fill = false,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SearchScope.entries.forEach { item ->
                        val selected = item == state.scope
                        GlassTab(
                            selected = selected,
                            onClick = { viewModel.setScope(item) },
                            text = { TabText(text = item.label, selected = selected) },
                            modifier = Modifier.testTag("scoped_search_${item.name.lowercase()}"),
                        )
                    }
                }
            }
            if (state.actionError != null) {
                Text(
                    text = state.actionError ?: "",
                    style = TextStyles.caption,
                    color = colors.accent,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (feedbackError != null) {
                Text(
                    text = feedbackError ?: "",
                    style = TextStyles.caption,
                    color = colors.accent,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            when {
                state.loading && visibleResults.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
                state.error != null && visibleResults.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = state.error ?: "加载失败",
                        style = TextStyles.body,
                        color = colors.text,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (state.loginRequired) {
                        Text(
                            text = "登录后可搜索自己的${state.scope.label}内容",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                        GlassButton(text = "去登录", onClick = { navigator.navigate(Login) })
                    } else {
                        GlassButton(text = "重试", onClick = viewModel::retryInitial)
                    }
                }
                visibleResults.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = if (state.submitted.isNotEmpty()) {
                            "没有找到匹配的${state.scope.label}内容"
                        } else {
                            "暂无${state.scope.label}内容"
                        },
                        style = TextStyles.body,
                        color = colors.text,
                    )
                    Spacer(Modifier.height(8.dp))
                    GlassButton(text = "刷新", prominent = false, onClick = viewModel::retryInitial)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("scoped_search_results"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(visibleResults, key = { it.id }) { card ->
                        val feedItem = remember(card, state.scope) {
                            card.toFeedItem(prefix = "scoped:${state.scope.name.lowercase()}")
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            VideoRowCard(
                                modifier = Modifier.weight(1f),
                                item = feedItem,
                                onClick = { routeSearchCard(navigator, card) },
                                onNotInterested = if (feedItem.canPersistNotInterested()) {
                                    { submitFeedback(card, feedItem, blockOwner = false) }
                                } else {
                                    null
                                },
                                onBlockOwner = if (feedItem.canPersistBlockOwner()) {
                                    { submitFeedback(card, feedItem, blockOwner = true) }
                                } else {
                                    null
                                },
                                onSearchOwner = feedItem.ownerMid?.takeIf { it > 0L }?.let { mid ->
                                    {
                                        navigator.navigate(
                                            MemberSearch(
                                                mid = mid,
                                                name = feedItem.ownerName,
                                                keyword = if (feedItem.isUserResult) "" else state.submitted,
                                            ),
                                        )
                                    }
                                },
                            )
                            if (state.scope == SearchScope.History && !card.deleteKey.isNullOrBlank()) {
                                var confirming by remember(card.id) { mutableStateOf(false) }
                                GlassIconButton(
                                    icon = BiliIcons.Close,
                                    contentDescription = "删除记录：${feedItem.title}",
                                    enabled = state.deletingId == null,
                                    onClick = { confirming = true },
                                    modifier = Modifier.testTag("scoped_delete_${card.id}"),
                                )
                                if (confirming) {
                                    GlassConfirmDialog(
                                        title = "删除这条观看记录？",
                                        message = feedItem.title,
                                        confirmText = "删除",
                                        destructive = true,
                                        onDismiss = { confirming = false },
                                        onConfirm = {
                                            confirming = false
                                            if (state.deletingId == null) viewModel.deleteResult(card)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item(key = "scoped_footer") {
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
                                        text = state.appendError ?: "",
                                        style = TextStyles.caption,
                                        color = colors.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    GlassButton(text = "重试", prominent = false, onClick = viewModel::retryAppend)
                                }
                                state.hasMore -> GlassButton(text = "加载更多", prominent = false, onClick = { viewModel.loadMore() })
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
        }
    }
}
