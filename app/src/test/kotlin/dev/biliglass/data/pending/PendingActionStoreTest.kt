package dev.biliglass.data.pending

import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.createMemoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingActionStoreTest {
    private lateinit var database: BiliDatabase
    private lateinit var store: PendingActionStore

    @Before
    fun setUp() {
        database = createMemoryDatabase()
        store = PendingActionStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun recoveryRequiresServerCheckAndNeverAutoReplaysPaymentOrPublish() = runBlocking {
        store.enqueue("user:1001", "op-fav", target = "BV1favorite", type = PendingActionType.Favorite, payload = "{}", now = 100L)
        store.enqueue("user:1001", "op-pay", target = "order:1", type = PendingActionType.Payment, payload = "{\"amount\":6}", now = 110L)
        store.enqueue("user:1001", "op-pub", target = "draft:1", type = PendingActionType.Publish, payload = "{\"title\":\"x\"}", now = 120L)
        store.enqueue("user:2002", "op-other-user", target = "BV2", type = PendingActionType.Follow, now = 130L)

        val recovered = store.recover("user:1001", now = 500L)
        assertEquals(3, recovered.size)
        assertTrue(recovered.all { it.requiresServerCheck })
        val favorite = recovered.single { it.record.operationId == "op-fav" }
        assertTrue(favorite.autoReplayAllowed)
        assertTrue(favorite.mayAutoReplayAfterReconcile)
        val payment = recovered.single { it.record.operationId == "op-pay" }
        assertFalse(payment.autoReplayAllowed)
        assertFalse(payment.mayAutoReplayAfterReconcile)
        val publish = recovered.single { it.record.operationId == "op-pub" }
        assertFalse(publish.autoReplayAllowed)
        assertFalse(publish.mayAutoReplayAfterReconcile)
        assertTrue(recovered.all { it.record.state == PendingActionState.NeedsReconcile })
        assertTrue(recovered.all { it.record.lastCheckedAt == 500L })

        // Only the affected owner is recovered; other users' intents are untouched.
        val other = store.find("user:2002", "op-other-user")!!
        assertEquals(PendingActionState.Pending, other.state)
        assertEquals(0L, other.lastCheckedAt)

        // Server reconciliation resolves intents explicitly; payment/publish stay non-replayable.
        assertTrue(store.markConfirmed("user:1001", "op-fav", now = 600L))
        assertTrue(store.markRejected("user:1001", "op-pay", now = 610L))
        val remaining = store.recover("user:1001", now = 700L)
        assertEquals(listOf("op-pub"), remaining.map { it.record.operationId })
        assertEquals("op-pub", store.all("user:1001").first { it.state == PendingActionState.NeedsReconcile }.operationId)

        val confirmed = store.find("user:1001", "op-fav")!!
        assertEquals(PendingActionState.Confirmed, confirmed.state)
        assertEquals(600L, confirmed.lastCheckedAt)
        val deleted = store.pruneResolved(before = 1_000L)
        assertEquals(2, deleted) // fav + pay
        assertNotNull(store.find("user:1001", "op-pub"))
        assertFalse(store.markConfirmed("user:1001", "missing"))
    }

    @Test
    fun unknownIntentKeyDefaultsToNonReplayableOther() = runBlocking {
        database.pendingActionDao().upsert(
            PendingActionEntity(
                owner = "user:1001",
                operationId = "op-unknown",
                target = "x",
                intentType = "future_action",
                payload = "",
                state = PendingActionState.Pending.stableKey,
                createdAt = 1L,
                updatedAt = 1L,
                lastCheckedAt = 0L,
            ),
        )
        val recovered = store.recover("user:1001").single()
        assertEquals("future_action", recovered.record.intentType)
        assertEquals(PendingActionType.Other, recovered.record.type)
        assertFalse(recovered.autoReplayAllowed)
        assertTrue(recovered.requiresServerCheck)
    }
}
