package dev.biliglass.data.library

import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.HistoryBusiness
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.watch.WatchProgress
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class HistoryCursor(
    val max: Long = 0L,
    val viewAt: Long = 0L,
) {
    fun encode(): String = "$max:$viewAt"

    companion object {
        fun decode(raw: String?): HistoryCursor? {
            val parts = raw?.split(':') ?: return null
            if (parts.size != 2) return null
            val max = parts[0].toLongOrNull() ?: return null
            val viewAt = parts[1].toLongOrNull() ?: return null
            return HistoryCursor(max, viewAt)
        }
    }
}

@Serializable
data class HistoryEntry(
    val oid: Long,
    val bvid: String? = null,
    val business: String = "archive",
    val title: String = "",
    val cover: String? = null,
    val durationSeconds: Long = 0L,
    val progressSeconds: Long = 0L,
    val authorMid: Long? = null,
    val authorName: String? = null,
    val viewedAt: Long = 0L,
    val page: Int? = null,
    val cid: Long? = null,
    val kid: String = "",
    val epid: Long? = null,
    val seasonId: Long? = null,
    val localPositionMs: Long? = null,
    val localDurationMs: Long? = null,
    val localUpdatedAt: Long? = null,
) {
    val deleteKey: String
        get() = if (kid.startsWith("${business}_")) kid else "${business}_$kid"
    val effectiveProgressMs: Long
        get() = if (progressSeconds < 0L) 0L else maxOf(progressSeconds * 1000L, localPositionMs ?: 0L)
    val effectiveDurationMs: Long
        get() = maxOf(durationSeconds * 1000L, localDurationMs ?: 0L)
}

@Serializable
data class HistoryTab(
    val type: String = "",
    val name: String = "",
)

@Serializable
data class HistoryPage(
    val items: List<HistoryEntry> = emptyList(),
    val cursor: HistoryCursor = HistoryCursor(),
    val hasMore: Boolean = false,
    val tabs: List<HistoryTab> = emptyList(),
)

@Serializable
data class LaterEntry(
    val aid: Long,
    val bvid: String? = null,
    val cid: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val durationSeconds: Long = 0L,
    val progressSeconds: Long = 0L,
    val authorMid: Long? = null,
    val authorName: String? = null,
    val authorFace: String? = null,
    val viewCount: Long = 0L,
    val isPgc: Boolean = false,
    val localPositionMs: Long? = null,
    val localDurationMs: Long? = null,
    val localUpdatedAt: Long? = null,
) {
    val effectiveProgressMs: Long
        get() = maxOf(if (progressSeconds > 0L) progressSeconds * 1000L else 0L, localPositionMs ?: 0L)
    val effectiveDurationMs: Long
        get() = maxOf(durationSeconds * 1000L, localDurationMs ?: 0L)
}

@Serializable
data class LaterPage(
    val items: List<LaterEntry> = emptyList(),
    val count: Int = 0,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class FavFolder(
    val id: Long,
    val fid: Long? = null,
    val mid: Long = 0L,
    val attr: Int = 0,
    val title: String = "",
    val cover: String? = null,
    val intro: String? = null,
    val mediaCount: Int = 0,
    val favState: Int = 0,
    val isDefault: Boolean = false,
    val isPublic: Boolean = true,
    val upperName: String? = null,
) {
    val capacity: Int get() = if (isDefault) 50_000 else 1_000
    val isFull: Boolean get() = mediaCount >= capacity
}

@Serializable
data class FavMedia(
    val id: Long,
    val type: Int = 2,
    val title: String = "",
    val cover: String? = null,
    val intro: String? = null,
    val durationSeconds: Long = 0L,
    val authorMid: Long? = null,
    val authorName: String? = null,
    val playCount: Long = 0L,
    val favTime: Long = 0L,
    val bvid: String? = null,
    val firstCid: Long? = null,
    val attr: Int = 0,
    val invalid: Boolean = false,
    val seasonId: Long? = null,
) {
    val resourceKey: String get() = "$id:$type"
}

@Serializable
data class FavContentPage(
    val folder: FavFolder? = null,
    val items: List<FavMedia> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

enum class SubscriptionKind(val label: String) {
    Collection("合集"),
    Bangumi("番剧"),
    Cinema("影视"),
}

@Serializable
data class SubscriptionEntry(
    val id: Long,
    val type: Int = 11,
    val kind: String = "collection",
    val title: String = "",
    val cover: String? = null,
    val authorName: String? = null,
    val authorMid: Long? = null,
    val intro: String? = null,
    val subtitle: String? = null,
    val mediaCount: Int = 0,
    val viewCount: Long = 0L,
    val updatedAt: Long = 0L,
    val isFinished: Boolean = false,
)

@Serializable
data class SubscriptionPage(
    val items: List<SubscriptionEntry> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class CollectionVideoEntry(
    val id: Long,
    val bvid: String? = null,
    val title: String = "",
    val cover: String? = null,
    val durationSeconds: Long = 0L,
    val playCount: Long = 0L,
    val publishedAt: Long? = null,
)

@Serializable
data class CollectionVideoPage(
    val info: SubscriptionEntry? = null,
    val items: List<CollectionVideoEntry> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class ActivityLogEntry(
    val time: String = "",
    val delta: String = "",
    val reason: String = "",
)

/** Merges playback progress persisted locally with server history/later lists. */
object LibraryProgressMerger {
    fun mergeHistory(page: HistoryPage, local: List<WatchProgress>): HistoryPage {
        if (local.isEmpty() || page.items.isEmpty()) return page
        val byContent = local.groupBy { it.contentId }
        val items = page.items.map { entry ->
            val key = entry.bvid?.takeIf { it.isNotBlank() } ?: entry.oid.toString()
            val matches = byContent[key].orEmpty()
            val match = matches.firstOrNull { entry.cid != null && it.cid == entry.cid } ?: matches.firstOrNull()
            if (match == null) {
                entry
            } else {
                entry.copy(
                    localPositionMs = match.positionMs,
                    localDurationMs = match.durationMs,
                    localUpdatedAt = match.updatedAt,
                )
            }
        }
        return page.copy(items = items)
    }

    fun mergeLater(page: LaterPage, local: List<WatchProgress>): LaterPage {
        if (local.isEmpty() || page.items.isEmpty()) return page
        val byContent = local.groupBy { it.contentId }
        val items = page.items.map { entry ->
            val keys = listOfNotNull(entry.bvid?.takeIf { it.isNotBlank() }, entry.aid.toString())
            val matches = keys.flatMap { byContent[it].orEmpty() }
            val match = matches.firstOrNull { entry.cid != null && it.cid == entry.cid } ?: matches.firstOrNull()
            if (match == null) {
                entry
            } else {
                entry.copy(
                    localPositionMs = match.positionMs,
                    localDurationMs = match.durationMs,
                    localUpdatedAt = match.updatedAt,
                )
            }
        }
        return page.copy(items = items)
    }
}

object LibraryMappers {
    fun parseHistoryPage(envelope: ApiEnvelope): HistoryPage {
        val dto = BiliContractMappers.parseHistoryList(envelope)
        val rawRoot = envelope.raw?.get("data") as? JsonObject
        val rawCursor = rawRoot?.get("cursor") as? JsonObject
        val items = dto.items.map { item ->
            val kid = item.kid?.takeIf { it.isNotBlank() }
                ?: item.oid.toString()
            val business = when (val value = item.business) {
                HistoryBusiness.Archive -> "archive"
                HistoryBusiness.Pgc -> "pgc"
                HistoryBusiness.Live -> "live"
                is HistoryBusiness.Unknown -> value.raw
            }
            HistoryEntry(
                oid = item.oid,
                bvid = item.bvid,
                business = business,
                title = item.title,
                cover = normalizeMediaUrl(item.cover),
                durationSeconds = item.durationSeconds ?: 0L,
                progressSeconds = item.progressSeconds,
                authorMid = item.authorMid,
                authorName = item.authorName,
                viewedAt = item.viewedAt,
                page = item.page,
                cid = item.cid,
                kid = kid,
                epid = item.epid,
                seasonId = item.seasonId,
            )
        }
        val last = items.lastOrNull()
        val cursorMax = rawCursor?.get("max").asLong()?.takeIf { it > 0L }
            ?: dto.cursor.max.takeIf { it > 0L }
            ?: last?.oid
            ?: 0L
        val cursorViewAt = rawCursor?.get("view_at").asLong()?.takeIf { it > 0L }
            ?: dto.cursor.viewAt.takeIf { it > 0L }
            ?: last?.viewedAt
            ?: 0L
        val tabs = (rawRoot?.get("tab") as? JsonArray)?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val type = obj.optString("type")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            HistoryTab(type = type, name = obj.optString("name").orEmpty().ifBlank { type })
        }.orEmpty()
        return HistoryPage(
            items = items,
            cursor = HistoryCursor(max = cursorMax, viewAt = cursorViewAt),
            hasMore = dto.hasMore && items.isNotEmpty(),
            tabs = tabs,
        )
    }

    fun parseLaterPage(envelope: ApiEnvelope, page: Int = 1, pageSize: Int = 20): LaterPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少稍后再看数据")
        val count = data.optLong("count")?.toInt() ?: 0
        val items = data.optArray("list").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val aid = obj.optLong("aid")?.takeIf { it > 0L } ?: return@mapNotNull null
            val owner = obj["owner"] as? JsonObject
            val stat = obj["stat"] as? JsonObject
            LaterEntry(
                aid = aid,
                bvid = obj.optString("bvid")?.takeIf { it.isNotBlank() },
                cid = obj.optLong("cid"),
                title = obj.optString("title").orEmpty(),
                cover = normalizeMediaUrl(obj.optString("pic") ?: obj.optString("cover")),
                durationSeconds = obj.optLong("duration") ?: 0L,
                progressSeconds = obj.optLong("progress") ?: 0L,
                authorMid = owner?.optLong("mid"),
                authorName = owner?.optString("name"),
                authorFace = normalizeMediaUrl(owner?.optString("face")),
                viewCount = stat?.optLong("view") ?: 0L,
                isPgc = obj["is_pgc"].asBool(),
            )
        }
        val hasMore = if (count > 0) {
            page * pageSize < count
        } else {
            items.size >= pageSize
        }
        return LaterPage(items = items, count = count, page = page, hasMore = hasMore && items.isNotEmpty())
    }

    fun parseFavFolder(obj: JsonObject): FavFolder {
        val upper = obj["upper"] as? JsonObject
        val attr = obj.optLong("attr")?.toInt() ?: 0
        val id = obj.optLong("id") ?: obj.optLong("media_id") ?: 0L
        return FavFolder(
            id = id,
            fid = obj.optLong("fid"),
            mid = obj.optLong("mid") ?: 0L,
            attr = attr,
            title = obj.optString("title").orEmpty().ifBlank { "未命名收藏夹" },
            cover = normalizeMediaUrl(obj.optString("cover")),
            intro = obj.optString("intro"),
            mediaCount = obj.optLong("media_count")?.toInt() ?: 0,
            favState = obj.optLong("fav_state")?.toInt() ?: 0,
            isDefault = (attr and 2) == 0,
            isPublic = (attr and 1) == 0,
            upperName = upper?.optString("name"),
        )
    }

    fun parseFavFolders(envelope: ApiEnvelope): List<FavFolder> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        return data.optArray("list").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val folder = parseFavFolder(obj)
            if (folder.id <= 0L) null else folder
        }
    }

    fun parseFavFolderListPage(envelope: ApiEnvelope): Pair<List<FavFolder>, Boolean> {
        val data = envelope.data as? JsonObject ?: return emptyList<FavFolder>() to false
        val items = parseFavFolders(envelope)
        val hasMore = data.optBool("has_more") == true
        return items to hasMore
    }

    fun parseFavFolderInfo(envelope: ApiEnvelope): FavFolder? {
        val data = envelope.data as? JsonObject ?: return null
        val info = data["info"] as? JsonObject ?: data
        val folder = parseFavFolder(info)
        return folder.takeIf { it.id > 0L }
    }

    fun parseFavContentPage(envelope: ApiEnvelope, page: Int = 1): FavContentPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少收藏夹内容数据")
        val info = (data["info"] as? JsonObject)?.let { raw ->
            runCatching { parseFavFolder(raw) }.getOrNull()
        }
        val medias = data.optArray("medias").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            parseFavMedia(obj)
        }
        val hasMore = data["has_more"].asBool()
        return FavContentPage(folder = info, items = medias, page = page, hasMore = hasMore)
    }

    fun parseFavMedia(obj: JsonObject): FavMedia? {
        val id = obj.optLong("id")?.takeIf { it > 0L } ?: return null
        val upper = obj["upper"] as? JsonObject
        val cntInfo = obj["cnt_info"] as? JsonObject
        val ugc = obj["ugc"] as? JsonObject
        val ogv = obj["ogv"] as? JsonObject
        val rawTitle = obj.optString("title").orEmpty()
        val attr = obj.optLong("attr")?.toInt() ?: 0
        val invalid = rawTitle.isBlank() || rawTitle.contains("已失效") || attr == 9
        return FavMedia(
            id = id,
            type = obj.optLong("type")?.toInt() ?: 2,
            title = rawTitle.ifBlank { "已失效内容" },
            cover = normalizeMediaUrl(obj.optString("cover")),
            intro = obj.optString("intro"),
            durationSeconds = obj.optLong("duration") ?: 0L,
            authorMid = upper?.optLong("mid"),
            authorName = upper?.optString("name"),
            playCount = cntInfo?.optLong("play") ?: 0L,
            favTime = obj.optLong("fav_time") ?: 0L,
            bvid = obj.optString("bvid")?.takeIf { it.isNotBlank() }
                ?: obj.optString("bv_id")?.takeIf { it.isNotBlank() },
            firstCid = ugc?.optLong("first_cid"),
            attr = attr,
            invalid = invalid,
            seasonId = ogv?.optLong("season_id"),
        )
    }

    fun parseSubscriptions(
        envelope: ApiEnvelope,
        kind: SubscriptionKind,
        page: Int = 1,
    ): SubscriptionPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少订阅数据")
        return when (kind) {
            SubscriptionKind.Collection -> {
                val total = data.optLong("count")?.toInt() ?: data.optLong("total")?.toInt() ?: 0
                val items = data.optArray("list").mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val id = obj.optLong("id")?.takeIf { it > 0L } ?: return@mapNotNull null
                    val upper = obj["upper"] as? JsonObject
                    val cntInfo = obj["cnt_info"] as? JsonObject
                    SubscriptionEntry(
                        id = id,
                        type = obj.optLong("type")?.toInt() ?: 11,
                        kind = "collection",
                        title = obj.optString("title").orEmpty(),
                        cover = normalizeMediaUrl(obj.optString("cover")),
                        authorName = upper?.optString("name"),
                        authorMid = upper?.optLong("mid"),
                        intro = obj.optString("intro"),
                        mediaCount = obj.optLong("media_count")?.toInt() ?: 0,
                        viewCount = obj.optLong("view_count") ?: cntInfo?.optLong("play") ?: 0L,
                        updatedAt = obj.optLong("mtime") ?: obj.optLong("ctime") ?: 0L,
                    )
                }
                val hasMore = data["has_more"].asBool() || (total > 0 && page * 20 < total)
                SubscriptionPage(items = items, total = total, page = page, hasMore = hasMore && items.isNotEmpty())
            }
            SubscriptionKind.Bangumi, SubscriptionKind.Cinema -> {
                val total = data.optLong("total")?.toInt() ?: 0
                val kindTag = if (kind == SubscriptionKind.Bangumi) "bangumi" else "cinema"
                val items = data.optArray("list").mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val seasonId = obj.optLong("season_id")?.takeIf { it > 0L } ?: return@mapNotNull null
                    val newEp = obj["new_ep"] as? JsonObject
                    val indexShow = newEp?.optString("index_show")?.takeIf { it.isNotBlank() }
                    val progress = obj.optString("progress")?.takeIf { it.isNotBlank() }
                    SubscriptionEntry(
                        id = seasonId,
                        type = if (kind == SubscriptionKind.Bangumi) 1 else 2,
                        kind = kindTag,
                        title = obj.optString("title").orEmpty(),
                        cover = normalizeMediaUrl(obj.optString("cover")),
                        intro = obj.optString("evaluate") ?: obj.optString("intro"),
                        subtitle = indexShow ?: progress ?: obj.optString("badge"),
                        mediaCount = obj.optLong("total_count")?.toInt() ?: 0,
                        updatedAt = 0L,
                        isFinished = obj.optLong("is_finish") == 1L,
                    )
                }
                val hasMore = total > 0 && page * 20 < total
                SubscriptionPage(items = items, total = total, page = page, hasMore = hasMore && items.isNotEmpty())
            }
        }
    }

    fun parseCollectionVideos(envelope: ApiEnvelope, page: Int = 1): CollectionVideoPage {
        val data = envelope.data as? JsonObject ?: throw ContractParseException("缺少合集详情数据")
        val info = (data["info"] as? JsonObject)?.let { obj ->
            val id = obj.optLong("id") ?: obj.optLong("season_id") ?: 0L
            val upper = obj["upper"] as? JsonObject
            SubscriptionEntry(
                id = id,
                type = obj.optLong("type")?.toInt() ?: 21,
                kind = "collection",
                title = obj.optString("title").orEmpty(),
                cover = normalizeMediaUrl(obj.optString("cover")),
                authorName = upper?.optString("name"),
                authorMid = upper?.optLong("mid"),
                intro = obj.optString("intro"),
                mediaCount = obj.optLong("media_count")?.toInt() ?: 0,
            )
        }
        val items = data.optArray("medias").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.optLong("id")?.takeIf { it > 0L } ?: return@mapNotNull null
            val cntInfo = obj["cnt_info"] as? JsonObject
            CollectionVideoEntry(
                id = id,
                bvid = obj.optString("bvid")?.takeIf { it.isNotBlank() },
                title = obj.optString("title").orEmpty(),
                cover = normalizeMediaUrl(obj.optString("cover")),
                durationSeconds = obj.optLong("duration") ?: 0L,
                playCount = cntInfo?.optLong("play") ?: 0L,
                publishedAt = obj.optLong("pubtime"),
            )
        }
        val totalCount = info?.mediaCount ?: 0
        val hasMore = data["has_more"].asBool() ||
            (totalCount > 0 && page * 20 < totalCount)
        return CollectionVideoPage(
            info = info,
            items = items,
            page = page,
            hasMore = hasMore && items.isNotEmpty(),
        )
    }

    fun parseActivityLogs(envelope: ApiEnvelope): List<ActivityLogEntry> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        return data.optArray("list").mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            ActivityLogEntry(
                time = obj["time"].asText(),
                delta = obj["delta"].asText(),
                reason = obj["reason"].asText(),
            )
        }
    }

    private fun JsonElement?.asText(): String {
        if (this == null || this is JsonNull) return ""
        return asStringOrNull() ?: asExactLong()?.toString() ?: ""
    }

    private fun JsonElement?.asLong(): Long? = asExactLong()

    private fun JsonElement?.asBool(): Boolean {
        val primitive = this as? JsonPrimitive ?: return false
        if (primitive is JsonNull) return false
        return primitive.content.equals("true", ignoreCase = true) || primitive.content == "1"
    }

    private fun JsonObject.optString(key: String): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return asExactLongString(value)
    }

    private fun asExactLongString(value: JsonElement): String? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }

    private fun JsonObject.optLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.asExactLong()
    }

    private fun JsonObject.optArray(key: String): List<JsonElement> {
        val value = this[key] ?: return emptyList()
        if (value is JsonNull) return emptyList()
        return (value as? JsonArray) ?: emptyList()
    }

    private fun JsonObject.optBool(key: String): Boolean? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return when (primitive.content.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }
}
