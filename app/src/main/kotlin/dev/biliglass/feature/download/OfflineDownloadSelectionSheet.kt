package dev.biliglass.feature.download

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.download.DownloadEnqueueResult
import dev.biliglass.data.download.OfflineBatchEnqueueResult
import dev.biliglass.data.download.OfflineDownloadHost
import dev.biliglass.data.download.OfflineDownloadOptions
import dev.biliglass.data.download.OfflineDownloadPlanner
import dev.biliglass.data.download.OfflinePlayableChoices
import dev.biliglass.data.download.OfflineSelectedPage
import dev.biliglass.data.download.OfflineAssetPlanner
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Multi-page / multi-track offline selection dialog. The caller supplies real page metadata
 * (page number, cid, part title and optional duration); each selected page is resolved through the
 * same playurl repository used by the player before being enqueued.
 */
@Composable
fun OfflineDownloadSelectionSheet(
    bvid: String,
    title: String,
    pages: List<OfflineSelectedPage>,
    modifier: Modifier = Modifier,
    coverUrl: String? = null,
    initialSelectedPages: Set<Int>? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val colors = ExtendedTheme.colors
    val manager = remember(app) { OfflineDownloadHost.get(app) }
    val planner = remember(manager, app) {
        OfflineDownloadPlanner(
            manager = manager,
            playLoader = { videoId, cid, role, quality ->
                app.playUrlRepository.load(videoId, cid, role, preferredQuality = quality)
            },
            role = AccountRole.Video,
        )
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val owner = CachePolicy.accountOwner(sessions[AccountRole.Main]?.accountId)
    val sortedPages = remember(pages) { pages.distinctBy { it.page }.sortedBy { it.page } }
    val defaultSelection = remember(sortedPages, initialSelectedPages) {
        initialSelectedPages ?: setOfNotNull(sortedPages.firstOrNull()?.page)
    }
    var selectedPages by remember(sortedPages, defaultSelection) { mutableStateOf(defaultSelection) }
    var previewAttempt by remember { mutableIntStateOf(0) }
    var choices by remember { mutableStateOf<OfflinePlayableChoices?>(null) }
    var previewLoading by remember { mutableStateOf(true) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var selectedVideoQuality by remember { mutableStateOf<Int?>(null) }
    var selectedVideoCodec by remember { mutableStateOf<String?>(null) }
    var selectedAudioQuality by remember { mutableStateOf<Int?>(null) }
    var selectedAudioCodec by remember { mutableStateOf<String?>(null) }
    var includeSubtitles by remember { mutableStateOf(true) }
    var includeDanmaku by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(bvid, sortedPages.firstOrNull()?.cid, previewAttempt) {
        val firstCid = sortedPages.firstOrNull()?.cid
        if (bvid.isBlank() || firstCid == null || firstCid <= 0L) {
            previewLoading = false
            previewError = "缺少可用的分 P 信息"
            choices = null
            return@LaunchedEffect
        }
        previewLoading = true
        previewError = null
        val result = try {
            app.playUrlRepository.load(
                bvid = bvid,
                cid = firstCid,
                role = AccountRole.Video,
                preferredQuality = selectedVideoQuality ?: 80,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            errorMessage = error.message
            null
        }
        when (result) {
            is ApiResult.Success -> {
                val available = OfflineAssetPlanner.choices(result.value)
                choices = available
                val videoChoice = available.videoChoices.firstOrNull {
                    it.qualityId == selectedVideoQuality && it.codec == selectedVideoCodec
                } ?: available.videoChoices.firstOrNull {
                    it.qualityId == selectedVideoQuality
                } ?: available.videoChoices.firstOrNull()
                selectedVideoQuality = videoChoice?.qualityId
                selectedVideoCodec = videoChoice?.codec
                val audioChoice = available.audioChoices.firstOrNull {
                    it.qualityId == selectedAudioQuality && it.codec == selectedAudioCodec
                } ?: available.audioChoices.firstOrNull {
                    it.qualityId == selectedAudioQuality
                } ?: available.audioChoices.firstOrNull()
                selectedAudioQuality = audioChoice?.qualityId
                selectedAudioCodec = audioChoice?.codec
                if (available.subtitleCount == 0) includeSubtitles = false
                if (OfflineAssetPlanner.danmakuTracks(
                        result.value.cid,
                        result.value.contentId,
                        result.value.timeBase.durationMs,
                    ).isEmpty()
                ) {
                    includeDanmaku = false
                }
                previewError = if (available.videoChoices.isEmpty()) "当前分 P 没有可直接下载的视频轨道" else null
            }
            is ApiResult.Failure -> {
                choices = null
                previewError = "取流失败：${result.error.message}"
            }
            null -> {
                choices = null
                previewError = errorMessage ?: "取流失败"
            }
        }
        previewLoading = false
    }

    GlassDialog(
        title = "离线下载",
        subtitle = title.ifBlank { bvid },
        onDismiss = onDismiss,
        modifier = modifier.testTag("offline_selection_sheet"),
        dismissEnabled = !running,
        scrollable = false,
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                enabled = !running,
                prominent = false,
            )
            GlassButton(
                text = if (running) "正在加入队列…" else "开始下载 ${selectedPages.size} 项",
                onClick = {
                    if (running) return@GlassButton
                    if (selectedPages.isEmpty()) {
                        errorMessage = "请至少选择一个分 P"
                        return@GlassButton
                    }
                    running = true
                    errorMessage = null
                    val selected = sortedPages.filter { it.page in selectedPages }
                    scope.launch {
                        try {
                            val result: OfflineBatchEnqueueResult = planner.enqueuePages(
                                owner = owner,
                                bvid = bvid,
                                title = title,
                                pages = selected,
                                options = OfflineDownloadOptions(
                                    preferredVideoQualityId = selectedVideoQuality,
                                    preferredVideoCodec = selectedVideoCodec,
                                    preferredAudioQualityId = selectedAudioQuality,
                                    preferredAudioCodec = selectedAudioCodec,
                                    includeSubtitles = includeSubtitles,
                                    includeDanmaku = includeDanmaku,
                                    coverUrl = coverUrl,
                                ),
                            )
                            running = false
                            if (result.enqueuedCount + result.existingCount > 0) {
                                onDismiss()
                            } else {
                                errorMessage = result.results
                                    .mapNotNull { (it.result as? DownloadEnqueueResult.Rejected)?.message }
                                    .firstOrNull() ?: "加入下载队列失败"
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Throwable) {
                            running = false
                            errorMessage = error.message ?: "加入下载队列失败"
                        }
                    }
                },
                enabled = !running && selectedPages.isNotEmpty(),
                prominent = true,
            )
            if (running) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "选择分 P（${selectedPages.size}/${sortedPages.size}）",
                    style = TextStyles.label,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "全选",
                    style = TextStyles.caption,
                    color = colors.accent,
                    modifier = Modifier.clickable(enabled = !running) {
                        selectedPages = sortedPages.mapTo(LinkedHashSet()) { it.page }
                    }.padding(4.dp),
                )
                if (selectedPages.size > 1) {
                    Text(
                        text = "仅当前",
                        style = TextStyles.caption,
                        color = colors.accent,
                        modifier = Modifier.clickable(enabled = !running) {
                            selectedPages = setOfNotNull(sortedPages.firstOrNull()?.page)
                        }.padding(4.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sortedPages.forEach { page ->
                    val selected = page.page in selectedPages
                    GlassChip(
                        text = page.partTitle?.takeIf { it.isNotBlank() }?.let { "P${page.page} $it" }
                            ?: "P${page.page}",
                        selected = selected,
                        onClick = {
                            if (!running) {
                                selectedPages = if (selected) {
                                    selectedPages - page.page
                                } else {
                                    selectedPages + page.page
                                }
                            }
                        },
                    )
                }
            }

            Text("清晰度与音轨", style = TextStyles.label, color = colors.text)
            if (previewLoading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                    Spacer(Modifier.size(8.dp))
                    Text("正在读取可下载轨道…", style = TextStyles.caption, color = colors.textSecondary)
                }
            } else if (previewError != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = previewError ?: "无法读取可下载轨道",
                        style = TextStyles.caption,
                        color = colors.warning,
                        modifier = Modifier.weight(1f),
                    )
                    GlassChip(text = "重试", onClick = { previewAttempt++ })
                }
            } else {
                val available = choices
                if (available == null || available.videoChoices.isEmpty()) {
                    Text("没有可下载的视频轨道", style = TextStyles.caption, color = colors.warning)
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        available.videoChoices.forEach { choice ->
                            GlassChip(
                                text = friendlyVideoChoiceLabel(choice.qualityId, choice.codec, choice.label),
                                selected = selectedVideoQuality == choice.qualityId && selectedVideoCodec == choice.codec,
                                onClick = {
                                    if (!running) {
                                        selectedVideoQuality = choice.qualityId
                                        selectedVideoCodec = choice.codec
                                    }
                                },
                            )
                        }
                    }
                    if (available.audioChoices.isNotEmpty()) {
                        Text("音频轨道", style = TextStyles.footnote, color = colors.textSecondary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            available.audioChoices.forEach { choice ->
                                GlassChip(
                                    text = friendlyAudioChoiceLabel(choice.qualityId, choice.label),
                                    selected = selectedAudioQuality == choice.qualityId && selectedAudioCodec == choice.codec,
                                    onClick = {
                                        if (!running) {
                                            selectedAudioQuality = choice.qualityId
                                            selectedAudioCodec = choice.codec
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("离线字幕", style = TextStyles.label, color = colors.text)
                    Text(
                        text = if ((choices?.subtitleCount ?: 0) > 0) "当前可用 ${choices?.subtitleCount} 条字幕" else "当前视频暂无可用字幕",
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                }
                GlassSwitch(
                    checked = includeSubtitles,
                    onCheckedChange = { if (!running) includeSubtitles = it },
                    enabled = !running,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("离线弹幕", style = TextStyles.label, color = colors.text)
                    Text(
                        text = "自动分段保存，离线播放时同步加载",
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                    )
                }
                GlassSwitch(
                    checked = includeDanmaku,
                    onCheckedChange = { if (!running) includeDanmaku = it },
                    enabled = !running && bvid.startsWith("BV", ignoreCase = true),
                )
            }
            if (coverUrl.isNullOrBlank()) {
                Text(
                    text = "未提供封面地址，本次不会保存离线封面",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            errorMessage?.let { message ->
                Text(message, style = TextStyles.caption, color = colors.warning)
            }
        }
    }
}

private fun friendlyVideoChoiceLabel(qualityId: Int?, codec: String?, fallback: String): String {
    val quality = when (qualityId) {
        127 -> "8K 超高清"
        126 -> "杜比视界"
        125 -> "HDR 真彩"
        120 -> "4K 超清"
        116 -> "1080P 60帧"
        112 -> "1080P 高码率"
        80 -> "1080P 高清"
        64 -> "720P 高清"
        32 -> "480P 清晰"
        16 -> "360P 流畅"
        else -> return fallback
    }
    val shortCodec = when {
        codec == null -> null
        codec.contains("av01", ignoreCase = true) || codec.contains("av1", ignoreCase = true) -> "AV1"
        codec.contains("hev", ignoreCase = true) || codec.contains("hvc", ignoreCase = true) -> "HEVC"
        codec.contains("avc", ignoreCase = true) -> "AVC"
        else -> null
    }
    return if (shortCodec != null) "$quality · $shortCodec" else quality
}

private fun friendlyAudioChoiceLabel(qualityId: Int?, fallback: String): String = when (qualityId) {
    30251 -> "Hi-Res 无损"
    30250 -> "杜比全景声"
    30280 -> "高音质 (192k)"
    30232 -> "标准音质 (132k)"
    30216 -> "流畅音质 (64k)"
    else -> fallback
}
