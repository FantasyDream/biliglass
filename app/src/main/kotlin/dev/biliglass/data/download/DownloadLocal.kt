package dev.biliglass.data.download

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import dev.biliglass.data.storage.BiliDatabase
import dev.biliglass.data.storage.CachePolicy
import java.io.File

enum class DownloadTaskState(val stableKey: String) {
    Queued("queued"),
    Downloading("downloading"),
    Paused("paused"),
    Completed("completed"),
    Failed("failed"),
    NeedsPermission("needs_permission"),
    NeedsRepair("needs_repair"),
    ;

    companion object {
        fun fromStableKey(key: String): DownloadTaskState =
            entries.firstOrNull { it.stableKey == key } ?: Failed
    }
}

enum class DownloadTrackKind(val stableKey: String) {
    Video("video"),
    Audio("audio"),
    Subtitle("subtitle"),
    Cover("cover"),
    Danmaku("danmaku"),
    Other("other"),
    ;

    companion object {
        fun fromStableKey(key: String): DownloadTrackKind =
            entries.firstOrNull { it.stableKey == key } ?: Other
    }
}

internal val OPTIONAL_DOWNLOAD_TRACK_KINDS: Set<DownloadTrackKind> = setOf(
    DownloadTrackKind.Cover,
    DownloadTrackKind.Danmaku,
    DownloadTrackKind.Subtitle,
)

enum class DownloadTrackState(val stableKey: String) {
    Pending("pending"),
    Downloading("downloading"),
    Completed("completed"),
    Failed("failed"),
    ;

    companion object {
        fun fromStableKey(key: String): DownloadTrackState =
            entries.firstOrNull { it.stableKey == key } ?: Pending
    }
}

@Entity(
    tableName = "download_tasks",
    primaryKeys = ["id"],
    indices = [Index(value = ["owner", "state"])],
)
data class DownloadTaskEntity(
    val id: String,
    val owner: String,
    val contentKind: String,
    val contentId: String,
    val title: String,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "download_tracks",
    primaryKeys = ["taskId", "trackId"],
    indices = [
        Index(value = ["taskId"]),
        Index(value = ["tempRelativePath"]),
        Index(value = ["finalRelativePath"]),
    ],
)
data class DownloadTrackEntity(
    val taskId: String,
    val trackId: String,
    val kind: String,
    val tempRelativePath: String?,
    val finalRelativePath: String?,
    val expectedBytes: Long,
    val downloadedBytes: Long,
    val state: String,
    val updatedAt: Long,
)

@Dao
interface DownloadLocalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(task: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: DownloadTrackEntity)

    @Query("SELECT * FROM download_tasks WHERE id = :taskId")
    suspend fun task(taskId: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE owner = :owner ORDER BY updatedAt DESC")
    suspend fun tasks(owner: String): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tracks WHERE taskId = :taskId ORDER BY trackId ASC")
    suspend fun tracks(taskId: String): List<DownloadTrackEntity>

    @Query(
        "SELECT t.* FROM download_tracks t INNER JOIN download_tasks k ON k.id = t.taskId " +
            "WHERE k.owner = :owner ORDER BY t.taskId ASC, t.trackId ASC",
    )
    suspend fun tracksForOwner(owner: String): List<DownloadTrackEntity>

    @Query("SELECT * FROM download_tracks")
    suspend fun allTracks(): List<DownloadTrackEntity>

    @Query("UPDATE download_tasks SET state = :state, updatedAt = :updatedAt WHERE owner = :owner AND state != 'completed'")
    suspend fun markIncompleteTasks(owner: String, state: String, updatedAt: Long): Int

    @Query("DELETE FROM download_tracks WHERE taskId = :taskId")
    suspend fun deleteTracks(taskId: String)

    @Query("DELETE FROM download_tracks WHERE taskId = :taskId AND trackId NOT IN (:keepTrackIds)")
    suspend fun deleteTracksNotIn(taskId: String, keepTrackIds: List<String>)

    @Query("DELETE FROM download_tasks WHERE owner = :owner")
    suspend fun deleteOwner(owner: String)

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteTaskRow(taskId: String)

    @Query("SELECT * FROM download_tasks ORDER BY updatedAt DESC")
    suspend fun allTasks(): List<DownloadTaskEntity>
}

data class DownloadTask(
    val id: String,
    val owner: String,
    val contentKind: String,
    val contentId: String,
    val title: String,
    val state: DownloadTaskState,
    val createdAt: Long,
    val updatedAt: Long,
)

data class DownloadTrack(
    val taskId: String,
    val trackId: String,
    val kind: DownloadTrackKind,
    val tempRelativePath: String?,
    val finalRelativePath: String?,
    val expectedBytes: Long,
    val downloadedBytes: Long,
    val state: DownloadTrackState,
    val updatedAt: Long,
)

/** Narrow filesystem probe so recovery tests can simulate orphans/missing files deterministically. */
interface DownloadFileSystem {
    fun exists(relativePath: String): Boolean
    fun listFiles(): List<String>
}

class RootedDownloadFileSystem(
    private val root: File,
) : DownloadFileSystem {
    override fun exists(relativePath: String): Boolean {
        val normalized = CachePolicy.normalizeRelativePath(relativePath) ?: return false
        val canonical = runCatching { File(root, normalized).canonicalFile }.getOrNull() ?: return false
        val rootPath = runCatching { root.canonicalFile }.getOrNull() ?: return false
        return canonical.path.startsWith(rootPath.path + File.separator) && canonical.isFile
    }

    override fun listFiles(): List<String> {
        val rootFile = runCatching { root.canonicalFile }.getOrNull() ?: return emptyList()
        if (!rootFile.isDirectory) return emptyList()
        return rootFile.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (!canonical.path.startsWith(rootFile.path + File.separator)) return@mapNotNull null
                CachePolicy.normalizeRelativePath(canonical.relativeTo(rootFile).invariantSeparatorsPath)
            }
            .toList()
    }
}

data class DownloadAudit(
    val owner: String,
    val rootAuthorized: Boolean,
    val orphanFiles: List<String>,
    val resumableTrackIds: List<String>,
    val missingTrackIds: List<String>,
    val tasksMarkedNeedsPermission: List<String>,
    val tasksRestoredFromPermission: List<String>,
    val tasksMarkedNeedsRepair: List<String>,
)

/**
 * Download metadata store. Only relative references are persisted; temp and completed trees stay
 * separate and recovery classifies orphan files, missing tracks and lost directory permission.
 */
class DownloadLocalStore(
    private val database: BiliDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao: DownloadLocalDao get() = database.downloadDao()

    suspend fun saveTask(
        id: String,
        owner: String,
        contentKind: String,
        contentId: String,
        title: String,
        state: DownloadTaskState,
        now: Long = clock(),
    ): DownloadTask {
        require(id.isNotBlank() && owner.isNotBlank() && contentId.isNotBlank()) { "invalid download task" }
        val existing = dao.task(id)
        val entity = DownloadTaskEntity(
            id = id,
            owner = owner,
            contentKind = contentKind,
            contentId = contentId,
            title = title,
            state = state.stableKey,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsertTask(entity)
        return entity.toTask()
    }

    suspend fun setTaskState(taskId: String, state: DownloadTaskState, now: Long = clock()): Boolean {
        val existing = dao.task(taskId) ?: return false
        dao.upsertTask(existing.copy(state = state.stableKey, updatedAt = now))
        return true
    }

    suspend fun saveTrack(
        taskId: String,
        trackId: String,
        kind: DownloadTrackKind,
        tempRelativePath: String?,
        finalRelativePath: String?,
        expectedBytes: Long,
        downloadedBytes: Long,
        state: DownloadTrackState,
        now: Long = clock(),
    ): DownloadTrack {
        require(taskId.isNotBlank() && trackId.isNotBlank()) { "invalid download track" }
        require(expectedBytes >= 0L && downloadedBytes >= 0L) { "byte counts must not be negative" }
        val normalizedTemp = tempRelativePath?.let {
            CachePolicy.normalizeRelativePath(it)
                ?: throw IllegalArgumentException("temporary path must be relative")
        }
        val normalizedFinal = finalRelativePath?.let {
            CachePolicy.normalizeRelativePath(it)
                ?: throw IllegalArgumentException("final path must be relative")
        }
        val entity = DownloadTrackEntity(
            taskId = taskId,
            trackId = trackId,
            kind = kind.stableKey,
            tempRelativePath = normalizedTemp,
            finalRelativePath = normalizedFinal,
            expectedBytes = expectedBytes,
            downloadedBytes = downloadedBytes,
            state = state.stableKey,
            updatedAt = now,
        )
        dao.upsertTrack(entity)
        return entity.toTrack()
    }

    suspend fun tasks(owner: String): List<DownloadTask> = dao.tasks(owner).map { it.toTask() }

    suspend fun task(taskId: String): DownloadTask? = dao.task(taskId)?.toTask()

    suspend fun allTasks(): List<DownloadTask> = dao.allTasks().map { it.toTask() }

    suspend fun tracks(taskId: String): List<DownloadTrack> = dao.tracks(taskId).map { it.toTrack() }

    suspend fun recover(
        owner: String,
        rootAuthorized: Boolean,
        files: DownloadFileSystem,
        now: Long = clock(),
    ): DownloadAudit = database.withTransaction {
        val tasks = dao.tasks(owner)
        if (!rootAuthorized) {
            val incomplete = tasks.filter { it.state != DownloadTaskState.Completed.stableKey }
            dao.markIncompleteTasks(owner, DownloadTaskState.NeedsPermission.stableKey, now)
            return@withTransaction DownloadAudit(
                owner = owner,
                rootAuthorized = false,
                orphanFiles = emptyList(),
                resumableTrackIds = emptyList(),
                missingTrackIds = emptyList(),
                tasksMarkedNeedsPermission = incomplete.map { it.id }.sorted(),
                tasksRestoredFromPermission = emptyList(),
                tasksMarkedNeedsRepair = emptyList(),
            )
        }

        val restored = tasks
            .filter { it.state == DownloadTaskState.NeedsPermission.stableKey }
            .map { task ->
                dao.upsertTask(task.copy(state = DownloadTaskState.Queued.stableKey, updatedAt = now))
                task.id
            }
            .sorted()
        val currentTasks = dao.tasks(owner).associateBy { it.id }
        val tracks = dao.tracksForOwner(owner)
        val diskFiles = files.listFiles().mapNotNull { CachePolicy.normalizeRelativePath(it) }.toSet()
        val referenced = dao.allTracks().flatMap { track ->
            listOfNotNull(
                track.tempRelativePath?.let(CachePolicy::normalizeRelativePath),
                track.finalRelativePath?.let(CachePolicy::normalizeRelativePath),
            )
        }.toSet()
        val orphanFiles = diskFiles.filter { it !in referenced }.sorted()

        val resumable = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val needsRepair = mutableSetOf<String>()
        tracks.forEach { track ->
            val trackKey = "${track.taskId}:${track.trackId}"
            val optionalKind = DownloadTrackKind.fromStableKey(track.kind) in OPTIONAL_DOWNLOAD_TRACK_KINDS
            when (DownloadTrackState.fromStableKey(track.state)) {
                DownloadTrackState.Completed -> {
                    val finalPath = track.finalRelativePath?.let(CachePolicy::normalizeRelativePath)
                    if (finalPath == null || (!files.exists(finalPath) && finalPath !in diskFiles)) {
                        missing.add(trackKey)
                        if (!optionalKind) needsRepair.add(track.taskId)
                    }
                }
                DownloadTrackState.Pending,
                DownloadTrackState.Downloading,
                DownloadTrackState.Failed,
                -> {
                    val task = currentTasks[track.taskId]
                    val optionalSkipped = task?.state == DownloadTaskState.Completed.stableKey &&
                        optionalKind &&
                        DownloadTrackState.fromStableKey(track.state) == DownloadTrackState.Failed
                    if (!optionalSkipped) {
                        val tempPath = track.tempRelativePath?.let(CachePolicy::normalizeRelativePath)
                        if (tempPath != null && (files.exists(tempPath) || tempPath in diskFiles)) {
                            resumable.add(trackKey)
                        }
                        if (task?.state == DownloadTaskState.Completed.stableKey) {
                            missing.add(trackKey)
                            needsRepair.add(track.taskId)
                        }
                    }
                }
            }
        }
        needsRepair.sorted().forEach { taskId ->
            currentTasks[taskId]?.let { task ->
                dao.upsertTask(task.copy(state = DownloadTaskState.NeedsRepair.stableKey, updatedAt = now))
            }
        }
        DownloadAudit(
            owner = owner,
            rootAuthorized = true,
            orphanFiles = orphanFiles,
            resumableTrackIds = resumable.sorted(),
            missingTrackIds = missing.sorted(),
            tasksMarkedNeedsPermission = emptyList(),
            tasksRestoredFromPermission = restored,
            tasksMarkedNeedsRepair = needsRepair.sorted(),
        )
    }

    suspend fun clearOwner(owner: String) {
        database.withTransaction {
            val taskIds = dao.tasks(owner).map { it.id }
            taskIds.forEach { dao.deleteTracks(it) }
            dao.deleteOwner(owner)
        }
    }

    suspend fun deleteTask(taskId: String) {
        database.withTransaction {
            dao.deleteTracks(taskId)
            dao.deleteTaskRow(taskId)
        }
    }

    suspend fun pruneTracks(taskId: String, keepTrackIds: Collection<String>) {
        database.withTransaction {
            if (keepTrackIds.isEmpty()) {
                dao.deleteTracks(taskId)
            } else {
                dao.deleteTracksNotIn(taskId, keepTrackIds.toList())
            }
        }
    }
}

private fun DownloadTaskEntity.toTask(): DownloadTask =
    DownloadTask(
        id = id,
        owner = owner,
        contentKind = contentKind,
        contentId = contentId,
        title = title,
        state = DownloadTaskState.fromStableKey(state),
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

private fun DownloadTrackEntity.toTrack(): DownloadTrack =
    DownloadTrack(
        taskId = taskId,
        trackId = trackId,
        kind = DownloadTrackKind.fromStableKey(kind),
        tempRelativePath = tempRelativePath,
        finalRelativePath = finalRelativePath,
        expectedBytes = expectedBytes,
        downloadedBytes = downloadedBytes,
        state = DownloadTrackState.fromStableKey(state),
        updatedAt = updatedAt,
    )
