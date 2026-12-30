package dev.biliglass.playback

import dev.biliglass.data.playback.PlaybackBufferPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackBufferPolicyTest {
    @Test
    fun zeroNegativeNaNAndInfiniteUseMedia3Defaults() {
        assertNull(PlaybackBufferPolicy.vod(0f))
        assertNull(PlaybackBufferPolicy.vod(-5f))
        assertNull(PlaybackBufferPolicy.vod(Float.NaN))
        assertNull(PlaybackBufferPolicy.vod(Float.POSITIVE_INFINITY))
        assertNull(PlaybackBufferPolicy.live(0f))
        assertNull(PlaybackBufferPolicy.live(Float.NaN))
        assertNull(PlaybackBufferPolicy.config(16f, liveBufferSeconds = 0f, live = true))
    }

    @Test
    fun secondsMapToValidDefaultLoadControlDurations() {
        val config = PlaybackBufferPolicy.vod(16f)
        assertNotNull(config)
        val c = config!!
        assertEquals(16_000, c.maxBufferMs)
        assertTrue(c.minBufferMs in 2_000..c.maxBufferMs)
        assertTrue(c.bufferForPlaybackMs > 0 && c.bufferForPlaybackMs <= c.minBufferMs)
        assertTrue(c.bufferForPlaybackAfterRebufferMs > 0 && c.bufferForPlaybackAfterRebufferMs <= c.minBufferMs)
        assertTrue(c.maxBufferMs >= c.minBufferMs)
    }

    @Test
    fun vodStartsWithAShortLeadWithoutShrinkingTheRebufferReserve() {
        for (seconds in listOf(2f, 16f, 120f)) {
            val config = PlaybackBufferPolicy.vod(seconds)!!
            assertEquals(800, config.bufferForPlaybackMs)
            assertEquals(minOf(5000, config.minBufferMs), config.bufferForPlaybackAfterRebufferMs)
        }
        assertEquals(1000, PlaybackBufferPolicy.live(16f)!!.bufferForPlaybackMs)
    }

    @Test
    fun hugeOrTinyValuesAreClamped() {
        val huge = PlaybackBufferPolicy.vod(10_000f)!!
        assertEquals(120_000, huge.maxBufferMs)
        assertTrue(huge.minBufferMs <= huge.maxBufferMs)
        val tiny = PlaybackBufferPolicy.vod(0.01f)!!
        assertEquals(2_000, tiny.maxBufferMs)
        assertTrue(tiny.minBufferMs <= tiny.maxBufferMs)
        assertTrue(tiny.bufferForPlaybackMs <= tiny.minBufferMs)
        assertTrue(tiny.bufferForPlaybackAfterRebufferMs <= tiny.minBufferMs)
    }

    @Test
    fun liveBufferUsesLiveSecondsOnlyWhenLive() {
        val live = PlaybackBufferPolicy.config(16f, liveBufferSeconds = 4f, live = true)
        assertNotNull(live)
        assertEquals(4_000, live!!.maxBufferMs)
        val vod = PlaybackBufferPolicy.config(16f, liveBufferSeconds = 4f, live = false)
        assertNotNull(vod)
        assertEquals(16_000, vod!!.maxBufferMs)
        assertEquals(4_000, PlaybackBufferPolicy.live(4f)!!.maxBufferMs)
    }
}
