package dev.biliglass.data.live

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class LiveAppDiscoveryTest {
    @Test
    fun appSignerAddsAppKeyTimestampAndDeterministicSignature() {
        val signed = LiveAppSigner.sign(mapOf("page" to "1", "channel" to "master"), 1_700_000_000L)
        assertEquals("dfca71928277209b", signed["appkey"])
        assertEquals("1700000000", signed["ts"])
        val expected = MessageDigest.getInstance("MD5")
            .digest("appkey=dfca71928277209b&channel=master&page=1&ts=1700000000b5475a8825547a4fc26c7d518eaaa02e".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, signed["sign"])
    }

    @Test
    fun parsesFeedCardListAndKeepsLongRoomIds() {
        val data = Json.parseToJsonElement(
            """
            {
              "has_more": 1,
              "card_list": [
                {
                  "card_type": "small_card_v1",
                  "card_data": {
                    "small_card_v1": {
                      "id": 117835011461390,
                      "uid": 4076082,
                      "title": "直播标题",
                      "uname": "主播",
                      "cover": "https://i0.hdslb.com/cover.jpg",
                      "area_name": "原神",
                      "online": 48754,
                      "watched_show": {"num": 396, "text_large": "396人看过"}
                    }
                  }
                },
                {"card_type": "unknown_card", "card_data": {}}
              ]
            }
            """.trimIndent(),
        )
        val page = LiveResponseParser.parseFeedIndex(data, page = 1, pageSize = 20)
        assertNotNull(page)
        assertEquals(1, page!!.items.size)
        assertEquals(117835011461390L, page.items.first().roomId)
        assertEquals("直播标题", page.items.first().title)
        assertEquals(48754L, page.items.first().online)
        assertTrue(page.hasMore)
        assertFalse(LiveResponseParser.parseFeedIndex(Json.parseToJsonElement("{\"card_list\":[]}"), 1, 20)!!.hasMore)
    }
}
