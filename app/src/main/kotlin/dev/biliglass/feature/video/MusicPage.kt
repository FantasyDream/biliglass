package dev.biliglass.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.video.MusicTrackInfo
import dev.biliglass.data.video.VideoContentRepository
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.VideoDetail

@Composable
fun MusicPage(
    musicId: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val repository = remember(app) { VideoContentRepository(app.apiClient) }
    var info by remember(musicId) { mutableStateOf<MusicTrackInfo?>(null) }
    var loading by remember(musicId) { mutableStateOf(true) }
    var error by remember(musicId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val imageLoader = remember(context) { AppImageLoader.get(context) }

    LaunchedEffect(musicId, reload) {
        loading = true
        error = null
        when (val result = repository.loadMusic(musicId)) {
            is ApiResult.Success -> {
                info = result.value
                loading = false
            }
            is ApiResult.Failure -> {
                error = result.error.message
                loading = false
            }
        }
    }

    GlassPageScaffold(title = "音乐详情", modifier = modifier, onBack = onBack) { padding ->
        when {
            loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { CircularProgressIndicator(color = ExtendedTheme.colors.accent) }
            error != null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "无法加载音乐",
                    style = TextStyles.title,
                    color = ExtendedTheme.colors.text,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = error ?: "加载失败",
                    style = TextStyles.bodyCompact,
                    color = ExtendedTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                GlassTextButton(text = "重试", onClick = { reload++ })
            }
            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val loaded = info
                if (loaded == null || (loaded.title.isBlank() && loaded.cover.isNullOrBlank())) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "音乐信息不可用",
                            style = TextStyles.title,
                            color = ExtendedTheme.colors.text,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = loaded?.safeEmptyReason ?: "暂时无法加载音乐信息。",
                            style = TextStyles.bodyCompact,
                            color = ExtendedTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                        GlassTextButton(text = "重试", onClick = { reload++ })
                    }
                } else {
                    val colors = ExtendedTheme.colors
                    val hasVideo = loaded.hasPlayableVideo()
                    Column(
                        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(200.dp).clip(Corners.lg).background(colors.inset),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!loaded.cover.isNullOrBlank()) {
                                AsyncImage(
                                    model = loaded.cover,
                                    imageLoader = imageLoader,
                                    contentDescription = loaded.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = BiliIcons.PlayArrow,
                                    contentDescription = null,
                                    tint = colors.textDisabled,
                                    modifier = Modifier.size(48.dp),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = loaded.title.ifBlank { "未命名音乐" },
                                style = TextStyles.title,
                                color = colors.text,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (loaded.author.isNotBlank()) {
                                Text(
                                    text = "UP 主 · ${loaded.author}",
                                    style = TextStyles.nameCompact,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val meta = listOfNotNull(
                                loaded.durationMs.takeIf { it > 0L }?.let { "时长 ${formatMusicDuration(it)}" },
                                loaded.publishDate?.takeIf { it.isNotBlank() }?.let { "发行 $it" },
                            ).joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .pressScale(interaction)
                                .hyperOsControlSurface(shape = CircleShape, selected = hasVideo, enabled = hasVideo)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = PressFeedback.overlay(CircleShape),
                                    enabled = hasVideo,
                                    role = Role.Button,
                                    onClick = {
                                        navigator.navigate(
                                            VideoDetail(
                                                bvid = loaded.bvid,
                                                aid = loaded.aid,
                                                cid = loaded.cid?.takeIf { it > 0L },
                                            ),
                                        )
                                    },
                                )
                                .semantics {
                                    contentDescription = if (hasVideo) "播放关联视频" else "暂无可播放的关联视频"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = BiliIcons.PlayArrow,
                                contentDescription = null,
                                tint = if (hasVideo) colors.onAccent else colors.textDisabled,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Text(
                            text = if (hasVideo) "播放关联视频" else "暂无可播放的关联视频",
                            style = TextStyles.label,
                            color = if (hasVideo) colors.text else colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                        if (!hasVideo) {
                            Text(
                                text = "该版权音乐未返回可播放的视频关联；仅展示公开音乐信息。",
                                style = TextStyles.caption,
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun MusicTrackInfo.hasPlayableVideo(): Boolean =
    bvid?.isNotBlank() == true || (aid ?: 0L) > 0L

private fun formatMusicDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
