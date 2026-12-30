package dev.biliglass.data.playback

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.UUID

class PlaybackLastPageStoreTest {
    private fun tempFile(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "biliglass-last-page-${UUID.randomUUID()}")
        dir.mkdirs()
        return File(dir, "last_pages.json")
    }

    @Test
    fun remembersLastPagePerOwnerAndContentAndSurvivesReload() = runTest {
        val file = tempFile()
        try {
            val store = PlaybackLastPageStore(file)
            store.load()
            store.remember("user:1", "BV1A", cid = 2002L, page = 2)
            store.remember("user:2", "BV1A", cid = 3003L, page = 3)
            store.remember("user:1", "BV1B", cid = 4004L, page = 4)

            assertEquals(LastPlayPage(2002L, 2), store.last("user:1", "BV1A"))
            assertEquals(LastPlayPage(3003L, 3), store.last("user:2", "BV1A"))
            assertEquals(LastPlayPage(4004L, 4), store.last("user:1", "BV1B"))
            assertNull(store.last("user:3", "BV1A"))

            val reloaded = PlaybackLastPageStore(file)
            reloaded.load()
            assertEquals(LastPlayPage(2002L, 2), reloaded.last("user:1", "BV1A"))
            assertEquals(LastPlayPage(3003L, 3), reloaded.last("user:2", "BV1A"))
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidEntriesAndPersistsImmediateUpdates() = runTest {
        val file = tempFile()
        try {
            val store = PlaybackLastPageStore(file)
            assertNull(store.rememberImmediately("user:1", "BV1A", cid = 0L, page = 1))
            assertNull(store.rememberImmediately(" ", " ", cid = 10L, page = 1))
            assertNull(store.rememberImmediately("user:1", "BV1A", cid = 10L, page = 0))
            assertEquals(LastPlayPage(5005L, 5), store.rememberImmediately("user:1", "BV1A", 5005L, 5))

            val reloaded = PlaybackLastPageStore(file)
            reloaded.load()
            assertEquals(LastPlayPage(5005L, 5), reloaded.last("user:1", "BV1A"))
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun resolverPrefersExplicitSelectionAndRestoresOnlyMatchingStoredCid() {
        val pages = listOf(101L, 202L, 303L)
        assertEquals(2, LastPlayPageResolver.resolvePageIndex(pages, explicitCid = 303L))
        assertEquals(
            1,
            LastPlayPageResolver.resolvePageIndex(pages, explicitCid = null, explicitPage = 2, storedCid = 303L),
        )
        assertEquals(
            2,
            LastPlayPageResolver.resolvePageIndex(pages, explicitCid = null, explicitPage = 1, storedCid = 303L),
        )
        assertEquals(0, LastPlayPageResolver.resolvePageIndex(pages, storedCid = 999L))
        assertEquals(
            1,
            LastPlayPageResolver.resolvePageIndex(pages, explicitCid = 999L, explicitPage = 2, storedCid = 303L),
        )
        assertEquals(0, LastPlayPageResolver.resolvePageIndex(emptyList(), storedCid = 303L))
    }
}
