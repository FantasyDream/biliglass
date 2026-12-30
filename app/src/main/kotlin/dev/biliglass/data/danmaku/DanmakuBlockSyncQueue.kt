package dev.biliglass.data.danmaku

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
data class DanmakuBlockOperation(
    val kind: String,
    val value: String,
    val add: Boolean,
    val queuedAtMillis: Long,
)

@Serializable
data class DanmakuBlockConflict(
    val kind: String,
    val localValue: String,
    val remoteValue: String,
    val message: String,
)

/**
 * Offline queue for block-rule synchronization. The network synchronizer can drain it later;
 * conflicts preserve both values so the UI never silently overwrites the remote rule.
 */
class DanmakuBlockSyncQueue(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    suspend fun load(): List<DanmakuBlockOperation> = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                if (!file.isFile) emptyList()
                else json.decodeFromString<List<DanmakuBlockOperation>>(file.readText())
            }.getOrDefault(emptyList())
        }
    }

    suspend fun enqueue(kind: String, value: String, add: Boolean): List<DanmakuBlockOperation> =
        mutex.withLock {
            val next = (loadUnlocked() + DanmakuBlockOperation(kind, value.trim(), add, clock()))
                .filter { it.value.isNotEmpty() }
                .takeLast(512)
            persist(next)
            next
        }

    suspend fun remove(operations: Collection<DanmakuBlockOperation>): List<DanmakuBlockOperation> =
        mutex.withLock {
            val removeKeys = operations.map { Triple(it.kind, it.value, it.add) }.toSet()
            val next = loadUnlocked().filterNot { Triple(it.kind, it.value, it.add) in removeKeys }
            persist(next)
            next
        }

    fun conflicts(
        localRules: DanmakuFilterSettings,
        remoteRules: DanmakuFilterSettings,
    ): List<DanmakuBlockConflict> {
        val local = mapOf(
            "keyword" to localRules.keywords.toSet(),
            "regex" to localRules.regexRules.toSet(),
            "user" to localRules.blockedUserHashes.toSet(),
        )
        val remote = mapOf(
            "keyword" to remoteRules.keywords.toSet(),
            "regex" to remoteRules.regexRules.toSet(),
            "user" to remoteRules.blockedUserHashes.toSet(),
        )
        return buildList {
            for (kind in local.keys) {
                val onlyLocal = local[kind].orEmpty() - remote[kind].orEmpty()
                val onlyRemote = remote[kind].orEmpty() - local[kind].orEmpty()
                onlyLocal.forEach { value ->
                    add(DanmakuBlockConflict(kind, value, onlyRemote.firstOrNull().orEmpty(), "仅本地存在，尚未同步"))
                }
                onlyRemote.forEach { value ->
                    if (onlyLocal.isEmpty()) add(DanmakuBlockConflict(kind, "", value, "仅云端存在，保留远端规则"))
                }
            }
        }
    }

    private fun loadUnlocked(): List<DanmakuBlockOperation> = runCatching {
        if (!file.isFile) emptyList()
        else json.decodeFromString<List<DanmakuBlockOperation>>(file.readText())
    }.getOrDefault(emptyList())

    private fun persist(operations: List<DanmakuBlockOperation>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(operations))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }
}
