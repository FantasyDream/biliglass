package dev.biliglass.playback

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.biliglass.playback.PlaybackEvidenceProbe
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P01 evidence test in the app's debug variant: validates the fixture manifest, codec matrix,
 * asset hashes and sample loading results, writing a device report for A11/P04 reuse.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackEvidenceTest {
    @Test
    fun sampleManifestMetadataAndLoadResults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = PlaybackEvidenceProbe.run(context)
        assertTrue(
            "P01 playback evidence failed: ${result.report.optJSONArray("failures")}",
            result.passed,
        )
    }
}
