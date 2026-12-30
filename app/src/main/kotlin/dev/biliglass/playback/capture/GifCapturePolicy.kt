package dev.biliglass.playback.capture

import kotlin.math.abs

data class GifCapturePlan(
    val frameCount: Int,
    val intervalMs: Int,
    val maxWidth: Int = 480,
    val maxHeight: Int = 270,
    val duplicateTolerance: Int = 8,
    val maxTotalBytes: Int = 8 * 1024 * 1024,
)

/**
 * Sampling budget for wall-clock SurfaceView capture. The plan is deliberately bounded and
 * duplicate detection keeps static scenes from producing oversized GIFs.
 */
object GifCapturePolicy {
    const val MIN_FRAMES = 2
    const val MAX_FRAMES = 30
    const val MIN_INTERVAL_MS = 40
    const val MAX_INTERVAL_MS = 500
    const val MAX_DURATION_MS = 30_000L

    fun plan(
        durationMs: Long = 0L,
        maxFrames: Int = 12,
        requestedIntervalMs: Int = 120,
    ): GifCapturePlan {
        val safeMaxFrames = maxFrames.coerceIn(MIN_FRAMES, MAX_FRAMES)
        val interval = requestedIntervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        val defaultDuration = (safeMaxFrames.toLong() * interval).coerceIn(500L, MAX_DURATION_MS)
        val duration = durationMs.takeIf { it > 0L }?.coerceIn(500L, MAX_DURATION_MS) ?: defaultDuration
        val frames = (duration / interval).toInt().coerceIn(MIN_FRAMES, safeMaxFrames)
        return GifCapturePlan(
            frameCount = frames,
            intervalMs = interval,
        )
    }

    /** Samples a deterministic grid so duplicate detection is cheap and stable across threads. */
    fun isDuplicate(
        previous: IntArray?,
        current: IntArray,
        tolerance: Int = 8,
        stride: Int = 64,
    ): Boolean {
        if (previous == null || previous.size != current.size) return false
        if (current.isEmpty()) return true
        var index = 0
        var compared = 0
        while (index < current.size) {
            val a = previous[index]
            val b = current[index]
            val diff = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF)) +
                abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF)) +
                abs((a and 0xFF) - (b and 0xFF))
            if (diff > tolerance) return false
            compared++
            index += stride.coerceAtLeast(1)
        }
        return compared > 0
    }

    fun exceedsByteBudget(encodedBytes: Int, plan: GifCapturePlan): Boolean =
        encodedBytes > plan.maxTotalBytes.coerceAtLeast(1)
}
