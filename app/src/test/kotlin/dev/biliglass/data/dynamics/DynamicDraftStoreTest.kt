package dev.biliglass.data.dynamics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DynamicDraftStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun separateKeysPersistImagesVoteReserveAndDeleteWhenCleared(): Unit = runBlocking {
        val store = DynDraftStore(File(temporaryFolder.root, "drafts.json"))
        val create = DynamicDraft(
            text = "正文",
            title = "标题",
            images = listOf(DraftImage("https://i0.hdslb.com/a.jpg", 10, 20, 1.5)),
            topicId = 9,
            topicName = "话题",
            voteEnabled = true,
            voteTitle = "投票",
            voteDescription = "说明",
            voteOptions = listOf("A", "B"),
            voteMultiSelect = true,
            voteAnonymous = true,
            voteId = 44,
            reserveEnabled = true,
            reserveTitle = "预约",
            reserveId = 55,
            updatedAt = 100L,
        )
        store.save("1:create", create)
        store.save("1:edit:dyn-9", DynamicDraft(text = "编辑", originalDynamicId = "dyn-9", updatedAt = 101L))
        assertEquals(create, store.load("1:create"))
        assertEquals("dyn-9", store.load("1:edit:dyn-9")?.originalDynamicId)
        assertNull(store.load("2:create"))

        store.save("1:create", DynamicDraft())
        assertNull(store.load("1:create"))
        store.delete("1:edit:dyn-9")
        assertNull(store.load("1:edit:dyn-9"))
    }
}
