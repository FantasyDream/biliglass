package dev.biliglass.feature.member

import dev.biliglass.data.member.MemberVideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberSpaceHomePreviewTest {
    @Test
    fun homePreviewKeepsFirstThreeVideosInOrder() {
        val videos = (1..5).map { index -> MemberVideoItem(bvid = "BV$index", title = "视频 $index") }

        assertEquals(listOf("BV1", "BV2", "BV3"), memberHomePreviewVideos(videos).map { it.bvid })
    }

    @Test
    fun homePreviewHandlesEmptyAndShortLists() {
        assertTrue(memberHomePreviewVideos(emptyList()).isEmpty())
        assertEquals(
            listOf("BV1", "BV2"),
            memberHomePreviewVideos(listOf(MemberVideoItem(bvid = "BV1"), MemberVideoItem(bvid = "BV2"))).map { it.bvid },
        )
    }
}
