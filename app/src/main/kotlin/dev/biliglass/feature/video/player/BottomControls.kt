package dev.biliglass.feature.video.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.playback.PlaybackState

internal enum class BottomControl(val title: String) {
    Play("播放与暂停"), Time("播放时间"), Skip("上一集与下一集"), Episode("选集"),
    Danmaku("弹幕"), Trend("高能进度条"), Chapters("章节"), Fit("画面比例"),
    Subtitle("字幕"), Translate("字幕翻译"), Resolution("超分辨率"), Capture("截帧"),
    Quality("画质"), Speed("倍速"), Rotate("屏幕方向"), Fullscreen("全屏"),
}

internal fun bottomControls(saved: List<String>, wide: Boolean): List<BottomControl> {
    val custom = saved.distinct().mapNotNull { key -> BottomControl.entries.find { it.name == key } }
    if (custom.isNotEmpty()) return custom
    return buildList {
            if (wide) add(BottomControl.Play)
            add(BottomControl.Time)
            add(BottomControl.Danmaku)
            add(BottomControl.Trend)
            add(BottomControl.Chapters)
            if (wide) {
                add(BottomControl.Episode)
                add(BottomControl.Fit)
                add(BottomControl.Subtitle)
                add(BottomControl.Capture)
            }
            add(BottomControl.Quality)
            add(BottomControl.Speed)
            if (wide) add(BottomControl.Rotate)
            add(BottomControl.Fullscreen)
    }
}

@Composable
internal fun BottomControlsEditor(state: VideoDetailUiState, vm: VideoDetailViewModel) {
    var editing by remember { mutableStateOf(false) }
    val prefs = state.playbackPreferences
    PlayerPanelActionRow("底栏布局", { editing = true },
        trailingText = if (prefs.bottomControls.isEmpty()) "自动" else "自定义")
    if (!editing) return
    var draft by remember { mutableStateOf(bottomControls(prefs.bottomControls, state.isFullscreen)) }
    PlayerSettingsDialog("底栏布局", { editing = false }, subtitle = "按显示顺序排列，空间不足时可横向滑动",
        actions = {
            GlassButton(
                text = "恢复自动",
                prominent = false,
                onClick = {
                    vm.updatePlaybackPreferences { it.copy(bottomControls = emptyList()) }
                    editing = false
                },
            )
            Spacer(Modifier.weight(1f))
            GlassButton(
                text = "保存",
                enabled = draft.isNotEmpty(),
                prominent = true,
                onClick = {
                    vm.updatePlaybackPreferences { it.copy(bottomControls = draft.map { item -> item.name }) }
                    editing = false
                },
            )
        }) {
        (draft + BottomControl.entries.filterNot { it in draft }).forEach { item ->
            key(item) {
                val index = draft.indexOf(item)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        PlayerPanelSwitchRow(item.title, index >= 0, { enabled ->
                            draft = if (enabled) draft + item else draft - item
                        })
                    }
                    if (index >= 0) {
                        fun move(step: Int) {
                            draft = draft.toMutableList().apply { add(index + step, removeAt(index)) }
                        }
                        PlayerPanelTextButton("↑", { move(-1) },
                            Modifier.semantics { contentDescription = "上移" + item.title }, enabled = index > 0)
                        PlayerPanelTextButton("↓", { move(1) },
                            Modifier.semantics { contentDescription = "下移" + item.title }, enabled = index < draft.lastIndex)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BottomTransport(
    state: VideoDetailUiState,
    vm: VideoDetailViewModel,
    overlay: PlayerOverlayController,
    position: Long,
    hasChapters: Boolean,
    openTimeline: (String) -> Unit,
    toggleFullscreen: () -> Unit,
    rotateScreen: () -> Unit,
    rotateVideo: (Int) -> Unit,
) {
    val context = LocalContext.current
    val prefs = state.playbackPreferences
    val duration = state.timelineDurationMs
    val playing = state.playback.isPlaying || state.playback.state == PlaybackState.Playing
    val pages = if (state.externalQueueActive) state.queueItems.size else state.detail?.pages.orEmpty().size
    var editingFit by remember { mutableStateOf(false) }
    if (editingFit) {
        ProvidePlayerPanelDarkTheme(state.isFullscreen) {
            PlayerSettingsDialog("画面比例", { editingFit = false }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    PlayerPanelTextButton("向左旋转", { rotateVideo(-90) })
                    PlayerPanelTextButton("复位", { rotateVideo(0) })
                    PlayerPanelTextButton("向右旋转", { rotateVideo(90) })
                }
                VideoAspectRatioMode.entries.forEach { mode ->
                    PlayerPanelOptionRow(mode.label, prefs.videoAspectRatio == mode.stableKey, {
                        vm.updatePlaybackPreferences { it.copy(videoAspectRatio = mode.stableKey) }
                        editingFit = false
                    })
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = state.isFullscreen && maxWidth >= 600.dp
        val tiny = maxWidth < 365.dp
        val custom = prefs.bottomControls.isNotEmpty()
        val items = remember(prefs.bottomControls, wide) { bottomControls(prefs.bottomControls, wide) }
        val width = maxWidth
        Row(Modifier.fillMaxWidth().height(38.dp).horizontalScroll(rememberScrollState()).widthIn(min = width),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            items.forEach { item ->
                key(item) {
                    when (item) {
                        BottomControl.Play -> TransportAction(if (playing) "暂停" else "播放",
                            if (playing) BiliIcons.Pause else BiliIcons.PlayArrow, onClick = vm::togglePlay)
                        BottomControl.Time -> Row(Modifier.height(44.dp).clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { openTimeline("时间轴") }
                            .semantics { contentDescription = "播放导航，跳转时间与区间" }
                            .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(formatTime(position), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (duration > 0 && width >= 320.dp) Text(" / " + formatTime(duration), color = Color.White.copy(.78f), fontSize = 12.sp)
                        }
                        BottomControl.Skip -> if (pages > 1) {
                            TransportAction("上一集", TransportGlyph.previous, onClick = vm::previousPage)
                            TransportAction("下一集", TransportGlyph.next, onClick = vm::nextPage)
                        }
                        BottomControl.Episode -> if (pages > 1) TransportAction("选集", text = "选集") { openTimeline("选集") }
                        BottomControl.Danmaku -> {
                            TransportAction(if (state.danmakuEnabled) "关闭弹幕" else "打开弹幕", BiliIcons.Danmaku,
                                active = state.danmakuEnabled, onLongClick = { overlay.showDanmakuSettings = true }) {
                                vm.setDanmakuEnabled(!state.danmakuEnabled)
                            }
                            if (wide && width >= 750.dp && !custom) {
                                Box(Modifier.width(116.dp).height(34.dp).clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(.16f)).clickable { overlay.openSendDanmaku(state, vm) }
                                    .padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                                    Text("发条弹幕", color = Color.White.copy(.84f), fontSize = 13.sp)
                                }
                            }
                        }
                        BottomControl.Trend -> if ((!tiny || custom) && (state.heat.samples.isNotEmpty() || !state.showHeat)) {
                            TransportAction("高能进度条", TransportGlyph.trend, active = state.showHeat,
                                modifier = Modifier.testTag("player_heat_toggle"), onClick = vm::toggleHeat)
                        }
                        BottomControl.Chapters -> if (hasChapters) {
                            TransportAction("章节跳转", TransportGlyph.chapters, active = prefs.showChapterBar,
                                modifier = Modifier.testTag("player_chapter_jump"),
                                onLongClick = { vm.updatePlaybackPreferences { it.copy(showChapterBar = !it.showChapterBar) } }
                            ) { openTimeline("章节") }
                        }
                        BottomControl.Fit -> TransportAction("画面比例", text = "比例") { editingFit = true }
                        BottomControl.Subtitle -> if (state.subtitleTracks.isNotEmpty() || custom) {
                            TransportAction(
                                "字幕",
                                PlayerActionIcons.Subtitles,
                                active = state.selectedSubtitle != null && state.subtitleStyle.enabled,
                            ) {
                                overlay.togglePanel(PlayerPanel.Subtitles)
                            }
                        }
                        BottomControl.Translate -> if (state.translationAvailable == true && state.selectedSubtitle != null) {
                            TransportAction("字幕翻译", text = "翻译", active = state.subtitleStyle.showTranslation) { vm.toggleTranslation() }
                        }
                        BottomControl.Resolution -> if (state.superResolution?.supported == true) {
                            TransportAction("超分辨率", text = "超分", active = state.superResolution.active) {
                                vm.requestSuperResolution(!state.superResolution.active)
                            }
                        }
                        BottomControl.Capture -> TransportAction("截帧", PlayerActionIcons.Camera) { vm.capturePng(context) }
                        BottomControl.Quality -> TransportAction("画质与编码", text = if (tiny) "画质" else currentDefinition(state)) {
                            overlay.togglePanel(PlayerPanel.Quality)
                        }
                        BottomControl.Speed -> TransportAction("倍速", text = formatSpeedLabel(state.playbackSpeed)) {
                            overlay.togglePanel(PlayerPanel.Speed)
                        }
                        BottomControl.Rotate -> if (state.isFullscreen) TransportAction("切换屏幕方向", TransportGlyph.rotate, onClick = rotateScreen)
                        BottomControl.Fullscreen -> TransportAction(if (state.isFullscreen) "退出全屏" else "全屏",
                            if (state.isFullscreen) TransportGlyph.collapse else BiliIcons.Fullscreen, onClick = toggleFullscreen)
                    }
                }
            }
        }
    }
}
