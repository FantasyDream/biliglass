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
data class MessageSessionLocalPrefs(
    val foldedIds: Set<Long> = emptySet(),
    val blockedIds: Set<Long> = emptySet(),
)

@Serializable
private data class SessionPrefsFile(
    val accounts: Map<String, MessageSessionLocalPrefs> = emptyMap(),
)

/** Per-account local fold/block flags for whisper sessions; survives restarts. */
class MessageSessionPrefsStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    suspend fun load(accountId: Long): MessageSessionLocalPrefs = withContext(ioDispatcher) {
        mutex.withLock { readFile().accounts[accountId.toString()] ?: MessageSessionLocalPrefs() }
    }

    suspend fun save(accountId: Long, prefs: MessageSessionLocalPrefs) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile().accounts.toMutableMap()
            val safe = prefs.copy(
                foldedIds = prefs.foldedIds.take(2_000).toSet(),
                blockedIds = prefs.blockedIds.take(2_000).toSet(),
            )
            if (safe.foldedIds.isEmpty() && safe.blockedIds.isEmpty()) {
                current.remove(accountId.toString())
            } else {
                current[accountId.toString()] = safe
            }
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            val limited = current.entries.toList().takeLast(20).associate { it.key to it.value }
            temp.writeText(json.encodeToString(SessionPrefsFile(limited)))
            if (!temp.renameTo(file)) {
                runCatching { file.writeText(temp.readText()) }
                temp.delete()
            }
        }
    }

    private fun readFile(): SessionPrefsFile {
        if (!file.exists()) return SessionPrefsFile()
        return runCatching { json.decodeFromString<SessionPrefsFile>(file.readText()) }
            .getOrDefault(SessionPrefsFile())
    }
}
