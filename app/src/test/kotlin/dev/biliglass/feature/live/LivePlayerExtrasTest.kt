package dev.biliglass.feature.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivePlayerExtrasTest {
    @Test
    fun keyboardKeysMapToExpectedLiveActions() {
        val expected = mapOf(
            LivePlayerKey.Space to LivePlayerShortcut.PlayPause,
            LivePlayerKey.K to LivePlayerShortcut.PlayPause,
            LivePlayerKey.MediaPlayPause to LivePlayerShortcut.PlayPause,
            LivePlayerKey.Up to LivePlayerShortcut.VolumeUp,
            LivePlayerKey.Down to LivePlayerShortcut.VolumeDown,
            LivePlayerKey.F to LivePlayerShortcut.Fullscreen,
            LivePlayerKey.D to LivePlayerShortcut.Danmaku,
            LivePlayerKey.M to LivePlayerShortcut.Mute,
            LivePlayerKey.L to LivePlayerShortcut.Lock,
            LivePlayerKey.Q to LivePlayerShortcut.Refresh,
            LivePlayerKey.R to LivePlayerShortcut.Refresh,
            LivePlayerKey.T to LivePlayerShortcut.Timer,
            LivePlayerKey.Escape to LivePlayerShortcut.Exit,
        )

        expected.forEach { (key, shortcut) ->
            assertEquals(shortcut, livePlayerShortcut(key))
        }
        assertEquals(LivePlayerShortcut.entries.size, livePlayerShortcutHintItems().size)
        assertTrue(livePlayerShortcutHintItems().any { it.keys.contains("空格") && it.action.contains("暂停") })
        assertTrue(livePlayerShortcutHintItems().any { it.keys == "T" && it.action.contains("定时") })
    }

    @Test
    fun sleepTimerDeadlineSupportsPresetsAndClampsOversizedInput() {
        assertEquals(1_000L + 15 * 60_000L, nextLiveSleepTimerDeadline(1_000L, 15))
        assertNull(nextLiveSleepTimerDeadline(1_000L, 0))
        assertNull(nextLiveSleepTimerDeadline(1_000L, -5))
        assertEquals(
            1_000L + 1439 * 60_000L,
            nextLiveSleepTimerDeadline(1_000L, 10_000),
        )
    }

    @Test
    fun sleepTimerRemainingRoundsUpUntilTheDeadlineAndThenStopsAtZero() {
        val deadline = 10_000L
        assertEquals(9L, liveSleepTimerRemainingSeconds(deadline, 1_000L))
        assertEquals(10L, liveSleepTimerRemainingSeconds(deadline, 999L))
        assertEquals(1L, liveSleepTimerRemainingSeconds(deadline, 9_001L))
        assertEquals(0L, liveSleepTimerRemainingSeconds(deadline, 10_000L))
        assertEquals(0L, liveSleepTimerRemainingSeconds(deadline, 20_000L))
        assertEquals(0L, liveSleepTimerRemainingSeconds(null, 10_000L))
        assertEquals(0L, liveSleepTimerRemainingSeconds(0L, 10_000L))
    }

    @Test
    fun sleepTimerFormattingHandlesMinutesHoursAndOptions() {
        assertEquals("00:00", formatLiveSleepTimerRemaining(-5))
        assertEquals("00:59", formatLiveSleepTimerRemaining(59))
        assertEquals("59:59", formatLiveSleepTimerRemaining(3_599))
        assertEquals("01:00:00", formatLiveSleepTimerRemaining(3_600))
        assertEquals("23:59:59", formatLiveSleepTimerRemaining(86_399))
        assertEquals("关闭", formatLiveSleepTimerOption(0))
        assertEquals("45 分钟", formatLiveSleepTimerOption(45))
        assertEquals("1 小时", formatLiveSleepTimerOption(60))
        assertEquals("1 小时 30 分钟", formatLiveSleepTimerOption(90))
    }

    @Test
    fun customSleepTimerSelectionSplitsAndStepsWithinBounds() {
        val selection = splitLiveSleepTimerSelection(90)
        assertEquals(1, selection.hours)
        assertEquals(30, selection.minutes)
        assertEquals(90, selection.totalMinutes)
        assertEquals(LiveSleepTimerSelection(23, 59), splitLiveSleepTimerSelection(10_000))
        assertEquals(0, splitLiveSleepTimerSelection(-10).totalMinutes)
        assertEquals(23, stepLiveSleepTimerHours(23, 1))
        assertEquals(0, stepLiveSleepTimerHours(0, -1))
        assertEquals(59, stepLiveSleepTimerMinutes(59, 1))
        assertEquals(0, stepLiveSleepTimerMinutes(0, -1))
    }

    @Test
    fun keyboardVolumeTargetStepsTenPercentAndClampsAtBounds() {
        assertEquals(6, liveKeyboardVolumeTarget(current = 5, maximum = 10, increase = true))
        assertEquals(4, liveKeyboardVolumeTarget(current = 5, maximum = 10, increase = false))
        assertEquals(10, liveKeyboardVolumeTarget(current = 10, maximum = 10, increase = true))
        assertEquals(0, liveKeyboardVolumeTarget(current = 0, maximum = 10, increase = false))
        assertEquals(0, liveKeyboardVolumeTarget(current = 5, maximum = 0, increase = true))
        assertEquals(50, liveKeyboardVolumePercent(5, 10))
        assertEquals(0, liveKeyboardVolumePercent(1, 0))
    }
}
