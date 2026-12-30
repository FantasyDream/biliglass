package dev.biliglass.data.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class SavedReply(
    val accountId: Long? = null,
    val rpid: Long,
    val oid: Long,
    val type: Int = 1,
    val root: Long = 0L,
    val parent: Long = 0L,
    val message: String,
    val ctime: Long = 0L,
    val like: Long = 0L,
    val pictures: List<String> = emptyList(),
    val bvid: String? = null,
    val videoTitle: String? = null,
)

@Serializable
data class ReplyExportFile(
    val version: Int = ExportVersion,
    val exportedAt: Long = 0L,
    val items: List<SavedReply> = emptyList(),
) {
    companion object {
        const val ExportVersion = 1
    }
}

sealed interface ReplyImportResult {
    data class Success(val count: Int, val items: List<SavedReply>) : ReplyImportResult
    data class Failure(val message: String) : ReplyImportResult
}

/**
 * Account-partitioned local snapshot of comments successfully posted by the user. The import path
 * validates version, byte size, count and duplicate ids before atomically replacing the file.
 */
class LocalReplyStore(
    internal val rootDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex: Mutex get() = SharedReplyMutex

    suspend fun list(accountId: Long?): List<SavedReply> = mutex.withLock {
        withContext(Dispatchers.IO) { readLocked(fileFor(accountId)) }
    }

    suspend fun add(accountId: Long?, reply: SavedReply): List<SavedReply> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(accountId)
            val existing = readLocked(file)
            val merged = (listOf(reply.copy(accountId = accountId)) + existing.filterNot { it.rpid == reply.rpid })
                .sortedByDescending { it.ctime }
                .take(MaxStoredReplies)
            writeLocked(file, merged)
            merged
        }
    }

    suspend fun remove(accountId: Long?, rpid: Long): List<SavedReply> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(accountId)
            val next = readLocked(file).filterNot { it.rpid == rpid }
            writeLocked(file, next)
            next
        }
    }

    suspend fun removeAll(accountId: Long?, rpids: Set<Long>): List<SavedReply> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(accountId)
            val next = readLocked(file).filterNot { it.rpid in rpids }
            writeLocked(file, next)
            next
        }
    }

    suspend fun clear(accountId: Long?) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(accountId)
            writeLocked(file, emptyList())
        }
    }

    suspend fun exportJson(accountId: Long?): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val items = readLocked(fileFor(accountId))
            json.encodeToString(
                ReplyExportFile.serializer(),
                ReplyExportFile(version = ReplyExportFile.ExportVersion, exportedAt = clock(), items = items),
            )
        }
    }

    suspend fun importJson(accountId: Long?, raw: String): ReplyImportResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val bytes = raw.encodeToByteArray()
            if (bytes.size > MaxImportBytes) {
                return@withContext ReplyImportResult.Failure("导入文件超过 ${MaxImportBytes / 1024} KiB 上限")
            }
            val parsed = runCatching {
                json.decodeFromString(ReplyExportFile.serializer(), raw)
            }.getOrNull() ?: return@withContext ReplyImportResult.Failure("导入文件不是有效的评论备份 JSON")
            if (parsed.version != ReplyExportFile.ExportVersion) {
                return@withContext ReplyImportResult.Failure("不支持的备份版本：${parsed.version}")
            }
            if (parsed.items.size > MaxImportItems) {
                return@withContext ReplyImportResult.Failure("导入评论数量超过 $MaxImportItems 条上限")
            }
            val ids = parsed.items.map { it.rpid }
            if (ids.any { it <= 0L }) {
                return@withContext ReplyImportResult.Failure("备份中存在无效评论 ID")
            }
            if (ids.size != ids.toSet().size) {
                return@withContext ReplyImportResult.Failure("备份中存在重复评论 ID")
            }
            if (parsed.items.any { it.message.length > MaxMessageLength }) {
                return@withContext ReplyImportResult.Failure("备份中存在超长评论内容")
            }
            val normalized = parsed.items
                .map { it.copy(accountId = accountId) }
                .sortedByDescending { it.ctime }
            writeLocked(fileFor(accountId), normalized)
            ReplyImportResult.Success(normalized.size, normalized)
        }
    }

    private fun fileFor(accountId: Long?): File {
        val partition = accountId?.let { "user_$it" } ?: "anonymous"
        return File(File(rootDir, "replies"), "$partition.json")
    }

    private fun readLocked(file: File): List<SavedReply> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ReplyExportFile.serializer(), file.readText()).items
        }.getOrDefault(emptyList()).sortedByDescending { it.ctime }
    }

    private fun writeLocked(file: File, items: List<SavedReply>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        val payload = json.encodeToString(
            ReplyExportFile.serializer(),
            ReplyExportFile(version = ReplyExportFile.ExportVersion, exportedAt = clock(), items = items),
        )
        temp.writeText(payload)
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace local reply snapshot")
            }
        }
    }

    private companion object {
        const val MaxStoredReplies = 2_000
        const val MaxImportItems = 2_000
        const val MaxImportBytes = 2 * 1024 * 1024
        const val MaxMessageLength = 2_000
        val SharedReplyMutex = Mutex()
    }
}
