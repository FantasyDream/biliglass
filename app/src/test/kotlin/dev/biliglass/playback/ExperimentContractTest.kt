package dev.biliglass.playback

import dev.biliglass.playback.effects.EffectCapabilityProbe
import dev.biliglass.playback.experiment.OutputStressGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentContractTest {
    @Test
    fun staleAndReleasedCallbacksAreRejected() {
        assertTrue(OutputStressGate.acceptsCallback(expectedGeneration = 2, currentGeneration = 2, released = false))
        assertFalse(OutputStressGate.acceptsCallback(expectedGeneration = 1, currentGeneration = 2, released = false))
        assertFalse(OutputStressGate.acceptsCallback(expectedGeneration = 2, currentGeneration = 2, released = true))
        assertFalse(OutputStressGate.canOpenAnother(activeSessions = 1))
        assertTrue(OutputStressGate.canOpenAnother(activeSessions = 0))
    }

    @Test
    fun enhancementProbeAlwaysExplainsUnsupportedCapabilities() {
        val oldDevice = EffectCapabilityProbe.probe(
            sdkInt = 28,
            isLowRamDevice = true,
            displaySupportsHdr10 = false,
            hasVulkan = false,
        )
        assertEquals(4, oldDevice.size)
        assertTrue(oldDevice.all { it.supported || !it.degradedReason.isNullOrBlank() })
        assertFalse(oldDevice.first { it.id == "hdr10_passthrough" }.supported)
        val modern = EffectCapabilityProbe.probe(
            sdkInt = 35,
            isLowRamDevice = false,
            displaySupportsHdr10 = true,
            hasVulkan = true,
        )
        assertTrue(modern.first { it.id == "hdr10_passthrough" }.supported)
        assertFalse(modern.first { it.id == "frame_interpolation" }.supported)
        assertTrue(EffectCapabilityProbe.formatSummary(modern).contains("loudness_normalization=supported"))
    }

    @Test
    fun engineDecisionIsExplicitlyPendingDeviceMeasurements() {
        val decision = EngineDecisionRecord.current()
        assertEquals(PlaybackBackendChoice.Media3ExoPlayer, decision.backend)
        assertEquals(DecisionStatus.PendingDeviceMeasurements, decision.status)
        assertTrue(decision.notes.isNotEmpty())
    }
}
