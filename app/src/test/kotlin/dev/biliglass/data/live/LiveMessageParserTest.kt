package dev.biliglass.data.live

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMessageParserTest {
    @Test
    fun parsesDanmuWithUserMedalEmoteAndReply() {
        val content = buildJsonObject {
            put("user", buildJsonObject {
                put("uid", 1001L)
                put("base", buildJsonObject {
                    put("name", "用户A")
                    put("face", "https://face")
                })
                put("medal", buildJsonObject {
                    put("medal_name", "粉丝")
                    put("level", 12)
                    put("is_light", 1)
                    put("ruid", 2001L)
                    put("anchor_uname", "主播")
                    put("anchor_roomid", 555L)
                })
            })
            put("extra", buildJsonObject {
                put("id_str", "dm-1")
                put("color", 16711680)
                put("reply_mid", 3003L)
                put("reply_uname", "好友")
                put("emots", buildJsonObject {
                    put("[笑哭]", buildJsonObject {
                        put("url", "https://emote/inline.png")
                        put("width", 20)
                        put("height", 20)
                        put("emoticon_unique", "inline-1")
                    })
                })
            }.toString())
        }
        val info0 = buildJsonArray {
            repeat(13) { add(0) }
            add(buildJsonObject {
                put("url", "https://emote/1.png")
                put("emoticon_unique", "room_1_1")
                put("width", 40)
                put("height", 40)
            })
            add(0)
            add(content)
        }
        val root = buildJsonObject {
            put("cmd", "DANMU_MSG:4:0:0")
            put("info", buildJsonArray {
                add(info0)
                add("弹幕文本")
                add(buildJsonArray { add(1001L); add("用户A") })
                add(buildJsonArray { add("粉丝"); add(12); add("主播"); add(555L) })
                repeat(5) { add(0) }
                add(buildJsonObject { put("ts", 1_700_000_001L) })
            })
        }

        val event = LiveMessageParser.parse(root, roomId = 555L) as? LiveEvent.Danmaku
        assertNotNull(event)
        event!!
        assertEquals("dm-1", event.id)
        assertEquals(1001L, event.uid)
        assertEquals("用户A", event.uname)
        assertEquals("弹幕文本", event.text)
        assertEquals(1_700_000_001L, event.timestampSec)
        assertEquals(3003L, event.replyMid)
        assertEquals("好友", event.replyUname)
        assertEquals(16711680L, event.color)
        assertEquals("粉丝", event.medal?.name)
        assertEquals(12, event.medal?.level)
        assertEquals(555L, event.medal?.anchorRoomId)
        assertEquals("room_1_1", event.emote?.unique)
        assertEquals("https://emote/inline.png", event.emotes["[笑哭]"]?.url)
    }

    @Test
    fun parsesGiftInteractLivePreparingAndStats() {
        val gift = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "SEND_GIFT")
                put("data", buildJsonObject {
                    put("uid", 2002L)
                    put("uname", "送礼人")
                    put("giftName", "辣条")
                    put("num", 3)
                    put("price", 100)
                    put("timestamp", 1_700_000_010L)
                    put("batch_combo_id", "combo-1")
                })
            },
        ) as? LiveEvent.Gift
        assertNotNull(gift)
        assertEquals("辣条", gift!!.giftName)
        assertEquals(3, gift.count)
        assertEquals("combo-1", gift.id)

        val interact = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "INTERACT_WORD")
                put("data", buildJsonObject {
                    put("uid", 3003L)
                    put("uname", "进入者")
                    put("msg_type", 1)
                    put("timestamp", 1_700_000_011L)
                })
            },
        ) as? LiveEvent.Interact
        assertEquals(LiveInteractType.Enter, interact?.type)
        assertEquals(3003L, interact?.uid)

        assertEquals(
            LiveEvent.Preparing,
            LiveMessageParser.parse(buildJsonObject { put("cmd", "PREPARING") }),
        )
        val live = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "LIVE")
                put("data", buildJsonObject {
                    put("roomid", 123L)
                    put("live_time", 1_700_000_100L)
                })
            },
        ) as? LiveEvent.LiveStarted
        assertEquals(123L, live?.roomId)
        val stats = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "ROOM_REAL_TIME_MESSAGE_UPDATE")
                put("data", buildJsonObject {
                    put("roomid", 123L)
                    put("fans", 456L)
                    put("attention", 789L)
                })
            },
        ) as? LiveEvent.RoomStats
        assertEquals(456L, stats?.fans)
        assertEquals(789L, stats?.attention)
    }

    @Test
    fun parsesSuperChatAndDelete() {
        val sc = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "SUPER_CHAT_MESSAGE")
                put("roomid", 99L)
                put("data", buildJsonObject {
                    put("id", 123456L)
                    put("uid", 5005L)
                    put("message", "加油")
                    put("price", 30)
                    put("start_time", 1_700_000_000L)
                    put("end_time", 1_700_000_060L)
                    put("background_image", "https://img/background.png")
                    put("user_info", buildJsonObject {
                        put("uname", "SC用户")
                        put("face", "https://face")
                        put("face_frame", "https://frame/1.png")
                        put("name_color", "#FFE082")
                    })
                })
            },
            nowSec = 1_700_000_005L,
        ) as? LiveEvent.SuperChat
        assertNotNull(sc)
        assertEquals("123456", sc!!.item.id)
        assertEquals(99L, sc.item.roomId)
        assertEquals(30, sc.item.price)
        assertEquals("SC用户", sc.item.uname)
        assertEquals("https://img/background.png", sc.item.backgroundImage)
        assertEquals("https://frame/1.png", sc.item.faceFrame)
        assertEquals("#FFE082", sc.item.nameColor)
        assertTrue(sc.item.isActiveAt(1_700_000_005L))

        val deleted = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "SUPER_CHAT_MESSAGE_DELETE")
                put("roomid", 99L)
                put("data", buildJsonObject {
                    put("ids", buildJsonArray { add(123456L); add("789") })
                })
            },
        ) as? LiveEvent.SuperChatDeleted
        assertEquals(listOf("123456", "789"), deleted?.ids)
    }

    @Test
    fun unknownCommandKeepsSafeRedactedPreview() {
        val event = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "FUTURE_COMMAND")
                put("data", buildJsonObject {
                    put("token", "should-not-leak")
                    put("message", "hello")
                })
            },
            nowSec = 100L,
        ) as? LiveEvent.Unknown
        assertNotNull(event)
        assertEquals("FUTURE_COMMAND", event!!.cmd)
        assertTrue(event.safePreview.contains("hello"))
        assertFalse(event.safePreview.contains("should-not-leak"))
        assertTrue(event.safePreview.contains("已隐藏"))
    }

    @Test
    fun deduperUsesIdThenUidTimestampAndText() {
        val deduper = LiveMessageDeduper(maxEntries = 16)
        val a = LiveEvent.Danmaku(id = "dm-1", uid = 1L, uname = "a", face = null, text = "hi", timestampSec = 10L)
        val b = a.copy(text = "different")
        val c = LiveEvent.Danmaku(id = null, uid = 1L, uname = "a", face = null, text = "hi", timestampSec = 10L)
        assertTrue(deduper.accept(a, 1L))
        assertFalse(deduper.accept(b, 1L))
        assertTrue(deduper.accept(c, 1L))
        assertFalse(deduper.accept(c.copy(), 1L))
        assertTrue(deduper.accept(c.copy(timestampSec = 11L), 1L))

        val sc = SuperChatMessage(
            id = "sc-1",
            roomId = 1L,
            uid = 2L,
            uname = "u",
            message = "paid",
            price = 50,
            startTimeSec = 10L,
            endTimeSec = 70L,
        )
        assertTrue(deduper.accept(LiveEvent.SuperChat(sc), 1L))
        assertFalse(deduper.accept(LiveEvent.SuperChat(sc.copy(price = 99)), 1L))
    }

    @Test
    fun parsesMedalChangeAndRejectsNonLightOrEmptyMedals() {
        val changed = LiveMessageParser.parse(
            buildJsonObject {
                put("cmd", "MESSAGEBOX_USER_MEDAL_CHANGE")
                put("data", buildJsonObject {
                    put("uid", 1001L)
                    put("uinfo_medal", buildJsonObject {
                        put("medal_name", "新勋章")
                        put("level", 6)
                        put("is_light", 1)
                        put("expire_at", 1_700_000_500_000L)
                    })
                })
            },
            nowSec = 1_700_000_000L,
        ) as? LiveEvent.MedalChanged
        assertNotNull(changed)
        assertEquals(1001L, changed!!.uid)
        assertEquals("新勋章", changed.medal?.name)
        assertEquals(6, changed.medal?.level)
        assertEquals(1_700_000_500L, changed.medal?.expiresAtSec)
        assertTrue(changed.medal?.activeAt(1_700_000_400L) == true)
        assertFalse(changed.medal?.activeAt(1_700_000_500L) == true)

        assertNull(
            LiveMessageParser.parseMedal(
                buildJsonObject {
                    put("medal_name", "不亮的勋章")
                    put("is_light", 0)
                },
                nowSec = 0L,
            ),
        )
        assertNull(LiveMessageParser.parseMedal(buildJsonObject { put("level", 1) }, nowSec = 0L))
        assertNull(
            LiveMessageParser.parseMedal(
                buildJsonObject {
                    put("medal_name", "缺少点亮标记")
                    put("level", 1)
                },
                nowSec = 0L,
            ),
        )
    }
}
