package dev.biliglass.playback.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import dev.biliglass.playback.MediaTrack

object Media3TrackSelectionPolicy {
    fun parameters(
        current: TrackSelectionParameters,
        video: MediaTrack?,
        audio: MediaTrack?,
        audioOnly: Boolean = false,
    ): TrackSelectionParameters {
        val builder = current.buildUpon()
        video?.codec?.mimeType?.takeIf { it.startsWith("video/") }?.let(builder::setPreferredVideoMimeType)
        audio?.codec?.mimeType?.takeIf { it.startsWith("audio/") }?.let(builder::setPreferredAudioMimeType)
        if (audioOnly || video == null && audio != null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
        }
        if (audio == null && video != null && !video.muxedAudio) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        }
        return builder.build()
    }
}

@OptIn(markerClass = [UnstableApi::class])
class Media3TrackSelector(
    context: Context,
) {
    val selector: DefaultTrackSelector = DefaultTrackSelector(context)

    fun apply(player: ExoPlayer, video: MediaTrack?, audio: MediaTrack?, audioOnly: Boolean = false) {
        val parameters = Media3TrackSelectionPolicy.parameters(
            player.trackSelectionParameters,
            video,
            audio,
            audioOnly,
        )
        player.setTrackSelectionParameters(parameters)
        selector.setParameters(parameters)
    }

    fun release() {
        selector.release()
    }
}
