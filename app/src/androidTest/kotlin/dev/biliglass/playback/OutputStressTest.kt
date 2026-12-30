package dev.biliglass.playback

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import org.junit.Rule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.biliglass.playback.media3.Media3PlaybackEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P04 device probe: repeated session open/release and surface handoff. Compiles without a
 * device; execution and frame occupancy evidence remain pending hardware.
 */
@RunWith(AndroidJUnit4::class)
class OutputStressTest {
    // Android 15 only grants audio focus to foreground apps or a media foreground service.
    @get:Rule val activity = ActivityScenarioRule(ComponentActivity::class.java)

    private fun progressivePlayable(): Playable {
        val video = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.LocalFile,
            codec = MediaCodec.Avc,
            mimeType = "video/mp4",
            urls = listOf("asset:///playback/progressive/sample_progressive_avc.mp4"),
            qualityId = 80,
            muxedAudio = true,
        )
        return Playable(
            contentId = "p04-stress",
            cid = 1L,
            sourceKind = MediaSourceKind.LocalFile,
            tracks = listOf(video),
            timeBase = MediaTimeBase(durationMs = 6_000L),
        )
    }

    @Test
    fun mediaControlsMoveToTheNewPlayerAndIgnoreLateDisposal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)
        fun controls() = manager.activeNotifications.filter {
            it.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        }
        suspend fun awaitTitle(title: String): MediaController = withTimeout(8000L) {
            var current: MediaController? = null
            while (current == null) {
                delay(80)
                val notification = controls().singleOrNull()?.notification ?: continue
                @Suppress("DEPRECATION")
                val token = notification.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                    ?: continue
                val controller = MediaController(context, token)
                if (controller.metadata?.description?.title?.toString() == title) current = controller
            }
            current
        }
        val first = Media3PlaybackEngine(context)
        val second = Media3PlaybackEngine(context)
        try {
            suspend fun start(engine: Media3PlaybackEngine, title: String) {
                engine.setVideoMetadata(title, "作者")
                engine.setLocalMediaControls(true)
                assertNull(engine.open(progressivePlayable()))
                assertNull(engine.prepare())
                assertNull(engine.play())
            }
            start(first, "第一条")
            awaitTitle("第一条")
            start(second, "第二条")
            first.setLocalMediaControls(false)
            val current = awaitTitle("第二条")
            withContext(Dispatchers.Main) {
                assertTrue(!first.playWhenReady && second.playWhenReady)
            }
            current.transportControls.pause()
            withTimeout(3000L) {
                while (withContext(Dispatchers.Main) { second.playWhenReady }) delay(50)
            }
            current.transportControls.play()
            withTimeout(3000L) {
                while (!withContext(Dispatchers.Main) { second.playWhenReady }) delay(50)
            }
        } finally {
            first.release()
            second.release()
        }
        withTimeout(3000L) { while (controls().isNotEmpty()) delay(50) }
    }

    @Test
    fun explicitBackgroundPlaybackReplacesPlaceholderWithMediaControls() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)
        PlaybackService.start(context, progressivePlayable(), title = "后台测试")
        try {
            withTimeout(8000L) {
                while (true) {
                    delay(100)
                    val entry = manager.activeNotifications.singleOrNull {
                        it.notification.channelId == dev.biliglass.platform.android.NotificationChannels.PLAYBACK_CHANNEL_ID
                    } ?: continue
                    val extras = entry.notification.extras
                    if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION) &&
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "后台测试"
                    ) break
                }
            }
        } finally {
            PlaybackService.stop(context)
        }
        withTimeout(5000L) { while (PlaybackService.isRunning()) delay(50) }
    }

    @Test
    fun repeatedOpenPrepareReleaseKeepsSingleSession() = runBlocking {
        repeat(8) { iteration ->
            val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext())
            assertNull("open failed at $iteration", engine.open(progressivePlayable()))
            assertNull("prepare failed at $iteration", engine.prepare())
            engine.release()
            assertTrue("not released at $iteration", engine.currentSnapshot().isReleased)
            assertEquals(PlaybackState.Released, engine.currentSnapshot().state)
        }
    }

    @Test
    fun surfaceHandoffClearsPreviousAttachmentBeforeRelease() = runBlocking {
        val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext())
        val view = SurfaceView(ApplicationProvider.getApplicationContext())
        engine.attachVideoSurfaceView(view)
        assertNull(engine.open(progressivePlayable()))
        assertNull(engine.prepare())
        engine.attachVideoSurfaceView(null)
        engine.release()
        assertTrue(engine.currentSnapshot().isReleased)
    }
}
