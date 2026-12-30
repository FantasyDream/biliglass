package dev.biliglass.feature.search

import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.navigation.Destination
import dev.biliglass.navigation.Navigator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchNavigationTest {
    private class RecordingNavigator : Navigator {
        val destinations = mutableListOf<Destination>()
        override fun navigate(destination: Destination) {
            destinations += destination
        }
        override fun navigateUp(): Boolean = false
    }

    private fun feedItem(
        bvid: String? = null,
        aid: Long? = null,
        cvid: Long? = null,
        roomId: Long? = null,
        seasonId: Long? = null,
    ) = FeedItem(
        id = "id",
        occurrenceId = "occurrence",
        title = "title",
        ownerName = "owner",
        coverRes = 0,
        durationSec = 0,
        playCount = 0,
        danmakuCount = 0,
        bvid = bvid,
        aid = aid,
        cvid = cvid,
        roomId = roomId,
        seasonId = seasonId,
    )

    @Test
    fun invalidIdentifiersDoNotNavigateOrOfferUnpersistableFeedback() {
        val navigator = RecordingNavigator()
        val invalidItem = feedItem(bvid = " ", aid = 0L)
        assertFalse(invalidItem.canPersistNotInterested())
        routeFeedItem(navigator, invalidItem)
        routeSearchCard(
            navigator,
            SearchCardDto(type = SearchContentType.Video, id = "video", title = "video", aid = 0L),
        )
        assertFalse(feedItem(roomId = 0L, cvid = 0L, seasonId = 0L).canPersistNotInterested())
        routeSearchCard(
            navigator,
            SearchCardDto(type = SearchContentType.Live, id = "live", title = "live", roomId = 0L, ownerMid = 0L),
        )
        routeSearchCard(
            navigator,
            SearchCardDto(type = SearchContentType.Article, id = "article", title = "article", cvid = 0L),
        )
        routeSearchCard(
            navigator,
            SearchCardDto(type = SearchContentType.User, id = "user", title = "user", ownerMid = 0L),
        )
        routeSearchCard(
            navigator,
            SearchCardDto(type = SearchContentType.Bangumi, id = "media", title = "media", seasonId = 0L),
        )
        assertTrue(navigator.destinations.isEmpty())
    }

    @Test
    fun positiveIdentifiersRemainPersistable() {
        assertTrue(feedItem(bvid = "BV1xx411c7mD").canPersistNotInterested())
        assertTrue(feedItem(aid = 1L).canPersistNotInterested())
        assertTrue(feedItem(cvid = 1L).canPersistNotInterested())
        assertTrue(feedItem(roomId = 1L).canPersistNotInterested())
        assertTrue(feedItem(seasonId = 1L).canPersistNotInterested())
    }
}
