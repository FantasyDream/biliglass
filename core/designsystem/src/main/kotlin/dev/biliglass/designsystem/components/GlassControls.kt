package dev.biliglass.designsystem.components

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.graphics.TransformOrigin
import dev.biliglass.designsystem.glass.translucentGlass
import dev.biliglass.designsystem.glass.liquidGlassRimBrush
import dev.biliglass.designsystem.glass.liquidGlassSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.Radius
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.VisualStyle
import dev.biliglass.designsystem.theme.pressScale
import kotlin.math.roundToInt

/**
 * Liquid Glass slider with a 6dp frosted pill track, luminous accent progress fill,
 * and an elevated floating capsule thumb with specular rim lighting.
 */
internal fun sliderValue(fraction: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
    val span = range.endInclusive - range.start
    if (span <= 0f) return range.start
    val f = fraction.coerceIn(0f, 1f)
    val intervals = steps + 1
    val snapped = if (steps > 0) (f * intervals).roundToInt().toFloat() / intervals else f
    return (range.start + span * snapped).coerceIn(range.start, range.endInclusive)
}

@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    inactiveTrackColor: Color? = null,
    activeTrackColor: Color? = null,
) {
    val colors = ExtendedTheme.colors
    val density = LocalDensity.current
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val currentRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)

    var widthPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val thumbW = 18.dp
    val thumbH = 18.dp
    val thumbWPx = with(density) { thumbW.toPx() }

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val rawFraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val motion = LocalMotionConfig.current
    val visualFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = motion.snap(),
        label = "sliderFraction",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging && !motion.reduceMotion) 1.12f else 1f,
        animationSpec = motion.snap(),
        label = "sliderThumbScale",
    )

    fun snapToFraction(xPx: Float): Float {
        val x = if (rtl) widthPx - xPx else xPx
        val fraction = (x - thumbWPx / 2f) / (widthPx - thumbWPx).coerceAtLeast(1f)
        return sliderValue(fraction, currentRange, currentSteps)
    }

    val trackBg = inactiveTrackColor ?: if (colors.isNightMode) Color.White.copy(alpha = 0.14f) else colors.text.copy(alpha = 0.10f)
    val resolvedActive = activeTrackColor ?: colors.accent
    val activeStart = if (enabled) resolvedActive else colors.textDisabled

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(valueRange), valueRange, steps)
                if (!enabled) disabled() else setProgress { requested ->
                    val next = sliderValue((requested - valueRange.start) / span, valueRange, steps)
                    if (next == value) return@setProgress false
                    currentOnChange(next)
                    currentOnFinished?.invoke()
                    true
                }
            }
            .onSizeChanged { widthPx = it.width.toFloat() }
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(rtl, thumbWPx) {
                        detectTapGestures { offset ->
                            currentOnChange(snapToFraction(offset.x))
                            currentOnFinished?.invoke()
                        }
                    }
                    .pointerInput(rtl, thumbWPx) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                currentOnChange(snapToFraction(offset.x))
                            },
                            onDragEnd = {
                                dragging = false
                                currentOnFinished?.invoke()
                            },
                            onDragCancel = {
                                dragging = false
                                currentOnFinished?.invoke()
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                currentOnChange(snapToFraction(change.position.x))
                            },
                        )
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val fraction = if (dragging) rawFraction else visualFraction
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .padding(horizontal = thumbW / 2),
        ) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = trackBg, cornerRadius = radius)
            val activeW = (size.width * fraction).coerceIn(0f, size.width)
            if (activeW > 0f) {
                drawRoundRect(
                    color = activeStart,
                    size = Size(activeW, size.height),
                    cornerRadius = radius,
                )
            }
        }
        val travelPx = (widthPx - thumbWPx).coerceAtLeast(0f)
        val thumbOffsetX = (travelPx * fraction).roundToInt()
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX, 0) }
                .size(width = thumbW * thumbScale, height = thumbH * thumbScale)
                .clip(CircleShape)
                .background(
                    if (enabled) Color.White else Color.White.copy(alpha = 0.72f),
                    CircleShape,
                )
                .border(
                    width = 1.dp,
                    color = if (colors.isNightMode) Color.Black.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.16f),
                    shape = CircleShape,
                ),
        )
    }
}

/**
 * Circular Liquid Glass check indicator replacing sharp Material square checkboxes.
 */
@Composable
fun GlassCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = ExtendedTheme.colors
    val fill by animateColorAsState(
        targetValue = when {
            !enabled && checked -> colors.textDisabled
            checked -> colors.accent
            else -> Color.Transparent
        },
        animationSpec = LocalMotionConfig.current.selection(),
        label = "checkboxFill",
    )
    val ring by animateColorAsState(
        targetValue = when {
            checked -> Color.Transparent
            !enabled -> colors.textDisabled.copy(alpha = 0.45f)
            else -> colors.textSecondary.copy(alpha = 0.45f)
        },
        animationSpec = LocalMotionConfig.current.selection(),
        label = "checkboxRing",
    )
    val checkAlpha by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = LocalMotionConfig.current.selection(),
        label = "checkboxMark",
    )
    val interactive = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onCheckedChange,
        )
    } else {
        Modifier.semantics { stateDescription = if (checked) "已选中" else "未选中" }
    }
    Box(
        modifier = modifier
            .size(Dimens.MinTouchTarget)
            .then(interactive),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(fill, CircleShape)
                .then(if (ring != Color.Transparent) Modifier.border(1.5.dp, ring, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (checkAlpha > 0.01f) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    val path = Path().apply {
                        moveTo(size.width * 0.16f, size.height * 0.52f)
                        lineTo(size.width * 0.42f, size.height * 0.78f)
                        lineTo(size.width * 0.86f, size.height * 0.24f)
                    }
                    drawPath(
                        path = path,
                        color = colors.onAccent.copy(alpha = checkAlpha),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}

/**
 * Unified Liquid Glass modal dialog with smooth 28dp squircle corners, directional specular rim,
 * consistent title + top-right close button, scrollable body, and harmonized footer actions.
 */
@Composable
fun GlassDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    dismissEnabled: Boolean = true,
    scrollable: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    val motion = LocalMotionConfig.current
    val enterProgress = remember { androidx.compose.animation.core.Animatable(if (motion.instant) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(motion.mode) {
        if (motion.instant) {
            enterProgress.snapTo(1f)
        } else {
            enterProgress.animateTo(1f, if (motion.reduceMotion) motion.fadeIn() else motion.present())
        }
    }
    Dialog(
        onDismissRequest = { if (dismissEnabled) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val dialogShape = remember { SmoothCornerShape(24.dp) }
        Column(
            modifier = modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
                .heightIn(max = 640.dp)
                .graphicsLayer {
                    val p = enterProgress.value.coerceIn(0f, 1f)
                    alpha = p
                    if (!motion.reduceMotion) {
                        val s = 0.90f + 0.10f * p
                        scaleX = s
                        scaleY = s
                        translationY = (1f - p) * 18.dp.toPx()
                    }
                }
                .translucentGlass(
                    shape = dialogShape,
                    alpha = 0.94f,
                    blur = 20.dp,
                    borderWidth = 0.5.dp,
                    elevation = 10.dp,
                )
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = TextStyles.title,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                GlassIconButton(
                    icon = BiliIcons.Close,
                    contentDescription = "关闭",
                    enabled = dismissEnabled,
                    onClick = onDismiss,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
            if (actions != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

/**
 * Unified dropdown row with optional leading icon, accent active tint, and clean check indicator.
 */
@Composable
fun GlassDropdownItem(
    text: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    destructive: Boolean = false,
    leadingIcon: ImageVector? = null,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val contentColor = when {
        destructive -> colors.warning
        selected -> colors.accent
        else -> colors.text
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.Overlay,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(17.dp),
            )
        }
        Text(
            text = text,
            style = TextStyles.bodyCompact.copy(
                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = BiliIcons.Check,
                contentDescription = "已选中",
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Unified Liquid Glass confirmation dialog built on [GlassDialog].
 */
@Composable
fun GlassConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "取消",
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            GlassButton(
                text = dismissText,
                onClick = onDismiss,
                prominent = false,
            )
            GlassButton(
                text = confirmText,
                onClick = onConfirm,
                enabled = confirmEnabled,
                prominent = true,
                destructive = destructive,
            )
        },
    ) {
        if (message.isNotBlank()) {
            Text(
                text = message,
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
            )
        }
        extraContent?.invoke(this)
    }
}

/**
 * HyperOS 4 style floating popover menu anchored to a top-right trigger button.
 * Scales and fades smoothly out of the top-right anchor (`TransformOrigin(0.92f, 0.04f)`).
 */
@Composable
fun GlassAnchoredPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopEnd,
    offset: DpOffset = DpOffset(0.dp, 44.dp),
    minWidth: androidx.compose.ui.unit.Dp = 152.dp,
    maxWidth: androidx.compose.ui.unit.Dp = 240.dp,
    maxHeight: androidx.compose.ui.unit.Dp = 420.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val motion = LocalMotionConfig.current
    val density = LocalDensity.current
    val enterProgress = remember { androidx.compose.animation.core.Animatable(if (motion.instant) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(motion.mode) {
        if (motion.instant) {
            enterProgress.snapTo(1f)
        } else {
            enterProgress.animateTo(1f, if (motion.reduceMotion) motion.fadeIn() else motion.present())
        }
    }
    val offsetXPx = with(density) { offset.x.roundToPx() }
    val offsetYPx = with(density) { offset.y.roundToPx() }
    val pivotX = if (alignment == Alignment.TopStart) 0.08f else 0.92f
    val popoverShape = remember { SmoothCornerShape(20.dp) }
    Popup(
        alignment = alignment,
        offset = IntOffset(offsetXPx, offsetYPx),
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = modifier
                .width(IntrinsicSize.Max)
                .widthIn(min = minWidth, max = maxWidth)
                .heightIn(max = maxHeight)
                .graphicsLayer {
                    val p = enterProgress.value.coerceIn(0f, 1f)
                    alpha = p
                    if (!motion.reduceMotion) {
                        val s = 0.72f + 0.28f * p
                        scaleX = s
                        scaleY = s
                        translationY = (1f - p) * (-6.dp.toPx())
                        transformOrigin = TransformOrigin(pivotX, 0.04f)
                    }
                }
                .translucentGlass(
                    shape = popoverShape,
                    alpha = 0.92f,
                    blur = 18.dp,
                    borderWidth = 0.5.dp,
                    elevation = 8.dp,
                )
                .padding(vertical = 6.dp),
            content = content,
        )
    }
}

@Composable
fun GlassPopoverItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    showDivider: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.Overlay,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = text,
                    style = TextStyles.body.copy(
                        fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                    ),
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = BiliIcons.Check,
                    contentDescription = "已选中",
                    tint = colors.text,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(0.5.dp)
                    .background(colors.divider),
            )
        }
    }
}

/**
 * Unified soft-light glass dropdown menu sharing the exact same surface, corner geometry,
 * and spring anchor animation as [GlassAnchoredPopover].
 */
@Composable
fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 40.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassAnchoredPopover(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        alignment = Alignment.TopEnd,
        offset = offset,
        content = content,
    )
}

/**
 * Unified minimal icon+text action button used in channel sub-headers (Hot, Category, Bangumi, Cinema).
 */
@Composable
fun GlassToolAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    selected: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val tint = if (selected) colors.text else colors.textSecondary
    Row(
        modifier = modifier
            .pressScale(interaction)
            .clip(Corners.sm)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.sm),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (selected) colors.text else colors.text.copy(alpha = 0.78f),
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            style = TextStyles.label.copy(
                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
            ),
            color = if (selected) colors.text else tint,
            maxLines = 1,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

/**
 * Inline frosted Liquid Glass segmented pill switcher (used for Detail tabs, sub-filters, etc.).
 */
@Composable
fun GlassSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 14.dp,
    minHeight: androidx.compose.ui.unit.Dp = 38.dp,
) {
    val colors = ExtendedTheme.colors
    val softGlass = ExtendedTheme.visualStyle == VisualStyle.SoftGlass
    val trackFill = if (softGlass) {
        colors.text.copy(alpha = if (colors.isNightMode) 0.055f else 0.045f)
    } else {
        Color.Transparent
    }
    val trackRim = when {
        !softGlass -> colors.divider
        colors.isNightMode -> Color.White.copy(alpha = 0.12f)
        else -> Color.Black.copy(alpha = 0.07f)
    }
    Row(
        modifier = modifier
            .clip(Corners.full)
            .then(if (trackFill.alpha > 0f) Modifier.background(trackFill, Corners.full) else Modifier)
            .border(if (softGlass) 0.5.dp else 0.75.dp, trackRim, Corners.full)
            .padding(3.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val pillBg by animateColorAsState(
                targetValue = when {
                    !selected -> Color.Transparent
                    !softGlass -> colors.invertChip
                    colors.isNightMode -> Color.White.copy(alpha = 0.15f)
                    else -> Color.White
                },
                animationSpec = LocalMotionConfig.current.selection(),
                label = "segBg",
            )
            val pillRim by animateColorAsState(
                targetValue = when {
                    !selected || !softGlass -> Color.Transparent
                    colors.isNightMode -> Color.White.copy(alpha = 0.22f)
                    else -> Color.Black.copy(alpha = 0.06f)
                },
                animationSpec = LocalMotionConfig.current.selection(),
                label = "segRim",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) {
                    if (softGlass) colors.text else colors.onInvertChip
                } else {
                    colors.textSecondary
                },
                animationSpec = LocalMotionConfig.current.selection(),
                label = "segText",
            )
            Box(
                modifier = Modifier
                    .heightIn(min = minHeight)
                    .pressScale(interaction)
                    .clip(Corners.full)
                    .background(pillBg, Corners.full)
                    .then(if (pillRim.alpha > 0f) Modifier.border(0.5.dp, pillRim, Corners.full) else Modifier)
                    .selectable(
                        selected = selected,
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(Corners.full),
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = horizontalPadding, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = TextStyles.label.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = textColor,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Unified recessed Liquid Glass text field with focus-reactive specular accent rim.
 */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 4,
    minHeight: androidx.compose.ui.unit.Dp = 44.dp,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = ExtendedTheme.colors
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clip(Corners.md)
            .background(colors.inset, Corners.md)
            .then(
                if (focused) {
                    Modifier.border(1.dp, colors.text.copy(alpha = 0.40f), Corners.md)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
                maxLines = if (singleLine) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            maxLines = maxLines,
            textStyle = TextStyles.bodyCompact.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
        )
    }
}
