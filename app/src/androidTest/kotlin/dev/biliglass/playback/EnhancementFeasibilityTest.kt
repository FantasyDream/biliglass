package dev.biliglass.playback

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.biliglass.playback.effects.EffectCapabilityProbe
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** P05 device capability feasibility probe; reports degraded reasons without pretending to enable. */
@RunWith(AndroidJUnit4::class)
class EnhancementFeasibilityTest {
    @Test
    fun probeReportsExplicitDegradedReasons() {
        val capabilities = EffectCapabilityProbe.probe(
            sdkInt = Build.VERSION.SDK_INT,
            isLowRamDevice = false,
            displaySupportsHdr10 = true,
            hasVulkan = false,
        )
        val summary = EffectCapabilityProbe.formatSummary(capabilities)
        assertTrue(summary.contains("super_resolution=degraded"))
        assertTrue(capabilities.all { it.supported || !it.degradedReason.isNullOrBlank() })
    }
}
