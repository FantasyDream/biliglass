package dev.biliglass.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.glass.hyperOsControlFill
import dev.biliglass.designsystem.glass.hyperOsControlRim
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.glass.liquidGlassRimBrush
import dev.biliglass.designsystem.glass.liquidGlassSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.VisualStyle
import dev.biliglass.designsystem.theme.pressScale

/** A grouped settings/card surface with a smooth shape and optional press feedback. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape = Corners.md,
    color: Color = ExtendedTheme.colors.card,
    elevation: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val clickable = if (onClick == null) {
        Modifier
    } else {
        Modifier
            .pressScale(interaction)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(shape),
                role = Role.Button,
                onClick = onClick,
            )
    }
    Column(
        modifier = modifier
            .liquidGlassSurface(
                shape = shape,
                color = color,
                elevation = elevation,
            )
            .then(clickable),
        content = content,
    )
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = true,
    fillWidth: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val accentFill = if (destructive) colors.warning else colors.emphasis
    val accentContent = if (destructive) Color.White else colors.onEmphasis
    val content = when {
        !enabled -> colors.textDisabled
        prominent -> accentContent
        destructive -> colors.warning
        else -> colors.text
    }
    val pillModifier = when {
        !enabled -> Modifier.hyperOsControlSurface(shape = Corners.full, enabled = false)
        prominent -> Modifier
            .clip(Corners.full)
            .background(accentFill, Corners.full)
        else -> Modifier.hyperOsControlSurface(shape = Corners.full, destructive = destructive)
    }
    Box(
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = Dimens.ButtonHeight)
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .then(pillModifier)
                .indication(interaction, PressFeedback.overlay(Corners.full))
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides content) {
                Text(text = text, style = TextStyles.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ExtendedTheme.colors.text,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(Dimens.MinTouchTarget)
            .pressScale(interaction)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(CircleShape),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else ExtendedTheme.colors.textDisabled,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** An inline text action with a stable touch target and no filled container. */
@Composable
fun GlassTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = ExtendedTheme.colors.accent,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .pressScale(interaction)
            .clip(Corners.full)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (enabled) color else colors.textDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A switch with a spring-driven thumb, 50x26 visual inside a 48dp touch target. */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = ExtendedTheme.colors
    val track by animateColorAsState(
        when {
            !enabled && checked -> colors.emphasis.copy(alpha = 0.45f)
            checked -> colors.emphasis
            colors.isNightMode -> Color.White.copy(alpha = 0.18f)
            else -> colors.text.copy(alpha = 0.14f)
        },
        LocalMotionConfig.current.selection(),
        label = "switchTrack",
    )
    val offset by animateDpAsState(
        targetValue = if (checked) 21.dp else 3.dp,
        animationSpec = LocalMotionConfig.current.selection(),
        label = "switchThumb",
    )
    val thumbColor = when {
        !enabled -> Color.White.copy(alpha = 0.65f)
        checked && colors.isNightMode -> colors.onEmphasis
        else -> Color.White
    }
    Box(
        modifier = modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .width(50.dp)
            .then(
                if (onCheckedChange == null) Modifier else Modifier.toggleable(
                    value = checked,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 26.dp)
                .clip(Corners.full)
                .drawBehind { drawRect(track) },
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(offset.roundToPx(), 0) }
                    .padding(vertical = 3.dp)
                    .size(24.dp, 20.dp)
                    .background(thumbColor, Corners.full),
            )
        }
    }
}

@Composable
fun GlassAvatar(
    initials: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    color: Color = ExtendedTheme.colors.accent,
) {
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(color.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials.take(1),
            style = TextStyles.name,
            color = color,
        )
    }
}

@Composable
fun GlassSettingsGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null) {
            Text(
                text = title,
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
                modifier = Modifier.padding(start = 14.dp, bottom = 8.dp),
            )
        }
        GlassCard(modifier = Modifier.fillMaxWidth(), shape = Corners.lg, color = ExtendedTheme.colors.card, content = content)
    }
}

@Composable
fun GlassSettingsRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Dimens.SettingsRowMinHeight)
                .then(
                    if (onClick == null) {
                        Modifier
                    } else {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = PressFeedback.Overlay,
                            role = Role.Button,
                            onClick = onClick,
                        )
                    }
                )
                .padding(horizontal = Dimens.PageGutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = TextStyles.label, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
        }
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = Dimens.PageGutter))
        }
    }
}

/** A two-line video card surface with a 16:9 cover slot, stable geometry and press feedback. */
@Composable
fun GlassCardSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassCard(
        modifier = modifier,
        onClick = onClick,
        shape = Corners.lg,
        color = ExtendedTheme.colors.card,
        content = content,
    )
}

@Composable
fun GlassChip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val softGlass = ExtendedTheme.visualStyle == VisualStyle.SoftGlass
    val background by animateColorAsState(
        hyperOsControlFill(selected = selected),
        LocalMotionConfig.current.selection(),
        label = "chipBg",
    )
    val rim by animateColorAsState(
        hyperOsControlRim(selected = selected),
        LocalMotionConfig.current.selection(),
        label = "chipRim",
    )
    val content by animateColorAsState(
        if (selected) colors.onInvertChip else colors.text,
        LocalMotionConfig.current.selection(),
        label = "chipContent",
    )
    val rimWidth = if (!softGlass && !selected) 0.75.dp else 0.5.dp
    Box(
        modifier = modifier
            .then(if (onClick != null) Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp) else Modifier)
            .then(
                if (onClick == null) Modifier
                else Modifier
                    .semantics { this.selected = selected }
                    .clickable(interactionSource = interaction, indication = PressFeedback.overlay(Corners.full), role = Role.Button, onClick = onClick)
            )
            .then(if (onClick != null) Modifier.pressScale(interaction) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(Corners.full)
                .then(if (background.alpha > 0f) Modifier.background(background, Corners.full) else Modifier)
                .then(if (rim.alpha > 0f) Modifier.border(rimWidth, rim, Corners.full) else Modifier)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, style = TextStyles.chip, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
