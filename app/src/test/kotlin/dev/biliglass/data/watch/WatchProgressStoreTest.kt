package dev.biliglass.data.watch

import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.createMemoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WatchProgressStoreTest {
    private lateinit var database: BiliDatabase
    private lateinit var store: WatchProgressStore
    private var now = 1_000L

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = WatchProgressStore(database) { now }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun update(
        position: Long,
        updatedAt: Long,
        session: Long,
        allowRewind: Boolean = false,
        owner: String = "user:1001",
        cid: Long = 42L,
    ) = ProgressUpdate(
        owner = owner,
        contentKind = WatchContentKind.Video,
        contentId = "BV1progress",
        cid = cid,
        positionMs = position,
        durationMs = 10_000L,
        updatedAt = updatedAt,
        sessionOrder = session,
        allowRewind = allowRewind,
    )

    @Test
    fun staleOlderSessionAndOlderTimestampCannotOverwriteNewProgress() = runBlocking {
        assertTrue(store.save(update(position = 1_000L, updatedAt = 100L, session = 2L)) is ProgressSaveResult.Saved)
        // Old callback from an earlier playback session, even with a newer wall timestamp.
        val olderSession = store.save(update(position = 8_000L, updatedAt = 500L, session = 1L))
        assertTrue(olderSession is ProgressSaveResult.Stale)
        // Delayed callback from the same session with an older timestamp.
        val olderTimestamp = store.save(update(position = 9_000L, updatedAt = 90L, session = 2L))
        assertTrue(olderTimestamp is ProgressSaveResult.Stale)
        val kept = store.load("user:1001", WatchContentKind.Video, "BV1progress", 42L)!!
        assertEquals(1_000L, kept.positionMs)
        assertEquals(2L, kept.sessionOrder)

        // Same session moving forward with a newer timestamp is accepted.
        val forward = store.save(update(position = 2_500L, updatedAt = 200L, session = 2L))
        assertTrue(forward is ProgressSaveResult.Saved)
        // Backward jump without explicit user rewind is rejected.
        val accidentalBackward = store.save(update(position = 500L, updatedAt = 300L, session = 2L))
        assertTrue(accidentalBackward is ProgressSaveResult.Stale)
        assertEquals(2_500L, store.load("user:1001", WatchContentKind.Video, "BV1progress", 42L)!!.positionMs)

        // Explicit rewind is persisted.
        val rewind = store.save(update(position = 100L, updatedAt = 400L, session = 2L, allowRewind = true))
        assertTrue(rewind is ProgressSaveResult.Saved)
        assertEquals(100L, (rewind as ProgressSaveResult.Saved).progress.positionMs)
        assertEquals(100L, store.load("user:1001", WatchContentKind.Video, "BV1progress", 42L)!!.positionMs)

        // A new session may restart from the beginning.
        val newSession = store.save(update(position = 0L, updatedAt = 500L, session = 3L))
        assertTrue(newSession is ProgressSaveResult.Saved)
        assertEquals(0L, store.load("user:1001", WatchContentKind.Video, "BV1progress", 42L)!!.positionMs)
    }

    @Test
    fun progressIsPerOwnerCidAndOrderedByUpdatedAtAndPruned() = runBlocking {
        store.save(update(position = 100L, updatedAt = 100L, session = 1L, owner = "user:1001"))
        store.save(update(position = 200L, updatedAt = 600L, session = 1L, owner = "user:1001", cid = 43L))
        store.save(update(position = 300L, updatedAt = 700L, session = 1L, owner = "user:2002"))
        assertEquals(2, store.recent("user:1001").size)
        assertEquals(43L, store.recent("user:1001").first().cid)
        assertEquals("user:2002", store.recent("user:2002").single().owner)
        assertNull(store.load("user:2002", WatchContentKind.Video, "BV1progress", 99L))

        now = 1_000L
        val deleted = store.pruneExpired(now = 1_000L, ttlMillis = 500L)
        assertEquals(1, deleted) // updatedAt=100 expired, others kept
        assertEquals(1, store.recent("user:1001").size)
        store.clearOwner("user:2002")
        assertTrue(store.recent("user:2002").isEmpty())
    }

    @Test
    fun deleteByCidRemovesOnePageWhileDeleteByContentClearsRemainingPages() = runBlocking {
        store.save(update(position = 100L, updatedAt = 100L, session = 1L, cid = 42L))
        store.save(update(position = 200L, updatedAt = 200L, session = 1L, cid = 43L))
        assertEquals(1, store.deleteByCid("user:1001", 42L))
        assertNull(store.load("user:1001", WatchContentKind.Video, "BV1progress", 42L))
        assertEquals(200L, store.load("user:1001", WatchContentKind.Video, "BV1progress", 43L)!!.positionMs)
        assertEquals(1, store.deleteByContentId("user:1001", "BV1progress"))
        assertNull(store.load("user:1001", WatchContentKind.Video, "BV1progress", 43L))
        assertEquals(0, store.deleteByContentId("user:1001", " "))
        assertEquals(0, store.deleteByCid("user:1001", 0L))
    }
}
