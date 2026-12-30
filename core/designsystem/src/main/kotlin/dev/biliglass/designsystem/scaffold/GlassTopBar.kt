package dev.biliglass.designsystem.scaffold

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.glass.BarButtons
import dev.biliglass.designsystem.glass.LocalBarButtons
import dev.biliglass.designsystem.glass.TopBarEdgeExtend
import dev.biliglass.designsystem.glass.TopBarEdgeReveal
import dev.biliglass.designsystem.glass.classicBarGlass
import dev.biliglass.designsystem.glass.floatingGlass
import dev.biliglass.designsystem.glass.topBarGlass
import dev.biliglass.designsystem.glass.lensTarget
import dev.biliglass.designsystem.theme.SmoothCornerShape
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val GlassTopBarRowHeight = 56.dp
val GlassTopBarItemHeight = 48.dp
const val TopBarCompactScale = 0.78f
const val TopBarCompactHeightFraction = 0.62f
private val TopBarRowPadding = 16.dp
private val TopBarCapsule = SmoothCornerShape.Capsule
private val TopBarBrowsingEdge = 8.dp
private val TopBarCompactBrowsingEdge = 12.dp

internal data class BrowsingTopBarCompactLayout(
    val scale: Float,
    val visibleRowHeight: Float,
    val translationY: Float,
    val pivotFractionY: Float,
    val backgroundHeight: Int,
)

internal fun computeBrowsingTopBarCompactLayout(
    statusBarTop: Int,
    rowHeight: Int,
    pinnedHeight: Int,
    shrinkFraction: Float,
    expandedExtendPx: Float,
    compactExtendPx: Float,
): BrowsingTopBarCompactLayout {
    val t = shrinkFraction.coerceIn(0f, 1f)
    val safeRow = rowHeight.coerceAtLeast(0).toFloat()
    val safePinned = pinnedHeight.coerceAtLeast(0).toFloat()
    val scale = lerp(1f, TopBarCompactScale, t)
    val compactRow = safeRow * TopBarCompactHeightFraction
    val visibleRow = lerp(safeRow, compactRow, t)
    val visiblePinned = safePinned * (1f - t)
    val translationY = -(safeRow - visibleRow) / 2f
    val foregroundHeight = statusBarTop + safeRow
    val pivotFractionY = if (foregroundHeight > 0f) {
        (statusBarTop + safeRow / 2f) / foregroundHeight
    } else {
        0.5f
    }
    val extend = lerp(expandedExtendPx, compactExtendPx, t)
    val backgroundHeight = (statusBarTop + visibleRow + visiblePinned + extend)
        .roundToInt()
        .coerceAtLeast(0)
    return BrowsingTopBarCompactLayout(
        scale = scale,
        visibleRowHeight = visibleRow,
        translationY = translationY,
        pivotFractionY = pivotFractionY,
        backgroundHeight = backgroundHeight,
    )
}

internal fun PageScrollState?.browsingGlass(revealPx: Float, returnProgress: Float): Float {
    if (this == null || revealPx <= 0f) return 0f
    val edge = edge(revealPx) ?: return 0f
    return edge.coerceIn(0f, 1f)
}


private val EmptyTopBarActions: @Composable RowScope.() -> Unit = {}

private enum class TopBarLayer { Background, Foreground, Pinned }

/**
 * A top bar that floats over the content of a [GlassScaffold], from the top edge of the screen.
 * Its background blurs the content behind it, strongest at the top, and fades out within the bar
 * to nothing at its bottom edge instead of ending at a hard line. Double-tapping the bar scrolls
 * the page to the top. Adapted from Oolong `GlassTopBar.kt` (GPL v3).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassTopBar(
    title: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = EmptyTopBarActions,
    actionsInCapsule: Boolean = true,
    centerTitle: Boolean = false,
    hiddenFraction: () -> Float = { 0f },
    pinnedOffset: () -> Int = { 0 },
    pinnedCollapsePx: () -> Int = { 0 },
    glassButtons: Boolean = false,
    pinnedContent: (@Composable ColumnScope.() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
    browsingEdge: Boolean = false,
    browsingHidePx: (() -> Float)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val largeTitle = LocalLargeTitle.current
    val scrollEdge = LocalPageScroll.current
    val largeTitleProgress = largeTitle?.let { rememberScrollProgress(0f..it.height.toFloat(), snapping = true) }
    val statusBar = WindowInsets.statusBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout)
    val classic = LocalChromeStyle.current == ChromeStyle.Classic
    val density = LocalDensity.current
    val revealPx = with(density) { TopBarEdgeReveal.toPx() }
    val glassAlways = glassButtons || largeTitle != null
    val browsingBar = browsingEdge && !classic
    val barButtons = remember(scrollEdge, revealPx, glassAlways, browsingBar) {
        BarButtons(browsing = browsingBar) {
            when {
                browsingBar -> scrollEdge.browsingGlass(revealPx, 0f)
                glassAlways -> 1f
                else -> scrollEdge?.edge(revealPx) ?: 0f
            }
        }
    }
    Layout(
        content = {
            Box(
                modifier = Modifier
                    .layoutId(TopBarLayer.Background)
                    .then(
                        when {
                            classic -> Modifier.classicBarGlass(top = true)
                            browsingEdge -> Modifier.lensTarget().topBarGlass(edgeExtend = TopBarBrowsingEdge)
                            else -> Modifier.lensTarget().topBarGlass()
                        }
                    ),
            )
            CompositionLocalProvider(LocalOnClassicBar provides classic, LocalBarButtons provides if (classic) null else barButtons) {
                Column(
                    modifier = Modifier
                        .layoutId(TopBarLayer.Foreground)
                        .fillMaxWidth()
                        .pointerInput(scrollEdge) {
                            detectTapGestures(onDoubleTap = { coroutineScope.launch { scrollEdge?.scrollToTop() } })
                        }
                        .windowInsetsPadding(statusBar.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                ) {
                    if (title != null) {
                        Box(
                            modifier = Modifier
                                .then(
                                    if (scrollEdge != null) {
                                        Modifier.onGloballyPositioned {
                                            val row = scrollEdge.boundsOf(it)
                                            scrollEdge.barRowTop = row.top
                                            scrollEdge.barRowBottom = row.bottom
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .fillMaxWidth()
                                .height(GlassTopBarRowHeight)
                                .padding(horizontal = TopBarRowPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (centerTitle) {
                                ProvideTextStyle(value = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold)) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .semantics(mergeDescendants = true) { heading() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        title()
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    if (navigationIcon != null) {
                                        Box(modifier = Modifier.floatingGlass(TopBarCapsule, pressable = false)) { navigationIcon() }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (actions !== EmptyTopBarActions) {
                                        if (actionsInCapsule) {
                                            Row(
                                                modifier = Modifier.floatingGlass(TopBarCapsule),
                                                verticalAlignment = Alignment.CenterVertically,
                                                content = actions,
                                            )
                                        } else {
                                            CompositionLocalProvider(LocalBarButtons provides null) {
                                                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    if (navigationIcon != null) {
                                        Box(modifier = Modifier.floatingGlass(TopBarCapsule, pressable = false)) { navigationIcon() }
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    ProvideTextStyle(value = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold)) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .semantics(mergeDescendants = true) { heading() },
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            if (largeTitleProgress == null) {
                                                title()
                                            } else {
                                                Box(modifier = Modifier.matchedGeometry(LargeTitleAnchor, largeTitleProgress)) { title() }
                                            }
                                        }
                                    }
                                    if (actions !== EmptyTopBarActions) {
                                        if (actionsInCapsule) {
                                            Row(
                                                modifier = Modifier.floatingGlass(TopBarCapsule),
                                                verticalAlignment = Alignment.CenterVertically,
                                                content = actions,
                                            )
                                        } else {
                                            CompositionLocalProvider(LocalBarButtons provides null) {
                                                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    content?.invoke(this)
                }
                if (pinnedContent != null) {
                    Column(
                        modifier = Modifier
                            .layoutId(TopBarLayer.Pinned)
                            .windowInsetsPadding(statusBar.only(WindowInsetsSides.Horizontal)),
                        content = pinnedContent,
                    )
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val foreground = measurables.first { it.layoutId == TopBarLayer.Foreground }.measure(loose)
        val pinned = measurables.firstOrNull { it.layoutId == TopBarLayer.Pinned }?.measure(loose)
        val barWidth = maxOf(foreground.width, pinned?.width ?: 0)
        val height = foreground.height + (pinned?.height ?: 0)
        val statusBarTop = statusBar.getTop(this)
        val extendPx = when {
            classic -> 0f
            browsingEdge -> TopBarBrowsingEdge.toPx()
            else -> TopBarEdgeExtend.toPx()
        }
        val compactExtendPx = if (classic) 0f else TopBarCompactBrowsingEdge.toPx()
        val background = measurables.first { it.layoutId == TopBarLayer.Background }
        val hideByPx = browsingHidePx
        if (hideByPx != null || browsingEdge) {
            val rowHeight = (foreground.height - statusBarTop).coerceAtLeast(0)
            val pinnedHeight = pinned?.height ?: 0
            val rowsHeight = rowHeight + pinnedHeight
            val pinnedCollapse = if (pinnedHeight > 0) pinnedCollapsePx().coerceIn(0, pinnedHeight) else 0
            val pinnedCollapseFrac = if (pinnedHeight > 0) pinnedCollapse / pinnedHeight.toFloat() else 0f
            val shrinkFraction = if (hideByPx != null) {
                if (rowsHeight > 0) (hideByPx() / rowsHeight.toFloat()).coerceIn(0f, 1f) else 0f
            } else {
                hiddenFraction().coerceIn(0f, 1f)
            }
            val compact = computeBrowsingTopBarCompactLayout(
                statusBarTop = statusBarTop,
                rowHeight = rowHeight,
                pinnedHeight = (pinnedHeight - pinnedCollapse).coerceAtLeast(0),
                shrinkFraction = shrinkFraction,
                expandedExtendPx = extendPx,
                compactExtendPx = compactExtendPx,
            )
            val backgroundPlaceable = background.measure(
                Constraints.fixed(barWidth, compact.backgroundHeight),
            )
            layout(barWidth, height) {
                val offset = pinnedOffset().coerceAtLeast(0)
                backgroundPlaceable.place(0, 0)
                foreground.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0.5f, compact.pivotFractionY)
                    scaleX = compact.scale
                    scaleY = compact.scale
                    translationY = compact.translationY
                }
                if (pinned != null && shrinkFraction < 0.999f && pinnedCollapseFrac < 0.999f) {
                    pinned.placeWithLayer(
                        0,
                        (statusBarTop + compact.visibleRowHeight).roundToInt() + offset - pinnedCollapse,
                    ) {
                        alpha = (1f - shrinkFraction) * (1f - pinnedCollapseFrac)
                    }
                }
            }
        } else {
            val hiddenFrac = hiddenFraction()
            val hidden = ((foreground.height - statusBarTop) * hiddenFrac).roundToInt()
            val pinnedHeight = pinned?.height ?: 0
            val pinnedCollapse = if (pinnedHeight > 0) pinnedCollapsePx().coerceIn(0, pinnedHeight) else 0
            val pinnedCollapseFrac = if (pinnedHeight > 0) pinnedCollapse / pinnedHeight.toFloat() else 0f
            val backgroundHeight = (
                foreground.height + (pinnedHeight - pinnedCollapse).coerceAtLeast(0) - hidden +
                    (extendPx * (if (pinned == null) 1f - hiddenFrac else 1f)).roundToInt()
                ).coerceAtLeast(0)
            val backgroundPlaceable = background.measure(Constraints.fixed(barWidth, backgroundHeight))
            layout(barWidth, height) {
                val offset = pinnedOffset().coerceAtLeast(0)
                backgroundPlaceable.place(0, 0)
                if (hiddenFrac < 0.999f) foreground.placeWithLayer(0, -hidden) { alpha = 1f - hiddenFrac }
                if (pinned != null && pinnedCollapseFrac < 0.999f) {
                    pinned.placeWithLayer(0, foreground.height - hidden + offset - pinnedCollapse) {
                        alpha = 1f - pinnedCollapseFrac
                    }
                }
            }
        }
    }
}
