package dev.biliglass.designsystem.preview

import dev.biliglass.designsystem.glass.floatingGlass
import dev.biliglass.designsystem.glass.currentGlassTier
import dev.biliglass.designsystem.glass.LocalGlassSource
import dev.biliglass.designsystem.glass.GlassTier
import android.os.Build
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.designsystem.theme.ExtendedColors
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalHapticsEnabled
import dev.biliglass.designsystem.theme.LocalReduceMotion
import dev.biliglass.designsystem.theme.Motion
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.addSmoothRect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

private const val GrowDelayMillis = 60L
private const val PreviewShadowDp = 24f
private const val MenuShadowLightDp = 24f
private const val MenuShadowDarkDp = 32f
private const val PreviewOpenThreshold = 0.5f
private val MenuShape: Shape = SmoothCornerShape(PeekMenuCornerDp.dp)
private val RowShape: Shape = SmoothCornerShape(12.dp)
private val CellShape: Shape = SmoothCornerShape(12.dp)

@Stable
class PeekHostState internal constructor(private var scope: CoroutineScope?) {
    constructor() : this(null)

    internal var request by mutableStateOf<PeekRequest?>(null)
        private set

    internal var closing by mutableStateOf(false)
        private set

    internal var highlightedId by mutableStateOf<String?>(null)
        private set

    internal val lift = Animatable(0f, visibilityThreshold = Motion.ProgressThreshold)
    internal val grow = Animatable(0f, visibilityThreshold = Motion.ProgressThreshold)
    internal var reduceMotion: Boolean = false
    internal var touchSlopPx: Float = 0f
    internal var haptic: (() -> Unit)? = null
    internal val itemBounds = HashMap<String, Rect>()

    private var sequenceCounter = 0L
    private var lastAcceptedSequence = Long.MIN_VALUE
    private var dispatchedSequence = Long.MIN_VALUE
    private var pointerActive = false
    private var liftJob: Job? = null
    private var growJob: Job? = null
    private var growDelayJob: Job? = null
    private var dismissJob: Job? = null

    val hasActive: Boolean get() = request != null

    internal val activeSequence: Long? get() = request?.sequence

    fun nextSequence(): Long = ++sequenceCounter

    internal fun attachScope(scope: CoroutineScope) {
        if (this.scope != null) return
        this.scope = scope
        val current = request
        if (current != null && !closing) {
            launchEntry(current.sequence, resuming = lift.value > 0f || grow.value > 0f)
        }
    }

    internal fun detachScope(scope: CoroutineScope) {
        if (this.scope === scope) this.scope = null
    }

    fun show(request: PeekRequest) {
        if (request.sequence <= lastAcceptedSequence) return
        lastAcceptedSequence = request.sequence
        val resuming = this.request != null
        cancelMotionJobs()
        closing = false
        highlightedId = null
        itemBounds.clear()
        pointerActive = true
        this.request = request
        launchEntry(request.sequence, resuming)
    }

    fun dismiss() {
        val current = request ?: return
        if (closing) return
        closing = true
        highlightedId = null
        pointerActive = false
        growDelayJob?.cancel()
        growDelayJob = null
        liftJob?.cancel()
        liftJob = null
        growJob?.cancel()
        growJob = null
        val seq = current.sequence
        val currentScope = scope
        if (currentScope == null) {
            finishDismiss(seq)
            return
        }
        dismissJob?.cancel()
        dismissJob = currentScope.launch {
            val reduced = reduceMotion
            if (reduced) {
                val liftOut = launch { lift.animateTo(0f, Motion.fadeOut()) }
                val growOut = launch { grow.animateTo(0f, Motion.fadeOut()) }
                liftOut.join()
                growOut.join()
            } else {
                val liftOut = launch { lift.animateTo(0f, Motion.dismiss(Motion.ProgressThreshold)) }
                val growOut = launch { grow.animateTo(0f, Motion.dismiss(Motion.ProgressThreshold)) }
                liftOut.join()
                growOut.join()
            }
            finishDismiss(seq)
        }
    }

    fun updateDrag(windowPoint: Offset) {
        val current = request ?: return
        if (closing || !pointerActive) return
        val moved = (windowPoint - current.pressPoint).getDistance() > touchSlopPx
        if (!moved) {
            setHighlighted(null)
            return
        }
        setHighlighted(enabledItemAt(current, windowPoint)?.id)
    }

    fun endDrag(windowPoint: Offset) {
        val current = request ?: return
        if (closing || !pointerActive) return
        pointerActive = false
        val moved = (windowPoint - current.pressPoint).getDistance() > touchSlopPx
        val target = if (moved) enabledItemAt(current, windowPoint)?.id else null
        setHighlighted(null)
        if (target != null) {
            dispatchAction(current, target)
            if (this.request?.sequence == current.sequence && !closing) dismiss()
        }
    }

    fun cancelDrag() {
        val current = request ?: return
        if (closing) return
        pointerActive = false
        setHighlighted(null)
        dismiss()
    }

    internal fun activateItem(id: String) {
        val current = request ?: return
        if (closing) return
        val item = findItem(current, id) ?: return
        if (!item.enabled) return
        pointerActive = false
        setHighlighted(null)
        dispatchAction(current, id)
        if (this.request?.sequence == current.sequence && !closing) dismiss()
    }

    internal fun openPreview(sequence: Long) {
        val current = request ?: return
        if (current.sequence != sequence || closing) return
        if (lift.value < PreviewOpenThreshold) return
        current.onOpen()
        if (this.request?.sequence == sequence && !closing) dismiss()
    }

    private fun finishDismiss(sequence: Long) {
        val current = request ?: return
        if (current.sequence != sequence || !closing) return
        request = null
        closing = false
        highlightedId = null
        pointerActive = false
        itemBounds.clear()
        cancelMotionJobs()
        current.onDismiss()
    }

    private fun cancelMotionJobs() {
        liftJob?.cancel()
        liftJob = null
        growJob?.cancel()
        growJob = null
        growDelayJob?.cancel()
        growDelayJob = null
        dismissJob?.cancel()
        dismissJob = null
    }

    private fun launchEntry(sequence: Long, resuming: Boolean) {
        val currentScope = scope ?: return
        val reduced = reduceMotion
        liftJob = currentScope.launch {
            if (!resuming) lift.snapTo(0f)
            lift.animateTo(1f, if (reduced) Motion.fadeIn() else Motion.morph(Motion.ProgressThreshold))
        }
        growDelayJob = currentScope.launch {
            if (!resuming) grow.snapTo(0f)
            delay(GrowDelayMillis)
            if (request?.sequence != sequence || closing) return@launch
            growJob = currentScope.launch {
                grow.animateTo(1f, if (reduced) Motion.fadeIn() else Motion.morph(Motion.ProgressThreshold))
            }
        }
    }

    private fun setHighlighted(id: String?) {
        if (highlightedId == id) return
        highlightedId = id
        if (id != null) haptic?.invoke()
    }

    private fun dispatchAction(request: PeekRequest, id: String) {
        if (dispatchedSequence == request.sequence) return
        dispatchedSequence = request.sequence
        request.onAction(id)
    }

    private fun findItem(request: PeekRequest, id: String): PeekMenuItem? {
        for (section in request.menu.sections) {
            for (item in section.items) {
                if (item.id == id) return item
            }
        }
        return null
    }

    private fun enabledItemAt(request: PeekRequest, point: Offset): PeekMenuItem? {
        for (section in request.menu.sections) {
            for (item in section.items) {
                if (!item.enabled) continue
                if (itemBounds[item.id]?.contains(point) == true) return item
            }
        }
        return null
    }
}

@Composable
fun rememberPeekHostState(): PeekHostState {
    val scope = rememberCoroutineScope()
    val state = remember(scope) { PeekHostState(scope) }
    val reduced = LocalReduceMotion.current
    val viewConfiguration = LocalViewConfiguration.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    SideEffect {
        state.reduceMotion = reduced
        state.touchSlopPx = viewConfiguration.touchSlop
        state.haptic = if (hapticsEnabled) {
            { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        } else {
            null
        }
    }
    return state
}

val LocalPeekHostState = staticCompositionLocalOf<PeekHostState?> { null }

@Composable
fun PeekHost(state: PeekHostState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val reduced = LocalReduceMotion.current
    val viewConfiguration = LocalViewConfiguration.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptics = LocalHapticFeedback.current
    DisposableEffect(state, scope) {
        state.attachScope(scope)
        onDispose { state.detachScope(scope) }
    }
    SideEffect {
        state.reduceMotion = reduced
        state.touchSlopPx = viewConfiguration.touchSlop
        state.haptic = if (hapticsEnabled) {
            { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        } else {
            null
        }
    }
    val request = state.request ?: return
    PeekBackHandler(enabled = !state.closing) { state.dismiss() }
    key(request.sequence) {
        PeekOverlay(state = state, request = request, reduced = reduced, modifier = modifier)
    }
}

@Composable
private fun PeekOverlay(state: PeekHostState, request: PeekRequest, reduced: Boolean, modifier: Modifier) {
    val colors = ExtendedTheme.colors
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    var hostOrigin by remember { mutableStateOf(Offset.Zero) }
    var previewNaturalHeight by remember { mutableFloatStateOf(0f) }
    val menuEmpty = request.menu.isEmpty
    var menuNaturalHeight by remember {
        mutableFloatStateOf(if (menuEmpty) 0f else menuNaturalHeightPx(request.menu, density.density))
    }
    val compactCount = remember(request.menu) {
        request.menu.sections.filter { it.compact && it.items.isNotEmpty() }.maxOfOrNull { it.items.size } ?: 0
    }
    val menuPreferredWidthPx = with(density) {
        val preferredDp = if (compactCount > 0) max(240f, compactCount * PeekCompactCellMinWidthDp + 12f) else 240f
        preferredDp.dp.toPx()
    }
    val previewMaxWidthPx = with(density) { 420.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { hostOrigin = it.positionInWindow() },
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val safeTopPx = insets.getTop(density).toFloat()
        val safeBottomPx = insets.getBottom(density).toFloat()
        val pressLocal = request.pressPoint - hostOrigin
        val sourceLocal = Rect(
            request.sourceRect.left - hostOrigin.x,
            request.sourceRect.top - hostOrigin.y,
            request.sourceRect.right - hostOrigin.x,
            request.sourceRect.bottom - hostOrigin.y,
        )
        val layout = computePeekLayout(
            PeekLayoutInput(
                widthPx = widthPx,
                heightPx = heightPx,
                safeTopPx = safeTopPx,
                safeBottomPx = safeBottomPx,
                pressPoint = pressLocal,
                sourceRect = sourceLocal,
                previewNaturalHeightPx = previewNaturalHeight,
                previewMaxWidthPx = previewMaxWidthPx,
                menuNaturalHeightPx = if (menuEmpty) 0f else menuNaturalHeight,
                menuPreferredWidthPx = menuPreferredWidthPx,
            ),
            density.density,
        )
        val previewRect = layout.previewRect
        val menuRect = layout.menuRect
        val scrimDim = if (colors.isNightMode) 0.46f else 0.28f
        val previewPanelColor = if (colors.isNightMode) colors.card else colors.background
        val previewBorderColor = colors.divider
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = state.lift.value.coerceIn(0f, 1f) * scrimDim }
                .background(Color.Black)
                .pointerInput(request.sequence) { detectTapGestures { state.dismiss() } },
        )

        if (previewRect.width > 0f) {
            PreviewLayer(
                request = request,
                state = state,
                reduced = reduced,
                finalRect = previewRect,
                sourceRect = sourceLocal,
                panelColor = previewPanelColor,
                borderColor = previewBorderColor,
                onNaturalHeight = { previewNaturalHeight = it },
            )
        }

        if (previewRect.width > 0f && previewRect.height > 0f) {
            val previewInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .offset { IntOffset(previewRect.left.roundToInt(), previewRect.top.roundToInt()) }
                    .size(with(density) { previewRect.width.toDp() }, with(density) { previewRect.height.toDp() })
                    .clickable(
                        interactionSource = previewInteraction,
                        indication = null,
                        role = Role.Button,
                    ) {
                        if (state.lift.value >= PreviewOpenThreshold) state.openPreview(request.sequence)
                    },
            )
        }

        if (!menuEmpty && menuRect.width > 0f && menuRect.height > 0f) {
            PeekMenuLayer(
                state = state,
                request = request,
                layout = layout,
                reduced = reduced,
                colors = colors,
                hostOrigin = hostOrigin,
                pressLocal = pressLocal,
                density = density,
                onNaturalHeight = { menuNaturalHeight = it },
            )
        }

    }
}

@Composable
private fun PreviewLayer(
    request: PeekRequest,
    state: PeekHostState,
    reduced: Boolean,
    finalRect: Rect,
    sourceRect: Rect,
    panelColor: Color,
    borderColor: Color,
    onNaturalHeight: (Float) -> Unit,
) {
    Layout(
        modifier = Modifier
            .offset { IntOffset(finalRect.left.roundToInt(), finalRect.top.roundToInt()) }
            .graphicsLayer {
                val lift = state.lift.value
                val rect = if (reduced) finalRect else lerpRect(sourceRect, finalRect, lift)
                val scale = if (finalRect.width > 0f) rect.width / finalRect.width else 1f
                val safeScale = scale.coerceAtLeast(0.0001f)
                val clipHeight = (if (scale > 0f) rect.height / scale else 0f).coerceAtLeast(0f)
                val targetCorner = PeekPreviewCornerDp.dp.toPx() * (if (reduced) 1f else lift.coerceIn(0f, 1f))
                val corner = targetCorner / safeScale
                this.scaleX = scale
                this.scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
                translationX = rect.left - finalRect.left
                translationY = rect.top - finalRect.top
                shape = PreviewClip(clipHeight, corner)
                clip = true
                shadowElevation = PreviewShadowDp.dp.toPx() * lift.coerceIn(0f, 1f)
                ambientShadowColor = Color.Black
                spotShadowColor = Color.Black
                if (reduced) {
                    alpha = lift.coerceIn(0f, 1f)
                    renderEffect = null
                } else {
                    alpha = peekContentAlpha(lift)
                    applyBlur(peekContentBlurDp(lift))
                }
            }
            .background(panelColor)
            .drawWithContent {
                drawContent()
                val lift = state.lift.value
                val rect = if (reduced) finalRect else lerpRect(sourceRect, finalRect, lift)
                val scale = if (finalRect.width > 0f) rect.width / finalRect.width else 1f
                val safeScale = scale.coerceAtLeast(0.0001f)
                val clipHeight = (if (scale > 0f) rect.height / scale else 0f).coerceAtLeast(0f)
                val targetCorner = PeekPreviewCornerDp.dp.toPx() * (if (reduced) 1f else lift.coerceIn(0f, 1f))
                val outline = PreviewClip(clipHeight, targetCorner / safeScale)
                    .createOutline(size, layoutDirection, this)
                drawOutline(outline, borderColor, style = Stroke(0.5.dp.toPx()))
            },
        content = {
            Box(modifier = Modifier.onSizeChanged { onNaturalHeight(it.height.toFloat()) }) {
                request.preview()
            }
        },
    ) { measurables, _ ->
        val width = finalRect.width.roundToInt().coerceAtLeast(0)
        val placeable = measurables.first().measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = Constraints.Infinity),
        )
        layout(placeable.width, placeable.height) {
            placeable.place(0, 0)
        }
    }
}

@Composable
private fun PeekMenuLayer(
    state: PeekHostState,
    request: PeekRequest,
    layout: PeekLayout,
    reduced: Boolean,
    colors: ExtendedColors,
    hostOrigin: Offset,
    pressLocal: Offset,
    density: Density,
    onNaturalHeight: (Float) -> Unit,
) {
    val menuRect = layout.menuRect
    val scrollState = rememberScrollState()
    val solidGlass = LocalGlassSource.current == null || currentGlassTier() == GlassTier.Solid
    val maxShadowPx = with(density) {
        (if (colors.isNightMode) MenuShadowDarkDp else MenuShadowLightDp).dp.toPx()
    }
    val origin = Offset(hostOrigin.x + menuRect.left, hostOrigin.y + menuRect.top)
    val currentOrigin = androidx.compose.runtime.rememberUpdatedState(origin)
    val recorder = remember(request.sequence) { PeekItemBoundsRecorder(state) { currentOrigin.value } }
    val pivotX = pressLocal.x.coerceIn(menuRect.left, menuRect.right)
    val pivotFraction = if (menuRect.width > 0f) ((pivotX - menuRect.left) / menuRect.width).coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier
            .offset { IntOffset(menuRect.left.roundToInt(), menuRect.top.roundToInt()) }
            .size(with(density) { menuRect.width.toDp() }, with(density) { menuRect.height.toDp() })
            .graphicsLayer {
                val rawGrow = state.grow.value
                if (reduced) {
                    scaleX = 1f
                    scaleY = 1f
                    alpha = rawGrow.coerceIn(0f, 1f)
                } else {
                    val scale = rawGrow.coerceAtLeast(0f)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(pivotFraction, 0f)
                    alpha = 1f
                }
                shape = MenuShape
                clip = true
                shadowElevation = maxShadowPx * rawGrow.coerceIn(0f, 1f)
                ambientShadowColor = Color.Black
                spotShadowColor = Color.Black
            }
            .floatingGlass(MenuShape, barButton = false, pressable = false)
            .background(colors.menu.copy(alpha = if (solidGlass) 0.96f else if (colors.isNightMode) 0.78f else 0.86f), MenuShape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { recorder.setViewport(it) },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val grow = state.grow.value
                        if (reduced) {
                            alpha = 1f
                            renderEffect = null
                        } else {
                            alpha = peekMenuContentAlpha(grow)
                            applyBlur(peekMenuBlurDp(grow))
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState, enabled = layout.menuScrollable),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { if (it.height > 0) onNaturalHeight(it.height.toFloat()) }
                            .padding(vertical = PeekMenuPaddingDp.dp),
                    ) {
                        val sections = request.menu.sections.filter { it.items.isNotEmpty() }
                        sections.forEachIndexed { index, section ->
                            if (index > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 18.dp)
                                        .height(PeekMenuDividerDp.dp)
                                        .background(colors.divider),
                                )
                            }
                            if (section.compact) {
                                CompactSection(
                                    state = state,
                                    items = section.items,
                                    colors = colors,
                                    recorder = recorder,
                                )
                            } else {
                                section.items.forEach { item ->
                                    MenuRow(
                                        state = state,
                                        item = item,
                                        colors = colors,
                                        recorder = recorder,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSection(
    state: PeekHostState,
    items: List<PeekMenuItem>,
    colors: ExtendedColors,
    recorder: PeekItemBoundsRecorder,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val interaction = remember(item.id) { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val hovered by interaction.collectIsHoveredAsState()
            val highlighted = item.enabled && (state.highlightedId == item.id || pressed || hovered)
            val tint = when {
                !item.enabled -> colors.textDisabled
                item.destructive -> colors.warning
                else -> colors.text
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .widthIn(min = PeekCompactCellMinWidthDp.dp)
                    .heightIn(min = PeekCompactRowHeightDp.dp)
                    .background(
                        if (highlighted) colors.text.copy(alpha = if (colors.isNightMode) 0.10f else 0.06f) else Color.Transparent,
                        CellShape,
                    )
                    .hoverable(interaction)
                    .clickable(
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(CellShape),
                        enabled = item.enabled,
                        role = Role.Button,
                        onClick = { state.activateItem(item.id) },
                    )
                    .onGloballyPositioned { recorder.setItem(item.id, it) }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
            ) {
                item.icon?.let { icon ->
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = item.label,
                    color = tint,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MenuRow(
    state: PeekHostState,
    item: PeekMenuItem,
    colors: ExtendedColors,
    recorder: PeekItemBoundsRecorder,
) {
    val interaction = remember(item.id) { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = item.enabled && (state.highlightedId == item.id || pressed || hovered)
    val tint = when {
        !item.enabled -> colors.textDisabled
        item.destructive -> colors.warning
        else -> colors.text
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PeekMenuRowHeightDp.dp)
            .padding(horizontal = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PeekMenuRowHeightDp.dp)
                .background(
                    if (highlighted) colors.text.copy(alpha = if (colors.isNightMode) 0.10f else 0.06f) else Color.Transparent,
                    RowShape,
                )
                .hoverable(interaction)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(RowShape),
                    enabled = item.enabled,
                    role = Role.Button,
                    onClick = { state.activateItem(item.id) },
                )
                .onGloballyPositioned { recorder.setItem(item.id, it) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.icon != null) {
                Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            } else {
                Spacer(Modifier.size(20.dp))
            }
            Text(
                text = item.label,
                color = tint,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private class PeekItemBoundsRecorder(
    private val state: PeekHostState,
    private val origin: () -> Offset,
) {
    private var viewport: LayoutCoordinates? = null
    private val items = HashMap<String, LayoutCoordinates>()

    fun setViewport(coordinates: LayoutCoordinates) {
        viewport = coordinates
        recalculate()
    }

    fun setItem(id: String, coordinates: LayoutCoordinates) {
        items[id] = coordinates
        recalculate()
    }

    private fun recalculate() {
        val view = viewport ?: return
        if (!view.isAttached) return
        val base = origin()
        for ((id, coordinates) in items) {
            if (!coordinates.isAttached) continue
            val local = view.localBoundingBoxOf(coordinates, clipBounds = false)
            state.itemBounds[id] = Rect(
                base.x + local.left,
                base.y + local.top,
                base.x + local.right,
                base.y + local.bottom,
            )
        }
    }
}

private class PreviewClip(
    private val heightPx: Float,
    private val cornerPx: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val visibleHeight = heightPx.coerceIn(0f, size.height)
        if (size.width <= 0f || visibleHeight <= 0f) return Outline.Generic(Path())
        return Outline.Generic(
            Path().apply {
                addSmoothRect(
                    width = size.width,
                    height = visibleHeight,
                    radius = cornerPx.coerceAtLeast(0f),
                    smoothing = SmoothCornerShape.DefaultSmoothing,
                )
            },
        )
    }
}

private fun GraphicsLayerScope.applyBlur(radiusDp: Float) {
    if (radiusDp < 0.1f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        renderEffect = null
        return
    }
    val radiusPx = radiusDp.dp.toPx()
    renderEffect = blurEffectApi(radiusPx)
}

@RequiresApi(Build.VERSION_CODES.S)
private fun blurEffectApi(radiusPx: Float): BlurEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)

private val BackHandlerKeys = AtomicLong()

@Composable
private fun PeekBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val view = LocalView.current
    val currentOnBack by androidx.compose.runtime.rememberUpdatedState(onBack)
    DisposableEffect(enabled, view) {
        if (!enabled) return@DisposableEffect onDispose {}
        val remove = installPeekBackHandler(view) { currentOnBack() }
        onDispose { remove?.invoke() }
    }
}

private fun installPeekBackHandler(view: View, onBack: () -> Unit): (() -> Unit)? {
    val androidxHandler = installAndroidXBackHandler(view, onBack)
    if (androidxHandler != null) return androidxHandler
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return installWindowBackHandler(view, onBack)
}

private fun installAndroidXBackHandler(view: View, onBack: () -> Unit): (() -> Unit)? {
    return runCatching {
        val ownerClass = Class.forName("androidx.activity.ViewTreeOnBackPressedDispatcherOwner")
        val ownerMethod = ownerClass.methods.firstOrNull { method ->
            method.parameterTypes.size == 1 && View::class.java.isAssignableFrom(method.parameterTypes[0])
        } ?: return@runCatching null
        val owner = ownerMethod.invoke(null, view) ?: return@runCatching null
        val dispatcher = owner.javaClass.getMethod("getOnBackPressedDispatcher").invoke(owner)
            ?: return@runCatching null
        val infoClass = Class.forName("androidx.activity.compose.BackHandlerInfo")
        val infoCtor = infoClass.getDeclaredConstructor(Any::class.java, Long::class.javaPrimitiveType).apply {
            isAccessible = true
        }
        val info = infoCtor.newInstance(owner, BackHandlerKeys.incrementAndGet())
        val handlerClass = Class.forName("androidx.activity.compose.ComposeBackHandler")
        val handlerCtor = handlerClass.getDeclaredConstructor(infoClass).apply { isAccessible = true }
        val handler = handlerCtor.newInstance(info)
        val backCallback: () -> Unit = { onBack() }
        handlerClass.getMethod("setCurrentOnBackCompleted", Function0::class.java)
            .invoke(handler, backCallback)
        handlerClass.getMethod("setBackEnabled", Boolean::class.javaPrimitiveType).invoke(handler, true)
        runCatching {
            val navGetter = dispatcher.javaClass.methods.firstOrNull { method ->
                method.parameterTypes.isEmpty() && method.name.startsWith("getEventDispatcher")
            } ?: error("navigation dispatcher unavailable")
            val navigationDispatcher = navGetter.invoke(dispatcher) ?: error("navigation dispatcher unavailable")
            val compatClass = Class.forName("androidx.activity.compose.internal.BackHandlerDispatcherCompat")
            val navClass = Class.forName("androidx.navigationevent.NavigationEventDispatcher")
            val dispatcherClass = Class.forName("androidx.activity.OnBackPressedDispatcher")
            val compat = compatClass.getConstructor(navClass, dispatcherClass)
                .newInstance(navigationDispatcher, dispatcher)
            val handlerBase = Class.forName("androidx.activity.compose.internal.BackHandlerCompat")
            val add = compatClass.getMethod("addHandler", handlerBase)
            val remove = compatClass.getMethod("removeHandler", handlerBase)
            add.invoke(compat, handler)
            val cleanup: () -> Unit = { runCatching { remove.invoke(compat, handler) } }
            cleanup
        }.getOrElse {
            val callback = handlerClass.getMethod("getOnBackPressedCallback").invoke(handler)
            val callbackClass = Class.forName("androidx.activity.OnBackPressedCallback")
            dispatcher.javaClass.getMethod("addCallback", callbackClass).invoke(dispatcher, callback)
            val cleanup: () -> Unit = {
                runCatching { callbackClass.getMethod("remove").invoke(callback) }
            }
            cleanup
        }
    }.getOrNull()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun installWindowBackHandler(view: View, onBack: () -> Unit): (() -> Unit)? {
    val activity = findActivity(view.context) ?: return null
    val callback = OnBackInvokedCallback { onBack() }
    return runCatching {
        val dispatcher = activity.window.onBackInvokedDispatcher
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        val cleanup: () -> Unit = {
            runCatching { dispatcher.unregisterOnBackInvokedCallback(callback) }
        }
        cleanup
    }.getOrNull()
}

private tailrec fun findActivity(context: Context?): Activity? = when (context) {
    null -> null
    is Activity -> context
    is ContextWrapper -> findActivity(context.baseContext)
    else -> null
}
