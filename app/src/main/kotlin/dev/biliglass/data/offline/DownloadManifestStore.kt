package dev.biliglass.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic JSON manifest/sidecar storage kept outside the Room schema. */
class DownloadManifestStore(
    val mediaRoot: File,
    val manifestDir: File,
    val stateDir: File = File(manifestDir.parentFile, "state"),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val taskIdPattern = Regex("[A-Za-z0-9._-]+")

    suspend fun save(manifest: OfflineManifest): File = withContext(Dispatchers.IO) {
        requireSafeTaskId(manifest.taskId)
        val target = manifestFile(manifest.taskId)
        ensureDirectory(manifestDir)
        val bytes = json.encodeToString(OfflineManifest.serializer(), manifest).encodeToByteArray()
        atomicWrite(target, bytes)
        target
    }

    suspend fun load(taskId: String): OfflineManifest? = withContext(Dispatchers.IO) {
        loadSync(taskId)
    }

    fun loadSync(taskId: String): OfflineManifest? {
        if (!isSafeTaskId(taskId)) return null
        val file = manifestFile(taskId)
        if (!file.isFile) return null
        val manifest = runCatching {
            json.decodeFromString(OfflineManifest.serializer(), file.readText())
        }.getOrNull() ?: return null
        if (manifest.taskId != taskId) return null
        return manifest
    }

    fun listSync(): List<OfflineManifest> {
        val files = manifestDir.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            val taskId = file.name.removeSuffix(".json")
            loadSync(taskId)
        }.sortedByDescending { it.completedAt }
    }

    fun readManifestJson(taskId: String): ByteArray? {
        if (!isSafeTaskId(taskId)) return null
        val manifest = loadSync(taskId) ?: return null
        return runCatching {
            json.encodeToString(OfflineManifest.serializer(), manifest).encodeToByteArray()
        }.getOrNull()
    }

    suspend fun delete(taskId: String) = withContext(Dispatchers.IO) {
        if (!isSafeTaskId(taskId)) return@withContext
        runCatching { manifestFile(taskId).delete() }
        runCatching { sidecarFile(taskId).delete() }
    }

    suspend fun deleteSidecar(taskId: String) = withContext(Dispatchers.IO) {
        if (!isSafeTaskId(taskId)) return@withContext
        runCatching { sidecarFile(taskId).delete() }
    }

    suspend fun saveSidecar(sidecar: OfflineDownloadSidecar): File = withContext(Dispatchers.IO) {
        requireSafeTaskId(sidecar.taskId)
        ensureDirectory(stateDir)
        val target = sidecarFile(sidecar.taskId)
        val bytes = json.encodeToString(OfflineDownloadSidecar.serializer(), sidecar).encodeToByteArray()
        atomicWrite(target, bytes)
        target
    }

    suspend fun loadSidecar(taskId: String): OfflineDownloadSidecar? = withContext(Dispatchers.IO) {
        loadSidecarSync(taskId)
    }

    fun loadSidecarSync(taskId: String): OfflineDownloadSidecar? {
        if (!isSafeTaskId(taskId)) return null
        val file = sidecarFile(taskId)
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(OfflineDownloadSidecar.serializer(), file.readText())
        }.getOrNull()?.takeIf { it.taskId == taskId }
    }

    fun resolveMedia(relativePath: String?): File? = OfflinePaths.resolve(mediaRoot, relativePath)

    fun manifestFile(taskId: String): File {
        requireSafeTaskId(taskId)
        return File(manifestDir, "$taskId.json")
    }

    fun sidecarFile(taskId: String): File {
        requireSafeTaskId(taskId)
        return File(stateDir, "$taskId.download.json")
    }

    private fun requireSafeTaskId(taskId: String) {
        require(isSafeTaskId(taskId)) { "invalid offline task id" }
    }

    private fun isSafeTaskId(taskId: String): Boolean =
        taskId.isNotBlank() && taskIdPattern.matches(taskId) && taskId != "." && taskId != ".."

    private fun ensureDirectory(dir: File) {
        if (!dir.exists() && !dir.mkdirs()) error("cannot create offline directory: ${dir.name}")
        if (!dir.isDirectory) error("offline path is not a directory")
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: error("offline file has no parent directory")
        ensureDirectory(parent)
        val temp = File(parent, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                runCatching { output.fd.sync() }
            }
            if (!OfflineFileOps.moveAtomic(temp, target)) {
                error("failed to publish ${target.name}")
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}

object OfflineFileOps {
    fun moveAtomic(source: File, target: File): Boolean {
        if (!source.exists()) return false
        target.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
        return try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        } catch (_: AtomicMoveNotSupportedException) {
            runCatching {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.isSuccess
        } catch (_: Throwable) {
            if (target.exists()) target.delete()
            source.renameTo(target)
        }
    }
}
