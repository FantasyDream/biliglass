package dev.biliglass.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlinx.coroutines.test.runTest

@RunWith(RobolectricTestRunner::class)
class LinkResolverTest {
    @Test
    fun articleAndCollectionAliasesKeepTheirDestinationAndLongIds() {
        val id = 9007199254740993L
        for (url in listOf(
            "http://www.bilibili.com/read/mobile?id=$id",
            "https://m.bilibili.com/mobile/read/cv$id",
            "https://www.bilibili.com/h5/note-app?cvid=$id",
            "bilibili://article/mobile?id=$id",
        )) assertEquals(url, LinkResolution.Open(ArticleDetail(id)), LinkResolver.resolve(url))
        for (url in listOf(
            "https://www.bilibili.com/read/mobile-readlist/rl$id",
            "https://www.bilibili.com/list/readlist?list_id=$id",
            "https://www.bilibili.com/articlelist/$id",
            "https://www.bilibili.com/rl$id",
            "bilibili://readlist/rl$id",
        )) assertEquals(url, LinkResolution.Open(ArticleCollection(id)), LinkResolver.resolve(url))
        val invalid = "https://www.bilibili.com/read/mobile?id=0"
        assertEquals(LinkResolution.ControlledWeb(invalid), LinkResolver.resolve(invalid))
        val external = "https://bilibili.com.example.org/read/cv1"
        assertEquals(LinkResolution.External(external), LinkResolver.resolve(external))
    }

    @Test
    fun resolvesVideoAppAndWebLinks() {
        assertEquals(
            LinkResolution.Open(VideoDetail(bvid = "BV1xx411c7mD", page = 2, startMs = 90_000)),
            LinkResolver.resolve("bilibili://video/BV1xx411c7mD?p=2&t=90"),
        )
        assertEquals(
            LinkResolution.Open(VideoDetail(aid = 170001L, page = 3, startMs = 1234)),
            LinkResolver.resolve("https://www.bilibili.com/video/av170001?p=3&start_progress=1234"),
        )
        assertEquals(
            LinkResolution.Open(VideoDetail(aid = 9007199254740993L, page = 1, startMs = 3_723_000)),
            LinkResolver.resolve("https://m.bilibili.com/video/av9007199254740993?t=1:02:03"),
        )
    }

    @Test
    fun resolvesBangumiLiveSpaceAndSearch() {
        assertEquals(LinkResolution.Open(BangumiDetail(epId = 123456L)), LinkResolver.resolve("https://www.bilibili.com/bangumi/play/ep123456"))
        assertEquals(LinkResolution.Open(BangumiDetail(seasonId = 39708L)), LinkResolver.resolve("bilibili://bangumi/play/ss39708"))
        assertEquals(LinkResolution.Open(LiveRoom(2233)), LinkResolver.resolve("bilibili://live/2233"))
        assertEquals(LinkResolution.Open(MemberSpace(42)), LinkResolver.resolve("https://space.bilibili.com/42"))
        assertEquals(LinkResolution.Open(Search("测试")), LinkResolver.resolve("https://search.bilibili.com/search?keyword=%E6%B5%8B%E8%AF%95"))
    }

    @Test
    fun unknownAndExternalLinksAreControlled() {
        assertTrue(LinkResolver.resolve("https://b23.tv/abc") is LinkResolution.ControlledWeb)
        assertEquals(LinkResolution.Open(ArticleDetail(123)), LinkResolver.resolve("https://www.bilibili.com/read/cv123"))
        assertEquals(LinkResolution.External("https://example.com/a"), LinkResolver.resolve("https://example.com/a"))
        assertTrue(LinkResolver.resolve("bilibili://unknown/1") is LinkResolution.Rejected)
        assertTrue(LinkResolver.resolve("") is LinkResolution.Rejected)
        assertTrue(LinkResolver.resolve("not a url").let { it is LinkResolution.Rejected || it is LinkResolution.External })
        assertTrue(LinkResolver.resolve("https://www.bilibili.com/video/not-an-id") is LinkResolution.Rejected)
    }

    @Test
    fun resolvesExtendedDestinationsWithoutDroppingIds() {
        assertEquals(
            LinkResolution.Open(DynamicDetail("9007199254740993", 2)),
            LinkResolver.resolve("https://t.bilibili.com/9007199254740993?type=2"),
        )
        assertEquals(
            LinkResolution.Open(TopicDetail(topicId = 4567L)),
            LinkResolver.resolve("https://www.bilibili.com/v/topic/detail/?topic_id=4567"),
        )
        assertEquals(
            LinkResolution.Open(Search("测试", "bangumi", "click")),
            LinkResolver.resolve("https://search.bilibili.com/bangumi?keyword=%E6%B5%8B%E8%AF%95&order=click"),
        )
        assertEquals(LinkResolution.Open(LiveRoom(2233)), LinkResolver.resolve("https://live.bilibili.com/2233"))
        assertEquals(LinkResolution.Open(MemberSpace(42, "video")), LinkResolver.resolve("https://space.bilibili.com/42/video"))
        assertEquals(LinkResolution.Open(MessageCenter("reply")), LinkResolver.resolve("https://message.bilibili.com/"))
        assertEquals(LinkResolution.Open(AccountManagement), LinkResolver.resolve("bilibili://user_center"))
        assertEquals(LinkResolution.Open(ArticleDetail(9007199254740993L)), LinkResolver.resolve("bilibili://article/cv9007199254740993"))
    }

    @Test
    fun resolvesSearchContentAliasesAndControlledUnknownPolicy() {
        assertEquals(
            LinkResolution.Open(Search("测试", "all", "totalrank")),
            LinkResolver.resolve("https://search.bilibili.com/all?keyword=%E6%B5%8B%E8%AF%95"),
        )
        assertEquals(
            LinkResolution.Open(Search("测试", "user", "totalrank")),
            LinkResolver.resolve("bilibili://search?keyword=%E6%B5%8B%E8%AF%95&type=user"),
        )
        assertEquals(
            LinkResolution.Open(Search("测试", "cinema", "totalrank")),
            LinkResolver.resolve("https://search.bilibili.com/cinema?keyword=%E6%B5%8B%E8%AF%95"),
        )
        assertEquals(
            LinkResolution.Open(Search("测试", "article", "totalrank")),
            LinkResolver.resolve("https://search.bilibili.com/article?keyword=%E6%B5%8B%E8%AF%95"),
        )
        assertTrue(
            LinkResolver.resolve("https://www.bilibili.com/unknown/path", UnknownLinkPolicy.Web)
                is LinkResolution.ControlledWeb,
        )
    }

    @Test
    fun linkGateIgnoresRepeatedIntent() {
        val gate = LinkGate()
        assertFalse(gate.shouldHandle(null))
        assertTrue(gate.shouldHandle("bilibili://video/BV1"))
        assertFalse(gate.shouldHandle("bilibili://video/BV1"))
        assertTrue(gate.shouldHandle("bilibili://video/BV2"))
        gate.reset()
        assertTrue(gate.shouldHandle("bilibili://video/BV2"))
    }

    @Test
    fun resolvesFavoriteFolderLinksNatively() {
        assertEquals(
            LinkResolution.Open(FavoriteDetail(9007199254740993L)),
            LinkResolver.resolve("https://www.bilibili.com/medialist/detail/ml9007199254740993"),
        )
        assertEquals(
            LinkResolution.Open(FavoriteDetail(777L)),
            LinkResolver.resolve("bilibili://medialist/777"),
        )
    }

    @Test
    fun resolvesDynamicAndArticleVariantsAndUnknownPolicy() {
        assertEquals(
            LinkResolution.Open(DynamicDetail("123456", 1)),
            LinkResolver.resolve("https://www.bilibili.com/dynamic/123456"),
        )
        assertEquals(
            LinkResolution.Open(ArticleDetail(123)),
            LinkResolver.resolve("https://www.bilibili.com/cv123"),
        )
        assertEquals(
            LinkResolution.Open(ArticleDetail(456)),
            LinkResolver.resolve("https://www.bilibili.com/article/cv456"),
        )
        assertEquals(
            LinkResolution.Open(DynamicDetail("9007199254740993", 2)),
            LinkResolver.resolve("bilibili://dynamic/9007199254740993?type=2"),
        )
        assertEquals(
            LinkResolution.ControlledWeb("https://www.bilibili.com/unknown/path"),
            LinkResolver.resolve("https://www.bilibili.com/unknown/path"),
        )
        assertEquals(
            LinkResolution.External("https://www.bilibili.com/unknown/path"),
            LinkResolver.resolve("https://www.bilibili.com/unknown/path", UnknownLinkPolicy.Browser),
        )
    }

    @Test
    fun resolvesPiliSchemeVariantsAndVideoMetadata() {
        assertEquals(
            LinkResolution.Open(BangumiDetail(seasonId = 39708L)),
            LinkResolver.resolve("bilibili://bangumi/season/39708"),
        )
        assertEquals(
            LinkResolution.Open(BangumiDetail(seasonId = 39708L)),
            LinkResolver.resolve("https://www.bilibili.com/bangumi/season/ss39708"),
        )
        assertEquals(
            LinkResolution.Open(BangumiDetail(epId = 123456L)),
            LinkResolver.resolve("bilibili://pgc/season/ep/123456?h5_awaken_params=random"),
        )
        assertEquals(
            LinkResolution.Open(DynamicDetail("9007199254740993", 2)),
            LinkResolver.resolve("bilibili://following/detail/9007199254740993?type=2"),
        )
        assertEquals(
            LinkResolution.Open(ArticleDetail(123L)),
            LinkResolver.resolve("bilibili://following/detail/cv123"),
        )
        assertEquals(
            LinkResolution.Open(DynamicDetail("456", 2)),
            LinkResolver.resolve("bilibili://album/456"),
        )
        assertEquals(
            LinkResolution.Open(
                VideoDetail(
                    aid = 123L,
                    cid = 55L,
                    startMs = 7_000L,
                    commentRootRpid = 777L,
                    commentDialogRpid = 888L,
                ),
            ),
            LinkResolver.resolve(
                "bilibili://video/123?dm_progress=10000&cid=55&comment_root_id=777&comment_secondary_id=888",
            ),
        )
        assertEquals(
            LinkResolution.Open(
                VideoDetail(aid = 123L, commentRootRpid = 777L, commentDialogRpid = 888L),
            ),
            LinkResolver.resolve("bilibili://comment/detail/1/123/777?anchor=888"),
        )
        assertEquals(
            LinkResolution.Open(TopicDetail(topicId = 4567L)),
            LinkResolver.resolve("bilibili://m.bilibili.com/topic-detail?topic_id=4567"),
        )
        assertEquals(
            LinkResolution.Open(MusicDetail("MA123")),
            LinkResolver.resolve("https://music.bilibili.com/pc/music-detail?music_id=MA123"),
        )
        assertEquals(
            LinkResolution.ControlledWeb("https://www.bilibili.com/video/BV1xx411c7mD"),
            LinkResolver.resolve("bilibili://browser?url=https%3A%2F%2Fwww.bilibili.com%2Fvideo%2FBV1xx411c7mD"),
        )
        assertEquals(LinkResolution.Open(Ranking), LinkResolver.resolve("bilibili://rank"))
        assertEquals(LinkResolution.Open(History), LinkResolver.resolve("bilibili://history"))
        assertEquals(LinkResolution.Open(Login), LinkResolver.resolve("bilibili://login"))
        assertEquals(LinkResolution.Open(Favorites), LinkResolver.resolve("bilibili://main/favorite?tab=video"))
        assertTrue(LinkResolver.resolve("b23.tv/abc") is LinkResolution.ControlledWeb)
    }

    @Test
    fun b23ShortLinksResolveRedirectsSafely() = runTest {
        assertTrue(B23Resolver.isShortLink("https://b23.tv/abc"))
        assertFalse(B23Resolver.isShortLink("https://www.bilibili.com/video/BV1"))
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD",
            B23Resolver.resolveLocation("https://b23.tv/abc", "https://www.bilibili.com/video/BV1xx411c7mD"),
        )
        assertEquals(
            "https://www.bilibili.com/video/BV1xx",
            B23Resolver.resolveLocation("https://b23.tv/abc", "https://www.bilibili.com/video/BV1xx"),
        )
        assertEquals(null, B23Resolver.resolveLocation("https://b23.tv/abc", "https://evil.example/a"))
        val resolved = B23Resolver.resolve("https://b23.tv/abc") {
            "https://www.bilibili.com/video/BV1xx411c7mD?p=2"
        }
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD?p=2", resolved)
    }

    @Test
    fun resolvesClassroomMusicPlaylistAndUnsupportedWebFallbacks() {
        assertEquals(
            LinkResolution.Open(ClassroomDetail(seasonId = 123456L)),
            LinkResolver.resolve("bilibili://cheese/season/123456"),
        )
        assertEquals(
            LinkResolution.Open(MusicDetail("MA123")),
            LinkResolver.resolve("https://music.bilibili.com/h5-music-detail?music_id=MA123"),
        )
        assertEquals(
            LinkResolution.Open(Favorites),
            LinkResolver.resolve("bilibili://music/playlist/123"),
        )
        assertEquals(
            LinkResolution.Open(VideoDetail(bvid = "BV1xx411c7mD")),
            LinkResolver.resolve("https://www.bilibili.com/playlist/pl123?bvid=BV1xx411c7mD"),
        )
        assertEquals(
            LinkResolution.Open(ArticleCollection(123L)),
            LinkResolver.resolve("https://www.bilibili.com/read/readlist/rl123"),
        )
        assertEquals(
            LinkResolution.Open(BangumiDetail(epId = 123L, seasonId = 456L)),
            LinkResolver.resolve("bilibili://pgc/season/ep/123/ss456"),
        )
        assertEquals(
            LinkResolution.ControlledWeb("https://search.bilibili.com/"),
            LinkResolver.resolve("https://search.bilibili.com/"),
        )
    }
}
