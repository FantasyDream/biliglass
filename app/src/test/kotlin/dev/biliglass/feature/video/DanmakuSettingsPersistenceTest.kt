package dev.biliglass.feature.video

import dev.biliglass.data.danmaku.DanmakuBlockSyncQueue
import dev.biliglass.data.danmaku.DanmakuSettings
import dev.biliglass.data.danmaku.DanmakuSettingsStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DanmakuSettingsPersistenceTest {
    @Test
    fun portraitAndFullscreenLayoutsStayIndependent() {
        val settings = DanmakuSettings()
        val changed = settings.copy(portrait = settings.portrait.copy(density = 0.5f)).sanitized()
        assertNotEquals(changed.portrait.density, changed.fullscreen.density)
        assertEquals(1.15f, changed.layout(fullscreen = true).density)
        assertEquals(0.5f, changed.layout(fullscreen = false).density)
    }

    @Test
    fun settingsPersistAndOfflineSyncQueueRecordsRuleChanges() = runTest {
        val directory = File.createTempFile("biliglass-danmaku-", "").also {
            it.delete()
            it.mkdirs()
        }
        val settingsFile = File(directory, "danmaku-settings.json")
        val syncFile = File(settingsFile.parentFile, "danmaku-block-sync.json")
        try {
            val store = DanmakuSettingsStore(settingsFile)
            store.load()
            store.update { it.copy(filters = it.filters.copy(syncBlocking = true)) }
            assertTrue(store.addKeyword("剧透"))
            assertTrue(store.addRegex("^广告\\d+$"))
            store.blockUserHash("up-hash")

            val queue = DanmakuBlockSyncQueue(syncFile)
            val operations = queue.load()
            assertEquals(3, operations.size)
            assertTrue(operations.any { it.kind == "keyword" && it.value == "剧透" && it.add })
            assertTrue(operations.any { it.kind == "regex" && it.value == "^广告\\d+$" && it.add })
            assertTrue(operations.any { it.kind == "user" && it.value == "up-hash" && it.add })

            store.removeKeyword("剧透")
            val afterRemove = queue.load()
            assertTrue(afterRemove.any { it.kind == "keyword" && it.value == "剧透" && !it.add })

            val restored = DanmakuSettingsStore(settingsFile).load()
            assertTrue(restored.filters.syncBlocking)
            assertTrue("^广告\\d+$" in restored.filters.regexRules)
            assertTrue("up-hash" in restored.filters.blockedUserHashes)
        } finally {
            directory.deleteRecursively()
        }
    }
}
