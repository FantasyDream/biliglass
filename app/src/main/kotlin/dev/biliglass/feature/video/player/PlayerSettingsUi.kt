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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
        PlayerPanelSwitchVisual(checked = checked, enabled = enabled)
    }
}

@Composable
private fun PlayerPanelSwitchVisual(checked: Boolean, enabled: Boolean) {
    val palette = playerPanelPalette()
    val track = when {
        checked && enabled -> palette.accent
        checked -> palette.accent.copy(alpha = 0.45f)
        palette.isDark -> Color.White.copy(alpha = 0.16f)
        else -> Color.Black.copy(alpha = 0.14f)
    }
    val thumb = when {
        !enabled -> palette.secondary.copy(alpha = 0.55f)
        checked -> if (track.luminance() > 0.4f) Color.Black else Color.White
        else -> if (palette.isDark) Color.White.copy(alpha = 0.92f) else palette.ink
    }
    Box(
        modifier = Modifier.size(width = 48.dp, height = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(42.dp)
                .height(24.dp)
                .background(track, CircleShape)
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .background(thumb, CircleShape),
            )
        }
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
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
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
        modifier = modifier.fillMaxWidth(),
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (option.selected) palette.selectedSurface else palette.surface)
                            .clickable(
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
                            color = if (option.selected) palette.accent else palette.ink,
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
    val Download: ImageVector by lazy {
        stroke(
            "PanelDownload",
            "M12,4.4 L12,14.2 M8.2,10.6 Q11.5,13.8 12,14.5 Q12.5,13.8 15.8,10.6 " +
                "M5.8,17.2 L5.8,18.1 Q5.8,19.6 7.3,19.6 L16.7,19.6 Q18.2,19.6 18.2,18.1 L18.2,17.2",
        )
    }
    val Cast: ImageVector by lazy {
        stroke(
            "PanelCast",
            "M5.8,5.8 L18.2,5.8 Q20.2,5.8 20.2,7.8 L20.2,16.2 Q20.2,18.2 18.2,18.2 L14.1,18.2 " +
                "M4.3,18 L5.2,18 M4.3,14.1 C6.5,14.1 8.4,16 8.4,18.2 M4.3,10.2 C8.8,10.2 12.4,13.8 12.4,18.2",
        )
    }
    val AudioTrack: ImageVector by lazy {
        stroke(
            "PanelAudioTrack",
            "M9,17.6 A2.6,2.6 0,1 1 3.8,17.6 A2.6,2.6 0,1 1 9,17.6 " +
                "M19.2,15.8 A2.6,2.6 0,1 1 14,15.8 A2.6,2.6 0,1 1 19.2,15.8 " +
                "M9,17.6 L9,7.3 Q9,6.5 9.8,6.3 L17.6,4.6 Q18.7,4.4 18.7,5.5 L18.7,6.8 M19.2,15.8 L19.2,5.5",
        )
    }
    val TextStyle: ImageVector by lazy {
        stroke(
            "PanelTextStyle",
            "M5.7,6.1 Q11.9,5.5 18.3,6.1 M12,6.2 L12,18.1 M8.8,18.4 Q12,17.9 15.2,18.4",
        )
    }
    val Lock: ImageVector by lazy {
        stroke(
            "PanelLock",
            "M7.2,10 L16.8,10 Q18,10 18,11.2 L18,18.8 Q18,20 16.8,20 L7.2,20 Q6,20 6,18.8 L6,11.2 Q6,10 7.2,10 Z " +
                "M8.7,10 L8.7,7.7 A3.3,3.3 0,0 1,15.3,7.7 L15.3,10 M12,14 L12,16.2",
        )
    }
    val Camera: ImageVector by lazy {
        stroke(
            "PanelCamera",
            "M5.2,8 L8.8,8 Q9.4,8 9.8,7.4 L10.6,6.2 Q11,5.7 11.6,5.7 L12.4,5.7 Q13,5.7 13.4,6.2 " +
                "L14.2,7.4 Q14.6,8 15.2,8 L18.8,8 Q20.2,8 20.2,9.4 L20.2,17.6 Q20.2,19 18.8,19 " +
                "L5.2,19 Q3.8,19 3.8,17.6 L3.8,9.4 Q3.8,8 5.2,8 Z " +
                "M12,10.4 A3.1,3.1 0,1 0 12,16.6 A3.1,3.1 0,1 0 12,10.4",
        )
    }
    val Gif: ImageVector by lazy {
        stroke(
            "PanelGif",
            "M6.2,5.8 L17.8,5.8 Q20,5.8 20,8 L20,16 Q20,18.2 17.8,18.2 L6.2,18.2 Q4,18.2 4,16 L4,8 Q4,5.8 6.2,5.8 Z " +
                "M8.3,9.8 Q7.9,9.2 7.1,9.2 Q5.5,9.2 5.5,11.2 L5.5,12.8 Q5.5,14.8 7.1,14.8 " +
                "Q8.6,14.8 8.6,13.1 L8.6,12.1 L7.1,12.1 " +
                "M11.3,9.4 L11.3,14.6 M16.5,14.6 L16.5,9.4 L14.3,9.4 M14.3,12 L16.3,12",
        )
    }
    val Equalizer: ImageVector by lazy { BiliIcons.BarChart }
    val Timer: ImageVector by lazy {
        stroke(
            "PanelTimer",
            "M12,5.2 A7.4,7.4 0,1 0 12,20 A7.4,7.4 0,1 0 12,5.2 " +
                "M9.5,3.3 L14.5,3.3 M12,9 L12,12.9 Q12,13.5 12.5,13.8 L15,15.1",
        )
    }
    val Repeat: ImageVector by lazy {
        stroke(
            "PanelRepeat",
            "M17.4,4.8 L20.1,7.5 Q20.8,8.2 20.1,8.9 L17.4,11.6 " +
                "M4.2,11 L4.2,9.2 Q4.2,7.2 6.2,7.2 L19.7,7.2 " +
                "M6.6,19.2 L3.9,16.5 Q3.2,15.8 3.9,15.1 L6.6,12.4 " +
                "M19.8,13 L19.8,14.8 Q19.8,16.8 17.8,16.8 L4.3,16.8",
        )
    }
    val Headphones: ImageVector by lazy {
        stroke(
            "PanelHeadphones",
            "M4.7,13.2 A7.5,7.5 0,0 1,19.3,13.2 " +
                "M4.7,12.8 L4.7,18 Q4.7,19.8 6.5,19.8 L7.5,19.8 Q8.5,19.8 8.5,18.8 L8.5,14.5 Q8.5,13.5 7.5,13.5 L4.7,13.5 " +
                "M19.3,12.8 L19.3,18 Q19.3,19.8 17.5,19.8 L16.5,19.8 Q15.5,19.8 15.5,18.8 L15.5,14.5 Q15.5,13.5 16.5,13.5 L19.3,13.5",
        )
    }
    val Stop: ImageVector by lazy {
        stroke(
            "PanelStop",
            "M12,4.2 A7.8,7.8 0,1 0 12,19.8 A7.8,7.8 0,1 0 12,4.2 " +
                "M9.3,9.3 L14.7,9.3 Q15.3,9.3 15.3,9.9 L15.3,14.1 Q15.3,14.7 14.7,14.7 L9.3,14.7 Q8.7,14.7 8.7,14.1 L8.7,9.9 Q8.7,9.3 9.3,9.3 Z",
        )
    }
    val Speed: ImageVector by lazy {
        stroke(
            "PanelSpeed",
            "M5.1,17.3 A7.8,7.8 0,1 1,18.9,17.3 M12,12.5 L15.8,8.8 " +
                "M11.2,12.5 A0.8,0.8 0,1 1 12.8,12.5 A0.8,0.8 0,1 1 11.2,12.5",
        )
    }
    val Quality: ImageVector by lazy {
        stroke(
            "PanelQuality",
            "M6,4.8 L18,4.8 Q20,4.8 20,6.8 L20,17.2 Q20,19.2 18,19.2 L6,19.2 Q4,19.2 4,17.2 L4,6.8 Q4,4.8 6,4.8 Z " +
                "M8.5,10 L8.5,14 M12,8.5 L12,15.5 M15.5,11 L15.5,13",
        )
    }
    val Film: ImageVector by lazy {
        stroke(
            "PanelFilm",
            "M6.4,4.8 L17.6,4.8 Q20,4.8 20,7.2 L20,16.8 Q20,19.2 17.6,19.2 L6.4,19.2 Q4,19.2 4,16.8 L4,7.2 Q4,4.8 6.4,4.8 Z " +
                "M8.7,4.8 L8.7,19.2 M15.3,4.8 L15.3,19.2 M4.2,9.2 L8.7,9.2 M15.3,9.2 L19.8,9.2 " +
                "M4.2,14.8 L8.7,14.8 M15.3,14.8 L19.8,14.8",
        )
    }
    val Volume: ImageVector by lazy {
        stroke(
            "PanelVolume",
            "M5,9.6 L8.2,9.6 Q8.6,9.6 8.9,9.2 L11.6,6.6 Q12.6,5.7 12.6,7.1 L12.6,16.9 Q12.6,18.3 11.6,17.4 " +
                "L8.9,14.8 Q8.6,14.4 8.2,14.4 L5,14.4 Q4.3,14.4 4.3,13.7 L4.3,10.3 Q4.3,9.6 5,9.6 Z " +
                "M15.5,9.2 Q17.6,12 15.5,14.8 M18.2,6.8 Q21.4,12 18.2,17.2",
        )
    }
    val Info: ImageVector by lazy {
        stroke(
            "PanelInfo",
            "M12,4.2 A7.8,7.8 0,1 0 12,19.8 A7.8,7.8 0,1 0 12,4.2 " +
                "M12,10.8 L12,15.6 M12,7.8 L12,8.4",
        )
    }

    private fun stroke(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = PathParser().parsePathString(path).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}

