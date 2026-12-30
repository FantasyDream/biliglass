package dev.biliglass.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.LocalIndication
import androidx.compose.material.Colors
import androidx.compose.material.LocalRippleConfiguration
import androidx.compose.material.LocalTextStyle
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.contentColorFor
import androidx.compose.material.darkColors as materialDarkColors
import androidx.compose.material.lightColors as materialLightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity

val LocalExtendedColors = staticCompositionLocalOf {
    lightColors()
}

val LocalVisualStyle = staticCompositionLocalOf {
    VisualStyle.SoftGlass
}

object ExtendedTheme {
    val colors: ExtendedColors
        @Composable
        get() = LocalExtendedColors.current

    val visualStyle: VisualStyle
        @Composable
        get() = LocalVisualStyle.current
}

fun ExtendedColors.materialColors(): Colors {
    val primaryColor = accent
    val secondaryColor = emphasis
    return if (isNightMode) {
        materialDarkColors(
            primary = primaryColor,
            primaryVariant = primaryColor.darken(),
            secondary = secondaryColor,
            secondaryVariant = secondaryColor.darken(),
            onSecondary = onEmphasis,
            background = background,
            onBackground = text,
            surface = card,
            onSurface = text,
            error = warning,
        )
    } else {
        materialLightColors(
            primary = primaryColor,
            primaryVariant = primaryColor.darken(),
            secondary = secondaryColor,
            secondaryVariant = secondaryColor.darken(),
            onSecondary = onEmphasis,
            background = background,
            onBackground = text,
            surface = card,
            onSurface = text,
            error = warning,
        )
    }
}

/** Cross-fades a colour change; the first frame draws only [target]. */
@Composable
fun ThemeChangeFade(target: ExtendedColors, content: @Composable (ExtendedColors) -> Unit) {
    var from by remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target != from) {
            from = lerpColors(from, target, progress.value)
            progress.snapTo(0f)
            progress.animateTo(1f, Motion.fadeIn())
        }
    }
    val shown = if (progress.value >= 1f) target else lerpColors(from, target, progress.value)
    content(shown)
}

/**
 * The app's theme. Settings are injected through [options]; no account, network or storage access
 * happens in the design system.
 */
@Composable
fun BiliGlassTheme(
    options: ThemeOptions = ThemeOptions(),
    content: @Composable () -> Unit,
) {
    val motionMode = rememberMotionMode(options.reduceMotion)
    val motionConfig = remember(motionMode) { MotionConfig(motionMode) }
    val reduceMotion = motionConfig.reduceMotion
    val colors = remember(options) { colorsFor(options) }
    val appFontWeight = options.fontWeight.coerceIn(300, 700)
    remember(appFontWeight) { ThemeFontWeightState.weight = appFontWeight }
    val typography = remember(options.fontFamily, appFontWeight) {
        val family = options.fontFamily
        val adjusted = Typography.copy(
            body1 = Typography.body1.copy(fontWeight = ThemeFontWeightState.adjust(androidx.compose.ui.text.font.FontWeight.Normal)),
            subtitle1 = Typography.subtitle1.copy(fontWeight = ThemeFontWeightState.adjust(androidx.compose.ui.text.font.FontWeight.Bold)),
            button = Typography.button.copy(fontWeight = ThemeFontWeightState.adjust(androidx.compose.ui.text.font.FontWeight.Medium)),
        )
        if (family == null) adjusted else adjusted.copy(
            body1 = adjusted.body1.copy(fontFamily = family),
            subtitle1 = adjusted.subtitle1.copy(fontFamily = family),
            button = adjusted.button.copy(fontFamily = family),
        )
    }
    val inheritedTextStyle = LocalTextStyle.current.let { current ->
        current.copy(
            fontFamily = options.fontFamily ?: current.fontFamily,
            fontWeight = ThemeFontWeightState.adjust(current.fontWeight ?: androidx.compose.ui.text.font.FontWeight.Normal),
        )
    }
    val systemDensity = LocalDensity.current
    val systemFontScale = LocalConfiguration.current.fontScale
    val scale = options.textScale ?: systemFontScale
    val density = if (options.textScale == null) systemDensity else textScaledDensity(systemDensity.density, scale)
    ThemeChangeFade(colors) { shown ->
        CompositionLocalProvider(
            LocalExtendedColors provides shown,
            LocalVisualStyle provides options.visualStyle,
            LocalMotionConfig provides motionConfig,
            LocalDensity provides density,
            LocalTextScale provides scale,
            LocalReduceMotion provides reduceMotion,
        ) {
            MaterialTheme(
                colors = shown.materialColors(),
                typography = typography,
                shapes = Shapes,
            ) {
                CompositionLocalProvider(
                    LocalIndication provides PressFeedback.Overlay,
                    LocalRippleConfiguration provides null,
                    LocalTextStyle provides inheritedTextStyle,
                ) {
                    Surface(
                        color = shown.background,
                        contentColor = contentColorFor(shown.background),
                        modifier = androidx.compose.ui.Modifier,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
