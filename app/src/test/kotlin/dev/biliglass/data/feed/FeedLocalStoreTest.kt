package dev.biliglass.data.feed

import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.createMemoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class FeedLocalStoreTest {
    private lateinit var database: BiliDatabase
    private lateinit var store: FeedLocalStore
    private var now = 1_000L

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = FeedLocalStore(database) { now }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun item(
        id: String,
        occurrence: String = id,
        kind: FeedKind = FeedKind.Video,
        title: String = "title-$id",
    ): FeedItem = FeedItem(
        id = id,
        occurrenceId = occurrence,
        title = title,
        ownerName = "owner",
        coverRes = 0,
        durationSec = 90,
        playCount = 1234,
        danmakuCount = 12,
        progressPermille = 250,
        kind = kind,
        hasAvatar = true,
        badCover = false,
        bvid = "BV$id",
        aid = 9007199254740993L,
        pageLabel = "P1",
        language = "zh",
    )

    @Test
    fun refreshAndAppendSwitchEntriesAndCursorAtomically() = runBlocking {
        store.replaceSnapshot(
            owner = "main:1001",
            queryKey = "recommend",
            generation = 1L,
            items = listOf(item("a"), item("b", kind = FeedKind.Bangumi)),
            nextCursor = "cursor-1",
            hasMore = true,
        )
        val first = store.load("main:1001", "recommend")!!
        assertEquals(1L, first.generation)
        assertEquals(listOf("a", "b"), first.items.map { it.id })
        assertEquals("cursor-1", first.nextCursor)
        assertTrue(first.hasMore)
        assertEquals(9007199254740993L, first.items.first().aid)
        assertEquals(FeedKind.Bangumi, first.items[1].kind)

        val appended = store.appendPage(
            owner = "main:1001",
            queryKey = "recommend",
            expectedGeneration = 1L,
            items = listOf(item("b"), item("c", kind = FeedKind.Live)),
            nextCursor = "cursor-2",
            hasMore = false,
        )
        assertTrue(appended)
        val second = store.load("main:1001", "recommend")!!
        assertEquals(listOf("a", "b", "c"), second.items.map { it.id })
        assertEquals("cursor-2", second.nextCursor)
        assertFalse(second.hasMore)
        assertEquals(1L, second.generation)
        // Same occurrence is deduplicated on append.
        assertEquals(3, database.feedLocalDao().entries("main:1001", "recommend").size)

        val staleGeneration = store.appendPage(
            owner = "main:1001",
            queryKey = "recommend",
            expectedGeneration = 0L,
            items = listOf(item("stale")),
            nextCursor = "cursor-stale",
            hasMore = true,
        )
        assertFalse(staleGeneration)
        assertEquals("cursor-2", store.load("main:1001", "recommend")!!.nextCursor)

        store.replaceSnapshot(
            owner = "main:1001",
            queryKey = "recommend",
            generation = 2L,
            items = listOf(item("fresh")),
            nextCursor = null,
            hasMore = false,
        )
        val refreshed = store.load("main:1001", "recommend")!!
        assertEquals(2L, refreshed.generation)
        assertEquals(listOf("fresh"), refreshed.items.map { it.id })
        assertNull(refreshed.nextCursor)
        assertTrue(database.feedLocalDao().entriesByContentId("main:1001", "recommend", "fresh").size == 1)
        assertTrue(database.feedLocalDao().entriesByContentId("main:1001", "recommend", "a").isEmpty())
    }

    @Test
    fun interruptedWriteLeavesPreviousCompleteSnapshotReadable() = runBlocking {
        store.replaceSnapshot(
            owner = "main:1001",
            queryKey = "recommend",
            generation = 1L,
            items = listOf(item("old-a"), item("old-b")),
            nextCursor = "old-cursor",
            hasMore = true,
        )

        val failed = runCatching {
            store.replaceSnapshot(
                owner = "main:1001",
                queryKey = "recommend",
                generation = 2L,
                items = listOf(item("new-a")),
                nextCursor = "new-cursor",
                hasMore = false,
                afterEntriesWritten = { throw IOException("simulated process interruption") },
            )
        }
        assertTrue(failed.isFailure)
        val afterFailedRefresh = store.load("main:1001", "recommend")!!
        assertEquals(1L, afterFailedRefresh.generation)
        assertEquals(listOf("old-a", "old-b"), afterFailedRefresh.items.map { it.id })
        assertEquals("old-cursor", afterFailedRefresh.nextCursor)
        assertTrue(afterFailedRefresh.hasMore)
        assertEquals(2, database.feedLocalDao().entries("main:1001", "recommend").size)

        val failedAppend = runCatching {
            store.appendPage(
                owner = "main:1001",
                queryKey = "recommend",
                expectedGeneration = 1L,
                items = listOf(item("new-c")),
                nextCursor = "new-cursor",
                hasMore = false,
                afterEntriesWritten = { throw IOException("simulated append interruption") },
            )
        }
        assertTrue(failedAppend.isFailure)
        val afterFailedAppend = store.load("main:1001", "recommend")!!
        assertEquals(listOf("old-a", "old-b"), afterFailedAppend.items.map { it.id })
        assertEquals("old-cursor", afterFailedAppend.nextCursor)
        assertTrue(database.feedLocalDao().entriesByContentId("main:1001", "recommend", "new-c").isEmpty())
    }

    @Test
    fun ownersAndQueriesAreIsolatedAndExpiredSnapshotsArePruned() = runBlocking {
        store.replaceSnapshot("main:1001", "q1", 1L, listOf(item("u1")), null, false)
        now = 2_000L
        store.replaceSnapshot("recommend:2002", "q1", 1L, listOf(item("u2")), null, false)
        now = 5_000L
        assertNotNull(store.load("main:1001", "q1"))
        assertNull(store.load("main:2002", "q1"))
        assertEquals("u2", store.load("recommend:2002", "q1")!!.items.single().id)

        val removed = store.pruneExpired(now = 5_000L + 10_000L, ttlMillis = 10_000L)
        assertEquals(2, removed)
        assertNull(store.load("main:1001", "q1"))
        assertNull(store.load("recommend:2002", "q1"))
        assertTrue(database.feedLocalDao().entries("main:1001", "q1").isEmpty())

        val tooMany = List(1_001) { item("x$it") }
        val oversized = runCatching {
            store.replaceSnapshot("main:1001", "q1", 1L, tooMany, null, false)
        }
        assertTrue(oversized.isFailure)
    }

    @Test
    fun networkMetadataRoundTripsThroughSqlite() = runBlocking {
        val rich = item("net").copy(
            coverUrl = "https://i0.hdslb.com/cover.jpg",
            avatarUrl = "https://i0.hdslb.com/avatar.jpg",
            ownerMid = 9007199254740993L,
            cid = 1234567890123L,
            publishedAtSec = 1_700_000_000L,
            likeCount = 42_000L,
            followed = true,
            tname = "知识",
            seasonId = 88L,
            epId = 99L,
            roomId = 7L,
            cvid = 6L,
            isUserResult = true,
        )
        store.replaceSnapshot("recommend:2002", "recommend", 1L, listOf(rich), null, false)
        val restored = store.load("recommend:2002", "recommend")!!.items.single()
        assertEquals(rich.coverUrl, restored.coverUrl)
        assertEquals(rich.avatarUrl, restored.avatarUrl)
        assertEquals(rich.ownerMid, restored.ownerMid)
        assertEquals(rich.cid, restored.cid)
        assertEquals(rich.publishedAtSec, restored.publishedAtSec)
        assertEquals(rich.likeCount, restored.likeCount)
        assertTrue(restored.followed)
        assertEquals("知识", restored.tname)
        assertEquals(88L, restored.seasonId)
        assertEquals(99L, restored.epId)
        assertEquals(7L, restored.roomId)
        assertEquals(6L, restored.cvid)
        assertTrue(restored.isUserResult)
    }
}
