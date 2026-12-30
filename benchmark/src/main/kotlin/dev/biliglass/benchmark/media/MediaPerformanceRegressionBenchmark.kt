package dev.biliglass.benchmark.media

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P06 performance regression harness. Requires a connected device with the fixture benchmark
 * app installed; results are the input to [dev.biliglass.playback.EngineDecisionRecord].
 */
@RunWith(AndroidJUnit4::class)
class MediaPerformanceRegressionBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartupAndFeedFrameTiming() = benchmarkRule.measureRepeated(
        packageName = "dev.biliglass.bp",
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        startActivityAndWait()
        device.waitForIdle()
    }
}
