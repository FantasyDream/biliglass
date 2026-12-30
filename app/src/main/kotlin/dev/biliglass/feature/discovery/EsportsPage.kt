package dev.biliglass.feature.discovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.data.discovery.EsportsMatch
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun EsportsPage(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val repository = rememberDiscoveryRepository()
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    val paged = remember(repository) {
        DiscoveryPagedState(scope, pageSize = 20, keyOf = { it.occurrenceId }) { page, limit ->
            repository.esports(page = page, pageSize = limit)
        }
    }
    val state by paged.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LaunchedEffect(paged) { paged.start() }
    LaunchedEffect(paged, state.items.size, state.hasMore, state.appending, state.refreshing) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && state.items.isNotEmpty() && last >= state.items.size - 4) {
                    paged.loadNext()
                }
            }
    }
    val refreshState = rememberPullRefreshState(refreshing = state.refreshing, onRefresh = { paged.refresh() })
    val groupedMatches = remember(state.items) {
        val groups = linkedMapOf<String, MutableList<EsportsMatch>>()
        state.items.forEach { match ->
            val date = matchDateLabel(match.startTimeSec)
            val key = listOfNotNull(
                match.seasonTitle?.takeIf { it.isNotBlank() },
                match.stage?.takeIf { it.isNotBlank() },
                date,
            ).distinct().joinToString(" · ").ifBlank { "赛事" }
            groups.getOrPut(key) { mutableListOf() }.add(match)
        }
        groups.map { (title, matches) -> title to matches.toList() }
    }

    fun openMatch(match: EsportsMatch) {
        when {
            match.liveStatus == 1 && match.liveRoomId != null ->
                navigator.navigate(LiveRoom(match.liveRoomId))
            match.aid != null || !match.bvid.isNullOrBlank() ->
                navigator.navigate(VideoDetail(bvid = match.bvid, aid = match.aid))
            !match.playBackUrl.isNullOrBlank() -> navigator.navigate(Web(match.playBackUrl))
            !match.collectionUrl.isNullOrBlank() -> navigator.navigate(Web(match.collectionUrl))
            match.liveRoomId != null -> navigator.navigate(LiveRoom(match.liveRoomId))
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("esports_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("赛事") },
                navigationIcon = {
                    GlassIconButton(icon = BiliIcons.ArrowBack, contentDescription = "返回", onClick = { navigator.navigateUp() })
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .pullRefresh(refreshState),
        ) {
            when {
                state.initialLoading && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
                state.initialError != null && state.items.isEmpty() -> DiscoveryStateBox(
                    message = state.initialError?.message ?: "赛事加载失败",
                    top = 16.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ) {
                    GlassButton(text = "重试", onClick = paged::retryInitial)
                }
                state.items.isEmpty() -> DiscoveryStateBox(
                    message = "暂无赛事安排",
                    top = 16.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ) {
                    GlassButton(text = "刷新", onClick = paged::refresh)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("esports_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    groupedMatches.forEach { (groupTitle, matches) ->
                        item(key = "esports_header_$groupTitle", contentType = "esports_header") {
                            Text(
                                text = groupTitle,
                                style = TextStyles.name,
                                color = colors.text,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        items(matches, key = { it.occurrenceId }, contentType = { "esports_match" }) { match ->
                            EsportsMatchCard(match = match, onClick = { openMatch(match) })
                        }
                    }
                    item(key = "esports_footer") { DiscoveryFooter(state = state, onRetryAppend = paged::retryAppend) }
                }
            }
            PullRefreshIndicator(
                refreshing = state.refreshing,
                state = refreshState,
                modifier = Modifier.align(Alignment.TopCenter),
                backgroundColor = colors.card,
                contentColor = colors.accent,
            )
        }
    }
}

@Composable
private fun EsportsMatchCard(
    match: EsportsMatch,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick, shape = Corners.md) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val statusText = when {
                match.liveStatus == 1 -> "直播中"
                match.status == 1 -> "进行中"
                else -> null
            }
            val time = formatMatchTime(match.startTimeSec)
            if (time != null || statusText != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = time.orEmpty(),
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    if (statusText != null) {
                        Text(text = statusText, style = TextStyles.caption, color = colors.accent)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = match.homeName,
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = scoreText(match),
                    style = TextStyles.name,
                    color = colors.accent,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.width(72.dp),
                )
                Text(
                    text = match.awayName,
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun scoreText(match: EsportsMatch): String {
    val home = match.homeScore
    val away = match.awayScore
    return if (home != null && away != null && (home > 0 || away > 0)) "$home - $away" else "VS"
}

private fun formatMatchTime(seconds: Long?): String? {
    if (seconds == null || seconds <= 0L) return null
    return runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(seconds * 1000L))
    }.getOrNull()
}

private fun matchDateLabel(seconds: Long?): String? {
    if (seconds == null || seconds <= 0L) return null
    return runCatching {
        SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(seconds * 1000L))
    }.getOrNull()
}
