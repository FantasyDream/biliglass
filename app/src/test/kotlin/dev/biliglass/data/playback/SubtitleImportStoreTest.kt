package dev.biliglass.data.playback

import dev.biliglass.data.network.ApiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SubtitleImportStoreTest {
    @Test
    fun importsSrtAndVttSafelyListsAndDeletesLocalTracks() {
        val directory = File(System.getProperty("java.io.tmpdir"), "biliglass-subtitle-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = SubtitleImportStore(directory)
            val srt = store.importBytes(
                fileName = "../../evil.srt",
                bytes = "1\n00:00:01,000 --> 00:00:02,500\nHello\n".toByteArray(),
            )
            assertTrue(srt is ApiResult.Success)
            val track = (srt as ApiResult.Success).value
            assertEquals("evil", track.lanDoc)
            val file = File(track.localPath.orEmpty())
            assertTrue(file.isFile)
            assertTrue(file.canonicalPath.startsWith(directory.canonicalPath + File.separator))
            assertEquals(1, store.listLocal().size)

            val vtt = store.importBytes(
                fileName = "local.vtt",
                bytes = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nWorld\n".toByteArray(),
            )
            assertTrue(vtt is ApiResult.Success)
            assertEquals(2, store.listLocal().size)
            assertTrue(store.delete(track))
            assertFalse(file.exists())
            assertEquals(1, store.listLocal().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsEmptyBadFormatOverSizeAndMissingTimeline() {
        val directory = File(System.getProperty("java.io.tmpdir"), "biliglass-subtitle-bad-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = SubtitleImportStore(directory, maxBytes = 16)
            assertTrue(store.importBytes("a.srt", ByteArray(0)) is ApiResult.Failure)
            assertTrue(store.importBytes("a.txt", "not subtitle".toByteArray()) is ApiResult.Failure)
            assertTrue(store.importBytes("a.srt", ByteArray(17)) is ApiResult.Failure)
            assertTrue(store.importBytes("a.srt", "no timeline".toByteArray()) is ApiResult.Failure)
            assertFalse(store.delete(SubtitleTrack(lan = "local", localPath = "/tmp/outside.srt")))
        } finally {
            directory.deleteRecursively()
        }
    }
}
