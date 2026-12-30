package dev.biliglass.data.search

import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.contract.parseDurationSeconds
import dev.biliglass.data.contract.stripSearchHighlight
import dev.biliglass.data.discovery.asObjectOrNull
import dev.biliglass.data.discovery.arr
import dev.biliglass.data.discovery.listAt
import dev.biliglass.data.discovery.obj
import dev.biliglass.data.discovery.optBool
import dev.biliglass.data.discovery.optInt
import dev.biliglass.data.discovery.optLong
import dev.biliglass.data.discovery.optStr
import dev.biliglass.data.network.ApiEnvelope
import kotlinx.serialization.json.JsonObject

internal fun parseSearchCards(
    envelope: ApiEnvelope,
    type: SearchContentType,
    requestedPage: Int = 1,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    if (type == SearchContentType.All) {
        return parseAllSearchCards(envelope, data, requestedPage)
    }
    if (type == SearchContentType.Video) {
        val dto = BiliContractMappers.parseSearchPage(envelope)
        val cards = dto.items.mapIndexed { index, item ->
            SearchCardDto(
                type = SearchContentType.Video,
                id = item.bvid ?: item.aid?.toString() ?: "video-$index",
                title = item.title,
                coverUrl = item.pic,
                ownerName = item.author,
                ownerMid = item.mid,
                durationSec = item.durationSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt(),
                playCount = item.play,
                danmakuCount = item.danmaku.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                pubdateSec = item.pubdate,
                bvid = item.bvid,
                aid = item.aid,
            )
        }
        val numPages = dto.numPages.coerceAtLeast(1)
        return SearchCardPage(
            page = dto.page.coerceAtLeast(1),
            numPages = numPages,
            numResults = dto.numResults,
            items = cards,
            hasMore = dto.page < numPages,
        )
    }

    val rawItems = data.listAt("result")
    val cards = when (type) {
        SearchContentType.User -> rawItems.mapNotNull(::parseUserCard)
        SearchContentType.Live -> rawItems.mapNotNull(::parseLiveCard)
        SearchContentType.Bangumi, SearchContentType.Cinema -> rawItems.mapNotNull { parseMediaCard(it, type) }
        SearchContentType.Article -> rawItems.mapNotNull(::parseArticleCard)
        SearchContentType.All, SearchContentType.Video -> emptyList()
    }
    val page = data.optInt("page")?.coerceAtLeast(1) ?: 1
    val numPages = (data.optInt("numPages") ?: 1).coerceAtLeast(1)
    val numResults = data.optInt("numResults") ?: cards.size
    return SearchCardPage(
        page = page,
        numPages = numPages,
        numResults = numResults,
        items = cards,
        hasMore = page < numPages,
    )
}

private fun parseAllSearchCards(
    envelope: ApiEnvelope,
    data: JsonObject,
    requestedPage: Int,
): SearchCardPage {
    val groups = data.listAt("result")
    val cards = buildList {
        var videoIndex = 0
        groups.forEach { group ->
            val resultType = group.optStr("result_type")?.lowercase().orEmpty()
            val items = runCatching { group.arr("data") }.getOrDefault(emptyList())
                .mapNotNull { it as? JsonObject }
            when (resultType) {
                "video" -> items.forEach { item ->
                    parseAllVideoCard(item, videoIndex++)?.let(::add)
                }
                "bili_user" -> items.mapNotNullTo(this, ::parseUserCard)
                "media_bangumi" -> items.mapNotNullTo(this) { parseMediaCard(it, SearchContentType.Bangumi) }
                "media_ft" -> items.mapNotNullTo(this) { parseMediaCard(it, SearchContentType.Cinema) }
                "live_room", "live" -> items.mapNotNullTo(this, ::parseLiveCard)
                "article" -> items.mapNotNullTo(this, ::parseArticleCard)
            }
        }
    }.distinctBy { card -> "${card.type.wire}:${card.id}" }
    val page = data.optInt("page")?.coerceAtLeast(1) ?: requestedPage.coerceAtLeast(1)
    val numResults = data.optInt("numResults") ?: cards.size
    val numPages = data.optInt("numPages")?.coerceAtLeast(1)
        ?: if (cards.isNotEmpty() && numResults > cards.size) page + 1 else page
    return SearchCardPage(
        page = page,
        numPages = numPages,
        numResults = numResults,
        items = cards,
        hasMore = page < numPages,
    )
}

private fun parseAllVideoCard(json: JsonObject, index: Int): SearchCardDto? {
    val aid = json.optLong("aid")
    val bvid = json.optStr("bvid")?.takeIf { it.isNotBlank() }
    if (aid == null && bvid == null) return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val duration = (json.optLong("duration") ?: parseDurationSeconds(json.optStr("duration")))
        ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
    val ownerMid = json.optLong("mid") ?: json.optLong("uid")
    return SearchCardDto(
        type = SearchContentType.Video,
        id = bvid ?: aid?.toString() ?: "video-$index",
        title = title,
        coverUrl = normalizeMediaUrl(json.optStr("pic") ?: json.optStr("cover")),
        ownerName = json.optStr("author")?.takeIf { it.isNotBlank() }
            ?: json.optStr("uname")?.takeIf { it.isNotBlank() }
            ?: "未知 UP 主",
        ownerMid = ownerMid,
        ownerAvatarUrl = normalizeMediaUrl(json.optStr("upic")),
        durationSec = duration,
        playCount = json.optLong("play") ?: 0L,
        danmakuCount = (json.optLong("danmaku") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        likeCount = json.optLong("like"),
        pubdateSec = json.optLong("pubdate") ?: json.optLong("ctime"),
        bvid = bvid,
        aid = aid?.takeIf { it > 0L },
        cid = json.optLong("cid"),
        badge = json.optStr("badge")?.takeIf { it.isNotBlank() },
    )
}

private fun parseUserCard(json: JsonObject): SearchCardDto? {
    val mid = json.optLong("mid") ?: return null
    val uname = json.optStr("uname")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val avatar = normalizeMediaUrl(json.optStr("upic"))
    val fans = json.optLong("fans") ?: 0L
    val videos = json.optLong("videos") ?: 0L
    val verify = json.optStr("verify_info")?.takeIf { it.isNotBlank() }
    val sign = json.optStr("usign")?.takeIf { it.isNotBlank() }
    val isUp = json.optInt("is_upuser") == 1
    return SearchCardDto(
        type = SearchContentType.User,
        id = "uid:$mid",
        title = uname,
        coverUrl = avatar,
        ownerName = verify ?: if (isUp) "UP 主" else "用户",
        ownerMid = mid,
        ownerAvatarUrl = avatar,
        playCount = fans,
        danmakuCount = videos.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        subtitle = sign,
        badge = if (isUp) "UP主" else "用户",
    )
}

private fun parseLiveCard(json: JsonObject): SearchCardDto? {
    val roomId = json.optLong("roomid") ?: json.optLong("id") ?: return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val cover = normalizeMediaUrl(json.optStr("cover") ?: json.optStr("pic") ?: json.optStr("user_cover"))
    val ownerAvatar = normalizeMediaUrl(json.optStr("uface"))
    val online = json.optLong("online") ?: 0L
    return SearchCardDto(
        type = SearchContentType.Live,
        id = "room:$roomId",
        title = title,
        coverUrl = cover,
        ownerName = json.optStr("uname")?.takeIf { it.isNotBlank() } ?: "未知主播",
        ownerMid = json.optLong("uid"),
        ownerAvatarUrl = ownerAvatar,
        playCount = online,
        roomId = roomId,
        subtitle = json.optStr("cate_name")?.takeIf { it.isNotBlank() },
        badge = "直播",
    )
}

private fun parseMediaCard(json: JsonObject, type: SearchContentType): SearchCardDto? {
    val seasonId = json.optLong("season_id") ?: json.optLong("media_id") ?: return null
    val mediaId = json.optLong("media_id")
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val indexShow = json.optStr("index_show")?.takeIf { it.isNotBlank() }
    val areas = json.optStr("areas")?.takeIf { it.isNotBlank() }
    val seasonTypeName = json.optStr("season_type_name")?.takeIf { it.isNotBlank() }
    val fallbackName = if (type == SearchContentType.Cinema) "影视" else "番剧"
    return SearchCardDto(
        type = type,
        id = "ss:$seasonId",
        title = title,
        coverUrl = normalizeMediaUrl(json.optStr("cover")),
        ownerName = areas ?: seasonTypeName ?: fallbackName,
        subtitle = indexShow ?: json.optStr("desc")?.takeIf { it.isNotBlank() },
        badge = seasonTypeName ?: fallbackName,
        seasonId = seasonId,
        mediaId = mediaId,
        pubdateSec = json.optLong("pubtime"),
    )
}

private fun parseArticleCard(json: JsonObject): SearchCardDto? {
    val cvid = json.optLong("id") ?: return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val images = json.arr("image_urls").mapNotNull { element ->
        (element as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }
    val cover = normalizeMediaUrl(images.firstOrNull())
    val category = json.optStr("category_name")?.takeIf { it.isNotBlank() }
    return SearchCardDto(
        type = SearchContentType.Article,
        id = "cv:$cvid",
        title = title,
        coverUrl = cover,
        ownerName = category ?: "专栏",
        ownerMid = json.optLong("mid"),
        playCount = json.optLong("view") ?: 0L,
        danmakuCount = (json.optLong("reply") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        likeCount = json.optLong("like"),
        pubdateSec = json.optLong("pub_time"),
        cvid = cvid,
        subtitle = (json.optStr("desc") ?: json.optStr("sub_title"))?.takeIf { it.isNotBlank() },
        badge = "专栏",
    )
}

internal fun parseFavoriteFolderId(envelope: ApiEnvelope): Long? {
    val data = envelope.data.asObjectOrNull() ?: return null
    return data.listAt("list").firstOrNull()?.optLong("id")?.takeIf { it > 0L }
}

internal fun parseFavoritePage(
    envelope: ApiEnvelope,
    page: Int,
    pageSize: Int,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val rawItems = data.listAt("medias")
    val items = rawItems.mapNotNull { item ->
        val id = item.optLong("id") ?: return@mapNotNull null
        val title = item.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val upper = item.obj("upper")
        val countInfo = item.obj("cnt_info")
        val ogv = item.obj("ogv")
        val seasonId = ogv?.optLong("season_id")
        val kind = if (seasonId != null) SearchContentType.Bangumi else SearchContentType.Video
        val bvid = (item.optStr("bvid") ?: item.optStr("bv_id"))?.takeIf { it.isNotBlank() }
        val duration = (item.optLong("duration") ?: parseDurationSeconds(item.optStr("duration")))
            ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        SearchCardDto(
            type = kind,
            id = "fav:$id",
            title = title,
            coverUrl = normalizeMediaUrl(item.optStr("cover")),
            ownerName = upper?.optStr("name")?.takeIf { it.isNotBlank() } ?: "未知 UP 主",
            ownerMid = upper?.optLong("mid"),
            ownerAvatarUrl = normalizeMediaUrl(upper?.optStr("face")),
            durationSec = duration,
            playCount = countInfo?.optLong("play") ?: 0L,
            danmakuCount = (countInfo?.optLong("danmaku") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            pubdateSec = item.optLong("fav_time") ?: item.optLong("pubtime"),
            bvid = bvid,
            aid = id,
            cid = item.obj("ugc")?.optLong("first_cid"),
            seasonId = seasonId,
            subtitle = if (seasonId != null) "收藏的番剧" else null,
        )
    }
    val hasMore = data.optBool("has_more") ?: (rawItems.size >= pageSize)
    val total = data.obj("info")?.optLong("media_count")?.let { it.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt() }
    val numPages = if (hasMore) page + 1 else page
    return SearchCardPage(
        page = page,
        numPages = numPages,
        numResults = total ?: items.size,
        items = items,
        hasMore = hasMore,
    )
}

internal fun parseHistoryPage(
    envelope: ApiEnvelope,
    page: Int,
    pageSize: Int,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val rawItems = data.listAt("list")
    val items = rawItems.mapNotNull { item ->
        val history = item.obj("history") ?: return@mapNotNull null
        val business = history.optStr("business") ?: "archive"
        val oid = history.optLong("oid") ?: item.optLong("kid") ?: return@mapNotNull null
        val title = item.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val cover = normalizeMediaUrl(item.optStr("cover"))
        val duration = (item.optLong("duration") ?: parseDurationSeconds(item.optStr("duration")))
            ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        val kind = when {
            business.contains("article", ignoreCase = true) -> SearchContentType.Article
            business == "live" -> SearchContentType.Live
            business == "pgc" -> SearchContentType.Bangumi
            else -> SearchContentType.Video
        }
        val articleCvid = if (kind == SearchContentType.Article) {
            (if (business == "article-list") history.optLong("cid") else history.optLong("oid")) ?: oid
        } else {
            null
        }
        val deleteId = item.optLong("kid") ?: oid
        SearchCardDto(
            type = kind,
            id = "history:${business}_$oid",
            title = title,
            coverUrl = cover,
            ownerName = item.optStr("author_name")?.takeIf { it.isNotBlank() } ?: when (kind) {
                SearchContentType.Article -> "专栏"
                SearchContentType.Live -> "直播"
                SearchContentType.Bangumi -> "番剧"
                else -> "未知 UP 主"
            },
            ownerMid = item.optLong("author_mid"),
            durationSec = duration,
            pubdateSec = item.optLong("view_at"),
            bvid = history.optStr("bvid")?.takeIf { it.isNotBlank() },
            aid = if (kind == SearchContentType.Video) oid else null,
            cid = history.optLong("cid"),
            seasonId = history.optLong("season_id"),
            epId = if (kind == SearchContentType.Bangumi) history.optLong("epid") ?: oid else null,
            roomId = if (kind == SearchContentType.Live) oid else null,
            cvid = articleCvid,
            badge = when (kind) {
                SearchContentType.Article -> "专栏"
                SearchContentType.Live -> "直播"
                SearchContentType.Bangumi -> "番剧"
                else -> null
            },
            subtitle = item.optStr("badge")?.takeIf { it.isNotBlank() },
            deleteKey = "${business}_$deleteId",
        )
    }
    val hasMore = rawItems.size >= pageSize
    return SearchCardPage(
        page = page,
        numPages = if (hasMore) page + 1 else page,
        numResults = items.size,
        items = items,
        hasMore = hasMore,
    )
}

internal fun parseLaterPage(
    envelope: ApiEnvelope,
    page: Int,
    pageSize: Int,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val rawItems = data.listAt("list")
    val items = rawItems.mapNotNull { item ->
        val aid = item.optLong("aid")
        val bvid = item.optStr("bvid")?.takeIf { it.isNotBlank() }
        if (aid == null && bvid == null) return@mapNotNull null
        val title = item.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val owner = item.obj("owner")
        val stat = item.obj("stat")
        val bangumi = item.obj("bangumi")
        val isPgc = item.optBool("is_pgc") == true || bangumi != null
        val kind = if (isPgc) SearchContentType.Bangumi else SearchContentType.Video
        val redirect = item.optStr("redirect_url").orEmpty()
        val redirectEpId = Regex("/ep(\\d+)", RegexOption.IGNORE_CASE)
            .find(redirect)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val epId = bangumi?.optLong("ep_id") ?: redirectEpId
        val seasonId = bangumi?.obj("season")?.optLong("season_id") ?: bangumi?.optLong("season_id")
        val duration = (item.optLong("duration") ?: parseDurationSeconds(item.optStr("duration")))
            ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        SearchCardDto(
            type = kind,
            id = "later:${aid ?: bvid}",
            title = title,
            coverUrl = normalizeMediaUrl(item.optStr("pic") ?: item.optStr("cover")),
            ownerName = owner?.optStr("name")?.takeIf { it.isNotBlank() } ?: "未知 UP 主",
            ownerMid = owner?.optLong("mid"),
            ownerAvatarUrl = normalizeMediaUrl(owner?.optStr("face")),
            durationSec = duration,
            playCount = stat?.optLong("view") ?: 0L,
            danmakuCount = (stat?.optLong("danmaku") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            pubdateSec = item.optLong("pubdate"),
            bvid = bvid,
            aid = aid,
            cid = item.optLong("cid"),
            seasonId = seasonId,
            epId = epId,
            subtitle = item.optStr("pgc_label")?.takeIf { it.isNotBlank() },
            badge = if (isPgc) "番剧" else null,
        )
    }
    val count = data.optLong("count")?.let { it.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt() }
    val hasMore = if (count != null && count > 0) page * pageSize < count else rawItems.size >= pageSize
    return SearchCardPage(
        page = page,
        numPages = if (hasMore) page + 1 else page,
        numResults = count ?: items.size,
        items = items,
        hasMore = hasMore,
    )
}

internal fun parseFollowPage(
    envelope: ApiEnvelope,
    page: Int,
    pageSize: Int,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val rawItems = data.listAt("list")
    val items = rawItems.mapNotNull { item ->
        val mid = item.optLong("mid") ?: return@mapNotNull null
        val uname = item.optStr("uname")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val avatar = normalizeMediaUrl(item.optStr("face"))
        SearchCardDto(
            type = SearchContentType.User,
            id = "follow:$mid",
            title = uname,
            coverUrl = avatar,
            ownerName = item.optStr("sign")?.takeIf { it.isNotBlank() } ?: "已关注",
            ownerMid = mid,
            ownerAvatarUrl = avatar,
            subtitle = item.optStr("sign")?.takeIf { it.isNotBlank() },
            badge = "已关注",
        )
    }
    val total = data.optLong("total")?.let { it.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt() }
    val hasMore = if (total != null) page * pageSize < total else rawItems.size >= pageSize
    return SearchCardPage(
        page = page,
        numPages = if (hasMore) page + 1 else page,
        numResults = total ?: items.size,
        items = items,
        hasMore = hasMore,
    )
}
