package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ScaffoldState
import androidx.compose.material.SnackbarHost
import androidx.compose.material.SnackbarHostState
import androidx.compose.material.Surface
import androidx.compose.material.contentColorFor
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.glass.GlassSource
import dev.biliglass.designsystem.glass.GlassTier
import dev.biliglass.designsystem.glass.LocalGlassSource
import dev.biliglass.designsystem.glass.LocalWallpaperGlass
import dev.biliglass.designsystem.glass.ProvideGlassAppearance
import dev.biliglass.designsystem.glass.currentGlassTier
import dev.biliglass.designsystem.theme.CapTextScale
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt

/** Space taken at the bottom of the screen by chrome that an ancestor floats over this subtree. */
val LocalChromePadding = staticCompositionLocalOf { PaddingValues(0.dp) }

internal val LocalSharedScaffoldGlass = staticCompositionLocalOf<GlassSource?> { null }
internal val LocalSharedHazeZIndex = staticCompositionLocalOf { 0f }
internal val LocalSuppressSharedHaze = staticCompositionLocalOf { false }

private enum class GlassScaffoldSlot { Content, TopBar, Fab, Snackbar, Floating }

/**
 * A scaffold whose content fills the whole window and scrolls behind its bars. The content is not
 * placed between the bars: it is measured at full size and receives [PaddingValues] covering the
 * bars, system bars and display cutouts. Adapted from Oolong `GlassScaffold.kt` (GPL v3).
 */
@Composable
fun GlassScaffold(
    modifier: Modifier = Modifier,
    scaffoldState: ScaffoldState = rememberScaffoldState(),
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarHost: @Composable (SnackbarHostState) -> Unit = { SnackbarHost(it) },
    backgroundColor: Color = ExtendedTheme.colors.background,
    contentColor: Color = contentColorFor(backgroundColor),
    overlay: @Composable () -> Unit = {},
    sampleContent: Boolean = true,
    shareContentHaze: Boolean = false,
    largeTitle: Boolean = false,
    pageScroll: PageScrollState = rememberPageScrollState(),
    content: @Composable (PaddingValues) -> Unit,
) {
    val density = LocalDensity.current
    val titleStyle = MaterialTheme.typography.h6.copy(fontWeight = FontWeight.Bold)
    val measurer = rememberTextMeasurer()
    val chromeStyle = LocalChromeStyle.current
    val largeTitleState = if (largeTitle && chromeStyle == ChromeStyle.Floating) {
        remember(density, titleStyle) {
            with(density) {
                LargeTitleState(
                    lineHeight = measurer.measure("首", titleStyle).size.height,
                    topPx = LargeTitleTop.toPx(),
                    bottomPx = LargeTitleBottom.toPx(),
                    startPx = LargeTitleStart.toPx(),
                )
            }
        }
    } else {
        null
    }
    val flingDecay = rememberSplineBasedDecay<Float>()
    LaunchedEffect(pageScroll) {
        pageScroll.flingDecay = flingDecay
        pageScroll.settle()
    }
    val page: @Composable (@Composable () -> Unit) -> Unit = { slot ->
        CompositionLocalProvider(LocalLargeTitle provides largeTitleState, LocalPageScroll provides pageScroll, content = slot)
    }
    val overPage: @Composable (@Composable () -> Unit) -> Unit = { slot ->
        CompositionLocalProvider(LocalLargeTitle provides null, LocalPageScroll provides null, content = slot)
    }
    val sharedParent = LocalSharedScaffoldGlass.current
    val wallpaper = LocalWallpaperGlass.current
    val ownState = rememberHazeState()
    val hazeState = sharedParent?.state ?: wallpaper ?: ownState
    val sourceKey = remember { Any() }
    val glassSource = remember(hazeState, sharedParent, wallpaper) {
        sharedParent ?: GlassSource(hazeState, sourceKey.takeIf { wallpaper != null })
    }
    val padding = remember { ScaffoldPadding() }
    val bottomBarHeightState = remember { mutableIntStateOf(0) }
    val glassTier = currentGlassTier()
    val sharedZIndex = if (sharedParent != null) LocalSharedHazeZIndex.current else 0f
    val suppressCapture = sharedParent != null && LocalSuppressSharedHaze.current
    val captureContent = sampleContent && !suppressCapture && glassTier != GlassTier.Solid
    val contentDrawsBackground = captureContent && sharedParent != null && backgroundColor.alpha > 0f
    val chromePadding = LocalChromePadding.current
    var consumedInsets by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
    val insets = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .exclude(consumedInsets)

    val chrome: @Composable (@Composable () -> Unit) -> Unit = { slot ->
        CompositionLocalProvider(LocalGlassSource provides glassSource) {
            CapTextScale { ProvideGlassAppearance(slot) }
        }
    }

    CompositionLocalProvider(LocalSnackbarHostState provides scaffoldState.snackbarHostState) {
        Surface(
            modifier = modifier
                .onConsumedWindowInsetsChanged { consumedInsets = it }
                .onGloballyPositioned {
                    pageScroll.originX = it.positionInRoot().x
                    pageScroll.frame = it
                }
                .nestedScroll(pageScroll.scrollWatcher),
            color = if (contentDrawsBackground) Color.Transparent else backgroundColor,
            contentColor = contentColor,
        ) {
            SubcomposeLayout { constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val loose = constraints.copy(minWidth = 0, minHeight = 0)

                val topBarPlaceables = subcompose(GlassScaffoldSlot.TopBar to chromeStyle) {
                    page { chrome(topBar) }
                }.map { it.measure(loose) }
                val topBarHeight = topBarPlaceables.maxOfOrNull { it.height } ?: 0

                val floatingPlaceables = subcompose(GlassScaffoldSlot.Floating) {
                    Layout(
                        contents = listOf(
                            { overPage { chrome(bottomBar) } },
                            { overPage { chrome(overlay) } },
                        ),
                    ) { (bar, over), groupConstraints ->
                        val barPlaceables = bar.map { it.measure(groupConstraints.copy(minWidth = 0, minHeight = 0)) }
                        val barHeight = barPlaceables.maxOfOrNull { it.height } ?: 0
                        bottomBarHeightState.intValue = barHeight
                        val overPlaceables = over.map { it.measure(groupConstraints) }
                        layout(groupConstraints.maxWidth, groupConstraints.maxHeight) {
                            barPlaceables.forEach { it.place(0, groupConstraints.maxHeight - barHeight) }
                            overPlaceables.forEach { it.place(0, 0) }
                        }
                    }
                }.map { it.measure(constraints) }
                val bottomBarHeight = if (floatingPlaceables.isEmpty()) 0 else bottomBarHeightState.intValue

                val top = if (topBarHeight > 0) topBarHeight else insets.getTop(this)
                val bottom = if (bottomBarHeight > 0) bottomBarHeight
                else maxOf(insets.getBottom(this), chromePadding.calculateBottomPadding().roundToPx())
                val left = insets.getLeft(this, layoutDirection)
                val right = insets.getRight(this, layoutDirection)
                val isLtr = layoutDirection == LayoutDirection.Ltr
                padding.start = (if (isLtr) left else right).toDp()
                padding.top = (top + (largeTitleState?.height ?: 0)).toDp()
                padding.end = (if (isLtr) right else left).toDp()
                padding.bottom = bottom.toDp()

                val contentPlaceables = subcompose(GlassScaffoldSlot.Content) {
                    val childShared = if (shareContentHaze) glassSource else null
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (captureContent) {
                                    Modifier.hazeSource(hazeState, zIndex = sharedZIndex, key = glassSource.key)
                                } else {
                                    Modifier
                                }
                            )
                            .then(if (contentDrawsBackground) Modifier.background(backgroundColor) else Modifier),
                    ) {
                        CompositionLocalProvider(LocalSharedScaffoldGlass provides childShared) {
                            page {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    content(padding)
                                    if (largeTitleState != null) LargeTitleAnchorBox(largeTitleState, pageScroll, padding)
                                }
                            }
                        }
                    }
                }.map { it.measure(constraints) }

                val margin = 16.dp.roundToPx()
                val fabPlaceables = subcompose(GlassScaffoldSlot.Fab) {
                    overPage { chrome(floatingActionButton) }
                }.map { it.measure(loose) }
                val fabHeight = fabPlaceables.maxOfOrNull { it.height } ?: 0
                val fabWidth = fabPlaceables.maxOfOrNull { it.width } ?: 0

                val snackbarPlaceables = subcompose(GlassScaffoldSlot.Snackbar) {
                    overPage { snackbarHost(scaffoldState.snackbarHostState) }
                }.map { it.measure(loose) }
                val snackbarHeight = snackbarPlaceables.maxOfOrNull { it.height } ?: 0
                val fabSpace = if (fabHeight > 0) fabHeight + margin else 0

                layout(width, height) {
                    contentPlaceables.forEach { it.place(0, 0) }
                    topBarPlaceables.forEach { it.place(0, 0) }
                    fabPlaceables.forEach {
                        val x = if (isLtr) width - right - margin - fabWidth else left + margin
                        it.place(x, height - bottom - margin - fabHeight)
                    }
                    snackbarPlaceables.forEach {
                        it.place((width - it.width) / 2, height - bottom - fabSpace - snackbarHeight)
                    }
                    floatingPlaceables.forEach { it.place(0, 0) }
                }
            }
        }
    }
}

internal val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

@Stable
private class ScaffoldPadding : PaddingValues {
    var start by mutableStateOf(0.dp)
    var top by mutableStateOf(0.dp)
    var end by mutableStateOf(0.dp)
    var bottom by mutableStateOf(0.dp)

    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
        if (layoutDirection == LayoutDirection.Ltr) start else end

    override fun calculateTopPadding(): Dp = top

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
        if (layoutDirection == LayoutDirection.Ltr) end else start

    override fun calculateBottomPadding(): Dp = bottom
}

@Composable
fun PaddingValues.plus(other: PaddingValues): PaddingValues {
    val base = this
    return remember(base, other) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
                base.calculateLeftPadding(layoutDirection) + other.calculateLeftPadding(layoutDirection)

            override fun calculateTopPadding(): Dp = base.calculateTopPadding() + other.calculateTopPadding()

            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
                base.calculateRightPadding(layoutDirection) + other.calculateRightPadding(layoutDirection)

            override fun calculateBottomPadding(): Dp = base.calculateBottomPadding() + other.calculateBottomPadding()
        }
    }
}

@Composable
private fun LargeTitleAnchorBox(state: LargeTitleState, page: PageScrollState, padding: ScaffoldPadding) {
    Box(
        modifier = Modifier
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(1, state.titleHeight.roundToInt()))
                layout(placeable.width, placeable.height) {
                    val top = padding.top.roundToPx() - state.height + state.topPx
                    placeable.place(state.startPx.roundToInt(), top.roundToInt())
                }
            }
            .graphicsLayer { translationY = -(page.scrolled ?: 0).coerceAtMost(state.height * 2).toFloat() }
            .matchedGeometryAnchor(LargeTitleAnchor),
    )
}
