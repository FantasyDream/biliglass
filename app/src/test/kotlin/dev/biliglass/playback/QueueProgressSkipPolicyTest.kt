package dev.biliglass.playback

import dev.biliglass.data.playback.PlaybackProgressPolicy
import dev.biliglass.data.playback.PlaybackRepeatMode
import dev.biliglass.data.playback.SkipDecision
import dev.biliglass.data.playback.SkipPolicyController
import dev.biliglass.data.playback.SkipSegment
import dev.biliglass.data.playback.SkipSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QueueProgressSkipPolicyTest {
    private fun item(cid: Long) = PlaybackQueueItem(cid = cid, bvid = "BV$cid", title = "P$cid")

    @Test
    fun queueHonorsRepeatModeForAutoAndManualNavigation() {
        val state = PlaybackQueueState(
            items = listOf(item(1), item(2)),
            currentIndex = 1,
            repeatMode = PlaybackRepeatMode.Off,
        )
        assertEquals(QueueAdvance.Stop, PlaybackQueuePolicy.next(state, manual = true))
        assertEquals(QueueAdvance.Stop, PlaybackQueuePolicy.next(state, manual = false))
        val all = state.copy(repeatMode = PlaybackRepeatMode.All, currentIndex = 1)
        assertEquals(QueueAdvance.PlayItem(0, item(1)), PlaybackQueuePolicy.next(all, manual = true))
        assertEquals(QueueAdvance.PlayItem(0, item(1)), PlaybackQueuePolicy.previous(state))
        val one = state.copy(repeatMode = PlaybackRepeatMode.One)
        assertEquals(QueueAdvance.ReplayCurrent(item(2)), PlaybackQueuePolicy.next(one, manual = false))
    }

    @Test
    fun queueControllerPersistsIndexSpeedRepeatAndTimer() = runTest {
        val file = File.createTempFile("biliglass-queue-", ".json")
        try {
            val clock = 5_000L
            val controller = PlaybackQueueController(file, clock = { clock })
            controller.setItems(listOf(item(1), item(2)), currentIndex = 1)
            controller.setSpeed(1.5f)
            controller.setRepeatMode(PlaybackRepeatMode.All)
            controller.setSleepTimer(15)
            val restored = PlaybackQueueController(file, clock = { clock })
            val state = restored.load()
            assertEquals(1, state.currentIndex)
            assertEquals(1.5f, state.speed)
            assertEquals(PlaybackRepeatMode.All, state.repeatMode)
            assertEquals(15, state.timerMinutes ?: -1)
            assertEquals(clock + 15 * 60_000L, state.timerEndAtMillis)
            assertFalse(restored.timerExpired(clock + 15 * 60_000L - 1))
            assertTrue(restored.timerExpired(clock + 15 * 60_000L))
        } finally {
            file.delete()
        }
    }

    @Test
    fun progressPolicyResumesOnlyMeaningfulMidpointAndTreatsTailAsComplete() {
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(2_000L, 60_000L))
        assertEquals(10_000L, PlaybackProgressPolicy.resumePosition(10_000L, 60_000L))
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(58_000L, 60_000L))
        assertTrue(PlaybackProgressPolicy.isComplete(55_000L, 60_000L))
        assertFalse(PlaybackProgressPolicy.isComplete(20_000L, 60_000L))
        assertEquals(1L, PlaybackProgressPolicy.nextSessionOrder(0L, null))
        assertEquals(3L, PlaybackProgressPolicy.nextSessionOrder(0L, 2L))
        assertEquals(4L, PlaybackProgressPolicy.nextSessionOrder(3L, 2L))
        assertEquals(Long.MAX_VALUE, PlaybackProgressPolicy.nextSessionOrder(Long.MAX_VALUE, null))
    }

    @Test
    fun skipPolicySkipsAutoSegmentOnceAndManualSegmentCanRepromptAfterLeaving() {
        val segment = SkipSegment(10_000L, 20_000L, "sponsor", "uuid-1")
        val controller = SkipPolicyController()
        val settings = SkipSettings(autoSkip = true)
        val first = controller.evaluate(12_000L, listOf(segment), settings)
        assertEquals(SkipDecision.SkipTo(20_000L, segment, true), first)
        assertEquals(SkipDecision.None, controller.evaluate(12_000L, listOf(segment), settings))
        controller.evaluate(25_000L, listOf(segment), settings)
        assertEquals(SkipDecision.None, controller.evaluate(12_000L, listOf(segment), settings))

        val manual = SkipPolicyController()
        val prompt = manual.evaluate(12_000L, listOf(segment), settings.copy(autoSkip = false))
        assertEquals(SkipDecision.Prompt(segment), prompt)
        assertEquals(SkipDecision.None, manual.evaluate(13_000L, listOf(segment), settings.copy(autoSkip = false)))
        manual.evaluate(25_000L, listOf(segment), settings.copy(autoSkip = false))
        assertEquals(SkipDecision.Prompt(segment), manual.evaluate(12_000L, listOf(segment), settings.copy(autoSkip = false)))
    }
}
