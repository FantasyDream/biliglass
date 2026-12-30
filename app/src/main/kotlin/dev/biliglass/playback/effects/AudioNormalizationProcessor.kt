package dev.biliglass.playback.effects

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

enum class NormalizationMode {
    Off,
    Dynamic,
    Loudness,
    Custom,
}

data class NormalizationConfig(
    val mode: NormalizationMode = NormalizationMode.Off,
    val targetRmsDbfs: Float = -16f,
    val ceilingDbfs: Float = -1.5f,
    val customGain: Float = 1f,
    val sampleRate: Int = 48_000,
    val channels: Int = 2,
    val volumeBoost: Float = 1f,
)

/**
 * Pure PCM loudness gain + limiter wrapper. It implements the measurable DSP contract that an
 * Android audio effect chain can call after decoding, without requiring a device audio session.
 */
class AudioNormalizationProcessor(
    private val config: NormalizationConfig = NormalizationConfig(),
) {
    private val limiter = VolumeLimiter(
        VolumeLimiterConfig(
            sampleRate = config.sampleRate,
            channels = config.channels,
            ceiling = fromDbfs(config.ceilingDbfs),
            gain = 1f,
        ),
    )

    fun process(input: FloatArray): FloatArray {
        if (input.isEmpty()) return input.copyOf()
        val boost = config.volumeBoost.takeIf { it.isFinite() }?.coerceIn(0.1f, 3f) ?: 1f
        if (config.mode == NormalizationMode.Off && boost <= 1.0001f) return input.copyOf()
        val rms = rms(input)
        if (rms < 1e-6f) return FloatArray(input.size)
        val target = fromDbfs(config.targetRmsDbfs)
        val normalizationGain = when (config.mode) {
            NormalizationMode.Off -> 1f
            NormalizationMode.Dynamic -> (target / rms).coerceIn(0.25f, 2f)
            NormalizationMode.Loudness -> (target / rms).coerceIn(0.1f, 4f)
            NormalizationMode.Custom -> config.customGain.takeIf { it.isFinite() }?.coerceIn(0f, 4f) ?: 1f
        }
        val rawGain = normalizationGain * boost
        val boosted = FloatArray(input.size) { input[it] * rawGain }
        return limiter.process(boosted)
    }

    fun reset() {
        limiter.reset()
    }

    fun measureRmsDbfs(samples: FloatArray): Float {
        val level = rms(samples)
        return if (level <= 1e-7f) -120f else (20f * log10(level.toDouble())).toFloat()
    }

    fun peak(samples: FloatArray): Float = samples.maxOfOrNull { abs(it) } ?: 0f

    private fun rms(samples: FloatArray): Float {
        var sum = 0.0
        for (sample in samples) sum += sample.toDouble() * sample.toDouble()
        return sqrt(sum / samples.size.coerceAtLeast(1)).toFloat()
    }

    private fun fromDbfs(dbfs: Float): Float = 10f.pow(dbfs / 20f).coerceIn(0.01f, 1f)
}
