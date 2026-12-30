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

@Serializable
data class DraftAttachment(
    val localPath: String,
    val mimeType: String = "image/jpeg",
    val uploaded: UploadedCommentImage? = null,
)

@Serializable
data class CommentDraft(
    val draftKey: String,
    val accountId: Long? = null,
    val oid: Long,
    val type: Int = 1,
    val root: Long = 0L,
    val parent: Long = 0L,
    val replyToName: String? = null,
    val text: String = "",
    val attachments: List<DraftAttachment> = emptyList(),
    val mentions: Map<String, Long> = emptyMap(),
    val syncToDynamic: Boolean = false,
    val updatedAt: Long = 0L,
    val uncertain: Boolean = false,
)

/**
 * Account-partitioned comment drafts. Successful uploaded attachments are kept by draft so a retry
 * only uploads missing files; content is never sent automatically after an uncertain timeout.
 */
class CommentDraftStore(
    private val rootDir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex: Mutex get() = SharedDraftMutex

    suspend fun load(accountId: Long?, draftKey: String): CommentDraft? = mutex.withLock {
        withContext(Dispatchers.IO) {
            readAll(fileFor(accountId)).firstOrNull { it.draftKey == draftKey }
        }
    }

    suspend fun save(draft: CommentDraft): CommentDraft = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(draft.accountId)
            val normalized = draft.copy(updatedAt = clock())
            val next = (readAll(file).filterNot { it.draftKey == normalized.draftKey } + normalized)
                .sortedByDescending { it.updatedAt }
                .take(MaxDraftsPerAccount)
            writeAll(file, next)
            normalized
        }
    }

    suspend fun delete(accountId: Long?, draftKey: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val file = fileFor(accountId)
            writeAll(file, readAll(file).filterNot { it.draftKey == draftKey })
        }
    }

    private fun fileFor(accountId: Long?): File {
        val partition = accountId?.let { "user_$it" } ?: "anonymous"
        return File(File(rootDir, "drafts"), "$partition.json")
    }

    private fun readAll(file: File): List<CommentDraft> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer, file.readText())
        }.getOrDefault(emptyList())
    }

    private fun writeAll(file: File, drafts: List<CommentDraft>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(ListSerializer, drafts))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace comment draft file")
            }
        }
    }

    private companion object {
        const val MaxDraftsPerAccount = 20
        val ListSerializer = kotlinx.serialization.builtins.ListSerializer(CommentDraft.serializer())
        val SharedDraftMutex = Mutex()
    }
}
