package dev.biliglass.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedColors
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalExtendedColors
import dev.biliglass.designsystem.theme.VisualStyle
import dev.biliglass.designsystem.theme.darkColors

/**
 * Minimal monochrome hairline used only on floating dialogs, menus, and focused inputs.
 */
fun liquidGlassRimBrush(
    colors: ExtendedColors,
    accentTint: Color? = null,
): Brush = when {
    accentTint != null -> SolidColor(accentTint.copy(alpha = if (colors.isNightMode) 0.55f else 0.45f))
    else -> SolidColor(colors.divider)
}

/**
 * Clean flat surface for grouped containers and floating sheets—borderless and shadowless by default
 * so monochrome typography and media remain the focal point.
 */
@Composable
fun Modifier.liquidGlassSurface(
    shape: Shape,
    color: Color = ExtendedTheme.colors.card,
    elevation: Dp = 0.dp,
    borderWidth: Dp = 0.dp,
    accentRim: Color? = null,
): Modifier {
    val colors = ExtendedTheme.colors
    val border = if (borderWidth > 0.dp) {
        Modifier.border(width = borderWidth, brush = liquidGlassRimBrush(colors, accentRim), shape = shape)
    } else {
        Modifier
    }
    return this
        .clip(shape)
        .background(color, shape)
        .then(border)
}

/**
 * HyperOS 4 control fill color for interactive pills, chips, secondary buttons, and segmented controls.
 * SoftGlass uses a light translucent frost; PureMinimal stays transparent with a hairline rim.
 */
@Composable
fun hyperOsControlFill(
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
): Color {
    val colors = ExtendedTheme.colors
    val softGlass = ExtendedTheme.visualStyle == VisualStyle.SoftGlass
    return when {
        !enabled -> if (softGlass) {
            colors.text.copy(alpha = if (colors.isNightMode) 0.03f else 0.025f)
        } else {
            Color.Transparent
        }
        selected -> if (destructive) colors.warning else colors.invertChip
        destructive -> colors.warning.copy(alpha = if (colors.isNightMode) 0.12f else 0.08f)
        softGlass -> colors.text.copy(alpha = if (colors.isNightMode) 0.065f else 0.045f)
        else -> Color.Transparent
    }
}

/**
 * HyperOS 4 specular hairline rim color matching [hyperOsControlFill].
 */
@Composable
fun hyperOsControlRim(
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
): Color {
    val colors = ExtendedTheme.colors
    val softGlass = ExtendedTheme.visualStyle == VisualStyle.SoftGlass
    return when {
        selected -> Color.Transparent
        !enabled -> colors.divider
        destructive -> colors.warning.copy(alpha = if (colors.isNightMode) 0.28f else 0.22f)
        softGlass -> if (colors.isNightMode) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
        else -> colors.divider
    }
}

/**
 * Unified HyperOS 4 interactive pill, chip, and secondary control surface:
 * airy translucent frost + 0.5dp specular rim in SoftGlass, clean hairline in PureMinimal.
 */
@Composable
fun Modifier.hyperOsControlSurface(
    shape: Shape = Corners.full,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
): Modifier {
    val fill = hyperOsControlFill(selected = selected, destructive = destructive, enabled = enabled)
    val rim = hyperOsControlRim(selected = selected, destructive = destructive, enabled = enabled)
    val rimWidth = if (ExtendedTheme.visualStyle == VisualStyle.PureMinimal && !selected) 0.75.dp else 0.5.dp
    return this
        .clip(shape)
        .then(if (fill.alpha > 0f) Modifier.background(fill, shape) else Modifier)
        .then(if (rim.alpha > 0f) Modifier.border(rimWidth, rim, shape) else Modifier)
}

/**
 * Quiet dark monochrome overlay surface for panels layered over video and live playback.
 */
fun Modifier.darkMediaGlassSurface(
    shape: Shape,
    alpha: Float = 0.90f,
): Modifier {
    val fill = Color(0xFF121214).copy(alpha = alpha.coerceIn(0.4f, 0.96f))
    return this
        .clip(shape)
        .background(fill, shape)
        .border(width = 0.5.dp, color = Color.White.copy(alpha = 0.12f), shape = shape)
}

/**
 * Provides quiet dark monochrome tokens for panels layered on top of video or live playback.
 */
@Composable
fun DarkMediaGlassTheme(content: @Composable () -> Unit) {
    val dark = darkColors()
    CompositionLocalProvider(
        LocalExtendedColors provides dark.copy(
            card = Color(0xFF18181B).copy(alpha = 0.86f),
            sheet = Color(0xFF121214).copy(alpha = 0.92f),
            inset = Color.White.copy(alpha = 0.09f),
            chip = Color.White.copy(alpha = 0.10f),
            onChip = Color.White.copy(alpha = 0.86f),
            divider = Color.White.copy(alpha = 0.10f),
            glassEdge = Color.White.copy(alpha = 0.14f),
        ),
        content = content,
    )
}
