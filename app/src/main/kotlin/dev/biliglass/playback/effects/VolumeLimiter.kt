package dev.biliglass.playback.effects

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

data class VolumeLimiterConfig(
    val sampleRate: Int = 48_000,
    val channels: Int = 2,
    val ceiling: Float = 0.95f,
    val attackMs: Float = 2f,
    val releaseMs: Float = 80f,
    val gain: Float = 1f,
)

/**
 * Frame-based peak limiter with attack/release smoothing and a hard ceiling guard. It deliberately
 * stays independent of ExoPlayer so the PCM behavior can be tested on the JVM.
 */
class VolumeLimiter(
    private val config: VolumeLimiterConfig = VolumeLimiterConfig(),
) {
    private var envelope: Float = 1f
    private val attackCoefficient = coefficient(config.attackMs)
    private val releaseCoefficient = coefficient(config.releaseMs)
    private val ceiling = config.ceiling.coerceIn(0.01f, 1f)
    private val gain = config.gain.takeIf { it.isFinite() }?.coerceIn(0f, 8f) ?: 1f
    private val channels = config.channels.coerceAtLeast(1)
    private var clippedSamples: Int = 0

    val clippedSampleCount: Int get() = clippedSamples

    fun reset() {
        envelope = 1f
        clippedSamples = 0
    }

    fun process(input: FloatArray): FloatArray = FloatArray(input.size).also { output ->
        processInto(input, output, input.size)
    }

    fun processInto(input: FloatArray, output: FloatArray, length: Int = minOf(input.size, output.size)): Int {
        var index = 0
        while (index + channels <= length) {
            var peak = 0f
            for (channel in 0 until channels) {
                peak = max(peak, abs(input[index + channel]))
            }
            val multipliedPeak = peak * abs(gain)
            val desired = if (multipliedPeak > ceiling && multipliedPeak > 0f) {
                (ceiling / multipliedPeak).coerceIn(0f, 1f)
            } else {
                1f
            }
            val coefficient = if (desired < envelope) attackCoefficient else releaseCoefficient
            envelope = desired + (envelope - desired) * coefficient
            val effectiveGain = gain * envelope
            for (channel in 0 until channels) {
                val raw = input[index + channel] * effectiveGain
                val limited = raw.coerceIn(-ceiling, ceiling)
                if (limited != raw) clippedSamples++
                output[index + channel] = limited
            }
            index += channels
        }
        while (index < length) {
            output[index] = 0f
            index++
        }
        return length
    }

    private fun coefficient(milliseconds: Float): Float {
        if (milliseconds <= 0f) return 0f
        val frames = (config.sampleRate * milliseconds / 1000f).coerceAtLeast(1f)
        return exp((-1f / frames).toDouble()).toFloat().coerceIn(0f, 0.9999f)
    }
}
