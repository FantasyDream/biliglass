package dev.biliglass.feature.video

import dev.biliglass.playback.PlaybackSnapshot
import dev.biliglass.playback.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackFallbackPolicyTest {
    @Test
    fun errorBeforeFirstFrameKeepsRequestedStartPosition() {
        val tracker = PlaybackFallbackTracker()
        val token = tracker.begin(cid = 10L, startPositionMs = 90_000L)
        val error = PlaybackSnapshot(state = PlaybackState.Error, cid = 10L, positionMs = 0L)
        assertEquals(90_000L, tracker.fallbackStart(error, token))
    }

    @Test
    fun progressUpdatesFallbackPositionAndOnlyOneFallbackIsAllowed() {
        val tracker = PlaybackFallbackTracker()
        val token = tracker.begin(cid = 10L, startPositionMs = 0L)
        tracker.update(PlaybackSnapshot(state = PlaybackState.Playing, cid = 10L, positionMs = 45_000L))
        val error = PlaybackSnapshot(state = PlaybackState.Error, cid = 10L, positionMs = 0L)
        assertEquals(45_000L, tracker.fallbackStart(error, token))
        assertNull(tracker.fallbackStart(error, token))
    }

    @Test
    fun staleTokenOrDifferentPageCannotFallback() {
        val tracker = PlaybackFallbackTracker()
        val firstToken = tracker.begin(cid = 10L, startPositionMs = 30_000L)
        val secondToken = tracker.begin(cid = 11L, startPositionMs = 5_000L)
        assertNull(tracker.fallbackStart(PlaybackSnapshot(state = PlaybackState.Error, cid = 10L), firstToken))
        assertNull(tracker.fallbackStart(PlaybackSnapshot(state = PlaybackState.Error, cid = 10L), secondToken))
        assertEquals(5_000L, tracker.fallbackStart(PlaybackSnapshot(state = PlaybackState.Error, cid = 11L), secondToken))
    }
}
