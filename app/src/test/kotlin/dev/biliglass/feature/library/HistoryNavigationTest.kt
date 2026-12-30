package dev.biliglass.feature.library

import dev.biliglass.data.contract.parseContractEnvelope
import dev.biliglass.data.library.HistoryEntry
import dev.biliglass.data.library.LibraryMappers
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryNavigationTest {
    @Test
    fun archiveEntriesOpenVideoWithPageAndResumePosition() {
        val entry = HistoryEntry(
            oid = 9007199254740995L,
            bvid = "BV1history",
            business = "archive",
            title = "视频",
            page = 2,
            cid = 99L,
        )
        assertEquals(
            VideoDetail(
                bvid = "BV1history",
                aid = 9007199254740995L,
                cid = 99L,
                page = 2,
                startMs = 12_000L,
            ),
            historyEntryDestination(entry, 12_000L),
        )
    }

    @Test
    fun articleEntriesOpenArticleDetailByCvid() {
        val article = HistoryEntry(
            oid = 888L,
            business = "article",
            title = "专栏",
        )
        assertEquals(ArticleDetail(888L), historyEntryDestination(article, null))

        val articleList = HistoryEntry(
            oid = 77L,
            business = "article-list",
            title = "专栏合集",
            cid = 777L,
        )
        assertEquals(ArticleDetail(777L), historyEntryDestination(articleList, null))
    }

    @Test
    fun liveEntriesOpenLiveRoomByOid() {
        val live = HistoryEntry(
            oid = 12345L,
            business = "live",
            title = "直播",
        )
        assertEquals(LiveRoom(12345L), historyEntryDestination(live, null))
    }

    @Test
    fun pgcEntriesOpenBangumiDetailWithEpisodeAndSeason() {
        val pgc = HistoryEntry(
            oid = 555L,
            business = "pgc",
            title = "番剧",
            epid = 556L,
            seasonId = 999L,
        )
        assertEquals(
            BangumiDetail(epId = 556L, seasonId = 999L),
            historyEntryDestination(pgc, null),
        )
    }

    @Test
    fun entriesWithoutUsableTargetsDoNotNavigate() {
        assertNull(historyEntryDestination(HistoryEntry(oid = 0L, business = "article"), null))
        assertNull(historyEntryDestination(HistoryEntry(oid = 0L, business = "live"), null))
        assertNull(historyEntryDestination(HistoryEntry(oid = 7L, business = "unknown"), null))
    }

    @Test
    fun mappedHistoryPageRoutesArticleLiveAndPgcEntries() {
        val envelope = parseContractEnvelope(
            """{"code":0,"message":"0","data":{"list":[
                {"title":"专栏","view_at":1720000003,
                 "history":{"oid":888,"business":"article","cid":0}},
                {"title":"直播","view_at":1720000002,
                 "history":{"oid":12345,"business":"live"}},
                {"title":"番剧","view_at":1720000001,
                 "history":{"oid":555,"epid":556,"season_id":999,"business":"pgc"}}
            ]}}""",
        )
        val entries = LibraryMappers.parseHistoryPage(envelope).items
        assertEquals(ArticleDetail(888L), historyEntryDestination(entries[0], null))
        assertEquals(LiveRoom(12345L), historyEntryDestination(entries[1], null))
        assertEquals(
            BangumiDetail(epId = 556L, seasonId = 999L),
            historyEntryDestination(entries[2], null),
        )
    }
}
