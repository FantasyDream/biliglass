package dev.biliglass.feature.video

import dev.biliglass.playback.PlaybackSnapshot
import dev.biliglass.playback.PlaybackState
import dev.biliglass.playback.MediaError

/**
 * Remembers the last valid media position for one page/attempt. Used when an asynchronous DASH
 * source error triggers the progressive fallback, including errors before the first frame.
 */
class PlaybackFallbackTracker {
    private var activeCid: Long? = null
    private var activeToken: Long = 0L
    private var lastValidPositionMs: Long = 0L
    private var progressiveAttemptedCid: Long? = null

    fun begin(cid: Long, startPositionMs: Long): Long {
        activeCid = cid
        activeToken++
        lastValidPositionMs = startPositionMs.coerceAtLeast(0L)
        progressiveAttemptedCid = null
        return activeToken
    }

    fun update(snapshot: PlaybackSnapshot) {
        if (snapshot.cid != activeCid) return
        if (snapshot.state in setOf(
                PlaybackState.Idle,
                PlaybackState.Opening,
                PlaybackState.Error,
                PlaybackState.Released,
            )
        ) return
        lastValidPositionMs = snapshot.positionMs.coerceAtLeast(0L)
    }

    /** Returns the fallback start position once for the active attempt, or null if not eligible. */
    fun fallbackStart(snapshot: PlaybackSnapshot, token: Long): Long? {
        val cid = activeCid ?: return null
        if (token != activeToken || snapshot.cid != cid) return null
        if (progressiveAttemptedCid == cid) return null
        progressiveAttemptedCid = cid
        return lastValidPositionMs.coerceAtLeast(0L)
    }

    fun markProgressiveAttempted(cid: Long) {
        if (cid == activeCid) progressiveAttemptedCid = cid
    }

    fun currentToken(): Long = activeToken
    fun currentCid(): Long? = activeCid
}

/** One-refresh-per-generation policy for signed URLs that expire while playback is running. */
object PlaybackRefreshPolicy {
    fun needsRefresh(error: MediaError?, refreshedOnce: Boolean): Boolean {
        if (error == null || refreshedOnce) return false
        return when (error) {
            is MediaError.Expired -> true
            is MediaError.Network -> error.httpStatus == 403 || error.httpStatus == 410
            is MediaError.Permission -> error.httpStatus == 403 || error.httpStatus == 410
            else -> false
        }
    }

    fun shouldFallbackToProgressive(playableSource: String?, error: MediaError?, fallbackAttempted: Boolean): Boolean {
        if (fallbackAttempted || error == null) return false
        if (playableSource != "dash") return false
        return when (error) {
            is MediaError.Expired -> true
            is MediaError.Network -> error.httpStatus == 403 || error.httpStatus == 410 || error.httpStatus == 404
            is MediaError.Unsupported -> true
            else -> false
        }
    }
}
