package dev.biliglass.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** Pure low-buffer decision shared by the UI engine and download foreground policy. */
object ForegroundBufferPolicy {
    const val LOW_BUFFER_THRESHOLD_MS = 8_000L

    fun isLow(
        positionMs: Long,
        bufferedPositionMs: Long,
        durationMs: Long,
        playing: Boolean,
        thresholdMs: Long = LOW_BUFFER_THRESHOLD_MS,
    ): Boolean {
        if (!playing || durationMs <= 0L) return false
        val remaining = (bufferedPositionMs.coerceAtLeast(positionMs) - positionMs.coerceAtLeast(0L))
        return remaining < thresholdMs.coerceAtLeast(1_000L)
    }

    fun isLow(
        snapshot: PlaybackSnapshot,
        thresholdMs: Long = LOW_BUFFER_THRESHOLD_MS,
    ): Boolean = isLow(
        positionMs = snapshot.positionMs,
        bufferedPositionMs = snapshot.bufferedPositionMs,
        durationMs = snapshot.durationMs,
        playing = snapshot.isPlaying || snapshot.state == PlaybackState.Playing,
        thresholdMs = thresholdMs,
    )

    /** Reports only transitions so callers can lower background/download concurrency safely. */
    fun observeLow(
        snapshotFlow: kotlinx.coroutines.flow.Flow<PlaybackSnapshot>,
        scope: CoroutineScope,
        thresholdMs: Long = LOW_BUFFER_THRESHOLD_MS,
        onChange: (Boolean) -> Unit,
    ): Job = snapshotFlow
        .map { isLow(it, thresholdMs) }
        .distinctUntilChanged()
        .onEach(onChange)
        .launchIn(scope)
}

/** Public integration hook for foreground buffering without touching the download module. */
fun PlaybackEngine.isForegroundBufferLow(thresholdMs: Long = ForegroundBufferPolicy.LOW_BUFFER_THRESHOLD_MS): Boolean =
    ForegroundBufferPolicy.isLow(snapshot.value, thresholdMs)

fun PlaybackEngine.observeForegroundBufferLow(
    scope: CoroutineScope,
    thresholdMs: Long = ForegroundBufferPolicy.LOW_BUFFER_THRESHOLD_MS,
    onChange: (Boolean) -> Unit,
): Job = ForegroundBufferPolicy.observeLow(snapshot, scope, thresholdMs, onChange)
