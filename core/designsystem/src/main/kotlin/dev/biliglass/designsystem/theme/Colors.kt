package dev.biliglass.designsystem.theme

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/**
 * Design-system colours. System colours are named for what they are for; component colours belong
 * to one kind of component. A colour named `onXxx` sits on top of `xxx`.
 */
@Immutable
data class ExtendedColors(
    val theme: String,
    val isNightMode: Boolean,
    // Brand
    val accent: Color,
    val onAccent: Color,
    val emphasis: Color,
    val onEmphasis: Color = Color.White,
    // Surfaces
    val background: Color,
    val sheet: Color,
    val card: Color,
    val inset: Color,
    val chip: Color,
    val onChip: Color,
    val divider: Color,
    // Content
    val text: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    // Semantic
    val warning: Color,
    val success: Color,
    // Components
    val topBarContent: Color,
    val topBarContentSecondary: Color,
    val searchField: Color,
    val onSearchField: Color,
    val menu: Color,
    val invertChip: Color,
    val onInvertChip: Color,
    // Media
    val mediaBackground: Color = Color(0xFF101114),
    val mediaScrim: Color = Color(0xFF000000),
    val mediaContent: Color = Color.White,
    // Material
    val glassTint: Color = background,
    val glassEdge: Color = if (isNightMode) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f),
) {
    val isTranslucent: Boolean get() = background.alpha < 1f
}

enum class ThemeMode { System, Light, Dark }

/** Visual material style: default soft-glass (HyperOS 4 inspired) or pure monochrome minimal. */
enum class VisualStyle { SoftGlass, PureMinimal }

/** Immutable theme input provided by the caller; no settings or account access lives here. */
@Immutable
data class ThemeOptions(
    val dark: Boolean = false,
    val mode: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = false,
    val pureBlack: Boolean = false,
    val accent: Color? = null,
    val translucent: Boolean = false,
    val reduceMotion: Boolean = false,
    val visualStyle: VisualStyle = VisualStyle.SoftGlass,
    /** Text scale multiplier; null follows the system font scale. */
    val textScale: Float? = null,
    val textScaleCap: Float = TextScale.ChromeMax,
    /** Optional imported app font; null keeps the platform default. */
    val fontFamily: FontFamily? = null,
    /** App-wide text weight (300..700); preserves the hierarchy of built-in text styles. */
    val fontWeight: Int = 400,
)

private val InkBlack = Color(0xFF1B1B1B)
private val InkWhite = Color(0xFFF2F2F2)

fun lightColors(accent: Color = InkBlack): ExtendedColors = ExtendedColors(
    theme = "light",
    isNightMode = false,
    accent = accent,
    onAccent = Color.White,
    emphasis = accent,
    onEmphasis = Color.White,
    background = Color(0xFFFFFFFF),
    sheet = Color(0xFFFFFFFF),
    card = Color(0xFFF3F3F3),
    inset = Color(0xFFF3F3F3),
    chip = Color(0xFFEEEEEE),
    onChip = Color(0xFF111111),
    divider = Color(0x12000000),
    text = Color(0xFF111111),
    textSecondary = Color(0xFF646464),
    textDisabled = Color(0xFF9E9E9E),
    warning = Color(0xFFC93B2B),
    success = Color(0xFF1E8E5A),
    topBarContent = Color(0xFF111111),
    topBarContentSecondary = Color(0xFF646464),
    searchField = Color(0xFFF3F3F3),
    onSearchField = Color(0xFF646464),
    menu = Color(0xFFFFFFFF),
    invertChip = accent,
    onInvertChip = Color.White,
    glassTint = Color(0xFFFFFFFF),
    glassEdge = Color(0x12000000),
)

fun darkColors(accent: Color = InkWhite, pureBlack: Boolean = false): ExtendedColors = ExtendedColors(
    theme = if (pureBlack) "amoled" else "dark",
    isNightMode = true,
    accent = accent,
    onAccent = Color(0xFF111111),
    emphasis = accent,
    onEmphasis = Color(0xFF111111),
    background = if (pureBlack) Color.Black else Color(0xFF101010),
    sheet = if (pureBlack) Color(0xFF121212) else Color(0xFF1A1A1A),
    card = if (pureBlack) Color(0xFF121212) else Color(0xFF222222),
    inset = if (pureBlack) Color(0xFF191919) else Color(0xFF222222),
    chip = if (pureBlack) Color(0xFF262626) else Color(0xFF303030),
    onChip = Color(0xFFF5F5F5),
    divider = if (pureBlack) Color(0x18FFFFFF) else Color(0x14FFFFFF),
    text = Color(0xFFF5F5F5),
    textSecondary = Color(0xFFBCBCBC),
    textDisabled = Color(0xFF707070),
    warning = Color(0xFFE56758),
    success = Color(0xFF52C488),
    topBarContent = Color(0xFFF5F5F5),
    topBarContentSecondary = Color(0xFFBCBCBC),
    searchField = if (pureBlack) Color(0xFF191919) else Color(0xFF222222),
    onSearchField = Color(0xFFBCBCBC),
    menu = if (pureBlack) Color(0xFF121212) else Color(0xFF1A1A1A),
    invertChip = accent,
    onInvertChip = Color(0xFF111111),
    glassTint = if (pureBlack) Color(0xFF121212) else Color(0xFF1A1A1A),
    glassEdge = Color(0x1AFFFFFF),
)

fun translucentColors(dark: Boolean, accent: Color = if (dark) InkWhite else InkBlack): ExtendedColors {
    val base = if (dark) darkColors(accent) else lightColors(accent)
    return base.copy(
        theme = if (dark) "translucent_dark" else "translucent_light",
        background = Color.Transparent,
        sheet = if (dark) Color(0xEC141416) else Color(0xF2FFFFFF),
        card = if (dark) Color(0xBA17171A) else Color(0xCCFFFFFF),
        inset = if (dark) Color(0xA6202024) else Color(0xB8F3F3F4),
        glassTint = if (dark) Color.Black else Color.White,
    )
}

/** Resolves [options] to a concrete palette. Dynamic colour uses the system accent on API 31+. */
fun colorsFor(options: ThemeOptions, systemDynamicAccent: Color? = null): ExtendedColors {
    val accent = options.accent ?: systemDynamicAccent ?: if (options.dark) InkWhite else InkBlack
    return when {
        options.translucent -> translucentColors(options.dark, accent)
        options.dark -> darkColors(accent, options.pureBlack)
        else -> lightColors(accent)
    }
}

fun canUseDynamicColor(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

fun ExtendedColors.copyWith(transform: (ExtendedColors) -> ExtendedColors): ExtendedColors = transform(this)

/** Linear interpolation between two themes, used while the theme changes. */
fun lerpColors(from: ExtendedColors, to: ExtendedColors, t: Float): ExtendedColors {
    if (t >= 1f) return to
    if (t <= 0f) return from
    fun blend(a: Color, b: Color): Color = Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = a.alpha + (b.alpha - a.alpha) * t,
    )
    return if (t >= 0.5f) to.copy(
        accent = blend(from.accent, to.accent),
        onAccent = blend(from.onAccent, to.onAccent),
        emphasis = blend(from.emphasis, to.emphasis),
        background = blend(from.background, to.background),
        sheet = blend(from.sheet, to.sheet),
        card = blend(from.card, to.card),
        inset = blend(from.inset, to.inset),
        chip = blend(from.chip, to.chip),
        divider = blend(from.divider, to.divider),
        text = blend(from.text, to.text),
        textSecondary = blend(from.textSecondary, to.textSecondary),
        textDisabled = blend(from.textDisabled, to.textDisabled),
    ) else from.copy(
        accent = blend(from.accent, to.accent),
        onAccent = blend(from.onAccent, to.onAccent),
        emphasis = blend(from.emphasis, to.emphasis),
        background = blend(from.background, to.background),
        sheet = blend(from.sheet, to.sheet),
        card = blend(from.card, to.card),
        inset = blend(from.inset, to.inset),
        chip = blend(from.chip, to.chip),
        divider = blend(from.divider, to.divider),
        text = blend(from.text, to.text),
        textSecondary = blend(from.textSecondary, to.textSecondary),
        textDisabled = blend(from.textDisabled, to.textDisabled),
    )
}

fun Color.darken(factor: Float = 0.85f): Color = copy(red = red * factor, green = green * factor, blue = blue * factor)
