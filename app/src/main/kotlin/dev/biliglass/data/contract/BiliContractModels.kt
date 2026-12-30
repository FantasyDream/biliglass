package dev.biliglass.data.contract

import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ProtoReader
import dev.biliglass.data.network.ProtoWriter
import dev.biliglass.data.network.RpcProtocolException
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

class ContractParseException(message: String) : Exception(message)

sealed interface FeedGoto {
    data object Av : FeedGoto
    data object Pgc : FeedGoto
    data object Live : FeedGoto
    data class Unknown(val raw: String) : FeedGoto

    companion object {
        fun fromWire(raw: String): FeedGoto = when (raw) {
            "av" -> Av
            "pgc" -> Pgc
            "live" -> Live
            else -> Unknown(raw)
        }
    }
}

data class OwnerDto(
    val mid: Long,
    val name: String,
    val face: String?,
)

data class StatDto(
    val view: Long,
    val danmaku: Long,
    val reply: Long,
    val favorite: Long,
    val coin: Long,
    val share: Long,
    val like: Long,
)

data class RcmdItemDto(
    val id: Long,
    val bvid: String?,
    val cid: Long? = null,
    val goto: FeedGoto,
    val title: String,
    val pic: String?,
    val durationSeconds: Long?,
    val owner: OwnerDto?,
    val stat: StatDto?,
    val pubdate: Long? = null,
)

data class RcmdPageDto(
    val items: List<RcmdItemDto>,
)

data class ReplyMemberDto(
    val mid: Long,
    val uname: String,
    val face: String?,
)

data class ReplyDto(
    val rpid: Long,
    val oid: Long,
    val mid: Long,
    val root: Long,
    val parent: Long,
    val ctime: Long,
    val like: Long,
    val member: ReplyMemberDto,
    val message: String,
    val pictures: List<String>,
    val replyCount: Int,
    val replies: List<ReplyDto> = emptyList(),
)

data class ReplyPageDto(
    val page: Int,
    val size: Int,
    val count: Long,
    val replies: List<ReplyDto>,
)

data class SearchItemDto(
    val aid: Long?,
    val bvid: String?,
    val title: String,
    val pic: String?,
    val durationSeconds: Long?,
    val author: String?,
    val mid: Long?,
    val play: Long,
    val danmaku: Long,
    val description: String?,
    val pubdate: Long?,
)

data class SearchPageDto(
    val page: Int,
    val numPages: Int,
    val numResults: Int,
    val items: List<SearchItemDto>,
)

data class VideoPageDto(
    val cid: Long,
    val page: Int,
    val part: String,
    val durationSeconds: Long?,
    val width: Int? = null,
    val height: Int? = null,
)

data class VideoDetailDto(
    val bvid: String,
    val aid: Long,
    val cid: Long?,
    val title: String,
    val desc: String,
    val owner: OwnerDto,
    val pages: List<VideoPageDto>,
    val stat: StatDto?,
    val publishedAtSec: Long? = null,
    val durationSec: Long? = null,
    val pic: String? = null,
    val interactionGraphVersion: Long? = null,
)

sealed interface HistoryBusiness {
    data object Archive : HistoryBusiness
    data object Pgc : HistoryBusiness
    data object Live : HistoryBusiness
    data class Unknown(val raw: String) : HistoryBusiness

    companion object {
        fun fromWire(raw: String): HistoryBusiness = when (raw) {
            "archive" -> Archive
            "pgc" -> Pgc
            "live" -> Live
            else -> Unknown(raw)
        }
    }
}

data class HistoryCursorDto(
    val max: Long,
    val min: Long,
    val viewAt: Long,
)

data class HistoryItemDto(
    val oid: Long,
    val bvid: String?,
    val business: HistoryBusiness,
    val title: String,
    val cover: String?,
    val durationSeconds: Long?,
    val progressSeconds: Long,
    val authorMid: Long?,
    val authorName: String?,
    val viewedAt: Long,
    val page: Int?,
    val cid: Long?,
    val kid: String? = null,
    val epid: Long? = null,
    val seasonId: Long? = null,
)

data class HistoryListDto(
    val cursor: HistoryCursorDto,
    val items: List<HistoryItemDto>,
    val hasMore: Boolean,
)

data class PlayUrlResourceDto(
    val order: Int,
    val lengthMs: Long,
    val sizeBytes: Long,
    val url: String,
    val backupUrls: List<String>,
)

data class PlayUrlDto(
    val quality: Int,
    val format: String,
    val timeLengthMs: Long,
    val acceptQuality: List<Int>,
    val resources: List<PlayUrlResourceDto>,
    val dashPresent: Boolean,
)

/**
 * Minimal, field-focused mappers for the four read/write operations plus playurl. The JSON
 * contract samples under app/src/test/resources/contracts are redacted and frozen before A10
 * connects real repositories.
 */
object BiliContractMappers {
    fun parseRcmdPage(envelope: ApiEnvelope): RcmdPageDto {
        val data = envelope.data.requireObject("data")
        val items = data.arrayOrEmpty("item").map { element ->
            parseRcmdItem(element.requireObject("data.item[]"))
        }
        return RcmdPageDto(items)
    }

    fun parsePopularPage(envelope: ApiEnvelope): RcmdPageDto {
        val data = envelope.data.requireObject("data")
        val items = data.arrayOrEmpty("list").map { element ->
            val item = element.requireObject("data.list[]")
            parseRcmdItem(item, gotoDefault = "av", idKey = "aid")
        }
        return RcmdPageDto(items)
    }

    fun parseReplyPage(envelope: ApiEnvelope): ReplyPageDto {
        val data = envelope.data.requireObject("data")
        val page = data.optObject("page")
        val replies = data.arrayOrEmpty("replies").map { element ->
            parseReply(element.requireObject("data.replies[]"))
        }
        return ReplyPageDto(
            page = page?.optLong("num")?.toIntExact("page.num") ?: 1,
            size = page?.optLong("size")?.toIntExact("page.size") ?: replies.size,
            count = page?.optLong("count") ?: replies.size.toLong(),
            replies = replies,
        )
    }

    fun parseSearchPage(envelope: ApiEnvelope): SearchPageDto {
        val data = envelope.data.requireObject("data")
        val items = data.arrayOrEmpty("result").mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            SearchItemDto(
                aid = item.optLong("aid"),
                bvid = item.optString("bvid")?.takeIf { it.isNotBlank() },
                title = stripSearchHighlight(item.optString("title").orEmpty()),
                pic = normalizeMediaUrl(item.optString("pic")),
                durationSeconds = parseDurationSeconds(item.optString("duration")),
                author = item.optString("author"),
                mid = item.optLong("mid"),
                play = item.optLong("play") ?: 0L,
                danmaku = item.optLong("danmaku") ?: 0L,
                description = item.optString("description")?.let(::stripSearchHighlight),
                pubdate = item.optLong("pubdate"),
            )
        }
        return SearchPageDto(
            page = data.optLong("page")?.toIntExact("page") ?: 1,
            numPages = data.optLong("numPages")?.toIntExact("numPages") ?: 1,
            numResults = data.optLong("numResults")?.toIntExact("numResults") ?: items.size,
            items = items,
        )
    }

    fun parseVideoDetail(envelope: ApiEnvelope): VideoDetailDto {
        val data = envelope.data.requireObject("data")
        val owner = parseOwner(data.requireObjectField("owner"))
        val title = data.requireString("title")
        val rawPages = data.arrayOrEmpty("pages")
        val rootDimension = data.optObject("dimension")
        val pages = rawPages.map { element ->
            val page = element.requireObject("data.pages[]")
            val number = page.requireLong("page").toIntExact("page")
            val dimension = page.optObject("dimension") ?: rootDimension
            val rotated = dimension?.optLong("rotate") == 1L
            val rawWidth = dimension?.optLong("width")
            val rawHeight = dimension?.optLong("height")
            VideoPageDto(
                cid = page.requireLong("cid"),
                page = number,
                part = page.optString("part").orEmpty().ifBlank {
                    if (rawPages.size == 1) title else "P$number"
                },
                durationSeconds = page.optLong("duration"),
                width = (if (rotated) rawHeight else rawWidth)?.toIntExact("dimension.width"),
                height = (if (rotated) rawWidth else rawHeight)?.toIntExact("dimension.height"),
            )
        }
        return VideoDetailDto(
            bvid = data.requireString("bvid"),
            aid = data.requireLong("aid"),
            cid = data.optLong("cid"),
            title = title,
            desc = data.optString("desc").orEmpty(),
            owner = owner,
            pages = pages,
            stat = data.optObject("stat")?.let(::parseStat),
            publishedAtSec = data.optLong("pubdate"),
            durationSec = data.optLong("duration"),
            pic = normalizeMediaUrl(data.optString("pic")),
            interactionGraphVersion = data.optObject("interaction")?.optLong("graph_version")
                ?: data.optObject("rights")?.optLong("interaction")?.takeIf { it > 0L },
        )
    }

    fun parseHistoryList(envelope: ApiEnvelope): HistoryListDto {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少对象字段: data")
        val cursorObj = (data["cursor"] as? JsonObject)
            ?: JsonObject(emptyMap())
        val cursor = HistoryCursorDto(
            max = cursorObj.optLongLenient("max") ?: 0L,
            min = cursorObj.optLongLenient("min") ?: 0L,
            viewAt = cursorObj.optLongLenient("view_at") ?: 0L,
        )
        val rawList = data["list"] as? JsonArray
        // Real accounts can contain mixed entries (live, article, courses, deleted videos) whose
        // `history` object omits fields required by the archive shape. Parse each entry defensively
        // so one malformed item never turns the whole history page into "数据解析失败".
        val items = rawList.orEmpty().mapNotNull { element ->
            runCatching { parseHistoryItem(element as? JsonObject ?: return@runCatching null) }.getOrNull()
        }
        return HistoryListDto(cursor = cursor, items = items, hasMore = items.isNotEmpty())
    }

    private fun parseHistoryItem(item: JsonObject): HistoryItemDto? {
        val history = item["history"] as? JsonObject
        val oid = history?.optLongLenient("oid")
            ?: item.optLongLenient("oid")
            ?: item.optLongLenient("aid")
            ?: item.optLongLenient("cid")
            ?: return null
        val rawBusiness = history?.optString("business")
            ?: item.optString("business")
            ?: item.optString("type")
            ?: "archive"
        val title = item.optString("title")
            ?: history?.optString("title")
            ?: item.optString("show_title")
            ?: ""
        val page = history?.optLongLenient("page")?.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else null }
        return HistoryItemDto(
            oid = oid,
            bvid = history?.optString("bvid") ?: item.optString("bvid"),
            business = HistoryBusiness.fromWire(rawBusiness.ifBlank { "archive" }),
            title = title,
            cover = item.optString("cover") ?: history?.optString("cover"),
            durationSeconds = item.optLongLenient("duration") ?: history?.optLongLenient("duration"),
            progressSeconds = item.optLongLenient("progress") ?: 0L,
            authorMid = item.optLongLenient("author_mid") ?: history?.optLongLenient("author_mid"),
            authorName = item.optString("author_name") ?: history?.optString("author_name"),
            viewedAt = item.optLongLenient("view_at") ?: 0L,
            page = page,
            cid = history?.optLongLenient("cid"),
            kid = item.optString("kid") ?: history?.optString("kid"),
            epid = history?.optLongLenient("epid"),
            seasonId = history?.optLongLenient("season_id"),
        )
    }

    private fun JsonObject.optLongLenient(key: String): Long? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        val primitive = value as? kotlinx.serialization.json.JsonPrimitive ?: return null
        return primitive.content.trim().toLongOrNull()
    }

    fun parseHistoryReport(envelope: ApiEnvelope): Unit {
        if (envelope.code != 0) throw ContractParseException("观看记录上报业务码异常: ${envelope.code}")
    }

    fun parsePlayUrl(envelope: ApiEnvelope): PlayUrlDto {
        val data = envelope.data.requireObject("data")
        val qualities = data.arrayOrEmpty("accept_quality").map { element ->
            element.asExactLong()?.toIntExact("accept_quality") ?: throw ContractParseException("accept_quality 不是整数")
        }
        val resources = data.arrayOrEmpty("durl").map { element ->
            val durl = element.requireObject("data.durl[]")
            PlayUrlResourceDto(
                order = durl.optLong("order")?.toIntExact("order") ?: 0,
                lengthMs = durl.optLong("length") ?: 0L,
                sizeBytes = durl.requireLong("size"),
                url = durl.requireString("url"),
                backupUrls = durl.arrayOrEmpty("backup_url").mapNotNull { it.asStringOrNull() },
            )
        }
        return PlayUrlDto(
            quality = data.requireLong("quality").toIntExact("quality"),
            format = data.optString("format").orEmpty(),
            timeLengthMs = data.requireLong("timelength"),
            acceptQuality = qualities,
            resources = resources,
            dashPresent = data["dash"] is JsonObject,
        )
    }

    private fun parseRcmdItem(
        item: JsonObject,
        gotoDefault: String? = null,
        idKey: String = "id",
    ): RcmdItemDto =
        RcmdItemDto(
            id = item.requireLong(idKey),
            bvid = item.optString("bvid"),
            cid = item.optLong("cid"),
            goto = FeedGoto.fromWire(gotoDefault ?: item.requireString("goto")),
            title = item.requireString("title"),
            pic = normalizeMediaUrl(item.optString("pic")),
            durationSeconds = item.optLong("duration"),
            owner = item.optObject("owner")?.let(::parseOwner),
            stat = item.optObject("stat")?.let(::parseStat),
            pubdate = item.optLong("pubdate"),
        )

    private fun parseReply(reply: JsonObject): ReplyDto {
        val member = reply.requireObjectField("member")
        val content = reply.requireObjectField("content")
        val pictures = content.arrayOrEmpty("pictures").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            normalizeMediaUrl(obj.optString("img_src"))
        }
        return ReplyDto(
            rpid = reply.requireLong("rpid"),
            oid = reply.optLong("oid") ?: 0L,
            mid = reply.optLong("mid") ?: member.optLong("mid") ?: 0L,
            root = reply.optLong("root") ?: 0L,
            parent = reply.optLong("parent") ?: 0L,
            ctime = reply.optLong("ctime") ?: 0L,
            like = reply.optLong("like") ?: 0L,
            member = ReplyMemberDto(
                mid = member.optLong("mid") ?: reply.optLong("mid") ?: 0L,
                uname = member.optString("uname").orEmpty(),
                face = normalizeMediaUrl(member.optString("avatar") ?: member.optString("face")),
            ),
            message = content.optString("message").orEmpty(),
            pictures = pictures,
            replyCount = reply.optLong("rcount")?.toIntExact("rcount") ?: 0,
            replies = reply.arrayOrEmpty("replies").mapNotNull { element ->
                (element as? JsonObject)?.let(::parseReply)
            },
        )
    }

    private fun parseOwner(owner: JsonObject): OwnerDto =
        OwnerDto(
            mid = owner.requireLong("mid"),
            name = owner.requireString("name"),
            face = normalizeMediaUrl(owner.optString("face")),
        )

    private fun parseStat(stat: JsonObject): StatDto =
        StatDto(
            view = stat.optLong("view") ?: 0L,
            danmaku = stat.optLong("danmaku") ?: 0L,
            reply = stat.optLong("reply") ?: 0L,
            favorite = stat.optLong("favorite") ?: 0L,
            coin = stat.optLong("coin") ?: 0L,
            share = stat.optLong("share") ?: 0L,
            like = stat.optLong("like") ?: 0L,
        )

    private fun JsonElement?.requireObject(field: String): JsonObject =
        this as? JsonObject ?: throw ContractParseException("缺少对象字段: $field")

    private fun JsonObject.requireObjectField(key: String): JsonObject {
        val value = this[key] ?: throw ContractParseException("缺少对象字段: $key")
        if (value is JsonNull) throw ContractParseException("缺少对象字段: $key")
        return value as? JsonObject ?: throw ContractParseException("字段 $key 不是对象")
    }

    private fun JsonObject.optObject(key: String): JsonObject? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value as? JsonObject ?: throw ContractParseException("字段 $key 不是对象")
    }

    private fun JsonObject.arrayOrEmpty(key: String): List<JsonElement> {
        val value = this[key] ?: return emptyList()
        if (value is JsonNull) return emptyList()
        val array = value as? JsonArray ?: throw ContractParseException("字段 $key 不是数组")
        return array
    }

    private fun JsonObject.requireString(key: String): String =
        optString(key)?.takeIf { it.isNotBlank() } ?: throw ContractParseException("缺少字符串字段: $key")

    private fun JsonObject.optString(key: String): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asStringOrNull()
    }

    private fun JsonObject.requireLong(key: String): Long =
        optLong(key) ?: throw ContractParseException("缺少整数字段: $key")

    private fun JsonObject.optLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asExactLong() ?: throw ContractParseException("字段 $key 不是精确整数")
    }

    private fun Long.toIntExact(field: String): Int {
        if (this !in Int.MIN_VALUE..Int.MAX_VALUE) throw ContractParseException("字段 $field 超出 Int 范围")
        return toInt()
    }
}

/** Traceable hand-written ViewReq codec, field numbers derived from PiliPlus viewunite v1.pb.dart. */
object BiliProtoContracts {
    fun encodeViewReq(aid: Long = 0L, bvid: String = ""): ByteArray =
        ProtoWriter().apply {
            if (aid != 0L) writeInt64(1, aid)
            if (bvid.isNotEmpty()) writeString(2, bvid)
        }.toByteArray()

    data class ViewReqSnapshot(val aid: Long, val bvid: String)

    fun decodeViewReq(bytes: ByteArray): ViewReqSnapshot {
        val reader = ProtoReader(bytes)
        var aid = 0L
        var bvid = ""
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            when {
                field == 1 && wireType == 0 -> aid = reader.readVarint()
                field == 2 && wireType == 2 -> bvid = reader.readString()
                else -> reader.skip(wireType)
            }
        }
        if (aid <= 0L && bvid.isEmpty()) throw RpcProtocolException("ViewReq 缺少 aid/bvid")
        return ViewReqSnapshot(aid, bvid)
    }
}

internal fun parseContractEnvelope(body: String): ApiEnvelope {
    val result = dev.biliglass.data.network.ApiEnvelopeParser().parse(body, allowNullData = true)
    return when (result) {
        is dev.biliglass.data.network.ApiResult.Success -> result.value
        is dev.biliglass.data.network.ApiResult.Failure -> throw ContractParseException(
            "契约响应解析失败: ${result.error.diagnosticId ?: result.diagnostic}",
        )
    }
}

internal fun normalizeMediaUrl(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> "https://" + value.removePrefix("http://")
        else -> value
    }
}

private val HtmlTagPattern = Regex("<[^>]+>")

internal fun stripSearchHighlight(raw: String): String =
    HtmlTagPattern.replace(raw, "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .trim()

internal fun parseDurationSeconds(raw: String?): Long? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { return it }
    val parts = value.split(':').mapNotNull { it.trim().toLongOrNull() }
    if (parts.isEmpty() || parts.size > 3) return null
    return when (parts.size) {
        1 -> parts[0]
        2 -> parts[0] * 60 + parts[1]
        else -> parts[0] * 3600 + parts[1] * 60 + parts[2]
    }
}

