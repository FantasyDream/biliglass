package dev.biliglass.playback

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.biliglass.playback.media3.Media3PlaybackEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DualTrackMatrixTest {
    @Test
    fun localProgressiveSourceCanOpenPrepareSeekAndRelease() = runBlocking {
        val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext())
        val video = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.LocalFile,
            codec = MediaCodec.Avc,
            mimeType = "video/mp4",
            urls = listOf("asset:///playback/progressive/sample_progressive_avc.mp4"),
            qualityId = 80,
            muxedAudio = true,
        )
        val playable = Playable(
            contentId = "local-progressive",
            cid = 1L,
            sourceKind = MediaSourceKind.LocalFile,
            tracks = listOf(video),
            timeBase = MediaTimeBase(durationMs = 6_000L),
        )
        assertNull(engine.open(playable))
        assertNull(engine.prepare())
        assertEquals(PlaybackState.Ready, engine.currentSnapshot().state)
        assertNull(engine.seekTo(2_000L))
        engine.play()
        engine.release()
        assertTrue(engine.currentSnapshot().isReleased)
    }

    @Test
    fun localOfflineDualTrackUsesMergedSourceAndReleasesCleanly() = runBlocking {
        val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext())
        val video = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.LocalFile,
            codec = MediaCodec.Avc,
            mimeType = "video/mp4",
            urls = listOf("asset:///playback/dual/sample_video_only.mp4"),
            qualityId = 80,
        )
        val audio = MediaTrack(
            kind = TrackKind.Audio,
            sourceKind = MediaSourceKind.LocalFile,
            codec = MediaCodec.Aac,
            mimeType = "audio/mp4",
            urls = listOf("asset:///playback/dual/sample_audio_only.m4a"),
            qualityId = 30_280,
        )
        val playable = Playable(
            contentId = "local-offline-dual",
            cid = 2L,
            sourceKind = MediaSourceKind.LocalFile,
            tracks = listOf(video, audio),
            timeBase = MediaTimeBase(durationMs = 6_000L),
        )
        assertNull(engine.open(playable))
        assertNull(engine.prepare())
        assertEquals(PlaybackState.Ready, engine.currentSnapshot().state)
        assertNull(engine.selectTracks(video, audio))
        engine.release()
        assertEquals(PlaybackState.Released, engine.currentSnapshot().state)
    }
}
