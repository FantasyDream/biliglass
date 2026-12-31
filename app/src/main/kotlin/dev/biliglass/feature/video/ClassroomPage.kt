package dev.biliglass.feature.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.clip
import dev.biliglass.designsystem.theme.Corners
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.video.ClassroomSeason
import dev.biliglass.data.video.VideoContentRepository
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.VideoDetail

@Composable
fun ClassroomPage(
    seasonId: Long,
    epId: Long? = null,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val repository = remember(app) { VideoContentRepository(app.apiClient) }
    var season by remember(seasonId, epId) { mutableStateOf<ClassroomSeason?>(null) }
    var loading by remember(seasonId, epId) { mutableStateOf(true) }
    var error by remember(seasonId, epId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val imageLoader = remember(context) { AppImageLoader.get(context) }

    LaunchedEffect(seasonId, epId, reload) {
        loading = true
        error = null
        when (val result = repository.loadClassroom(seasonId = seasonId, epId = epId)) {
            is ApiResult.Success -> {
                season = result.value
                loading = false
            }
            is ApiResult.Failure -> {
                error = result.error.message
                loading = false
            }
        }
    }

    GlassPageScaffold(title = "课堂", modifier = modifier, onBack = onBack) { padding ->
        when {
            loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { CircularProgressIndicator(color = ExtendedTheme.colors.accent) }
            error != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatusBanner(error ?: "加载失败", isError = true)
                GlassButton(text = "重试", onClick = { reload++ })
            }
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val loaded = season
                if (loaded == null || loaded.episodes.isEmpty()) {
                    item(key = "empty") {
                        EmptyStateCard(
                            title = "暂无可播放课堂分集",
                            message = loaded?.safeEmptyReason ?: "该课程可能已下架或当前账号无权限。",
                            actionText = "重试",
                            onAction = { reload++ },
                        )
                    }
                } else {
                    item(key = "course") {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                loaded.cover?.let { cover ->
                                    AsyncImage(
                                        model = cover,
                                        imageLoader = imageLoader,
                                        contentDescription = loaded.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Corners.sm),
                                    )
                                }
                                Text(loaded.title.ifBlank { "课堂课程" }, style = TextStyles.title, color = ExtendedTheme.colors.text)
                                Text("${loaded.episodes.size} 个分集", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            }
                        }
                    }
                    itemsIndexed(loaded.episodes, key = { index, item -> "lesson-$index-${item.epId}" }) { _, episode ->
                        val available = !episode.bad && episode.epId > 0L
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = if (!available) null else {
                                {
                                    navigator.navigate(
                                        VideoDetail(
                                            aid = episode.aid,
                                            cid = episode.cid,
                                            pgcEpId = episode.epId,
                                            pgcSeasonId = seasonId,
                                        ),
                                    )
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = episode.longTitle?.takeIf { it.isNotBlank() } ?: episode.title.ifBlank { "分集 ${episode.epId}" },
                                        style = TextStyles.name,
                                        color = ExtendedTheme.colors.text,
                                    )
                                    Text(
                                        text = buildString {
                                            if (episode.durationMs > 0L) append("${detailPlaybackTime(episode.durationMs)} · ")
                                            when {
                                                !available -> append("不可用")
                                                episode.paid -> append("付费内容")
                                                else -> append("可播放")
                                            }
                                        },
                                        style = TextStyles.caption,
                                        color = ExtendedTheme.colors.textSecondary,
                                    )
                                }
                                if (available) {
                                    Text("播放", style = TextStyles.caption, color = ExtendedTheme.colors.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
