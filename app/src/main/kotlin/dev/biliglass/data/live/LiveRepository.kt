package dev.biliglass.data.live

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Public live APIs on api.live.bilibili.com. Absolute URLs are resolved by ApiClient. */
class LiveRepository(
    private val api: ApiClient,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val wbiSigner: LiveWbiSigner = LiveWbiSigner(api, clockMillis),
    private val liveHost: String = LIVE_HOST,
) {
    suspend fun loadAreas(
        role: AccountRole = AccountRole.Recommend,
    ): ApiResult<List<LiveArea>> {
        val appPath = "/xlive/app-interface/v2/index/getAreaList"
        val appResult = api.getEnvelope(
            role = role,
            path = liveUrl(appPath),
            query = LiveAppSigner.sign(appBaseParams(), clockMillis() / 1000L),
            queryKey = "live-app:$appPath",
            headers = LiveAppSigner.headers(),
        )
        if (appResult is ApiResult.Success) {
            val data = appResult.value.data
            if (data != null) {
                val areas = LiveResponseParser.parseAreas(data)
                if (!areas.isNullOrEmpty()) {
                    return ApiResult.Success(areas, appResult.httpStatus, appResult.businessCode)
                }
            }
        }
        val result = api.getEnvelope(
            role = role,
            path = liveUrl("/room/v1/Area/getList"),
            query = mapOf("parent_id" to "0", "source_id" to "2"),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                    ?: return liveFailure("直播分区数据为空", "live-area-empty")
                val areas = LiveResponseParser.parseAreas(data)
                    ?: return liveFailure("直播分区数据格式异常", "live-area-invalid")
                ApiResult.Success(areas, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadRecommendations(
        page: Int = 1,
        areaId: Long? = null,
        parentAreaId: Long? = null,
        sortType: String? = null,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Recommend,
    ): ApiResult<LivePage<LiveRoomCard>> {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val appQuery = appCommonParams(safePage).apply {
            put("module_select", "0")
            put("page_size", safePageSize.toString())
            if (areaId != null || parentAreaId != null) {
                areaId?.let { put("area_id", it.toString()) }
                parentAreaId?.let { put("parent_area_id", it.toString()) }
                put("qn", "0")
                put("tag_version", "1")
                sortType?.takeIf { it.isNotBlank() }?.let { put("sort_type", it) }
            }
        }
        val appPath = if (areaId != null || parentAreaId != null) {
            "/xlive/app-interface/v2/second/getList"
        } else {
            "/xlive/app-interface/v2/index/feed"
        }
        val appResult = api.getEnvelope(
            role = role,
            path = liveUrl(appPath),
            query = LiveAppSigner.sign(appQuery, clockMillis() / 1000L),
            queryKey = "live-app:$appPath:$safePage:$areaId:$parentAreaId:$sortType",
            headers = LiveAppSigner.headers(),
        )
        if (appResult is ApiResult.Success) {
            val data = appResult.value.data
            if (data != null) {
                val parsed = if (appPath.endsWith("/feed")) {
                    LiveResponseParser.parseFeedIndex(data, safePage, safePageSize)
                } else {
                    LiveResponseParser.parseRoomPage(data, safePage, safePageSize)
                }
                if (parsed != null) {
                    return ApiResult.Success(parsed, appResult.httpStatus, appResult.businessCode)
                }
            }
        }
        val query = linkedMapOf(
            "platform" to "web",
            "page" to safePage.toString(),
            "page_size" to safePageSize.toString(),
            "web_location" to "444.8",
        )
        areaId?.let { query["area_id"] = it.toString() }
        parentAreaId?.let { query["parent_area_id"] = it.toString() }
        sortType?.takeIf { it.isNotBlank() }?.let { query["sort_type"] = it }
        val result = api.getEnvelope(
            role = role,
            path = liveUrl("/xlive/web-interface/v1/second/getList"),
            query = query,
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                    ?: return liveFailure("直播推荐数据为空", "live-recommend-empty")
                val parsed = LiveResponseParser.parseRoomPage(data, safePage, safePageSize)
                    ?: return liveFailure("直播推荐数据格式异常", "live-recommend-invalid")
                ApiResult.Success(parsed, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadFollowing(
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LivePage<LiveRoomCard>> {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val result = api.getEnvelope(
            role = role,
            path = liveUrl("/xlive/web-ucenter/user/following"),
            query = mapOf(
                "page" to safePage.toString(),
                "page_size" to safePageSize.toString(),
                "ignoreRecord" to "1",
                "hit_ab" to "true",
            ),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                    ?: return liveFailure("关注直播数据为空", "live-follow-empty")
                val parsed = LiveResponseParser.parseFollowPage(data, safePage, safePageSize)
                    ?: return liveFailure("关注直播数据格式异常", "live-follow-invalid")
                ApiResult.Success(parsed, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun searchRooms(
        keyword: String,
        page: Int = 1,
        pageSize: Int = 30,
        role: AccountRole = AccountRole.Recommend,
    ): ApiResult<LivePage<LiveRoomCard>> {
        val queryText = keyword.trim()
        if (queryText.isEmpty()) {
            return ApiResult.Success(LivePage(emptyList(), page.coerceAtLeast(1), hasMore = false))
        }
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val appPath = "/xlive/app-interface/v2/search_live"
        val appQuery = appBaseParams().apply {
            put("page", safePage.toString())
            put("pagesize", safePageSize.toString())
            put("keyword", queryText)
            put("type", "room")
        }
        val appResult = api.getEnvelope(
            role = role,
            path = liveUrl(appPath),
            query = LiveAppSigner.sign(appQuery, clockMillis() / 1000L),
            queryKey = "live-app:search:$safePage:$safePageSize:$queryText",
            headers = LiveAppSigner.headers(),
        )
        if (appResult is ApiResult.Success) {
            val data = appResult.value.data
            if (data != null) {
                val parsed = LiveResponseParser.parseRoomPage(data, safePage, safePageSize)
                if (parsed != null) {
                    return ApiResult.Success(parsed, appResult.httpStatus, appResult.businessCode)
                }
            }
        }
        val params = linkedMapOf(
            "search_type" to "live_room",
            "keyword" to queryText,
            "page" to safePage.toString(),
            "page_size" to safePageSize.toString(),
            "platform" to "web",
        )
        val signed = wbiSigner.sign(role, params)
        val primary = api.getEnvelope(
            role = role,
            path = "/x/web-interface/wbi/search/type",
            query = signed,
        )
        if (primary is ApiResult.Success) {
            val data = primary.value.data
                ?: return liveFailure("直播搜索数据为空", "live-search-empty")
            val parsed = LiveResponseParser.parseRoomPage(data, safePage, safePageSize)
                ?: return liveFailure("直播搜索数据格式异常", "live-search-invalid")
            return ApiResult.Success(parsed, primary.httpStatus, primary.businessCode)
        }
        val fallback = api.getEnvelope(
            role = role,
            path = "/x/web-interface/search/type",
            query = params,
        )
        if (fallback is ApiResult.Success) {
            val data = fallback.value.data
                ?: return liveFailure("直播搜索数据为空", "live-search-empty")
            val parsed = LiveResponseParser.parseRoomPage(data, safePage, safePageSize)
                ?: return liveFailure("直播搜索数据格式异常", "live-search-invalid")
            return ApiResult.Success(parsed, fallback.httpStatus, fallback.businessCode)
        }
        return (primary as? ApiResult.Failure)
            ?: liveFailure("直播搜索请求失败", "live-search-failed")
    }

    suspend fun loadRoomInfo(
        roomId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LiveRoomInfo> {
        if (roomId <= 0L) return liveFailure("无效的直播间 ID", "live-room-id")
        val (infoResult, h5Result) = coroutineScope {
            val info = async {
                api.getEnvelope(
                    role = role,
                    path = liveUrl("/room/v1/Room/get_info"),
                    query = mapOf("room_id" to roomId.toString()),
                )
            }
            val h5 = async {
                api.getEnvelope(
                    role = role,
                    path = liveUrl("/xlive/web-room/v1/index/getH5InfoByRoom"),
                    query = mapOf("room_id" to roomId.toString()),
                )
            }
            info.await() to h5.await()
        }
        val parsedInfo = if (infoResult is ApiResult.Success) {
            infoResult.value.data?.let { LiveResponseParser.parseRoomInfo(it, roomId) }
        } else {
            null
        }
        val parsedH5 = if (h5Result is ApiResult.Success) {
            h5Result.value.data?.let { LiveResponseParser.parseH5RoomInfo(it, roomId) }
        } else {
            null
        }
        if (parsedInfo != null) {
            val infoSuccess = infoResult as ApiResult.Success<ApiEnvelope>
            val merged = if (parsedH5 == null) parsedInfo else parsedInfo.copy(
                uid = parsedInfo.uid.takeIf { it > 0L } ?: parsedH5.uid,
                title = parsedInfo.title.ifBlank { parsedH5.title },
                uname = parsedInfo.uname ?: parsedH5.uname,
                face = parsedInfo.face ?: parsedH5.face,
                cover = parsedInfo.cover ?: parsedH5.cover,
                description = parsedInfo.description ?: parsedH5.description,
                watchedText = parsedInfo.watchedText ?: parsedH5.watchedText,
                areaId = parsedInfo.areaId ?: parsedH5.areaId,
                parentAreaId = parsedInfo.parentAreaId ?: parsedH5.parentAreaId,
                areaName = parsedInfo.areaName ?: parsedH5.areaName,
                parentAreaName = parsedInfo.parentAreaName ?: parsedH5.parentAreaName,
                online = parsedInfo.online ?: parsedH5.online,
                isPortrait = parsedInfo.isPortrait || parsedH5.isPortrait,
            )
            return ApiResult.Success(
                merged,
                httpStatus = infoSuccess.httpStatus,
                businessCode = infoSuccess.businessCode,
            )
        }
        if (parsedH5 != null) {
            val success = h5Result as ApiResult.Success<ApiEnvelope>
            return ApiResult.Success(parsedH5, success.httpStatus, success.businessCode)
        }
        if (infoResult is ApiResult.Failure) return infoResult
        if (h5Result is ApiResult.Failure) return h5Result
        return liveFailure("直播间信息为空", "live-room-empty")
    }

    suspend fun loadPlayInfo(
        roomId: Long,
        qn: Int? = null,
        onlyAudio: Boolean = false,
        role: AccountRole = AccountRole.Video,
    ): ApiResult<LivePlayInfo> {
        if (roomId <= 0L) return liveFailure("无效的直播间 ID", "live-room-id")
        val params = linkedMapOf(
            "room_id" to roomId.toString(),
            "protocol" to "0,1",
            "format" to "0,1,2",
            "codec" to "0,1,2",
            "platform" to "web",
            "ptype" to "8",
            "dolby" to "5",
            "panorama" to "1",
            "web_location" to "444.8",
        )
        qn?.takeIf { it > 0 }?.let { params["qn"] = it.toString() }
        if (onlyAudio) params["only_audio"] = "1"
        val signed = wbiSigner.sign(role, params)
        val result = api.getEnvelope(
            role = role,
            path = liveUrl("/xlive/web-room/v2/index/getRoomPlayInfo"),
            query = signed,
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                    ?: return liveFailure("直播取流数据为空", "live-play-empty")
                val parsed = LiveResponseParser.parsePlayInfo(data, roomId)
                    ?: return liveFailure("直播取流数据格式异常", "live-play-invalid")
                if (parsed.liveStatus != 1) {
                    return ApiResult.Failure(
                        error = DomainError.Unavailable(
                            code = "not-live",
                            message = "当前直播间未开播",
                            diagnosticId = "live-not-started",
                        ),
                        layer = FailureLayer.Business,
                        businessCode = 0,
                        diagnostic = "live-not-started",
                    )
                }
                if (parsed.variants.isEmpty()) {
                    return liveFailure("未获取到可用的直播线路", "live-no-stream")
                }
                ApiResult.Success(parsed, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadDanmuInfo(
        roomId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LiveDanmuInfo> {
        if (roomId <= 0L) return liveFailure("无效的直播间 ID", "live-room-id")
        val params = linkedMapOf(
            "id" to roomId.toString(),
            "type" to "0",
            "web_location" to "444.8",
        )
        val signed = wbiSigner.sign(role, params)
        val result = api.getEnvelope(
            role = role,
            path = liveUrl("/xlive/web-room/v1/index/getDanmuInfo"),
            query = signed,
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                    ?: return liveFailure("弹幕服务器信息为空", "live-danmu-empty")
                val parsed = LiveResponseParser.parseDanmuInfo(data)
                    ?: return liveFailure("弹幕服务器信息格式异常", "live-danmu-invalid")
                if (parsed.token.isBlank() || parsed.hosts.isEmpty()) {
                    return liveFailure("弹幕服务器不可用", "live-danmu-unavailable")
                }
                ApiResult.Success(parsed, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadFollowStatus(
        uid: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Boolean> {
        if (uid <= 0L) return liveFailure("无效的主播 UID", "live-uid")
        val result = api.getEnvelope(
            role = role,
            path = "/x/relation",
            query = mapOf("fid" to uid.toString()),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                    ?: return liveFailure("关注状态数据为空", "live-follow-status-empty")
                val attribute = data.intOrNull("attribute") ?: 0
                val followed = attribute > 0 && attribute != 128
                ApiResult.Success(followed, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadContributionRank(
        ruid: Long,
        roomId: Long,
        type: LiveContributionRankType = LiveContributionRankType.Online,
        page: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<LiveContributionRankItem>> {
        if (ruid <= 0L || roomId <= 0L) {
            return liveFailure("缺少主播或直播间信息", "live-rank-invalid-ids")
        }
        val params = linkedMapOf(
            "ruid" to ruid.toString(),
            "room_id" to roomId.toString(),
            "page" to page.coerceAtLeast(1).toString(),
            "page_size" to "100",
            "type" to type.apiType,
            "switch" to type.switchParam,
            "platform" to "web",
            "web_location" to "444.8",
        )
        val signed = wbiSigner.sign(role, params)
        return when (val result = api.getEnvelope(
            role = role,
            path = liveUrl("/xlive/general-interface/v1/rank/queryContributionRank"),
            query = signed,
            queryKey = "live-rank:$roomId:$ruid:${type.apiType}:$page",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val items = result.value.data?.let(LiveResponseParser::parseContributionRank).orEmpty()
                ApiResult.Success(items, result.httpStatus, result.businessCode)
            }
        }
    }

    private fun liveUrl(path: String): String = liveHost.trimEnd('/') + path

    private fun appBaseParams(): MutableMap<String, String> = linkedMapOf(
        "actionKey" to "appkey",
        "channel" to "master",
        "build" to "8430300",
        "version" to "8.43.0",
        "c_locale" to "zh_CN",
        "device" to "android",
        "disable_rcmd" to "0",
        "mobi_app" to "android",
        "platform" to "android",
        "s_locale" to "zh_CN",
        "statistics" to "{\"appId\":1,\"platform\":3,\"version\":\"8.43.0\",\"abtest\":\"\"}",
    )

    private fun appCommonParams(page: Int): MutableMap<String, String> = linkedMapOf(
        "actionKey" to "appkey",
        "channel" to "master",
        "build" to "8430300",
        "version" to "8.43.0",
        "c_locale" to "zh_CN",
        "device" to "android",
        "device_name" to "android",
        "device_type" to "0",
        "fnval" to "912",
        "disable_rcmd" to "0",
        "https_url_req" to "1",
        "mobi_app" to "android",
        "network" to "wifi",
        "page" to page.toString(),
        "platform" to "android",
        "s_locale" to "zh_CN",
        "scale" to "2",
        "statistics" to "{\"appId\":1,\"platform\":3,\"version\":\"8.43.0\",\"abtest\":\"\"}",
    )

    companion object {
        const val LIVE_HOST: String = "https://api.live.bilibili.com"
    }
}

object LiveResponseParser {
    private val htmlTag = Regex("<[^>]+>")

    fun parseAreas(data: JsonElement): List<LiveArea>? {
        val groups = when (data) {
            is JsonArray -> data
            is JsonObject -> data.arrayOrNull("list", "area_list", "data") ?: return null
            else -> return null
        }
        val result = mutableListOf<LiveArea>()
        groups.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val parentId = obj.longOrNull("id", "area_id", "area_v2_id")
                ?: obj.longOrNull("parent_id", "area_v2_parent_id")
                ?: obj.arrayOrNull("area_list", "list", "sub_list")
                    ?.firstNotNullOfOrNull { child ->
                        (child as? JsonObject)?.longOrNull("parent_id", "area_v2_parent_id")
                    }
            val children = obj.arrayOrNull("list", "area_list", "sub_list")
                ?.mapNotNull { child ->
                    parseArea(child as? JsonObject ?: return@mapNotNull null, parentId, obj)
                }
                .orEmpty()
            if (children.isEmpty() && obj.longOrNull("id", "area_id", "area_v2_id") == null &&
                obj["area_list"] is JsonArray
            ) {
                return@forEach
            }
            val area = parseArea(obj, parentId, null, children)
            if (area != null) result.add(area)
        }
        return result
    }

    private fun parseArea(
        obj: JsonObject,
        inheritedId: Long?,
        parent: JsonObject?,
        children: List<LiveArea> = emptyList(),
    ): LiveArea? {
        val explicitId = obj.longOrNull("id", "area_id", "area_v2_id")
        val rawName = obj.stringOrNull("name", "area_name", "parent_name").orEmpty()
        val name = cleanText(rawName).ifEmpty { explicitId?.let { "分区 $it" }.orEmpty() }
        if (name.isEmpty() && explicitId == null && children.isEmpty()) return null
        val id = explicitId
            ?: inheritedId
            ?: children.firstOrNull()?.parentId
            ?: -(kotlin.math.abs(rawName.ifEmpty { "area" }.hashCode().toLong()).coerceAtLeast(1L))
        return LiveArea(
            id = id,
            parentId = obj.longOrNull("parent_id", "area_v2_parent_id")
                ?: parent?.longOrNull("id", "parent_id")
                ?: inheritedId,
            name = name.ifEmpty { "分区 $id" },
            pic = obj.stringOrNull("pic", "cover"),
            parentName = obj.stringOrNull("parent_name") ?: parent?.stringOrNull("name"),
            children = children,
        )
    }

    fun parseRoomPage(
        data: JsonElement,
        page: Int,
        pageSize: Int,
    ): LivePage<LiveRoomCard>? {
        val list: JsonArray
        val container: JsonObject?
        when (data) {
            is JsonArray -> {
                list = data
                container = null
            }
            is JsonObject -> {
                val nestedRoom = data.objectOrNull("room")
                container = nestedRoom ?: data
                list = container.arrayOrNull("list", "room_list", "rooms", "result")
                    ?: data.arrayOrNull("list", "room_list", "rooms", "result")
                    ?: return null
            }
            else -> return null
        }
        val items = list.mapNotNull { element ->
            parseRoomCard(element as? JsonObject ?: return@mapNotNull null)
        }
        val total = container?.longOrNull("count", "total", "numResults", "total_room", "total_room_count")
        val hasMoreRaw = container?.intOrNull("has_more", "hasMore")
        val numPages = container?.intOrNull("numPages")
        val hasMore = when {
            hasMoreRaw != null -> hasMoreRaw != 0
            total != null -> page.toLong() * pageSize.toLong() < total
            numPages != null -> page < numPages
            else -> items.size >= pageSize
        }
        return LivePage(items, page, hasMore, total)
    }

    fun parseFollowPage(
        data: JsonElement,
        page: Int,
        pageSize: Int,
    ): LivePage<LiveRoomCard>? {
        val obj = data as? JsonObject ?: return null
        val rawList = obj.arrayOrNull("list", "room_list", "rooms", "result") ?: return null
        val items = rawList.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            if (item.intOrNull("live_status", "liveStatus") != 1) return@mapNotNull null
            parseRoomCard(item)
        }
        val total = obj.longOrNull("live_count", "liveCount", "count", "total")
        val totalPage = obj.intOrNull("totalPage", "total_page", "total_pages", "numPages")
        val explicitMore = obj.intOrNull("has_more", "hasMore")
        val hasMore = when {
            explicitMore != null -> explicitMore != 0
            totalPage != null -> page < totalPage
            total != null -> page.toLong() * pageSize.toLong() < total
            else -> rawList.size >= pageSize
        }
        return LivePage(items, page, hasMore, total)
    }

    fun parseFeedIndex(
        data: JsonElement,
        page: Int,
        pageSize: Int,
    ): LivePage<LiveRoomCard>? {
        val obj = data as? JsonObject ?: return null
        val cards = obj.arrayOrNull("card_list") ?: return null
        val items = cards.mapNotNull { element ->
            val card = element as? JsonObject ?: return@mapNotNull null
            val payload = card.objectOrNull("card_data") ?: return@mapNotNull null
            val room = payload.objectOrNull("small_card_v1")
                ?: payload.objectOrNull("small_card_v2")
                ?: payload.objectOrNull("big_card_v1")
                ?: payload.objectOrNull("big_card_v2")
                ?: return@mapNotNull null
            parseRoomCard(room)
        }
        val hasMore = (obj.intOrNull("has_more") ?: if (items.size >= pageSize) 1 else 0) != 0
        return LivePage(items, page, hasMore, total = null)
    }

    fun parseRoomCard(obj: JsonObject): LiveRoomCard? {
        val roomId = obj.longOrNull("roomid", "room_id", "id") ?: return null
        if (roomId <= 0L) return null
        val watched = obj.objectOrNull("watched_show")
        val title = cleanText(obj.stringOrNull("title", "room_title")).ifEmpty { "直播间 $roomId" }
        return LiveRoomCard(
            roomId = roomId,
            uid = obj.longOrNull("uid", "mid", "userid"),
            title = title,
            uname = cleanText(obj.stringOrNull("uname", "name", "author", "anchor_name")).ifEmpty { "未知主播" },
            face = normalizeLiveMediaUrl(obj.stringOrNull("face", "user_face", "upic", "avatar")),
            cover = normalizeLiveMediaUrl(
                obj.stringOrNull("system_cover", "cover", "room_cover", "pic", "user_cover", "keyframe"),
            ),
            areaName = obj.stringOrNull("area_name", "areaName", "sub_area_name"),
            online = obj.longOrNull("online", "online_count", "viewer_count")
                ?: watched?.longOrNull("num", "online"),
            liveStatus = obj.intOrNull("live_status", "liveStatus"),
            watchedText = watched?.stringOrNull("text_large", "text_small")
                ?: obj.stringOrNull("text_small", "watched_text"),
        )
    }

    fun parseRoomInfo(data: JsonElement, requestedRoomId: Long): LiveRoomInfo? {
        val obj = data as? JsonObject ?: return null
        val roomId = obj.longOrNull("room_id", "roomid") ?: requestedRoomId
        val uid = obj.longOrNull("uid", "mid") ?: 0L
        val title = cleanText(obj.stringOrNull("title", "room_title")).ifEmpty { "直播间 $roomId" }
        return LiveRoomInfo(
            roomId = roomId,
            uid = uid,
            shortId = obj.longOrNull("short_id") ?: 0L,
            title = title,
            uname = obj.stringOrNull("uname", "anchor_name")?.let(::cleanText),
            face = normalizeLiveMediaUrl(obj.stringOrNull("face", "anchor_face")),
            cover = normalizeLiveMediaUrl(obj.stringOrNull("cover", "user_cover", "keyframe", "system_cover")),
            description = obj.stringOrNull("description"),
            areaId = obj.longOrNull("area_id", "area_v2_id"),
            parentAreaId = obj.longOrNull("parent_area_id", "area_v2_parent_id"),
            areaName = obj.stringOrNull("area_name", "area_v2_name"),
            parentAreaName = obj.stringOrNull("parent_area_name"),
            online = obj.longOrNull("online", "online_count")
                ?: obj.objectOrNull("watched_show")?.longOrNull("num", "online"),
            liveStatus = obj.intOrNull("live_status", "liveStatus") ?: 0,
            liveTimeSec = obj.longOrNull("live_time", "liveTime")?.takeIf { it > 0L },
            isPortrait = obj.boolOrNull("is_portrait") ?: false,
            watchedText = obj.objectOrNull("watched_show")?.stringOrNull("text_large", "text_small")
                ?: obj.stringOrNull("text_large"),
        )
    }

    fun parseH5RoomInfo(data: JsonElement, requestedRoomId: Long): LiveRoomInfo? {
        val obj = data as? JsonObject ?: return null
        val room = obj.objectOrNull("room_info") ?: return null
        val anchor = obj.objectOrNull("anchor_info")?.objectOrNull("base_info")
        val watched = obj.objectOrNull("watched_show")
        val roomId = room.longOrNull("room_id", "roomid") ?: requestedRoomId
        val uid = room.longOrNull("uid", "mid") ?: anchor?.longOrNull("uid") ?: 0L
        return LiveRoomInfo(
            roomId = roomId,
            uid = uid,
            shortId = room.longOrNull("short_id") ?: 0L,
            title = cleanText(room.stringOrNull("title")).ifEmpty { "直播间 $roomId" },
            uname = anchor?.stringOrNull("uname")?.let(::cleanText),
            face = normalizeLiveMediaUrl(anchor?.stringOrNull("face")),
            cover = normalizeLiveMediaUrl(room.stringOrNull("cover", "app_background")),
            description = room.stringOrNull("description"),
            areaId = room.longOrNull("area_id", "area_v2_id"),
            parentAreaId = room.longOrNull("parent_area_id", "area_v2_parent_id"),
            areaName = room.stringOrNull("area_name"),
            parentAreaName = room.stringOrNull("parent_area_name"),
            online = watched?.longOrNull("num", "online"),
            liveStatus = room.intOrNull("live_status") ?: 1,
            liveTimeSec = room.longOrNull("live_time")?.takeIf { it > 0L },
            isPortrait = room.boolOrNull("is_portrait") ?: false,
            watchedText = watched?.stringOrNull("text_large", "text_small"),
        )
    }

    fun parsePlayInfo(data: JsonElement, requestedRoomId: Long): LivePlayInfo? {
        val obj = data as? JsonObject ?: return null
        val playurl = obj.objectOrNull("playurl_info")
            ?.objectOrNull("playurl")
        val qualities = playurl?.arrayOrNull("g_qn_desc")
            ?.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val qn = item.intOrNull("qn") ?: return@mapNotNull null
                LiveQualityOption(qn, item.stringOrNull("desc") ?: "清晰度 $qn")
            }
            .orEmpty()
        val streams = playurl?.arrayOrNull("stream")
            ?.mapNotNull { streamElement ->
                val stream = streamElement as? JsonObject ?: return@mapNotNull null
                val formats = stream.arrayOrNull("format")?.mapNotNull { formatElement ->
                    val format = formatElement as? JsonObject ?: return@mapNotNull null
                    val codecs = format.arrayOrNull("codec")?.mapNotNull { codecElement ->
                        val codec = codecElement as? JsonObject ?: return@mapNotNull null
                        val accept = codec.arrayOrNull("accept_qn")
                            ?.mapNotNull { it.exactInt() }
                            .orEmpty()
                        val lines = codec.arrayOrNull("url_info")?.mapNotNull { lineElement ->
                            val line = lineElement as? JsonObject ?: return@mapNotNull null
                            val host = line.stringOrNull("host") ?: return@mapNotNull null
                            LiveUrlLine(host, line.stringOrNull("extra").orEmpty())
                        }.orEmpty()
                        LiveCodec(
                            codecName = codec.stringOrNull("codec_name") ?: "avc",
                            currentQn = codec.intOrNull("current_qn") ?: 0,
                            acceptQns = accept,
                            baseUrl = codec.stringOrNull("base_url").orEmpty(),
                            urlLines = lines,
                        )
                    }.orEmpty()
                    LiveFormat(
                        formatName = format.stringOrNull("format_name") ?: "flv",
                        codecs = codecs,
                    )
                }.orEmpty()
                LiveStream(
                    protocolName = stream.stringOrNull("protocol_name") ?: "http_stream",
                    formats = formats,
                )
            }
            .orEmpty()
        return LivePlayInfo(
            roomId = obj.longOrNull("room_id", "roomid") ?: requestedRoomId,
            uid = obj.longOrNull("uid", "mid") ?: 0L,
            shortId = obj.longOrNull("short_id") ?: 0L,
            liveStatus = obj.intOrNull("live_status") ?: 0,
            liveTimeSec = obj.longOrNull("live_time")?.takeIf { it > 0L },
            isPortrait = obj.boolOrNull("is_portrait") ?: false,
            qualities = qualities,
            streams = streams,
        )
    }

    fun parseDanmuInfo(data: JsonElement): LiveDanmuInfo? {
        val obj = data as? JsonObject ?: return null
        val token = obj.stringOrNull("token").orEmpty()
        val hosts = obj.arrayOrNull("host_list")?.mapNotNull { element ->
            val hostObj = element as? JsonObject ?: return@mapNotNull null
            val host = hostObj.stringOrNull("host") ?: return@mapNotNull null
            LiveDanmuHost(
                host = host,
                port = hostObj.intOrNull("port"),
                wsPort = hostObj.intOrNull("ws_port"),
                wssPort = hostObj.intOrNull("wss_port"),
            )
        }.orEmpty()
        return LiveDanmuInfo(token, hosts)
    }

    fun parseContributionRank(data: JsonElement): List<LiveContributionRankItem> {
        val obj = data as? JsonObject ?: return emptyList()
        val list = obj.arrayOrNull("item") ?: obj.arrayOrNull("list") ?: return emptyList()
        return list.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val uid = item.longOrNull("uid") ?: return@mapNotNull null
            val uinfo = item.objectOrNull("uinfo")
            val base = uinfo?.objectOrNull("base")
            val medal = uinfo?.objectOrNull("medal") ?: item.objectOrNull("medal_info")
            val name = item.stringOrNull("name")?.takeIf { it.isNotBlank() }
                ?: base?.stringOrNull("name")?.takeIf { it.isNotBlank() }
                ?: "用户 $uid"
            val face = normalizeLiveMediaUrl(item.stringOrNull("face") ?: base?.stringOrNull("face"))
                ?.let { if (it.startsWith("http://")) "https://${it.removePrefix("http://")}" else it }
            LiveContributionRankItem(
                uid = uid,
                name = name,
                face = face,
                score = item.longOrNull("score") ?: 0L,
                medalName = medal?.stringOrNull("name", "medal_name")?.takeIf { it.isNotBlank() },
                medalLevel = medal?.intOrNull("level", "medal_level")?.takeIf { it > 0 },
                guardLevel = medal?.intOrNull("guard_level") ?: item.intOrNull("guard_level") ?: 0,
            )
        }
    }

    fun cleanText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return htmlTag.replace(raw, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
    }
}
