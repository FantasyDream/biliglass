package dev.biliglass.feature.member

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.member.MemberFavoriteFolder
import dev.biliglass.data.member.MemberFavoriteResource
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CountLabel
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.library.PlaylistQueueBuilder
import dev.biliglass.feature.library.launchPlaylistQueue
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.VideoDetail
import kotlinx.coroutines.launch

@Composable
fun MemberFavoriteDetailPage(
    folder: MemberFavoriteFolder,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { MemberRepository(app.apiClient, app.httpClients) }
    var items by remember(folder.mediaId) { mutableStateOf<List<MemberFavoriteResource>>(emptyList()) }
    var page by remember(folder.mediaId) { mutableIntStateOf(1) }
    var hasMore by remember(folder.mediaId) { mutableStateOf(false) }
    var total by remember(folder.mediaId) { mutableStateOf<Long?>(folder.count) }
    var loading by remember(folder.mediaId) { mutableStateOf(true) }
    var loadingMore by remember(folder.mediaId) { mutableStateOf(false) }
    var errorMessage by remember(folder.mediaId) { mutableStateOf<String?>(null) }
    var currentFolder by remember(folder.mediaId) { mutableStateOf(folder) }
    var actionMessage by remember(folder.mediaId) { mutableStateOf<String?>(null) }
    var actionError by remember(folder.mediaId) { mutableStateOf(false) }
    var favoriteBusy by remember(folder.mediaId) { mutableStateOf(false) }
    var reloadKey by remember(folder.mediaId) { mutableIntStateOf(0) }
    val mainAccountId = app.sessionRouter.snapshot(AccountRole.Main).accountId
    val isOwner = currentFolder.ownerMid != null && currentFolder.ownerMid == mainAccountId

    suspend fun load(pageNumber: Int, append: Boolean) {
        when (val result = repo.loadFavoriteResources(folder.mediaId, pageNumber)) {
            is ApiResult.Success -> {
                items = if (append) (items + result.value.items).distinctBy { it.id } else result.value.items
                if (!append) result.value.folder?.let { currentFolder = it }
                page = pageNumber
                hasMore = result.value.hasMore
                total = result.value.total ?: total
                errorMessage = null
            }
            is ApiResult.Failure -> errorMessage = result.error.message
        }
    }

    LaunchedEffect(folder.mediaId, reloadKey) {
        loading = true
        items = emptyList()
        errorMessage = null
        load(1, append = false)
        loading = false
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        loadingMore = true
        scope.launch {
            load(page + 1, append = true)
            loadingMore = false
        }
    }

    fun toggleFavorite() {
        if (favoriteBusy) return
        favoriteBusy = true
        actionMessage = null
        actionError = false
        val target = !currentFolder.favState
        scope.launch {
            when (val outcome = repo.setFavoriteFolderCollected(currentFolder.mediaId, target)) {
                is WriteOutcome.Confirmed -> {
                    currentFolder = currentFolder.copy(favState = target)
                    actionMessage = if (target) "已收藏该收藏夹" else "已取消收藏"
                }
                is WriteOutcome.Rejected -> {
                    actionMessage = "操作失败：${outcome.error.message}"
                    actionError = true
                }
                is WriteOutcome.Uncertain -> {
                    actionMessage = "结果尚未确认：${outcome.error.message}"
                    actionError = true
                }
            }
            favoriteBusy = false
        }
    }

    fun copyShareLink() {
        val url = "https://www.bilibili.com/medialist/detail/ml${currentFolder.mediaId}"
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("收藏夹链接", url))
        actionMessage = if (clipboard == null) "无法访问剪贴板" else "已复制收藏夹分享链接"
        actionError = clipboard == null
    }

    GlassPageScaffold(title = folder.title.ifBlank { "收藏夹" }, modifier = modifier, onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(currentFolder.title.ifBlank { "收藏夹" }, style = TextStyles.name, color = ExtendedTheme.colors.text)
                        val meta = listOfNotNull(
                            total?.let { "${CountLabel(it)} 个内容" },
                            if (currentFolder.isPublic) "公开" else "私密",
                            currentFolder.ownerName?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(meta, style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                        }
                        if (currentFolder.intro.isNotBlank()) {
                            Text(currentFolder.intro, style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!isOwner && currentFolder.isPublic) {
                                GlassButton(
                                    text = if (currentFolder.favState) "取消收藏" else "收藏",
                                    prominent = !currentFolder.favState,
                                    enabled = !favoriteBusy,
                                    onClick = ::toggleFavorite,
                                )
                            }
                            val playableQueue = remember(items) { PlaylistQueueBuilder.fromMemberFavorites(items) }
                            if (playableQueue.isNotEmpty()) {
                                GlassButton(
                                    text = "全部播放",
                                    prominent = false,
                                    onClick = {
                                        scope.launch {
                                            launchPlaylistQueue(app, navigator, playableQueue)
                                        }
                                    },
                                )
                            }
                            GlassButton(
                                text = "分享",
                                prominent = false,
                                onClick = ::copyShareLink,
                            )
                        }
                    }
                }
            }
            actionMessage?.let { message ->
                item { StatusBanner(message, isError = actionError) }
            }
            errorMessage?.let { message ->
                item { StatusBanner(message, isError = true) }
            }
            when {
                loading -> item { EmptyStateCard("正在加载收藏夹", "正在获取收藏内容…") }
                errorMessage != null && items.isEmpty() -> item {
                    EmptyStateCard(
                        title = "收藏夹加载失败",
                        message = errorMessage.orEmpty(),
                        actionText = "重试",
                        onAction = { reloadKey++ },
                    )
                }
                items.isEmpty() -> item { EmptyStateCard("收藏夹为空", "该收藏夹还没有公开内容。") }
                else -> {
                    items(items, key = { it.id }) { item ->
                        MemberFavoriteResourceCard(item) {
                            when {
                                item.type == 12 -> navigator.navigate(ArticleDetail(item.id))
                                item.seasonId != null -> navigator.navigate(BangumiDetail(seasonId = item.seasonId))
                                item.bvid != null || item.aid != null ->
                                    navigator.navigate(VideoDetail(bvid = item.bvid, aid = item.aid))
                            }
                        }
                    }
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                loadingMore -> Text("正在加载更多…", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                                hasMore -> GlassButton(text = "加载更多", prominent = false, onClick = { loadMore() })
                                else -> Text("已加载全部", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberFavoriteResourceCard(item: MemberFavoriteResource, onClick: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteImage(
                url = item.cover,
                modifier = Modifier.width(112.dp).height(66.dp),
                fallbackIcon = if (item.type == 12) BiliIcons.Comment else BiliIcons.PlayArrow,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.title,
                    style = TextStyles.nameCompact,
                    color = ExtendedTheme.colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(item.author, item.durationText).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
