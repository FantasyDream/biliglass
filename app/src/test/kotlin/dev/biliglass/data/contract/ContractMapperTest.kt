package dev.biliglass.data.contract

import dev.biliglass.data.network.ApiEnvelopeParser
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.RpcFraming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import kotlin.test.assertFailsWith

class ContractMapperTest {
    private fun resource(path: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "missing resource: $path" }
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

    @Test
    fun rcmdContractPreservesLargeIdsUnknownEnumAndMissingOptionalFields() {
        val envelope = parseContractEnvelope(resource("contracts/rcmd_page.json"))
        val page = BiliContractMappers.parseRcmdPage(envelope)
        assertEquals(2, page.items.size)

        val first = page.items[0]
        assertEquals(9007199254740993L, first.id)
        assertEquals("BV1rcmdRedacted", first.bvid)
        assertEquals(FeedGoto.Av, first.goto)
        assertEquals("推荐样例一", first.title)
        assertEquals(321L, first.durationSeconds)
        assertEquals(9007199254740997L, first.owner?.mid)
        assertEquals(100000L, first.stat?.view)

        val future = page.items[1]
        assertEquals(FeedGoto.Unknown("future_card"), future.goto)
        assertNull(future.bvid)
        assertNull(future.owner)
        assertNull(future.stat)
        assertEquals(-1L, future.durationSeconds)
    }

    @Test
    fun videoDetailContractKeepsExactLongIdsAndRejectsFloatsOrMissingRequiredFields() {
        val envelope = parseContractEnvelope(resource("contracts/video_detail.json"))
        val detail = BiliContractMappers.parseVideoDetail(envelope)
        assertEquals("BV1detailRedacted", detail.bvid)
        assertEquals(9007199254740993L, detail.aid)
        assertEquals(9007199254740994L, detail.cid)
        assertEquals("样例视频标题", detail.title)
        assertEquals("脱敏简介", detail.desc)
        assertEquals(9007199254740995L, detail.owner.mid)
        assertEquals(9007199254740996L, detail.stat?.view)
        assertEquals(1, detail.pages.size)
        assertEquals(9007199254740994L, detail.pages.single().cid)
        assertEquals("P1 样例", detail.pages.single().part)
        assertEquals(1920, detail.pages.single().width)
        assertEquals(1080, detail.pages.single().height)

        val floatAid = resource("contracts/video_detail.json").replace(
            "\"aid\": 9007199254740993",
            "\"aid\": 9007199254740993.0",
        )
        assertFailsWith<ContractParseException> {
            BiliContractMappers.parseVideoDetail(parseContractEnvelope(floatAid))
        }
        val missingBvid = resource("contracts/video_detail.json").replace(
            "\"bvid\": \"BV1detailRedacted\",",
            "",
        )
        assertFailsWith<ContractParseException> {
            BiliContractMappers.parseVideoDetail(parseContractEnvelope(missingBvid))
        }
    }

    @Test
    fun blankPageLabelsDoNotRejectPlayableArchives() {
        val source = resource("contracts/video_detail.json").replace("P1 样例", "")
        val single = BiliContractMappers.parseVideoDetail(parseContractEnvelope(source))
        assertEquals(single.title, single.pages.single().part)
        val multi = source.replaceFirst(
            "\"pages\": [",
            "\"pages\": [" + """{"cid": 25, "page": 2, "part": "  "},""",
        )
        val pages = BiliContractMappers.parseVideoDetail(parseContractEnvelope(multi)).pages
        assertEquals(listOf("P2", "P1"), pages.map { it.part })
    }

    @Test
    fun historyContractsPreserveUnknownBusinessAndVoidResponse() {
        val listEnvelope = parseContractEnvelope(resource("contracts/history_list.json"))
        val history = BiliContractMappers.parseHistoryList(listEnvelope)
        assertEquals(1720000000L, history.cursor.max)
        assertEquals(1710000000L, history.cursor.min)
        assertEquals(1720000000L, history.cursor.viewAt)
        assertTrue(history.hasMore)
        assertEquals(2, history.items.size)
        val first = history.items[0]
        assertEquals(9007199254740995L, first.oid)
        assertEquals(HistoryBusiness.Archive, first.business)
        assertEquals(9007199254740993L, first.authorMid)
        assertEquals(120L, first.progressSeconds)
        assertEquals(2, first.page)
        assertEquals(9007199254740996L, first.cid)
        assertEquals(HistoryBusiness.Unknown("future_business"), history.items[1].business)
        assertNull(history.items[1].bvid)

        val emptyList = parseContractEnvelope(
            """{"code":0,"message":"0","data":{"cursor":{"max":0,"min":0,"view_at":0},"list":[]}}""",
        )
        val emptyHistory = BiliContractMappers.parseHistoryList(emptyList)
        assertTrue(emptyHistory.items.isEmpty())
        assertFalse(emptyHistory.hasMore)

        val reportEnvelope = parseContractEnvelope(resource("contracts/history_report.json"))
        BiliContractMappers.parseHistoryReport(reportEnvelope)
        assertTrue(reportEnvelope.data is kotlinx.serialization.json.JsonNull)
    }

    @Test
    fun historyParserToleratesMixedAndMalformedEntries() {
        val envelope = parseContractEnvelope(
            """{"code":0,"message":"0","data":{"list":[
                {"title":"直播记录","cover":"c1","duration":0,"progress":-1,"view_at":1720000100,
                 "history":{"oid":12345,"business":"live","dt":1}},
                {"title":"缺 history 的条目","view_at":1720000200},
                null,
                {"title":"字段类型异常","duration":"oops","view_at":1720000300,
                 "history":{"oid":67890,"business":"archive"}},
                {"title":"文章","view_at":1720000400,
                 "history":{"oid":555,"business":"article"}}
            ]}}""",
        )
        val history = BiliContractMappers.parseHistoryList(envelope)
        assertEquals(3, history.items.size)
        assertEquals(12345L, history.items[0].oid)
        assertEquals(HistoryBusiness.Live, history.items[0].business)
        assertEquals(67890L, history.items[1].oid)
        assertNull(history.items[1].durationSeconds)
        assertEquals(HistoryBusiness.Unknown("article"), history.items[2].business)
        assertTrue(history.hasMore)

        val noCursor = parseContractEnvelope("""{"code":0,"message":"0","data":{"list":[]}}""")
        val empty = BiliContractMappers.parseHistoryList(noCursor)
        assertTrue(empty.items.isEmpty())
        assertEquals(0L, empty.cursor.max)
        assertFalse(empty.hasMore)
    }

    @Test
    fun historyParserKeepsPgcEpisodeAndSeasonIds() {
        val envelope = parseContractEnvelope(
            """{"code":0,"message":"0","data":{"list":[
                {"title":"历史番剧","view_at":1720000000,
                 "history":{"oid":555,"epid":556,"season_id":999,"business":"pgc","cid":0}}
            ]}}""",
        )
        val history = BiliContractMappers.parseHistoryList(envelope)
        val item = history.items.single()
        assertEquals(555L, item.oid)
        assertEquals(556L, item.epid)
        assertEquals(999L, item.seasonId)
        assertEquals(HistoryBusiness.Pgc, item.business)
    }

    @Test
    fun emptyBodyAndMissingDataAreLayeredDistinctly() {
        val parser = ApiEnvelopeParser()
        val empty = parser.parse("") as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, empty.layer)
        assertEquals("empty-response", empty.diagnostic)

        val missingData = parser.parse("""{"code":0,"message":"0"}""", allowNullData = false) as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, missingData.layer)
        assertEquals("empty-data", missingData.diagnostic)
    }

    @Test
    fun playUrlContractKeepsLargeSizeAndParsesResources() {
        val envelope = parseContractEnvelope(resource("contracts/playurl.json"))
        val playUrl = BiliContractMappers.parsePlayUrl(envelope)
        assertEquals(80, playUrl.quality)
        assertEquals("mp4", playUrl.format)
        assertEquals(60000L, playUrl.timeLengthMs)
        assertEquals(listOf(80, 64, 32), playUrl.acceptQuality)
        assertEquals(1, playUrl.resources.size)
        val resource = playUrl.resources.single()
        assertEquals(1, resource.order)
        assertEquals(60000L, resource.lengthMs)
        assertEquals(9007199254740997L, resource.sizeBytes)
        assertTrue(resource.url.contains("sign=REDACTED"))
        assertEquals(1, resource.backupUrls.size)
        assertTrue(playUrl.dashPresent)

        val withoutDash = parseContractEnvelope(
            """{"code":0,"data":{"quality":32,"timelength":1000,"accept_quality":[32],"durl":[{"size":1,"url":"https://example.invalid/v.mp4"}]}}""",
        )
        val plain = BiliContractMappers.parsePlayUrl(withoutDash)
        assertFalse(plain.dashPresent)
        assertEquals(1L, plain.resources.single().sizeBytes)
    }

    @Test
    fun fixedProtoViewRequestFrameSampleIsTraceableAndRoundTrips() {
        val frame = Base64.getDecoder().decode(
            resource("contracts/rpc_view_request_frame.b64").trim(),
        )
        val request = BiliProtoContracts.decodeViewReq(RpcFraming.decode(frame))
        assertEquals(9007199254740993L, request.aid)
        assertEquals("BV1fixedSample", request.bvid)
        assertEquals(
            frame.toList(),
            RpcFraming.encode(BiliProtoContracts.encodeViewReq(request.aid, request.bvid)).toList(),
        )
    }
}
