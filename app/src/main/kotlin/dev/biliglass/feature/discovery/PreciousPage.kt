package dev.biliglass.feature.discovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Text
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.VideoRowCard
import dev.biliglass.feature.search.canPersistBlockOwner
import dev.biliglass.feature.search.canPersistNotInterested
import dev.biliglass.feature.search.routeFeedItem
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun PreciousPage(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val app = LocalContext.current.applicationContext as BiliGlassApp
    val repository = rememberDiscoveryRepository()
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember { mutableStateOf<String?>(null) }
    val paged = remember(repository) {
        DiscoveryPagedState(scope, pageSize = 100, keyOf = { it.occurrenceId }) { page, limit ->
            repository.precious(page = page, pageSize = limit)
        }
    }
    val state by paged.state.collectAsStateWithLifecycle()
    val visibleItems = remember(state.items, dismissed) {
        if (dismissed.isEmpty()) state.items else state.items.filterNot { it.occurrenceId in dismissed }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(paged) { paged.start() }
    LaunchedEffect(feedbackError) {
        if (feedbackError != null) {
            delay(3000L)
            feedbackError = null
        }
    }
    LaunchedEffect(paged, visibleItems.size, state.hasMore, state.appending, state.refreshing) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && visibleItems.isNotEmpty() && last >= visibleItems.size - 4) {
                    paged.loadNext()
                }
            }
    }
    fun feedback(item: dev.biliglass.data.feed.FeedItem, blockOwner: Boolean) {
        val key = item.occurrenceId
        dismissed = dismissed + key
        scope.launch {
            val result = if (blockOwner) storage.feedbackRepository.blockOwner(item) else storage.feedbackRepository.markNotInterested(item)
            if (result.isFailure) {
                dismissed = dismissed - key
                feedbackError = "反馈保存失败，请重试"
            }
        }
    }
    val refreshState = rememberPullRefreshState(refreshing = state.refreshing, onRefresh = { paged.refresh() })

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("precious_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("入站必刷") },
                navigationIcon = {
                    GlassIconButton(icon = BiliIcons.ArrowBack, contentDescription = "返回", onClick = { navigator.navigateUp() })
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = "我不允许还有人没看过这些宝藏视频",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 6.dp, bottom = 4.dp),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pullRefresh(refreshState),
            ) {
                when {
                    state.initialLoading && visibleItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                    state.initialError != null && visibleItems.isEmpty() -> DiscoveryStateBox(
                        message = state.initialError?.message ?: "加载失败",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(text = "重试", onClick = paged::retryInitial)
                    }
                    visibleItems.isEmpty() -> DiscoveryStateBox(
                        message = if (state.hasMore) "当前内容已被过滤" else "暂无入站必刷内容",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(
                            text = if (state.hasMore) "继续加载" else "刷新",
                            onClick = if (state.hasMore) paged::retryAppend else paged::refresh,
                        )
                    }
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().testTag("precious_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = padding.calculateBottomPadding() + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(visibleItems, key = { _, item -> item.occurrenceId }) { index, item ->
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                DiscoveryRankLabel(rank = index + 1)
                                VideoRowCard(
                                    item = item,
                                    onClick = { routeFeedItem(navigator, item) },
                                    modifier = Modifier.weight(1f),
                                    onNotInterested = if (item.canPersistNotInterested()) {
                                        { feedback(item, blockOwner = false) }
                                    } else {
                                        null
                                    },
                                    onBlockOwner = if (item.canPersistBlockOwner()) {
                                        { feedback(item, blockOwner = true) }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        item(key = "precious_footer") { DiscoveryFooter(state = state, onRetryAppend = paged::retryAppend) }
                    }
                }
                PullRefreshIndicator(
                    refreshing = state.refreshing,
                    state = refreshState,
                    modifier = Modifier.align(Alignment.TopCenter),
                    backgroundColor = colors.card,
                    contentColor = colors.accent,
                )
                if (feedbackError != null) {
                    Text(
                        text = feedbackError ?: "",
                        style = TextStyles.caption,
                        color = colors.accent,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                    )
                }
            }
        }
    }
}
