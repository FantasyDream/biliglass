package dev.biliglass.feature.video.player

import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlaybackCapabilities
import dev.biliglass.playback.TrackKind
import dev.biliglass.data.playback.PlaybackPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackOptionAndAspectPolicyTest {
    private fun videoTrack(quality: Int, codec: MediaCodec, width: Int, height: Int) = MediaTrack(
        kind = TrackKind.Video,
        sourceKind = MediaSourceKind.Dash,
        codec = codec,
        mimeType = "video/mp4",
        urls = listOf("https://cdn.example/$quality.m4s"),
        qualityId = quality,
        width = width,
        height = height,
    )

    private val playable = Playable(
        contentId = "BV1Policy",
        cid = 1L,
        sourceKind = MediaSourceKind.Dash,
        tracks = listOf(
            videoTrack(80, MediaCodec.Avc, 1920, 1080),
            videoTrack(64, MediaCodec.Hevc, 1280, 720),
        ),
        timeBase = MediaTimeBase(durationMs = 60_000L),
        availableQualities = listOf(80, 64),
    )

    @Test
    fun qualityAndCodecOptionsAreGatedBySourceAndDecoderCapabilities() {
        val qualities = PlaybackOptionPolicy.qualityOptions(playable, selected = "480p")
        assertTrue(qualities.first { it.key == "auto" }.available)
        assertTrue(qualities.first { it.key == "1080p" }.available)
        assertTrue(qualities.first { it.key == "720p" }.available)
        assertFalse(qualities.first { it.key == "480p" }.available)
        assertNotNull(PlaybackOptionPolicy.unavailableSelectedReason(qualities, "480p"))

        val allCodecs = PlaybackOptionPolicy.codecOptions(playable, "auto", PlaybackCapabilities.All)
        assertTrue(allCodecs.first { it.key == "avc" }.available)
        assertTrue(allCodecs.first { it.key == "hevc" }.available)
        assertFalse(allCodecs.first { it.key == "av1" }.available)
        assertEquals("当前视频未提供 AV1 编码轨道", allCodecs.first { it.key == "av1" }.reason)

        val avcOnly = PlaybackOptionPolicy.codecOptions(
            playable,
            "hevc",
            PlaybackCapabilities(videoCodecs = setOf(MediaCodec.Avc)),
        )
        assertFalse(avcOnly.first { it.key == "hevc" }.available)
        assertTrue(avcOnly.first { it.key == "hevc" }.reason.orEmpty().contains("设备"))
    }

    @Test
    fun aspectRatioPolicyFitsRatiosAndFillInsideContainer() {
        assertEquals(16f / 9f, PlayerAspectRatioPolicy.videoAspect(playable), 0.001f)
        assertEquals(9f / 16f, PlayerAspectRatioPolicy.videoAspect(playable, 0.5625f), 0.001f)
        assertEquals(
            9f / 16f,
            PlayerAspectRatioPolicy.videoAspect(
                playable = null,
                fallbackAspect = PlayerAspectRatioPolicy.dimensionAspect(1080, 1920),
            ),
            0.001f,
        )
        val verticalPlayable = playable.copy(
            tracks = listOf(videoTrack(80, MediaCodec.Avc, 1080, 1920)),
        )
        assertEquals(9f / 16f, PlayerAspectRatioPolicy.videoAspect(verticalPlayable), 0.001f)
        assertEquals(
            VideoFrameSize(130, 231),
            PlayerAspectRatioPolicy.resolve(
                VideoAspectRatioMode.Fit,
                containerWidthPx = 411,
                containerHeightPx = 231,
                videoAspect = 9f / 16f,
            ),
        )
        val fit = PlayerAspectRatioPolicy.resolve(
            VideoAspectRatioMode.Fit,
            containerWidthPx = 1920,
            containerHeightPx = 1080,
            videoAspect = 4f / 3f,
        )
        assertEquals(VideoFrameSize(1440, 1080), fit)
        val ratio = PlayerAspectRatioPolicy.resolve(
            VideoAspectRatioMode.Ratio16x9,
            containerWidthPx = 1000,
            containerHeightPx = 1000,
            videoAspect = 4f / 3f,
        )
        assertEquals(1000, ratio.widthPx)
        assertEquals(563, ratio.heightPx)
        assertEquals(
            VideoFrameSize(800, 600),
            PlayerAspectRatioPolicy.resolve(
                VideoAspectRatioMode.Ratio4x3,
                containerWidthPx = 800,
                containerHeightPx = 1000,
                videoAspect = 16f / 9f,
            ),
        )
        assertEquals(
            VideoFrameSize(1000, 1000),
            PlayerAspectRatioPolicy.resolve(
                VideoAspectRatioMode.Fill,
                containerWidthPx = 1000,
                containerHeightPx = 1000,
                videoAspect = 16f / 9f,
            ),
        )
        assertEquals(VideoAspectRatioMode.Ratio4x3, VideoAspectRatioMode.fromKey("4:3"))
        assertEquals(VideoAspectRatioMode.Fit, VideoAspectRatioMode.fromKey("unknown"))
        assertEquals(9f / 16f, dev.biliglass.playback.videoAspectFromSize(1920, 1080, 1f, 90) ?: 0f, 0.001f)
        assertEquals(9f / 16f, dev.biliglass.playback.videoAspectFromSize(1080, 1920, 1f, 0) ?: 0f, 0.001f)
        assertNull(dev.biliglass.playback.videoAspectFromSize(0, 1920))
    }

    @Test
    fun playbackPreferencesSanitizeAspectAndSponsorBlockId() {
        val sanitized = PlaybackPreferences(
            videoAspectRatio = "bogus",
            sponsorBlockUserId = "  user-hash  ",
        ).sanitized()
        assertEquals("fit", sanitized.videoAspectRatio)
        assertEquals("user-hash", sanitized.sponsorBlockUserId)
        assertEquals("16:9", PlaybackPreferences(videoAspectRatio = "16:9").sanitized().videoAspectRatio)
        assertNull(PlaybackPreferences(sponsorBlockUserId = "   ").sanitized().sponsorBlockUserId)
    }

    @Test
    fun streamReloadIsRequiredOnlyWhenResolvedTracksCannotSatisfyPreference() {
        assertTrue(PlaybackOptionPolicy.needsStreamReload(null, PlaybackPreferences()))
        assertFalse(PlaybackOptionPolicy.needsStreamReload(playable, PlaybackPreferences(quality = "1080p")))
        assertTrue(PlaybackOptionPolicy.needsStreamReload(playable, PlaybackPreferences(quality = "480p")))

        val hevcPlayable = playable.copy(
            tracks = listOf(videoTrack(80, MediaCodec.Hevc, 1920, 1080)),
        )
        assertFalse(PlaybackOptionPolicy.needsStreamReload(hevcPlayable, PlaybackPreferences(codec = "hevc")))
        assertTrue(PlaybackOptionPolicy.needsStreamReload(hevcPlayable, PlaybackPreferences(codec = "avc")))
        assertFalse(PlaybackOptionPolicy.needsStreamReload(hevcPlayable, PlaybackPreferences(codec = "auto")))
    }
}
