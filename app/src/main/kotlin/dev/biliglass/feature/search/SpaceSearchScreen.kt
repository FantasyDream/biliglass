package dev.biliglass.feature.search

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun SpaceSearchScreen(
    mid: Long,
    name: String = "",
    initialKeyword: String = "",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val navigator = LocalNavigator.current
    val app = LocalContext.current.applicationContext as BiliGlassApp
    val factory = remember(app, mid, initialKeyword) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SpaceSearchViewModel(app, mid, initialKeyword) as T
        }
    }
    val viewModel: SpaceSearchViewModel = viewModel(key = "space_search_$mid", factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentState by rememberUpdatedState(state)
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val coroutineScope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    var dismissedIds by remember(viewModel) { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember(viewModel) { mutableStateOf<String?>(null) }
    val visibleResults = remember(state.results, dismissedIds) {
        if (dismissedIds.isEmpty()) state.results else state.results.filterNot { it.id in dismissedIds }
    }

    LaunchedEffect(state.submitted) {
        runCatching { listState.scrollToItem(0) }
        dismissedIds = emptySet()
        feedbackError = null
    }
    LaunchedEffect(listState, visibleResults.size, state.hasMore, state.loadingMore, state.appendError, state.loading) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (
                    last >= 0 && visibleResults.isNotEmpty() && last >= visibleResults.size - 3 &&
                    state.hasMore && state.appendError == null && !state.loadingMore && !state.loading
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

    fun submitFeedback(card: dev.biliglass.data.search.SearchCardDto, feedItem: dev.biliglass.data.feed.FeedItem, blockOwner: Boolean) {
        val requestSubmitted = state.submitted
        dismissedIds = dismissedIds + card.id
        feedbackError = null
        coroutineScope.launch {
            val result = if (blockOwner) {
                storage.feedbackRepository.blockOwner(feedItem)
            } else {
                storage.feedbackRepository.markNotInterested(feedItem)
            }
            if (result.isFailure && currentState.submitted == requestSubmitted && card.id in dismissedIds) {
                dismissedIds = dismissedIds - card.id
                feedbackError = "反馈保存失败，请重试"
            }
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("space_search_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(if (name.isBlank()) "空间搜索" else "$name · 空间搜索") },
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
                        modifier = Modifier.weight(1f).testTag("space_search_input"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (state.keyword.isEmpty()) {
                                    Text(
                                        text = "搜索 UP 主投稿",
                                        style = TextStyles.bodyCompact,
                                        color = colors.onSearchField,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    if (state.keyword.isNotEmpty()) {
                        GlassIconButton(
                            icon = BiliIcons.Close,
                            contentDescription = "清空搜索",
                            onClick = { viewModel.updateKeyword("") },
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                GlassButton(
                    text = "搜索",
                    onClick = { submit() },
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
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && visibleResults.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                    state.error != null && visibleResults.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(text = state.error ?: "加载失败", style = TextStyles.body, color = colors.text)
                        Spacer(Modifier.height(8.dp))
                        GlassButton(text = "重试", onClick = viewModel::retryInitial)
                    }
                    visibleResults.isEmpty() -> Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (state.submitted.isNotBlank()) "没有找到匹配的投稿" else "该 UP 主暂无投稿",
                            style = TextStyles.body,
                            color = colors.text,
                        )
                        Spacer(Modifier.height(8.dp))
                        GlassButton(text = "刷新", prominent = false, onClick = viewModel::retryInitial)
                    }
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().testTag("space_search_results"),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item(key = "space_count") {
                            Text(
                                text = "共 ${state.numResults} 个投稿",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                            )
                        }
                        items(visibleResults, key = { it.id }) { card ->
                            val feedItem = remember(card) { card.toFeedItem(prefix = "space:$mid") }
                            VideoRowCard(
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
                            )
                        }
                        item(key = "space_footer") {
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
                                        )
                                        GlassButton(text = "重试", prominent = false, onClick = viewModel::retryAppend)
                                    }
                                    state.hasMore -> GlassButton(
                                        text = "加载更多",
                                        prominent = false,
                                        onClick = { viewModel.loadMore() },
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
            }
        }
    }
}
