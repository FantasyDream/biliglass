package dev.biliglass.designsystem.preview

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CancellationException

@Stable
class PeekTriggerState {
    internal var buildRequest: ((Long, Rect, Offset) -> PeekRequest?)? = null
    internal var host: PeekHostState? = null
    private var coordinates: LayoutCoordinates? = null
    private var sourceRect: Rect = Rect.Zero
    private var downPoint: Offset? = null
    private var primaryId: PointerId? = null
    private var candidateValid = false
    private var longPressActive = false

    fun onLongPress() {
        if (!candidateValid || longPressActive) return
        val point = downPoint ?: return
        val host = host ?: return
        val builder = buildRequest ?: return
        val coords = coordinates
        val rect = if (coords != null && coords.isAttached) coords.boundsInWindow() else sourceRect
        sourceRect = rect
        val sequence = host.nextSequence()
        val request = builder(sequence, rect, point) ?: return
        host.show(request)
        longPressActive = host.activeSequence == request.sequence
    }

    internal fun onLayout(coords: LayoutCoordinates) {
        coordinates = coords
        if (coords.isAttached) sourceRect = coords.boundsInWindow()
    }

    internal fun windowPoint(local: Offset): Offset {
        val coords = coordinates
        return if (coords != null && coords.isAttached) coords.localToWindow(local) else local
    }

    internal fun onPointerDown(change: PointerInputChange, host: PeekHostState?) {
        if (host != null) this.host = host
        val coords = coordinates
        if (coords != null && coords.isAttached) sourceRect = coords.boundsInWindow()
        primaryId = change.id
        downPoint = windowPoint(change.position)
        candidateValid = true
        longPressActive = false
    }

    internal fun onPointerMove(host: PeekHostState?, point: Offset, touchSlop: Float) {
        if (!candidateValid) return
        if (longPressActive) {
            host?.updateDrag(point)
            return
        }
        val start = downPoint ?: return
        if ((point - start).getDistance() > touchSlop) {
            candidateValid = false
            downPoint = null
        }
    }

    internal fun onPointerUp(host: PeekHostState?, point: Offset) {
        if (longPressActive) {
            longPressActive = false
            host?.endDrag(point)
        }
        reset()
    }

    internal fun onPointerCancel(host: PeekHostState?) {
        val active = longPressActive
        longPressActive = false
        if (active) host?.cancelDrag()
        reset()
    }

    internal fun onMultiPointer(host: PeekHostState?) {
        if (!candidateValid && !longPressActive) return
        candidateValid = false
        downPoint = null
        if (longPressActive) {
            longPressActive = false
            host?.cancelDrag()
        }
    }

    private fun reset() {
        primaryId = null
        downPoint = null
        candidateValid = false
        longPressActive = false
    }
}

@Composable
fun rememberPeekTriggerState(
    buildRequest: (sequence: Long, sourceRect: Rect, pressPoint: Offset) -> PeekRequest?,
): PeekTriggerState {
    val host = LocalPeekHostState.current
    val latestBuild = rememberUpdatedState(buildRequest)
    val state = remember { PeekTriggerState() }
    SideEffect {
        state.host = host
        state.buildRequest = { sequence, sourceRect, pressPoint ->
            latestBuild.value(sequence, sourceRect, pressPoint)
        }
    }
    return state
}

@Composable
fun Modifier.peekTrigger(state: PeekTriggerState): Modifier {
    val host = LocalPeekHostState.current
    val currentHost = rememberUpdatedState(host)
    SideEffect { state.host = host }
    return this
        .onGloballyPositioned { state.onLayout(it) }
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val pointerId = down.id
                state.onPointerDown(down, currentHost.value)
                if (currentEvent.changes.any { it.id != pointerId && it.pressed }) {
                    state.onMultiPointer(currentHost.value)
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val primary = event.changes.firstOrNull { it.id == pointerId }
                        val secondDown = event.changes.any { it.id != pointerId && it.pressed && !it.previousPressed }
                        if (secondDown) state.onMultiPointer(currentHost.value)
                        if (primary == null) {
                            if (event.changes.none { it.pressed }) {
                                state.onPointerCancel(currentHost.value)
                                break
                            }
                            continue
                        }
                        if (!primary.pressed) {
                            if (primary.previousPressed && !primary.isConsumed) {
                                state.onPointerUp(currentHost.value, state.windowPoint(primary.position))
                            } else {
                                state.onPointerCancel(currentHost.value)
                            }
                            break
                        }
                        if (primary.position != primary.previousPosition) {
                            state.onPointerMove(
                                currentHost.value,
                                state.windowPoint(primary.position),
                                viewConfiguration.touchSlop,
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    state.onPointerCancel(currentHost.value)
                    throw cancelled
                }
            }
        }
}
