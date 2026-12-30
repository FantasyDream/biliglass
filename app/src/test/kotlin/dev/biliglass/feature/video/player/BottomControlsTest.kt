package dev.biliglass.feature.video.player

import android.content.pm.ActivityInfo
import org.junit.Assert.*
import org.junit.Test

class BottomControlsTest {
    @Test fun orderSurvivesUnknownAndDuplicateItems() {
        val items = bottomControls(listOf("Speed", "unknown", "Speed", "Time"), true)
        assertEquals(listOf(BottomControl.Speed, BottomControl.Time), items)
        assertEquals(bottomControls(emptyList(), false), bottomControls(listOf("unknown"), false))
        assertTrue(BottomControl.Fit in bottomControls(emptyList(), true))
    }

    @Test fun orientationPolicyMatchesVideoAndScreen() {
        fun resolve(mode: String, wide: Boolean = true, width: Int = 1800) =
            fullscreenOrientation(mode, wide, width, 1000)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, resolve("auto", false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, resolve("horizontal", false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, resolve("vertical"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, resolve("none"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR, resolve("gravity"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, resolve("ratio", width = 1199))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, resolve("ratio", width = 1200))
    }
}
