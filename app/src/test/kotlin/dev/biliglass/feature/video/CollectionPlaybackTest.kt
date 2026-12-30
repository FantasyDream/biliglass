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

    @Test fun collapsedWindowContainsCurrentEpisodeInBothOrders() {
        for (reverse in listOf(true, false)) {
            for (index in episodes.indices) {
                val visible = episodes.visibleEpisodes(index, reverse, false)
                assertEquals(12, visible.size)
                assertTrue(episodes[index] in visible)
                assertEquals(reverse, visible.first().page > visible.last().page)
            }
            assertEquals(32, episodes.visibleEpisodes(31, reverse, true).size)
        }
        assertEquals(32, episodes.visibleEpisodes(-1, true, false).first().page)
    }
}
