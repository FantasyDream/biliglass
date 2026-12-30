package dev.biliglass.data.contract

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.biliglass.data.danmaku.DanmakuProtoCodec
import dev.biliglass.data.network.ProtoWriter
import dev.biliglass.data.network.RpcProtocolException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

class A10ContractTest {
    private fun envelope(json: String) = parseContractEnvelope(json)

    @Test
    fun popularContractKeepsLargeAidAndNormalizesImageUrls() {
        val page = BiliContractMappers.parsePopularPage(
            envelope(
                """{"code":0,"message":"OK","data":{"list":[{"aid":117835011461390,"bvid":"BV1ZfUDzyEtU","cid":44702171330,"pic":"http://i1.hdslb.com/bfs/archive/a.jpg","title":"样例","duration":93,"owner":{"mid":11164088,"name":"UP","face":"//i2.hdslb.com/bfs/face/b.jpg"},"stat":{"view":801250,"danmaku":144}}]}}""",
            ),
        )
        val item = page.items.single()
        assertEquals(117835011461390L, item.id)
        assertEquals("BV1ZfUDzyEtU", item.bvid)
        assertEquals(FeedGoto.Av, item.goto)
        assertEquals("https://i1.hdslb.com/bfs/archive/a.jpg", item.pic)
        assertEquals("https://i2.hdslb.com/bfs/face/b.jpg", item.owner?.face)
        assertEquals(11164088L, item.owner?.mid)
        assertEquals(801250L, item.stat?.view)
        assertEquals(144L, item.stat?.danmaku)
    }

    @Test
    fun replyContractParsesRootMemberContentPicturesAndCounts() {
        val page = BiliContractMappers.parseReplyPage(
            envelope(
                """{"code":0,"message":"OK","data":{"page":{"num":1,"size":20,"count":1360},"replies":[{"rpid":327961217680,"oid":117835011461390,"mid":3493092629940615,"root":0,"parent":0,"ctime":1798090841,"like":97,"rcount":3,"member":{"mid":3493092629940615,"uname":"用户","avatar":"http://i0.hdslb.com/bfs/face/c.jpg"},"content":{"message":"评论内容","pictures":[{"img_src":"//i0.hdslb.com/bfs/new_dyn/d.jpg"}]}}]}}""",
            ),
        )
        assertEquals(1, page.page)
        assertEquals(1360L, page.count)
        val reply = page.replies.single()
        assertEquals(327961217680L, reply.rpid)
        assertEquals(3493092629940615L, reply.member.mid)
        assertEquals("用户", reply.member.uname)
        assertEquals("https://i0.hdslb.com/bfs/face/c.jpg", reply.member.face)
        assertEquals("评论内容", reply.message)
        assertEquals(listOf("https://i0.hdslb.com/bfs/new_dyn/d.jpg"), reply.pictures)
        assertEquals(3, reply.replyCount)
        assertEquals(97L, reply.like)
    }

    @Test
    fun searchContractStripsHighlightMarkupAndParsesDurations() {
        val page = BiliContractMappers.parseSearchPage(
            envelope(
                """{"code":0,"message":"OK","data":{"page":1,"numPages":3,"numResults":57,"result":[{"aid":117833199518751,"bvid":"BV12GUmzJEum","title":"<em class=\"keyword\">Cat</em> &amp; 视频","pic":"//i0.hdslb.com/bfs/archive/e.jpg","duration":"03:31","author":"作者","mid":123,"play":12345,"danmaku":67,"description":"<em class=\"keyword\">Cat</em> 描述","pubdate":1700000000}]}}""",
            ),
        )
        assertEquals(3, page.numPages)
        assertEquals(57, page.numResults)
        val item = page.items.single()
        assertEquals("Cat & 视频", item.title)
        assertEquals("Cat 描述", item.description)
        assertEquals("https://i0.hdslb.com/bfs/archive/e.jpg", item.pic)
        assertEquals(211L, item.durationSeconds)
        assertEquals(117833199518751L, item.aid)
        assertEquals(12345L, item.play)
    }

    @Test
    fun loginContractsParseQrNavAndCookies() {
        val generated = BiliLoginMappers.parseQrGenerate(
            envelope("""{"code":0,"message":"OK","data":{"url":"https://account.bilibili.com/scan?k=1","qrcode_key":"key-1"}}"""),
        )
        assertEquals("key-1", generated.qrCodeKey)

        val poll = BiliLoginMappers.parseQrPoll(
            envelope("""{"code":0,"message":"OK","data":{"code":0,"message":"成功","url":"https://www.bilibili.com/?DedeUserID=42&SESSDATA=sess%2C1&bili_jct=csrf&Expires=1","refresh_token":"refresh-1"}}"""),
        )
        assertEquals(0, poll.code)
        assertEquals("refresh-1", poll.refreshToken)
        val cookies = QrLoginCookieParser.parse(
            setCookieHeaders = listOf(
                "SESSDATA=sess%2C1; Path=/; HttpOnly",
                "bili_jct=csrf; Path=/",
                "DedeUserID=42; Path=/",
                "DedeUserID__ckMd5=md5; Path=/",
                "unrelated=ignored; Path=/",
            ),
            redirectUrl = poll.url,
        )
        assertEquals("sess%2C1", cookies["SESSDATA"])
        assertEquals("csrf", cookies["bili_jct"])
        assertEquals("42", cookies["DedeUserID"])
        assertFalse(cookies.containsKey("unrelated"))

        val nav = BiliLoginMappers.parseNav(
            envelope("""{"code":0,"message":"OK","data":{"isLogin":true,"mid":42,"uname":"测试用户","face":"//i0.hdslb.com/face/f.jpg"}}"""),
        )
        assertTrue(nav.isLogin)
        assertEquals(42L, nav.mid)
        assertEquals("测试用户", nav.uname)
        assertEquals("https://i0.hdslb.com/face/f.jpg", nav.face)
    }

    @Test
    fun qrWriterProducesMinimalMatrixForZeroSizeRequest() {
        val matrix = QRCodeWriter().encode("https://account.bilibili.com/scan?k=1", BarcodeFormat.QR_CODE, 0, 0)
        assertTrue(matrix.width in 21..177)
        assertEquals(matrix.width, matrix.height)
        var darkModules = 0
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) darkModules++
            }
        }
        assertTrue(darkModules > 0)
    }

    @Test
    fun danmakuCodecDecodesKnownFieldsAndSkipsUnknown() {
        val segment = ProtoWriter().apply {
            writeMessage(1) {
                writeInt64(1, 9007199254740993L)
                writeInt64(2, 1234L)
                writeInt32(3, 1)
                writeInt32(5, 0xFF0000)
                writeString(6, "hash")
                writeString(7, "弹幕内容")
                writeInt64(8, 1700000000L)
                writeInt32(9, 5)
                writeInt32(11, 0)
                writeString(99, "unknown")
            }
            writeInt32(2, 7)
        }.toByteArray()
        val items = DanmakuProtoCodec.decodeSegment(segment)
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals(9007199254740993L, item.id)
        assertEquals(1234L, item.progressMs)
        assertEquals(1, item.mode)
        assertEquals(0xFF0000, item.color)
        assertEquals("弹幕内容", item.content)
        assertEquals(1700000000L, item.ctime)
        assertEquals(5, item.weight)
    }

    @Test
    fun danmakuCodecRejectsOversizedPayloadAndTruncatedVarint() {
        assertFailsWith<RpcProtocolException> {
            DanmakuProtoCodec.decodeSegment(ByteArray(16), DanmakuProtoCodec.Limits(maxPayloadBytes = 8))
        }
        assertFailsWith<RpcProtocolException> {
            DanmakuProtoCodec.decodeSegment(byteArrayOf(0x0A, 0x7F.toByte(), 0x01))
        }
    }
}
