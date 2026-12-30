package dev.biliglass.feature.member

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.DynamicsRepository
import dev.biliglass.data.member.MemberArticleItem
import dev.biliglass.data.member.MemberBangumiItem
import dev.biliglass.data.member.MemberCard
import dev.biliglass.data.member.MemberContentItem
import dev.biliglass.data.member.MemberFavoriteFolder
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.member.MemberSpaceTab
import dev.biliglass.data.member.MemberVideoItem
import dev.biliglass.data.member.PrivacySettingItem
import dev.biliglass.data.member.RelationListKind
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassSettingsGroup
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.DynamicCard
import dev.biliglass.feature.community.openDynamicArticle
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.DynamicDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSearch
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.navigation.Web
import dev.biliglass.navigation.WhisperDetail
import kotlinx.coroutines.launch

private class MemberTabState {
    val listState = LazyListState()
    var loading by mutableStateOf(true)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadedKey by mutableStateOf<String?>(null)
    var videos by mutableStateOf<List<MemberVideoItem>>(emptyList())
    var videoPage by mutableIntStateOf(1)
    var videosMore by mutableStateOf(false)
    var dynamics by mutableStateOf<List<dev.biliglass.data.dynamics.DynamicItem>>(emptyList())
    var dynamicOffset by mutableStateOf<String?>(null)
    var dynamicsMore by mutableStateOf(false)
    var articles by mutableStateOf<List<MemberArticleItem>>(emptyList())
    var articlePage by mutableIntStateOf(1)
    var articlesMore by mutableStateOf(false)
    var favorites by mutableStateOf<List<MemberFavoriteFolder>>(emptyList())
    var favoritePage by mutableIntStateOf(1)
    var favoritesMore by mutableStateOf(false)
    var bangumi by mutableStateOf<List<MemberBangumiItem>>(emptyList())
    var bangumiPage by mutableIntStateOf(1)
    var bangumiMore by mutableStateOf(false)
    var genericItems by mutableStateOf<List<MemberContentItem>>(emptyList())
    var genericPage by mutableIntStateOf(1)
    var genericMore by mutableStateOf(false)
    var genericOffset by mutableStateOf<String?>(null)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MemberSpacePage(
    mid: Long,
    initialTab: String = "home",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val handleBack: () -> Unit = { if (onBack != null) onBack() else navigator.navigateUp() }
    val repo = remember { MemberRepository(app.apiClient, app.httpClients) }
    val dynamicsRepo = remember { DynamicsRepository(app.apiClient, app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainId = sessions[AccountRole.Main]?.accountId
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    var card by remember(mid) { mutableStateOf<MemberCard?>(null) }
    var loadingCard by remember(mid) { mutableStateOf(true) }
    var errorMessage by remember(mid) { mutableStateOf<String?>(null) }
    var actionMessage by remember(mid) { mutableStateOf<String?>(null) }
    var reloadKey by remember(mid) { mutableIntStateOf(0) }
    var editing by remember(mid) { mutableStateOf(false) }
    var showPrivacy by remember(mid) { mutableStateOf(false) }
    var relationTarget by remember(mid) { mutableStateOf<RelationListKind?>(null) }
    var favoriteTarget by remember(mid) { mutableStateOf<MemberFavoriteFolder?>(null) }
    var privacy by remember(mid) { mutableStateOf<List<PrivacySettingItem>>(emptyList()) }
    var privacyError by remember(mid) { mutableStateOf<String?>(null) }
    var bioExpanded by remember(mid) { mutableStateOf(false) }
    val orderedTabs = MemberSpaceTabBarOrder
    val initialTabValue = remember(mid, initialTab) { MemberSpaceTab.fromId(initialTab) }
    val pagerState = rememberPagerState(
        initialPage = orderedTabs.indexOf(initialTabValue).takeIf { it >= 0 } ?: 0,
    ) { orderedTabs.size }
    val currentTab = orderedTabs.getOrNull(pagerState.currentPage.coerceIn(0, orderedTabs.lastIndex)) ?: initialTabValue
    val tabStates = remember(mid) { mutableMapOf<MemberSpaceTab, MemberTabState>() }

    LaunchedEffect(mid, initialTab) {
        val target = orderedTabs.indexOf(MemberSpaceTab.fromId(initialTab)).takeIf { it >= 0 } ?: 0
        if (pagerState.currentPage != target) {
            runCatching { pagerState.scrollToPage(target) }
        }
    }

    if (showPrivacy && mainId == mid) {
        SpacePrivacyPage(
            items = privacy,
            errorMessage = privacyError,
            actionMessage = actionMessage,
            modifier = modifier,
            onBack = { showPrivacy = false },
            onReload = {
                scope.launch {
                    privacyError = null
                    when (val result = repo.loadSpacePrivacy()) {
                        is ApiResult.Success -> privacy = result.value.items
                        is ApiResult.Failure -> {
                            privacy = emptyList()
                            privacyError = result.error.message
                        }
                    }
                }
            },
            onToggle = { setting, desired ->
                val targetValue = if (setting.isReverse) {
                    if (desired) 0 else 1
                } else {
                    if (desired) 1 else 0
                }
                scope.launch {
                    when (val outcome = repo.updateSpacePrivacy(mapOf(setting.key to targetValue))) {
                        is WriteOutcome.Confirmed -> {
                            privacy = privacy.map {
                                if (it.key == setting.key) it.copy(value = targetValue) else it
                            }
                            actionMessage = "已更新：${setting.name}"
                        }
                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                        is WriteOutcome.Uncertain -> actionMessage = "隐私设置状态未确认，请刷新空间确认"
                    }
                }
            },
        )
        return
    }
    if (editing) {
        EditProfilePage(modifier = modifier, onBack = { editing = false })
        return
    }
    val relationKind = relationTarget
    if (relationKind != null) {
        RelationListPage(
            targetMid = mid,
            initialKind = relationKind,
            modifier = modifier,
            onBack = { relationTarget = null },
        )
        return
    }
    val openedFavorite = favoriteTarget
    if (openedFavorite != null) {
        MemberFavoriteDetailPage(
            folder = openedFavorite,
            modifier = modifier,
            onBack = { favoriteTarget = null },
        )
        return
    }

    LaunchedEffect(mid, reloadKey) {
        loadingCard = true
        errorMessage = null
        when (val result = repo.loadSpace(mid)) {
            is ApiResult.Success -> card = result.value.card
            is ApiResult.Failure -> {
                errorMessage = result.error.message
                card = null
            }
        }
        loadingCard = false
    }

    fun toggleFollow() {
        val current = card ?: return
        if (!loggedIn) {
            navigator.navigate(Login)
            return
        }
        scope.launch {
            when (val outcome = repo.follow(mid, !current.isFollowed)) {
                is WriteOutcome.Confirmed -> {
                    val followed = !current.isFollowed
                    card = current.copy(
                        isFollowed = followed,
                        following = (current.following + if (followed) 1 else -1).coerceAtLeast(0),
                    )
                    actionMessage = if (followed) "已关注" else "已取消关注"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "关注状态未确认，请刷新个人空间"
            }
        }
    }

    fun toggleSpecialFollow() {
        val current = card ?: return
        if (!loggedIn) {
            navigator.navigate(Login)
            return
        }
        scope.launch {
            when (val outcome = repo.setSpecialFollow(mid, !current.isSpecialFollowed)) {
                is WriteOutcome.Confirmed -> {
                    card = current.copy(isSpecialFollowed = !current.isSpecialFollowed)
                    actionMessage = if (card?.isSpecialFollowed == true) "已设为特别关注" else "已取消特别关注"
                }
                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                is WriteOutcome.Uncertain -> actionMessage = "特别关注状态未确认"
            }
        }
    }

    fun copyUid() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("UID", mid.toString()))
        actionMessage = if (clipboard == null) "无法访问剪贴板" else "已复制 UID"
    }

    fun shareSpace() {
        val name = card?.name?.ifBlank { "UID $mid" } ?: "UID $mid"
        val url = "https://space.bilibili.com/$mid"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, name)
            putExtra(Intent.EXTRA_TEXT, "$name 的个人空间：$url")
        }
        val opened = runCatching {
            context.startActivity(Intent.createChooser(intent, "分享主页"))
        }.isSuccess
        if (!opened) actionMessage = "无法调起系统分享"
    }

    fun goToTab(next: MemberSpaceTab) {
        val index = orderedTabs.indexOf(next)
        if (index >= 0) {
            scope.launch {
                runCatching { pagerState.animateScrollToPage(index) }
            }
        }
    }

    val colors = ExtendedTheme.colors
    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = colors.background,
    ) { padding ->
        when {
            loadingCard && card == null -> SpaceStateBox(
                padding = padding,
                title = "正在加载个人空间",
                message = "正在获取用户资料…",
                onBack = handleBack,
            )
            errorMessage != null && card == null -> SpaceStateBox(
                padding = padding,
                title = "无法加载用户空间",
                message = errorMessage.orEmpty(),
                actionText = "重试",
                onAction = { reloadKey++ },
                onBack = handleBack,
            )
            else -> {
                val currentCard = card ?: return@GlassScaffold
                val layoutDirection = LocalLayoutDirection.current
                val safeStart = padding.calculateStartPadding(layoutDirection)
                val safeEnd = padding.calculateEndPadding(layoutDirection)
                val bottomPadding = padding.calculateBottomPadding() + 16.dp
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = safeStart, end = safeEnd),
                ) {
                    SpaceBanner(
                        isSelf = mainId == mid,
                        isBlocked = currentCard.isBlocked,
                        isFollowed = currentCard.isFollowed,
                        isSpecialFollowed = currentCard.isSpecialFollowed,
                        onBack = handleBack,
                        onSearch = { navigator.navigate(MemberSearch(mid = mid, name = currentCard.name)) },
                        onPrivacy = { showPrivacy = true },
                        onBlacklist = { relationTarget = RelationListKind.Blacklist },
                        onCommon = { relationTarget = RelationListKind.Common },
                        onSpecialFollow = { toggleSpecialFollow() },
                        onShare = { shareSpace() },
                        onCopyUid = { copyUid() },
                        onOpenTab = { goToTab(it) },
                    )
                    Spacer(Modifier.height(8.dp))
                    CompactProfileRow(
                        card = currentCard,
                        isSelf = mainId == mid,
                        onFansClick = { relationTarget = RelationListKind.Fans },
                        onFollowingClick = { relationTarget = RelationListKind.Following },
                        onArchiveClick = { goToTab(MemberSpaceTab.Videos) },
                        onFollow = { toggleFollow() },
                        onMessage = {
                            if (!loggedIn) {
                                navigator.navigate(Login)
                            } else {
                                navigator.navigate(WhisperDetail(mid = mid, name = currentCard.name))
                            }
                        },
                        onEdit = { editing = true },
                    )
                    Spacer(Modifier.height(8.dp))
                    CompactIdentity(
                        card = currentCard,
                        bioExpanded = bioExpanded,
                        onBioExpandedChange = { bioExpanded = it },
                    )
                    actionMessage?.let { message ->
                        Spacer(Modifier.height(8.dp))
                        StatusBanner(message, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    InkUnderlineTabBar(
                        labels = orderedTabs.map { it.barLabel() },
                        selectedIndex = pagerState.currentPage.coerceIn(0, (orderedTabs.size - 1).coerceAtLeast(0)),
                        onSelect = { index -> orderedTabs.getOrNull(index)?.let { goToTab(it) } },
                    )
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        beyondViewportPageCount = 1,
                        key = { page -> orderedTabs.getOrNull(page)?.id ?: page },
                    ) { page ->
                    val pageTab = orderedTabs.getOrNull(page) ?: return@HorizontalPager
                    val pageState = tabStates.getOrPut(pageTab) { MemberTabState() }
                    val isCurrent = pageTab == currentTab
                    val loadKey = "$mid|${mainId ?: 0L}|$reloadKey"

                    LaunchedEffect(pageTab, mid, mainId, reloadKey, isCurrent) {
                        if (!isCurrent) return@LaunchedEffect
                        if (pageState.loadedKey == loadKey) {
                            pageState.loading = false
                            return@LaunchedEffect
                        }
                        if (mid <= 0L) {
                            pageState.loading = false
                            return@LaunchedEffect
                        }
                        pageState.loading = true
                        pageState.error = null
                        when (pageTab) {
                            MemberSpaceTab.Home -> {
                                if (mainId == mid) {
                                    privacyError = null
                                    when (val result = repo.loadSpacePrivacy()) {
                                        is ApiResult.Success -> privacy = result.value.items
                                        is ApiResult.Failure -> {
                                            privacy = emptyList()
                                            privacyError = result.error.message
                                        }
                                    }
                                } else {
                                    when (val result = repo.loadVideos(mid, 1)) {
                                        is ApiResult.Success -> {
                                            pageState.videos = result.value.items
                                            pageState.videoPage = 1
                                            pageState.videosMore = result.value.hasMore
                                        }
                                        is ApiResult.Failure -> {
                                            pageState.videos = emptyList()
                                            pageState.error = result.error.message
                                        }
                                    }
                                }
                                pageState.loadedKey = loadKey
                            }
                            MemberSpaceTab.Videos -> when (val result = repo.loadVideos(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.videos = result.value.items
                                    pageState.videoPage = 1
                                    pageState.videosMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> pageState.error = result.error.message
                            }
                            MemberSpaceTab.Dynamics -> when (val result = repo.loadDynamics(mid)) {
                                is ApiResult.Success -> {
                                    pageState.dynamics = result.value.items
                                    pageState.dynamicOffset = result.value.nextOffset
                                    pageState.dynamicsMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> pageState.error = result.error.message
                            }
                            MemberSpaceTab.Articles -> when (val result = repo.loadArticles(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.articles = result.value.items
                                    pageState.articlePage = 1
                                    pageState.articlesMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> pageState.error = result.error.message
                            }
                            MemberSpaceTab.Favorites -> when (val result = repo.loadFavorites(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.favorites = result.value.items
                                    pageState.favoritePage = 1
                                    pageState.favoritesMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> pageState.error = result.error.message
                            }
                            MemberSpaceTab.Bangumi -> when (val result = repo.loadBangumi(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.bangumi = result.value.items
                                    pageState.bangumiPage = 1
                                    pageState.bangumiMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> pageState.error = result.error.message
                            }
                            MemberSpaceTab.Opus -> when (val result = repo.loadOpus(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericOffset = result.value.nextOffset
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Audio -> when (val result = repo.loadAudio(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Cheese -> when (val result = repo.loadCheese(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Likes -> when (val result = repo.loadLikes(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Coins -> when (val result = repo.loadCoins(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Comic -> when (val result = repo.loadComic(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Guards -> when (val result = repo.loadGuards(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Medals -> when (val result = repo.loadMedals(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Charging -> when (val result = repo.loadChargingRank(mid, 1)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericPage = 1
                                    pageState.genericMore = result.value.hasMore
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                            MemberSpaceTab.Shop -> when (val result = repo.loadShop(mid)) {
                                is ApiResult.Success -> {
                                    pageState.genericItems = result.value.items
                                    pageState.genericMore = false
                                    pageState.loadedKey = loadKey
                                }
                                is ApiResult.Failure -> {
                                    pageState.genericItems = emptyList()
                                    pageState.error = result.error.message
                                }
                            }
                        }
                        pageState.loading = false
                    }

                    fun loadMorePage() {
                        if (pageState.loading || pageState.loadingMore) return
                        pageState.loadingMore = true
                        scope.launch {
                            when (pageTab) {
                                MemberSpaceTab.Videos -> when (val r = repo.loadVideos(mid, pageState.videoPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.videos = (pageState.videos + r.value.items)
                                            .distinctBy { it.bvid ?: it.aid?.toString() ?: it.title }
                                        pageState.videoPage += 1
                                        pageState.videosMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Dynamics -> {
                                    val offset = pageState.dynamicOffset
                                    if (offset != null) {
                                        when (val r = repo.loadDynamics(mid, offset)) {
                                            is ApiResult.Success -> {
                                                pageState.dynamics = (pageState.dynamics + r.value.items).distinctBy { it.id }
                                                pageState.dynamicOffset = r.value.nextOffset
                                                pageState.dynamicsMore = r.value.hasMore && r.value.items.isNotEmpty()
                                            }
                                            is ApiResult.Failure -> actionMessage = r.error.message
                                        }
                                    }
                                }
                                MemberSpaceTab.Articles -> when (val r = repo.loadArticles(mid, pageState.articlePage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.articles = (pageState.articles + r.value.items).distinctBy { it.cvid }
                                        pageState.articlePage += 1
                                        pageState.articlesMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Favorites -> when (val r = repo.loadFavorites(mid, pageState.favoritePage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.favorites = (pageState.favorites + r.value.items).distinctBy { it.mediaId }
                                        pageState.favoritePage += 1
                                        pageState.favoritesMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Bangumi -> when (val r = repo.loadBangumi(mid, pageState.bangumiPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.bangumi = (pageState.bangumi + r.value.items).distinctBy { it.seasonId }
                                        pageState.bangumiPage += 1
                                        pageState.bangumiMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Opus -> when (
                                    val r = repo.loadOpus(mid, pageState.genericPage + 1, pageState.genericOffset)
                                ) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericOffset = r.value.nextOffset
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Audio -> when (val r = repo.loadAudio(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Cheese -> when (val r = repo.loadCheese(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Likes -> when (val r = repo.loadLikes(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Coins -> when (val r = repo.loadCoins(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Comic -> when (val r = repo.loadComic(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Guards -> when (val r = repo.loadGuards(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Medals -> when (val r = repo.loadMedals(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Charging -> when (val r = repo.loadChargingRank(mid, pageState.genericPage + 1)) {
                                    is ApiResult.Success -> {
                                        pageState.genericItems = (pageState.genericItems + r.value.items).distinctBy { it.id }
                                        pageState.genericPage += 1
                                        pageState.genericMore = r.value.hasMore && r.value.items.isNotEmpty()
                                    }
                                    is ApiResult.Failure -> actionMessage = r.error.message
                                }
                                MemberSpaceTab.Shop, MemberSpaceTab.Home -> Unit
                            }
                            pageState.loadingMore = false
                        }
                    }

                    val pageSemantics = if (isCurrent) Modifier else Modifier.clearAndSetSemantics { }
                    Box(modifier = pageSemantics.fillMaxSize()) {
                        LazyColumn(
                            state = pageState.listState,
                            modifier = Modifier
                                .fillMaxSize(),
                            contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val currentTabHasItems = when (pageTab) {
                                MemberSpaceTab.Home -> mainId == mid || pageState.videos.isNotEmpty()
                                MemberSpaceTab.Videos -> pageState.videos.isNotEmpty()
                                MemberSpaceTab.Dynamics -> pageState.dynamics.isNotEmpty()
                                MemberSpaceTab.Articles -> pageState.articles.isNotEmpty()
                                MemberSpaceTab.Favorites -> pageState.favorites.isNotEmpty()
                                MemberSpaceTab.Bangumi -> pageState.bangumi.isNotEmpty()
                                else -> pageState.genericItems.isNotEmpty()
                            }
                            if (pageState.error != null && currentTabHasItems) {
                                item(key = "content-error") {
                                    StatusBanner(
                                        pageState.error.orEmpty(),
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        isError = true,
                                    )
                                }
                            }
                            when (pageTab) {
                                MemberSpaceTab.Home -> {
                                    if (mainId == mid) {
                                        item(key = "space-manage") {
                                            GlassSettingsGroup(
                                                title = "空间管理",
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                            ) {
                                                GlassSettingsRow(
                                                    title = "空间隐私",
                                                    subtitle = if (privacy.isEmpty()) {
                                                        "管理主页与内容的公开范围"
                                                    } else {
                                                        "管理 ${privacy.size} 项公开范围设置"
                                                    },
                                                    trailing = {
                                                        Icon(
                                                            imageVector = BiliIcons.ChevronRight,
                                                            contentDescription = null,
                                                            tint = colors.textSecondary,
                                                        )
                                                    },
                                                    onClick = { showPrivacy = true },
                                                )
                                            }
                                        }
                                    } else if (pageState.loading) {
                                        item(key = "home-videos-loading") {
                                            EmptyStateCard(
                                                "正在加载视频",
                                                "正在获取投稿列表…",
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                            )
                                        }
                                    } else if (pageState.videos.isEmpty()) {
                                        item(key = "home-videos-empty") {
                                            EmptyStateCard(
                                                title = if (pageState.error != null) "视频加载失败" else "暂无视频",
                                                message = pageState.error ?: "该用户还没有公开投稿。",
                                                actionText = if (pageState.error != null) "重试" else null,
                                                onAction = if (pageState.error != null) ({ reloadKey++ }) else null,
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                            )
                                        }
                                    } else {
                                        items(
                                            memberHomePreviewVideos(pageState.videos),
                                            key = { "home-${it.bvid ?: it.aid?.toString() ?: it.title}" },
                                        ) { video ->
                                            MemberVideoCard(video) {
                                                if (video.bvid != null || video.aid != null) {
                                                    navigator.navigate(VideoDetail(bvid = video.bvid, aid = video.aid, cid = video.cid))
                                                }
                                            }
                                        }
                                        item(key = "home-videos-all") {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                GlassButton(
                                                    text = "查看全部投稿",
                                                    prominent = false,
                                                    onClick = { goToTab(MemberSpaceTab.Videos) },
                                                )
                                            }
                                        }
                                    }
                                }
                                MemberSpaceTab.Videos -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载视频", "正在获取投稿列表…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.videos.isEmpty()) item {
                                        EmptyStateCard(
                                            title = if (pageState.error != null) "视频加载失败" else "暂无视频",
                                            message = pageState.error ?: "该用户还没有公开投稿。",
                                            actionText = if (pageState.error != null) "重试" else null,
                                            onAction = if (pageState.error != null) ({ reloadKey++ }) else null,
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    }
                                    else items(pageState.videos, key = { it.bvid ?: it.aid?.toString() ?: it.title }) { video ->
                                        MemberVideoCard(video) {
                                            if (video.bvid != null || video.aid != null) {
                                                navigator.navigate(VideoDetail(bvid = video.bvid, aid = video.aid, cid = video.cid))
                                            }
                                        }
                                    }
                                }
                                MemberSpaceTab.Dynamics -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载动态", "正在获取空间动态…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.dynamics.isEmpty()) item { EmptyStateCard("暂无动态", "该用户没有公开动态。", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else items(pageState.dynamics, key = { it.id }) { dynamic ->
                                        DynamicCard(
                                            item = dynamic,
                                            onClick = { navigator.navigate(DynamicDetail(dynamic.id)) },
                                            onAuthorClick = { authorMid -> if (authorMid != mid) navigator.navigate(dev.biliglass.navigation.MemberSpace(authorMid)) },
                                            onTopicClick = { topic -> navigator.navigate(dev.biliglass.navigation.TopicDetail(topic.id, topic.name)) },
                                            onVideoClick = { video ->
                                                when {
                                                    video.bvid != null || video.aid != null ->
                                                        navigator.navigate(VideoDetail(video.bvid, video.aid, video.cid))
                                                    video.epid != null || video.seasonId != null ->
                                                        navigator.navigate(BangumiDetail(epId = video.epid, seasonId = video.seasonId))
                                                    !video.jumpUrl.isNullOrBlank() ->
                                                        navigator.navigate(Web(video.jumpUrl))
                                                }
                                            },
                                            onArticleClick = { article ->
                                                openDynamicArticle(navigator, article, fallbackDynamicId = dynamic.forward?.id ?: dynamic.id)
                                            },
                                            onLike = {
                                                scope.launch {
                                                    when (val outcome = dynamicsRepo.like(dynamic.id, !dynamic.stats.liked)) {
                                                        is WriteOutcome.Confirmed -> {
                                                            val liked = !dynamic.stats.liked
                                                            pageState.dynamics = pageState.dynamics.map {
                                                                if (it.id == dynamic.id) it.copy(stats = it.stats.copy(
                                                                    liked = liked,
                                                                    likeCount = (it.stats.likeCount + if (liked) 1 else -1).coerceAtLeast(0),
                                                                )) else it
                                                            }
                                                        }
                                                        is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                        is WriteOutcome.Uncertain -> actionMessage = "点赞状态未确认"
                                                    }
                                                }
                                            },
                                            onComment = { navigator.navigate(DynamicDetail(dynamic.id)) },
                                            onForward = { navigator.navigate(DynamicDetail(dynamic.id)) },
                                            onReserve = {
                                                val reserve = dynamic.reserve
                                                if (reserve == null) {
                                                    actionMessage = "预约信息不可用"
                                                } else {
                                                    scope.launch {
                                                        when (val outcome = dynamicsRepo.clickReserve(dynamic.id, reserve)) {
                                                            is WriteOutcome.Confirmed -> {
                                                                pageState.dynamics = pageState.dynamics.map { current ->
                                                                    if (current.id == dynamic.id) current.copy(reserve = outcome.value) else current
                                                                }
                                                            }
                                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                            is WriteOutcome.Uncertain -> actionMessage = "预约状态未确认，请刷新空间确认"
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                MemberSpaceTab.Articles -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载专栏", "正在获取专栏列表…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.articles.isEmpty()) item { EmptyStateCard("暂无专栏", "该用户还没有公开专栏。", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else items(pageState.articles, key = { it.cvid }) { article ->
                                        MemberArticleCard(article) { navigator.navigate(ArticleDetail(article.cvid)) }
                                    }
                                }
                                MemberSpaceTab.Favorites -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载收藏夹", "正在获取公开收藏夹…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.favorites.isEmpty()) item { EmptyStateCard("暂无公开收藏夹", "该用户没有公开收藏夹。", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else items(pageState.favorites, key = { it.mediaId }) { folder ->
                                        MemberFavoriteCard(folder) {
                                            favoriteTarget = folder
                                        }
                                    }
                                }
                                MemberSpaceTab.Bangumi -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载追番", "正在获取追番列表…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.bangumi.isEmpty()) item { EmptyStateCard("暂无追番", "该用户还没有公开追番。", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else items(pageState.bangumi.chunked(3), key = { row -> row.first().seasonId }) { row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            row.forEach { item ->
                                                MemberBangumiGridCard(
                                                    item = item,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = { navigator.navigate(BangumiDetail(seasonId = item.seasonId)) },
                                                )
                                            }
                                            repeat(3 - row.size) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                                MemberSpaceTab.Opus,
                                MemberSpaceTab.Audio,
                                MemberSpaceTab.Comic,
                                MemberSpaceTab.Cheese,
                                MemberSpaceTab.Likes,
                                MemberSpaceTab.Coins,
                                MemberSpaceTab.Shop,
                                MemberSpaceTab.Charging,
                                MemberSpaceTab.Guards,
                                MemberSpaceTab.Medals -> {
                                    if (pageState.loading) item { EmptyStateCard("正在加载", "正在获取${pageTab.label}内容…", modifier = Modifier.padding(horizontal = 16.dp)) }
                                    else if (pageState.genericItems.isEmpty()) item {
                                        val canRetry = pageState.error != null && pageTab != MemberSpaceTab.Shop
                                        EmptyStateCard(
                                            title = if (pageState.error != null && pageTab != MemberSpaceTab.Shop) "${pageTab.label}加载失败" else "暂无${pageTab.label}",
                                            message = pageState.error ?: "该用户没有公开的${pageTab.label}内容。",
                                            actionText = if (canRetry) "重试" else null,
                                            onAction = if (canRetry) ({ reloadKey++ }) else null,
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    } else items(pageState.genericItems, key = { it.id }) { entry ->
                                        if (pageTab == MemberSpaceTab.Medals) {
                                            MemberMedalCard(
                                                item = entry,
                                                canManage = mainId == mid,
                                                onClick = {
                                                    when {
                                                        entry.mid != null ->
                                                            navigator.navigate(dev.biliglass.navigation.MemberSpace(entry.mid))
                                                        entry.url?.let { it.startsWith("http") || it.contains("bilibili.com") } == true ->
                                                            navigator.navigate(Web(entry.url))
                                                    }
                                                },
                                                onWear = {
                                                    val medalId = entry.medalId
                                                    if (medalId != null) {
                                                        scope.launch {
                                                            when (val outcome = repo.wearFansMedal(medalId)) {
                                                                is WriteOutcome.Confirmed -> {
                                                                    actionMessage = "已佩戴勋章"
                                                                    reloadKey++
                                                                }
                                                                is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                                is WriteOutcome.Uncertain -> actionMessage = "佩戴状态未确认，请刷新空间确认"
                                                            }
                                                        }
                                                    } else {
                                                        actionMessage = "该勋章缺少佩戴 ID"
                                                    }
                                                },
                                                onTakeOff = {
                                                    scope.launch {
                                                        when (val outcome = repo.takeOffFansMedal()) {
                                                            is WriteOutcome.Confirmed -> {
                                                                actionMessage = "已摘下勋章"
                                                                reloadKey++
                                                            }
                                                            is WriteOutcome.Rejected -> actionMessage = outcome.error.message
                                                            is WriteOutcome.Uncertain -> actionMessage = "摘下状态未确认，请刷新空间确认"
                                                        }
                                                    }
                                                },
                                            )
                                        } else MemberGenericCard(entry) {
                                            when {
                                                pageTab == MemberSpaceTab.Opus -> navigator.navigate(DynamicDetail(entry.id))
                                                entry.bvid != null || entry.aid != null -> navigator.navigate(
                                                    VideoDetail(bvid = entry.bvid, aid = entry.aid, cid = entry.cid),
                                                )
                                                entry.mid != null -> navigator.navigate(dev.biliglass.navigation.MemberSpace(entry.mid))
                                                entry.url?.let { it.startsWith("http") || it.contains("bilibili.com") } == true ->
                                                    navigator.navigate(Web(entry.url))
                                                else -> actionMessage = "该项目暂无可打开的入口"
                                            }
                                        }
                                    }
                                }
                            }
                            val hasMore = when (pageTab) {
                                MemberSpaceTab.Videos -> pageState.videosMore
                                MemberSpaceTab.Dynamics -> pageState.dynamicsMore
                                MemberSpaceTab.Articles -> pageState.articlesMore
                                MemberSpaceTab.Favorites -> pageState.favoritesMore
                                MemberSpaceTab.Bangumi -> pageState.bangumiMore
                                MemberSpaceTab.Opus, MemberSpaceTab.Audio, MemberSpaceTab.Cheese,
                                MemberSpaceTab.Likes, MemberSpaceTab.Coins, MemberSpaceTab.Comic,
                                MemberSpaceTab.Guards, MemberSpaceTab.Medals, MemberSpaceTab.Charging -> pageState.genericMore
                                MemberSpaceTab.Home, MemberSpaceTab.Shop -> false
                            }
                            if (pageTab != MemberSpaceTab.Home && currentTabHasItems) {
                                item(key = "load-more") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        when {
                                            pageState.loadingMore -> Text("正在加载更多…", style = TextStyles.caption, color = colors.textSecondary)
                                            hasMore -> GlassButton(text = "加载更多", prominent = false, onClick = { loadMorePage() })
                                            else -> Text("已加载全部", style = TextStyles.caption, color = colors.textSecondary)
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
}

internal fun memberHomePreviewVideos(videos: List<MemberVideoItem>): List<MemberVideoItem> = videos.take(3)

private val MemberSpaceTabBarOrder = listOf(
    MemberSpaceTab.Home,
    MemberSpaceTab.Dynamics,
    MemberSpaceTab.Videos,
    MemberSpaceTab.Favorites,
    MemberSpaceTab.Bangumi,
    MemberSpaceTab.Opus,
    MemberSpaceTab.Articles,
    MemberSpaceTab.Audio,
    MemberSpaceTab.Comic,
    MemberSpaceTab.Cheese,
    MemberSpaceTab.Likes,
    MemberSpaceTab.Coins,
    MemberSpaceTab.Shop,
    MemberSpaceTab.Charging,
    MemberSpaceTab.Guards,
    MemberSpaceTab.Medals,
)

private fun MemberSpaceTab.barLabel(): String = when (this) {
    MemberSpaceTab.Videos -> "投稿"
    else -> label
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun InkUnderlineTabBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val scrollState = rememberScrollState()
    val requesters = remember(labels.size) { List(labels.size) { BringIntoViewRequester() } }
    LaunchedEffect(selectedIndex) {
        withFrameNanos { }
        val requester = requesters.getOrNull(selectedIndex) ?: return@LaunchedEffect
        runCatching { requester.bringIntoView() }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(horizontal = 4.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val interaction = remember(index) { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .bringIntoViewRequester(requesters[index])
                        .heightIn(min = 46.dp)
                        .pressScale(interaction)
                        .selectable(
                            selected = selected,
                            interactionSource = interaction,
                            indication = PressFeedback.overlay(Corners.full),
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = label,
                        style = TextStyles.label.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (selected) colors.text else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(if (selected) colors.accent else Color.Transparent, Corners.full),
                    )
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.divider))
    }
}

@Composable
private fun SpaceStateBox(
    padding: PaddingValues,
    title: String,
    message: String,
    onBack: () -> Unit,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
        BannerCircleButton(
            icon = BiliIcons.ArrowBack,
            contentDescription = "返回",
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
        )
        EmptyStateCard(
            title = title,
            message = message,
            actionText = actionText,
            onAction = onAction,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun SpaceBanner(
    isSelf: Boolean,
    isBlocked: Boolean,
    isFollowed: Boolean,
    isSpecialFollowed: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onPrivacy: () -> Unit,
    onBlacklist: () -> Unit,
    onCommon: () -> Unit,
    onSpecialFollow: () -> Unit,
    onShare: () -> Unit,
    onCopyUid: () -> Unit,
    onOpenTab: (MemberSpaceTab) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }
    val bannerColor = if (colors.isNightMode) Color(0xFF18181B) else Color(0xFFF4F4F5)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(bannerColor)
            .statusBarsPadding()
            .height(112.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BannerCircleButton(
                icon = BiliIcons.ArrowBack,
                contentDescription = "返回",
                onClick = onBack,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BannerCircleButton(
                    icon = BiliIcons.Search,
                    contentDescription = "搜索",
                    onClick = onSearch,
                )
                Box {
                    BannerCircleButton(
                        icon = BiliIcons.MoreVert,
                        contentDescription = "更多操作",
                        onClick = { menuExpanded = true },
                    )
                    GlassDropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (isSelf) {
                            GlassDropdownItem(
                                text = "空间隐私设置",
                                leadingIcon = BiliIcons.Settings,
                                onClick = {
                                    menuExpanded = false
                                    onPrivacy()
                                },
                            )
                            GlassDropdownItem(
                                text = "黑名单",
                                leadingIcon = BiliIcons.Person,
                                onClick = {
                                    menuExpanded = false
                                    onBlacklist()
                                },
                            )
                        } else {
                            if (isFollowed) {
                                GlassDropdownItem(
                                    text = if (isSpecialFollowed) "取消特别关注" else "特别关注",
                                    selected = isSpecialFollowed,
                                    leadingIcon = BiliIcons.Favorite,
                                    onClick = {
                                        menuExpanded = false
                                        onSpecialFollow()
                                    },
                                )
                            }
                            GlassDropdownItem(
                                text = "共同关注",
                                leadingIcon = BiliIcons.Person,
                                onClick = {
                                    menuExpanded = false
                                    onCommon()
                                },
                            )
                            if (isBlocked) {
                                GlassDropdownItem(
                                    text = "黑名单（已拉黑）",
                                    leadingIcon = BiliIcons.Person,
                                    onClick = {
                                        menuExpanded = false
                                        onBlacklist()
                                    },
                                )
                            }
                        }
                        GlassDropdownItem(
                            text = "分享主页",
                            leadingIcon = BiliIcons.Share,
                            onClick = {
                                menuExpanded = false
                                onShare()
                            },
                        )
                        GlassDropdownItem(
                            text = "复制 UID",
                            leadingIcon = BiliIcons.Edit,
                            onClick = {
                                menuExpanded = false
                                onCopyUid()
                            },
                        )
                        GlassDropdownItem(
                            text = "粉丝勋章",
                            leadingIcon = BiliIcons.Favorite,
                            onClick = {
                                menuExpanded = false
                                onOpenTab(MemberSpaceTab.Medals)
                            },
                        )
                        GlassDropdownItem(
                            text = "充电榜",
                            leadingIcon = BiliIcons.Live,
                            onClick = {
                                menuExpanded = false
                                onOpenTab(MemberSpaceTab.Charging)
                            },
                        )
                        GlassDropdownItem(
                            text = "大航海",
                            leadingIcon = BiliIcons.PlayArrow,
                            onClick = {
                                menuExpanded = false
                                onOpenTab(MemberSpaceTab.Guards)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BannerCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(40.dp)
            .pressScale(interaction)
            .clip(CircleShape)
            .background(colors.background.copy(alpha = 0.88f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(CircleShape),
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

@Composable
private fun CompactProfileRow(
    card: MemberCard,
    isSelf: Boolean,
    onFansClick: () -> Unit,
    onFollowingClick: () -> Unit,
    onArchiveClick: () -> Unit,
    onFollow: () -> Unit,
    onMessage: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MemberAvatar(card.face, card.name, size = 64.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfileStat(
                    label = "粉丝",
                    value = card.fans,
                    onClick = onFansClick,
                    modifier = Modifier.weight(1f),
                )
                Box(modifier = Modifier.width(0.5.dp).height(24.dp).background(colors.divider))
                ProfileStat(
                    label = "关注",
                    value = card.following,
                    onClick = onFollowingClick,
                    modifier = Modifier.weight(1f),
                )
                Box(modifier = Modifier.width(0.5.dp).height(24.dp).background(colors.divider))
                ProfileStat(
                    label = "投稿",
                    value = card.archiveCount,
                    onClick = onArchiveClick,
                    modifier = Modifier.weight(1f),
                )
            }
            if (isSelf) {
                GlassButton(
                    text = "编辑资料",
                    prominent = false,
                    fillWidth = true,
                    onClick = onEdit,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassButton(
                        text = "私信",
                        prominent = false,
                        onClick = onMessage,
                    )
                    GlassButton(
                        text = if (card.isFollowed) "已关注" else "关注",
                        prominent = !card.isFollowed,
                        fillWidth = true,
                        onClick = onFollow,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileStat(
    label: String,
    value: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .pressScale(interaction)
            .clip(Corners.sm)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.sm),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = CountLabel(value),
            style = TextStyles.nameCompact,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = TextStyles.footnote,
            color = colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactIdentity(
    card: MemberCard,
    bioExpanded: Boolean = false,
    onBioExpandedChange: (Boolean) -> Unit = {},
) {
    val colors = ExtendedTheme.colors
    var bioHasOverflow by remember(card.mid, card.sign) { mutableStateOf(false) }
    val meta = buildList {
        add("UID ${card.mid}")
        card.officialText?.takeIf { it.isNotBlank() }?.let { add(it) }
        card.vipLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    }.joinToString(" · ")
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = card.name.ifBlank { "UID ${card.mid}" },
                style = TextStyles.title,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (card.level > 0) {
                LevelPill(card.level)
            }
        }
        Text(
            text = meta,
            style = TextStyles.footnote,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val signText = card.sign.ifBlank { "这个人很神秘，什么也没写。" }
        Text(
            text = signText,
            style = TextStyles.caption,
            color = if (card.sign.isBlank()) colors.textSecondary else colors.text,
            maxLines = if (bioExpanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (!bioExpanded) bioHasOverflow = result.hasVisualOverflow
            },
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (bioHasOverflow || bioExpanded) {
                        Modifier.clickable { onBioExpandedChange(!bioExpanded) }
                    } else {
                        Modifier
                    },
                ),
        )
        if (bioHasOverflow || bioExpanded) {
            Text(
                text = if (bioExpanded) "收起" else "展开",
                style = TextStyles.footnote,
                color = colors.textSecondary,
                modifier = Modifier
                    .clip(Corners.xs)
                    .clickable { onBioExpandedChange(!bioExpanded) }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun LevelPill(level: Int) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .hyperOsControlSurface(shape = Corners.xs)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = "Lv.$level",
            style = TextStyles.micro,
            color = colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun SpacePrivacyPage(
    items: List<PrivacySettingItem>,
    errorMessage: String?,
    actionMessage: String?,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onToggle: (PrivacySettingItem, Boolean) -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassPageScaffold(title = "空间隐私", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "控制他人在个人空间可见的内容，修改后立即生效。",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            actionMessage?.let { StatusBanner(it) }
            when {
                items.isNotEmpty() -> GlassSettingsGroup(title = "公开范围") {
                    items.forEachIndexed { index, setting ->
                        GlassSettingsRow(
                            title = setting.name,
                            subtitle = if (setting.enabled) "公开" else "不公开",
                            trailing = {
                                GlassSwitch(
                                    checked = setting.enabled,
                                    onCheckedChange = { desired -> onToggle(setting, desired) },
                                )
                            },
                            showDivider = index != items.lastIndex,
                        )
                    }
                }
                errorMessage != null -> EmptyStateCard(
                    title = "空间隐私加载失败",
                    message = errorMessage,
                    actionText = "重试",
                    onAction = onReload,
                )
                else -> EmptyStateCard(
                    title = "暂无可设置项",
                    message = "当前账号没有返回可调整的隐私选项。",
                    actionText = "重试",
                    onAction = onReload,
                )
            }
        }
    }
}

@Composable
internal fun MemberAvatar(
    face: String?,
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    var failed by remember(face) { mutableStateOf(false) }
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(colors.accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().take(1).ifEmpty { "B" },
            style = TextStyles.nameCompact,
            color = colors.accent,
        )
        if (!face.isNullOrBlank() && !failed) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(face).crossfade(false).build(),
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        }
    }
}

@Composable
private fun MemberVideoCard(video: MemberVideoItem, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RemoteImage(video.cover, Modifier.width(126.dp).height(72.dp), shape = Corners.sm)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(video.title, style = TextStyles.nameCompact, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                video.author,
                "播放 ${CountLabel(video.playCount)}",
                "弹幕 ${CountLabel(video.danmuCount)}",
                video.durationText.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            Text(meta, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MemberArticleCard(article: MemberArticleItem, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RemoteImage(article.cover, Modifier.width(96.dp).height(72.dp), fallbackIcon = BiliIcons.Comment, shape = Corners.sm)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(article.title, style = TextStyles.nameCompact, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (article.summary.isNotBlank()) {
                Text(article.summary, style = TextStyles.caption, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MemberFavoriteCard(folder: MemberFavoriteFolder, onClick: () -> Unit = {}) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(folder.cover, Modifier.width(96.dp).height(72.dp), fallbackIcon = BiliIcons.Bookmark, shape = Corners.sm)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(folder.title, style = TextStyles.nameCompact, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${folder.count} 个内容 · ${if (folder.isPublic) "公开" else "私密"}", style = TextStyles.footnote, color = colors.textSecondary)
            if (folder.intro.isNotBlank()) {
                Text(folder.intro, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MemberGenericCard(item: MemberContentItem, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(
            url = item.cover,
            modifier = Modifier.width(96.dp).height(72.dp),
            fallbackIcon = BiliIcons.PlayArrow,
            shape = Corners.sm,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = item.title,
                style = TextStyles.nameCompact,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                Text(
                    text = subtitle,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MemberMedalCard(
    item: MemberContentItem,
    canManage: Boolean,
    onClick: () -> Unit,
    onWear: () -> Unit,
    onTakeOff: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteImage(
            url = item.cover,
            modifier = Modifier.width(56.dp).height(56.dp),
            fallbackIcon = BiliIcons.Favorite,
            shape = Corners.sm,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, style = TextStyles.nameCompact, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.subtitle?.isNotBlank() == true) {
                Text(item.subtitle, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (canManage && item.medalId != null) {
            GlassChip(
                text = if (item.wearing == true) "摘下" else "佩戴",
                selected = item.wearing == true,
                onClick = { if (item.wearing == true) onTakeOff() else onWear() },
            )
        }
    }
}

@Composable
private fun MemberBangumiGridCard(
    item: MemberBangumiItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.sm),
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        RemoteImage(
            url = item.cover,
            modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f),
            fallbackIcon = BiliIcons.PlayArrow,
            shape = Corners.sm,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = TextStyles.caption.copy(fontWeight = FontWeight.Medium),
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        )
        val caption = item.progressText?.takeIf { it.isNotBlank() } ?: item.statusText?.takeIf { it.isNotBlank() }
        if (caption != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = caption,
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            )
        }
    }
}
