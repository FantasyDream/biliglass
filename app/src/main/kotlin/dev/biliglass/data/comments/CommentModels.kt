package dev.biliglass.data.comments

import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ProtoDescriptor
import dev.biliglass.data.network.ProtoReader
import dev.biliglass.data.network.ProtoWriter
import dev.biliglass.data.network.RpcMethod
import dev.biliglass.data.network.RpcProtocolException
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class CommentSort(val label: String, val mode: Int) {
    Hot("最热", 3),
    Time("最新", 2),
}

enum class CommentFilter(val label: String) {
    All("全部"),
    Up("UP主"),
    Vip("VIP"),
    Links("含链接"),
}

@Serializable
data class UploadedCommentImage(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Double = 0.0,
) {
    fun toWireJson(): JsonObject = buildJsonObject {
        put("img_src", JsonPrimitive(url))
        put("img_width", JsonPrimitive(width))
        put("img_height", JsonPrimitive(height))
        put("img_size", JsonPrimitive(sizeBytes))
    }
}

data class CommentMember(
    val mid: Long,
    val uname: String,
    val face: String?,
    val isVip: Boolean = false,
    val level: Int = 0,
)

data class CommentItem(
    val rpid: Long,
    val oid: Long,
    val mid: Long,
    val root: Long,
    val parent: Long,
    val dialog: Long = 0L,
    val ctime: Long,
    val like: Long,
    val member: CommentMember,
    val message: String,
    val pictures: List<String> = emptyList(),
    val replyCount: Int = 0,
    val replies: List<CommentItem> = emptyList(),
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val isUp: Boolean = false,
    val isUpTop: Boolean = false,
    val isVip: Boolean = false,
    val hasLink: Boolean = false,
    val translatedMessage: String? = null,
    val replyType: Int = 1,
)

data class CommentPage(
    val items: List<CommentItem> = emptyList(),
    val topItems: List<CommentItem> = emptyList(),
    val count: Long = 0L,
    val nextOffset: String? = null,
    val hasMore: Boolean = false,
    val upMid: Long? = null,
    val inputDisabled: Boolean = false,
    val inputHint: String? = null,
    val sortTitle: String? = null,
)

data class CommentReplyPage(
    val root: CommentItem? = null,
    val items: List<CommentItem> = emptyList(),
    val page: Int = 1,
    val size: Int = 30,
    val count: Long = 0L,
    val hasMore: Boolean = false,
)

data class CommentQueryState(
    val oid: Long,
    val type: Int = 1,
    val sort: CommentSort = CommentSort.Hot,
    val filter: CommentFilter = CommentFilter.All,
    val targetMid: Long? = null,
)

data class AntiFraudResult(
    val visibleAnonymously: Boolean?,
    val visibleLoggedIn: Boolean?,
    val shadowBanned: Boolean,
    val conclusion: String,
)

object CommentProjector {
    private val linkRegex = Regex(
        "https?://[^\\s]+|(?:www\\.)?b23\\.tv/[A-Za-z0-9]+",
        RegexOption.IGNORE_CASE,
    )

    fun containsLink(message: String): Boolean = linkRegex.containsMatchIn(message)

    fun filter(
        items: List<CommentItem>,
        filter: CommentFilter,
        targetMid: Long? = null,
    ): List<CommentItem> = when (filter) {
        CommentFilter.All -> items
        CommentFilter.Up -> items.filter { it.isUp }
        CommentFilter.Vip -> items.filter { it.isVip }
        CommentFilter.Links -> items.filter { it.hasLink }
    }

    fun filterFor(query: CommentQueryState, items: List<CommentItem>): List<CommentItem> =
        filterReplies(dedupe(items), query.filter, query.targetMid)

    fun filterReplies(
        replies: List<CommentItem>,
        filter: CommentFilter,
        targetMid: Long? = null,
    ): List<CommentItem> {
        val selected = when (filter) {
            CommentFilter.All -> replies
            CommentFilter.Up -> replies.filter { it.isUp }
            CommentFilter.Vip -> replies.filter { it.isVip }
            CommentFilter.Links -> replies.filter { it.hasLink }
        }
        return if (targetMid != null && targetMid > 0L) {
            selected.filter { it.member.mid == targetMid }
        } else {
            selected
        }
    }

    fun dedupe(items: List<CommentItem>): List<CommentItem> {
        val seenRoots = linkedSetOf<Long>()
        val result = mutableListOf<CommentItem>()
        items.forEach { item ->
            if (!seenRoots.add(item.rpid)) return@forEach
            val seenReplies = linkedSetOf<Long>()
            val mergedReplies = item.replies.filter { seenReplies.add(it.rpid) }
            result += item.copy(replies = mergedReplies)
        }
        return result
    }

    fun apply(page: CommentPage, query: CommentQueryState): CommentPage {
        val filteredTop = filterReplies(dedupe(page.topItems), query.filter, query.targetMid)
        val filteredItems = filterReplies(dedupe(page.items), query.filter, query.targetMid)
        val topIds = filteredTop.map { it.rpid }.toSet()
        return page.copy(
            topItems = filteredTop,
            items = filteredItems.filterNot { it.rpid in topIds },
        )
    }
}

object CommentMappers {
    fun parseMainPage(envelope: ApiEnvelope): CommentPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少评论主列表数据")
        val control = (data["control"] ?: data["subject_control"]) as? JsonObject
        val upper = data["upper"] as? JsonObject
        val upMid = upper?.optLong("mid")
            ?: data.optLong("up_mid")
            ?: control?.optLong("up_mid")
        val topItems = mutableListOf<CommentItem>()
        data.optArray("top_replies").forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            parseItem(obj, ownerMid = upMid, isUpTop = true)?.let(topItems::add)
        }
        val top = data["top"] as? JsonObject
        if (top != null && top.optLong("rpid") != null) {
            parseItem(top, ownerMid = upMid, isUpTop = true)?.let { parsed ->
                if (topItems.none { it.rpid == parsed.rpid }) topItems.add(parsed)
            }
        }
        val replies = data.optArray("replies").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseItem(obj, ownerMid = upMid)
        }
        val cursor = data["cursor"] as? JsonObject
        val pagination = (cursor?.get("pagination_reply") as? JsonObject)
            ?: (data["pagination_reply"] as? JsonObject)
        val nextOffset = pagination?.optString("next_offset")?.takeIf { it.isNotBlank() }
        val isEnd = cursor?.optBool("is_end") ?: (nextOffset == null)
        val count = cursor?.optLong("all_count")
            ?: cursor?.optLong("allCount")
            ?: control?.optLong("count")
            ?: (replies.size + topItems.size).toLong()
        val inputDisabled = control?.optBool("input_disable") ?: false
        val inputHint = control?.optString("root_input_text")?.takeIf { it.isNotBlank() }
            ?: control?.optString("root_text")?.takeIf { it.isNotBlank() }
            ?: control?.optString("show_text")?.takeIf { it.isNotBlank() }
        val sortTitle = cursor?.optString("mode_text")?.takeIf { it.isNotBlank() }
            ?: control?.optString("show_text")?.takeIf { it.isNotBlank() }
            ?: control?.optString("title")?.takeIf { it.isNotBlank() }
        val hasMore = !isEnd && nextOffset != null
        return CommentPage(
            items = replies,
            topItems = topItems,
            count = count,
            nextOffset = nextOffset,
            hasMore = hasMore,
            upMid = upMid,
            inputDisabled = inputDisabled,
            inputHint = inputHint,
            sortTitle = sortTitle,
        )
    }

    fun parseReplyList(envelope: ApiEnvelope, page: Int, pageSize: Int): CommentReplyPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少楼中楼数据")
        val pageObj = data["page"] as? JsonObject
        val upper = data["upper"] as? JsonObject
        val ownerMid = upper?.optLong("mid") ?: data.optLong("up_mid")
        val rootObj = data["root"] as? JsonObject
        val root = rootObj?.let { parseItem(it, ownerMid = ownerMid) }
        val items = data.optArray("replies").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseItem(obj, ownerMid = ownerMid, replyType = root?.replyType ?: 1)
        }
        val count = pageObj?.optLong("count") ?: items.size.toLong()
        val currentPage = pageObj?.optLong("num")?.toInt() ?: page
        val size = pageObj?.optLong("size")?.toInt() ?: pageSize
        val hasMore = when {
            size <= 0 -> false
            count > 0L -> currentPage * size < count
            else -> items.size >= size
        }
        return CommentReplyPage(
            root = root,
            items = items,
            page = currentPage,
            size = size,
            count = count,
            hasMore = hasMore,
        )
    }

    fun parseLegacyPage(envelope: ApiEnvelope): CommentPage {
        val dto = BiliContractMappers.parseReplyPage(envelope)
        val items = dto.replies.map { reply ->
            CommentItem(
                rpid = reply.rpid,
                oid = reply.oid,
                mid = reply.mid,
                root = reply.root,
                parent = reply.parent,
                ctime = reply.ctime,
                like = reply.like,
                member = CommentMember(
                    mid = reply.member.mid,
                    uname = reply.member.uname,
                    face = reply.member.face,
                    isVip = false,
                ),
                message = reply.message,
                pictures = reply.pictures,
                replyCount = reply.replyCount,
                replies = reply.replies.map(::fromDto),
                isVip = false,
                hasLink = CommentProjector.containsLink(reply.message),
            )
        }
        return CommentPage(
            items = items,
            count = dto.count,
            hasMore = dto.page * dto.size < dto.count,
        )
    }

    private fun fromDto(reply: dev.biliglass.data.contract.ReplyDto): CommentItem = CommentItem(
        rpid = reply.rpid,
        oid = reply.oid,
        mid = reply.mid,
        root = reply.root,
        parent = reply.parent,
        ctime = reply.ctime,
        like = reply.like,
        member = CommentMember(
            mid = reply.member.mid,
            uname = reply.member.uname,
            face = reply.member.face,
        ),
        message = reply.message,
        pictures = reply.pictures,
        replyCount = reply.replyCount,
        replies = reply.replies.map(::fromDto),
        hasLink = CommentProjector.containsLink(reply.message),
    )

    fun parseAddedReply(envelope: ApiEnvelope, ownerMid: Long? = null): CommentItem? {
        val data = envelope.data as? JsonObject ?: return null
        val replyObj = data["reply"] as? JsonObject ?: data.takeIf { it.optLong("rpid") != null }
        return replyObj?.let { parseItem(it, ownerMid = ownerMid) }
    }

    fun parseItem(
        obj: JsonObject,
        ownerMid: Long? = null,
        isUpTop: Boolean = false,
        replyType: Int = 1,
    ): CommentItem? {
        val rpid = obj.optLong("rpid") ?: obj.optLong("id") ?: return null
        if (rpid <= 0L) return null
        val memberObj = obj["member"] as? JsonObject
        val contentObj = obj["content"] as? JsonObject
        val mid = obj.optLong("mid") ?: memberObj?.optLong("mid") ?: 0L
        val memberMid = memberObj?.optLong("mid") ?: mid
        val vipObj = memberObj?.get("vip") as? JsonObject
        val vipType = vipObj?.optLong("vipType")
            ?: vipObj?.optLong("vip_type")
            ?: memberObj?.optLong("vip_type")
            ?: 0L
        val vipStatus = vipObj?.optLong("vipStatus")
            ?: vipObj?.optLong("vip_status")
            ?: vipObj?.optLong("status")
            ?: memberObj?.optLong("vip_status")
            ?: 0L
        val isVip = vipType > 0L || vipStatus == 1L
        val levelObj = memberObj?.get("level_info") as? JsonObject
        val level = levelObj?.optLong("current_level")?.toInt() ?: 0
        val message = contentObj?.optString("message").orEmpty()
        val pictures = contentObj?.optArray("pictures")?.mapNotNull { element ->
            val picture = element as? JsonObject ?: return@mapNotNull null
            normalizeMediaUrl(picture.optString("img_src") ?: picture.optString("url"))
        }.orEmpty()
        val urls = contentObj?.get("urls") as? JsonObject
        val hasLink = CommentProjector.containsLink(message) || (urls != null && urls.isNotEmpty())
        val nested = obj.optArray("replies").mapNotNull { element ->
            val reply = element as? JsonObject ?: return@mapNotNull null
            parseItem(reply, ownerMid = ownerMid, replyType = replyType)
        }
        val control = obj["reply_control"] as? JsonObject
        val action = control?.optLong("action") ?: obj.optLong("action") ?: 0L
        val disliked = action == 2L || control?.optLong("dislike") == 1L || obj.optLong("dislike") == 1L
        val upTop = isUpTop || control?.optBool("is_up_top") == true || obj.optBool("is_up_top") ||
            obj.optBool("up_top")
        return CommentItem(
            rpid = rpid,
            oid = obj.optLong("oid") ?: obj.optLong("oid_str") ?: 0L,
            mid = mid,
            root = obj.optLong("root") ?: 0L,
            parent = obj.optLong("parent") ?: 0L,
            dialog = obj.optLong("dialog") ?: 0L,
            ctime = obj.optLong("ctime") ?: 0L,
            like = obj.optLong("like") ?: 0L,
            member = CommentMember(
                mid = memberMid,
                uname = memberObj?.optString("uname").orEmpty(),
                face = normalizeMediaUrl(memberObj?.optString("avatar") ?: memberObj?.optString("face")),
                isVip = isVip,
                level = level,
            ),
            message = message,
            pictures = pictures,
            replyCount = obj.optLong("rcount")?.toInt() ?: obj.optLong("count")?.toInt() ?: 0,
            replies = nested,
            liked = action == 1L,
            disliked = disliked,
            isUp = ownerMid != null && ownerMid > 0L && mid == ownerMid,
            isUpTop = upTop,
            isVip = isVip,
            hasLink = hasLink,
            replyType = obj.optLong("type")?.toInt() ?: replyType,
        )
    }

    private fun JsonObject.optString(key: String): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asStringOrNull()
    }

    private fun JsonObject.optLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asExactLong()
    }

    private fun JsonObject.optBool(key: String): Boolean {
        val value = this[key] ?: return false
        if (value is JsonNull) return false
        val primitive = value as? JsonPrimitive ?: return false
        return primitive.content.equals("true", ignoreCase = true) || primitive.content == "1"
    }

    private fun JsonObject.optArray(key: String): List<JsonElement> {
        val value = this[key] ?: return emptyList()
        if (value is JsonNull) return emptyList()
        return (value as? JsonArray) ?: emptyList()
    }
}

/**
 * Hand-written protobuf codec for bilibili.main.community.reply.v1.Reply/TranslateReply.
 * Field numbers come from PiliPlus's generated v1.pb.dart/v1.pbjson.dart descriptors.
 */
object ReplyTranslationProto {
    val method: RpcMethod = RpcMethod(
        path = "/bilibili.main.community.reply.v1.Reply/TranslateReply",
        requestType = ProtoDescriptor(
            fullName = "bilibili.main.community.reply.v1.TranslateReplyReq",
            source = "PiliPlus/lib/grpc/bilibili/main/community/reply/v1.pbjson.dart",
        ),
        responseType = ProtoDescriptor(
            fullName = "bilibili.main.community.reply.v1.TranslateReplyResp",
            source = "PiliPlus/lib/grpc/bilibili/main/community/reply/v1.pbjson.dart",
        ),
        readOnly = true,
    )

    fun encodeRequest(type: Long, oid: Long, rpids: List<Long>): ByteArray =
        ProtoWriter().apply {
            if (type != 0L) writeInt64(1, type)
            if (oid != 0L) writeInt64(2, oid)
            rpids.forEach { writeInt64(3, it) }
        }.toByteArray()

    fun decodeResponse(bytes: ByteArray): Map<Long, String> {
        val result = linkedMapOf<Long, String>()
        val reader = ProtoReader(bytes)
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            if (field == 1 && wireType == 2) {
                val entry = reader.readMessage()
                var key = 0L
                var message: String? = null
                while (entry.hasNext()) {
                    val (entryField, entryWire) = entry.readTag()
                    when {
                        entryField == 1 && entryWire == 0 -> key = entry.readVarint()
                        entryField == 2 && entryWire == 2 -> message = decodeReplyInfo(entry.readBytes())
                        else -> entry.skip(entryWire)
                    }
                }
                if (key != 0L && !message.isNullOrBlank()) result[key] = message
            } else {
                reader.skip(wireType)
            }
        }
        return result
    }

    private fun decodeReplyInfo(bytes: ByteArray): String? {
        val reader = ProtoReader(bytes)
        var original: String? = null
        var translated: String? = null
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            when {
                field == 12 && wireType == 2 -> original = decodeContent(reader.readBytes())
                field == 17 && wireType == 2 -> translated = decodeContent(reader.readBytes())
                else -> reader.skip(wireType)
            }
        }
        return translated ?: original
    }

    private fun decodeContent(bytes: ByteArray): String? {
        val reader = ProtoReader(bytes)
        var message: String? = null
        while (reader.hasNext()) {
            val (field, wireType) = reader.readTag()
            if (field == 1 && wireType == 2) {
                message = reader.readString()
            } else {
                reader.skip(wireType)
            }
        }
        return message
    }
}
