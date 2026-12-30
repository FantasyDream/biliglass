package dev.biliglass.data.danmaku

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.ProtoReader
import dev.biliglass.data.network.RpcProtocolException
import dev.biliglass.data.session.AccountRole
import kotlinx.serialization.Serializable

@Serializable
data class DanmakuItem(
    val id: Long,
    val progressMs: Long,
    val mode: Int,
    val color: Int,
    val content: String,
    val ctime: Long,
    val weight: Int,
    val pool: Int,
    val userHash: String = "",
    val fontSize: Int = 25,
    val userLevel: Int? = null,
    val isUp: Boolean = false,
    val isSelf: Boolean = false,
    val duplicateCount: Int = 1,
)

data class DanmakuPage(
    val cid: Long,
    val segmentIndex: Int,
    val items: List<DanmakuItem>,
    /** `DmSegMobileReply.state == 1` means the uploader closed danmaku for this video. */
    val state: Int = 0,
) {
    val closedByOwner: Boolean get() = state == 1
}

data class DecodedDanmakuSegment(
    val items: List<DanmakuItem>,
    val state: Int = 0,
)

/**
 * Hand-written decoder for the `DmSegMobileReply` / `DanmakuElem` protobuf schema used by
 * `/x/v2/dm/web/seg.so`. Unknown fields are skipped; item count and payload size are bounded.
 */
object DanmakuProtoCodec {
    data class Limits(
        val maxItems: Int = 6_000,
        val maxPayloadBytes: Int = 4 * 1024 * 1024,
    )

    fun decodeSegment(bytes: ByteArray, limits: Limits = Limits()): List<DanmakuItem> {
        return decodeSegmentReply(bytes, limits).items
    }

    fun decodeSegmentReply(bytes: ByteArray, limits: Limits = Limits()): DecodedDanmakuSegment {
        if (bytes.size > limits.maxPayloadBytes) {
            throw RpcProtocolException("弹幕段超过大小上限: ${bytes.size}")
        }
        val reader = ProtoReader(bytes)
        val items = ArrayList<DanmakuItem>()
        var state = 0
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            if (field == 1 && wireType == 2) {
                if (items.size >= limits.maxItems) {
                    throw RpcProtocolException("弹幕段条目超过上限: ${limits.maxItems}")
                }
                items.add(decodeElem(reader.readBytes()))
            } else if (field == 2 && wireType == 0) {
                state = reader.readVarint().toInt()
            } else {
                reader.skip(wireType)
            }
        }
        return DecodedDanmakuSegment(items = items, state = state)
    }

    private fun decodeElem(bytes: ByteArray): DanmakuItem {
        val reader = ProtoReader(bytes)
        var id = 0L
        var progress = 0L
        var mode = 1
        var fontSize = 25
        var color = 0xFFFFFF
        var userHash = ""
        var content = ""
        var ctime = 0L
        var weight = 0
        var pool = 0
        var duplicateCount = 1
        var isSelf = false
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            when {
                field == 1 && wireType == 0 -> id = reader.readVarint()
                field == 2 && wireType == 0 -> progress = reader.readVarint()
                field == 3 && wireType == 0 -> mode = reader.readVarint().toInt()
                field == 4 && wireType == 0 -> fontSize = reader.readVarint().toInt()
                field == 5 && wireType == 0 -> color = reader.readVarint().toInt()
                field == 6 && wireType == 2 -> userHash = reader.readString()
                field == 7 && wireType == 2 -> content = reader.readString()
                field == 8 && wireType == 0 -> ctime = reader.readVarint()
                field == 9 && wireType == 0 -> weight = reader.readVarint().toInt()
                field == 11 && wireType == 0 -> pool = reader.readVarint().toInt()
                field == 12 && wireType == 2 -> {
                    val idText = reader.readString()
                    if (id == 0L) id = idText.toLongOrNull() ?: 0L
                }
                field == 100 && wireType == 0 -> duplicateCount = reader.readVarint().toInt().coerceAtLeast(1)
                field == 101 && wireType == 0 -> isSelf = reader.readVarint() != 0L
                else -> reader.skip(wireType)
            }
        }
        return DanmakuItem(
            id = id,
            progressMs = progress.coerceAtLeast(0L),
            mode = mode,
            color = color and 0xFFFFFF,
            content = content,
            ctime = ctime,
            weight = weight,
            pool = pool,
            userHash = userHash,
            fontSize = fontSize.coerceAtLeast(1),
            userLevel = weight.takeIf { it > 0 },
            isSelf = isSelf,
            duplicateCount = duplicateCount,
        )
    }
}

class DanmakuRepository(
    private val api: ApiClient,
) {
    suspend fun loadSegment(
        cid: Long,
        segmentIndex: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<DanmakuPage> {
        if (cid <= 0L) {
            return ApiResult.Failure(
                error = DomainError.Unavailable("视频缺少 cid", diagnosticId = "missing-cid"),
                layer = FailureLayer.Protocol,
                diagnostic = "missing-cid",
            )
        }
        val safeSegmentIndex = segmentIndex.coerceAtLeast(1)
        val result = api.getBytes(
            role = role,
            path = "/x/v2/dm/web/seg.so",
            query = mapOf(
                "type" to "1",
                "oid" to cid.toString(),
                "segment_index" to safeSegmentIndex.toString(),
            ),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> try {
                val decoded = DanmakuProtoCodec.decodeSegmentReply(result.value)
                ApiResult.Success(
                    value = DanmakuPage(
                        cid = cid,
                        segmentIndex = safeSegmentIndex,
                        items = decoded.items,
                        state = decoded.state,
                    ),
                    httpStatus = result.httpStatus,
                )
            } catch (error: RpcProtocolException) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure(
                        message = "弹幕数据解析失败",
                        diagnosticId = "danmaku-protobuf",
                    ),
                    layer = FailureLayer.Protocol,
                    httpStatus = result.httpStatus,
                    diagnostic = "danmaku-protobuf",
                )
            }
        }
    }
}
