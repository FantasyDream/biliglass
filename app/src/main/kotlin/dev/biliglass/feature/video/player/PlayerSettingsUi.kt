package dev.biliglass.feature.video.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassSlider
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles


private val LocalForcePlayerDark = staticCompositionLocalOf { false }

internal data class PlayerPanelPalette(
    val surfaceBrush: Brush,
    val scrim: Color,
    val ink: Color,
    val secondary: Color,
    val divider: Color,
    val surface: Color,
    val selectedSurface: Color,
    val accent: Color,
    val isDark: Boolean,
)

@Composable
internal fun playerPanelPalette(): PlayerPanelPalette {
    val colors = ExtendedTheme.colors
    val dark = LocalForcePlayerDark.current || colors.isNightMode
    return PlayerPanelPalette(
        surfaceBrush = if (dark) {
            Brush.verticalGradient(listOf(Color(0xFF050607), Color(0xFF0E0F12), Color(0xFF08090B)))
        } else {
            Brush.verticalGradient(listOf(colors.card, colors.background))
        },
        scrim = if (dark) Color.Black.copy(alpha = 0.58f) else Color.Black.copy(alpha = 0.38f),
        ink = if (dark) Color.White else colors.text,
        secondary = if (dark) Color.White.copy(alpha = 0.64f) else colors.textSecondary,
        divider = if (dark) Color.White.copy(alpha = 0.09f) else colors.divider,
        surface = if (dark) Color.White.copy(alpha = 0.055f) else colors.inset,
        selectedSurface = colors.accent.copy(alpha = 0.10f),
        accent = colors.accent,
        isDark = dark,
    )
}

@Composable
internal fun ProvidePlayerPanelDarkTheme(
    forceDark: Boolean,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalForcePlayerDark provides forceDark, content = content)
}

@Composable
internal fun PlayerSettingsHeader(
    title: String,
    subtitle: String? = null,
    canGoBack: Boolean = false,
    onBack: () -> Unit = {},
    onClose: () -> Unit,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isNullOrEmpty()) 48.dp else 60.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canGoBack) {
            PlayerPanelIconButton(
                icon = BiliIcons.ArrowBack,
                contentDescription = "返回更多",
                onClick = onBack,
            )
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = TextStyles.title,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyles.caption,
                    color = palette.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PlayerPanelIconButton(
            icon = BiliIcons.Close,
            contentDescription = "关闭",
            onClick = onClose,
        )
    }
}

@Composable
internal fun PlayerPanelIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val palette = playerPanelPalette()
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> palette.secondary.copy(alpha = 0.36f)
                tint != null -> tint
                else -> palette.ink
            },
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
internal fun PlayerPanelDivider(modifier: Modifier = Modifier) {
    val palette = playerPanelPalette()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(palette.divider),
    )
}

@Composable
internal fun PlayerSettingsSection(
    title: String,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = playerPanelPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
            color = palette.ink,
        )
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                style = TextStyles.footnote,
                color = palette.secondary,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
            )
        } else {
            Spacer(Modifier.height(4.dp))
        }
        content()
    }
}

@Composable
internal fun PlayerSettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(19.dp))
            .background(playerPanelPalette().surface)
            .padding(vertical = 2.dp),
        content = content,
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun PlayerPanelSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = TextStyles.bodyCompact,
                color = if (enabled) palette.ink else palette.secondary.copy(alpha = 0.5f),
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        GlassSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun PlayerPanelOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    trailingText: String? = null,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) palette.selectedSurface else Color.Transparent)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) palette.accent else palette.ink,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = TextStyles.bodyCompact.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = if (selected) palette.accent else palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = TextStyles.footnote,
                color = if (selected) palette.accent else palette.secondary,
                maxLines = 1,
            )
        }
        if (selected) {
            Icon(
                imageVector = BiliIcons.Check,
                contentDescription = "已选中",
                tint = palette.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal data class PlayerPanelTextOption(
    val label: String,
    val selected: Boolean = false,
    val enabled: Boolean = true,
)

@Composable
internal fun PlayerPanelChoiceGrid(
    options: List<PlayerPanelTextOption>,
    columns: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = playerPanelPalette()
    val safeColumns = columns.coerceAtLeast(1)
    Column(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.chunked(safeColumns).forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.forEachIndexed { columnIndex, option ->
                    val index = rowIndex * safeColumns + columnIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .alpha(if (option.enabled) 1f else 0.42f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (option.selected) palette.accent else palette.surface)
                            .selectable(
                                selected = option.selected,
                                enabled = option.enabled,
                                role = Role.RadioButton,
                            ) { onSelect(index) }
                            .padding(horizontal = 5.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = option.label,
                            style = TextStyles.label.copy(
                                fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (option.selected) ExtendedTheme.colors.onAccent else palette.ink,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(safeColumns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun PlayerPanelSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val palette = playerPanelPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = TextStyles.bodyCompact,
                color = if (enabled) palette.ink else palette.secondary.copy(alpha = 0.5f),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = TextStyles.caption,
                color = if (enabled) palette.accent else palette.secondary.copy(alpha = 0.5f),
            )
        }
        GlassSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            activeTrackColor = palette.accent,
            inactiveTrackColor = palette.divider,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        )
    }
}

@Composable
internal fun PlayerPanelTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = playerPanelPalette()
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (enabled) palette.accent else palette.secondary.copy(alpha = 0.42f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PlayerPanelActionRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    trailingText: String? = null,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.ink,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = TextStyles.bodyCompact,
                color = palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = TextStyles.caption,
                color = palette.secondary,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = BiliIcons.ChevronRight,
            contentDescription = null,
            tint = palette.secondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun PlayerPanelTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val palette = playerPanelPalette()
    val description = contentDescription
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surface)
            .then(
                if (description != null) {
                    Modifier.semantics { this.contentDescription = description }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = TextStyles.bodyCompact,
                color = palette.secondary.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = TextStyles.bodyCompact.copy(color = palette.ink),
            cursorBrush = SolidColor(palette.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

internal data class PlayerPanelColorOption(
    val argb: Long,
    val label: String,
)

@Composable
internal fun PlayerPanelColorRow(
    options: List<PlayerPanelColorOption>,
    selectedArgb: Long,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
    multiSelect: Boolean = false,
    selectedArgs: Set<Long> = emptySet(),
) {
    val palette = playerPanelPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val normalized = option.argb and 0xFFFFFFL
            val selected = if (multiSelect) {
                selectedArgs.any { it and 0xFFFFFFL == normalized }
            } else {
                normalized == (selectedArgb and 0xFFFFFFL)
            }
            Column(
                modifier = Modifier.width(56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = if (multiSelect) Role.Checkbox else Role.RadioButton,
                        ) { onSelect(option.argb) }
                        .semantics {
                            contentDescription = if (multiSelect && selected) {
                                "取消屏蔽${option.label}"
                            } else {
                                option.label
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .border(
                                width = 2.dp,
                                color = if (selected) palette.accent else Color.Transparent,
                                shape = CircleShape,
                            )
                            .padding(5.dp)
                            .background(Color(option.argb), CircleShape),
                    )
                }
                Text(
                    text = option.label,
                    style = TextStyles.footnote,
                    color = if (selected) palette.accent else palette.secondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun PlayerPanelExpandableSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = playerPanelPalette()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (expanded) palette.surface else Color.Transparent)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = TextStyles.bodyCompact.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                )
                Text(
                    text = summary,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = if (expanded) BiliIcons.ChevronUp else BiliIcons.ChevronDown,
                contentDescription = if (expanded) "收起$title" else "展开$title",
                tint = if (expanded) palette.accent else palette.ink,
                modifier = Modifier.size(20.dp),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content,
            )
        }
        PlayerPanelDivider()
    }
}

@Composable
internal fun PlayerPanelInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = playerPanelPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = TextStyles.caption,
            color = palette.secondary,
            modifier = Modifier.weight(0.38f),
        )
        Text(
            text = value,
            style = TextStyles.caption,
            color = palette.ink,
            modifier = Modifier.weight(0.62f),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PlayerPanelEmptyState(text: String) {
    val palette = playerPanelPalette()
    Text(
        text = text,
        style = TextStyles.footnote,
        color = palette.secondary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
    )
}

@Composable
internal fun PlayerSettingsDialog(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = playerPanelPalette()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = minOf(maxWidth * .94f, 520.dp))
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * .9f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(palette.surfaceBrush)
                    .padding(top = 6.dp, bottom = 4.dp),
            ) {
                PlayerSettingsHeader(
                    title = title,
                    subtitle = subtitle,
                    onClose = onDismiss,
                )
                PlayerPanelDivider()
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    content = content,
                )
                if (actions != null) {
                    PlayerPanelDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }
    }
}

internal object PlayerPanelIcons {
    val Download get() = BiliIcons.Download
    val Cast get() = BiliIcons.Cast
    val AudioTrack get() = BiliIcons.AudioTrack
    val TextStyle get() = BiliIcons.TextStyle
    val Lock get() = BiliIcons.Lock
    val Camera get() = BiliIcons.Camera
    val Gif get() = BiliIcons.Gif
    val Equalizer get() = BiliIcons.Equalizer
    val Timer get() = BiliIcons.Timer
    val Repeat get() = BiliIcons.Repeat
    val Headphones get() = BiliIcons.Headphones
    val Stop get() = BiliIcons.Stop
    val Speed get() = BiliIcons.Speed
    val Quality get() = BiliIcons.Quality
    val Film get() = BiliIcons.Film
    val Volume get() = BiliIcons.Volume
    val Info get() = BiliIcons.Info
}

