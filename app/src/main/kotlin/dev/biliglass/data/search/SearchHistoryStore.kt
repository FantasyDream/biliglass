package dev.biliglass.data.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Small JSON file for the deduplicated search history list. */
class SearchHistoryStore(
    private val file: File,
) {
    @Serializable
    private data class HistoryFile(val items: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    fun loadSync(): List<String> = runCatching {
        if (!file.isFile) emptyList() else json.decodeFromString<HistoryFile>(file.readText()).items
    }.getOrDefault(emptyList()).sanitize()

    suspend fun load(): List<String> = mutex.withLock { loadSync() }

    suspend fun save(items: List<String>): Result<List<String>> = mutex.withLock {
        val sanitized = items.sanitize()
        withContext(Dispatchers.IO) {
            runCatching {
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(json.encodeToString(HistoryFile(sanitized)))
                if (!temp.renameTo(file)) {
                    file.writeText(temp.readText())
                    temp.delete()
                }
                sanitized
            }
        }
    }

    private fun List<String>.sanitize(): List<String> =
        map(String::trim).filter(String::isNotEmpty).distinct().take(10)
}
