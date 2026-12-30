package dev.biliglass.feature.video.player

import kotlin.math.abs

enum class GestureDragAxis { Horizontal, Vertical }

enum class GesturePointerKind { Touch, Mouse }

internal enum class VerticalGestureRegion { Brightness, Fullscreen, Volume }

sealed interface GestureAction {
    data class SeekBy(val deltaMs: Long) : GestureAction
    data class TogglePlay(val pause: Boolean) : GestureAction
    data object ToggleControls : GestureAction
    data object ToggleFullscreen : GestureAction
}

/** Compose-independent double-tap decisions for the on-demand player surface. */
class PlayerGestureController(
    private val doubleTapSeekMs: Long = 5_000L,
    private val doubleTapSeekEnabled: Boolean = true,
) {
    /** Touch taps toggle controls; desktop mouse clicks toggle playback. */
    fun onSingleTap(
        pointerKind: GesturePointerKind,
        isPlaying: Boolean,
    ): GestureAction = if (pointerKind == GesturePointerKind.Mouse) {
        GestureAction.TogglePlay(isPlaying)
    } else {
        GestureAction.ToggleControls
    }

    fun onDoubleTap(
        x: Float,
        width: Float,
        isPlaying: Boolean,
        pointerKind: GesturePointerKind = GesturePointerKind.Touch,
    ): GestureAction {
        if (!width.isFinite() || width <= 0f || !x.isFinite() || x !in 0f..width) {
            return GestureAction.ToggleControls
        }
        if (pointerKind == GesturePointerKind.Mouse) return GestureAction.ToggleFullscreen
        if (!doubleTapSeekEnabled) return GestureAction.TogglePlay(isPlaying)

        val sectionWidth = width / 4f
        return when {
            x < sectionWidth -> GestureAction.SeekBy(-doubleTapSeekMs.coerceAtLeast(0L))
            x < sectionWidth * 3f -> GestureAction.TogglePlay(isPlaying)
            else -> GestureAction.SeekBy(doubleTapSeekMs.coerceAtLeast(0L))
        }
    }
}

/** Mobile uses three equal vertical zones; desktop mouse reserves only the center for fullscreen. */
internal fun verticalGestureRegion(
    x: Float,
    width: Float,
    desktop: Boolean = false,
): VerticalGestureRegion {
    if (!width.isFinite() || width <= 0f || !x.isFinite()) return VerticalGestureRegion.Fullscreen
    val normalizedX = x.coerceIn(0f, width)
    val sectionWidth = width / 3f
    return when {
        normalizedX < sectionWidth -> if (desktop) VerticalGestureRegion.Volume else VerticalGestureRegion.Brightness
        normalizedX < sectionWidth * 2f -> VerticalGestureRegion.Fullscreen
        else -> VerticalGestureRegion.Volume
    }
}

/** Resolves the upward/downward center drag to a target state, or null at the dead zone. */
internal fun fullscreenGestureTarget(
    deltaY: Float,
    height: Float,
    isFullscreen: Boolean,
    reverse: Boolean = false,
    thresholdFraction: Float = 0.06f,
): Boolean? {
    if (!deltaY.isFinite() || deltaY == 0f || !height.isFinite() || height <= 0f) return null
    if (!thresholdFraction.isFinite() || thresholdFraction < 0f) return null
    if (abs(deltaY) < height * thresholdFraction) return null
    val target = if (deltaY < 0f) !reverse else reverse
    return target.takeIf { it != isFullscreen }
}

/** Screen-width scrubbing is independent of absolute progress-bar seeking. */
internal fun dragTarget(
    startMs: Long,
    durationMs: Long,
    horizontalFraction: Float,
    relative: Boolean,
    percent: Int,
    seconds: Int,
): Long {
    if (durationMs <= 0) return 0
    val span = if (relative) durationMs * (percent / 100.0) else seconds * 1000.0
    val delta = horizontalFraction.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    return (startMs + (span * delta).toLong()).coerceIn(0L, durationMs)
}

internal fun dominantDragAxis(dx: Float, dy: Float): GestureDragAxis? = when {
    abs(dx) > abs(dy) * 3f -> GestureDragAxis.Horizontal
    abs(dy) > abs(dx) * 3f -> GestureDragAxis.Vertical
    else -> null
}

internal fun cancelScrubAt(x: Float, y: Float, width: Float, height: Float): Boolean =
    width.isFinite() && height.isFinite() && x.isFinite() && y.isFinite() &&
        width > 0f && height > 0f &&
        y <= height / 8f && (x <= width / 8f || x >= width * 7f / 8f)
