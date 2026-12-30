package dev.biliglass.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveActionFormTest {
    @Test
    fun emoteDanmakuUsesDmTypeAndEmoticonOptionsWithoutPlainReplyFields() {
        val form = buildLiveDanmakuForm(
            roomId = 123L,
            message = "room_123_emote",
            csrf = "csrf-token",
            nowMillis = 12_345L,
            dmType = 1,
            emoticonOptions = "[object Object]",
        )
        assertEquals("123", form["roomid"])
        assertEquals("room_123_emote", form["msg"])
        assertEquals("1", form["dm_type"])
        assertEquals("[object Object]", form["emoticonOptions"])
        assertEquals("12", form["rnd"])
        assertEquals("csrf-token", form["csrf"])
        assertNull(form["room_type"])
        assertNull(form["reply_mid"])
    }

    @Test
    fun plainDanmakuCarriesReplyAndStatisticsFields() {
        val form = buildLiveDanmakuForm(
            roomId = 123L,
            message = "你好",
            csrf = "csrf-token",
            nowMillis = 12_345L,
            replyMid = 456L,
            replyDmid = "998877",
            replyUname = "用户A",
        )
        assertNull(form["dm_type"])
        assertNull(form["emoticonOptions"])
        assertEquals("0", form["room_type"])
        assertEquals("456", form["reply_mid"])
        assertEquals("998877", form["replay_dmid"])
        assertEquals("用户A", form["reply_uname"])
        assertTrue(form["statistics"].orEmpty().contains("platform"))
    }

    @Test
    fun userMedalInfoDetectsAnchorMedalWearing() {
        val anchor = LiveMedal(name = "主播", level = 8, medalId = 77L, anchorUid = 99L)
        val info = LiveUserMedalInfo(currentWorn = anchor, anchorMedal = anchor)
        assertTrue(info.wearingAnchor)
        assertFalse(info.copy(currentWorn = anchor.copy(medalId = 88L)).wearingAnchor)
        assertFalse(info.copy(currentWorn = null).wearingAnchor)
        assertFalse(info.copy(anchorMedal = null).wearingAnchor)
    }
}
