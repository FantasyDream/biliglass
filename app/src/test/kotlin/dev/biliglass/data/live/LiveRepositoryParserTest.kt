package dev.biliglass.data.live

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveRepositoryParserTest {
    @Test
    fun parsesQualitiesMultiLineProtocolsAndLongRoomIds() {
        val data = Json.parseToJsonElement(
            """
            {
              "room_id": 21452505,
              "uid": 123456789,
              "short_id": 0,
              "live_status": 1,
              "playurl_info": {
                "playurl": {
                  "g_qn_desc": [
                    {"qn": 10000, "desc": "原画"},
                    {"qn": 80, "desc": "高清"}
                  ],
                  "stream": [
                    {
                      "protocol_name": "http_stream",
                      "format": [{
                        "format_name": "flv",
                        "codec": [{
                          "codec_name": "avc",
                          "current_qn": 10000,
                          "accept_qn": [10000, 80],
                          "base_url": "/live-bvc/1/live_1.flv",
                          "url_info": [
                            {"host": "https://cdn1.example", "extra": "?key=1"},
                            {"host": "https://cdn2.example/", "extra": "?key=2"}
                          ]
                        }]
                      }]
                    },
                    {
                      "protocol_name": "http_hls",
                      "format": [{
                        "format_name": "fmp4",
                        "codec": [{
                          "codec_name": "hevc",
                          "current_qn": 10000,
                          "accept_qn": [10000],
                          "base_url": "/live-bvc/1/live.m3u8",
                          "url_info": [
                            {"host": "https://cdn1.example/", "extra": "?key=3"}
                          ]
                        }]
                      }]
                    }
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        val info = LiveResponseParser.parsePlayInfo(data, requestedRoomId = 0L)
        assertNotNull(info)
        val parsed = info!!
        assertEquals(21452505L, parsed.roomId)
        assertEquals(123456789L, parsed.uid)
        assertEquals(1, parsed.liveStatus)
        assertEquals(listOf(10000, 80), parsed.qualities.map { it.qn })
        assertEquals("原画", parsed.qualities.first().description)

        val variants = parsed.variants
        assertEquals(2, variants.size)
        val flv = variants[0]
        assertFalse(flv.isHls)
        assertTrue(flv.isFlv)
        assertEquals(
            listOf(
                "https://cdn1.example/live-bvc/1/live_1.flv?key=1",
                "https://cdn2.example/live-bvc/1/live_1.flv?key=2",
            ),
            flv.urls,
        )
        assertEquals(listOf(10000, 80), flv.acceptQns)
        val hls = variants[1]
        assertTrue(hls.isHls)
        assertEquals("hevc", hls.codecName)
        assertEquals("https://cdn1.example/live-bvc/1/live.m3u8?key=3", hls.primaryUrl)
    }

    @Test
    fun parsesRoomListAreasInfoAndDanmuHosts() {
        val page = LiveResponseParser.parseRoomPage(
            Json.parseToJsonElement(
                """
                {
                  "list": [
                    {
                      "roomid": 21452505,
                      "uid": 999,
                      "title": "<em>测试</em>直播",
                      "uname": "UP主",
                      "cover": "//cover.example/1.jpg",
                      "area_name": "游戏",
                      "online": 12345,
                      "watched_show": {"num": 12000, "text_large": "1.2万"}
                    },
                    {"roomid": 0}
                  ],
                  "has_more": 1
                }
                """.trimIndent(),
            ),
            page = 1,
            pageSize = 20,
        )
        assertNotNull(page)
        assertEquals(1, page!!.items.size)
        assertTrue(page.hasMore)
        val card = page.items.single()
        assertEquals(21452505L, card.roomId)
        assertEquals("测试直播", card.title)
        assertEquals("UP主", card.uname)
        assertEquals("1.2万", card.watchedText)
        assertEquals(12345L, card.online)
        assertEquals("https://cover.example/1.jpg", card.cover)

        val areas = LiveResponseParser.parseAreas(
            Json.parseToJsonElement(
                """
                [
                  {
                    "id": 1,
                    "name": "手游",
                    "list": [{"id": 2, "name": "王者荣耀", "parent_id": 1}]
                  }
                ]
                """.trimIndent(),
            ),
        )
        assertNotNull(areas)
        assertEquals(1, areas!!.size)
        assertEquals("王者荣耀", areas.single().children.single().name)
        assertEquals(1L, areas.single().children.single().parentId)

        val room = LiveResponseParser.parseRoomInfo(
            Json.parseToJsonElement(
                """{"room_id": 21452505, "uid": 123456789, "title": "房间", "online": 100, "live_status": 1}""",
            ),
            requestedRoomId = 0L,
        )
        assertNotNull(room)
        assertEquals(21452505L, room!!.roomId)
        assertEquals(123456789L, room.uid)

        val danmu = LiveResponseParser.parseDanmuInfo(
            Json.parseToJsonElement(
                """
                {
                  "token": "token-1",
                  "host_list": [
                    {"host": "danmu1.example", "port": 2243, "ws_port": 2244, "wss_port": 443},
                    {"host": "danmu2.example", "port": 2243}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertNotNull(danmu)
        assertEquals("token-1", danmu!!.token)
        assertEquals("wss://danmu1.example:443/sub", danmu.hosts[0].webSocketUrl())
        assertEquals("wss://danmu2.example/sub", danmu.hosts[1].webSocketUrl())
    }

    @Test
    fun parsesAppAreaGroupsWithoutGroupIds() {
        val areas = LiveResponseParser.parseAreas(
            Json.parseToJsonElement(
                """
                {
                  "list": [
                    {
                      "name": "手游",
                      "area_list": [
                        {"id": 101, "parent_id": 11, "name": "王者荣耀", "pic": "https://a.jpg"}
                      ]
                    },
                    {"name": "空分组", "area_list": []}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertNotNull(areas)
        assertEquals(1, areas!!.size)
        val group = areas.single()
        assertEquals("手游", group.name)
        assertEquals(11L, group.id)
        val child = group.children.single()
        assertEquals(101L, child.id)
        assertEquals(11L, child.parentId)
    }

    @Test
    fun parsesNestedSearchRoomsWithSystemCoverAndFollowOnlyLiveRooms() {
        val search = LiveResponseParser.parseRoomPage(
            Json.parseToJsonElement(
                """
                {
                  "room": {
                    "total_room": 55,
                    "list": [
                      {
                        "roomid": 9001,
                        "name": "搜索主播",
                        "title": "搜索直播",
                        "cover": "https://fallback.jpg",
                        "system_cover": "https://system.jpg",
                        "watched_show": {"text_large": "2.3万人看过"}
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ),
            page = 1,
            pageSize = 30,
        )
        assertNotNull(search)
        assertEquals(55L, search!!.total)
        assertTrue(search.hasMore)
        val card = search.items.single()
        assertEquals("https://system.jpg", card.cover)
        assertEquals("搜索主播", card.uname)
        assertEquals("2.3万人看过", card.watchedText)

        val follow = LiveResponseParser.parseFollowPage(
            Json.parseToJsonElement(
                """
                {
                  "pageSize": 20,
                  "live_count": 1,
                  "list": [
                    {"roomid": 1, "uid": 10, "title": "开播中", "uname": "A", "live_status": 1, "room_cover": "https://a.jpg", "text_small": "100人看过"},
                    {"roomid": 2, "uid": 20, "title": "未开播", "uname": "B", "live_status": 0, "room_cover": "https://b.jpg"}
                  ]
                }
                """.trimIndent(),
            ),
            page = 1,
            pageSize = 20,
        )
        assertNotNull(follow)
        assertEquals(1, follow!!.items.size)
        assertEquals(1L, follow.items.single().roomId)
        assertEquals("https://a.jpg", follow.items.single().cover)
        assertEquals("100人看过", follow.items.single().watchedText)
        assertFalse(follow.hasMore)
    }

    @Test
    fun parsesContributionRankItemsAndFallbacks() {
        val items = LiveResponseParser.parseContributionRank(
            Json.parseToJsonElement(
                """
                {
                  "item": [
                    {
                      "uid": 1001,
                      "name": "高能观众",
                      "face": "http://i0.hdslb.com/a.jpg",
                      "score": 888,
                      "medal_info": {"medal_name": "粉丝牌", "medal_level": 21, "guard_level": 3}
                    },
                    {
                      "uid": 1002,
                      "score": 456,
                      "uinfo": {
                        "base": {"name": "嵌套昵称", "face": "//i1.hdslb.com/b.jpg"},
                        "medal": {"name": "舰长牌", "level": 30, "guard_level": 2}
                      }
                    },
                    {"name": "缺少uid"}
                  ]
                }
                """.trimIndent(),
            ),
        )
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals(1001L, first.uid)
        assertEquals("高能观众", first.name)
        assertEquals("https://i0.hdslb.com/a.jpg", first.face)
        assertEquals(888L, first.score)
        assertEquals("粉丝牌", first.medalName)
        assertEquals(21, first.medalLevel)
        assertEquals(3, first.guardLevel)

        val second = items[1]
        assertEquals(1002L, second.uid)
        assertEquals("嵌套昵称", second.name)
        assertEquals("https://i1.hdslb.com/b.jpg", second.face)
        assertEquals("舰长牌", second.medalName)
        assertEquals(30, second.medalLevel)
        assertEquals(2, second.guardLevel)
    }

    @Test
    fun loadContributionRankValidatesIdsAndSendsSignedQuery() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/")
            val clients = HttpClients(
                router = SessionRouter(AccountStore()),
                environment = NetworkEnvironment(
                    apiBaseUrl = baseUrl,
                    appBaseUrl = baseUrl,
                    webBaseUrl = baseUrl,
                    credentialHostSuffixes = emptySet(),
                    credentialHosts = setOf("localhost"),
                ),
                waiter = BackoffWaiter { },
            )
            val repo = LiveRepository(
                api = ApiClient(clients),
                clockMillis = { 1_700_000_000_000L },
                liveHost = baseUrl.toString(),
            )
            val invalid = repo.loadContributionRank(ruid = 0L, roomId = 100L)
            assertTrue(invalid is ApiResult.Failure)

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
                    ),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"code":0,"data":{"item":[{"uid":77,"name":"榜一大哥","face":"http://i0.hdslb.com/77.jpg","score":1234}]}}""",
                    ),
            )
            val result = repo.loadContributionRank(
                ruid = 42L,
                roomId = 21452505L,
                type = LiveContributionRankType.Weekly,
                page = 2,
            )
            assertTrue(result is ApiResult.Success)
            val rankItems = (result as ApiResult.Success).value
            assertEquals(1, rankItems.size)
            assertEquals(77L, rankItems.single().uid)
            assertEquals("榜一大哥", rankItems.single().name)

            assertEquals("/x/web-interface/nav", server.takeRequest().requestUrl?.encodedPath)
            val rankReq = server.takeRequest().requestUrl!!
            assertEquals("/xlive/general-interface/v1/rank/queryContributionRank", rankReq.encodedPath)
            assertEquals("42", rankReq.queryParameter("ruid"))
            assertEquals("21452505", rankReq.queryParameter("room_id"))
            assertEquals("2", rankReq.queryParameter("page"))
            assertEquals("100", rankReq.queryParameter("page_size"))
            assertEquals("weekly_rank", rankReq.queryParameter("type"))
            assertEquals("current_week_rank", rankReq.queryParameter("switch"))
            assertEquals("web", rankReq.queryParameter("platform"))
            assertEquals("444.8", rankReq.queryParameter("web_location"))
            assertNotNull(rankReq.queryParameter("w_rid"))
            assertNotNull(rankReq.queryParameter("wts"))
        } finally {
            server.shutdown()
        }
    }
}
