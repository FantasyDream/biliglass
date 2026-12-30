package dev.biliglass.designsystem.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.scaffold.LocalPageScroll
import dev.biliglass.designsystem.theme.ExtendedColors
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.Motion
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.GlassStyleScope
import dev.chrisbanes.haze.glass.GlassTransformTarget
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.hazeGlassContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max

private val ExtendedColors.chromeTint: Color
    get() = when {
        !isTranslucent -> background
        theme.contains("light") -> Color.Black
        else -> Color.White
    }

private val TopBarBlur = 16.dp
private val TopBarBlurFade = 48.dp

internal fun browsingFadeStart(heightDp: Float, tailDp: Float): Float {
    if (heightDp <= 0f) return 0f
    val fade = max(tailDp, minOf(36f, heightDp * 0.8f))
    return (1f - fade / heightDp).coerceIn(0f, 1f)
}

private val TopBarBlurHandOff = 16.dp
val TopBarEdgeReveal = 32.dp
val TopBarEdgeExtend = 24.dp
private const val TopBarTint = 0.70f
private const val SolidTopBarTint = 0.85f
private const val TranslucentTopBarTint = 0.45f
private const val TopBarTintStops = 32

@Composable
fun Modifier.topBarGlass(edgeExtend: Dp = TopBarEdgeExtend): Modifier {
    val scrollEdge = LocalPageScroll.current
    val revealPx = with(LocalDensity.current) { TopBarEdgeReveal.toPx() }
    val fadeRange = if (edgeExtend == TopBarEdgeExtend) null else edgeExtend
    val shown: () -> Float = remember(scrollEdge, revealPx, fadeRange) {
        { scrollEdge?.edge(revealPx) ?: if (fadeRange == null) 1f else 0f }
    }
    return scrollEdgeGlass(top = true, shown = shown, fadeRange = fadeRange)
}

@Composable
fun Modifier.bottomEdgeGlass(left: () -> Int): Modifier {
    val revealPx = with(LocalDensity.current) { TopBarEdgeReveal.toPx() }
    val shown: () -> Float = remember(left, revealPx) { { (left() / revealPx).coerceIn(0f, 1f) } }
    return scrollEdgeGlass(top = false, shown = shown)
}

@OptIn(ExperimentalHazeApi::class)
@Composable
private fun Modifier.scrollEdgeGlass(top: Boolean, shown: () -> Float, fadeRange: Dp? = null): Modifier {
    val source = currentGlassSource()
    val tier = currentGlassTier()
    val colors = ExtendedTheme.colors
    val visualStyle = ExtendedTheme.visualStyle
    val color = colors.chromeTint
    val frost = glassFrost()
    val tint = ((if (colors.isTranslucent) TranslucentTopBarTint else TopBarTint) * frost).coerceAtMost(MaxTint)
    val solid = visualStyle == dev.biliglass.designsystem.theme.VisualStyle.PureMinimal ||
        source == null || tier == GlassTier.Solid
    var height by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val clear by remember(shown) { derivedStateOf { shown() == 0f } }
    // The 8 dp tail limits how far the effect reaches into the feed. The gradient
    // itself starts inside the status bar when the title is out of view.
    val blurEdge = when {
        height <= 0 -> 0f
        fadeRange != null -> browsingFadeStart(height / density.density, fadeRange.value)
        else -> (1f - with(density) { TopBarBlurFade.toPx() } / height).coerceIn(0f, 1f)
    }
    val measured = onSizeChanged { height = it.height }
    if (clear) return measured
    if (solid) {
        val veil = if (colors.isTranslucent) TranslucentTopBarTint else SolidTopBarTint
        val brush = remember(color, veil, top, blurEdge) { scrollEdgeTint(color, veil, top, heldTo = blurEdge) }
        return measured.graphicsLayer { alpha = shown() }.background(brush)
    }
    val strength by remember(shown) { derivedStateOf { shown() } }
    val progressive = remember(top, blurEdge, fadeRange) {
        HazeProgressive.verticalGradient(
            easing = { t ->
                val fromEdge = if (top) t else 1f - t
                val x = if (fromEdge <= blurEdge) 0f else ((fromEdge - blurEdge) / (1f - blurEdge)).coerceIn(0f, 1f)
                x * x * (3f - 2f * x)
            },
            startIntensity = 1f,
            endIntensity = 0f,
        )
    }
    val handOffPx = with(density) {
        if (fadeRange != null) minOf(3.dp.toPx(), fadeRange.toPx()) else TopBarBlurHandOff.toPx()
    }
    val handOff = remember(top, height, handOffPx, fadeRange) {
        val stop = if (height > 0) (handOffPx / height).coerceIn(0f, 1f) else 0f
        if (top) {
            Brush.verticalGradient(0f to Color.Black, 1f - stop to Color.Black, 1f to Color.Transparent)
        } else {
            Brush.verticalGradient(0f to Color.Transparent, stop to Color.Black, 1f to Color.Black)
        }
    }
    val style = remember(color, colors.background, tint, frost, top, progressive, handOff, blurEdge, strength) {
        HazeBlurStyle {
            backgroundColor(colors.background)
            blurRadius(TopBarBlur * frost * strength)
            noiseFactor(0f)
            progressive(progressive)
            mask(handOff)
            colorEffects(listOf(HazeColorEffect.tint(scrollEdgeTint(color, tint * strength, top, heldTo = blurEdge))))
        }
    }
    return measured.hazeBlur(
        input = source.belowLensTargets,
        style = style,
        performanceMode = HazePerformanceMode.Performance,
    )
}

private fun scrollEdgeTint(color: Color, alpha: Float, top: Boolean, heldTo: Float = 0f) = Brush.verticalGradient(
    *Array(TopBarTintStops + 1) { i ->
        val t = i / TopBarTintStops.toFloat()
        val fromEdge = if (top) t else 1f - t
        val x = if (heldTo >= 1f) 0f else ((fromEdge - heldTo) / (1f - heldTo)).coerceIn(0f, 1f)
        val gone = x * x * x * (x * (x * 6f - 15f) + 10f)
        t to color.copy(alpha = alpha * (1f - gone))
    }
)

@Immutable
class BarButtons(val browsing: Boolean = false, val shown: () -> Float)

val LocalBarButtons = staticCompositionLocalOf<BarButtons?> { null }

val LocalPressedByGlass = staticCompositionLocalOf { false }

@Composable
fun pressedByGlass(): Boolean = LocalBarButtons.current != null || LocalPressedByGlass.current

@Composable
fun Modifier.floatingGlass(
    shape: Shape,
    barButton: Boolean = true,
    pressable: Boolean = false,
    alpha: Float = 1f,
    lensTarget: Boolean = false,
    insideLensTarget: Boolean = false,
    touchLight: InteractionSource? = null,
): Modifier = if (lensTarget) {
    lensTarget().floatingGlassOf(shape, barButton, pressable, alpha, onLensTarget = true, touchLight)
} else {
    floatingGlassOf(shape, barButton, pressable, alpha, onLensTarget = insideLensTarget, touchLight)
}

/**
 * Lightweight translucent chrome used by floating navigation and search docks: a soft backdrop
 * blur with a thin tinted pane instead of the opaque Glass-style material, so content remains
 * visibly continuous behind the capsule.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.translucentGlass(
    shape: Shape,
    alpha: Float = 0.88f,
    blur: Dp = 18.dp,
    borderWidth: Dp = 0.5.dp,
    elevation: Dp = 6.dp,
): Modifier {
    val source = currentGlassSource()
    val visualStyle = ExtendedTheme.visualStyle
    val tier = when {
        visualStyle == dev.biliglass.designsystem.theme.VisualStyle.PureMinimal -> GlassTier.Solid
        source == null -> GlassTier.Solid
        else -> currentGlassTier()
    }
    val colors = ExtendedTheme.colors
    val base = softLightGlassBase(colors)
    val fillAlpha = alpha.coerceIn(0f, 1f)
    val shadowModifier = Modifier.graphicsLayer {
        this.shape = shape
        clip = false
        shadowElevation = if (tier == GlassTier.Solid) 0f else elevation.toPx()
        ambientShadowColor = Color.Black.copy(alpha = 0.08f)
        spotShadowColor = Color.Black.copy(alpha = 0.12f)
    }
    val edgeColor = if (colors.isNightMode) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
    val edge = Modifier.border(borderWidth, edgeColor, shape)
    if (tier != GlassTier.Solid && source != null) {
        val style = remember(base, fillAlpha, blur) {
            HazeBlurStyle {
                backgroundColor(base)
                blurRadius(blur)
                noiseFactor(0f)
                colorEffects(listOf(HazeColorEffect.tint(base.copy(alpha = fillAlpha))))
            }
        }
        return this
            .then(shadowModifier)
            .maskTo(shape)
            .hazeBlur(input = source.input, style = style)
            .then(edge)
    }
    return this
        .then(shadowModifier)
        .background(base, shape)
        .maskTo(shape)
        .then(edge)
}

private fun softLightGlassBase(colors: ExtendedColors): Color = when {
    colors.isNightMode && colors.theme == "amoled" -> Color(0xFF1A1A1A)
    colors.isNightMode -> Color(0xFF232323)
    else -> Color.White
}

@OptIn(ExperimentalHazeApi::class)
@Composable
private fun Modifier.floatingGlassOf(
    shape: Shape,
    barButton: Boolean,
    pressable: Boolean,
    alpha: Float,
    onLensTarget: Boolean,
    touchLight: InteractionSource?,
): Modifier {
    val press = rememberGlassPress()
    if (alpha <= 0f) return this
    val bar = if (barButton) LocalBarButtons.current else null
    if (bar?.browsing == true && bar.shown() <= 0f) return this
    val answers = pressable || bar?.browsing == false
    val source = currentGlassSource()
    val input = if (onLensTarget) source?.belowLensTargets else source?.input
    val visualStyle = ExtendedTheme.visualStyle
    val tier = when {
        visualStyle == dev.biliglass.designsystem.theme.VisualStyle.PureMinimal -> GlassTier.Solid
        source == null -> GlassTier.Solid
        else -> currentGlassTier()
    }
    val colors = ExtendedTheme.colors
    val frost = glassFrost()
    var empty by remember { mutableStateOf(false) }
    val shown: () -> Float = if (bar == null) FullyShown else remember(bar, press) {
        {
            when {
                empty -> 0f
                bar.browsing -> bar.shown()
                else -> max(bar.shown(), press.progress.value.coerceIn(0f, 1f))
            }
        }
    }
    val edge = colors.glassEdge
    val swell: Modifier = if (answers) Modifier.swellUnder(press) else Modifier
    val isBlurred = tier != GlassTier.Solid
    val chrome = if (bar == null) {
        then(swell)
            .graphicsLayer { this.alpha = alpha }
            .shadow(
                elevation = if (isBlurred) SoftLightElevation else 0.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.08f),
                spotColor = Color.Black.copy(alpha = 0.12f),
            )
    } else {
        onSizeChanged { empty = it.width == 0 || it.height == 0 }
            .then(swell)
            .graphicsLayer {
                shadowElevation = if (isBlurred) SoftLightElevation.toPx() * shown() else 0f
                ambientShadowColor = Color.Black.copy(alpha = 0.08f)
                spotShadowColor = Color.Black.copy(alpha = 0.12f)
                this.shape = shape
            }
    }
    val veilShare = 1f
    val veil = colors.text
    val hover = rememberGlassHover()
    val hoverLight = if (colors.isNightMode) Color.White else veil
    val pressVeil: Modifier = if (!answers) Modifier else Modifier.glassHover(hover).drawBehind {
        val pressed = PressVeil * veilShare * press.progress.value.coerceIn(0f, 1f)
        if (pressed > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), veil.copy(alpha = pressed))
        val hovered = HoverLight * hover.value * (1f - press.progress.value.coerceIn(0f, 1f))
        if (hovered > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), hoverLight.copy(alpha = hovered))
    }
    val softEdge = if (colors.isNightMode) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
    val edged: Modifier = if (bar == null) Modifier.border(0.5.dp, softEdge, shape) else Modifier.drawBehind {
        drawOutline(shape.createOutline(size, layoutDirection, this), softEdge.copy(alpha = softEdge.alpha * shown()), style = Stroke(0.5.dp.toPx()))
    }
    if (colors.isTranslucent && tier != GlassTier.Solid) {
        val style = if (bar == null) TranslucentFloatingStyle else remember(shown) { TranslucentFloatingStyle.then { alpha(shown()) } }
        return chrome
            .maskTo(shape)
            .hazeBlur(input = input!!, style = style)
            .then(pressVeil)
            .then(edged)
    }
    return when (tier) {
        GlassTier.Glass, GlassTier.Blur -> {
            val softBase = softLightGlassBase(colors)
            val baseAlpha = if (colors.isNightMode) 0.88f else 0.84f
            val tintAlpha = (baseAlpha * (0.92f + 0.08f * frost)).coerceIn(0.80f, MaxTint)
            val style = remember(softBase, tintAlpha, frost, bar, shown) {
                HazeBlurStyle {
                    backgroundColor(softBase)
                    blurRadius(18.dp * frost)
                    noiseFactor(0f)
                    colorEffects(listOf(HazeColorEffect.tint(softBase.copy(alpha = tintAlpha))))
                    if (bar != null) alpha(shown())
                }
            }
            chrome
                .maskTo(shape)
                .hazeBlur(input = input!!, style = style)
                .then(pressVeil)
                .then(edged)
        }
        GlassTier.Solid -> {
            val fill = if (colors.isTranslucent) colors.chromeTint.copy(alpha = TranslucentSolidTint) else softLightGlassBase(colors)
            chrome
                .then(
                    if (bar == null) Modifier.background(fill, shape) else Modifier.drawBehind {
                        drawOutline(shape.createOutline(size, layoutDirection, this), fill.copy(alpha = fill.alpha * shown()))
                    }
                )
                .maskTo(shape)
                .then(pressVeil)
                .then(edged)
        }
    }
}

private fun Modifier.maskTo(shape: Shape): Modifier = graphicsLayer {
    this.shape = shape
    clip = true
}

@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.mediaGlass(shape: Shape, pressable: Boolean = false): Modifier {
    return floatingGlass(shape, barButton = false, pressable = pressable)
}

@Stable
private class GlassPress(private val scope: CoroutineScope) {
    val progress = Animatable(0f, visibilityThreshold = Motion.ProgressThreshold)
    var at by mutableStateOf(Offset.Unspecified)
        private set
    val interactions = MutableInteractionSource()
    private var current: PressInteraction.Press? = null
    private var pressing: Job? = null

    fun down(position: Offset) {
        at = position
        val press = PressInteraction.Press(position)
        current = press
        interactions.tryEmit(press)
        pressing = scope.launch { progress.animateTo(1f, Motion.press()) }
    }

    fun up() {
        val press = current ?: return
        current = null
        val job = pressing
        scope.launch {
            withTimeoutOrNull(PressFeedback.MinPressMillis) { job?.join() }
            interactions.emit(PressInteraction.Release(press))
            progress.animateTo(0f, Motion.release())
        }
    }
}

@Composable
private fun rememberGlassPress(): GlassPress {
    val scope = rememberCoroutineScope()
    return remember(scope) { GlassPress(scope) }
}

private fun Modifier.watchPresses(press: GlassPress): Modifier = pointerInput(press) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        press.down(down.position)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            press.up()
        }
    }
}

private fun Modifier.swellUnder(press: GlassPress): Modifier = watchPresses(press).graphicsLayer {
    val scale = 1f + PressSwell * press.progress.value
    scaleX = scale
    scaleY = scale
    val at = press.at
    transformOrigin = if (at.isSpecified && size.width > 0f) {
        TransformOrigin(at.x / size.width, at.y / size.height)
    } else TransformOrigin.Center
}

@Composable
fun Modifier.floatingPress(shape: Shape): Modifier {
    val press = rememberGlassPress()
    val veil = ExtendedTheme.colors.text
    return swellUnder(press).drawWithContent {
        drawContent()
        val alpha = PressVeil * press.progress.value.coerceIn(0f, 1f)
        if (alpha > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), veil.copy(alpha = alpha))
    }
}

private const val LitVeilShare = 0.5f
private val MediaDim = Color.Black.copy(alpha = 0.35f)
private val FullyShown: () -> Float = { 1f }
private val FloatingElevation = 12.dp
private val SoftLightElevation = 6.dp
private const val PressSwell = 0.06f
private const val PressBrighten = 0.06f
private const val PressVeil = 0.08f
private const val HoverLight = PressVeil / 2

@Composable
private fun rememberGlassHover(): Animatable<Float, AnimationVector1D> =
    remember { Animatable(0f, visibilityThreshold = Motion.ProgressThreshold) }

private fun Modifier.glassHover(hover: Animatable<Float, AnimationVector1D>): Modifier = pointerInput(hover) {
    coroutineScope {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val target = when (event.type) {
                    PointerEventType.Enter -> 1f
                    PointerEventType.Exit -> 0f
                    else -> continue
                }
                launch { hover.animateTo(target, if (target == 1f) Motion.fadeIn() else Motion.fadeOut()) }
            }
        }
    }
}

@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.classicBarGlass(top: Boolean): Modifier {
    val source = currentGlassSource()
    val tier = if (source == null) GlassTier.Solid else currentGlassTier()
    val colors = ExtendedTheme.colors
    val frost = glassFrost()
    val scrollEdge = LocalPageScroll.current
    val revealPx = with(LocalDensity.current) { TopBarEdgeReveal.toPx() }
    val line = colors.divider
    val shown: () -> Float = remember(top, scrollEdge, revealPx) {
        { if (!top) 1f else scrollEdge?.edge(revealPx) ?: 1f }
    }
    val clear by remember(shown) { derivedStateOf { shown() == 0f } }
    if (clear) return this
    val edged = graphicsLayer { alpha = shown() }.drawWithContent {
        drawContent()
        val y = if (top) size.height - ClassicBarLine.toPx() / 2 else ClassicBarLine.toPx() / 2
        drawLine(line, Offset(0f, y), Offset(size.width, y), ClassicBarLine.toPx())
    }
    return when {
        tier == GlassTier.Solid -> edged.background(
            if (colors.isTranslucent) colors.chromeTint.copy(alpha = TranslucentSolidTint) else colors.background
        )
        colors.isTranslucent -> edged.hazeBlur(input = source!!.input, style = TranslucentFloatingStyle)
        else -> {
            val style = remember(colors.background, frost) {
                HazeBlurStyle {
                    backgroundColor(colors.background)
                    blurRadius(ClassicBarBlur * frost)
                    noiseFactor(0f)
                    colorEffects(listOf(HazeColorEffect.tint(colors.background.copy(alpha = (ClassicBarTint * frost).coerceAtMost(MaxTint)))))
                }
            }
            edged.hazeBlur(input = source!!.input, style = style)
        }
    }
}

private val ClassicBarBlur = 20.dp
private const val ClassicBarTint = 0.8f
private val ClassicBarLine = 0.5.dp
private val FloatingBlur = 4.dp
private const val FrostedFloatingTint = 0.5f
private const val MaxTint = 0.95f
private val LightAbove = BiasAlignment(horizontalBias = 0f, verticalBias = 8f)
private const val MostFrost = 2f
private const val TranslucentSolidTint = 0.35f

@OptIn(ExperimentalHazeApi::class)
private val TranslucentFloatingStyle = HazeBlurStyle {
    backgroundColor(Color.Transparent)
    blurRadius(3.dp)
    noiseFactor(0f)
}

@Composable
fun Modifier.glassGroup(): Modifier = this

@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.glassLens(shape: Shape): Modifier {
    val veil = ExtendedTheme.colors.text.copy(alpha = PressVeil)
    return drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), veil) }
}

@Composable
fun isLensGlass(): Boolean = false

@Composable
fun isGlassAvailable(): Boolean = currentGlassTier() == GlassTier.Glass

@OptIn(ExperimentalHazeApi::class)
val UnblurredClearOptics = GlassOptics(
    refractionStrength = 0.85f,
    refractionHeightFraction = 0.35f,
    refractionDisplacement = 56.dp,
    refractionProfile = RefractionProfile.Edge(28.dp),
    depth = OpticalSizeValue.Fixed(1f),
    blurRadius = OpticalSizeValue.Fixed(0.dp),
    refractionDetailIntensity = 0.76f,
)

@OptIn(ExperimentalHazeApi::class)
fun liquidLensOptics(height: androidx.compose.ui.unit.Dp) = UnblurredClearOptics.copy(
    refractionDisplacement = height * 0.25f,
    refractionProfile = RefractionProfile.Edge(height * 0.36f),
)

private fun GlassStyleScope.applyClearGlassTuning(isNightMode: Boolean) {
    if (isNightMode) {
        contrast(0.10f)
        whitePoint(-0.16f)
        chromaMultiplier(1.05f)
        edgeOutline(Color.White.copy(alpha = 0.14f), 0.5.dp, 0f)
        rimHighlight(0.32f, 1.dp, 0f)
    } else {
        edgeOutline(Color.Black.copy(alpha = 0.08f), 0.5.dp, 0f)
        rimHighlight(0.40f, 1.dp, 0f)
    }
}

internal fun GlassStyleScope.applyGlassShape(shape: Shape) {
    when (shape) {
        is ContinuousRoundedCornerShape -> shape(shape)
        is SmoothCornerShape -> shape(
            ContinuousRoundedCornerShape(
                topStart = shape.topStart,
                topEnd = shape.topEnd,
                bottomEnd = shape.bottomEnd,
                bottomStart = shape.bottomStart,
                smoothing = shape.smoothing,
            )
        )
        else -> shape(RoundedCornerShape(0))
    }
}
