package dev.biliglass.data.playback

import dev.biliglass.data.watch.ProgressUpdate
import dev.biliglass.data.watch.WatchContentKind
import dev.biliglass.data.watch.WatchProgress
import dev.biliglass.data.watch.WatchProgressStore

/** Completion/resume rules kept independent of Android so they can be unit-tested. */
object PlaybackProgressPolicy {
    const val MinResumePositionMs = 3_000L
    const val CompletionWindowMs = 5_000L

    fun resumePosition(positionMs: Long, durationMs: Long): Long {
        if (positionMs <= MinResumePositionMs) return 0L
        if (durationMs > 0L && positionMs >= durationMs - CompletionWindowMs) return 0L
        return positionMs.coerceAtLeast(0L)
    }

    fun isComplete(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && positionMs >= (durationMs - CompletionWindowMs).coerceAtLeast(0L)

    /** A new playback attempt must outrank any persisted callback from the previous session. */
    fun nextSessionOrder(currentOrder: Long, savedOrder: Long?): Long =
        maxOf(currentOrder, savedOrder ?: 0L).coerceAtLeast(0L).let { if (it == Long.MAX_VALUE) it else it + 1L }
}

/** Persists playback position through the existing room-backed WatchProgressStore. */
class PlaybackProgressRepository(
    private val store: WatchProgressStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(owner: String, contentId: String, cid: Long): WatchProgress? =
        store.load(
            owner = owner,
            contentKind = WatchContentKind.Video,
            contentId = contentId,
            cid = cid,
        )

    suspend fun save(
        owner: String,
        contentId: String,
        cid: Long,
        positionMs: Long,
        durationMs: Long,
        sessionOrder: Long,
        allowRewind: Boolean = false,
    ) = store.save(
        ProgressUpdate(
            owner = owner,
            contentKind = WatchContentKind.Video,
            contentId = contentId,
            cid = cid,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            updatedAt = clock(),
            sessionOrder = sessionOrder.coerceAtLeast(0L),
            allowRewind = allowRewind,
        ),
    )
}
