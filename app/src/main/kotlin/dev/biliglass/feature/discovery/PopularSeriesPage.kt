package dev.biliglass.feature.discovery

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.discovery.PopularSeriesDetail
import dev.biliglass.data.discovery.PopularSeriesSummary
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun PopularSeriesPage(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val app = LocalContext.current.applicationContext as BiliGlassApp
    val repository = rememberDiscoveryRepository()
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors

    var seriesList by remember { mutableStateOf<List<PopularSeriesSummary>>(emptyList()) }
    var selectedNumber by rememberSaveable { mutableStateOf(0) }
    var detail by remember { mutableStateOf<PopularSeriesDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(emptySet<String>()) }
    var feedbackError by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        if (refreshing) refreshing = true else loading = detail == null && error == null
        if (seriesList.isEmpty()) {
            when (val listResult = repository.popularSeriesList()) {
                is ApiResult.Failure -> {
                    loading = false
                    refreshing = false
                    error = listResult.error.message.ifBlank { "每周必看加载失败" }
                    return@LaunchedEffect
                }
                is ApiResult.Success -> {
                    seriesList = listResult.value
                    if (selectedNumber <= 0) {
                        selectedNumber = listResult.value.firstOrNull()?.number ?: 0
                    }
                }
            }
        }
        val number = selectedNumber.takeIf { it > 0 }
        if (number == null) {
            loading = false
            refreshing = false
            if (error == null) error = "暂无每周必看内容"
            return@LaunchedEffect
        }
        if (detail == null || detail?.number != number) loading = true
        when (val result = repository.popularSeriesOne(number)) {
            is ApiResult.Failure -> {
                if (detail?.number != number) detail = null
                loading = false
                refreshing = false
                error = result.error.message.ifBlank { "每周必看加载失败" }
            }
            is ApiResult.Success -> {
                detail = result.value
                dismissed = emptySet()
                error = null
                loading = false
                refreshing = false
            }
        }
    }

    val visibleItems = remember(detail, dismissed) {
        detail?.items.orEmpty().filterNot { it.occurrenceId in dismissed }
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
    val refreshState = rememberPullRefreshState(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            tick++
        },
    )

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("popular_series_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("每周必看") },
                navigationIcon = {
                    GlassIconButton(icon = BiliIcons.ArrowBack, contentDescription = "返回", onClick = { navigator.navigateUp() })
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
        ) {
            if (seriesList.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    seriesList.forEach { series ->
                        GlassChip(
                            text = "第${series.number}期",
                            selected = selectedNumber > 0 && series.number == selectedNumber,
                            onClick = {
                                if (selectedNumber != series.number) {
                                    selectedNumber = series.number
                                    detail = null
                                    loading = true
                                    error = null
                                    tick++
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pullRefresh(refreshState),
            ) {
                when {
                    loading && detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                    error != null && detail == null -> DiscoveryStateBox(
                        message = error ?: "加载失败",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(
                            text = "重试",
                            onClick = {
                                error = null
                                loading = true
                                tick++
                            },
                        )
                    }
                    visibleItems.isEmpty() -> DiscoveryStateBox(
                        message = "本期内容为空或已被过滤",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(text = "刷新", onClick = { tick++ })
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("popular_series_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = padding.calculateBottomPadding() + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        detail?.let { current ->
                            item(key = "series_header") {
                                Column(modifier = Modifier.padding(bottom = 4.dp)) {
                                    Text(
                                        text = current.subject?.takeIf { it.isNotBlank() } ?: current.name,
                                        style = TextStyles.name,
                                        color = colors.text,
                                    )
                                    val subtitle = current.label ?: current.reminder
                                    if (!subtitle.isNullOrBlank()) {
                                        Text(
                                            text = subtitle,
                                            style = TextStyles.caption,
                                            color = colors.textSecondary,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        itemsIndexed(visibleItems, key = { _, item -> item.occurrenceId }) { _, item ->
                            VideoRowCard(
                                item = item,
                                onClick = { routeFeedItem(navigator, item) },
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
                }
                PullRefreshIndicator(
                    refreshing = refreshing,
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
