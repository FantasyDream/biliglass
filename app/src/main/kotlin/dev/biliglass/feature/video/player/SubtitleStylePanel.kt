package dev.biliglass.feature.video.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.biliglass.data.playback.SubtitleStyleSettings
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.theme.TextStyles
import kotlin.math.roundToInt

private val SubtitleTextColors = listOf(
    PlayerPanelColorOption(0xFFFFFFFFL, "纯白"),
    PlayerPanelColorOption(0xFF000000L, "黑色"),
    PlayerPanelColorOption(0xFFFFF2CCL, "暖白"),
    PlayerPanelColorOption(0xFFFFE66DL, "明黄"),
    PlayerPanelColorOption(0xFF9BE7FFL, "浅蓝"),
    PlayerPanelColorOption(0xFFB7F5C8L, "浅绿"),
)

private val SubtitleStrokeColors = listOf(
    PlayerPanelColorOption(0xFF000000L, "黑色"),
    PlayerPanelColorOption(0xFF272A31L, "深灰"),
    PlayerPanelColorOption(0xFF14213DL, "深蓝"),
    PlayerPanelColorOption(0xFF3B2415L, "深棕"),
)

@Suppress("UNUSED_PARAMETER")
@Composable
fun SubtitleStylePanel(
    style: SubtitleStyleSettings,
    isFullscreen: Boolean,
    translationAvailable: Boolean?,
    targetLanguages: List<Pair<String, String>> = listOf("zh-CN" to "中文", "en" to "English", "ja" to "日本語"),
    onUpdate: ((SubtitleStyleSettings) -> SubtitleStyleSettings) -> Unit,
    onToggleTranslation: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = playerPanelPalette()
    val defaultStyle = remember { SubtitleStyleSettings() }
    PlayerSettingsDialog(
        title = "字幕设置",
        subtitle = if (isFullscreen) "全屏字号将优先使用全屏配置" else "竖屏字号、边距与拖动位置",
        onDismiss = onDismiss,
        actions = {
            PlayerPanelTextButton(text = "完成", onClick = onDismiss)
        },
    ) {
        PlayerSettingsSection(title = "显示") {
            PlayerPanelSwitchRow(
                label = "显示字幕",
                checked = style.enabled,
                onCheckedChange = { value -> onUpdate { it.copy(enabled = value) } },
                description = "关闭后隐藏当前选中的在线或本地字幕",
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "排版") {
            PlayerPanelSliderRow(
                label = "竖屏字号",
                valueText = "${style.fontSizeSp.roundToInt()} sp",
                value = style.fontSizeSp,
                range = 10f..48f,
                onValueChange = { value -> onUpdate { it.copy(fontSizeSp = value) } },
            )
            PlayerPanelSliderRow(
                label = "全屏字号",
                valueText = "${style.fullscreenFontSizeSp.roundToInt()} sp",
                value = style.fullscreenFontSizeSp,
                range = 10f..64f,
                onValueChange = { value -> onUpdate { it.copy(fullscreenFontSizeSp = value) } },
            )
            PlayerPanelSliderRow(
                label = "字重",
                valueText = style.fontWeight.toString(),
                value = style.fontWeight.toFloat(),
                range = 100f..900f,
                steps = 7,
                onValueChange = { value ->
                    onUpdate { it.copy(fontWeight = (value / 100f).roundToInt() * 100) }
                },
            )
            PlayerPanelSliderRow(
                label = "描边粗细",
                valueText = "%.1f".format(style.strokeWidth),
                value = style.strokeWidth,
                range = 0f..8f,
                steps = 15,
                onValueChange = { value -> onUpdate { it.copy(strokeWidth = value) } },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "颜色与透明度") {
            Text("文字颜色", style = TextStyles.bodyCompact, color = palette.ink)
            PlayerPanelColorRow(
                options = SubtitleTextColors,
                selectedArgb = style.textColorArgb,
                onSelect = { argb -> onUpdate { it.copy(textColorArgb = argb) } },
            )
            Text(
                "描边颜色",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 6.dp),
            )
            PlayerPanelColorRow(
                options = SubtitleStrokeColors,
                selectedArgb = style.strokeColorArgb,
                onSelect = { argb -> onUpdate { it.copy(strokeColorArgb = argb) } },
            )
            PlayerPanelSliderRow(
                label = "背景不透明度",
                valueText = "${(style.backgroundOpacity * 100f).roundToInt()}%",
                value = style.backgroundOpacity,
                range = 0f..1f,
                steps = 19,
                onValueChange = { value -> onUpdate { it.copy(backgroundOpacity = value) } },
            )
            PlayerPanelSliderRow(
                label = "文字不透明度",
                valueText = "${(style.textOpacity * 100f).roundToInt()}%",
                value = style.textOpacity,
                range = 0f..1f,
                steps = 19,
                onValueChange = { value -> onUpdate { it.copy(textOpacity = value) } },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "位置与边距") {
            PlayerPanelSliderRow(
                label = "底部边距",
                valueText = "${style.bottomMarginDp.roundToInt()} dp",
                value = style.bottomMarginDp,
                range = 0f..240f,
                steps = 23,
                onValueChange = { value -> onUpdate { it.copy(bottomMarginDp = value) } },
            )
            PlayerPanelSliderRow(
                label = "左右边距",
                valueText = "${style.horizontalMarginDp.roundToInt()} dp",
                value = style.horizontalMarginDp,
                range = 0f..120f,
                steps = 11,
                onValueChange = { value -> onUpdate { it.copy(horizontalMarginDp = value) } },
            )
            PlayerPanelActionRow(
                label = "恢复外观默认值",
                description = "恢复字号、字重、描边、颜色、透明度、边距与拖动位置",
                icon = BiliIcons.Refresh,
                onClick = {
                    onUpdate { current -> resetSubtitleAppearance(current, defaultStyle) }
                },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "拖动字幕时位置会自动保存；恢复外观默认值会同时重置位置。",
                style = TextStyles.footnote,
                color = palette.secondary,
            )
        }
    }
}

internal fun resetSubtitleAppearance(
    current: SubtitleStyleSettings,
    defaults: SubtitleStyleSettings = SubtitleStyleSettings(),
): SubtitleStyleSettings = defaults.copy(
    enabled = current.enabled,
    selectedLanguage = current.selectedLanguage,
    showTranslation = current.showTranslation,
    translationTargetLanguage = current.translationTargetLanguage,
)
