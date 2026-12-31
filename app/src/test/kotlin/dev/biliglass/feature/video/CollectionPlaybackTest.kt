package dev.biliglass.feature.video

import dev.biliglass.data.video.CollectionEpisode
import org.junit.Assert.*
import org.junit.Test

class CollectionPlaybackTest {
    private val episodes = (1..32).map {
        CollectionEpisode("BVx", 42, it.toLong(), "第${it}集", it)
    }

    @Test fun sameArchiveOnlyMarksTheSelectedPart() {
        assertEquals(listOf(17), episodes.filter { it.isPlaying("BVx", 42, 17, 17) }.map { it.page })
        assertTrue(episodes[16].copy(cid = null).isPlaying(null, 42, 17, 17))
        assertFalse(episodes[16].copy(cid = null).isPlaying("BVy", 41, null, 17))
    }

    @Test fun previewSurroundsPlayingPositionAndStaysWithinBounds() {
        assertTrue(episodePreview(0, -1).isEmpty())
        assertEquals(0..1, episodePreview(2, 1))
        assertEquals(0..2, episodePreview(32, -1))
        assertEquals(46..48, episodePreview(52, 47))
        for (index in episodes.indices) {
            val visible = episodePreview(episodes.size, index)
            assertEquals(3, visible.count())
            assertTrue(index in visible)
            assertTrue(visible.all { it in episodes.indices })
        }
    }
}
