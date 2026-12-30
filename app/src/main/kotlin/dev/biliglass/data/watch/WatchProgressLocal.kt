package dev.biliglass.data.watch

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.CachePolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class WatchContentKind(val stableKey: String) {
    Video("video"),
    Bangumi("bangumi"),
    Live("live"),
    ;

    companion object {
        fun fromStableKey(key: String): WatchContentKind? = entries.firstOrNull { it.stableKey == key }
    }
}

@Entity(
    tableName = "watch_progress",
    primaryKeys = ["owner", "contentKind", "contentId", "cid"],
    indices = [
        Index(value = ["owner", "updatedAt"]),
        Index(value = ["contentId"]),
    ],
)
data class WatchProgressEntity(
    val owner: String,
    val contentKind: String,
    val contentId: String,
    val cid: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val sessionOrder: Long,
    val allowRewind: Boolean,
)

@Dao
interface WatchProgressDao {
    @Query(
        "SELECT * FROM watch_progress WHERE owner = :owner AND contentKind = :kind " +
            "AND contentId = :contentId AND cid = :cid",
    )
    suspend fun find(owner: String, kind: String, contentId: String, cid: Long): WatchProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchProgressEntity)

    @Query("SELECT * FROM watch_progress WHERE owner = :owner ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(owner: String, limit: Int): List<WatchProgressEntity>

    @Query("SELECT * FROM watch_progress WHERE owner = :owner ORDER BY updatedAt DESC LIMIT :limit")
    fun observeRecent(owner: String, limit: Int): Flow<List<WatchProgressEntity>>

    @Query("DELETE FROM watch_progress WHERE owner = :owner")
    suspend fun deleteOwner(owner: String)

    @Query("DELETE FROM watch_progress WHERE owner = :owner AND cid = :cid")
    suspend fun deleteByCid(owner: String, cid: Long): Int

    @Query("DELETE FROM watch_progress WHERE owner = :owner AND contentId = :contentId")
    suspend fun deleteByContentId(owner: String, contentId: String): Int

    @Query("DELETE FROM watch_progress WHERE updatedAt < :cutoff")
    suspend fun deleteBefore(cutoff: Long): Int
}

data class WatchProgress(
    val owner: String,
    val contentKind: WatchContentKind,
    val contentId: String,
    val cid: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val sessionOrder: Long,
)

data class ProgressUpdate(
    val owner: String,
    val contentKind: WatchContentKind,
    val contentId: String,
    val cid: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val sessionOrder: Long,
    /** Explicit user seek/replay can move backward even inside the same session. */
    val allowRewind: Boolean = false,
) {
    init {
        require(owner.isNotBlank()) { "owner must not be blank" }
        require(contentId.isNotBlank()) { "contentId must not be blank" }
        require(cid >= 0L) { "cid must not be negative" }
        require(positionMs >= 0L) { "positionMs must not be negative" }
        require(durationMs >= 0L) { "durationMs must not be negative" }
        require(sessionOrder >= 0L) { "sessionOrder must not be negative" }
    }
}

sealed interface ProgressSaveResult {
    data class Saved(val progress: WatchProgress) : ProgressSaveResult
    data class Stale(val kept: WatchProgress) : ProgressSaveResult
}

/**
 * Watch progress writer with stale-callback protection. A lower session order or older callback
 * timestamp never overwrites newer progress; an explicit rewind in the same session is accepted.
 */
class WatchProgressStore(
    private val database: BiliDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao: WatchProgressDao get() = database.watchProgressDao()

    suspend fun load(
        owner: String,
        contentKind: WatchContentKind,
        contentId: String,
        cid: Long,
    ): WatchProgress? = dao.find(owner, contentKind.stableKey, contentId, cid)?.toModel()

    suspend fun save(update: ProgressUpdate): ProgressSaveResult = database.withTransaction {
        val existing = dao.find(
            owner = update.owner,
            kind = update.contentKind.stableKey,
            contentId = update.contentId,
            cid = update.cid,
        )
        if (existing != null && !shouldAccept(existing, update)) {
            return@withTransaction ProgressSaveResult.Stale(existing.toModel())
        }
        val entity = WatchProgressEntity(
            owner = update.owner,
            contentKind = update.contentKind.stableKey,
            contentId = update.contentId,
            cid = update.cid,
            positionMs = update.positionMs,
            durationMs = update.durationMs,
            updatedAt = update.updatedAt,
            sessionOrder = update.sessionOrder,
            allowRewind = update.allowRewind,
        )
        dao.upsert(entity)
        ProgressSaveResult.Saved(entity.toModel())
    }

    suspend fun recent(owner: String, limit: Int = CachePolicy.MaxRecentWatchItems): List<WatchProgress> =
        dao.recent(owner, limit).map { it.toModel() }

    fun observeRecent(owner: String, limit: Int = CachePolicy.MaxRecentWatchItems): Flow<List<WatchProgress>> =
        dao.observeRecent(owner, limit).map { rows -> rows.map { it.toModel() } }

    suspend fun clearOwner(owner: String) = dao.deleteOwner(owner)

    suspend fun deleteByCid(owner: String, cid: Long): Int =
        if (cid > 0L) dao.deleteByCid(owner, cid) else 0

    suspend fun deleteByContentId(owner: String, contentId: String): Int =
        if (contentId.isNotBlank()) dao.deleteByContentId(owner, contentId) else 0

    suspend fun pruneExpired(
        now: Long = clock(),
        ttlMillis: Long = CachePolicy.WatchProgressTtlMillis,
    ): Int = dao.deleteBefore(now - ttlMillis)
}

private fun shouldAccept(existing: WatchProgressEntity, update: ProgressUpdate): Boolean {
    if (update.sessionOrder < existing.sessionOrder) return false
    if (update.updatedAt < existing.updatedAt) return false
    if (update.sessionOrder == existing.sessionOrder) {
        if (update.positionMs >= existing.positionMs) return true
        return update.allowRewind
    }
    // A newer session may legitimately start from the beginning.
    return true
}

private fun WatchProgressEntity.toModel(): WatchProgress =
    WatchProgress(
        owner = owner,
        contentKind = WatchContentKind.fromStableKey(contentKind) ?: WatchContentKind.Video,
        contentId = contentId,
        cid = cid,
        positionMs = positionMs,
        durationMs = durationMs,
        updatedAt = updatedAt,
        sessionOrder = sessionOrder,
    )
