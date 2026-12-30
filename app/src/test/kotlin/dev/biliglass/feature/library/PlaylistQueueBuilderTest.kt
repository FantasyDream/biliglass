package dev.biliglass.feature.library

import dev.biliglass.data.library.FavMedia
import dev.biliglass.data.library.LaterEntry
import dev.biliglass.data.member.MemberFavoriteResource
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistQueueBuilderTest {
    @Test
    fun fromLaterBuildsQueueAndSkipsInvalidEntries() {
        val items = PlaylistQueueBuilder.fromLater(
            listOf(
                LaterEntry(aid = 10L, bvid = "BV1a", cid = 100L, title = "稍后再看一", durationSeconds = 95L),
                LaterEntry(aid = 0L, bvid = "  ", title = "无效条目"),
                LaterEntry(aid = 20L, bvid = null, cid = 0L, title = "", durationSeconds = -5L),
            ),
        )
        assertEquals(2, items.size)
        assertEquals("BV1a", items[0].bvid)
        assertEquals(100L, items[0].cid)
        assertEquals(95_000L, items[0].durationMs)
        assertEquals("av20", items[1].title)
        assertEquals("av20", items[1].contentId)
        assertEquals(0L, items[1].durationMs)
    }

    @Test
    fun fromFavoritesFiltersInvalidAndNonVideoItems() {
        val items = PlaylistQueueBuilder.fromFavorites(
            listOf(
                FavMedia(id = 1L, type = 2, title = "正常视频", bvid = "BV1ok", firstCid = 11L, durationSeconds = 60L),
                FavMedia(id = 2L, type = 2, title = "已失效", bvid = "BV1bad", invalid = true),
                FavMedia(id = 3L, type = 12, title = "音频条目", bvid = "BV1audio"),
                FavMedia(id = 4L, type = 0, title = "默认类型视频", bvid = "BV1zero"),
            ),
        )
        assertEquals(listOf("BV1ok", "BV1zero"), items.map { it.bvid })
        assertEquals(11L, items[0].cid)
        assertEquals(60_000L, items[0].durationMs)
    }

    @Test
    fun fromMemberFavoritesFiltersNonVideoAndFallsBackToId() {
        val items = PlaylistQueueBuilder.fromMemberFavorites(
            listOf(
                MemberFavoriteResource(id = 101L, type = 2, title = "空间视频", bvid = "BV1mem", aid = 101L),
                MemberFavoriteResource(id = 102L, type = 24, title = "番剧条目", seasonId = 88L),
                MemberFavoriteResource(id = 103L, type = 0, title = "仅有ID", bvid = null, aid = null),
            ),
        )
        assertEquals(2, items.size)
        assertEquals("BV1mem", items[0].bvid)
        assertEquals(103L, items[1].aid)
        assertEquals("av103", items[1].contentId)
    }
}
