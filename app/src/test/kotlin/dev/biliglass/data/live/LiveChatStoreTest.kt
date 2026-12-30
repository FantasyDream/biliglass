package dev.biliglass.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveChatStoreTest {
    @Test
    fun filtersApplyImmediatelyAndPaidMessagesSurviveFlood() {
        val store = LiveChatStore(maxNormalMessages = 5, maxPaidMessages = 4)
        val gift = LiveEvent.Gift(
            id = "gift-1",
            uid = 9L,
            uname = "付费用户",
            face = null,
            giftName = "礼物",
            count = 1,
            price = 100,
            timestampSec = 1L,
        )
        store.add(gift, 1L)
        repeat(20) { index ->
            store.add(
                LiveEvent.Danmaku(
                    id = "dm-$index",
                    uid = index.toLong(),
                    uname = "u$index",
                    face = null,
                    text = if (index == 19) "包含屏蔽词" else "普通弹幕 $index",
                    timestampSec = index.toLong(),
                ),
                1L,
            )
        }
        val messages = store.visibleMessages.value
        assertTrue(messages.any { it.type == LiveMessageType.Gift && it.isPaid })
        assertEquals(6, store.rawCount)
        assertTrue(messages.any { it.text == "包含屏蔽词" })

        store.updateFilters { it.copy(keywords = setOf("屏蔽词")) }
        assertTrue(store.visibleMessages.value.none { it.text.contains("屏蔽词") })
        store.updateFilters { it.copy(keywords = emptySet()) }
        assertTrue(store.visibleMessages.value.any { it.text.contains("屏蔽词") })

        store.updateFilters { it.copy(blockedUids = setOf(9L), blockedTypes = setOf(LiveMessageType.Gift)) }
        assertTrue(store.visibleMessages.value.none { it.uid == 9L })
    }

    @Test
    fun superChatMergesHistoryAndRealtimeOnceAndPinsHighestActive() {
        var now = 100L
        val store = SuperChatStore(clockSec = { now }, maxItems = 20)
        val low = sc("low", price = 30, start = 90, end = 200)
        val high = sc("high", price = 100, start = 90, end = 150)
        val expired = sc("old", price = 500, start = 10, end = 50)

        assertEquals(2, store.addAll(listOf(low, high), SuperChatSource.History))
        assertEquals(0, store.addAll(listOf(low, high), SuperChatSource.History))
        assertEquals(2, store.items.value.size)
        // Realtime update for the same id replaces history rather than duplicating.
        assertTrue(store.add(low.copy(source = SuperChatSource.Realtime, price = 40)))
        assertEquals(2, store.items.value.size)
        assertEquals(SuperChatSource.Realtime, store.items.value.first { it.id == "low" }.source)
        assertEquals("high", store.pinned.value?.id)
        assertEquals(listOf("high", "low"), store.active.value.map { it.id })

        store.add(expired)
        assertEquals("high", store.pinned.value?.id)
        assertTrue(store.active.value.none { it.id == "old" })
        now = 160L
        assertTrue(store.expire(now) > 0)
        assertEquals("low", store.pinned.value?.id)
        store.delete(listOf("low"))
        assertEquals(null, store.pinned.value)

        val noMedal = LiveMedal(name = "过期勋章", level = 1, expiresAtSec = 120L)
        assertNotNull(noMedal)
        assertTrue(!noMedal.activeAt(121L))
        assertTrue(noMedal.activeAt(119L))
    }

    private fun sc(id: String, price: Int, start: Long, end: Long) = SuperChatMessage(
        id = id,
        roomId = 1L,
        uid = 10L,
        uname = "u",
        message = "msg-$id",
        price = price,
        startTimeSec = start,
        endTimeSec = end,
    )

    @Test
    fun medalChangeUpdatesBufferedMessagesAndExpiresVisually() {
        val store = LiveChatStore()
        store.add(
            LiveEvent.Danmaku(
                id = "dm-medal-1",
                uid = 42L,
                uname = "用户",
                face = null,
                text = "你好",
                timestampSec = 100L,
                medal = LiveMedal(name = "旧勋章", level = 1, expiresAtSec = 90L),
            ),
            1L,
        )
        val before = store.visibleMessages.value.single()
        assertEquals(null, before.visibleMedalAt(100L))

        val updated = LiveMedal(name = "新勋章", level = 8, expiresAtSec = 200L)
        store.updateMedal(42L, updated)
        val after = store.visibleMessages.value.single()
        assertEquals("新勋章", after.visibleMedalAt(100L)?.name)
        assertEquals(8, after.visibleMedalAt(100L)?.level)
        assertEquals(null, after.visibleMedalAt(200L))
    }

    @Test
    fun superChatStoreIgnoresEventsFromAnotherRoom() {
        val store = SuperChatStore(clockSec = { 100L })
        val live = SuperChatMessage(
            id = "sc-room-1",
            roomId = 10L,
            uid = 1L,
            uname = "u",
            message = "hello",
            price = 50,
            startTimeSec = 80L,
            endTimeSec = 200L,
        )
        store.ingest(LiveEvent.SuperChat(live.copy(roomId = 11L)), roomId = 10L)
        assertTrue(store.items.value.isEmpty())
        store.ingest(LiveEvent.SuperChat(live), roomId = 10L)
        assertEquals(1, store.items.value.size)
        store.ingest(LiveEvent.SuperChatDeleted(listOf("sc-room-1"), roomId = 11L), roomId = 10L)
        assertEquals(1, store.items.value.size)
        store.ingest(LiveEvent.SuperChatDeleted(listOf("sc-room-1"), roomId = 10L), roomId = 10L)
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun danmakuChatMessageKeepsReplyInlineEmotesAndDmid() {
        val store = LiveChatStore()
        val emote = LiveEmote(url = "https://emote/inline.png", unique = "inline-1")
        store.add(
            LiveEvent.Danmaku(
                id = "dm-77",
                uid = 33L,
                uname = "回复者",
                face = null,
                text = "你好[笑哭]",
                timestampSec = 10L,
                emotes = mapOf("[笑哭]" to emote),
                replyMid = 44L,
                replyUname = "被回复",
            ),
            roomId = 1L,
        )
        val message = store.visibleMessages.value.single()
        assertEquals("dm-77", message.dmid)
        assertEquals(44L, message.replyMid)
        assertEquals("被回复", message.replyUname)
        assertEquals(emote, message.emotes["[笑哭]"])
    }

    @Test
    fun unknownProtocolCommandsAreNotRenderedInChat() {
        val store = LiveChatStore()
        val added = store.add(
            LiveEvent.Unknown(
                cmd = "STOP_LIVE_ROOM_LIST",
                safePreview = """{"cmd":"STOP_LIVE_ROOM_LIST","data":{}}""",
                receivedAtSec = 1_700_000_000L,
            ),
            roomId = 1L,
        )
        assertEquals(null, added)
        assertTrue(store.visibleMessages.value.isEmpty())
    }
}
