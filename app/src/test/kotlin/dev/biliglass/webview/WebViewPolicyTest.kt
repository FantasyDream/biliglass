package dev.biliglass.webview

import dev.biliglass.feature.shell.WebViewCookieSync
import dev.biliglass.feature.shell.WebViewPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewPolicyTest {
    @Test
    fun onlyBilibiliAndShortLinkHostsStayInsideWebView() {
        assertTrue(WebViewPolicy.isControlledHost("www.bilibili.com"))
        assertTrue(WebViewPolicy.isControlledHost("space.bilibili.com"))
        assertTrue(WebViewPolicy.isControlledHost("b23.tv"))
        assertTrue(WebViewPolicy.isControlledHost("WWW.BILIBILI.COM."))
        assertFalse(WebViewPolicy.isControlledHost("bilibili.com.evil.example"))
        assertFalse(WebViewPolicy.isControlledHost("evil-bilibili.com"))
        assertFalse(WebViewPolicy.isControlledHost(null))

        assertEquals(
            WebViewPolicy.NavigationDecision.LoadInWebView,
            WebViewPolicy.decide("https://www.bilibili.com/video/BV1xx411c7mD?p=1"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.LoadInWebView,
            WebViewPolicy.decide("https://b23.tv/abc"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.OpenExternal,
            WebViewPolicy.decide("https://example.com/path?token=secret"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.OpenExternal,
            WebViewPolicy.decide("bilibili://video/123"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.OpenExternal,
            WebViewPolicy.decide("mailto:test@example.com"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.BlockUnsupported,
            WebViewPolicy.decide("javascript:alert(1)"),
        )
        assertEquals(
            WebViewPolicy.NavigationDecision.BlockUnsupported,
            WebViewPolicy.decide(""),
        )
    }

    @Test
    fun initialUrlNormalizationAndDisplayNeverExposeQuery() {
        assertEquals(
            "https://www.bilibili.com/video/BV1",
            WebViewPolicy.normalizeInitialUrl("www.bilibili.com/video/BV1"),
        )
        assertEquals("about:blank", WebViewPolicy.normalizeInitialUrl(" about:blank "))
        assertEquals("bilibili.com", WebViewPolicy.displayHost("https://www.bilibili.com/video/BV1?SESSDATA=secret"))
        assertFalse(WebViewPolicy.displayHost("https://www.bilibili.com/video/BV1?SESSDATA=secret").contains("secret"))
        assertEquals("网页", WebViewPolicy.displayHost("not a url"))
        assertNull(WebViewPolicy.safeExternalUrl("javascript:alert(1)"))
        assertEquals("mailto:test@example.com", WebViewPolicy.safeExternalUrl("mailto:test@example.com"))
    }

    @Test
    fun downloadNamesAndErrorMessagesAreSafeAndReadable() {
        assertEquals(
            "a b.mp4",
            WebViewPolicy.safeDownloadFileName(
                "https://www.bilibili.com/video/BV1?x=1",
                "attachment; filename=\"a b.mp4\"",
                "video/mp4",
            ),
        )
        assertFalse(WebViewPolicy.safeDownloadFileName("https://x.test/a/../../b?.exe", null, null).contains(".."))
        assertTrue(WebViewPolicy.safeDownloadFileName("https://x.test/a", null, "application/pdf").endsWith(".pdf"))
        assertTrue(WebViewPolicy.readableWebError(-2).contains("解析"))
        assertTrue(WebViewPolicy.readableWebError(-8).contains("超时"))
    }

    @Test
    fun cookieIdentityChangesOnAccountAndEpochSwitch() {
        val first = WebViewCookieSync.identity(1001, 1)
        val second = WebViewCookieSync.identity(1001, 2)
        val other = WebViewCookieSync.identity(2002, 2)
        val anonymous = WebViewCookieSync.identity(null, 3)
        assertTrue(setOf(first, second, other, anonymous).size == 4)
        assertTrue(anonymous.startsWith("anonymous:"))
        assertEquals(listOf("bilibili.com", "b23.tv"), WebViewPolicy.cookieDomains)
    }
}
