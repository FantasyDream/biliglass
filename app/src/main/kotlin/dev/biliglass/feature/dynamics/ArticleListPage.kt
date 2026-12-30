package dev.biliglass.feature.dynamics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.ArticleListItem
import dev.biliglass.data.dynamics.ArticleRepository
import dev.biliglass.data.dynamics.ArticleListPage as ArticleListData
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.LocalNavigator

@Composable
fun ArticleListPage(
    listId: Long,
    title: String = "专栏文集",
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val repo = remember { ArticleRepository(app.apiClient, app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    var data by remember(listId) { mutableStateOf<ArticleListData?>(null) }
    var loading by remember(listId) { mutableStateOf(true) }
    var errorMessage by remember(listId) { mutableStateOf<String?>(null) }
    var reloadKey by remember(listId) { mutableIntStateOf(0) }

    LaunchedEffect(listId, reloadKey, loggedIn) {
        if (listId <= 0L) {
            loading = false
            errorMessage = "文集 ID 无效"
            return@LaunchedEffect
        }
        loading = true
        errorMessage = null
        when (val result = repo.loadList(listId)) {
            is ApiResult.Success -> data = result.value
            is ApiResult.Failure -> {
                data = null
                errorMessage = result.error.message
            }
        }
        loading = false
    }

    val pageTitle = data?.listName?.takeIf { it.isNotBlank() } ?: title
    GlassPageScaffold(title = pageTitle, modifier = modifier, onBack = onBack) { padding ->
        when {
            loading -> Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ArticleListMessage(title = "正在加载文集", message = "正在获取专栏列表…")
            }
            errorMessage != null -> Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ArticleListMessage(
                    title = "文集加载失败",
                    message = errorMessage.orEmpty(),
                    actionText = "重试",
                    onAction = { reloadKey++ },
                )
            }
            else -> {
                val list = data
                if (list == null) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ArticleListMessage(title = "文集为空", message = "这个文集还没有收录专栏。")
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(padding),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.Top,
                    ) {
                        item(key = "article_list_header") {
                            ArticleListHeader(list)
                        }
                        if (list.articles.isEmpty()) {
                            item {
                                ArticleListMessage(
                                    title = "暂无专栏",
                                    message = "该文集暂未收录文章。",
                                    modifier = Modifier.padding(vertical = 24.dp),
                                )
                            }
                        } else {
                            items(list.articles, key = { it.cvid }) { article ->
                                ArticleListRow(article, onClick = { navigator.navigate(ArticleDetail(article.cvid)) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArticleListHeader(list: ArticleListData) {
    val colors = ExtendedTheme.colors
    val total = list.total ?: list.articles.size.toLong()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteImage(
                url = list.listCover,
                modifier = Modifier.width(86.dp).aspectRatio(3f / 4f),
                shape = Corners.sm,
                fallbackIcon = BiliIcons.Bookmark,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = list.listName?.takeIf { it.isNotBlank() } ?: "专栏文集",
                    style = TextStyles.title,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CommunityAvatar(null, list.authorName.orEmpty(), size = 24.dp)
                    Text(
                        text = list.authorName?.takeIf { it.isNotBlank() } ?: "未知作者",
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "收录 $total 篇专栏",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                )
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun ArticleListRow(article: ArticleListItem, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(interaction)
                .clip(Corners.xs)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.xs),
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteImage(
                url = article.cover,
                modifier = Modifier.width(104.dp).aspectRatio(4f / 3f),
                shape = Corners.xs,
                fallbackIcon = BiliIcons.Bookmark,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = article.title.ifBlank { "未命名专栏" },
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (article.summary.isNotBlank()) {
                    Text(
                        text = article.summary,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val meta = listOfNotNull(
                    article.authorName,
                    article.readText?.let { "$it 阅读" },
                    article.publishTimeText,
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Divider(thickness = 0.5.dp, color = colors.divider)
    }
}

@Composable
private fun ArticleListMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.title,
            color = colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = TextStyles.bodyCompact,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionText != null && onAction != null) {
            GlassTextButton(text = actionText, onClick = onAction)
        }
    }
}
