package dev.biliglass.data.pending

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import dev.biliglass.data.storage.BiliDatabase

enum class PendingActionType(val stableKey: String, val autoReplayAllowed: Boolean) {
    Favorite("favorite", true),
    Follow("follow", true),
    Coin("coin", true),
    WatchHistory("watch_history", true),
    Payment("payment", false),
    Publish("publish", false),
    Other("other", false),
    ;

    companion object {
        fun fromStableKey(key: String): PendingActionType =
            entries.firstOrNull { it.stableKey == key } ?: Other
    }
}

enum class PendingActionState(val stableKey: String) {
    Pending("pending"),
    NeedsReconcile("needs_reconcile"),
    Confirmed("confirmed"),
    Rejected("rejected"),
    ;

    companion object {
        fun fromStableKey(key: String): PendingActionState =
            entries.firstOrNull { it.stableKey == key } ?: Pending
    }
}

@Entity(
    tableName = "pending_actions",
    primaryKeys = ["owner", "operationId"],
    indices = [Index(value = ["owner", "state"])],
)
data class PendingActionEntity(
    val owner: String,
    val operationId: String,
    val target: String,
    val intentType: String,
    val payload: String,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0")
    val lastCheckedAt: Long = 0L,
)

@Dao
interface PendingActionDao {
    @Query("SELECT * FROM pending_actions WHERE owner = :owner AND operationId = :operationId")
    suspend fun find(owner: String, operationId: String): PendingActionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PendingActionEntity)

    @Query(
        "SELECT * FROM pending_actions WHERE owner = :owner AND state IN ('pending', 'needs_reconcile') " +
            "ORDER BY createdAt ASC",
    )
    suspend fun unresolved(owner: String): List<PendingActionEntity>

    @Query("SELECT * FROM pending_actions WHERE owner = :owner ORDER BY updatedAt DESC")
    suspend fun all(owner: String): List<PendingActionEntity>

    @Query("DELETE FROM pending_actions WHERE state IN ('confirmed', 'rejected') AND updatedAt < :cutoff")
    suspend fun deleteResolvedBefore(cutoff: Long): Int

    @Query("DELETE FROM pending_actions WHERE owner = :owner")
    suspend fun deleteOwner(owner: String)
}

data class PendingActionRecord(
    val owner: String,
    val operationId: String,
    val target: String,
    val intentType: String,
    val payload: String,
    val state: PendingActionState,
    val type: PendingActionType,
    val createdAt: Long,
    val updatedAt: Long,
    val lastCheckedAt: Long,
)

data class RecoveredPendingAction(
    val record: PendingActionRecord,
    val requiresServerCheck: Boolean,
    val autoReplayAllowed: Boolean,
) {
    /** Payment/publish intents never replay automatically; all intents query server state first. */
    val mayAutoReplayAfterReconcile: Boolean
        get() = requiresServerCheck && autoReplayAllowed
}

/**
 * Durable business intent journal. Recovery moves unresolved intents to NeedsReconcile and makes
 * the caller query the server first; payment/publish intents are never auto-replayed.
 */
class PendingActionStore(
    private val database: BiliDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao: PendingActionDao get() = database.pendingActionDao()

    suspend fun enqueue(
        owner: String,
        operationId: String,
        target: String,
        type: PendingActionType,
        payload: String = "",
        now: Long = clock(),
    ): PendingActionRecord {
        require(owner.isNotBlank()) { "owner must not be blank" }
        require(operationId.isNotBlank()) { "operationId must not be blank" }
        require(target.isNotBlank()) { "target must not be blank" }
        val entity = PendingActionEntity(
            owner = owner,
            operationId = operationId,
            target = target,
            intentType = type.stableKey,
            payload = payload,
            state = PendingActionState.Pending.stableKey,
            createdAt = now,
            updatedAt = now,
            lastCheckedAt = 0L,
        )
        dao.upsert(entity)
        return entity.toRecord()
    }

    suspend fun find(owner: String, operationId: String): PendingActionRecord? =
        dao.find(owner, operationId)?.toRecord()

    suspend fun all(owner: String): List<PendingActionRecord> = dao.all(owner).map { it.toRecord() }

    suspend fun markConfirmed(owner: String, operationId: String, now: Long = clock()): Boolean =
        markState(owner, operationId, PendingActionState.Confirmed, now)

    suspend fun markRejected(owner: String, operationId: String, now: Long = clock()): Boolean =
        markState(owner, operationId, PendingActionState.Rejected, now)

    private suspend fun markState(
        owner: String,
        operationId: String,
        state: PendingActionState,
        now: Long,
    ): Boolean = database.withTransaction {
        val existing = dao.find(owner, operationId) ?: return@withTransaction false
        dao.upsert(existing.copy(state = state.stableKey, updatedAt = now, lastCheckedAt = now))
        true
    }

    suspend fun recover(owner: String, now: Long = clock()): List<RecoveredPendingAction> =
        database.withTransaction {
            dao.unresolved(owner).map { entity ->
                val updated = if (entity.state != PendingActionState.NeedsReconcile.stableKey) {
                    val changed = entity.copy(
                        state = PendingActionState.NeedsReconcile.stableKey,
                        updatedAt = now,
                        lastCheckedAt = now,
                    )
                    dao.upsert(changed)
                    changed
                } else {
                    entity
                }
                val type = PendingActionType.fromStableKey(updated.intentType)
                RecoveredPendingAction(
                    record = updated.toRecord(),
                    requiresServerCheck = true,
                    autoReplayAllowed = type.autoReplayAllowed,
                )
            }
        }

    suspend fun pruneResolved(before: Long): Int = dao.deleteResolvedBefore(before)

    suspend fun clearOwner(owner: String) = dao.deleteOwner(owner)
}

private fun PendingActionEntity.toRecord(): PendingActionRecord =
    PendingActionRecord(
        owner = owner,
        operationId = operationId,
        target = target,
        intentType = intentType,
        payload = payload,
        state = PendingActionState.fromStableKey(state),
        type = PendingActionType.fromStableKey(intentType),
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastCheckedAt = lastCheckedAt,
    )
