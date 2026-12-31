package dev.biliglass.platform.android

import android.app.Activity
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SystemShareTest {
    @Test
    fun videoLinkPrefersBvidAndFallsBackToAid() {
        assertEquals(
            "https://www.bilibili.com/video/BV1test",
            SystemShare.videoLink(aid = 100L, bvid = "  BV1test  "),
        )
        assertEquals(
            "https://www.bilibili.com/video/av100",
            SystemShare.videoLink(aid = 100L, bvid = " "),
        )
        assertEquals("", SystemShare.videoLink(aid = 0L, bvid = null))
        assertEquals("", SystemShare.videoLink(aid = null, bvid = ""))
    }

    @Test
    @Suppress("DEPRECATION")
    fun chooserUsesSendTextPayload() {
        val link = "https://www.bilibili.com/video/BV1test"
        val chooser = SystemShare.chooserIntent(link)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals(SystemShare.VIDEO_CHOOSER_TITLE, chooser.getStringExtra(Intent.EXTRA_TITLE))
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(send)
        assertEquals(Intent.ACTION_SEND, send?.action)
        assertEquals("text/plain", send?.type)
        assertEquals(link, send?.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun launchStartsSystemChooserAndRejectsBlankText() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val link = "https://www.bilibili.com/video/BV1test"
        assertTrue(SystemShare.launch(activity, link))
        val started = requireNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        assertEquals(SystemShare.VIDEO_CHOOSER_TITLE, started.getStringExtra(Intent.EXTRA_TITLE))
        assertFalse(SystemShare.launch(activity, "  "))
        assertNull(shadowOf(activity).nextStartedActivity)
    }
}
