package dev.biliglass.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material.LocalContentColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Press response in place of Material's ripple: a veil of the content colour and a press inset.
 * Adapted from Oolong `core/designsystem/.../theme/PressFeedback.kt` (GPL v3).
 */
object PressFeedback {
    val PressedInset = 1.6.dp
    const val MinPressedScale = 0.955f
    const val MaxPressedScale = 0.993f
    const val MinPressMillis = 68L

    val Overlay: IndicationNodeFactory = PressIndication(null)
    fun overlay(shape: Shape): IndicationNodeFactory = PressIndication(shape)
}

fun Modifier.pressScale(interactionSource: InteractionSource): Modifier = this then PressScaleElement(interactionSource)

private data class PressScaleElement(private val interactionSource: InteractionSource) : ModifierNodeElement<PressScaleNode>() {
    override fun create(): PressScaleNode = PressScaleNode(interactionSource)
    override fun update(node: PressScaleNode) = node.update(interactionSource)
    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["interactionSource"] = interactionSource
    }
}

private class PressScaleNode(private var interactionSource: InteractionSource) :
    Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private var progress: Animatable<Float, AnimationVector1D>? = null
    private var active = false
    private var collectJob: Job? = null

    override fun onAttach() = startCollecting()
    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        active = false
        progress = null
    }

    fun update(newSource: InteractionSource) {
        if (interactionSource === newSource) return
        interactionSource = newSource
        if (isAttached) {
            active = false
            progress = null
            invalidatePlacement()
            startCollecting()
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            var pressing: Job? = null
            var releasing: Job? = null
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        val motion = if (isAttached) currentValueOf(LocalMotionConfig) else MotionConfig()
                        if (motion.reduceMotion) return@collect
                        releasing?.cancel()
                        val anim = progress ?: Animatable(0f, visibilityThreshold = Motion.ProgressThreshold).also { progress = it }
                        if (!active) {
                            active = true
                            invalidatePlacement()
                        }
                        pressing = launch { anim.animateTo(1f, motion.press()) }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val anim = progress ?: return@collect
                        val motion = if (isAttached) currentValueOf(LocalMotionConfig) else MotionConfig()
                        val press = pressing
                        releasing?.cancel()
                        releasing = launch {
                            if (interaction is PressInteraction.Release) {
                                withTimeoutOrNull(PressFeedback.MinPressMillis) { press?.join() }
                            } else {
                                press?.cancel()
                            }
                            anim.animateTo(0f, motion.release())
                            if (active && anim.value == 0f) {
                                active = false
                                invalidatePlacement()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val maxDim = maxOf(placeable.width, placeable.height).toFloat()
        val insetPx = PressFeedback.PressedInset.toPx()
        return layout(placeable.width, placeable.height) {
            // Press changes invalidate placement only. Do not capture the idle state at measure time.
            if (!active) {
                placeable.place(0, 0)
                return@layout
            }
            placeable.placeWithLayer(0, 0) {
                val p = progress?.value ?: 0f
                if (p != 0f && maxDim > 0f) {
                    val pressedScale = (1f - 2 * insetPx / maxDim).coerceIn(
                        PressFeedback.MinPressedScale,
                        PressFeedback.MaxPressedScale,
                    )
                    val s = 1f - (1f - pressedScale) * p
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

private const val PressedOverlayAlpha = 0.08f
private const val HoveredOverlayAlpha = PressedOverlayAlpha / 2
private val FocusRingWidth = 2.dp
private const val FocusRingAlpha = 0.6f
private val FocusRingShape = SmoothCornerShape(Radius.xs)

private class PressIndication(private val shape: Shape?) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressNode(interactionSource, shape)
    override fun equals(other: Any?): Boolean = other is PressIndication && other.shape == shape
    override fun hashCode(): Int = shape.hashCode()
}

private class PressNode(
    private val interactionSource: InteractionSource,
    private val shape: Shape?,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var progress: Animatable<Float, AnimationVector1D>? = null
    private var hover: Animatable<Float, AnimationVector1D>? = null
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            var pressing: Job? = null
            var releasing: Job? = null
            var hovers = 0
            var moving: Job? = null
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        if (isAttached && Haptics.shouldTriggerPressHaptic(currentValueOf(LocalHapticsEnabled), interaction)) {
                            currentValueOf(LocalHapticFeedback).performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        releasing?.cancel()
                        val anim = progress ?: Animatable(0f, visibilityThreshold = Motion.ProgressThreshold).also { progress = it }
                        pressing = launch { anim.animateTo(1f, Motion.press()) { invalidateDraw() } }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val anim = progress ?: return@collect
                        val press = pressing
                        releasing?.cancel()
                        releasing = launch {
                            if (interaction is PressInteraction.Release) {
                                withTimeoutOrNull(PressFeedback.MinPressMillis) { press?.join() }
                            } else {
                                press?.cancel()
                            }
                            anim.animateTo(0f, Motion.release()) { invalidateDraw() }
                        }
                    }
                    is HoverInteraction.Enter, is HoverInteraction.Exit -> {
                        val before = hovers
                        if (interaction is HoverInteraction.Enter) hovers++ else hovers = (hovers - 1).coerceAtLeast(0)
                        if ((before > 0) == (hovers > 0)) return@collect
                        val anim = hover ?: Animatable(0f, visibilityThreshold = Motion.ProgressThreshold).also { hover = it }
                        moving?.cancel()
                        moving = launch {
                            anim.animateTo(
                                if (hovers > 0) 1f else 0f,
                                if (hovers > 0) Motion.fadeIn() else Motion.fadeOut(),
                            ) { invalidateDraw() }
                        }
                    }
                    is FocusInteraction.Focus, is FocusInteraction.Unfocus -> {
                        focused = interaction is FocusInteraction.Focus
                        invalidateDraw()
                    }
                }
            }
        }
    }

    override fun onDetach() {
        progress = null
        hover = null
        focused = false
        cachedOutline = null
        cachedOutlineShape = null
        cachedOutlineSize = Size.Unspecified
        cachedOutlineDir = null
        cachedRingWidth = Float.NaN
        cachedRingStroke = null
    }

    private var cachedOutlineSize = Size.Unspecified
    private var cachedOutlineDir: LayoutDirection? = null
    private var cachedOutlineShape: Shape? = null
    private var cachedOutline: Outline? = null
    private var cachedRingWidth = Float.NaN
    private var cachedRingStroke: Stroke? = null

    private fun ContentDrawScope.outlineFor(target: Shape): Outline {
        val existing = cachedOutline
        if (existing != null && cachedOutlineSize == size && cachedOutlineDir == layoutDirection && cachedOutlineShape == target) {
            return existing
        }
        return target.createOutline(size, layoutDirection, this).also {
            cachedOutlineSize = size
            cachedOutlineDir = layoutDirection
            cachedOutlineShape = target
            cachedOutline = it
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val pressed = (PressedOverlayAlpha * (progress?.value ?: 0f)).coerceIn(0f, PressedOverlayAlpha)
        val alpha = maxOf(pressed, HoveredOverlayAlpha * (hover?.value ?: 0f))
        if (alpha <= 0f && !focused) return
        val content = currentValueOf(LocalContentColor)
        if (alpha > 0f) {
            val color = content.copy(alpha = alpha)
            if (shape == null) drawRect(color) else drawOutline(outlineFor(shape), color)
        }
        if (focused) {
            val widthPx = FocusRingWidth.toPx()
            val ring = cachedRingStroke?.takeIf { cachedRingWidth == widthPx }
                ?: Stroke(widthPx).also {
                    cachedRingWidth = widthPx
                    cachedRingStroke = it
                }
            val color = content.copy(alpha = FocusRingAlpha)
            val outline = outlineFor(shape ?: FocusRingShape)
            drawOutline(outline, color, style = ring)
        }
    }
}
