package dev.biliglass.data.playback

import kotlin.math.roundToInt

data class PlaybackBufferConfig(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
)

/**
 * Maps Settings buffer seconds to Media3 DefaultLoadControl durations. Non-positive, NaN or
 * infinite values mean "use Media3 defaults" and return null so the player keeps its defaults.
 */
object PlaybackBufferPolicy {
    const val MAX_BUFFER_SECONDS = 120f
    private const val MIN_TOTAL_MS = 2_000
    private const val MAX_TOTAL_MS = 120_000

    fun vod(bufferSeconds: Float): PlaybackBufferConfig? = durationConfig(bufferSeconds, live = false)

    fun live(liveBufferSeconds: Float): PlaybackBufferConfig? = durationConfig(liveBufferSeconds, live = true)

    fun config(
        bufferSeconds: Float,
        liveBufferSeconds: Float = 0f,
        live: Boolean = false,
    ): PlaybackBufferConfig? = durationConfig(if (live) liveBufferSeconds else bufferSeconds, live)

    private fun durationConfig(seconds: Float, live: Boolean): PlaybackBufferConfig? {
        if (!seconds.isFinite() || seconds <= 0f) return null
        val totalMs = (seconds.coerceAtMost(MAX_BUFFER_SECONDS) * 1_000f)
            .roundToInt()
            .coerceIn(MIN_TOTAL_MS, MAX_TOTAL_MS)
        val minBufferMs = if (live) {
            (totalMs * 0.5f).roundToInt().coerceIn(1_000, totalMs)
        } else {
            (totalMs * 0.6f).roundToInt().coerceIn(MIN_TOTAL_MS, totalMs)
        }
        val bufferForPlaybackMs = if (live) {
            minOf(1_000, minBufferMs)
        } else {
            minOf(800, minBufferMs)
        }
        val bufferForPlaybackAfterRebufferMs = if (live) {
            minOf(2_000, minBufferMs)
        } else {
            minOf(5_000, minBufferMs)
        }
        return PlaybackBufferConfig(
            minBufferMs = minBufferMs,
            maxBufferMs = maxOf(totalMs, minBufferMs),
            bufferForPlaybackMs = bufferForPlaybackMs,
            bufferForPlaybackAfterRebufferMs = bufferForPlaybackAfterRebufferMs,
        )
    }
}
