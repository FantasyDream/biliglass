package dev.biliglass.feature.video.player

import dev.biliglass.playback.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackAddressesTest {
    private val video = MediaTrack(TrackKind.Video, MediaSourceKind.Dash, MediaCodec.Avc, "video/avc",
        listOf("https://a.example/v.m4s", "https://b.example/v.m4s"))
    private val audio = MediaTrack(TrackKind.Audio, MediaSourceKind.Dash, MediaCodec.Aac, "audio/mp4a-latm",
        listOf("https://a.example/a.m4s"))
    private val media = Playable("BVtest", 42, sourceKind = MediaSourceKind.Dash, tracks = listOf(video, audio),
        timeBase = MediaTimeBase(durationMs = 100_000), headers = mapOf("cookie" to "private", "Referer" to "ref"))

    @Test fun promoteBackupWithoutChangingAudioOrSendingPrivateHeaders() {
        val result = media.replaceAddresses(mapOf(video to video.urls.last()))!!
        assertEquals(video.urls.reversed(), result.videoTracks.single().urls)
        assertEquals(audio, result.audioTracks.single())
        assertEquals(mapOf("Referer" to "ref"), result.headers)
        assertEquals(media.timeBase, result.timeBase)
        assertEquals("https://a.example/v.m4s", video.primaryUrl)
    }

    @Test fun rejectUnsafeOrMismatchedSourcesAtomically() {
        listOf("file:///a.m4s", "http://a.example/a.m4s", "https://a.example/v.m4s",
            "https://me@a.example/a.m4s", "https://a.example/a.m4s#x").forEach {
            assertNull(media.replaceAddresses(mapOf(video to video.urls.last(), audio to it)))
        }
        assertNull(media.copy(localManifestId = "offline").replaceAddresses(mapOf(video to video.urls.last())))
        assertNull(media.copy(manifestUrl = "https://a.example/index").replaceAddresses(mapOf(video to video.urls.last())))
    }
}
