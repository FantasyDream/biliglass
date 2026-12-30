package dev.biliglass.feature.feed

import dev.biliglass.data.feed.FeedItem
import dev.biliglass.designsystem.components.BiliIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPeekTest {
    private fun item(
        ownerMid: Long? = 42L,
        aid: Long? = 9001L,
        bvid: String? = "BV1xx411c7mD",
        occurrenceId: String = "occ:1",
    ) = FeedItem(
        id = "id1",
        occurrenceId = occurrenceId,
        title = "测试视频",
        ownerName = "UP 主",
        coverRes = 0,
        durationSec = 125,
        playCount = 12_000L,
        danmakuCount = 34,
        ownerMid = ownerMid,
        aid = aid,
        bvid = bvid,
    )

    private val noop: () -> Unit = {}

    @Test
    fun compactSectionKeepsOrderIdsLabelsAndIcons() {
        val menu = buildVideoPeekMenu(
            item = item(),
            canSearchOwner = false,
            actions = VideoPeekActions(
                onLater = noop,
                onFavorite = noop,
                onShare = noop,
            ),
        )
        assertEquals(1, menu.sections.size)
        val compact = menu.sections[0]
        assertTrue(compact.compact)
        assertEquals(listOf("later", "favorite", "share"), compact.items.map { it.id })
        assertEquals(listOf("稍后看", "收藏", "分享"), compact.items.map { it.label })
        assertEquals(
            listOf(BiliIcons.Bookmark, BiliIcons.Favorite, BiliIcons.Share),
            compact.items.map { it.icon },
        )
    }

    @Test
    fun regularSectionKeepsOrderAndCapabilities() {
        val menu = buildVideoPeekMenu(
            item = item(ownerMid = 42L),
            canSearchOwner = true,
            actions = VideoPeekActions(
                onLater = noop,
                onSearchOwner = noop,
                onNotInterested = noop,
                onBlockOwner = noop,
            ),
        )
        assertEquals(2, menu.sections.size)
        val regular = menu.sections[1]
        assertFalse(regular.compact)
        assertEquals(
            listOf("search_owner", "not_interested", "block_owner"),
            regular.items.map { it.id },
        )
        assertEquals(
            listOf("搜索 UP 主", "不感兴趣", "屏蔽该 UP 主"),
            regular.items.map { it.label },
        )
        assertEquals(
            listOf(BiliIcons.Search, BiliIcons.MoreVert, BiliIcons.Close),
            regular.items.map { it.icon },
        )
    }

    @Test
    fun searchOwnerRequiresPositiveOwnerMidAndCallback() {
        val withCallback = VideoPeekActions(onSearchOwner = noop)
        val noOwner = buildVideoPeekMenu(item(ownerMid = null), true, withCallback)
        assertTrue(noOwner.sections.all { section -> section.items.none { it.id == "search_owner" } })

        val zeroOwner = buildVideoPeekMenu(item(ownerMid = 0L), true, withCallback)
        assertTrue(zeroOwner.sections.all { section -> section.items.none { it.id == "search_owner" } })

        val disabledSearch = buildVideoPeekMenu(item(ownerMid = 42L), false, withCallback)
        assertTrue(disabledSearch.sections.all { section -> section.items.none { it.id == "search_owner" } })

        val noCallback = buildVideoPeekMenu(item(ownerMid = 42L), true, VideoPeekActions())
        assertTrue(noCallback.sections.all { section -> section.items.none { it.id == "search_owner" } })

        val enabled = buildVideoPeekMenu(item(ownerMid = 42L), true, withCallback)
        assertTrue(enabled.sections.flatMap { it.items }.any { it.id == "search_owner" })
    }

    @Test
    fun feedbackRowsAreOmittedWhenCallbacksAreNull() {
        val compactOnly = buildVideoPeekMenu(
            item = item(),
            canSearchOwner = true,
            actions = VideoPeekActions(onLater = noop, onFavorite = noop, onShare = noop),
        )
        assertEquals(1, compactOnly.sections.size)
        assertTrue(compactOnly.sections[0].compact)

        val notInterestedOnly = buildVideoPeekMenu(
            item = item(ownerMid = 42L),
            canSearchOwner = false,
            actions = VideoPeekActions(onNotInterested = noop),
        )
        assertEquals(1, notInterestedOnly.sections.size)
        val regular = notInterestedOnly.sections[0]
        assertFalse(regular.compact)
        assertEquals(listOf("not_interested"), regular.items.map { it.id })

        val blockWithoutOwner = buildVideoPeekMenu(
            item = item(ownerMid = null),
            canSearchOwner = false,
            actions = VideoPeekActions(onBlockOwner = noop),
        )
        assertTrue(blockWithoutOwner.isEmpty)
    }

    @Test
    fun emptyMenuWhenNoActionsAreAvailable() {
        val menu = buildVideoPeekMenu(item(), canSearchOwner = true, actions = VideoPeekActions())
        assertTrue(menu.sections.isEmpty())
        assertTrue(menu.isEmpty)
        assertFalse(VideoPeekActions(onOpen = noop).hasPeekAction)
        assertTrue(VideoPeekActions(onLater = noop).hasPeekAction)
    }

    @Test
    fun actionIdMappingDispatchesOnlyAvailableCallbacks() {
        val calls = mutableListOf<String>()
        val actions = VideoPeekActions(
            onLater = { calls += "later" },
            onFavorite = { calls += "favorite" },
            onShare = { calls += "share" },
            onSearchOwner = { calls += "search_owner" },
            onNotInterested = { calls += "not_interested" },
            onBlockOwner = { calls += "block_owner" },
        )
        assertTrue(dispatchVideoPeekAction("later", actions))
        assertTrue(dispatchVideoPeekAction("favorite", actions))
        assertTrue(dispatchVideoPeekAction("share", actions))
        assertTrue(dispatchVideoPeekAction("search_owner", actions))
        assertTrue(dispatchVideoPeekAction("not_interested", actions))
        assertTrue(dispatchVideoPeekAction("block_owner", actions))
        assertEquals(
            listOf("later", "favorite", "share", "search_owner", "not_interested", "block_owner"),
            calls,
        )
        assertNull(resolveVideoPeekAction("unknown", actions))
        assertFalse(dispatchVideoPeekAction("unknown", actions))
        assertFalse(dispatchVideoPeekAction("favorite", VideoPeekActions(onLater = noop)))
        assertNull(resolveVideoPeekAction("favorite", VideoPeekActions(onLater = noop)))
    }

    @Test
    fun identityPreservesOccurrenceAccountAndVideoIds() {
        val identity = videoPeekIdentity(
            item = item(aid = 9001L, bvid = "BV1xx411c7mD", occurrenceId = "occ:item"),
            accountId = 77L,
        )
        assertEquals("occ:item", identity.occurrenceId)
        assertEquals(77L, identity.accountId ?: -1L)
        assertEquals(9001L, identity.mediaId ?: -1L)
        assertEquals("BV1xx411c7mD", identity.bvid)

        val override = videoPeekIdentity(
            item = item(occurrenceId = "occ:item"),
            accountId = null,
            occurrenceId = "occ:override",
        )
        assertEquals("occ:override", override.occurrenceId)
        assertNull(override.accountId)

        val cvidFallback = videoPeekIdentity(
            item = item(aid = null, bvid = null).copy(cvid = 1234L),
            accountId = null,
        )
        assertEquals(1234L, cvidFallback.mediaId ?: -1L)
        assertNull(cvidFallback.bvid)
    }

    @Test
    fun shareLinkPrefersBvidThenFallsBackToAid() {
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            videoShareLink(item(aid = 9001L, bvid = "BV1xx411c7mD")),
        )
        assertEquals(
            "https://www.bilibili.com/video/av9001",
            videoShareLink(item(aid = 9001L, bvid = null)),
        )
    }
}
