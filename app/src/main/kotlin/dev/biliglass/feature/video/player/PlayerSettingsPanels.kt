package dev.biliglass.feature.video.player

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.biliglass.designsystem.theme.LocalMotionConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.data.playback.AudioNormalizationMode
import dev.biliglass.data.playback.PlaybackLanguagePolicy
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.glass.DarkMediaGlassTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.playback.PlaybackService
import dev.biliglass.playback.PlaybackState
import kotlin.math.abs
import kotlin.math.roundToInt

private fun PlayerPanel.title(): String = when (this) {
    PlayerPanel.More -> "播放设置"
    PlayerPanel.Timeline -> "进度条"
    PlayerPanel.Tools -> "播放工具"
    PlayerPanel.Advanced -> "高级设置"
    PlayerPanel.Captions -> "字幕与弹幕"
    PlayerPanel.Speed -> "播放倍速"
    PlayerPanel.Quality -> "画质与编码"
    PlayerPanel.Audio -> "音轨"
    PlayerPanel.Subtitles -> "字幕与语言"
    PlayerPanel.Effects -> "播放器音量"
    PlayerPanel.Timer -> "定时关闭"
    PlayerPanel.Loop -> "播放顺序"
    PlayerPanel.None -> ""
}

/** Only animate the panel layer on entry. Switching options keeps the surrounding surface still. */
@Composable
private fun Modifier.panelEntrance(fromEnd: Boolean): Modifier {
    val motion = LocalMotionConfig.current
    if (motion.instant) return this
    val progress = remember { Animatable(0f) }
    val layoutDirection = LocalLayoutDirection.current
    LaunchedEffect(motion) {
        progress.animateTo(1f, if (motion.reduceMotion) motion.fadeIn() else motion.present())
    }
    return graphicsLayer {
        val amount = progress.value.coerceIn(0f, 1f)
        alpha = amount
        val distance = if (motion.reduceMotion) 0f else (1f - amount) * 24.dp.toPx()
        translationY = if (fromEnd) 0f else distance
        translationX = when {
            !fromEnd -> 0f
            layoutDirection == LayoutDirection.Rtl -> -distance
            else -> distance
        }
    }
}

@Composable
internal fun PlayerPortraitSettingsPanel(
    panel: PlayerPanel,
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (panel == PlayerPanel.None) return
    val palette = playerPanelPalette()

    Column(
        modifier = modifier
            .fillMaxSize()
            .panelEntrance(fromEnd = false)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(palette.surfaceBrush)
            .testTag("player_portrait_panel"),
    ) {
        SettingsContent(panel, controller, state, viewModel, onSelectPlaybackLanguage, 4)
    }
}

@Composable
internal fun PlayerFullscreenSettingsDrawer(
    panel: PlayerPanel,
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
) {
    if (panel == PlayerPanel.None) return

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.34f))
            .clickable(role = Role.Button, onClick = controller::closePanel),
        contentAlignment = Alignment.CenterEnd,
    ) {
        DarkMediaGlassTheme {
            ProvidePlayerPanelDarkTheme(forceDark = true) {
                val palette = playerPanelPalette()
                Column(
                    modifier = Modifier
                        .padding(8.dp)
                        .panelEntrance(fromEnd = true)
                        .width(364.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(22.dp))
                        .background(palette.surfaceBrush)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("player_fullscreen_drawer"),
                ) {
                    SettingsContent(panel, controller, state, viewModel, onSelectPlaybackLanguage, 3)
                }
            }
        }
    }
}

@Composable
private fun SettingsContent(
    panel: PlayerPanel,
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
    columns: Int,
) {
    BackHandler(onBack = controller::backFromSetting)
    PlayerSettingsHeader(
        title = panel.title(),
        canGoBack = controller.canGoBack,
        onBack = controller::backFromSetting,
        onClose = controller::closePanel,
    )
    val menuScroll = rememberScrollState()
    val detailScroll = key(panel) { rememberScrollState() }
    Column(
        Modifier.fillMaxWidth()
            .verticalScroll(if (panel == PlayerPanel.More) menuScroll else detailScroll)
            .padding(horizontal = 14.dp).padding(bottom = 18.dp),
    ) {
        PlayerSettingsPanelBody(panel, controller, state, viewModel, onSelectPlaybackLanguage, columns)
    }
}

@Composable
private fun PlayerSettingsPanelBody(
    panel: PlayerPanel,
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
    columns: Int,
) {
    when (panel) {
        PlayerPanel.Timeline -> TimelineSettings(state, viewModel)
        PlayerPanel.Tools, PlayerPanel.Advanced, PlayerPanel.Captions, PlayerPanel.More -> PlayerMorePanel(
            controller = controller,
            state = state,
            viewModel = viewModel,
        )
        PlayerPanel.Speed -> PlayerSpeedPanel(state, viewModel, controller::closePanel, columns)
        PlayerPanel.Quality -> PlayerQualityPanel(state, viewModel)
        PlayerPanel.Audio -> PlayerAudioPanel(state, viewModel, controller::closePanel)
        PlayerPanel.Subtitles -> PlayerSubtitlesPanel(
            controller = controller,
            state = state,
            viewModel = viewModel,
            onSelectPlaybackLanguage = onSelectPlaybackLanguage,
        )
        PlayerPanel.Effects -> PlayerEffectsPanel(state, viewModel)
        PlayerPanel.Timer -> PlayerTimerPanel(state, viewModel, controller::closePanel)
        PlayerPanel.Loop -> PlayerLoopPanel(state, viewModel, controller::closePanel)
        PlayerPanel.None -> Unit
    }
}

private data class PlayerQuickAction(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun PlayerMorePanel(
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
) {
    val context = LocalContext.current
    val palette = playerPanelPalette()
    val onClose = controller::closePanel
    val preferences = state.playbackPreferences
    var controlExpanded by remember { mutableStateOf(false) }
    var behaviorExpanded by remember { mutableStateOf(false) }
    var displayExpanded by remember { mutableStateOf(false) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var skipExpanded by remember { mutableStateOf(false) }
    var infoExpanded by remember { mutableStateOf(false) }
    var danmakuExpanded by remember { mutableStateOf(false) }
    var sponsorBlockIdDraft by remember(preferences.sponsorBlockUserId) {
        mutableStateOf(preferences.sponsorBlockUserId.orEmpty())
    }
    val serviceRunning by PlaybackService.runningState.collectAsStateWithLifecycle()
    val pictureInPictureSupported = context.playerActivity()
        ?.let { PictureInPictureController.isSupported(it) } != false

    val detail = state.detail
    val panel = controller.activePanel
    if (panel == PlayerPanel.Tools && detail != null && detail.pages.size > 1) {
        val page = detail.pages.getOrNull(state.selectedPageIndex)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerPanelPageButton(
                label = "上一集",
                icon = BiliIcons.ArrowBack,
                enabled = state.selectedPageIndex > 0,
                modifier = Modifier.weight(1f),
            ) {
                viewModel.previousPage()
                onClose()
            }
            PlayerPanelPageButton(
                label = "下一集",
                icon = BiliIcons.ChevronRight,
                enabled = state.selectedPageIndex < detail.pages.lastIndex,
                modifier = Modifier.weight(1f),
            ) {
                viewModel.nextPage()
                onClose()
            }
        }
        if (page != null) {
            Text(
                text = "第 ${state.selectedPageIndex + 1} / ${detail.pages.size} 集 · ${page.part}",
                style = TextStyles.caption,
                color = palette.secondary,
                modifier = Modifier.padding(bottom = 4.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    val qualityLabel = PlaybackOptionPolicy.qualityOptions(
        playable = state.currentPlayable,
        selected = preferences.quality,
    ).firstOrNull { it.key == preferences.quality }?.label ?: preferences.quality
    val codecLabel = when (preferences.codec) {
        "avc" -> "AVC"
        "hevc" -> "HEVC"
        "av1" -> "AV1"
        else -> "自动"
    }
    val audioSummary = preferences.audioQualityId?.let(::audioQualityLabel) ?: "自动选择"
    val order = PlaybackOrder.resolve(
        state.repeatMode,
        preferences.autoPlayNext,
        preferences.autoPlayRelated,
    )
    val audioEnhancementSummary = listOfNotNull(
        "${(preferences.volumeBoost * 100).roundToInt()}%",
        preferences.audioNormalization.takeIf { it != AudioNormalizationMode.Off }?.displayName(),
    ).joinToString(" · ")
    val timerSummary = state.sleepRemainingMs?.let { "剩余 ${formatPanelTime(it)}" }
        ?: state.sleepTimerMinutes?.let { "${it} 分钟" }
        ?: "未启用"
    val activeSubtitle = state.selectedSubtitle.takeIf { state.subtitleStyle.enabled }
    val subtitleSummary = activeSubtitle?.let { subtitle ->
        subtitle.lanDoc?.takeIf(String::isNotBlank)
            ?: subtitle.lan.takeIf(String::isNotBlank)
            ?: "本地字幕"
    } ?: "已关闭"
    val subtitleStyleSummary = if (!state.subtitleStyle.enabled) {
        "字幕已隐藏"
    } else {
        "字号 ${state.subtitleStyle.fontSizeSp.roundToInt()} sp · 背景 ${(state.subtitleStyle.backgroundOpacity * 100f).roundToInt()}%"
    }
    val mirrorSummary = listOfNotNull(
        "左右翻转".takeIf { preferences.mirrorHorizontal },
        "上下翻转".takeIf { preferences.mirrorVertical },
    ).joinToString(" · ")
    val aspectLabel = VideoAspectRatioMode.fromKey(preferences.videoAspectRatio).label
    val superResolutionSummary = when {
        state.superResolution?.active == true -> "超分辨率已开启"
        state.superResolution?.supported == true -> "超分辨率可用"
        state.superResolution == null -> "正在检查超分辨率"
        else -> "超分辨率不支持"
    }
    val displaySummary = listOf(
        aspectLabel,
        mirrorSummary.ifBlank { "无翻转" },
        superResolutionSummary,
    ).joinToString(" · ")
    val decodeLabel = when (preferences.hardwareDecoding) {
        "hw" -> "硬件解码"
        "sw" -> "软件解码"
        else -> "自动解码"
    }
    val cdnLabel = when (preferences.cdnService) {
        "pcdn" -> "PCDN"
        "bilibili" -> "官方 CDN"
        else -> "自动 CDN"
    }
    val sourceSummary = "${decodeLabel} · ${cdnLabel} · 缓冲 ${preferences.bufferSeconds.roundToInt()} 秒"
    val danmakuSummary = when {
        state.danmaku.isEmpty() && state.danmakuLoading -> "正在加载弹幕…"
        state.danmaku.isEmpty() -> "当前没有可用弹幕"
        else -> "已加载 ${state.danmaku.size} 条，可点击定位"
    }

    if (panel == PlayerPanel.More) {
        val chapterCount = rememberChapterMarks(state).size
        val timeline = listOfNotNull(
            "高能".takeIf { state.showHeat },
            if (preferences.showChapterBar) {
                if (chapterCount > 0) "${chapterCount} 个章节" else "章节"
            } else null,
        ).joinToString(" · ").ifEmpty { "已关闭" }
        PlayerSettingsGroupCard {
            SettingEntry("画质与编码", listOf(qualityLabel, codecLabel).distinct().joinToString(" · "),
                PlayerPanelIcons.Quality) { controller.openSetting(PlayerPanel.Quality) }
            SettingEntry("播放倍速", "${formatPanelSpeed(state.playbackSpeed)}×",
                PlayerPanelIcons.Speed) { controller.openSetting(PlayerPanel.Speed) }
            SettingEntry("播放顺序", order.label, PlayerPanelIcons.Repeat) { controller.openSetting(PlayerPanel.Loop) }
            SettingEntry("定时关闭", timerSummary, PlayerPanelIcons.Timer) { controller.openSetting(PlayerPanel.Timer) }
        }
        PlayerSettingsGroupCard {
            SettingEntry("进度条", timeline, BiliIcons.BarChart) { controller.openSetting(PlayerPanel.Timeline) }
            SettingEntry("字幕与弹幕", if (state.danmakuEnabled) "弹幕开启" else "弹幕关闭", BiliIcons.Danmaku) { controller.openSetting(PlayerPanel.Captions) }
            SettingEntry("音质与音轨", audioSummary, PlayerPanelIcons.AudioTrack) { controller.openSetting(PlayerPanel.Audio) }
            SettingEntry("播放器音量", audioEnhancementSummary, PlayerPanelIcons.Volume) { controller.openSetting(PlayerPanel.Effects) }
        }
        PlayerSettingsGroupCard {
            SettingEntry("播放工具", "", BiliIcons.GridAll) { controller.openSetting(PlayerPanel.Tools) }
            SettingEntry("高级设置", "", BiliIcons.Settings) { controller.openSetting(PlayerPanel.Advanced) }
        }
        return
    }

    if (panel == PlayerPanel.Captions) {
        PlayerSettingsSection(
            title = "字幕与弹幕",
            description = "字幕轨、外观、本地字幕与弹幕工具",
        ) {
            PlayerPanelActionRow(
                label = "字幕与语言",
                description = "当前字幕 ${subtitleSummary}",
                icon = PlayerPanelIcons.TextStyle,
                onClick = { controller.openSetting(PlayerPanel.Subtitles) },
            )
            PlayerPanelActionRow(
                label = "字幕样式",
                description = subtitleStyleSummary,
                icon = PlayerPanelIcons.TextStyle,
                onClick = {
                    controller.showSubtitleStyle = true
                    onClose()
                },
            )
            PlayerPanelActionRow(
                label = "导入本地字幕",
                description = "支持 SRT、ASS 与 VTT 文件",
                icon = PlayerPanelIcons.Download,
                onClick = controller.onPickSubtitle,
            )
            PlayerPanelActionRow(
                label = "弹幕设置",
                description = "显示、样式、屏蔽与过滤",
                icon = BiliIcons.Danmaku,
                onClick = {
                    controller.showDanmakuSettings = true
                    onClose()
                },
            )
            controller.subtitleImportMessage?.let { message ->
                Text(
                    text = message,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }

    if (panel == PlayerPanel.Tools) {
        PlayerQuickActionsGroup(
            title = "快捷操作",
            actions = buildList {
                add(
                    PlayerQuickAction(
                        label = if (state.audioOnly) "恢复画面" else "听视频",
                        icon = PlayerPanelIcons.Headphones,
                        selected = state.audioOnly,
                    ) {
                        viewModel.toggleAudioOnly()
                        onClose()
                    },
                )
                if (serviceRunning || state.backgroundForCurrentVideo) {
                    add(
                        PlayerQuickAction(
                            label = "停止后台",
                            icon = PlayerPanelIcons.Stop,
                            selected = true,
                        ) {
                            if (serviceRunning) PlaybackService.stop(context)
                            viewModel.setBackgroundForCurrentVideo(false)
                            onClose()
                        },
                    )
                } else {
                    add(
                        PlayerQuickAction("后台播放", PlayerPanelIcons.Headphones) {
                            if (state.currentPlayable != null) viewModel.setBackgroundForCurrentVideo(true)
                            onClose()
                        },
                    )
                }
                add(PlayerQuickAction("离线缓存", PlayerPanelIcons.Download) {
                    viewModel.downloadCurrent()
                    onClose()
                })
                add(PlayerQuickAction("投屏", PlayerPanelIcons.Cast) {
                    viewModel.requestCast()
                    onClose()
                })
                add(PlayerQuickAction("截帧", PlayerPanelIcons.Camera) {
                    viewModel.capturePng(context)
                    onClose()
                })
                add(PlayerQuickAction("录 GIF", PlayerPanelIcons.Gif) {
                    viewModel.captureGif(context)
                    onClose()
                })
                add(PlayerQuickAction("锁屏", PlayerPanelIcons.Lock) {
                    viewModel.setLocked(true)
                    onClose()
                })
                if (state.captureBusy) {
                    add(
                        PlayerQuickAction(
                            label = "取消录制",
                            icon = BiliIcons.Close,
                            selected = true,
                        ) {
                            viewModel.cancelCapture()
                        },
                    )
                }
            },
        )

        Spacer(Modifier.height(8.dp))
        PlayerVideoActions(state, viewModel, onClose)
    }

    if (panel == PlayerPanel.Advanced) {
        PlayerPanelExpandableSection(
            title = "手势与控制栏",
            summary = "双击跳转、滑动调节与底栏布局",
            expanded = controlExpanded,
            onToggle = { controlExpanded = !controlExpanded },
        ) {
            ControlPreferences(state = state, viewModel = viewModel)
        }

        PlayerPanelExpandableSection(
            title = "播放与后台",
            summary = "自动全屏、画中画、后台保活与进度记忆",
            expanded = behaviorExpanded,
            onToggle = { behaviorExpanded = !behaviorExpanded },
        ) {
            PlayerPanelSwitchRow(
                label = "自动画中画",
                checked = preferences.autoPictureInPicture && pictureInPictureSupported,
                enabled = pictureInPictureSupported,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(autoPictureInPicture = enabled) }
                },
                description = if (pictureInPictureSupported) {
                    "离开应用时继续以悬浮窗播放"
                } else {
                    "当前设备不支持画中画"
                },
            )
            PlayerPanelSwitchRow(
                label = "后台播放保活",
                checked = preferences.backgroundPlayback,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(backgroundPlayback = enabled) }
                },
                description = "切到后台后保持视频声音与进度",
            )
            PlayerPanelSwitchRow(
                label = "自动全屏",
                checked = preferences.autoFullscreen,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(autoFullscreen = enabled) }
                },
                description = "开始横屏播放时自动进入全屏",
            )
            val orientations = listOf(
                "auto" to "跟随视频", "none" to "保持方向", "vertical" to "强制竖屏",
                "horizontal" to "强制横屏", "ratio" to "适配屏幕", "gravity" to "重力感应",
            )
            Text("全屏方向", color = palette.ink, style = TextStyles.bodyCompact)
            PlayerPanelChoiceGrid(
                options = orientations.map { (id, label) -> PlayerPanelTextOption(label, preferences.fullscreenOrientation == id) },
                columns = 3,
                onSelect = { index -> viewModel.updatePlaybackPreferences { it.copy(fullscreenOrientation = orientations[index].first) } },
            )
            PlayerPanelSwitchRow(
                label = "横屏视频默认横屏",
                checked = preferences.horizontalScreenDefault,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(horizontalScreenDefault = enabled) }
                },
                description = "进入点播页后自动切换方向，不隐藏系统栏",
            )
            PlayerPanelSwitchRow(
                label = "记忆播放进度",
                checked = preferences.rememberProgress,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(rememberProgress = enabled) }
                },
                description = "保存观看位置，下次打开可继续播放",
            )
        }

        PlayerPanelExpandableSection(
            title = "画面与超分辨率",
            summary = displaySummary,
            expanded = displayExpanded,
            onToggle = { displayExpanded = !displayExpanded },
        ) {
            PlayerPanelSwitchRow(
                label = "左右镜像",
                checked = preferences.mirrorHorizontal,
                onCheckedChange = { value ->
                    viewModel.updatePlaybackPreferences { it.copy(mirrorHorizontal = value) }
                },
            )
            PlayerPanelSwitchRow(
                label = "上下翻转",
                checked = preferences.mirrorVertical,
                onCheckedChange = { value ->
                    viewModel.updatePlaybackPreferences { it.copy(mirrorVertical = value) }
                },
            )
            Text(
                text = "画面比例",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 6.dp),
            )
            val aspectModes = VideoAspectRatioMode.entries
            PlayerPanelChoiceGrid(
                options = aspectModes.map { mode ->
                    PlayerPanelTextOption(
                        label = mode.label,
                        selected = VideoAspectRatioMode.fromKey(preferences.videoAspectRatio) == mode,
                    )
                },
                columns = 2,
                onSelect = { index ->
                    val mode = aspectModes[index]
                    viewModel.updatePlaybackPreferences { it.copy(videoAspectRatio = mode.stableKey) }
                },
            )
            Spacer(Modifier.height(8.dp))
            val decision = state.superResolution
            PlayerPanelSwitchRow(
                label = "超分辨率",
                checked = decision?.active == true,
                enabled = decision?.supported == true,
                onCheckedChange = { enabled -> viewModel.requestSuperResolution(enabled) },
                description = when {
                    decision == null -> "正在检查当前设备能力…"
                    decision.supported && decision.active -> "已启用超分辨率"
                    decision.supported -> "当前设备支持，可随时开启"
                    else -> "当前设备暂不支持超分辨率"
                },
            )
        }

        PlayerPanelExpandableSection(
            title = "播放源与解码",
            summary = sourceSummary,
            expanded = sourceExpanded,
            onToggle = { sourceExpanded = !sourceExpanded },
        ) {
            PlaybackAddresses(state, viewModel, onClose)
            Text("解码方式", style = TextStyles.bodyCompact, color = palette.ink)
            val decodeOptions = listOf(
                "auto" to "自动",
                "hw" to "硬件解码",
                "sw" to "软件解码",
            )
            PlayerPanelChoiceGrid(
                options = decodeOptions.map { (key, label) ->
                    PlayerPanelTextOption(label, selected = preferences.hardwareDecoding == key)
                },
                columns = 3,
                onSelect = { index ->
                    val key = decodeOptions[index].first
                    viewModel.updatePlaybackPreferences { it.copy(hardwareDecoding = key) }
                },
            )
            Spacer(Modifier.height(8.dp))
            Text("CDN 偏好", style = TextStyles.bodyCompact, color = palette.ink)
            val cdnOptions = listOf(
                "auto" to "自动",
                "pcdn" to "PCDN",
                "bilibili" to "官方 CDN",
            )
            PlayerPanelChoiceGrid(
                options = cdnOptions.map { (key, label) ->
                    PlayerPanelTextOption(label, selected = preferences.cdnService == key)
                },
                columns = 3,
                onSelect = { index ->
                    val key = cdnOptions[index].first
                    viewModel.updatePlaybackPreferences { it.copy(cdnService = key) }
                },
            )
            Spacer(Modifier.height(4.dp))
            PlayerPanelSwitchRow(
                label = "音频优先源站",
                checked = preferences.disableAudioCdn,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(disableAudioCdn = enabled) }
                },
                description = "减少音频 CDN 调度，网络不稳定时可尝试",
            )
            val bufferSeconds = preferences.bufferSeconds
            PlayerPanelSliderRow(
                label = "视频缓冲时长",
                valueText = "${bufferSeconds.roundToInt()} 秒",
                value = bufferSeconds,
                range = 0f..120f,
                steps = 23,
                onValueChange = { value ->
                    viewModel.updatePlaybackPreferences { it.copy(bufferSeconds = value) }
                },
            )
            Text(
                text = "画质、编码、解码和 CDN 偏好可能需要重新取流后生效。",
                style = TextStyles.footnote,
                color = palette.secondary,
            )
            PlayerPanelActionRow(
                label = "应用并重新取流",
                description = "保留当前位置重新加载视频源",
                icon = BiliIcons.Refresh,
                onClick = {
                    viewModel.retryPlayback()
                    onClose()
                },
            )
        }

        PlayerPanelExpandableSection(
            title = "空降助手",
            summary = "自动跳过片头、片尾、赞助与推广片段",
            expanded = skipExpanded,
            onToggle = { skipExpanded = !skipExpanded },
        ) {
            PlayerPanelSwitchRow(
                label = "自动跳过",
                checked = preferences.autoSkip,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(autoSkip = enabled) }
                },
            )
            PlayerPanelSwitchRow(
                label = "跳过提示",
                checked = preferences.skipNotify,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(skipNotify = enabled) }
                },
                description = "跳转前显示可撤销的提示",
            )
            val categories = listOf(
                "intro" to "片头",
                "outro" to "片尾",
                "sponsor" to "赞助",
                "selfpromo" to "推广",
                "interaction" to "互动",
                "music_offtopic" to "非音乐",
            )
            Text("跳过类型", style = TextStyles.bodyCompact, color = palette.ink)
            PlayerPanelChoiceGrid(
                options = categories.map { (key, label) ->
                    PlayerPanelTextOption(label, selected = key in preferences.skipCategories)
                },
                columns = 3,
                onSelect = { index ->
                    val key = categories[index].first
                    viewModel.updatePlaybackPreferences { current ->
                        val next = if (key in current.skipCategories) {
                            current.skipCategories - key
                        } else {
                            current.skipCategories + key
                        }
                        current.copy(skipCategories = next)
                    }
                },
            )
            if (state.skipSegments.isNotEmpty()) {
                Text(
                    text = "当前已识别 ${state.skipSegments.size} 个片段",
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Text(
                text = "SponsorBlock 用户 ID（可选）",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelTextField(
                    value = sponsorBlockIdDraft,
                    onValueChange = { sponsorBlockIdDraft = it.take(64) },
                    placeholder = "输入 ID 后保存",
                    contentDescription = "SponsorBlock 用户 ID",
                    modifier = Modifier.weight(1f),
                )
                PlayerPanelTextButton(
                    text = "保存",
                    onClick = {
                        viewModel.updatePlaybackPreferences {
                            it.copy(
                                sponsorBlockUserId = sponsorBlockIdDraft
                                    .trim()
                                    .takeIf(String::isNotEmpty),
                            )
                        }
                    },
                )
            }
        }

        PlayerPanelExpandableSection(
            title = "播放信息",
            summary = "分辨率、编码、缓冲、播放源与当前进度",
            expanded = infoExpanded,
            onToggle = { infoExpanded = !infoExpanded },
        ) {
            PlayerPlaybackInfo(state = state)
        }
    }

    if (panel == PlayerPanel.Captions) {
        PlayerPanelExpandableSection(
            title = "弹幕列表",
            summary = danmakuSummary,
            expanded = danmakuExpanded,
            onToggle = { danmakuExpanded = !danmakuExpanded },
        ) {
            when {
                state.danmakuError != null -> PlayerPanelEmptyState(state.danmakuError)
                state.danmaku.isEmpty() && state.danmakuLoading -> PlayerPanelEmptyState("正在加载弹幕…")
                state.danmaku.isEmpty() -> PlayerPanelEmptyState("当前视频没有弹幕")
                else -> {
                    val shown = state.danmaku.take(80)
                    shown.forEach { item ->
                        PlayerPanelDanmakuRow(item) {
                            viewModel.seekToAndPlay(item.progressMs)
                            onClose()
                        }
                    }
                    if (state.danmaku.size > shown.size) {
                        Text(
                            text = "仅显示前 ${shown.size} 条，共 ${state.danmaku.size} 条",
                            style = TextStyles.footnote,
                            color = palette.secondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerPanelPageButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surface)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) palette.ink else palette.secondary.copy(alpha = 0.36f),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = TextStyles.label,
            color = if (enabled) palette.ink else palette.secondary.copy(alpha = 0.36f),
        )
    }
}

@Composable
private fun PlayerQuickActionsGroup(
    title: String,
    actions: List<PlayerQuickAction>,
) {
    val palette = playerPanelPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
            color = palette.ink,
        )
        PlayerSettingsGroupCard {
            actions.forEach { item ->
                SettingEntry(item.label, if (item.selected) "进行中" else "", item.icon, item.onClick)
            }
        }
    }
}

@Composable
private fun PlayerPlaybackInfo(state: VideoDetailUiState) {
    val context = LocalContext.current
    val palette = playerPanelPalette()
    val snapshot = state.playback
    val playable = state.currentPlayable
    val videoTrack = playable?.videoTracks.orEmpty().firstOrNull { it.stableId == snapshot.videoTrackId }
        ?: playable?.videoTracks?.firstOrNull()
    val audioTrack = playable?.audioTracks.orEmpty().firstOrNull { it.stableId == snapshot.audioTrackId }
        ?: playable?.audioTracks?.firstOrNull()
    val resolution = videoTrack?.let { track ->
        val width = track.width ?: 0
        val height = track.height ?: 0
        if (width > 0 && height > 0) "${width} × ${height}" else "未知"
    } ?: "未知"
    val videoDescription = videoTrack?.let { track ->
        listOfNotNull(
            track.codec.name.uppercase(),
            track.frameRate?.takeIf { it > 0f }?.let { "${it.roundToInt()} fps" },
        ).joinToString(" · ")
    } ?: "未知"
    val audioDescription = audioTrack?.let { track ->
        listOfNotNull(
            track.codec.name.uppercase(),
            track.channels?.takeIf { it > 0 }?.let { "${it}ch" },
            track.sampleRate?.takeIf { it > 0 }?.let { "${it}Hz" },
            audioQualityLabel(track.qualityId),
        ).joinToString(" · ")
    } ?: "未检测到独立音轨"
    val playbackStatus = when (snapshot.state) {
        PlaybackState.Idle -> "空闲"
        PlaybackState.Opening -> "正在准备"
        PlaybackState.Ready -> "已就绪"
        PlaybackState.Playing -> "播放中"
        PlaybackState.Paused -> "已暂停"
        PlaybackState.Ended -> "已结束"
        PlaybackState.Error -> "播放错误"
        PlaybackState.Released -> "已释放"
    }
    val rows = listOf(
        "播放状态" to playbackStatus,
        "分辨率" to resolution,
        "视频编码" to videoDescription,
        "音频轨道" to audioDescription,
        "当前进度" to "${formatPanelTime(snapshot.positionMs)} / ${formatPanelTime(snapshot.durationMs)}",
        "已缓冲至" to formatPanelTime(snapshot.bufferedPositionMs),
        "播放倍速" to "${formatPanelSpeed(state.playbackSpeed)}x",
        "内容 ID" to listOfNotNull(
            playable?.contentId ?: snapshot.contentId,
            (playable?.cid ?: snapshot.cid)?.let { "cid $it" },
        ).joinToString(" · ").ifBlank { "未知" },
        "播放源" to (playable?.sourceKind?.name ?: "未知"),
        "错误信息" to (state.playbackError ?: snapshot.error?.message.orEmpty()).ifBlank { "无" },
    )
    rows.forEach { (label, value) ->
        PlayerPanelInfoRow(label = label, value = value)
    }
    PlayerPanelTextButton(
        text = "复制播放信息",
        onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(
                ClipData.newPlainText(
                    "播放信息",
                    rows.joinToString(separator = "\n") { (label, value) -> "$label: $value" },
                ),
            )
        },
    )
}

@Composable
private fun PlayerPanelDanmakuRow(
    item: dev.biliglass.data.danmaku.DanmakuItem,
    onClick: () -> Unit,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = formatPanelTime(item.progressMs),
            style = TextStyles.footnote,
            color = palette.accent,
            modifier = Modifier.width(48.dp),
        )
        Text(
            text = item.content,
            style = TextStyles.caption,
            color = palette.ink,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val badge = buildList {
            if (item.duplicateCount > 1) add("×${item.duplicateCount}")
            if (item.mode == 5) add("顶")
            if (item.mode == 4) add("底")
        }.joinToString(" ")
        if (badge.isNotEmpty()) {
            Text(
                text = badge,
                style = TextStyles.footnote,
                color = palette.secondary,
            )
        }
    }
}

private tailrec fun Context.playerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.playerActivity()
    else -> null
}

@Composable
private fun PlayerSpeedPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onClose: () -> Unit,
    columns: Int,
) {
    val palette = playerPanelPalette()
    val standardSpeeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
    val speeds = if (standardSpeeds.any { abs(state.playbackSpeed - it) < 0.01f }) {
        standardSpeeds
    } else {
        (standardSpeeds + state.playbackSpeed).sorted()
    }
    PlayerSettingsSection(
        title = "预设倍速",
        description = "当前 ${formatPanelSpeed(state.playbackSpeed)}x" +
            if (state.temporarySpeedActive) " · 长按加速中" else "",
    ) {
        PlayerPanelChoiceGrid(
            options = speeds.map { speed ->
                PlayerPanelTextOption(
                    label = "${formatPanelSpeed(speed)}x",
                    selected = abs(state.playbackSpeed - speed) < 0.01f,
                )
            },
            columns = columns,
            onSelect = { index ->
                viewModel.setSpeed(speeds[index])
                onClose()
            },
        )
    }
    PlayerPanelDivider()
    val dynamicLongPress = state.playbackPreferences.doubleLongPressSpeed
    PlayerSettingsSection(
        title = "长按加速",
        description = "按住画面时临时切换倍速，松手恢复当前倍速",
    ) {
        PlayerPanelSwitchRow(
            label = "动态长按倍速",
            checked = dynamicLongPress,
            onCheckedChange = { enabled ->
                viewModel.updatePlaybackPreferences { it.copy(doubleLongPressSpeed = enabled) }
            },
            description = "跟随当前倍速，长按时临时翻倍",
        )
        if (dynamicLongPress) {
            Text(
                text = "长按时将按当前倍速翻倍，最高 4x。",
                style = TextStyles.footnote,
                color = palette.secondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            val presets = listOf(1.5f, 2f, 2.5f, 3f, 4f)
            val choices = if (presets.any { abs(state.playbackPreferences.longPressSpeed - it) < 0.01f }) {
                presets
            } else {
                (presets + state.playbackPreferences.longPressSpeed).sorted()
            }
            Text(
                text = "固定长按倍速",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 2.dp),
            )
            PlayerPanelChoiceGrid(
                options = choices.map { speed ->
                    PlayerPanelTextOption(
                        label = "${formatPanelSpeed(speed)}x",
                        selected = abs(state.playbackPreferences.longPressSpeed - speed) < 0.01f,
                    )
                },
                columns = 3,
                onSelect = { index ->
                    viewModel.updatePlaybackPreferences {
                        it.copy(longPressSpeed = choices[index])
                    }
                },
            )
        }
    }
}

@Composable
private fun PlayerQualityPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
) {
    PlayerSettingsSection(
        title = "清晰度",
        description = "自动模式会根据网络状况调整清晰度",
    ) {
        val options = PlaybackOptionPolicy.qualityOptions(
            playable = state.currentPlayable,
            selected = state.playbackPreferences.quality,
        )
        options.forEach { option ->
            val selected = state.playbackPreferences.quality == option.key
            PlayerPanelOptionRow(
                label = option.label,
                description = if (option.available) null else option.reason ?: "当前视频未提供该清晰度",
                selected = selected,
                enabled = option.available,
                onClick = { viewModel.setQuality(option.key) },
            )
        }
        PlaybackOptionPolicy.unavailableSelectedReason(
            options,
            state.playbackPreferences.quality,
        )?.let { reason ->
            PlayerPanelEmptyState("当前画质不可用：$reason")
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "视频编码",
        description = "设备支持：" + viewModel.engine.capabilities.videoCodecs
            .joinToString(" / ") { it.name.uppercase() } + "。切换编码可能需要重新加载。",
    ) {
        val options = PlaybackOptionPolicy.codecOptions(
            playable = state.currentPlayable,
            selected = state.playbackPreferences.codec,
            capabilities = viewModel.engine.capabilities,
        )
        options.forEach { option ->
            val selected = state.playbackPreferences.codec == option.key
            PlayerPanelOptionRow(
                label = option.label,
                description = if (option.available) null else option.reason ?: "当前设备不支持该编码",
                selected = selected,
                enabled = option.available,
                onClick = { viewModel.setCodec(option.key) },
            )
        }
        PlaybackOptionPolicy.unavailableSelectedReason(
            options,
            state.playbackPreferences.codec,
        )?.let { reason ->
            PlayerPanelEmptyState("当前编码不可用：$reason")
        }
    }
}

@Composable
private fun PlayerAudioPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onClose: () -> Unit,
) {
    val tracks = state.currentPlayable?.audioTracks.orEmpty()
        .distinctBy { it.qualityId to it.codec.name }
    PlayerSettingsSection(
        title = "音质与音轨",
        description = "选择会自动切换轨道；缺失目标音质时重新取流",
    ) {
        PlayerPanelOptionRow(
            label = "自动",
            description = "按网络和设备策略选择合适音轨",
            selected = state.playbackPreferences.audioQualityId == null,
            onClick = {
                viewModel.setAudioQuality(null)
                onClose()
            },
        )
        tracks.forEach { track ->
            val bitrate = track.bandwidth.takeIf { it > 0L }?.let { " · ${it / 1000} kbps" }.orEmpty()
            val channels = track.channels?.takeIf { it > 0 }?.let { " · ${it}ch" }.orEmpty()
            PlayerPanelOptionRow(
                label = audioQualityLabel(track.qualityId),
                description = "${track.codec.name.uppercase()}$bitrate$channels",
                selected = state.playbackPreferences.audioQualityId == track.qualityId,
                onClick = {
                    viewModel.setAudioQuality(track.qualityId)
                    onClose()
                },
            )
        }
        if (tracks.isEmpty()) {
            PlayerPanelEmptyState("当前播放源未提供可选音轨")
        }
    }
}

@Composable
private fun PlayerSubtitlesPanel(
    controller: PlayerOverlayController,
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onSelectPlaybackLanguage: ((String) -> Unit)?,
) {
    val palette = playerPanelPalette()
    val selectedSubtitle = state.selectedSubtitle
    val subtitlesOn = state.subtitleStyle.enabled && selectedSubtitle != null
    val onClose = controller::closePanel

    PlayerSettingsSection(
        title = "字幕轨道",
        description = "选择字幕后立即显示，或关闭字幕",
    ) {
        PlayerPanelOptionRow(
            label = "关闭字幕",
            description = "不显示视频内嵌或在线字幕",
            selected = !subtitlesOn,
            onClick = {
                viewModel.selectSubtitle(null)
                onClose()
            },
        )
        state.subtitleTracks.forEach { track ->
            val selected = selectedSubtitle?.let { current ->
                subtitlesOn &&
                    current.lan == track.lan &&
                    current.url == track.url &&
                    current.localPath == track.localPath
            } == true
            val title = track.lanDoc ?: track.lan.ifBlank { "未命名字幕轨" }
            PlayerPanelOptionRow(
                label = if (track.isAi) "$title（AI）" else title,
                description = if (track.isAi) "AI 生成字幕" else "在线字幕轨",
                selected = selected,
                onClick = {
                    viewModel.selectSubtitle(track)
                    onClose()
                },
            )
        }
        state.subtitleError?.let { error ->
            PlayerPanelEmptyState(error)
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "本地与外挂字幕",
        description = "可导入字幕文件、切换本地轨道或删除已导入字幕",
    ) {
        PlayerPanelActionRow(
            label = "导入字幕文件",
            description = "支持常见 SRT / ASS / VTT 字幕文件",
            icon = PlayerPanelIcons.Download,
            onClick = controller.onPickSubtitle,
        )
        controller.localSubtitles.forEach { track ->
            val selected = selectedSubtitle?.localPath == track.localPath
            val title = track.lanDoc ?: "本地字幕"
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelOptionRow(
                    label = "$title（本地）",
                    description = track.localPath,
                    selected = selected,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        viewModel.selectSubtitle(track)
                        onClose()
                    },
                )
                PlayerPanelIconButton(
                    icon = BiliIcons.Close,
                    contentDescription = "删除本地字幕 $title",
                    onClick = { controller.onDeleteLocalSubtitle(track) },
                )
            }
        }
        controller.subtitleImportMessage?.let { message ->
            Text(
                text = message,
                style = TextStyles.footnote,
                color = palette.secondary,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "原声 / AI 配音",
        description = "切换视频提供的原声或 AI 语言轨",
    ) {
        val choices = PlaybackLanguagePolicy.choices(state.currentPlayable)
        if (choices.isEmpty()) {
            PlayerPanelEmptyState(
                if (state.currentPlayable == null) "正在准备播放" else "当前视频未提供可切换语言轨",
            )
        } else {
            choices.forEach { choice ->
                PlayerPanelOptionRow(
                    label = "${choice.title}${if (choice.isAi) "（AI）" else ""}",
                    description = if (choice.current) "当前语言轨" else "点击切换语言轨",
                    selected = choice.current,
                    enabled = onSelectPlaybackLanguage != null,
                    onClick = { onSelectPlaybackLanguage?.invoke(choice.lang) },
                )
            }
            if (onSelectPlaybackLanguage == null) {
                PlayerPanelEmptyState("当前播放器暂不支持切换语言轨")
            }
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "翻译叠加",
        description = "将字幕翻译为目标语言并与原字幕同时显示",
    ) {
        val languages = state.currentPlayable?.languages.orEmpty()
        when {
            languages.isEmpty() || state.translationAvailable == false ->
                PlayerPanelEmptyState("当前视频暂不支持翻译")
            else -> {
                val choices = languages.distinctBy { it.lang }
                PlayerPanelChoiceGrid(
                    options = choices.map { language ->
                        PlayerPanelTextOption(
                            label = language.title?.takeIf(String::isNotBlank) ?: language.lang,
                            selected = state.subtitleStyle.showTranslation &&
                                state.subtitleStyle.translationTargetLanguage == language.lang,
                        )
                    },
                    columns = 3,
                    onSelect = { index -> viewModel.toggleTranslation(choices[index].lang) },
                )
                if (state.translationAvailable == null) {
                    Text(
                        text = "正在检查翻译能力…",
                        style = TextStyles.footnote,
                        color = palette.secondary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                state.translationStatus?.let { status ->
                    Text(
                        text = status,
                        style = TextStyles.footnote,
                        color = palette.secondary,
                    )
                }
            }
        }
    }
    PlayerPanelDivider()
    SubtitleExportSection(
        cues = state.subtitleCues,
        translatedCues = state.translatedCues,
        title = state.detail?.title,
        language = selectedSubtitle?.lanDoc?.takeIf(String::isNotBlank) ?: selectedSubtitle?.lan,
        includeTranslationsDefault = state.subtitleStyle.showTranslation,
    )
    PlayerPanelDivider()
    PlayerPanelActionRow(
        label = "字幕外观与位置",
        description = "字号、字重、描边、颜色、边距与拖动位置",
        icon = PlayerPanelIcons.TextStyle,
        onClick = {
            controller.showSubtitleStyle = true
            onClose()
        },
    )
}

@Composable
private fun PlayerEffectsPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
) {
    val current = (state.playbackPreferences.volumeBoost * 100).roundToInt()
    var percent by remember(current) { mutableStateOf(current) }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        PlayerPanelSliderRow(
            label = "音量增益（100%–300%）",
            valueText = "$percent%",
            value = percent.toFloat(),
            range = 100f..300f,
            steps = 39,
            onValueChange = { percent = it.roundToInt() },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PlayerPanelTextButton("重置为 100%", { percent = 100 }, enabled = percent != 100)
            PlayerPanelTextButton("确定", {
                val gain = percent / 100f
                viewModel.updatePlaybackPreferences { it.copy(volumeBoost = gain) }
            }, enabled = current != percent)
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "响度均衡",
        description = "与播放器音量叠加，自动限制峰值",
    ) {
        val modes = AudioNormalizationMode.entries
        modes.forEach { mode ->
            val selected = state.playbackPreferences.audioNormalization == mode
            PlayerPanelOptionRow(
                label = mode.displayName(),
                description = mode.description(),
                selected = selected,
                onClick = {
                    viewModel.updatePlaybackPreferences { it.copy(audioNormalization = mode) }
                },
            )
        }
    }
}

@Composable
private fun PlayerTimerPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onClose: () -> Unit,
) {
    val palette = playerPanelPalette()
    var customMinutes by remember(state.sleepTimerMinutes) {
        mutableStateOf((state.sleepTimerMinutes ?: 30).toString())
    }
    val parsedCustom = customMinutes.toIntOrNull()?.takeIf { it in 1..1440 }
    PlayerSettingsSection(
        title = "预设时长",
        description = "倒计时结束后暂停播放",
    ) {
        val presets = listOf(15, 30, 45, 60, 90, 120)
        PlayerPanelChoiceGrid(
            options = presets.map { minutes ->
                PlayerPanelTextOption(
                    label = "$minutes 分钟",
                    selected = state.sleepTimerMinutes == minutes,
                )
            },
            columns = 3,
            onSelect = { index ->
                viewModel.setSleepTimer(presets[index])
                onClose()
            },
        )
        state.sleepRemainingMs?.let { remaining ->
            Text(
                text = "剩余 ${formatPanelTime(remaining)}",
                style = TextStyles.bodyCompact,
                color = palette.accent,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    PlayerPanelDivider()
    PlayerSettingsSection(
        title = "自定义时长",
        description = "输入 1–1440 分钟，应用后立即开始倒计时",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerPanelTextField(
                value = customMinutes,
                onValueChange = { raw ->
                    customMinutes = raw.filter(Char::isDigit).take(4)
                },
                placeholder = "分钟数",
                contentDescription = "自定义定时分钟数",
                modifier = Modifier.weight(1f),
            )
            PlayerPanelTextButton(
                text = "应用",
                enabled = parsedCustom != null,
                onClick = {
                    parsedCustom?.let { minutes ->
                        viewModel.setSleepTimer(minutes)
                        onClose()
                    }
                },
            )
        }
        if (customMinutes.isNotEmpty() && parsedCustom == null) {
            PlayerPanelEmptyState("请输入 1 到 1440 之间的分钟数")
        }
    }
    PlayerPanelDivider()
    PlayerPanelOptionRow(
        label = "取消定时关闭",
        description = if (state.sleepTimerMinutes == null) "当前未启用定时关闭" else "结束当前倒计时",
        selected = false,
        enabled = state.sleepTimerMinutes != null,
        onClick = {
            viewModel.setSleepTimer(null)
            onClose()
        },
    )
}

@Composable
private fun PlayerLoopPanel(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
    onClose: () -> Unit,
) {
    PlayerSettingsSection(
        title = "播放顺序",
        description = "选择本集播放结束后的操作",
    ) {
        val prefs = state.playbackPreferences
        val selected = PlaybackOrder.resolve(state.repeatMode, prefs.autoPlayNext, prefs.autoPlayRelated)
        PlaybackOrder.entries.forEach { order ->
            PlayerPanelOptionRow(
                label = order.label,
                description = order.hint,
                selected = selected == order,
                onClick = {
                    viewModel.setPlaybackOrder(order)
                    onClose()
                },
            )
        }
    }
}

private fun AudioNormalizationMode.displayName(): String = when (this) {
    AudioNormalizationMode.Off -> "关闭响度处理"
    AudioNormalizationMode.Dynamic -> "动态归一"
    AudioNormalizationMode.Loudness -> "响度归一"
    AudioNormalizationMode.Custom -> "自定义响度"
}

private fun AudioNormalizationMode.description(): String = when (this) {
    AudioNormalizationMode.Off -> "不改变原始动态范围，仅保留音量增强"
    AudioNormalizationMode.Dynamic -> "较快拉平忽大忽小的声音"
    AudioNormalizationMode.Loudness -> "更平滑地贴近目标响度，适合夜间观看"
    AudioNormalizationMode.Custom -> "使用自定义增益处理链"
}

private fun audioQualityLabel(qualityId: Int?): String = when (qualityId) {
    30251 -> "Hi-Res 无损"
    30250, 30255 -> "杜比全景声"
    30280 -> "高音质"
    30232 -> "标准音质"
    30216 -> "流畅音质"
    else -> "扩展音轨"
}

private fun formatPanelSpeed(speed: Float): String =
    if (abs(speed - speed.roundToInt()) < 0.01f) {
        "${speed.roundToInt()}"
    } else {
        "%.2f".format(speed).trimEnd('0').trimEnd('.')
    }

private fun formatPanelTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

@Composable
internal fun SettingEntry(label: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    val palette = playerPanelPalette()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = palette.ink)
        Text(label, color = palette.ink, style = TextStyles.bodyCompact, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) {
            Text(value, color = palette.secondary, style = TextStyles.caption, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 124.dp))
        }
        Icon(BiliIcons.ChevronRight, null, Modifier.size(16.dp), tint = palette.secondary)
    }
}

@Composable
private fun TimelineSettings(state: VideoDetailUiState, viewModel: VideoDetailViewModel) {
    val palette = playerPanelPalette()
    val prefs = state.playbackPreferences
    val duration = state.timelineDurationMs
    val chapters = rememberChapterMarks(state)
    val heatReady = remember(state.heat, duration) { state.heat.visible(duration).size > 1 }
    val offline = state.currentPlayable?.localManifestId != null
    val chapterFailure = state.extrasError != null || state.extras.chapterRequestFailed
    val chapterStatus = when {
        !prefs.showChapterBar -> "已关闭"
        duration <= 0 -> "等待视频时长"
        chapters.isNotEmpty() -> "共 ${chapters.size} 个章节，点击分段跳转"
        offline -> "下载文件中没有章节"
        viewModel.isPgcMode -> "本集未提供分段信息"
        state.extrasLoading -> "正在加载章节"
        chapterFailure -> "章节加载失败"
        else -> "当前分 P 暂无章节"
    }
    val heatStatus = when {
        !state.showHeat -> "已关闭"
        duration <= 0 -> "等待视频时长"
        heatReady -> "显示弹幕热度曲线"
        offline -> "下载文件中没有热度数据"
        state.heatLoading -> "正在加载弹幕热度"
        else -> "未获取到有效热度数据"
    }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.surface)
        .padding(horizontal = 4.dp, vertical = 3.dp)) {
        PlayerPanelSwitchRow("高能进度条", state.showHeat, { viewModel.toggleHeat() }, heatStatus)
        PlayerPanelDivider(Modifier.padding(horizontal = 10.dp))
        PlayerPanelSwitchRow("章节进度条", prefs.showChapterBar, { value ->
            viewModel.updatePlaybackPreferences { it.copy(showChapterBar = value) }
        }, chapterStatus)
        val retryHeat = state.showHeat && !heatReady && !state.heatLoading
        val retryChapters = !viewModel.isPgcMode && prefs.showChapterBar && chapters.isEmpty() && !state.extrasLoading
        if (!offline && duration > 0 && (retryHeat || retryChapters)) {
            PlayerPanelTextButton("重新加载进度条", {
                if (retryHeat) viewModel.retryHeat()
                if (retryChapters) viewModel.retryExtras()
            }, Modifier.fillMaxWidth())
        }
    }
    val choices = ProgressVisibilityChoices + HiddenProgress
    val current = progressVisibilityChoice(prefs)
    PlayerSettingsSection("收起控件后") {
        PlayerSettingsGroupCard {
            choices.forEach { choice ->
                PlayerPanelOptionRow(choice.label, choice == current, {
                    viewModel.updatePlaybackPreferences { it.withProgressVisibility(choice) }
                })
            }
        }
    }
}
