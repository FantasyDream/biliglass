package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far along a scroll-driven change is, from 0 to 1. Read in a draw phase. */
@Stable
class ScrollProgress internal constructor(private val read: () -> Float) {
    val value: Float get() = read()

    fun fraction(range: ClosedFloatingPointRange<Float>, easing: Easing = LinearEasing): Float {
        val span = range.endInclusive - range.start
        val linear = if (span > 0f) ((value - range.start) / span).coerceIn(0f, 1f) else if (value >= range.start) 1f else 0f
        return easing.transform(linear)
    }
}

@Composable
fun rememberScrollProgress(
    range: ClosedRange<Dp>,
    snapping: Boolean = false,
    page: PageScrollState? = LocalPageScroll.current,
): ScrollProgress {
    val start = with(LocalDensity.current) { range.start.toPx() }
    val end = with(LocalDensity.current) { range.endInclusive.toPx() }
    return rememberScrollProgress(start..end, snapping, page)
}

@Composable
internal fun rememberScrollProgress(
    range: ClosedFloatingPointRange<Float>,
    snapping: Boolean,
    page: PageScrollState? = LocalPageScroll.current,
): ScrollProgress {
    if (snapping && page != null) {
        DisposableEffect(page, range) {
            page.addSnapRange(range)
            onDispose { page.removeSnapRange(range) }
        }
    }
    return remember(page, range) {
        ScrollProgress {
            val span = range.endInclusive - range.start
            page?.blended { scrolled -> if (span > 0f) ((scrolled - range.start) / span).coerceIn(0f, 1f) else 1f } ?: 0f
        }
    }
}

@Composable
fun rememberScrollProgress(anchor: Any, page: PageScrollState? = LocalPageScroll.current): ScrollProgress {
    return remember(page, anchor) {
        ScrollProgress {
            val bounds = page?.anchors?.get(anchor) ?: return@ScrollProgress 0f
            val rowTop = page.barRowTop
            val rowBottom = page.barRowBottom
            if (rowTop.isNaN() || rowBottom.isNaN()) return@ScrollProgress 0f
            val rowCenter = (rowTop + rowBottom) / 2f
            ((rowBottom - bounds.center.y) / (rowBottom - rowCenter)).coerceIn(0f, 1f)
        }
    }
}

@Composable
fun Modifier.matchedGeometryAnchor(key: Any): Modifier {
    val page = LocalPageScroll.current ?: return this
    return onGloballyPositioned { page.anchors[key] = page.boundsOf(it) }
}

@Composable
fun Modifier.matchedGeometry(key: Any, progress: ScrollProgress): Modifier {
    val page = LocalPageScroll.current ?: return this
    val own = remember { mutableStateOf(Rect.Zero) }
    return onGloballyPositioned { own.value = page.boundsOf(it) }
        .graphicsLayer {
            val anchor = page.anchors[key]
            val self = own.value
            if (anchor == null || self.height <= 0f) {
                alpha = 0f
                return@graphicsLayer
            }
            val p = progress.value
            val scale = lerp(anchor.height / self.height, 1f, p)
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = scale
            scaleY = scale
            translationX = lerp(anchor.left - self.left, 0f, p)
            translationY = lerp(anchor.top - self.top, 0f, p)
        }
}

@Composable
fun rememberScrollProgress(
    away: Dp,
    snapping: Boolean = true,
    toggle: Boolean = false,
    enabled: () -> Boolean = { true },
    page: PageScrollState? = LocalPageScroll.current,
): ScrollProgress {
    val distance = with(LocalDensity.current) { away.toPx() }
    val scope = rememberCoroutineScope()
    val currentEnabled by rememberUpdatedState(enabled)
    var savedToggle by rememberSaveable { mutableFloatStateOf(0f) }
    val progress = remember(page, distance, snapping, toggle) {
        DirectedProgress(distance, snapping, toggle, scope, initial = if (toggle) savedToggle else 0f) { currentEnabled() }
    }
    if (toggle) {
        LaunchedEffect(progress) { snapshotFlow { progress.value }.collect { savedToggle = it } }
    }
    if (page != null) {
        DisposableEffect(page, progress) {
            page.add(progress)
            onDispose { page.remove(progress) }
        }
    }
    LaunchedEffect(progress) {
        snapshotFlow { currentEnabled() }.collect { if (!it) progress.freeze() }
    }
    return remember(progress) { ScrollProgress { progress.value } }
}

internal class DirectedProgress(
    private val distance: Float,
    private val snapping: Boolean,
    private val toggle: Boolean,
    private val scope: CoroutineScope,
    initial: Float = 0f,
    private val enabled: () -> Boolean,
) {
    private var offset by mutableFloatStateOf(initial.coerceIn(0f, 1f) * distance)
    private var animating: Job? = null
    private var animatingTo = Float.NaN
    private var speed = 0f
    private var run = 0f

    val value: Float get() = if (distance > 0f) offset / distance else 0f

    private fun animateTo(target: Float) {
        if (animating?.isActive == true && animatingTo == target) return
        val from = if (animating?.isActive == true) speed else 0f
        animating?.cancel()
        if (offset == target) return
        animatingTo = target
        animating = scope.launch {
            animate(offset, target, initialVelocity = from, animationSpec = Motion.settle()) { value, velocity ->
                offset = value
                speed = velocity
            }
            speed = 0f
        }
    }

    fun reset() {
        run = 0f
        animateTo(0f)
    }

    fun freeze() {
        run = 0f
        animating?.cancel()
        animating = null
        animatingTo = Float.NaN
        speed = 0f
    }

    fun onScroll(consumed: Float, available: Float) {
        if (!enabled()) return
        if (consumed == 0f) {
            if (available > 0f) {
                run = 0f
                animateTo(0f)
            }
            return
        }
        if (toggle) {
            if ((consumed > 0f) != (run > 0f)) run = 0f
            run += consumed
            if (run < -distance) animateTo(distance) else if (run > distance) animateTo(0f)
        } else {
            animating?.cancel()
            offset = (offset - consumed).coerceIn(0f, distance)
        }
    }

    fun onScrollEnd() {
        if (!enabled()) return
        if (!toggle && snapping && offset > 0f && offset < distance) {
            animateTo(if (offset > distance / 2) distance else 0f)
        }
    }
}
