package dev.biliglass.designsystem.scaffold

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class BrowsingChromeSnapshot(
    val topHidePx: Float,
    val fold: Float,
    val merge: Float,
    val isCompact: Boolean,
)

internal data class BrowsingChromeDecision(
    val snapTopHidePx: Float? = null,
    val animateTopHidePx: Float? = null,
    val animateFold: Float? = null,
    val animateMerge: Float? = null,
    val isCompact: Boolean? = null,
)

/**
 * Pure scroll logic for the browsing chrome: same-direction accumulation, top-gate, thresholds,
 * release settling and explicit expansion. Pixel thresholds are injected by [BrowsingChromeState].
 */
internal class BrowsingChromeModel(
    var travelPx: Float,
    var hideStartPx: Float = 12f,
    var foldAtPx: Float = 24f,
    var revertPx: Float = 12f,
) {
    var runPx: Float = 0f
        private set
    private var foldActive = false

    fun configure(travelPx: Float, hideStartPx: Float, foldAtPx: Float, revertPx: Float) {
        this.travelPx = travelPx
        this.hideStartPx = hideStartPx
        this.foldAtPx = foldAtPx
        this.revertPx = revertPx
    }

    fun reset(folded: Boolean = false) {
        runPx = 0f
        foldActive = folded
    }

    fun expand(): BrowsingChromeDecision {
        runPx = 0f
        foldActive = false
        return collapseToFull(clearRun = false)
    }

    fun onScroll(
        consumedY: Float,
        availableY: Float,
        scrolledPx: Float,
        now: BrowsingChromeSnapshot,
    ): BrowsingChromeDecision {
        if (scrolledPx <= 0f && consumedY > 0f) return expand()
        if (consumedY == 0f) {
            if (availableY > 0f && scrolledPx <= 0f) return expand()
            return BrowsingChromeDecision()
        }
        if (consumedY < 0f) {
            val delta = -consumedY
            if (runPx < 0f) runPx = 0f
            runPx += delta
            if (runPx > foldAtPx) foldActive = true
            if (now.isCompact) return BrowsingChromeDecision()
            val rawHide = (runPx - hideStartPx).coerceIn(0f, travelPx)
            val gate = scrolledPx.coerceAtLeast(0f)
            val hidden = minOf(rawHide, gate).coerceIn(0f, travelPx)
            val fullyHidden = travelPx > 0f && hidden >= travelPx - 0.5f
            return BrowsingChromeDecision(
                snapTopHidePx = hidden,
                animateFold = if (foldActive) 1f else 0f,
                animateMerge = when {
                    fullyHidden -> 1f
                    now.merge > 0f && hidden < travelPx - 0.5f -> 0f
                    else -> null
                },
                isCompact = false,
            )
        }
        val delta = consumedY
        if (runPx > 0f) runPx = 0f
        runPx -= delta
        foldActive = false
        val backward = -runPx
        if (now.isCompact) {
            if (backward <= revertPx) return BrowsingChromeDecision()
            return collapseToFull(clearRun = false)
        }
        if (backward > revertPx) {
            return collapseToFull(clearRun = false)
        }
        val hidden = (now.topHidePx - delta).coerceIn(0f, travelPx)
        return BrowsingChromeDecision(
            snapTopHidePx = hidden,
            animateFold = if (hidden < foldAtPx) 0f else null,
            animateMerge = if (hidden < travelPx - 0.5f) 0f else null,
        )
    }

    fun onScrollEnd(scrolledPx: Float, now: BrowsingChromeSnapshot): BrowsingChromeDecision {
        val direction = runPx
        runPx = 0f
        if (scrolledPx <= 0f) return expand()
        if (now.isCompact) {
            return BrowsingChromeDecision(
                animateTopHidePx = travelPx,
                animateFold = 1f,
                animateMerge = 1f,
                isCompact = true,
            )
        }
        if (direction < 0f) return collapseToFull(clearRun = false)
        val hidden = now.topHidePx.coerceIn(0f, travelPx)
        val fraction = if (travelPx > 0f) hidden / travelPx else 0f
        val scrolled = scrolledPx.coerceAtLeast(0f)
        return if (scrolled >= travelPx + hideStartPx && fraction > 0.5f) {
            foldActive = true
            BrowsingChromeDecision(
                animateTopHidePx = travelPx,
                animateFold = 1f,
                animateMerge = 1f,
                isCompact = true,
            )
        } else if (foldActive) {
            // Releasing forward scroll settles the top chrome, but the bottom bar stays compact
            // until the list returns to its top or the user reverses direction.
            BrowsingChromeDecision(
                animateTopHidePx = 0f,
                animateFold = 1f,
                animateMerge = 0f,
                isCompact = false,
            )
        } else {
            collapseToFull(clearRun = false)
        }
    }

    private fun collapseToFull(clearRun: Boolean): BrowsingChromeDecision {
        foldActive = false
        if (clearRun) runPx = 0f
        return BrowsingChromeDecision(
            animateTopHidePx = 0f,
            animateFold = 0f,
            animateMerge = 0f,
            isCompact = false,
        )
    }
}

@Stable
class BrowsingChromeState internal constructor(
    private val scope: CoroutineScope,
    travelPx: Float = 56f,
    hideStartPx: Float = 12f,
    foldAtPx: Float = 24f,
    revertPx: Float = 12f,
) {
    private val model = BrowsingChromeModel(travelPx, hideStartPx, foldAtPx, revertPx)
    private var travel by mutableFloatStateOf(travelPx)

    private val topHideAnim = Animatable(0f)
    private val foldAnim = Animatable(0f)
    private val mergeAnim = Animatable(0f)

    private var topHideJob: Job? = null
    private var foldJob: Job? = null
    private var mergeJob: Job? = null
    private var topHideTarget = Float.NaN
    private var foldTarget = Float.NaN
    private var mergeTarget = Float.NaN

    private var compact by mutableStateOf(false)
    var revealedByExpand by mutableStateOf(false)
        private set
    private var shellFrozen = false
    private var pageFrozen = false
    private val frozen: Boolean get() = shellFrozen || pageFrozen
    private var ownerKey: Any? = null
    private var hasOwner = false
    private var ownerToken: Any? = null
    private var savedCompact = false
    // Pager fling can freeze the page before onScrollEnd. The bottom bar may already
    // have folded even though the top bar has not committed to its compact state.
    private var savedFolded = false

    val topHidePx: Float get() = topHideAnim.value.coerceIn(0f, travel)
    val topHide: Float get() = if (travel > 0f) topHidePx / travel else 0f
    val fold: Float get() = foldAnim.value.coerceIn(0f, 1f)
    val merge: Float get() = mergeAnim.value.coerceIn(0f, 1f)
    val isCompact: Boolean get() = compact

    var enabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) reset()
        }

    fun reset() {
        model.reset()
        cancelAnimations()
        compact = false
        savedCompact = false
        savedFolded = false
        revealedByExpand = false
        snap(topHideAnim, 0f)
        snap(foldAnim, 0f)
        snap(mergeAnim, 0f)
    }

    fun expand() {
        revealedByExpand = true
        apply(model.expand())
    }

    fun freeze(frozen: Boolean) {
        val wasFrozen = this.frozen
        shellFrozen = frozen
        updatePause(wasFrozen)
    }

    internal fun configurePage(token: Any, enabled: Boolean, frozen: Boolean) {
        if (token !== ownerToken) return
        this.enabled = enabled
        val wasFrozen = this.frozen
        pageFrozen = frozen
        updatePause(wasFrozen)
    }

    private fun updatePause(wasFrozen: Boolean) {
        if (wasFrozen == frozen) return
        if (frozen) {
            model.reset()
            cancelAnimations()
        } else {
            // A cancelled horizontal swipe or closing a preview may leave a partial animation.
            restoreSettled()
        }
    }

    internal fun attach(
        key: Any,
        travelPx: Float,
        hideStartPx: Float,
        foldAtPx: Float,
        revertPx: Float,
        token: Any = Any(),
    ): Any {
        val sameOwner = hasOwner && key == ownerKey
        travel = travelPx
        model.configure(travelPx, hideStartPx, foldAtPx, revertPx)
        if (!sameOwner) {
            ownerKey = key
            hasOwner = true
            savedCompact = false
            reset()
        } else {
            restoreSettled()
        }
        pageFrozen = false
        ownerToken = token
        return token
    }

    internal fun detach(token: Any) {
        if (ownerToken === token) {
            ownerToken = null
            savedCompact = compact
        }
    }

    internal fun onScroll(token: Any, consumedY: Float, availableY: Float, scrolled: () -> Float) {
        if (token !== ownerToken || !enabled || frozen) return
        val distance = scrolled()
        if (consumedY < 0f || distance <= 0f) revealedByExpand = false
        if (distance <= 0f && consumedY < 0f) return
        val decision = model.onScroll(consumedY, availableY, distance, snapshot())
        apply(decision)
    }

    internal fun onScrollEnd(token: Any, scrolled: () -> Float) {
        if (token !== ownerToken || !enabled || frozen) return
        val distance = scrolled()
        if (distance <= 0f) revealedByExpand = false
        val decision = model.onScrollEnd(distance, snapshot())
        apply(decision)
    }

    private fun restoreSettled() {
        cancelAnimations()
        model.reset(folded = savedFolded)
        compact = savedCompact
        if (savedCompact) {
            snap(topHideAnim, travel)
            snap(foldAnim, 1f)
            snap(mergeAnim, 1f)
        } else {
            snap(topHideAnim, 0f)
            snap(foldAnim, if (savedFolded) 1f else 0f)
            snap(mergeAnim, 0f)
        }
    }

    private fun snapshot() = BrowsingChromeSnapshot(
        topHidePx = topHidePx,
        fold = fold,
        merge = merge,
        isCompact = compact,
    )

    private fun apply(decision: BrowsingChromeDecision) {
        decision.snapTopHidePx?.let { snapTopHide(it) }
        decision.animateTopHidePx?.let { animateTopHideTo(it) }
        decision.animateFold?.let {
            savedFolded = it > 0f
            animateFoldTo(it)
        }
        decision.animateMerge?.let { animateMergeTo(it) }
        decision.isCompact?.let {
            compact = it
            savedCompact = it
        }
    }

    private fun snapTopHide(value: Float) {
        val clamped = value.coerceIn(0f, travel)
        topHideJob?.cancel()
        topHideJob = null
        topHideTarget = Float.NaN
        if (topHideAnim.value == clamped) return
        snap(topHideAnim, clamped)
    }

    private fun animateTopHideTo(target: Float) {
        val clamped = target.coerceIn(0f, travel)
        if (topHideJob?.isActive == true && topHideTarget == clamped) return
        if (topHideJob == null && topHideAnim.value == clamped) return
        topHideJob?.cancel()
        topHideTarget = clamped
        topHideJob = scope.launch {
            topHideAnim.animateTo(clamped, Motion.settle())
        }
    }

    private fun animateFoldTo(target: Float) {
        val clamped = target.coerceIn(0f, 1f)
        if (foldJob?.isActive == true && foldTarget == clamped) return
        if (foldJob == null && foldAnim.value == clamped) return
        foldJob?.cancel()
        foldTarget = clamped
        foldJob = scope.launch {
            foldAnim.animateTo(clamped, Motion.settle())
        }
    }

    private fun animateMergeTo(target: Float) {
        val clamped = target.coerceIn(0f, 1f)
        if (mergeJob?.isActive == true && mergeTarget == clamped) return
        if (mergeJob == null && mergeAnim.value == clamped) return
        mergeJob?.cancel()
        mergeTarget = clamped
        mergeJob = scope.launch {
            mergeAnim.animateTo(clamped, Motion.settle())
        }
    }

    private fun cancelAnimations() {
        topHideJob?.cancel()
        foldJob?.cancel()
        mergeJob?.cancel()
        topHideJob = null
        foldJob = null
        mergeJob = null
        topHideTarget = Float.NaN
        foldTarget = Float.NaN
        mergeTarget = Float.NaN
    }

    private fun snap(anim: Animatable<Float, AnimationVector1D>, value: Float) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            anim.snapTo(value)
        }
    }
}

val LocalBrowsingChrome = compositionLocalOf<BrowsingChromeState?> { null }

@Composable
fun rememberBrowsingChromeState(): BrowsingChromeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { BrowsingChromeState(scope) }
}

@Composable
fun BindBrowsingChrome(
    page: PageScrollState,
    key: Any,
    browsing: BrowsingChromeState? = LocalBrowsingChrome.current,
    travelDp: Dp = 56.dp,
    enabled: Boolean = true,
    frozen: Boolean = false,
) {
    if (browsing == null) return
    val density = LocalDensity.current
    val travelPx = with(density) { travelDp.toPx() }
    val hideStartPx = with(density) { 12.dp.toPx() }
    val foldAtPx = with(density) { 24.dp.toPx() }
    val revertPx = with(density) { 12.dp.toPx() }

    val token = remember(browsing, page, key, travelPx, hideStartPx, foldAtPx, revertPx) { Any() }
    DisposableEffect(token) {
        browsing.attach(key, travelPx, hideStartPx, foldAtPx, revertPx, token)
        val observer = object : ScrollObserver {
            override fun onScroll(consumedY: Float, availableY: Float) {
                browsing.onScroll(token, consumedY, availableY) { (page.scrolled ?: 0).toFloat() }
            }

            override fun onScrollEnd() {
                browsing.onScrollEnd(token) { (page.scrolled ?: 0).toFloat() }
            }
        }
        page.addObserver(observer)
        onDispose {
            page.removeObserver(observer)
            browsing.detach(token)
        }
    }

    SideEffect { browsing.configurePage(token, enabled, frozen) }
}
