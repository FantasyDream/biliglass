package dev.biliglass.data.message

import kotlinx.coroutines.CoroutineDispatcher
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
private data class DraftFile(
    val drafts: Map<String, String> = emptyMap(),
)

/** Local per-account/private-chat draft text; never stores credentials. */
class MessageDraftStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    suspend fun load(accountId: Long, talkerId: Long): String = withContext(ioDispatcher) {
        mutex.withLock { readFile().drafts[key(accountId, talkerId)].orEmpty() }
    }

    suspend fun save(accountId: Long, talkerId: Long, text: String) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile().drafts.toMutableMap()
            if (text.isBlank()) current.remove(key(accountId, talkerId))
            else current[key(accountId, talkerId)] = text.take(2_000)
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            val limited = current.entries.toList().takeLast(500)
                .associateTo(linkedMapOf<String, String>()) { it.key to it.value }
            temp.writeText(json.encodeToString(DraftFile(limited)))
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) {
                    temp.delete()
                }
            }
        }
    }

    private fun readFile(): DraftFile {
        if (!file.exists()) return DraftFile()
        return runCatching {
            json.decodeFromString<DraftFile>(file.readText())
        }.getOrDefault(DraftFile())
    }

    private fun key(accountId: Long, talkerId: Long): String = "$accountId:$talkerId"
}
