package dev.biliglass.data.dynamics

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
data class DraftImage(
    val imageUrl: String,
    val width: Int? = null,
    val height: Int? = null,
    val sizeKb: Double? = null,
) {
    fun toUploaded(): UploadedDynamicImage = UploadedDynamicImage(imageUrl, width, height, sizeKb)

    companion object {
        fun from(image: UploadedDynamicImage): DraftImage =
            DraftImage(image.imageUrl, image.width, image.height, image.sizeKb)
    }
}

@Serializable
data class DynamicDraft(
    val text: String = "",
    val title: String = "",
    val images: List<DraftImage> = emptyList(),
    val topicId: Long? = null,
    val topicName: String = "",
    val privatePub: Boolean = false,
    val replyOption: String = DynamicReplyOption.Allow.name,
    val publishTimeSeconds: Long? = null,
    val voteEnabled: Boolean = false,
    val voteTitle: String = "",
    val voteDescription: String = "",
    val voteOptions: List<String> = emptyList(),
    val voteImageUrls: List<String> = emptyList(),
    val voteDurationSeconds: Int = 7 * 24 * 3600,
    val voteMultiSelect: Boolean = false,
    val voteChoiceCount: Int = 1,
    val voteAnonymous: Boolean = false,
    val voteId: Long? = null,
    val reserveEnabled: Boolean = false,
    val reserveTitle: String = "",
    val reserveMinutes: String = "60",
    val reserveId: Long? = null,
    val originalDynamicId: String? = null,
    val updatedAt: Long = 0L,
) {
    fun isEmpty(): Boolean =
        text.isBlank() && title.isBlank() && images.isEmpty() && topicId == null &&
            !voteEnabled && !reserveEnabled && publishTimeSeconds == null

    companion object {
        fun replyOptionOf(raw: String): DynamicReplyOption =
            DynamicReplyOption.entries.firstOrNull { it.name == raw } ?: DynamicReplyOption.Allow
    }
}

@Serializable
private data class DraftFile(
    val drafts: Map<String, DynamicDraft> = emptyMap(),
)

/**
 * Local per-account draft storage for create/edit/repost flows. Different keys keep separate
 * drafts; uploaded image URLs, created vote and reserve IDs survive failed or interrupted submits.
 */
class DynDraftStore(
    private val file: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    suspend fun load(key: String): DynamicDraft? = withContext(ioDispatcher) {
        mutex.withLock { readFile().drafts[key] }
    }

    suspend fun save(key: String, draft: DynamicDraft) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile().drafts.toMutableMap()
            if (draft.isEmpty()) {
                current.remove(key)
            } else {
                current[key] = draft
            }
            file.parentFile?.mkdirs()
            val limited = current.entries
                .sortedByDescending { it.value.updatedAt }
                .take(120)
                .associateTo(linkedMapOf<String, DynamicDraft>()) { it.key to it.value }
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(DraftFile(limited)))
            if (!temp.renameTo(file)) {
                runCatching { file.writeText(temp.readText()) }
                temp.delete()
            }
        }
    }

    suspend fun delete(key: String) = withContext(ioDispatcher) {
        mutex.withLock {
            val current = readFile().drafts.toMutableMap()
            if (current.remove(key) != null) {
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(json.encodeToString(DraftFile(current)))
                if (!temp.renameTo(file)) {
                    runCatching { file.writeText(temp.readText()) }
                    temp.delete()
                }
            }
        }
    }

    private fun readFile(): DraftFile {
        if (!file.exists()) return DraftFile()
        return runCatching { json.decodeFromString<DraftFile>(file.readText()) }
            .getOrDefault(DraftFile())
    }
}
