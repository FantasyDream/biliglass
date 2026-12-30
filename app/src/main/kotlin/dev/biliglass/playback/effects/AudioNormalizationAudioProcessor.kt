package dev.biliglass.playback.effects

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Media3 audio processor wrapper around the JVM-testable [AudioNormalizationProcessor]. */
@OptIn(markerClass = [UnstableApi::class])
class AudioNormalizationAudioProcessor(
    private val configProvider: () -> NormalizationConfig,
) : BaseAudioProcessor() {
    private var config: NormalizationConfig? = null
    private var processor: AudioNormalizationProcessor? = null
    private var channelCount: Int = 2
    private var sampleRate: Int = 48_000
    private var encoding: Int = C.ENCODING_PCM_16BIT
    private var processingSupported: Boolean = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        encoding = inputAudioFormat.encoding
        processingSupported = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        config = null
        processor = null
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        if (!processingSupported) {
            passThrough(inputBuffer, remaining)
            return
        }
        val currentConfig = configProvider()
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        if (currentConfig.mode == NormalizationMode.Off &&
            currentConfig.volumeBoost <= 1.0001f
        ) {
            passThrough(inputBuffer, remaining)
            return
        }
        if (remaining % frameBytes != 0) {
            passThrough(inputBuffer, remaining)
            return
        }
        val activeProcessor = processor?.takeIf { config == currentConfig }
            ?: AudioNormalizationProcessor(
                currentConfig.copy(sampleRate = sampleRate, channels = channelCount),
            ).also {
                processor = it
                config = currentConfig
            }
        val sampleCount = remaining / bytesPerSample
        val samples = FloatArray(sampleCount)
        val copy = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            copy.asFloatBuffer().get(samples)
        } else {
            for (index in samples.indices) {
                samples[index] = copy.getShort() / 32_768f
            }
        }
        val processed = activeProcessor.process(samples)
        val output = replaceOutputBuffer(remaining)
        if (encoding == C.ENCODING_PCM_FLOAT) {
            processed.forEach { sample -> output.putFloat(sample.coerceIn(-1f, 1f)) }
        } else {
            processed.forEach { sample ->
                val pcm = (sample.coerceIn(-1f, 1f) * 32_767f).roundToInt().coerceIn(-32_768, 32_767)
                output.putShort(pcm.toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    override fun onFlush() {
        processor?.reset()
        processor = null
        config = null
    }

    override fun onReset() {
        processor?.reset()
        processor = null
        config = null
    }

    private fun passThrough(inputBuffer: ByteBuffer, remaining: Int) {
        val output = replaceOutputBuffer(remaining)
        output.put(inputBuffer)
        output.flip()
    }
}
