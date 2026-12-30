package dev.biliglass.data.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Account-partitioned JSON snapshots for offline library browsing. */
class LibraryCache(
    private val rootDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val mutex: Mutex get() = SharedCacheMutex

    suspend fun <T> read(accountKey: String, key: String, serializer: KSerializer<T>): T? {
        val file = fileFor(accountKey, key)
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!file.exists()) return@withContext null
                runCatching { json.decodeFromString(serializer, file.readText()) }.getOrNull()
            }
        }
    }

    suspend fun <T> write(accountKey: String, key: String, serializer: KSerializer<T>, value: T) {
        val file = fileFor(accountKey, key)
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    file.parentFile?.mkdirs()
                    val temp = File(file.parentFile, "${file.name}.tmp")
                    temp.writeText(json.encodeToString(serializer, value))
                    if (!temp.renameTo(file)) {
                        file.delete()
                        if (!temp.renameTo(file)) {
                            temp.delete()
                        }
                    }
                } catch (_: Throwable) {
                    // Cache writes are best effort and must never break the page.
                }
            }
        }
    }

    suspend fun deleteAccount(accountKey: String) {
        val dir = File(rootDir, safe(accountKey))
        mutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }

    private fun fileFor(accountKey: String, key: String): File =
        File(File(rootDir, safe(accountKey)), "${safe(key)}.json")

    private fun safe(raw: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)
        return cleaned.ifBlank { "anonymous" }
    }

    private companion object {
        val SharedCacheMutex = Mutex()
    }
}
