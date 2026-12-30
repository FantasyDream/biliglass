package dev.biliglass.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class OfflineStorageReport(
    val offlineBytes: Long,
    val manifestBytes: Long,
    val temporaryBytes: Long,
    val cacheBytes: Long,
    val freeBytes: Long,
    val cacheRoots: List<String> = emptyList(),
    val protectedRoots: List<String> = emptyList(),
)

data class OfflineCacheCleanupResult(
    val freedBytes: Long,
    val remainingCacheBytes: Long,
    val skippedRoots: List<String> = emptyList(),
)

/**
 * Separates transient caches from published offline downloads and in-progress download temp files.
 * Cache roots that overlap any protected root are ignored, so cleaning can never touch media,
 * manifests, account/session state, or download partial files.
 */
class OfflineStorageMaintenance(
    filesDir: File,
    cacheDir: File,
    cacheRoots: List<File> = defaultCacheRoots(filesDir, cacheDir),
    protectedRoots: List<File> = defaultProtectedRoots(filesDir),
) {
    private val filesRoot: File = filesDir
    private val protectedCanonical: List<File> = protectedRoots.mapNotNull(::canonicalOrNull)
    private val effectiveCacheRoots: List<File> = cacheRoots
        .distinctBy { canonicalOrNull(it)?.path ?: it.absolutePath }
        .filter { !overlapsProtected(it) }
        .map { canonicalOrNull(it) ?: it }
    private val skippedRoots: List<String> = cacheRoots
        .filter { overlapsProtected(it) }
        .map { it.path }
        .distinct()
    private val protectedDisplay: List<String> = protectedRoots.map { it.path }.distinct()

    fun report(): OfflineStorageReport {
        val mediaRoot = File(filesRoot, "media")
        val completedRoot = File(mediaRoot, "completed")
        val tempRoot = File(mediaRoot, "temp")
        val manifestRoot = File(filesRoot, "offline/manifests")
        val freeProbe = if (mediaRoot.exists()) mediaRoot else filesRoot
        return OfflineStorageReport(
            offlineBytes = directoryBytes(completedRoot),
            manifestBytes = directoryBytes(manifestRoot),
            temporaryBytes = directoryBytes(tempRoot),
            cacheBytes = effectiveCacheRoots.sumOf(::cacheDirectoryBytes),
            freeBytes = runCatching { freeProbe.usableSpace }.getOrDefault(0L).coerceAtLeast(0L),
            cacheRoots = effectiveCacheRoots.map { it.path },
            protectedRoots = protectedDisplay,
        )
    }

    suspend fun cleanCache(): OfflineCacheCleanupResult = withContext(Dispatchers.IO) {
        val before = effectiveCacheRoots.sumOf(::cacheDirectoryBytes)
        effectiveCacheRoots.forEach(::deleteCacheRootContents)
        val remaining = effectiveCacheRoots.sumOf(::cacheDirectoryBytes)
        OfflineCacheCleanupResult(
            freedBytes = (before - remaining).coerceAtLeast(0L),
            remainingCacheBytes = remaining,
            skippedRoots = skippedRoots,
        )
    }

    suspend fun trimCache(limitBytes: Long): OfflineCacheCleanupResult = withContext(Dispatchers.IO) {
        val safeLimit = limitBytes.coerceAtLeast(0L)
        val files = effectiveCacheRoots.flatMap(::cacheFiles).map { file ->
            CacheFileEntry(file = file, size = runCatching { file.length() }.getOrDefault(0L), modifiedAt = file.lastModified())
        }
        val before = files.sumOf { it.size }
        if (before <= safeLimit) {
            return@withContext OfflineCacheCleanupResult(
                freedBytes = 0L,
                remainingCacheBytes = before,
                skippedRoots = skippedRoots,
            )
        }
        var remaining = before
        var freed = 0L
        files.sortedWith(compareBy<CacheFileEntry> { it.modifiedAt }.thenBy { it.file.path }).forEach { entry ->
            if (remaining <= safeLimit) return@forEach
            if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                remaining = (remaining - entry.size).coerceAtLeast(0L)
                freed += entry.size
            }
        }
        OfflineCacheCleanupResult(
            freedBytes = freed,
            remainingCacheBytes = remaining,
            skippedRoots = skippedRoots,
        )
    }

    private data class CacheFileEntry(
        val file: File,
        val size: Long,
        val modifiedAt: Long,
    )

    private fun overlapsProtected(root: File): Boolean {
        val canonicalRoot = canonicalOrNull(root) ?: return true
        return protectedCanonical.any { protected ->
            canonicalRoot == protected ||
                canonicalRoot.path.startsWith(protected.path + File.separator) ||
                protected.path.startsWith(canonicalRoot.path + File.separator)
        }
    }

    private fun canonicalOrNull(file: File): File? =
        runCatching { file.canonicalFile }.getOrNull()

    private fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return runCatching { dir.length() }.getOrDefault(0L).coerceAtLeast(0L)
        return runCatching {
            dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { runCatching { it.length() }.getOrDefault(0L).coerceAtLeast(0L) }
        }.getOrDefault(0L)
    }

    private fun cacheFiles(root: File): List<File> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .onEnter { node -> node == root || node.name != ACTIVE_MEDIA_CACHE_DIR }
            .filter { it.isFile }
            .toList()
    }

    private fun cacheDirectoryBytes(root: File): Long = cacheFiles(root).sumOf { file ->
        runCatching { file.length() }.getOrDefault(0L).coerceAtLeast(0L)
    }

    private fun deleteCacheRootContents(root: File) {
        if (!root.isDirectory) return
        val children = runCatching { root.listFiles() }.getOrNull() ?: return
        children.forEach { child ->
            if (child.isDirectory && child.name == ACTIVE_MEDIA_CACHE_DIR) return@forEach
            runCatching { child.deleteRecursively() }
        }
    }

    companion object {
        /** Media3 SimpleCache keeps an open index/lock; it is evicted by its own LRU controller. */
        private const val ACTIVE_MEDIA_CACHE_DIR = "media3-cache"

        fun defaultCacheRoots(filesDir: File, cacheDir: File): List<File> = listOf(
            cacheDir,
            File(filesDir, "playback/danmaku"),
            File(filesDir, "playback/sponsor_cache"),
        )

        fun defaultProtectedRoots(filesDir: File): List<File> = listOf(
            File(filesDir, "media"),
            File(filesDir, "offline"),
            File(filesDir, "live"),
            File(filesDir, "session"),
            File(filesDir, "account"),
            File(filesDir, "settings"),
            File(filesDir, "webdav"),
            File(filesDir, "library"),
            File(filesDir, "fonts"),
            File(filesDir, "message"),
        )
    }
}
