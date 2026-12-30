package dev.biliglass.feature.video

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.interaction.InteractionRepository
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.csrfOrNull
import dev.biliglass.data.video.PgcEpisode
import dev.biliglass.data.video.PgcExtras
import dev.biliglass.data.video.PgcReview
import dev.biliglass.data.video.VideoExtrasRepository
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PgcDetailRoute(destination: BangumiDetail, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainSession = sessions[AccountRole.Main]
    val isLoggedIn = mainSession?.isAuthenticated == true
    val ownMid = mainSession?.accountId
    val repository = remember(app) {
        VideoExtrasRepository(app.apiClient, wbiSigner = WbiSigner(app.httpClients)) { role ->
            app.accountStore.sessions.value[role]?.csrfOrNull()
        }
    }
    val interactionRepository = remember(app) {
        InteractionRepository(app.apiClient, app.accountStore)
    }

    var loading by remember { mutableStateOf(true) }
    var pgc by remember { mutableStateOf<PgcExtras?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val pagerState = key(destination.seasonId, destination.epId) {
        rememberPagerState(initialPage = 0) { 2 }
    }
    var followed by remember(pgc?.seasonId) { mutableStateOf<Boolean?>(null) }
    var followCount by remember { mutableStateOf(0L) }
    var followBusy by remember { mutableStateOf(false) }
    var followMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(destination.seasonId, destination.epId, reloadToken) {
        loading = true
        error = null
        if (destination.seasonId == null && destination.epId == null) {
            pgc = null
            followCount = 0L
            followed = null
            followMessage = null
            loading = false
            error = "当前内容暂不可用"
            return@LaunchedEffect
        }
        when (val result = repository.loadPgc(seasonId = destination.seasonId, epId = destination.epId)) {
            is ApiResult.Failure -> {
                pgc = null
                followCount = 0L
                followed = null
                followMessage = null
                loading = false
                error = result.error.message.ifBlank { "番剧详情加载失败" }
            }
            is ApiResult.Success -> {
                pgc = result.value
                followCount = result.value.followCount
                followed = null
                followMessage = null
                loading = false
                error = null
            }
        }
    }

    val seasonId = pgc?.seasonId?.takeIf { it > 0L } ?: destination.seasonId?.takeIf { it > 0L }
    val reviewMediaId = pgc?.mediaId?.takeIf { it > 0L } ?: seasonId ?: destination.epId
    val activeEpisodeIndex = remember(pgc?.seasonId, pgc?.episodes, destination.epId) {
        val episodes = pgc?.episodes.orEmpty()
        if (episodes.isEmpty()) {
            0
        } else {
            PgcDetailSupport.selectIndex(episodes, destination.epId, null, 1)
        }
    }

    val followAid = pgc?.episodes?.firstOrNull { (it.aid ?: 0L) > 0L }?.aid
    LaunchedEffect(pgc?.seasonId, followAid, isLoggedIn) {
        val aid = followAid?.takeIf { it > 0L }
        if (!isLoggedIn) {
            followed = false
        } else if (aid != null) {
            when (val relation = interactionRepository.queryVideoRelation(aid = aid)) {
                is ApiResult.Success -> followed = relation.value.seasonFav
                is ApiResult.Failure -> Unit
            }
        }
    }

    fun toggleFollow() {
        val targetSeason = seasonId ?: return
        if (!isLoggedIn) {
            navigator.navigate(Login)
            return
        }
        if (followBusy) return
        followBusy = true
        val target = !(followed == true)
        scope.launch {
            val outcome = updatePgcFollow(app, targetSeason, target)
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    followed = target
                    followCount = (followCount + if (target) 1L else -1L).coerceAtLeast(0L)
                    followMessage = if (target) "已追番" else "已取消追番"
                }
                is WriteOutcome.Rejected -> followMessage = "操作失败：${outcome.error.message}"
                is WriteOutcome.Uncertain -> followMessage = "追番状态未确认：${outcome.error.message}"
            }
            followBusy = false
        }
    }

    var reviews by remember { mutableStateOf<List<PgcReview>>(emptyList()) }
    var reviewCursor by remember { mutableStateOf<String?>(null) }
    var reviewTotal by remember { mutableStateOf(0L) }
    var reviewLoading by remember { mutableStateOf(false) }
    var reviewLoadingMore by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    var reviewSort by remember { mutableIntStateOf(0) }
    var reviewLongForm by remember { mutableStateOf(false) }
    var reviewReloadToken by remember { mutableIntStateOf(0) }
    var reviewActionMessage by remember { mutableStateOf<String?>(null) }
    var showReviewEditor by remember { mutableStateOf(false) }
    var editingReview by remember { mutableStateOf<PgcReview?>(null) }
    var reviewSubmitting by remember { mutableStateOf(false) }

    LaunchedEffect(reviewMediaId, reviewSort, reviewLongForm, reviewReloadToken) {
        val mediaId = reviewMediaId ?: return@LaunchedEffect
        reviewLoading = true
        reviewLoadingMore = false
        reviewError = null
        reviews = emptyList()
        reviewCursor = null
        reviewTotal = 0L
        when (
            val result = repository.loadPgcReviews(
                mediaId = mediaId,
                longForm = reviewLongForm,
                sort = reviewSort,
                cursor = null,
            )
        ) {
            is ApiResult.Failure -> {
                reviewLoading = false
                reviewError = result.error.message.ifBlank { "番剧评价加载失败" }
            }
            is ApiResult.Success -> {
                reviewLoading = false
                reviews = result.value.items
                reviewCursor = result.value.nextCursor
                reviewTotal = result.value.total
            }
        }
    }

    var loadMoreRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(loadMoreRequest) {
        if (loadMoreRequest <= 0) return@LaunchedEffect
        val mediaId = reviewMediaId ?: return@LaunchedEffect
        val cursor = reviewCursor ?: return@LaunchedEffect
        reviewLoadingMore = true
        reviewError = null
        try {
            when (
                val result = repository.loadPgcReviews(
                    mediaId = mediaId,
                    longForm = reviewLongForm,
                    sort = reviewSort,
                    cursor = cursor,
                )
            ) {
                is ApiResult.Failure -> {
                    reviewError = result.error.message.ifBlank { "加载更多评价失败" }
                }
                is ApiResult.Success -> {
                    val merged = (reviews + result.value.items).distinctBy { reviewKey(it) }
                    reviews = merged
                    reviewCursor = result.value.nextCursor
                    reviewTotal = maxOf(reviewTotal, result.value.total, merged.size.toLong())
                }
            }
        } finally {
            reviewLoadingMore = false
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("pgc_detail"),
        backgroundColor = colors.background,
        topBar = {
            GlassTopBar(
                title = { Text(pgc?.title?.takeIf { it.isNotBlank() } ?: "番剧") },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { navigator.navigateUp() },
                    )
                },
                pinnedContent = if (pgc != null) {
                    {
                        PgcTabBar(
                            selected = pagerState.currentPage,
                            onSelect = { target ->
                                scope.launch { pagerState.animateScrollToPage(target) }
                            },
                        )
                    }
                } else {
                    null
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
                error != null && pgc == null -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(error.orEmpty(), style = TextStyles.body, color = colors.text)
                    Spacer(Modifier.height(12.dp))
                    GlassButton(text = "重试", onClick = { reloadToken++ })
                }
                pgc != null -> PgcContent(
                    pgc = pgc!!,
                    reviews = reviews,
                    reviewTotal = reviewTotal,
                    reviewCursor = reviewCursor,
                    reviewLoading = reviewLoading,
                    reviewLoadingMore = reviewLoadingMore,
                    reviewError = reviewError,
                    reviewSort = reviewSort,
                    reviewLongForm = reviewLongForm,
                    reviewActionMessage = reviewActionMessage,
                    ownMid = ownMid,
                    pagerState = pagerState,
                    activeEpisodeIndex = activeEpisodeIndex,
                    followed = followed,
                    followCount = followCount,
                    followBusy = followBusy,
                    followMessage = followMessage,
                    onToggleFollow = ::toggleFollow,
                    onSort = { reviewSort = it },
                    onLongForm = { reviewLongForm = it },
                    onRetryReviews = { reviewReloadToken++ },
                    onLoadMoreReviews = {
                        if (loadMoreRequest < Int.MAX_VALUE) loadMoreRequest++
                    },
                    onOpenComposer = {
                        if (!isLoggedIn) {
                            navigator.navigate(Login)
                        } else {
                            editingReview = null
                            showReviewEditor = true
                        }
                    },
                    onLikeReview = { target ->
                        val mediaId = reviewMediaId ?: return@PgcContent
                        val reviewId = target.reviewId ?: return@PgcContent
                        if (!isLoggedIn) {
                            navigator.navigate(Login)
                            return@PgcContent
                        }
                        scope.launch {
                            when (val res = repository.likePgcReview(mediaId, reviewId, longForm = reviewLongForm)) {
                                is ApiResult.Success -> {
                                    reviews = reviews.map { item ->
                                        if (item.reviewId != reviewId) item else {
                                            val nextLiked = !item.liked
                                            val delta = if (nextLiked) 1L else -1L
                                            item.copy(
                                                liked = nextLiked,
                                                disliked = if (nextLiked) false else item.disliked,
                                                likes = (item.likes + delta).coerceAtLeast(0L),
                                            )
                                        }
                                    }
                                    reviewActionMessage = null
                                }
                                is ApiResult.Failure -> reviewActionMessage = res.error.message
                            }
                        }
                    },
                    onDislikeReview = { target ->
                        val mediaId = reviewMediaId ?: return@PgcContent
                        val reviewId = target.reviewId ?: return@PgcContent
                        if (!isLoggedIn) {
                            navigator.navigate(Login)
                            return@PgcContent
                        }
                        scope.launch {
                            when (val res = repository.dislikePgcReview(mediaId, reviewId, longForm = reviewLongForm)) {
                                is ApiResult.Success -> {
                                    reviews = reviews.map { item ->
                                        if (item.reviewId != reviewId) item else {
                                            val nextDisliked = !item.disliked
                                            val wasLiked = item.liked
                                            item.copy(
                                                disliked = nextDisliked,
                                                liked = if (nextDisliked) false else item.liked,
                                                likes = if (nextDisliked && wasLiked) (item.likes - 1L).coerceAtLeast(0L) else item.likes,
                                            )
                                        }
                                    }
                                    reviewActionMessage = null
                                }
                                is ApiResult.Failure -> reviewActionMessage = res.error.message
                            }
                        }
                    },
                    onEditReview = { target ->
                        editingReview = target
                        showReviewEditor = true
                    },
                    onDeleteReview = { target ->
                        val mediaId = reviewMediaId ?: return@PgcContent
                        val reviewId = target.reviewId ?: return@PgcContent
                        scope.launch {
                            when (val res = repository.deletePgcShortReview(mediaId, reviewId)) {
                                is ApiResult.Success -> {
                                    reviews = reviews.filterNot { it.reviewId == reviewId }
                                    reviewTotal = (reviewTotal - 1L).coerceAtLeast(0L)
                                    reviewActionMessage = "已删除短评"
                                }
                                is ApiResult.Failure -> reviewActionMessage = res.error.message
                            }
                        }
                    },
                    onOpenEpisode = { index, episode ->
                        val targetSeasonId = seasonId
                        navigator.navigate(
                            VideoDetail(
                                aid = episode.aid,
                                cid = episode.cid,
                                page = index + 1,
                                pgcEpId = episode.epId,
                                pgcSeasonId = targetSeasonId,
                            ),
                        )
                    },
                )
                else -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("暂无可播放番剧信息", style = TextStyles.body, color = colors.textSecondary)
                }
            }
        }
    }

    if (showReviewEditor && reviewMediaId != null) {
        PgcShortReviewDialog(
            initial = editingReview,
            submitting = reviewSubmitting,
            onDismiss = {
                if (!reviewSubmitting) {
                    showReviewEditor = false
                    editingReview = null
                }
            },
            onSubmit = { score, content, shareFeed ->
                val mediaId = reviewMediaId
                val existing = editingReview
                reviewSubmitting = true
                scope.launch {
                    val result = if (existing?.reviewId != null) {
                        repository.modifyPgcShortReview(mediaId, existing.reviewId, score, content)
                    } else {
                        repository.postPgcShortReview(mediaId, score, content, shareFeed)
                    }
                    reviewSubmitting = false
                    when (result) {
                        is ApiResult.Success -> {
                            showReviewEditor = false
                            editingReview = null
                            reviewLongForm = false
                            reviewReloadToken++
                            reviewActionMessage = if (existing != null) "短评已更新" else "短评已发表"
                        }
                        is ApiResult.Failure -> {
                            reviewActionMessage = result.error.message
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun PgcContent(
    pgc: PgcExtras,
    reviews: List<PgcReview>,
    reviewTotal: Long,
    reviewCursor: String?,
    reviewLoading: Boolean,
    reviewLoadingMore: Boolean,
    reviewError: String?,
    reviewSort: Int,
    reviewLongForm: Boolean,
    reviewActionMessage: String?,
    ownMid: Long?,
    pagerState: PagerState,
    activeEpisodeIndex: Int,
    followed: Boolean?,
    followCount: Long,
    followBusy: Boolean,
    followMessage: String?,
    onToggleFollow: () -> Unit,
    onSort: (Int) -> Unit,
    onLongForm: (Boolean) -> Unit,
    onRetryReviews: () -> Unit,
    onLoadMoreReviews: () -> Unit,
    onOpenComposer: () -> Unit,
    onLikeReview: (PgcReview) -> Unit,
    onDislikeReview: (PgcReview) -> Unit,
    onEditReview: (PgcReview) -> Unit,
    onDeleteReview: (PgcReview) -> Unit,
    onOpenEpisode: (Int, PgcEpisode) -> Unit,
) {
    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        if (page == 1) {
            PgcReviewsTab(
                reviews = reviews,
                reviewTotal = reviewTotal,
                reviewCursor = reviewCursor,
                reviewLoading = reviewLoading,
                reviewLoadingMore = reviewLoadingMore,
                reviewError = reviewError,
                reviewSort = reviewSort,
                reviewLongForm = reviewLongForm,
                reviewActionMessage = reviewActionMessage,
                ownMid = ownMid,
                onSort = onSort,
                onLongForm = onLongForm,
                onRetryReviews = onRetryReviews,
                onLoadMoreReviews = onLoadMoreReviews,
                onOpenComposer = onOpenComposer,
                onLikeReview = onLikeReview,
                onDislikeReview = onDislikeReview,
                onEditReview = onEditReview,
                onDeleteReview = onDeleteReview,
            )
        } else {
            PgcIntroTab(
                pgc = pgc,
                reviewTotal = reviewTotal,
                activeEpisodeIndex = activeEpisodeIndex,
                followed = followed,
                followCount = followCount,
                followBusy = followBusy,
                followMessage = followMessage,
                onToggleFollow = onToggleFollow,
                onOpenEpisode = onOpenEpisode,
            )
        }
    }
}

@Composable
private fun PgcTabBar(
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            listOf("简介" to 0, "评论" to 1).forEach { (label, index) ->
                val isSelected = selected == index
                val interaction = remember(index) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .width(72.dp)
                        .height(44.dp)
                        .selectable(
                            selected = isSelected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        ),
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = label,
                        style = TextStyles.label.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) colors.text else colors.textSecondary,
                        modifier = Modifier.padding(bottom = 7.dp),
                    )
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(if (isSelected) colors.emphasis else Color.Transparent, Corners.full),
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun PgcIntroTab(
    pgc: PgcExtras,
    reviewTotal: Long,
    activeEpisodeIndex: Int,
    followed: Boolean?,
    followCount: Long,
    followBusy: Boolean,
    followMessage: String?,
    onToggleFollow: () -> Unit,
    onOpenEpisode: (Int, PgcEpisode) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var episodesExpanded by remember(pgc.seasonId, pgc.episodes.size) { mutableStateOf(false) }
    var synopsisExpanded by remember(pgc.seasonId) { mutableStateOf(false) }
    var synopsisHasOverflow by remember(pgc.seasonId) { mutableStateOf(false) }
    val synopsis = remember(pgc) { "简介：" + buildPgcSynopsis(pgc) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("pgc_content"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "summary") {
            PgcIntroHeader(
                pgc = pgc,
                reviewTotal = reviewTotal,
                followCount = followCount,
                followed = followed,
                followBusy = followBusy,
                synopsis = synopsis,
                synopsisExpanded = synopsisExpanded,
                synopsisHasOverflow = synopsisHasOverflow,
                onToggleSynopsis = { synopsisExpanded = !synopsisExpanded },
                onSynopsisOverflow = { synopsisHasOverflow = it },
                onToggleFollow = onToggleFollow,
            )
        }
        followMessage?.takeIf { it.isNotBlank() }?.let { message ->
            item(key = "follow_message") {
                StatusBanner(text = message)
            }
        }
        if (pgc.episodes.isEmpty()) {
            item(key = "episodes_empty") {
                Text(
                    text = pgc.safeEmptyReason ?: "暂无可播放分集",
                    style = TextStyles.bodyCompact,
                    color = colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
            }
        } else {
            item(key = "episodes_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("选集", style = TextStyles.name, color = colors.text, modifier = Modifier.weight(1f))
                    Text("共 ${pgc.episodes.size} 集", style = TextStyles.caption, color = colors.textSecondary)
                    Text(
                        text = if (episodesExpanded) "收起" else "全部 ${pgc.episodes.size} 集 ›",
                        style = TextStyles.caption,
                        color = colors.text,
                        modifier = Modifier
                            .clip(Corners.xs)
                            .clickable(role = Role.Button) { episodesExpanded = !episodesExpanded }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
            }
            if (!episodesExpanded) {
                item(key = "episodes_strip") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        itemsIndexed(
                            pgc.episodes,
                            key = { index, episode -> "episode-card-${episode.epId}-$index" },
                        ) { index, episode ->
                            PgcEpisodeCard(
                                index = index,
                                episode = episode,
                                active = index == activeEpisodeIndex,
                                onClick = { onOpenEpisode(index, episode) },
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    pgc.episodes,
                    key = { index, episode -> "episode-row-${episode.epId}-$index" },
                ) { index, episode ->
                    PgcEpisodeRow(
                        index = index,
                        episode = episode,
                        active = index == activeEpisodeIndex,
                        onClick = { onOpenEpisode(index, episode) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PgcIntroHeader(
    pgc: PgcExtras,
    reviewTotal: Long,
    followCount: Long,
    followed: Boolean?,
    followBusy: Boolean,
    synopsis: String,
    synopsisExpanded: Boolean,
    synopsisHasOverflow: Boolean,
    onToggleSynopsis: () -> Unit,
    onSynopsisOverflow: (Boolean) -> Unit,
    onToggleFollow: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val cover = pgc.episodes.firstOrNull { !it.cover.isNullOrBlank() }?.cover
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.width(96.dp).height(128.dp).clip(Corners.sm).background(colors.card),
            contentAlignment = Alignment.Center,
        ) {
            if (cover.isNullOrBlank()) {
                Icon(
                    imageVector = BiliIcons.Live,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(32.dp),
                )
            } else {
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            pgc.ratingScore?.let { score ->
                Text(
                    text = String.format(Locale.US, "%.1f", score),
                    style = TextStyles.chip,
                    color = colors.onEmphasis,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(Corners.xs)
                        .background(colors.emphasis.copy(alpha = 0.88f), Corners.xs)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = pgc.title.ifBlank { "番剧" },
                    style = TextStyles.name.copy(fontWeight = FontWeight.Bold),
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                GlassChip(
                    text = if (followed == true) "已追番" else "追番",
                    selected = followed == true,
                    onClick = if (followBusy) null else onToggleFollow,
                )
            }
            Text(
                text = buildString {
                    pgc.ratingScore?.let {
                        append("评分 ").append(String.format(Locale.US, "%.1f", it)).append(" · ")
                    }
                    append("评价 ").append(formatPgcCount(reviewTotal.takeIf { it > 0L } ?: pgc.reviewCount))
                    append(" · 追番 ").append(formatPgcCount(followCount))
                    if (pgc.episodes.isNotEmpty()) {
                        append(" · 全 ").append(pgc.episodes.size).append(" 集")
                    }
                },
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (synopsis.isNotBlank()) {
                Text(
                    text = synopsis,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    maxLines = if (synopsisExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layout ->
                        if (!synopsisExpanded) onSynopsisOverflow(layout.hasVisualOverflow)
                    },
                )
                if (synopsisHasOverflow || synopsisExpanded) {
                    Text(
                        text = if (synopsisExpanded) "收起" else "展开",
                        style = TextStyles.footnote,
                        color = colors.text,
                        modifier = Modifier
                            .clip(Corners.xs)
                            .clickable(role = Role.Button, onClick = onToggleSynopsis)
                            .padding(horizontal = 2.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PgcEpisodeCard(
    index: Int,
    episode: PgcEpisode,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val unavailable = episode.bad || episode.epId <= 0L
    val background = when {
        active -> colors.emphasis
        unavailable -> colors.card.copy(alpha = 0.6f)
        else -> colors.card
    }
    val foreground = when {
        active -> colors.onEmphasis
        unavailable -> colors.textDisabled
        else -> colors.text
    }
    val title = episode.longTitle?.takeIf { it.isNotBlank() } ?: episode.title.ifBlank { "第${index + 1}集" }
    Column(
        modifier = Modifier
            .width(140.dp)
            .heightIn(min = 68.dp)
            .clip(Corners.sm)
            .background(background, Corners.sm)
            .clickable(enabled = !unavailable, role = Role.Button, onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = (index + 1).toString().padStart(2, '0'),
                style = TextStyles.footnote,
                color = foreground.copy(alpha = if (active) 0.78f else 0.9f),
            )
            if (active) {
                Text("播放中", style = TextStyles.micro, color = colors.onEmphasis)
            }
            Spacer(Modifier.weight(1f))
            episode.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                Text(
                    text = badge,
                    style = TextStyles.micro,
                    color = if (active) colors.onEmphasis else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = title,
            style = TextStyles.caption.copy(fontWeight = FontWeight.Medium),
            color = foreground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (unavailable) {
            Text("不可用", style = TextStyles.micro, color = foreground.copy(alpha = 0.7f))
        }
    }
}

@Composable
private fun PgcEpisodeRow(
    index: Int,
    episode: PgcEpisode,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val unavailable = episode.bad || episode.epId <= 0L
    val background = if (active) colors.emphasis else colors.card
    val foreground = when {
        active -> colors.onEmphasis
        unavailable -> colors.textDisabled
        else -> colors.text
    }
    val secondary = if (active) colors.onEmphasis.copy(alpha = 0.72f) else colors.textSecondary
    val title = episode.longTitle?.takeIf { it.isNotBlank() } ?: episode.title.ifBlank { "第${index + 1}集" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(Corners.sm)
            .background(background, Corners.sm)
            .clickable(enabled = !unavailable, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${index + 1}",
            style = TextStyles.nameCompact,
            color = if (active) colors.onEmphasis else colors.textSecondary,
            modifier = Modifier.width(32.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TextStyles.bodyCompact,
                color = foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                episode.durationMs.takeIf { it > 0L }?.let { duration ->
                    Text(formatPgcDuration(duration), style = TextStyles.footnote, color = secondary)
                }
                episode.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                    Text(badge, style = TextStyles.footnote, color = secondary)
                }
                if (unavailable) {
                    Text("不可用", style = TextStyles.footnote, color = secondary)
                }
            }
        }
        if (active) {
            Text("播放中", style = TextStyles.micro, color = colors.onEmphasis)
        }
    }
}

@Composable
private fun PgcReviewsTab(
    reviews: List<PgcReview>,
    reviewTotal: Long,
    reviewCursor: String?,
    reviewLoading: Boolean,
    reviewLoadingMore: Boolean,
    reviewError: String?,
    reviewSort: Int,
    reviewLongForm: Boolean,
    reviewActionMessage: String?,
    ownMid: Long?,
    onSort: (Int) -> Unit,
    onLongForm: (Boolean) -> Unit,
    onRetryReviews: () -> Unit,
    onLoadMoreReviews: () -> Unit,
    onOpenComposer: () -> Unit,
    onLikeReview: (PgcReview) -> Unit,
    onDislikeReview: (PgcReview) -> Unit,
    onEditReview: (PgcReview) -> Unit,
    onDeleteReview: (PgcReview) -> Unit,
) {
    val colors = ExtendedTheme.colors
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("pgc_content"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "reviews_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("番剧评价", style = TextStyles.name, color = colors.text, modifier = Modifier.weight(1f))
                    if (reviewTotal > 0L) {
                        Text(
                            text = "共 ${formatPgcCount(reviewTotal)} 条",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    GlassChip(text = "写短评", selected = false, onClick = onOpenComposer)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0 to "综合", 1 to "最新", 2 to "最热").forEach { (value, label) ->
                        GlassChip(text = label, selected = reviewSort == value, onClick = { onSort(value) })
                    }
                    GlassChip(
                        text = if (reviewLongForm) "长评" else "短评",
                        selected = reviewLongForm,
                        onClick = { onLongForm(!reviewLongForm) },
                    )
                }
                reviewActionMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                    StatusBanner(text = msg)
                }
            }
        }
        when {
            reviewLoading -> item(key = "reviews_loading") {
                Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = colors.accent)
                }
            }
            reviewError != null && reviews.isEmpty() -> item(key = "reviews_error") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(reviewError, style = TextStyles.caption, color = colors.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    GlassButton(text = "重试评价", onClick = onRetryReviews, prominent = false)
                }
            }
            reviews.isEmpty() -> item(key = "reviews_empty") {
                Text(
                    text = "暂无评价",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            else -> {
                items(reviews, key = { reviewKey(it) }) { review ->
                    val isOwnShort = !reviewLongForm && ownMid != null && ownMid > 0L && review.authorMid == ownMid
                    PgcReviewRow(
                        review = review,
                        isOwnShort = isOwnShort,
                        onLike = { onLikeReview(review) },
                        onDislike = { onDislikeReview(review) },
                        onEdit = { onEditReview(review) },
                        onDelete = { onDeleteReview(review) },
                    )
                }
                item(key = "reviews_footer") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        if (reviewError != null) {
                            Text(reviewError, style = TextStyles.caption, color = colors.textSecondary)
                            Spacer(Modifier.height(6.dp))
                        }
                        when {
                            reviewLoadingMore -> CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = colors.accent,
                            )
                            reviewCursor != null -> GlassButton(
                                text = "加载更多评价",
                                onClick = onLoadMoreReviews,
                                prominent = false,
                            )
                            else -> Text("没有更多评价了", style = TextStyles.caption, color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PgcReviewRow(
    review: PgcReview,
    isOwnShort: Boolean,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = review.authorName.ifBlank { "匿名用户" },
                    style = TextStyles.nameCompact,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                review.score?.let { score ->
                    Text(String.format(Locale.US, "%.1f 分", score), style = TextStyles.caption, color = colors.text)
                }
            }
            if (review.title.isNotBlank()) {
                Text(review.title, style = TextStyles.label, color = colors.text)
            }
            if (review.content.isNotBlank()) {
                Text(review.content, style = TextStyles.bodyCompact, color = colors.textSecondary)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                review.pushTime?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = TextStyles.footnote, color = colors.textSecondary)
                }
                Spacer(Modifier.weight(1f))
                if (review.reviewId != null) {
                    GlassChip(
                        text = if (review.likes > 0L) "赞 ${formatPgcCount(review.likes)}" else "赞",
                        selected = review.liked,
                        onClick = onLike,
                    )
                    GlassChip(
                        text = if (review.disliked) "已踩" else "踩",
                        selected = review.disliked,
                        onClick = onDislike,
                    )
                    if (isOwnShort) {
                        GlassTextButton(text = "编辑", onClick = onEdit)
                        GlassTextButton(text = "删除", onClick = onDelete)
                    }
                }
            }
        }
        Divider(color = colors.divider, thickness = 0.5.dp)
    }
}

private fun buildPgcSynopsis(pgc: PgcExtras): String = buildString {
    val title = pgc.title.ifBlank { "番剧" }
    append("《").append(title).append("》")
    if (pgc.episodes.isNotEmpty()) {
        val titles = pgc.episodes.take(3).mapIndexed { index, episode ->
            episode.longTitle?.takeIf { it.isNotBlank() }
                ?: episode.title.ifBlank { "第${index + 1}集" }
        }
        append("共 ").append(pgc.episodes.size).append(" 集，包含")
        append(titles.joinToString("、") { "「$it」" })
        if (pgc.episodes.size > 3) append(" 等分集")
        append("。")
    }
    pgc.ratingScore?.let {
        append("当前评分 ").append(String.format(Locale.US, "%.1f", it)).append("。")
    }
    if (pgc.followCount > 0L) {
        append("已有 ").append(formatPgcCount(pgc.followCount)).append(" 人追番。")
    }
    pgc.safeEmptyReason?.takeIf { it.isNotBlank() }?.let { append(it).append("。") }
}.trim()

@Composable
private fun PgcShortReviewDialog(
    initial: PgcReview?,
    submitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (score: Int, content: String, shareFeed: Boolean) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var stars by remember(initial) {
        mutableIntStateOf(initial?.score?.roundToInt()?.coerceIn(1, 5) ?: 5)
    }
    var content by remember(initial) { mutableStateOf(initial?.content.orEmpty()) }
    var shareFeed by remember(initial) { mutableStateOf(false) }
    GlassDialog(
        title = if (initial != null) "修改短评" else "发表短评",
        onDismiss = onDismiss,
        dismissEnabled = !submitting,
        actions = {
            GlassButton(text = "取消", enabled = !submitting, prominent = false, onClick = onDismiss)
            GlassButton(
                text = if (submitting) "提交中…" else "提交",
                enabled = !submitting && content.isNotBlank(),
                onClick = { onSubmit(stars * 2, content, shareFeed) },
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..5).forEach { value ->
                GlassChip(
                    text = "${value * 2}分",
                    selected = stars == value,
                    onClick = { stars = value },
                )
            }
        }
        GlassInputField(
            value = content,
            onValueChange = { content = it.take(500) },
            placeholder = "写下你对这部作品的评价…",
            singleLine = false,
            modifier = Modifier.fillMaxWidth(),
        )
        if (initial == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("同步分享到动态", style = TextStyles.bodyCompact, color = colors.text, modifier = Modifier.weight(1f))
                GlassSwitch(checked = shareFeed, onCheckedChange = { shareFeed = it })
            }
        }
    }
}

private suspend fun updatePgcFollow(
    app: BiliGlassApp,
    seasonId: Long,
    follow: Boolean,
): WriteOutcome<Unit> {
    val csrf = app.accountStore.sessions.value[AccountRole.Main]?.csrfOrNull()
        ?: return WriteOutcome.Rejected(
            DomainError.LoginExpired("当前登录缺少 CSRF，请重新登录", "login-required"),
            FailureLayer.Business,
        )
    return app.apiClient.write(
        role = AccountRole.Main,
        method = ApiHttpMethod.POST,
        path = if (follow) "/pgc/web/follow/add" else "/pgc/web/follow/del",
        form = mapOf("season_id" to seasonId.toString(), "csrf" to csrf),
        parse = { ApiResult.Success(Unit) },
    )
}

private fun reviewKey(review: PgcReview): String =
    review.reviewId?.toString() ?: "${review.authorMid ?: 0L}:${review.pushTime.orEmpty()}:${review.content.hashCode()}"

private fun formatPgcCount(value: Long): String = when {
    value >= 100_000_000L -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1f万", value / 10_000.0)
    else -> value.toString()
}

private fun formatPgcDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.US, "%d:%02d", minutes, seconds)
}
