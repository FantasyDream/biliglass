package dev.biliglass.playback.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/** Installs the normalization processor into Media3's default audio sink. */
@OptIn(markerClass = [UnstableApi::class])
internal class EffectsRenderersFactory(
    context: Context,
    private val audioProcessor: AudioProcessor,
    hardwareDecoding: String = "auto",
) : DefaultRenderersFactory(context) {
    init {
        runCatching {
            DecoderSelectionPolicy.selectorFor(hardwareDecoding)?.let { setMediaCodecSelector(it) }
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink? = DefaultAudioSink.Builder(context)
        .setAudioProcessors(arrayOf(audioProcessor))
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
        .build()
}
