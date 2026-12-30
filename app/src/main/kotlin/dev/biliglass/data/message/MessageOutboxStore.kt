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
private data class OutboxFile(
    val accounts: Map<String, List<OutgoingMessage>> = emptyMap(),
)

/** Per-account local outbox stored in app-private JSON; never persists credentials. */
class MessageOutboxStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    suspend fun load(accountId: Long): List<OutgoingMessage> = withContext(ioDispatcher) {
        mutex.withLock { readFile().accounts[accountId.toString()].orEmpty() }
    }

    suspend fun save(accountId: Long, messages: List<OutgoingMessage>) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile()
            val updated = current.accounts + (accountId.toString() to messages.takeLast(MAX_PER_ACCOUNT))
            writeFile(OutboxFile(updated))
        }
    }

    suspend fun clear(accountId: Long) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile()
            val updated = current.accounts - accountId.toString()
            writeFile(OutboxFile(updated))
        }
    }

    private fun readFile(): OutboxFile {
        if (!file.exists()) return OutboxFile()
        val raw = runCatching { file.readText() }.getOrNull() ?: return OutboxFile()
        return runCatching { json.decodeFromString<OutboxFile>(raw) }.getOrDefault(OutboxFile())
    }

    private fun writeFile(data: OutboxFile) {
        runCatching {
            file.parentFile?.mkdirs()
            val bytes = json.encodeToString(data).encodeToByteArray()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) {
                    temp.delete()
                    return@runCatching
                }
            }
        }
    }

    private companion object {
        const val MAX_PER_ACCOUNT = 200
    }
}
