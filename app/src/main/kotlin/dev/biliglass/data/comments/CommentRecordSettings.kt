package dev.biliglass.data.comments

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Preference key reserved for wiring into PreferencesStore/SettingsCatalog by the integrator. */
const val PREF_SAVE_COMMENT_RECORD = "saveReply"

@Serializable
private data class CommentRecordSettingsFile(
    val accounts: Map<String, Boolean> = emptyMap(),
)

/**
 * Account-partitioned "save my comment snapshot" switch. Existing Integrator settings can later
 * mirror PREF_SAVE_COMMENT_RECORD into PreferencesStore; defaults to enabled like PiliPlus.
 */
class CommentRecordSettings(
    private val rootDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val mutex: Mutex get() = SharedSettingsMutex
    private val file: File get() = File(rootDir, "comment_record_settings.json")

    suspend fun isEnabled(accountId: Long): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) { readLocked()[accountId.toString()] != false }
    }

    suspend fun setEnabled(accountId: Long, enabled: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val next = readLocked() + (accountId.toString() to enabled)
            writeLocked(next)
        }
    }

    private fun readLocked(): Map<String, Boolean> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            json.decodeFromString(CommentRecordSettingsFile.serializer(), file.readText()).accounts
        }.getOrDefault(emptyMap())
    }

    private fun writeLocked(accounts: Map<String, Boolean>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(CommentRecordSettingsFile.serializer(), CommentRecordSettingsFile(accounts)))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace comment record settings")
            }
        }
    }

    private companion object {
        val SharedSettingsMutex = Mutex()
    }
}
