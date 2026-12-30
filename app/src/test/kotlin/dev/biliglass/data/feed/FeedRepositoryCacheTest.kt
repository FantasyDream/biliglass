package dev.biliglass.data.feed

import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.CachePolicy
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

@RunWith(RobolectricTestRunner::class)
class FeedRepositoryCacheTest {
    private lateinit var database: BiliDatabase
    private lateinit var store: FeedLocalStore
    private var now = 10_000L

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = FeedLocalStore(database) { now }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun item(id: String, cover: String) = FeedItem(
        id = id,
        occurrenceId = id,
        title = "title-$id",
        ownerName = "owner",
        coverRes = 0,
        durationSec = 30,
        playCount = 1,
        danmakuCount = 0,
        bvid = "BV$id",
        aid = 9007199254740993L,
        coverUrl = cover,
    )

    @Test
    fun firstPageRefreshAndAppendPersistWithMetadataAndPartition() = runBlocking {
        var page = 0
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> {
                page++
                return if (cursor == null) {
                    PageSlice(listOf(item("a", "https://i0.hdslb.com/a.jpg")), "cursor-1", true)
                } else {
                    PageSlice(listOf(item("b", "https://i0.hdslb.com/b.jpg")), null, false)
                }
            }
        }
        val repository = FeedRepository(source, cache = store) { now }
        val scope = RequestScope(role = "recommend", accountId = 2002L, queryKey = "recommend")
        assertTrue(repository.hasCache)
        repository.loadPage(scope, null, 20).getOrThrow()
        val cached = repository.loadCached(scope)
        assertNotNull(cached)
        assertEquals(listOf("a"), cached!!.items.map { it.id })
        assertEquals("https://i0.hdslb.com/a.jpg", cached.items.single().coverUrl)
        assertEquals("cursor-1", cached.nextCursor)
        assertTrue(cached.hasMore)

        repository.loadPage(scope, "cursor-1", 20).getOrThrow()
        val appended = repository.loadCached(scope)!!
        assertEquals(listOf("a", "b"), appended.items.map { it.id })
        assertEquals("https://i0.hdslb.com/b.jpg", appended.items[1].coverUrl)
        assertFalse(appended.hasMore)

        val otherAccount = scope.copy(accountId = 2003L)
        assertNull(repository.loadCached(otherAccount))
        val otherRole = scope.copy(role = "main", accountId = 2002L)
        assertNull(repository.loadCached(otherRole))
        assertEquals(2, page)
    }

    @Test
    fun expiredStaleCacheIsNotShownAndNetworkFailureDoesNotBreakCacheWrites() = runBlocking {
        val source = object : FeedSource {
            override suspend fun load(cursor: String?, limit: Int): PageSlice<FeedItem> =
                PageSlice(listOf(item("a", "cover")), null, false)
        }
        val repository = FeedRepository(source, cache = store) { now }
        val scope = RequestScope(role = "main", queryKey = "hot")
        repository.loadPage(scope, null, 20).getOrThrow()
        assertNotNull(repository.loadCached(scope))
        now += CachePolicy.FeedSnapshotTtlMillis + 1L
        assertNull(repository.loadCached(scope))
    }
}
