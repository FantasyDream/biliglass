package dev.biliglass.playback

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import dev.biliglass.playback.media3.Media3TrackSelectionPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrackSelectorPolicyTest {
    private fun track(
        kind: TrackKind,
        codec: MediaCodec,
        mime: String,
        muxedAudio: Boolean = false,
    ): MediaTrack = MediaTrack(
        kind = kind,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mime,
        urls = listOf("https://cdn.example.invalid/stream"),
        muxedAudio = muxedAudio,
    )

    @Test
    fun policyPrefersSelectedCodecMimesAndKeepsMuxedAudioEnabled() {
        val video = track(TrackKind.Video, MediaCodec.Hevc, "video/mp4")
        val audio = track(TrackKind.Audio, MediaCodec.Flac, "audio/flac")
        val params = Media3TrackSelectionPolicy.parameters(
            TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT,
            video,
            audio,
        )
        assertTrue(params.preferredVideoMimeTypes.contains("video/hevc"))
        assertTrue(params.preferredAudioMimeTypes.contains("audio/flac"))
        assertFalse(params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))
        assertFalse(params.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO))

        val muxed = Media3TrackSelectionPolicy.parameters(
            TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT,
            track(TrackKind.Video, MediaCodec.Avc, "video/mp4", muxedAudio = true),
            null,
        )
        assertFalse(muxed.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO))
        assertTrue(muxed.preferredVideoMimeTypes.contains("video/avc"))
    }

    @Test
    fun policyDisablesAbsentTrackTypes() {
        val videoOnly = Media3TrackSelectionPolicy.parameters(
            TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT,
            track(TrackKind.Video, MediaCodec.Avc, "video/mp4"),
            null,
        )
        assertTrue(videoOnly.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO))
        assertFalse(videoOnly.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))

        val audioOnly = Media3TrackSelectionPolicy.parameters(
            TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT,
            null,
            track(TrackKind.Audio, MediaCodec.Aac, "audio/mp4"),
        )
        assertTrue(audioOnly.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))
        assertFalse(audioOnly.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO))
    }

    @Test
    fun listeningModeCanRestoreVideoWithoutCarryingOverDisabledMuxedAudio() {
        val video = track(TrackKind.Video, MediaCodec.Avc, "video/mp4")
        val silent = Media3TrackSelectionPolicy.parameters(TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT, video, null)
        val muxed = video.copy(muxedAudio = true)
        val listening = Media3TrackSelectionPolicy.parameters(silent, muxed, null, audioOnly = true)
        assertTrue(C.TRACK_TYPE_VIDEO in listening.disabledTrackTypes)
        assertFalse(C.TRACK_TYPE_AUDIO in listening.disabledTrackTypes)
        val restored = Media3TrackSelectionPolicy.parameters(listening, muxed, null)
        assertFalse(C.TRACK_TYPE_VIDEO in restored.disabledTrackTypes)
        assertFalse(C.TRACK_TYPE_AUDIO in restored.disabledTrackTypes)
    }
}
