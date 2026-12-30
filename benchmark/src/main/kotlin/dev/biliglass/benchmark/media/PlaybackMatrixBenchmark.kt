package dev.biliglass.benchmark.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.biliglass.playback.PlaybackEvidenceProbe
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P01 playback matrix evidence on device: locked manifest version, ABI/refresh rate, codec
 * decoder support, asset hashes and actual MediaExtractor/manifest loading results. The same
 * probe also records the device report for P04/A11/S4 reuse.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackMatrixBenchmark {
    @Test
    fun collectSampleMatrixOnDevice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.context
        val result = PlaybackEvidenceProbe.run(context)
        assertTrue(
            "P01 sample matrix failed: ${result.report.optJSONArray("failures")}",
            result.passed,
        )
    }
}
