package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.glass.LocalBarButtons
import dev.biliglass.designsystem.glass.floatingGlass
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.pressScale
import kotlin.math.floor

val GlassTabRowHeight = 48.dp
private val TabInset = 4.dp
private val TabCapsule = SmoothCornerShape.Capsule

private class TabSpans {
    var starts by mutableStateOf(IntArray(0))
    var widths by mutableStateOf(IntArray(0))

    fun at(position: Float): Pair<Float, Float> {
        val count = starts.size
        if (count == 0) return 0f to 0f
        val p = position.coerceIn(0f, (count - 1).toFloat())
        val from = floor(p).toInt()
        val to = (from + 1).coerceAtMost(count - 1)
        val fraction = p - from
        return lerp(starts[from].toFloat(), starts[to].toFloat(), fraction) to lerp(widths[from].toFloat(), widths[to].toFloat(), fraction)
    }
}

private const val BubbleAlpha = 0.12f

/**
 * Tabs on a floating glass capsule. The chosen tab sits in a bubble; with [pagerState] the bubble
 * follows the pages as they are swiped. Adapted from Oolong `GlassTabRow.kt` (GPL v3).
 */
@Composable
fun GlassTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    pagerState: PagerState? = null,
    onSelect: ((Int) -> Unit)? = null,
    fill: Boolean = false,
    tabs: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    val motion = LocalMotionConfig.current
    val spans = remember { TabSpans() }
    val animated by animateFloatAsState(selectedTabIndex.toFloat(), motion.selection(), label = "tabBubble")
    val browsingBar = LocalBarButtons.current?.takeIf { it.browsing }
    val colors = ExtendedTheme.colors
    val emphasis = colors.emphasis
    val chosen: () -> Float = { pagerState?.let { it.currentPage + it.currentPageOffsetFraction } ?: animated }
    val inset = with(androidx.compose.ui.platform.LocalDensity.current) { TabInset.roundToPx() }

    Box(modifier = modifier.height(GlassTabRowHeight)) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .then(if (fill) Modifier.fillMaxWidth() else Modifier)
                .floatingGlass(TabCapsule, barButton = browsingBar != null, insideLensTarget = true),
            contentAlignment = Alignment.CenterStart,
        ) {
            Layout(
                content = tabs,
                modifier = Modifier
                    .then(if (fill) Modifier.fillMaxWidth() else Modifier.horizontalScroll(scroll))
                    .padding(horizontal = TabInset)
                    .selectableGroup()
                    .drawBehind {
                        if (spans.starts.isEmpty()) return@drawBehind
                        val (start, width) = spans.at(chosen())
                        val glass = browsingBar?.shown?.invoke() ?: 1f
                        if (glass < 1f) {
                            val line = (width * 0.34f).coerceIn(14.dp.toPx(), 20.dp.toPx())
                            drawRoundRect(
                                color = emphasis.copy(alpha = 1f - glass),
                                topLeft = Offset(start + (width - line) / 2f, size.height - 6.dp.toPx()),
                                size = Size(line, 2.dp.toPx()),
                                cornerRadius = CornerRadius(1.dp.toPx()),
                            )
                        }
                        if (glass <= 0.01f) return@drawBehind
                        val bubbleHeight = (size.height - inset * 2).coerceAtLeast(0f)
                        drawRoundRect(
                            color = colors.text.copy(alpha = 0.08f * glass),
                            topLeft = Offset(start, inset.toFloat()),
                            size = Size(width, bubbleHeight),
                            cornerRadius = CornerRadius(bubbleHeight / 2f),
                        )
                    },
            ) { measurables, constraints ->
                val height = GlassTabRowHeight.roundToPx()
                val share = if (fill && constraints.hasBoundedWidth && measurables.isNotEmpty()) constraints.maxWidth / measurables.size else 0
                val placeables = measurables.map {
                    val width = if (fill && share > 0) share else constraints.maxWidth
                    it.measure(
                        if (fill && share > 0) {
                            Constraints(minWidth = share, maxWidth = share, minHeight = height, maxHeight = height)
                        } else {
                            Constraints(minWidth = 0, maxWidth = width, minHeight = height, maxHeight = height)
                        },
                    )
                }
                val starts = IntArray(placeables.size)
                var x = 0
                placeables.forEachIndexed { i, placeable ->
                    starts[i] = x
                    x += placeable.width
                }
                spans.starts = starts
                spans.widths = IntArray(placeables.size) { placeables[it].width }
                layout(x, height) {
                    placeables.forEachIndexed { i, placeable -> placeable.place(starts[i], 0) }
                }
            }
        }
    }

    if (!fill) {
        LaunchedEffect(selectedTabIndex) {
            withFrameNanos { }
            if (selectedTabIndex !in spans.starts.indices) return@LaunchedEffect
            val center = inset + spans.starts[selectedTabIndex] + spans.widths[selectedTabIndex] / 2
            val target = (center - scroll.viewportSize / 2).coerceIn(0, scroll.maxValue)
            if (motion.reduceMotion) scroll.scrollTo(target) else scroll.animateScrollTo(target, motion.settle())
        }
    }
}

@Composable
fun GlassTab(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selectedContentColor: Color = ExtendedTheme.colors.text,
    unselectedContentColor: Color = ExtendedTheme.colors.textSecondary,
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val color by animateColorAsState(
        if (selected) selectedContentColor else unselectedContentColor,
        LocalMotionConfig.current.selection(),
        label = "tabColor",
    )
    CompositionLocalProvider(LocalContentColor provides color, LocalContentAlpha provides 1f) {
        Row(
            modifier = modifier
                .pressScale(interactionSource)
                .widthIn(min = 48.dp)
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = PressFeedback.overlay(TabCapsule),
                    enabled = enabled,
                    role = Role.Tab,
                    onClick = onClick,
                )
                .clip(TabCapsule)
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun GlassTab(
    selected: Boolean,
    onClick: () -> Unit,
    text: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selectedContentColor: Color = ExtendedTheme.colors.text,
    unselectedContentColor: Color = ExtendedTheme.colors.textSecondary,
) {
    GlassTab(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        selectedContentColor = selectedContentColor,
        unselectedContentColor = unselectedContentColor,
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp)) { text() }
    }
}

@Composable
fun TabText(text: String, selected: Boolean, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.button
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = style.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
        Text(
            text = text,
            style = style.copy(fontWeight = if (selected) FontWeight.Bold else style.fontWeight),
            maxLines = 1,
        )
    }
}
