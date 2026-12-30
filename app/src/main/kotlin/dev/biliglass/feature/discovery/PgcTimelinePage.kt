package dev.biliglass.feature.discovery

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.data.discovery.PgcKind
import dev.biliglass.data.discovery.PgcTimelineDay
import dev.biliglass.data.discovery.PgcTimelineEpisode
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterialApi::class)
@Composable
fun PgcTimelinePage(
    kind: PgcKind = PgcKind.Bangumi,
    modifier: Modifier = Modifier,
) {
    val navigator = LocalNavigator.current
    val repository = rememberDiscoveryRepository()
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    var days by remember(kind) { mutableStateOf<List<PgcTimelineDay>>(emptyList()) }
    var selectedDay by rememberSaveable(kind) { mutableStateOf(-1) }
    var loading by remember(kind) { mutableStateOf(true) }
    var refreshing by remember(kind) { mutableStateOf(false) }
    var error by remember(kind) { mutableStateOf<String?>(null) }
    var tick by remember(kind) { mutableStateOf(0) }
    val dayListState = remember(kind) { LazyListState() }
    val dayContentStates = remember(kind) { mutableMapOf<Long, LazyListState>() }
    val pagerState = rememberPagerState(initialPage = 0) { days.size }

    LaunchedEffect(kind, tick) {
        if (days.isEmpty()) loading = true
        when (val result = repository.pgcTimeline(kind)) {
            is ApiResult.Failure -> {
                loading = false
                refreshing = false
                error = result.error.message.ifBlank { "时间表加载失败" }
            }
            is ApiResult.Success -> {
                days = result.value
                error = null
                loading = false
                refreshing = false
                if (selectedDay !in days.indices) {
                    selectedDay = days.indexOfFirst { it.isToday }.takeIf { it >= 0 } ?: 0
                }
            }
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            if (page in days.indices && selectedDay != page) {
                selectedDay = page
            }
        }
    }
    LaunchedEffect(days, selectedDay) {
        val target = selectedDay
        if (target in days.indices && !pagerState.isScrollInProgress && pagerState.currentPage != target) {
            runCatching { pagerState.scrollToPage(target) }
        }
    }
    val activeIndex = if (days.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, days.lastIndex)
    val todayIndex = remember(days) { days.indexOfFirst { it.isToday } }
    LaunchedEffect(days, activeIndex) {
        if (activeIndex in days.indices &&
            dayListState.layoutInfo.visibleItemsInfo.none { it.index == activeIndex }
        ) {
            runCatching { dayListState.scrollToItem(activeIndex) }
        }
    }
    val refreshState = rememberPullRefreshState(
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            tick++
        },
    )
    val title = if (kind == PgcKind.Bangumi) "番剧时间表" else "影视时间表"

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("pgc_timeline_${kind.name.lowercase()}"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(title) },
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
            if (days.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LazyRow(
                        state = dayListState,
                        modifier = Modifier.fillMaxWidth().testTag("pgc_timeline_days"),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        itemsIndexed(days, key = { _, day -> day.dateTs }) { index, day ->
                            val selected = activeIndex == index
                            val prefix = when {
                                day.isToday -> "今天"
                                todayIndex >= 0 && index == todayIndex + 1 -> "明天"
                                else -> weekdayLabel(day.dayOfWeek)
                            }
                            val interaction = remember(day.dateTs) { MutableInteractionSource() }
                            Column(
                                modifier = Modifier
                                    .height(44.dp)
                                    .testTag("pgc_timeline_day_$index")
                                    .selectable(
                                        selected = selected,
                                        interactionSource = interaction,
                                        indication = null,
                                        role = Role.Tab,
                                        onClick = {
                                            scope.launch {
                                                runCatching { pagerState.animateScrollToPage(index) }
                                            }
                                        },
                                    )
                                    .padding(horizontal = 10.dp),
                                verticalArrangement = Arrangement.Bottom,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "$prefix ${day.date}",
                                    style = TextStyles.label.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (selected) colors.text else colors.textSecondary,
                                    maxLines = 1,
                                    modifier = Modifier.padding(bottom = 7.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .height(2.dp)
                                        .background(
                                            if (selected) colors.emphasis else Color.Transparent,
                                            Corners.full,
                                        ),
                                )
                            }
                        }
                    }
                    Divider(thickness = 0.5.dp, color = colors.divider)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pullRefresh(refreshState),
            ) {
                when {
                    loading && days.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                    error != null && days.isEmpty() -> DiscoveryStateBox(
                        message = error ?: "加载失败",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(text = "重试", onClick = { error = null; loading = true; tick++ })
                    }
                    days.isEmpty() -> DiscoveryStateBox(
                        message = "当天暂无更新",
                        top = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ) {
                        GlassButton(text = "刷新", onClick = { tick++ }, prominent = false)
                    }
                    else -> HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        beyondViewportPageCount = 1,
                        key = { page -> days.getOrNull(page)?.dateTs ?: page },
                    ) { page ->
                        val day = days.getOrNull(page)
                        val pageSemantics = if (page == pagerState.currentPage) {
                            Modifier
                        } else {
                            Modifier.clearAndSetSemantics { }
                        }
                        when {
                            day == null -> Box(pageSemantics.fillMaxSize())
                            day.episodes.isEmpty() -> Box(pageSemantics.fillMaxSize()) {
                                DiscoveryStateBox(
                                    message = "当天暂无更新",
                                    top = 16.dp,
                                    bottom = padding.calculateBottomPadding() + 24.dp,
                                ) {
                                    GlassButton(text = "刷新", onClick = { tick++ }, prominent = false)
                                }
                            }
                            else -> {
                                val episodeListState = dayContentStates.getOrPut(day.dateTs) { LazyListState() }
                                LazyColumn(
                                    state = episodeListState,
                                    modifier = pageSemantics.fillMaxSize().testTag("pgc_timeline_list"),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 12.dp,
                                        bottom = padding.calculateBottomPadding() + 24.dp,
                                    ),
                                    verticalArrangement = Arrangement.Top,
                                ) {
                                    item(key = "timeline_day_${day.dateTs}") {
                                        Text(
                                            text = "${day.date} · ${weekdayLabel(day.dayOfWeek)}",
                                            style = TextStyles.name,
                                            color = colors.text,
                                            modifier = Modifier.padding(bottom = 4.dp),
                                        )
                                    }
                                    items(day.episodes, key = { it.episodeId }) { episode ->
                                        TimelineEpisodeRow(
                                            episode = episode,
                                            onClick = {
                                                navigator.navigate(
                                                    BangumiDetail(epId = episode.episodeId, seasonId = episode.seasonId),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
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
            }
        }
    }
}

@Composable
private fun TimelineEpisodeRow(
    episode: PgcTimelineEpisode,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember(episode.episodeId) { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(interaction)
                .clip(Corners.sm)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.sm),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.width(42.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = episode.pubTime?.takeIf { it.isNotBlank() } ?: "--:--",
                    style = TextStyles.label,
                    color = colors.text,
                    maxLines = 1,
                )
                val status = when {
                    episode.delay -> "延期"
                    episode.published -> "已更新"
                    else -> null
                }
                if (status != null) {
                    Text(
                        text = status,
                        style = TextStyles.micro,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            val context = LocalContext.current
            val poster = episode.coverUrl ?: episode.squareCoverUrl
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(72.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.inset),
                contentAlignment = Alignment.Center,
            ) {
                if (poster != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(poster)
                            .crossfade(true)
                            .build(),
                        imageLoader = AppImageLoader.get(context),
                        contentDescription = episode.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("番", style = TextStyles.caption, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = episode.title,
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    episode.pubIndex?.takeIf { it.isNotBlank() }?.let { add(it) }
                    when {
                        episode.delay -> add(episode.delayReason?.takeIf { it.isNotBlank() } ?: "延期更新")
                        episode.published -> add("已更新")
                    }
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

private fun weekdayLabel(dayOfWeek: Int?): String = when (dayOfWeek) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    7, 0 -> "周日"
    else -> "日期"
}
