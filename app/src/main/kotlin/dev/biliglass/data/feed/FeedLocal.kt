package dev.biliglass.data.feed

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.CachePolicy
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "feed_entries",
    primaryKeys = ["owner", "queryKey", "position"],
    indices = [
        Index(value = ["contentId"]),
        Index(value = ["owner", "queryKey"]),
    ],
)
data class FeedEntryEntity(
    val owner: String,
    val queryKey: String,
    val generation: Long,
    val position: Int,
    val contentId: String,
    val occurrenceId: String,
    val title: String,
    val ownerName: String,
    val coverRes: Int,
    val durationSec: Int,
    val playCount: Long,
    val danmakuCount: Int,
    val progressPermille: Int?,
    val kind: String,
    val hasAvatar: Boolean,
    val badCover: Boolean,
    val bvid: String?,
    val aid: Long?,
    val pageLabel: String?,
    val language: String,
    val coverUrl: String? = null,
    val avatarUrl: String? = null,
    val ownerMid: Long? = null,
    val cid: Long? = null,
    val publishedAtSec: Long? = null,
    val likeCount: Long? = null,
    val followed: Boolean = false,
    val tname: String? = null,
    val seasonId: Long? = null,
    val epId: Long? = null,
    val roomId: Long? = null,
    val cvid: Long? = null,
    val isUserResult: Boolean = false,
)

@Entity(
    tableName = "feed_snapshots",
    primaryKeys = ["owner", "queryKey"],
)
data class FeedSnapshotEntity(
    val owner: String,
    val queryKey: String,
    val generation: Long,
    val nextCursor: String?,
    val hasMore: Boolean,
    val updatedAt: Long,
)

@Dao
interface FeedLocalDao {
    @Query("SELECT * FROM feed_snapshots WHERE owner = :owner AND queryKey = :queryKey")
    suspend fun snapshot(owner: String, queryKey: String): FeedSnapshotEntity?

    @Query("SELECT * FROM feed_entries WHERE owner = :owner AND queryKey = :queryKey ORDER BY position ASC")
    suspend fun entries(owner: String, queryKey: String): List<FeedEntryEntity>

    @Query("DELETE FROM feed_entries WHERE owner = :owner AND queryKey = :queryKey")
    suspend fun deleteEntries(owner: String, queryKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<FeedEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshot(snapshot: FeedSnapshotEntity)

    @Query("DELETE FROM feed_snapshots WHERE owner = :owner AND queryKey = :queryKey")
    suspend fun deleteSnapshot(owner: String, queryKey: String)

    @Query("DELETE FROM feed_snapshots WHERE updatedAt < :cutoff")
    suspend fun deleteSnapshotsBefore(cutoff: Long)

    @Query(
        "DELETE FROM feed_entries WHERE NOT EXISTS (" +
            "SELECT 1 FROM feed_snapshots s WHERE s.owner = feed_entries.owner AND s.queryKey = feed_entries.queryKey)",
    )
    suspend fun deleteOrphanEntries()

    @Query("SELECT * FROM feed_entries WHERE owner = :owner AND queryKey = :queryKey AND contentId = :contentId ORDER BY position ASC")
    suspend fun entriesByContentId(owner: String, queryKey: String, contentId: String): List<FeedEntryEntity>

    @Query("SELECT COUNT(*) FROM feed_snapshots WHERE updatedAt < :cutoff")
    suspend fun snapshotCountBefore(cutoff: Long): Int

    @Query("SELECT * FROM feed_snapshots WHERE owner = :owner ORDER BY updatedAt DESC")
    fun observeSnapshots(owner: String): Flow<List<FeedSnapshotEntity>>
}

data class CachedFeedSnapshot(
    val owner: String,
    val queryKey: String,
    val generation: Long,
    val items: List<FeedItem>,
    val nextCursor: String?,
    val hasMore: Boolean,
    val updatedAt: Long,
) {
    fun toPageSlice(): PageSlice<FeedItem> = PageSlice(items, nextCursor, hasMore)
}

/**
 * Transactional feed snapshot storage. Refresh replaces entries and cursor in one transaction;
 * appending a page and advancing the cursor also commit together, so an interrupted write leaves
 * the previous complete snapshot readable.
 */
class FeedLocalStore(
    private val database: BiliDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao: FeedLocalDao get() = database.feedLocalDao()

    suspend fun load(owner: String, queryKey: String): CachedFeedSnapshot? =
        database.withTransaction {
            val snapshot = dao.snapshot(owner, queryKey) ?: return@withTransaction null
            val items = dao.entries(owner, queryKey).map { it.toFeedItem() }
            CachedFeedSnapshot(
                owner = owner,
                queryKey = queryKey,
                generation = snapshot.generation,
                items = items,
                nextCursor = snapshot.nextCursor,
                hasMore = snapshot.hasMore,
                updatedAt = snapshot.updatedAt,
            )
        }

    suspend fun replaceSnapshot(
        owner: String,
        queryKey: String,
        generation: Long,
        items: List<FeedItem>,
        nextCursor: String?,
        hasMore: Boolean,
        afterEntriesWritten: (suspend () -> Unit)? = null,
    ): CachedFeedSnapshot {
        require(items.size <= CachePolicy.MaxFeedEntriesPerSnapshot) {
            "feed snapshot exceeds ${CachePolicy.MaxFeedEntriesPerSnapshot} entries"
        }
        return database.withTransaction {
            dao.deleteEntries(owner, queryKey)
            dao.insertEntries(
                items.mapIndexed { position, item ->
                    item.toEntity(owner, queryKey, generation, position)
                },
            )
            afterEntriesWritten?.invoke()
            val snapshot = FeedSnapshotEntity(
                owner = owner,
                queryKey = queryKey,
                generation = generation,
                nextCursor = nextCursor,
                hasMore = hasMore,
                updatedAt = clock(),
            )
            dao.upsertSnapshot(snapshot)
            CachedFeedSnapshot(
                owner = owner,
                queryKey = queryKey,
                generation = generation,
                items = items,
                nextCursor = nextCursor,
                hasMore = hasMore,
                updatedAt = snapshot.updatedAt,
            )
        }
    }

    /**
     * Appends a following page only when the stored generation still matches. Returns false when
     * a newer refresh replaced the snapshot, in which case nothing is written.
     */
    suspend fun appendPage(
        owner: String,
        queryKey: String,
        expectedGeneration: Long,
        items: List<FeedItem>,
        nextCursor: String?,
        hasMore: Boolean,
        afterEntriesWritten: (suspend () -> Unit)? = null,
    ): Boolean = database.withTransaction {
        val snapshot = dao.snapshot(owner, queryKey) ?: return@withTransaction false
        if (snapshot.generation != expectedGeneration) return@withTransaction false
        val existingEntries = dao.entries(owner, queryKey)
        val existingOccurrences = existingEntries.mapTo(HashSet()) { it.occurrenceId }
        val fresh = items.filter { existingOccurrences.add(it.occurrenceId) }
        if (existingEntries.size + fresh.size > CachePolicy.MaxFeedEntriesPerSnapshot) {
            return@withTransaction false
        }
        val startPosition = existingEntries.size
        dao.insertEntries(
            fresh.mapIndexed { offset, item ->
                item.toEntity(owner, queryKey, expectedGeneration, startPosition + offset)
            },
        )
        afterEntriesWritten?.invoke()
        dao.upsertSnapshot(
            snapshot.copy(
                nextCursor = nextCursor,
                hasMore = hasMore,
                updatedAt = clock(),
            ),
        )
        true
    }

    suspend fun delete(owner: String, queryKey: String) {
        database.withTransaction {
            dao.deleteEntries(owner, queryKey)
            dao.deleteSnapshot(owner, queryKey)
        }
    }

    suspend fun pruneExpired(
        now: Long = clock(),
        ttlMillis: Long = CachePolicy.FeedSnapshotTtlMillis,
    ): Int = database.withTransaction {
        val cutoff = now - ttlMillis
        val before = dao.snapshotCountBefore(cutoff)
        dao.deleteSnapshotsBefore(cutoff)
        dao.deleteOrphanEntries()
        before
    }

    suspend fun observeOwner(owner: String): Flow<List<FeedSnapshotEntity>> = dao.observeSnapshots(owner)
}

private fun FeedItem.toEntity(owner: String, queryKey: String, generation: Long, position: Int): FeedEntryEntity =
    FeedEntryEntity(
        owner = owner,
        queryKey = queryKey,
        generation = generation,
        position = position,
        contentId = id,
        occurrenceId = occurrenceId,
        title = title,
        ownerName = ownerName,
        coverRes = coverRes,
        durationSec = durationSec,
        playCount = playCount,
        danmakuCount = danmakuCount,
        progressPermille = progressPermille,
        kind = kind.stableKey(),
        hasAvatar = hasAvatar,
        badCover = badCover,
        bvid = bvid,
        aid = aid,
        pageLabel = pageLabel,
        language = language,
        coverUrl = coverUrl,
        avatarUrl = avatarUrl,
        ownerMid = ownerMid,
        cid = cid,
        publishedAtSec = publishedAtSec,
        likeCount = likeCount,
        followed = followed,
        tname = tname,
        seasonId = seasonId,
        epId = epId,
        roomId = roomId,
        cvid = cvid,
        isUserResult = isUserResult,
    )

private fun FeedEntryEntity.toFeedItem(): FeedItem =
    FeedItem(
        id = contentId,
        occurrenceId = occurrenceId,
        title = title,
        ownerName = ownerName,
        coverRes = coverRes,
        durationSec = durationSec,
        playCount = playCount,
        danmakuCount = danmakuCount,
        progressPermille = progressPermille,
        kind = feedKindFromStableKey(kind),
        hasAvatar = hasAvatar,
        badCover = badCover,
        bvid = bvid,
        aid = aid,
        pageLabel = pageLabel,
        language = language,
        coverUrl = coverUrl,
        avatarUrl = avatarUrl,
        ownerMid = ownerMid,
        cid = cid,
        publishedAtSec = publishedAtSec,
        likeCount = likeCount,
        followed = followed,
        tname = tname,
        seasonId = seasonId,
        epId = epId,
        roomId = roomId,
        cvid = cvid,
        isUserResult = isUserResult,
    )

fun FeedKind.stableKey(): String = when (this) {
    FeedKind.Video -> "video"
    FeedKind.Live -> "live"
    FeedKind.Bangumi -> "bangumi"
}

fun feedKindFromStableKey(key: String): FeedKind = when (key) {
    "live" -> FeedKind.Live
    "bangumi" -> FeedKind.Bangumi
    else -> FeedKind.Video
}
