package dev.biliglass.data.message

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MessageLocalStoresTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun sessionPrefsArePerAccountAndSurviveReload(): Unit = runBlocking {
        val file = File(temporaryFolder.root, "session_prefs.json")
        val store = MessageSessionPrefsStore(file)
        store.save(1001L, MessageSessionLocalPrefs(foldedIds = setOf(1L, 2L), blockedIds = setOf(3L)))
        val reloaded = MessageSessionPrefsStore(file)
        val prefs = reloaded.load(1001L)
        assertEquals(setOf(1L, 2L), prefs.foldedIds)
        assertEquals(setOf(3L), prefs.blockedIds)
        assertTrue(reloaded.load(2002L).foldedIds.isEmpty())
    }

    @Test
    fun unreadCenterPublishesAndClearsByAccount() {
        MessageUnreadCenter.clear()
        MessageUnreadCenter.publish(1001L, 3L, MessageUnread(reply = 2, whispers = 1))
        assertEquals(3, MessageUnreadCenter.snapshot().total)
        MessageUnreadCenter.clear(2002L)
        assertEquals(3, MessageUnreadCenter.snapshot().total)
        MessageUnreadCenter.clear(1001L)
        assertEquals(0, MessageUnreadCenter.snapshot().total)
    }
}
