package dev.biliglass.data.offline

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfflineStorageMaintenanceTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun write(file: File, size: Int): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size) { (it % 127).toByte() })
        return file
    }

    @Test
    fun reportSeparatesPublishedTemporaryAndCacheBytes() = runBlocking {
        val filesDir = temporaryFolder.newFolder("files")
        val cacheDir = temporaryFolder.newFolder("cache")
        write(File(filesDir, "media/completed/video/BV1/task/video.mp4"), 100)
        write(File(filesDir, "media/temp/task/partial.m4s"), 50)
        write(File(filesDir, "offline/manifests/task.json"), 20)
        write(File(filesDir, "offline/state/task.download.json"), 10)
        write(File(filesDir, "session/session.json"), 30)
        write(File(cacheDir, "image-cache.bin"), 5)
        write(File(cacheDir, "media3-cache/media.db"), 25)
        write(File(filesDir, "playback/danmaku/segment.so"), 40)
        write(File(filesDir, "playback/sponsor_cache/segments.bin"), 10)

        val maintenance = OfflineStorageMaintenance(filesDir = filesDir, cacheDir = cacheDir)
        val report = maintenance.report()
        assertEquals(100L, report.offlineBytes)
        assertEquals(20L, report.manifestBytes)
        assertEquals(50L, report.temporaryBytes)
        assertEquals(55L, report.cacheBytes)
        assertTrue(report.freeBytes >= 0L)
        assertTrue(report.cacheRoots.any { it.endsWith("cache") })
        assertTrue(report.protectedRoots.any { it.endsWith("media") })

        val cleanup = maintenance.cleanCache()
        assertEquals(55L, cleanup.freedBytes)
        assertEquals(0L, cleanup.remainingCacheBytes)
        assertFalse(File(cacheDir, "image-cache.bin").exists())
        assertTrue(File(cacheDir, "media3-cache/media.db").exists())
        assertFalse(File(filesDir, "playback/danmaku/segment.so").exists())
        assertFalse(File(filesDir, "playback/sponsor_cache/segments.bin").exists())
        // Published media, download temp files, manifests, and session state are untouched.
        assertTrue(File(filesDir, "media/completed/video/BV1/task/video.mp4").exists())
        assertTrue(File(filesDir, "media/temp/task/partial.m4s").exists())
        assertTrue(File(filesDir, "offline/manifests/task.json").exists())
        assertTrue(File(filesDir, "offline/state/task.download.json").exists())
        assertTrue(File(filesDir, "session/session.json").exists())
    }

    @Test
    fun overlappingProtectedCacheRootsAreSkipped() = runBlocking {
        val filesDir = temporaryFolder.newFolder("files")
        val cacheDir = temporaryFolder.newFolder("cache")
        write(File(filesDir, "media/completed/video/BV1/task/video.mp4"), 64)
        write(File(filesDir, "media/temp/task/partial.m4s"), 32)
        write(File(cacheDir, "image-cache.bin"), 12)

        val mediaRoot = File(filesDir, "media")
        val maintenance = OfflineStorageMaintenance(
            filesDir = filesDir,
            cacheDir = cacheDir,
            cacheRoots = listOf(mediaRoot, File(filesDir, "media/temp"), cacheDir),
            protectedRoots = OfflineStorageMaintenance.defaultProtectedRoots(filesDir),
        )
        val report = maintenance.report()
        assertEquals(12L, report.cacheBytes)
        assertTrue(report.cacheRoots.none { it.contains("/media") })
        val cleanup = maintenance.cleanCache()
        assertEquals(12L, cleanup.freedBytes)
        assertEquals(listOf(mediaRoot.path, File(filesDir, "media/temp").path), cleanup.skippedRoots)
        assertTrue(File(filesDir, "media/completed/video/BV1/task/video.mp4").exists())
        assertTrue(File(filesDir, "media/temp/task/partial.m4s").exists())
        assertFalse(File(cacheDir, "image-cache.bin").exists())
    }

    @Test
    fun trimCacheEvictsOldestFilesUpToLimit() = runBlocking {
        val filesDir = temporaryFolder.newFolder("files")
        val cacheDir = temporaryFolder.newFolder("cache")
        val oldest = write(File(cacheDir, "old.bin"), 30).apply { setLastModified(1_000L) }
        val middle = write(File(cacheDir, "mid.bin"), 30).apply { setLastModified(2_000L) }
        val newest = write(File(cacheDir, "new.bin"), 30).apply { setLastModified(3_000L) }
        val maintenance = OfflineStorageMaintenance(
            filesDir = filesDir,
            cacheDir = cacheDir,
            cacheRoots = listOf(cacheDir),
        )

        val result = maintenance.trimCache(limitBytes = 35L)
        assertEquals(60L, result.freedBytes)
        assertEquals(30L, result.remainingCacheBytes)
        assertFalse(oldest.exists())
        assertFalse(middle.exists())
        assertTrue(newest.exists())

        val noop = maintenance.trimCache(limitBytes = 100L)
        assertEquals(0L, noop.freedBytes)
        assertEquals(30L, noop.remainingCacheBytes)
    }
}
