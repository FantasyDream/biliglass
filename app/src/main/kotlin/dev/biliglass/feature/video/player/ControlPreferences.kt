package dev.biliglass.feature.video.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel

private val SlidePresets = listOf(25, 50, 90, 100)

internal data class ProgressVisibilityChoice(
    val value: String,
    val label: String,
)

internal val ProgressVisibilityChoices = listOf(
    ProgressVisibilityChoice("always", "始终显示"),
    ProgressVisibilityChoice("fullscreen", "仅全屏"),
    ProgressVisibilityChoice("inline", "仅小窗"),
)

internal val HiddenProgress = ProgressVisibilityChoice("off", "始终隐藏")

internal fun progressVisibilityChoice(preferences: PlaybackPreferences): ProgressVisibilityChoice {
    if (!preferences.persistentProgress) return HiddenProgress
    return ProgressVisibilityChoices.firstOrNull { it.value == preferences.progressVisibility }
        ?: ProgressVisibilityChoices.first()
}

internal fun PlaybackPreferences.withProgressVisibility(
    choice: ProgressVisibilityChoice,
): PlaybackPreferences {
    if (choice == HiddenProgress) return copy(persistentProgress = false)
    val visibleChoice = ProgressVisibilityChoices.firstOrNull { it.value == choice.value }
        ?: ProgressVisibilityChoices.first()
    return copy(persistentProgress = true, progressVisibility = visibleChoice.value)
}

/**
 * Gesture and player-control preferences for an already scrollable settings panel.
 * The outer panel owns scrolling and page padding; this content only supplies grouped controls.
 */
@Composable
internal fun ControlPreferences(
    state: VideoDetailUiState,
    viewModel: VideoDetailViewModel,
) {
    val preferences = state.playbackPreferences
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PlayerSettingsSection(
            title = "点按与长按",
            description = "控制双击跳转与长按加速的触发方式",
        ) {
            PlayerPanelSwitchRow(
                label = "滑动与双击跳转",
                description = "启用水平滑动和双击区域动作，关闭后双击改为播放/暂停",
                checked = preferences.gestureSeek,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(gestureSeek = enabled) }
                },
            )
            val doubleTapActive = preferences.gestureSeek && preferences.doubleTapSeek
            PlayerPanelSwitchRow(
                label = "双击快进/快退",
                description = "左侧双击快退、右侧双击快进",
                checked = doubleTapActive,
                enabled = preferences.gestureSeek,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(doubleTapSeek = enabled) }
                },
            )
            IntChoiceRow(
                title = "双击跳转时长",
                description = "每次双击快进或快退的距离",
                presets = listOf(5, 10, 15),
                selected = preferences.seekStepSeconds,
                suffix = "秒",
                enabled = doubleTapActive,
                onSelect = { seconds ->
                    viewModel.updatePlaybackPreferences { it.copy(seekStepSeconds = seconds) }
                },
            )
            IntChoiceRow(
                title = "长按触发时长",
                description = "按住画面多久后进入临时加速",
                presets = listOf(250, 350, 450, 600, 800),
                selected = preferences.longPressDelayMs,
                suffix = "毫秒",
                onSelect = { delay ->
                    viewModel.updatePlaybackPreferences { it.copy(longPressDelayMs = delay) }
                },
            )
        }

        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "滑动手势",
            description = "横向调整进度，左右两侧竖向调节亮度与音量",
        ) {
            PlayerPanelSwitchRow(
                label = "滑动使用视频比例",
                description = "关闭时按固定秒数跳转",
                checked = preferences.relativeSlide,
                enabled = preferences.gestureSeek,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(relativeSlide = enabled) }
                },
            )
            val relative = preferences.relativeSlide
            IntChoiceRow(
                title = if (relative) "滑动跳转比例" else "滑动跳转时长",
                description = "从播放器一端滑到另一端",
                presets = SlidePresets,
                selected = if (relative) preferences.slidePercent else preferences.slideSeconds,
                suffix = if (relative) "%" else "秒",
                enabled = preferences.gestureSeek,
                onSelect = { value ->
                    viewModel.updatePlaybackPreferences { current ->
                        if (relative) {
                            current.copy(slidePercent = value)
                        } else {
                            current.copy(slideSeconds = value)
                        }
                    }
                },
            )
            PlayerPanelSwitchRow(
                label = "左侧滑动调节亮度",
                description = "在画面左半区上下滑动调整屏幕亮度",
                checked = preferences.gestureBrightness,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(gestureBrightness = enabled) }
                },
            )
            PlayerPanelSwitchRow(
                label = "右侧滑动调节音量",
                description = "在画面右半区上下滑动调整媒体音量",
                checked = preferences.gestureVolume,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(gestureVolume = enabled) }
                },
            )
            PlayerPanelSwitchRow(
                label = "反转全屏滑动方向",
                description = "默认向上进入全屏、向下退出；开启后方向反转",
                checked = preferences.gestureReverse,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(gestureReverse = enabled) }
                },
            )
            PlayerPanelSwitchRow(
                label = "双指缩放画面",
                description = "双指缩放视频显示大小",
                checked = preferences.pinchZoom,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(pinchZoom = enabled) }
                },
            )
        }

        PlayerPanelDivider()

        PlayerSettingsSection(
            title = "进度与控件",
            description = "进度条、跳转预览与其他播放器信息",
        ) {
            PlayerPanelSwitchRow(
                label = "跳转预览缩略图",
                description = "滑动跳转时显示画面预览",
                checked = preferences.showSeekPreview,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(showSeekPreview = enabled) }
                },
            )
            BottomControlsEditor(state, viewModel)
            IntChoiceRow(
                title = "控件自动隐藏",
                description = "无操作后自动收起播放控件",
                presets = listOf(3, 5, 10, 30),
                selected = preferences.controlsTimeoutSeconds,
                suffix = "秒",
                onSelect = { seconds ->
                    viewModel.updatePlaybackPreferences { it.copy(controlsTimeoutSeconds = seconds) }
                },
            )
            PlayerPanelSwitchRow(
                label = "播放器时钟",
                description = "在播放器内显示当前时间",
                checked = preferences.showPlayerClock,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(showPlayerClock = enabled) }
                },
            )
            PlayerPanelSwitchRow(
                label = "显示电池电量",
                description = "在播放器状态区域显示设备电量",
                checked = preferences.showBatteryLevel,
                onCheckedChange = { enabled ->
                    viewModel.updatePlaybackPreferences { it.copy(showBatteryLevel = enabled) }
                },
            )
        }
    }
}

@Composable
private fun IntChoiceRow(
    title: String,
    description: String,
    presets: List<Int>,
    selected: Int,
    suffix: String,
    onSelect: (Int) -> Unit,
    enabled: Boolean = true,
) {
    val palette = playerPanelPalette()
    val values = if (selected in presets) presets else (presets + selected).sorted()
    val options = values.map { value ->
        PlayerPanelTextOption(
            label = "${value}${suffix}",
            selected = enabled && value == selected,
            enabled = enabled,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.bodyCompact,
            color = if (enabled) palette.ink else palette.secondary.copy(alpha = 0.5f),
        )
        Text(
            text = description,
            style = TextStyles.footnote,
            color = palette.secondary,
        )
        PlayerPanelChoiceGrid(
            options = options,
            columns = values.size.coerceIn(1, 4),
            onSelect = { index -> if (enabled) onSelect(values[index]) },
        )
    }
}
