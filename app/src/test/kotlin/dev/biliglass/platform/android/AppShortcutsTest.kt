package dev.biliglass.platform.android

import dev.biliglass.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppShortcutsTest {
    @Test
    fun targetsUseUniqueIdsAndExpectedDeepLinks() {
        assertEquals(3, AppShortcutTarget.entries.size)
        assertEquals(3, AppShortcutTarget.entries.map { it.id }.distinct().size)
        assertEquals("bilibili://search", AppShortcutTarget.Search.deepLink)
        assertEquals("bilibili://history", AppShortcutTarget.History.deepLink)
        assertEquals("bilibili://favorites", AppShortcutTarget.Favorites.deepLink)
        assertTrue(AppShortcuts.messageFor(PinShortcutResult.Requested, AppShortcutTarget.Search).contains("已请求"))
        assertTrue(AppShortcuts.messageFor(PinShortcutResult.Unsupported, AppShortcutTarget.Search).contains("不支持"))
    }

    @Test
    fun shortcutIntentTargetsMainActivityWithDeepLink() {
        val context = RuntimeEnvironment.getApplication()
        val intent = AppShortcuts.shortcutIntent(context, AppShortcutTarget.History)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(context.packageName, intent.component?.packageName)
        assertEquals("bilibili://history", intent.dataString)
    }
}
