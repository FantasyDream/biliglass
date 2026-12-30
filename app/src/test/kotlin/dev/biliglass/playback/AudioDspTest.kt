package dev.biliglass.playback

import dev.biliglass.playback.effects.AudioNormalizationProcessor
import dev.biliglass.playback.effects.EffectCapability
import dev.biliglass.playback.effects.NormalizationConfig
import dev.biliglass.playback.effects.NormalizationMode
import dev.biliglass.playback.effects.SuperResolutionController
import dev.biliglass.playback.effects.SuperResolutionDecision
import dev.biliglass.playback.effects.VolumeLimiter
import dev.biliglass.playback.effects.VolumeLimiterConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDspTest {
    private fun sine(amplitude: Float, frames: Int = 4_800, sampleRate: Int = 48_000): FloatArray =
        FloatArray(frames * 2) { index ->
            val frame = index / 2
            amplitude * sin(2.0 * PI * 440.0 * frame / sampleRate).toFloat()
        }

    @Test
    fun limiterCapsBoostedSignalAtCeilingAndIsNotSilent() {
        val input = sine(0.9f)
        val limiter = VolumeLimiter(VolumeLimiterConfig(sampleRate = 48_000, channels = 2, ceiling = 0.95f, gain = 2.5f))
        val output = limiter.process(input)
        assertEquals(input.size, output.size)
        assertTrue(output.maxOf { abs(it) } <= 0.9501f)
        assertTrue(output.maxOf { abs(it) } > 0.8f)
        assertTrue(limiter.clippedSampleCount > 0)
        val saturated = sine(1.2f)
        assertEquals(
            0.95f,
            VolumeLimiter(VolumeLimiterConfig(ceiling = 0.95f, gain = 1f)).process(saturated).maxOf { abs(it) },
            0.001f,
        )
    }

    @Test
    fun volumeBoostAboveUnityIsLimitedSeparatelyFromNormalization() {
        val input = sine(0.8f)
        val processor = AudioNormalizationProcessor(
            NormalizationConfig(
                mode = NormalizationMode.Off,
                volumeBoost = 2f,
                ceilingDbfs = -1.5f,
            ),
        )
        val output = processor.process(input)
        assertTrue(processor.peak(output) <= 0.842f)
        assertTrue(processor.peak(output) > 0.75f)
    }

    @Test
    fun normalizationRaisesQuietRmsWithoutClipping() {
        val input = sine(0.05f)
        val processor = AudioNormalizationProcessor(
            NormalizationConfig(
                mode = NormalizationMode.Loudness,
                targetRmsDbfs = -16f,
                ceilingDbfs = -1.5f,
                sampleRate = 48_000,
                channels = 2,
            ),
        )
        val output = processor.process(input)
        assertTrue(processor.measureRmsDbfs(output) > processor.measureRmsDbfs(input) + 6f)
        assertTrue(processor.peak(output) <= 0.841f)
        assertTrue(output.any { abs(it) > 0.01f })
    }

    @Test
    fun silentInputStaysSilentWhenNormalizationIsEnabled() {
        val processor = AudioNormalizationProcessor(NormalizationConfig(mode = NormalizationMode.Dynamic))
        val output = processor.process(FloatArray(128))
        assertTrue(output.all { it == 0f })
        assertEquals(0, processor.process(FloatArray(0)).size)
    }

    @Test
    fun superResolutionNeverFakesEffectWhenCapabilityIsMissing() {
        val controller = SuperResolutionController(
            capabilities = listOf(
                EffectCapability("super_resolution", "超分辨率", supported = false, degradedReason = "设备缺少硬件超分"),
            ),
        )
        val decision = controller.request(true)
        assertFalse(decision.active)
        assertFalse(decision.supported)
        assertNotNull(decision.degradedReason)
        assertEquals("设备缺少硬件超分", decision.degradedReason)
        val supported = SuperResolutionController(
            listOf(EffectCapability("super_resolution", "超分辨率", supported = true, degradedReason = null)),
        ).request(true)
        assertEquals(SuperResolutionDecision(true, true, null, supported.capability), supported)
    }
}
