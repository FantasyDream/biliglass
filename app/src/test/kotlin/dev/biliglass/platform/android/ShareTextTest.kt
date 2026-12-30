package dev.biliglass.platform.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareTextTest {
    @Test
    fun extractsFirstLinkAndTrimsTrailingPunctuation() {
        assertEquals(
            "https://www.bilibili.com/video/BV1xx411c7mD?p=2",
            ShareText.extractLink("【标题】 https://www.bilibili.com/video/BV1xx411c7mD?p=2。 快来看"),
        )
        assertEquals(
            "bilibili://video/av170001",
            ShareText.extractLink("bilibili://video/av170001"),
        )
        assertNull(ShareText.extractLink("没有链接的纯文本"))
        assertNull(ShareText.extractLink(null))
    }
}
