package dev.biliglass.playback.media3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackArtworkTest {
    @Test fun handlesCdnAndOfflineCovers() {
        val secure = "https://i0.hdslb.com/bfs/archive/a.jpg"
        assertEquals(secure, normalizePlaybackArtworkUri("//i0.hdslb.com/bfs/archive/a.jpg"))
        assertEquals(secure, normalizePlaybackArtworkUri(" http://i0.hdslb.com/bfs/archive/a.jpg "))
        assertEquals("file:/offline/a%20b.jpg", normalizePlaybackArtworkUri("/offline/a b.jpg"))
        assertEquals("content://media/images/1", normalizePlaybackArtworkUri("content://media/images/1"))
        for (invalid in listOf(null, " ", "https:///a", "javascript:alert(1)", "invalid")) {
            assertNull(normalizePlaybackArtworkUri(invalid))
        }
    }
}
