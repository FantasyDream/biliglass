package dev.biliglass.feature.member

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.member.MemberFavoriteFolder
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.navigation.LocalNavigator

private data class FavoriteLoadError(
    val title: String,
    val message: String,
    val canRetry: Boolean,
)

private fun classifyFavoriteError(rawMessage: String?): FavoriteLoadError {
    val msg = rawMessage.orEmpty()
    return when {
        msg.contains("无权") || msg.contains("私密") || msg.contains("权限") || msg.contains("-403") ->
            FavoriteLoadError("无权查看该收藏夹", "该收藏夹未公开或需要登录原账号后查看。", canRetry = false)
        msg.contains("不存在") || msg.contains("删除") || msg.contains("-404") ->
            FavoriteLoadError("收藏夹不存在", "该收藏夹可能已被删除或链接已失效。", canRetry = false)
        msg.contains("缺少数据") || msg.contains("解析") || msg.contains("格式") ->
            FavoriteLoadError("暂时无法读取收藏夹", "服务端返回的数据结构异常，请稍后重试。", canRetry = true)
        else ->
            FavoriteLoadError("暂时无法读取收藏夹", msg.ifBlank { "网络连接异常，请稍后重试。" }, canRetry = true)
    }
}

@Composable
fun MemberFavoriteDetailRoute(
    mediaId: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val repo = remember(app) { MemberRepository(app.apiClient, app.httpClients) }
    var folder by remember(mediaId) { mutableStateOf<MemberFavoriteFolder?>(null) }
    var error by remember(mediaId) { mutableStateOf<FavoriteLoadError?>(null) }
    var loading by remember(mediaId) { mutableStateOf(mediaId > 0L) }
    var reloadKey by remember(mediaId) { mutableIntStateOf(0) }

    LaunchedEffect(mediaId, reloadKey) {
        if (mediaId <= 0L) {
            loading = false
            folder = null
            error = FavoriteLoadError("收藏夹链接无效", "缺少有效的收藏夹编号，请返回检查来源。", canRetry = false)
            return@LaunchedEffect
        }
        loading = true
        error = null
        when (val result = repo.loadFavoriteFolderInfo(mediaId)) {
            is ApiResult.Success -> folder = result.value
            is ApiResult.Failure -> error = classifyFavoriteError(result.error.message)
        }
        loading = false
    }

    val loaded = folder
    if (loaded != null) {
        MemberFavoriteDetailPage(
            folder = loaded,
            modifier = modifier,
            onBack = { navigator.navigateUp() },
        )
        return
    }
    GlassPageScaffold(
        title = "收藏夹",
        modifier = modifier,
        onBack = { navigator.navigateUp() },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                loading -> CircularProgressIndicator(color = ExtendedTheme.colors.accent)
                error != null -> {
                    val err = error!!
                    EmptyStateCard(
                        title = err.title,
                        message = err.message,
                        actionText = if (err.canRetry) "重试" else "返回",
                        onAction = { if (err.canRetry) reloadKey++ else navigator.navigateUp() },
                    )
                }
                else -> EmptyStateCard(title = "收藏夹不存在", message = "该收藏夹可能已被删除或不可见。")
            }
        }
    }
}
