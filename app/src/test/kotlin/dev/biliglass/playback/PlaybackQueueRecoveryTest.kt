package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class PlaybackQueueRecoveryTest {
    private fun playable(expiresAtMillis: Long? = 9_000L) = Playable(
        contentId = "BV1Queue",
        cid = 42L,
        accountRole = AccountRole.Video,
        sourceKind = MediaSourceKind.Progressive,
        tracks = listOf(
            MediaTrack(
                kind = TrackKind.Video,
                sourceKind = MediaSourceKind.Progressive,
                codec = MediaCodec.Avc,
                mimeType = "video/mp4",
                urls = listOf("https://cdn.example/video.mp4"),
                qualityId = 80,
                muxedAudio = true,
            ),
        ),
        headers = mapOf("Referer" to "https://www.bilibili.com/"),
        expiresAtMillis = expiresAtMillis,
        timeBase = MediaTimeBase(durationMs = 120_000L),
    )

    @Test
    fun recoveryPreservesSourceMetadataAndRejectsExpiredOrEmptyItems() {
        val item = PlaybackQueueRecovery.itemFromPlayable(playable(), title = "测试", page = 2, index = 2)
        assertEquals("BV1Queue", item.bvid)
        assertEquals(42L, item.cid)
        assertEquals(2, item.page)
        assertEquals("https://cdn.example/video.mp4", item.mediaUrl)
        assertEquals("https://www.bilibili.com/", item.headers["Referer"])
        assertEquals(9_000L, item.expiresAtMillis)

        val recovered = PlaybackQueueRecovery.playableFromItem(item, nowMillis = 8_000L)
        assertNotNull(recovered)
        assertEquals("https://cdn.example/video.mp4", recovered?.tracks?.single()?.primaryUrl)
        assertEquals(120_000L, recovered?.timeBase?.durationMs)
        assertNull(PlaybackQueueRecovery.playableFromItem(item, nowMillis = 9_000L))
        assertNull(PlaybackQueueRecovery.playableFromItem(item.copy(mediaUrl = null), nowMillis = 1L))
        val dashItem = PlaybackQueueRecovery.itemFromPlayable(
            playable().copy(sourceKind = MediaSourceKind.Dash),
            title = "DASH",
        )
        assertNull(PlaybackQueueRecovery.playableFromItem(dashItem, nowMillis = 1_000L))
    }

    @Test
    fun controllersPointingAtSameFileShareInMemoryBackingWithoutDoubleWrite() = runTest {
        val file = File.createTempFile("biliglass-queue-shared-", ".json")
        try {
            val first = PlaybackQueueController(file)
            val second = PlaybackQueueController(file)
            first.load()
            second.load()
            first.setItems(listOf(PlaybackQueueItem(cid = 1L), PlaybackQueueItem(cid = 2L)), currentIndex = 1)
            second.setSpeed(1.5f)
            second.setRepeatMode(dev.biliglass.data.playback.PlaybackRepeatMode.All)
            assertEquals(1, first.state.value.currentIndex)
            assertEquals(1.5f, first.state.value.speed)
            assertEquals(dev.biliglass.data.playback.PlaybackRepeatMode.All, first.state.value.repeatMode)
            assertEquals(2, first.state.value.items.size)
        } finally {
            file.delete()
        }
    }

    @Test
    fun progressKeyMatchesDetailPageForPgcAndUgcItems() {
        assertEquals(
            "BV1Queue",
            PlaybackQueueProgressKey.contentId(PlaybackQueueItem(bvid = "BV1Queue", cid = 42L, contentId = "BV1Queue")),
        )
        assertEquals(
            "pgc:88:1002",
            PlaybackQueueProgressKey.contentId(
                PlaybackQueueItem(cid = 2002L, contentId = "ep:1002", epId = 1002L, seasonId = 88L),
            ),
        )
        assertEquals(
            "pgc:0:1002",
            PlaybackQueueProgressKey.contentId(PlaybackQueueItem(cid = 2002L, contentId = "ep:1002")),
        )
    }
}
