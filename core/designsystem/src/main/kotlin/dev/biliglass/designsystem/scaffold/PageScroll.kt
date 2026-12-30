package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.theme.Motion
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlin.math.PI
import kotlin.math.abs

internal fun interface ScrollObserver {
    fun onScroll(consumedY: Float, availableY: Float)
    fun onScrollEnd() {}
}

/**
 * How a page's content is scrolling, for everything on the page that changes with it.
 * Adapted from Oolong `ui/designsystem/PageScroll.kt` (GPL v3).
 */
@Stable
class PageScrollState internal constructor() {
    internal class Source(val scrolled: () -> Int, val scrollable: ScrollableState?, val toTop: (suspend () -> Unit)?) {
        var start by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    }

    private val sources = mutableStateListOf<Source>()
    private val directed = mutableListOf<DirectedProgress>()
    private val observers = mutableListOf<ScrollObserver>()

    internal fun add(progress: DirectedProgress) = directed.add(progress)
    internal fun remove(progress: DirectedProgress) = directed.remove(progress)
    internal fun addObserver(observer: ScrollObserver) = observers.add(observer)
    internal fun removeObserver(observer: ScrollObserver) = observers.remove(observer)

    internal val scrollWatcher = object : NestedScrollConnection {
        // Count inertia only after a vertical user gesture on this page.
        private var verticalGesture = false

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            directed.toList().forEach { it.onScroll(consumed.y, available.y) }
            if (source == NestedScrollSource.UserInput && (consumed.y != 0f || available.y != 0f)) {
                verticalGesture = true
            }
            if (verticalGesture) observers.toList().forEach { it.onScroll(consumed.y, available.y) }
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity =
            if (snapFling(-available.y)) available else Velocity.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            directed.toList().forEach { it.onScrollEnd() }
            if (verticalGesture) {
                verticalGesture = false
                observers.toList().forEach { it.onScrollEnd() }
            }
            return Velocity.Zero
        }
    }

    internal var flingDecay: DecayAnimationSpec<Float>? = null

    private suspend fun snapFling(velocity: Float): Boolean {
        val source = inView ?: return false
        val scrollable = source.scrollable ?: return false
        val decay = flingDecay ?: return false
        val scrolled = source.scrolled()
        if (scrolled >= FarScroll) return false
        val from = scrolled.toFloat()
        val end = decay.calculateTargetValue(from, velocity)
        val range = snapRanges.firstOrNull { end > it.start && end < it.endInclusive } ?: return false
        val target = if (end - range.start < range.endInclusive - end) range.start else range.endInclusive
        val most = SettleOmega * abs(target - from)
        val speed = velocity.coerceIn(-most, most)
        scrollable.scroll {
            var last = from
            animate(from, target, speed, Motion.settle()) { value, _ ->
                scrollBy(value - last)
                last = value
            }
        }
        return true
    }

    internal var originX by mutableFloatStateOf(0f)
    internal fun add(source: Source) = sources.add(source)
    internal fun remove(source: Source) = sources.remove(source)
    internal val inView: Source? get() = sources.minByOrNull { abs(it.start) }

    suspend fun scrollToTop() {
        inView?.toTop?.invoke()
    }

    val scrolled: Int?
        get() = blended { it.coerceAtMost(FarScroll).toFloat() }?.toInt()

    fun blended(of: (Int) -> Float): Float? = blended(of, ::lerp)

    fun edge(reveal: Float): Float? = blended({ (it / reveal).coerceIn(0f, 1f) }) { first, second, share ->
        val inView = if (first > second) 1f - share else share
        val low = minOf(first, second)
        low + (maxOf(first, second) - low) * smoothStep(inView / EdgeLeave)
    }

    private inline fun blended(
        of: (Int) -> Float,
        join: (first: Float, second: Float, share: Float) -> Float,
    ): Float? {
        val count = sources.size
        if (count == 0) return null
        if (count == 1) return of(sources[0].scrolled())
        var a: Source? = null
        var aAbs = Float.POSITIVE_INFINITY
        var b: Source? = null
        var bAbs = Float.POSITIVE_INFINITY
        for (i in 0 until count) {
            val s = sources[i]
            val d = abs(s.start)
            if (d < aAbs) {
                b = a
                bAbs = aAbs
                a = s
                aAbs = d
            } else if (d < bAbs) {
                b = s
                bAbs = d
            }
        }
        val first = a ?: return null
        val aValue = of(first.scrolled())
        if (b == null || first.start == 0f) return aValue
        val span = aAbs + bAbs
        if (span <= 0f) return aValue
        return join(aValue, of(b.scrolled()), aAbs / span)
    }

    internal var frame: LayoutCoordinates? = null

    internal fun boundsOf(coordinates: LayoutCoordinates): Rect {
        val frame = frame?.takeIf { it.isAttached } ?: return coordinates.boundsInWindow(clipBounds = false)
        return frame.localBoundingBoxOf(coordinates, clipBounds = false)
    }

    internal var barRowTop by mutableFloatStateOf(Float.NaN)
    internal var barRowBottom by mutableFloatStateOf(Float.NaN)
    internal val anchors = mutableStateMapOf<Any, Rect>()
    private val snapRanges = mutableStateListOf<ClosedFloatingPointRange<Float>>()
    internal fun addSnapRange(range: ClosedFloatingPointRange<Float>) = snapRanges.add(range)
    internal fun removeSnapRange(range: ClosedFloatingPointRange<Float>) = snapRanges.remove(range)

    internal suspend fun settle() {
        snapshotFlow { inView }.collectLatest { source ->
            val scrollable = source?.scrollable ?: return@collectLatest
            snapshotFlow { scrollable.isScrollInProgress }.filter { !it }.collect {
                val scrolled = source.scrolled().toFloat()
                val range = snapRanges.firstOrNull { scrolled > it.start && scrolled < it.endInclusive }
                    ?: return@collect
                val target = if (scrolled - range.start < range.endInclusive - scrolled) range.start else range.endInclusive
                scrollable.animateScrollBy(target - scrolled, Motion.dismiss())
            }
        }
    }
}

private const val EdgeLeave = 0.3f
private fun smoothStep(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
private const val SettleOmega = 2 * PI.toFloat() / 0.4f
private const val FarScroll = 1 shl 14

val LocalPageScroll = compositionLocalOf<PageScrollState?> { null }

@Composable
fun rememberPageScrollState(): PageScrollState = remember { PageScrollState() }

@Composable
fun Modifier.pageScroll(
    scrollable: ScrollableState?,
    toTop: (suspend () -> Unit)? = null,
    scrolled: () -> Int,
): Modifier {
    val state = LocalPageScroll.current ?: return this
    val source = remember(state, scrollable) { PageScrollState.Source(scrolled, scrollable, toTop) }
    DisposableEffect(state, source) {
        state.add(source)
        onDispose { state.remove(source) }
    }
    return onGloballyPositioned { source.start = it.positionInRoot().x - state.originX }
}

@Composable
fun Modifier.pageScroll(state: LazyListState): Modifier =
    pageScroll(state, toTop = { state.animateScrollToItem(0) }) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.let { -it.offset } ?: Int.MAX_VALUE
    }

@Composable
fun Modifier.pageScroll(state: LazyGridState): Modifier =
    pageScroll(state, toTop = { state.animateScrollToItem(0) }) {
        state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.let { -it.offset.y } ?: Int.MAX_VALUE
    }

@Composable
fun Modifier.pageScroll(state: ScrollState): Modifier =
    pageScroll(state, toTop = { state.animateScrollTo(0) }) { state.value }

@Composable
fun Modifier.verticalScrollUnderBar(state: ScrollState = rememberScrollState()): Modifier =
    pageScroll(state).verticalScroll(state)
