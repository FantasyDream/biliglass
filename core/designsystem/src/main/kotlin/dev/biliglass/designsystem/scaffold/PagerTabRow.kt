package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.layout.Box
import dev.biliglass.designsystem.theme.MotionConfig
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.Text
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.text.font.FontWeight
import dev.biliglass.designsystem.theme.TextStyles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class PagerTabSpan(val start: Float, val width: Float)

/** Interpolated tab bounds. Positions outside the row clamp to its first or last tab. */
internal class PagerTabSpans {
    var starts by mutableStateOf(IntArray(0))
        private set
    var widths by mutableStateOf(IntArray(0))
        private set

    fun update(index: Int, start: Int, width: Int) {
        if (index < 0 || start < 0 || width <= 0) return
        if (starts.getOrNull(index) == start && widths.getOrNull(index) == width) return
        val size = maxOf(starts.size, widths.size, index + 1)
        val newStarts = IntArray(size) { i -> if (i == index) start else starts.getOrElse(i) { -1 } }
        val newWidths = IntArray(size) { i -> if (i == index) width else widths.getOrElse(i) { -1 } }
        starts = newStarts
        widths = newWidths
    }

    fun at(position: Float): PagerTabSpan {
        val count = minOf(starts.size, widths.size)
        if (count == 0 || starts.any { it < 0 } || widths.any { it <= 0 }) {
            return PagerTabSpan(0f, 0f)
        }
        val p = position.coerceIn(0f, (count - 1).toFloat())
        val from = floor(p).toInt().coerceIn(0, count - 1)
        val to = (from + 1).coerceAtMost(count - 1)
        val fraction = if (from == to) 0f else p - from
        return PagerTabSpan(
            start = lerp(starts[from].toFloat(), starts[to].toFloat(), fraction),
            width = lerp(widths[from].toFloat(), widths[to].toFloat(), fraction),
        )
    }
}

/** Visual emphasis for a tab at [index] while the pager moves continuously through [position]. */
fun pagerTabEmphasis(index: Int, position: Float, pageCount: Int): Float {
    if (pageCount <= 0 || index !in 0 until pageCount) return 0f
    val p = position.coerceIn(0f, (pageCount - 1).toFloat())
    return (1f - abs(p - index)).coerceIn(0f, 1f)
}

/** Pager position used by the tab underline, clamped to the available page range. */
fun pagerTabPosition(currentPage: Int, offsetFraction: Float, pageCount: Int): Float {
    if (pageCount <= 0) return 0f
    val last = (pageCount - 1).toFloat()
    val page = currentPage.coerceIn(0, pageCount - 1).toFloat()
    return (page + offsetFraction).coerceIn(0f, last)
}

/**
 * Equal-width tab row whose underline and text emphasis continuously follow a pager without
 * committing the selected semantics before the pager settles. Cancellation therefore returns
 * both indicators to the committed tab automatically.
 */
@Composable
fun PagerTabRow(
    tabCount: Int,
    selectedIndex: Int,
    pagerPosition: () -> Float,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 12.dp,
    tabPadding: Dp = 12.dp,
    indicatorWidth: Dp = 16.dp,
    indicatorHeight: Dp = 2.5.dp,
    indicatorBottomPadding: Dp = 4.dp,
    indicatorColor: Color = ExtendedTheme.colors.text,
    tabTag: (Int) -> String? = { null },
    tabModifier: (Int, Boolean) -> Modifier = { _, _ -> Modifier },
    tab: @Composable (index: Int, selected: Boolean, emphasis: Float) -> Unit,
) {
    require(tabCount >= 0) { "tabCount must not be negative" }
    val spans = remember { PagerTabSpans() }
    val density = LocalDensity.current
    val position = pagerPosition().coerceIn(0f, (tabCount - 1).coerceAtLeast(0).toFloat())
    val lineWidthPx = with(density) { indicatorWidth.toPx() }
    val lineHeightPx = with(density) { indicatorHeight.toPx() }
    val bottomPaddingPx = with(density) { indicatorBottomPadding.toPx() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .selectableGroup()
            .drawBehind {
                val span = spans.at(position)
                if (span.width <= 0f || lineHeightPx <= 0f) return@drawBehind
                val lineWidth = minOf(lineWidthPx, span.width)
                val x = span.start + (span.width - lineWidth) / 2f
                val y = (size.height - bottomPaddingPx - lineHeightPx).coerceAtLeast(0f)
                drawRoundRect(
                    color = indicatorColor,
                    topLeft = Offset(x, y),
                    size = Size(lineWidth, lineHeightPx),
                    cornerRadius = CornerRadius(lineHeightPx / 2f),
                )
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(tabCount) { index ->
            val selected = index == selectedIndex
            val tag = tabTag(index)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(PagerTabRowHeight)
                    .onGloballyPositioned { coordinates ->
                        spans.update(
                            index = index,
                            start = coordinates.positionInParent().x.roundToInt(),
                            width = coordinates.size.width,
                        )
                    }
                    .clip(Corners.sm)
                    .selectable(selected = selected, role = Role.Tab) { onSelect(index) }
                    .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                    .padding(horizontal = tabPadding)
                    .then(tabModifier(index, selected)),
                contentAlignment = Alignment.Center,
            ) {
                tab(index, selected, pagerTabEmphasis(index, position, tabCount))
            }
        }
    }

}

val PagerTabRowHeight = 48.dp

private val TabEase = CubicBezierEasing(0.22f, 0f, 0.18f, 1f)

/** Only tapped destinations animate. Direct drags keep the pager’s native gesture physics. */
suspend fun PagerState.selectTabPage(index: Int, motion: MotionConfig) {
    if (motion.reduceMotion) {
        scrollToPage(index)
    } else {
        val duration = if (abs(index - currentPage) <= 1) 285 else 340
        animateScrollToPage(index, animationSpec = tween(duration, easing = TabEase))
    }
}

@Composable
fun PagerTabLabel(label: String, emphasis: Float) {
    val colors = ExtendedTheme.colors
    val scale = 0.94f + 0.06f * emphasis
    Text(
        text = label,
        style = TextStyles.body.copy(
            fontWeight = if (emphasis >= 0.5f) FontWeight.SemiBold else FontWeight.Normal,
        ),
        color = lerpColor(colors.textSecondary, colors.text, emphasis),
        maxLines = 1,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = 0.72f + 0.28f * emphasis
        },
    )
}
