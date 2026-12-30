package dev.biliglass.data.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.BiliEndpoints
import dev.biliglass.data.settings.arr
import dev.biliglass.data.settings.bool
import dev.biliglass.data.settings.csrfMissingRejection
import dev.biliglass.data.settings.csrfOrNull
import dev.biliglass.data.settings.double
import dev.biliglass.data.settings.int
import dev.biliglass.data.settings.long
import dev.biliglass.data.settings.loginRequiredRejection
import dev.biliglass.data.settings.missingLoginFailure
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.objects
import dev.biliglass.data.settings.str
import dev.biliglass.data.settings.strings
import dev.biliglass.data.settings.uploadMultipart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicLong

internal fun normalizeDynamicMediaUrl(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        text.startsWith("//") -> "https:$text"
        text.startsWith("http://", ignoreCase = true) -> "https://${text.substring(7)}"
        else -> text
    }
}

private const val FEED_FEATURES =
    "itemOpusStyle,listOnlyfans,opusBigCover,onlyfansVote,onlyfansAssetsV2,decorationCard," +
        "forwardListHidden,ugcDelete,onlyfansQaCard,commentsNewVersion,avatarAutoTheme,sunflowerStyle," +
        "cardsEnhance,eva3CardOpus,eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"

private const val DETAIL_FEATURES =
    "itemOpusStyle,opusBigCover,onlyfansVote,endFooterHidden,decorationCard,onlyfansAssetsV2,ugcDelete," +
        "onlyfansQaCard,editable,opusPrivateVisible,avatarAutoTheme,sunflowerStyle,cardsEnhance,eva3CardOpus," +
        "eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"

object DynamicJsonParser {
    fun parsePage(data: JsonObject?): DynamicPage {
        val items = parseItems(data?.arr("items"))
        val offset = data?.str("offset")?.takeIf { it.isNotBlank() }
        val hasMore = data?.bool("has_more") ?: false
        return DynamicPage(items = items, nextOffset = offset, hasMore = hasMore)
    }

    fun parseItems(array: JsonArray?): List<DynamicItem> =
        array?.mapNotNull { (it as? JsonObject)?.let(::parseItem) }.orEmpty()

    fun parseItem(obj: JsonObject): DynamicItem? {
        val basic = obj.obj("basic")
        val modules = obj.obj("modules")
        val dynamic = modules.obj("module_dynamic") ?: obj.obj("module_dynamic")
        val author = parseAuthor(modules.obj("module_author") ?: obj.obj("module_author"))
        val descObj = dynamic.obj("desc")
        val major = dynamic.obj("major")
        val opus = major.obj("opus")
        val title = modules.obj("module_tag")?.str("text")?.takeIf { it.isNotBlank() }
            ?: opus?.str("title")?.takeIf { it.isNotBlank() }
        val contentParts = buildList {
            descObj?.let { richText(it) }?.takeIf { it.isNotBlank() }?.let(::add)
            opus?.obj("summary")?.let { richText(it) }?.takeIf { it.isNotBlank() }?.let(::add)
        }.distinct()
        val images = extractImages(major)
        val video = parseVideoCard(major)
        val live = parseLiveCard(major)
        val type = obj.str("type").orEmpty()
        val article = parseArticleCard(basic, major, opus, type, images)
        val topic = dynamic.obj("topic")?.let { topic ->
            DynamicTopic(id = topic.long("id"), name = topic.str("name").orEmpty())
        }?.takeIf { it.name.isNotBlank() || it.id != null }
        val additional = dynamic.obj("additional")
        val vote = parseVoteInfo(additional.obj("vote"))
        val reserve = parseReserveInfo(additional.obj("reserve"))
        val stats = parseStats(modules.obj("module_stat"))
        val forward = obj.obj("orig")?.let(::parseItem)
        val id = obj.str("id_str")?.takeIf { it.isNotBlank() }
            ?: obj.str("id")?.takeIf { it.isNotBlank() }
            ?: basic?.str("rid_str")?.takeIf { it.isNotBlank() }
            ?: return null
        return DynamicItem(
            id = id,
            type = type,
            author = author,
            content = contentParts.joinToString("\n").trim(),
            title = title,
            images = images,
            topic = topic,
            video = video,
            article = article,
            live = live,
            forward = forward,
            vote = vote,
            reserve = reserve,
            stats = stats,
            commentType = basic?.int("comment_type") ?: 0,
            commentId = basic?.str("comment_id_str")?.toLongOrNull(),
            visible = obj.bool("visible") ?: true,
        )
    }

    private fun parseAuthor(obj: JsonObject?): DynamicAuthor? {
        obj ?: return null
        val vipLabel = obj.obj("vip")?.obj("label")?.str("text")
        val official = obj.obj("official")?.str("desc") ?: obj.obj("official_verify")?.str("desc")
        return DynamicAuthor(
            mid = obj.long("mid") ?: 0L,
            name = obj.str("name") ?: obj.str("uname").orEmpty(),
            face = normalizeUrl(obj.str("face") ?: obj.str("avatar")),
            pubAction = obj.str("pub_action").orEmpty(),
            pubTime = obj.str("pub_time").orEmpty(),
            pubTs = obj.long("pub_ts"),
            isTop = obj.bool("is_top") ?: false,
            badgeText = obj.obj("icon_badge")?.str("text"),
            officialText = official,
            vipLabel = vipLabel,
        )
    }

    private fun richText(obj: JsonObject): String {
        obj.str("text")?.takeIf { it.isNotBlank() }?.let { return it }
        return obj.objects("rich_text_nodes").joinToString("") { node ->
            node.str("text") ?: node.str("orig_text") ?: ""
        }
    }

    private fun firstUrl(obj: JsonObject?, vararg keys: String): String? =
        obj?.let { source ->
            keys.asSequence().mapNotNull { key -> normalizeUrl(source.str(key)) }.firstOrNull()
        }

    private fun extractImages(major: JsonObject?): List<String> {
        if (major == null) return emptyList()
        val urls = mutableListOf<String>()
        major.obj("opus").objects("pics").forEach { pic ->
            firstUrl(pic, "url", "src")?.let(urls::add)
        }
        major.obj("draw").objects("items").forEach { pic ->
            firstUrl(pic, "src", "url")?.let(urls::add)
        }
        major.obj("article").strings("covers").forEach { url ->
            normalizeUrl(url)?.let(urls::add)
        }
        return urls.distinct()
    }

    private fun parseVideoCard(major: JsonObject?): DynamicVideoCard? {
        major ?: return null
        val archive = major.obj("archive") ?: major.obj("ugc_season") ?: major.obj("pgc")
            ?: major.obj("courses") ?: return null
        val title = archive.str("title")?.takeIf { it.isNotBlank() } ?: return null
        val stat = archive.obj("stat")
        val isPgc = major.obj("pgc") != null
        val rawBvid = archive.str("bvid")?.trim()?.takeIf { it.isNotEmpty() }
        val courses = major.obj("courses")
        return DynamicVideoCard(
            bvid = rawBvid,
            aid = archive.long("aid") ?: if (!isPgc && rawBvid != null) archive.long("id") else null,
            cid = archive.long("cid") ?: archive.long("first_cid"),
            epid = archive.long("epid"),
            seasonId = archive.long("season_id") ?: courses?.long("id"),
            title = title,
            cover = firstUrl(archive, "cover", "pic"),
            durationText = archive.str("duration_text") ?: archive.str("duration") ?: "",
            author = archive.obj("owner")?.str("name") ?: archive.str("author"),
            playText = stat?.str("play") ?: archive.str("play"),
            danmuText = stat?.str("danmaku") ?: archive.str("danmaku"),
            jumpUrl = archive.str("jump_url"),
            badgeText = archive.obj("badge")?.str("text"),
        )
    }

    private fun parseLiveCard(major: JsonObject?): DynamicLiveCard? {
        major ?: return null
        val liveRcmd = major.obj("live_rcmd") ?: major.obj("subscription_new")?.obj("live_rcmd")
        if (liveRcmd != null) {
            val contentObj = liveRcmd.obj("content")
                ?: liveRcmd.str("content")?.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                }
            val info = contentObj?.obj("live_play_info") ?: contentObj
            if (info != null) {
                val roomId = info.long("room_id") ?: info.long("id")
                val liveStatus = info.int("live_status") ?: 1
                val title = info.str("title")?.takeIf { it.isNotBlank() }
                    ?: if (liveStatus == 1) "正在直播" else "直播动态"
                val watched = info.obj("watched_show")
                val watchedText = watched?.str("text_large")?.takeIf { it.isNotBlank() }
                    ?: watched?.str("text_small")?.takeIf { it.isNotBlank() }
                val areaName = info.str("area_name")?.takeIf { it.isNotBlank() }
                    ?: info.str("parent_area_name")?.takeIf { it.isNotBlank() }
                val badgeText = if (liveStatus == 1) "直播中" else "直播结束"
                return DynamicLiveCard(
                    roomId = roomId,
                    title = title,
                    cover = firstUrl(info, "cover", "user_cover", "keyframe"),
                    areaName = areaName,
                    watchedText = watchedText,
                    liveStatus = liveStatus,
                    badgeText = badgeText,
                    jumpUrl = info.str("link") ?: info.str("jump_url"),
                )
            }
        }
        val live = major.obj("live") ?: return null
        val roomId = live.long("id") ?: live.long("room_id")
        val liveStatus = live.int("live_state") ?: live.int("live_status") ?: 1
        val badge = live.obj("badge")?.str("text")?.takeIf { it.isNotBlank() }
            ?: if (liveStatus == 1) "直播中" else "直播结束"
        val title = live.str("title")?.takeIf { it.isNotBlank() }
            ?: if (liveStatus == 1) "正在直播" else "直播动态"
        return DynamicLiveCard(
            roomId = roomId,
            title = title,
            cover = firstUrl(live, "cover", "pic"),
            areaName = live.str("desc_first")?.takeIf { it.isNotBlank() },
            watchedText = live.str("desc_second")?.takeIf { it.isNotBlank() },
            liveStatus = liveStatus,
            badgeText = badge,
            jumpUrl = live.str("jump_url"),
        )
    }

    private fun parseArticleCard(
        basic: JsonObject?,
        major: JsonObject?,
        opus: JsonObject?,
        type: String,
        images: List<String>,
    ): DynamicArticleCard? {
        val article = major?.obj("article")
        val rawJumpUrl = article?.str("jump_url") ?: major?.str("jump_url") ?: opus?.str("jump_url")
        val jumpUrl = normalizeUrl(rawJumpUrl) ?: rawJumpUrl
        val looksLikeArticle = type == "DYNAMIC_TYPE_ARTICLE" || major?.str("type") == "MAJOR_TYPE_ARTICLE" ||
            jumpUrl?.contains("/read/cv") == true || opus?.str("jump_url")?.contains("/read/cv") == true
        if (!looksLikeArticle) return null
        val cvid = article?.long("id")?.takeIf { it > 0L }
            ?: extractCvid(jumpUrl)
            ?: basic?.takeIf { it.int("comment_type") == 12 }?.str("comment_id_str")?.toLongOrNull()?.takeIf { it > 0L }
            ?: basic?.str("rid_str")?.toLongOrNull()?.takeIf { it in 1L..9_999_999_999L }
            ?: opus?.str("id")?.toLongOrNull()?.takeIf { it in 1L..9_999_999_999L }
        val title = article?.str("title")?.takeIf { it.isNotBlank() }
            ?: opus?.str("title")?.takeIf { it.isNotBlank() }
            ?: "专栏"
        val cover = firstUrl(article, "cover")
            ?: article?.strings("covers").orEmpty()
                .asSequence()
                .mapNotNull(::normalizeUrl)
                .firstOrNull()
            ?: images.firstOrNull()
        return DynamicArticleCard(
            cvid = cvid,
            title = title,
            cover = cover,
            summary = article?.str("desc") ?: opus?.obj("summary")?.let(::richText).orEmpty(),
            author = article?.obj("author")?.str("name") ?: major?.obj("author")?.str("name"),
            readText = article?.obj("stat")?.str("view") ?: article?.str("read"),
            jumpUrl = jumpUrl,
        )
    }

    private fun extractCvid(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        return Regex("(?:read/cv|/cv|bilibili://article/)(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun parseStats(stat: JsonObject?): DynamicStats {
        stat ?: return DynamicStats()
        val likeObj = stat.obj("like")
        val liked = likeObj?.bool("status") ?: likeObj?.str("status")?.contains("LIKE", ignoreCase = true) ?: false
        return DynamicStats(
            likeCount = likeObj?.long("count") ?: 0L,
            commentCount = stat.obj("comment")?.long("count") ?: 0L,
            forwardCount = stat.obj("forward")?.long("count") ?: 0L,
            favoriteCount = stat.obj("favorite")?.long("count") ?: 0L,
            liked = liked,
        )
    }

    fun parseVoteInfo(obj: JsonObject?): DynamicVoteInfo? {
        obj ?: return null
        val id = obj.long("vote_id") ?: obj.long("id") ?: return null
        val options = obj.objects("options").mapIndexed { index, option ->
            DynamicVoteOption(
                index = option.int("opt_idx") ?: index,
                text = option.str("opt_desc").orEmpty(),
                count = option.long("cnt") ?: 0L,
                selected = option.bool("is_selected") ?: false,
                imageUrl = normalizeUrl(option.str("img_url")),
            )
        }
        val myVotes = obj.arr("my_votes")?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }.orEmpty()
        val selectedMarked = options.map { it.copy(selected = it.selected || it.index in myVotes) }
        val choiceCount = (obj.int("choice_cnt") ?: options.size).coerceAtLeast(1)
        return DynamicVoteInfo(
            voteId = id,
            title = obj.str("title").orEmpty(),
            description = obj.str("desc") ?: obj.str("description").orEmpty(),
            options = selectedMarked,
            endTime = obj.long("end_time"),
            multiSelect = choiceCount > 1,
            choiceCount = choiceCount,
            anonymous = (obj.int("status") ?: 0) == 1,
            totalVotes = obj.long("join_num") ?: selectedMarked.sumOf { it.count },
            voted = selectedMarked.any { it.selected },
            type = obj.int("type") ?: if (options.any { !it.imageUrl.isNullOrBlank() }) 1 else 0,
        )
    }

    fun parseReserveInfo(obj: JsonObject?): DynamicReserveInfo? {
        obj ?: return null
        val state = obj.int("state")
        if (state == -1) return null
        // Dynamic reserve cards use `rid`; the reserve-info endpoint uses `id`.
        val id = obj.long("rid") ?: obj.long("sid") ?: obj.long("reserve_id") ?: obj.long("id")
        val title = obj.str("title")?.takeIf { it.isNotBlank() } ?: return null
        val desc1 = obj.obj("desc1")?.str("text").orEmpty()
        val desc2 = obj.obj("desc2")?.str("text").orEmpty()
        val desc3 = obj.obj("desc3")?.str("text").orEmpty()
        val desc3JumpUrl = obj.obj("desc3")?.str("jump_url")
        val desc = obj.str("desc") ?: obj.str("description")
            ?: listOf(desc1, desc2).filter { it.isNotBlank() }.joinToString(" ")
        val button = obj.obj("button")
        val buttonStatus = button?.int("status")
        val buttonType = button?.int("type")
        val reserved = when {
            buttonStatus != null && buttonType != null -> buttonStatus == buttonType
            obj.int("is_follow") != null -> obj.int("is_follow") == 1
            obj.int("reserved") != null -> obj.int("reserved") == 1
            else -> false
        }
        return DynamicReserveInfo(
            reserveId = id,
            title = title,
            description = desc,
            description2 = desc2,
            description3 = desc3,
            description3JumpUrl = desc3JumpUrl,
            liveStartTime = obj.long("live_plan_start_time"),
            reserveTotal = obj.long("total") ?: obj.long("reserve_total") ?: 0L,
            reserved = reserved,
            state = state,
            buttonStatus = buttonStatus,
            buttonType = buttonType,
            checkText = button?.obj("check")?.str("text"),
            uncheckText = button?.obj("uncheck")?.str("text"),
            buttonDisabled = button?.obj("uncheck")?.int("disable") == 1,
            jumpUrl = button?.str("jump_url"),
            jumpText = button?.obj("jump_style")?.str("text"),
        )
    }

    fun parseCommentPage(data: JsonObject?, page: Int): DynamicCommentPage {
        val replies = data.objects("replies").mapNotNull(::parseComment)
        val pageInfo = data?.obj("page")
        val count = pageInfo?.long("count") ?: 0L
        val size = pageInfo?.long("size") ?: 20L
        val hasMore = count > page * size
        return DynamicCommentPage(items = replies, page = page, hasMore = hasMore)
    }

    private fun parseComment(obj: JsonObject): DynamicComment? {
        val rpid = obj.long("rpid") ?: return null
        val member = obj.obj("member")
        val content = obj.obj("content")
        return DynamicComment(
            rpid = rpid,
            mid = obj.long("mid") ?: member?.long("mid") ?: 0L,
            authorName = member?.str("uname").orEmpty(),
            authorFace = normalizeUrl(member?.str("avatar") ?: member?.str("face")),
            message = content?.str("message").orEmpty(),
            timeText = formatCommentTime(obj.long("ctime")),
            likeCount = obj.long("like") ?: 0L,
            replies = obj.objects("replies").mapNotNull(::parseComment),
        )
    }

    private fun normalizeUrl(raw: String?): String? = normalizeDynamicMediaUrl(raw)

    private fun formatCommentTime(seconds: Long?): String {
        if (seconds == null || seconds <= 0L) return ""
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                .format(java.util.Date(seconds * 1000L))
        }.getOrDefault(seconds.toString())
    }
}

class DynamicsRepository(
    private val api: ApiClient,
    private val httpClients: HttpClients,
    private val endpoints: BiliEndpoints = BiliEndpoints.Default,
    private val wbi: WbiSigner = WbiSigner(httpClients, navUrl = endpoints.api("/x/web-interface/nav")),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val uploadFallbackCounter = AtomicLong(0L)

    private fun normalizeUrl(raw: String?): String? = normalizeDynamicMediaUrl(raw)

    suspend fun loadFeed(
        tab: DynamicsFeedTab,
        cursor: String? = null,
        hostMid: Long? = null,
    ): ApiResult<DynamicPage> {
        if (tab == DynamicsFeedTab.Recommend) return loadRecommend()
        if (tab != DynamicsFeedTab.Topic && hostMid == null && httpClients.router.snapshot(AccountRole.Main).isAnonymous) {
            return missingLoginFailure("登录后查看关注动态")
        }
        val apiType = tab.apiType ?: "all"
        if (hostMid != null) {
            return api.getEnvelope(
                role = AccountRole.Main,
                path = "/x/polymer/web-dynamic/v1/feed/all",
                query = buildMap {
                    put("type", apiType)
                    put("host_mid", hostMid.toString())
                    if (!cursor.isNullOrBlank()) put("offset", cursor)
                    put("features", FEED_FEATURES)
                },
                queryKey = "dynamics-up-feed:$apiType:$hostMid:$cursor",
            ).mapData { DynamicJsonParser.parsePage(it) }
        }
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/polymer/web-dynamic/v1/feed/all",
            query = buildMap {
                put("type", apiType)
                if (!cursor.isNullOrBlank()) put("offset", cursor)
                put("features", FEED_FEATURES)
            },
            queryKey = "dynamics-feed:$apiType:$cursor",
        ).mapData { DynamicJsonParser.parsePage(it) }
    }

    suspend fun loadUpList(offset: String? = null): ApiResult<DynamicUpPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/polymer/web-dynamic/v1/uplist",
        query = buildMap {
            if (!offset.isNullOrBlank()) put("offset", offset)
            put("platform", "web")
            put("web_location", "333.1365")
        },
        queryKey = "dynamics-up-list:$offset",
    ).mapData { data ->
        val list = data.obj("up_list") ?: data
        val items = list.objects("items").mapNotNull { item ->
            val mid = item.long("mid") ?: return@mapNotNull null
            DynamicUp(
                mid = mid,
                name = item.str("uname") ?: item.str("name") ?: "UID $mid",
                face = normalizeUrl(item.str("face")),
                hasUpdate = item.bool("has_update") ?: false,
            )
        }
        DynamicUpPage(
            items = items,
            offset = list.str("offset")?.takeIf { it.isNotBlank() },
            hasMore = list.bool("has_more") ?: false,
        )
    }

    suspend fun searchMentions(keyword: String? = null): ApiResult<List<DynamicMentionGroup>> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/polymer/web-dynamic/v1/mention/search",
        query = buildMap {
            keyword?.trim()?.takeIf { it.isNotEmpty() }?.let { put("keyword", it) }
            put("web_location", "333.1365")
        },
        queryKey = "dynamics-mention:${keyword?.trim().orEmpty()}",
    ).mapData { data ->
        parseMentionGroups(data)
    }

    fun parseMentionGroups(data: JsonObject?): List<DynamicMentionGroup> {
        if (data == null) return emptyList()
        return data.objects("groups").mapNotNull { group ->
            val items = group.objects("items").mapNotNull { item ->
                val uid = item.long("uid") ?: item.str("uid")?.toLongOrNull() ?: return@mapNotNull null
                val name = item.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                DynamicMentionUser(
                    uid = uid,
                    name = name,
                    face = normalizeUrl(item.str("face")),
                    fans = item.long("fans") ?: 0L,
                )
            }
            if (items.isEmpty()) return@mapNotNull null
            DynamicMentionGroup(
                groupName = group.str("group_name").orEmpty(),
                items = items,
            )
        }
    }

    /** Recommended video stream shown in the dynamic page's recommendation tab. */
    suspend fun loadRecommend(): ApiResult<DynamicPage> {
        val signed = wbi.signOrOriginal(
            mapOf(
                "version" to "1",
                "feed_version" to "V8",
                "homepage_ver" to "1",
                "ps" to "20",
                "fresh_idx" to "0",
                "brush" to "0",
                "fresh_type" to "4",
                "web_location" to "1430650",
            ),
        )
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/web-interface/wbi/index/top/feed/rcmd",
            query = signed,
            queryKey = "dynamics-recommend",
        ).mapData { data ->
            val items = data.objects("item").mapNotNull { raw ->
                val goto = raw.str("goto")
                if (goto != null && goto != "av") return@mapNotNull null
                val bvid = raw.str("bvid")
                val aid = raw.long("id") ?: raw.long("aid")
                if (bvid.isNullOrBlank() && aid == null) return@mapNotNull null
                val owner = raw.obj("owner")
                val stat = raw.obj("stat")
                val duration = raw.long("duration") ?: 0L
                DynamicItem(
                    id = "recommend-${bvid ?: aid}",
                    type = "DYNAMIC_TYPE_AV",
                    author = DynamicAuthor(
                        mid = owner?.long("mid") ?: 0L,
                        name = owner?.str("name").orEmpty(),
                        face = normalizeUrl(owner?.str("face")),
                        pubTime = formatRecommendPubTime(raw.long("pubdate")),
                        pubTs = raw.long("pubdate"),
                    ),
                    content = raw.str("desc").orEmpty(),
                    title = raw.str("title").orEmpty(),
                    video = DynamicVideoCard(
                        bvid = bvid,
                        aid = aid,
                        cid = raw.long("cid"),
                        title = raw.str("title").orEmpty(),
                        cover = normalizeUrl(raw.str("pic")),
                        durationText = if (duration > 0) "%d:%02d".format(duration / 60, duration % 60) else "",
                        author = owner?.str("name"),
                        playText = stat?.long("view")?.toString(),
                        danmuText = stat?.long("danmaku")?.toString(),
                    ),
                    stats = DynamicStats(
                        likeCount = stat?.long("like") ?: 0L,
                        commentCount = stat?.long("reply") ?: 0L,
                        forwardCount = stat?.long("share") ?: 0L,
                        favoriteCount = stat?.long("favorite") ?: 0L,
                    ),
                )
            }
            DynamicPage(items = items, nextOffset = null, hasMore = false)
        }
    }

    suspend fun loadDetail(dynamicId: String, type: Int? = null): ApiResult<DynamicItem> {
        if (dynamicId.isBlank()) {
            return protocolFailure("缺少动态 ID", "missing-dynamic-id")
        }
        val query = buildMap {
            put("id", dynamicId.trim())
            if (type != null && type > 0) put("type", type.toString())
            put("timezone_offset", "-480")
            put("features", DETAIL_FEATURES)
            put("gaia_source", "Athena")
            put("web_location", "333.1330")
            put("x-bili-device-req-json", "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1330\"}")
            val csrf = httpClients.router.snapshot(AccountRole.Main).csrfOrNull()
            if (!csrf.isNullOrBlank()) put("csrf", csrf)
        }
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/polymer/web-dynamic/v1/detail",
            query = query,
            queryKey = "dynamic-detail:$dynamicId",
        ).mapData { data ->
            val item = data.obj("item") ?: data
            DynamicJsonParser.parseItem(item)
                ?: throw IllegalArgumentException("missing dynamic item")
        }
    }

    suspend fun like(dynamicId: String, up: Boolean): WriteOutcome<Unit> {
        if (isSyntheticRecommendId(dynamicId)) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("推荐视频请进入播放页点赞", "synthetic-recommend-id"),
                FailureLayer.Business,
            )
        }
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val desiredLiked = up
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/dyn/thumb",
            query = mapOf("csrf" to csrf),
            form = mapOf(
                "dyn_id_str" to dynamicId,
                "up" to if (up) "1" else "2",
                "spmid" to "333.1365.0.0",
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val result = loadDetail(dynamicId)) {
                    is ApiResult.Success -> if (result.value.stats.liked == desiredLiked) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("点赞状态尚未同步", "like-state-mismatch"),
                            "like-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun publish(request: DynamicComposeRequest): WriteOutcome<DynamicPublishResult> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (request.text.isBlank() && request.images.isEmpty() && request.voteId == null &&
            request.repostDynamicId == null && request.repostRid == null
        ) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("请输入动态内容或添加图片", "empty-dynamic"),
                FailureLayer.Business,
            )
        }
        val mid = snapshot.accountId ?: return loginRequiredRejection()
        val nowSeconds = clock() / 1_000L
        val uploadPrefix = if (request.repostRid != null) 0L else mid
        val uploadId = "${uploadPrefix}_${nowSeconds}_${1000 + (uploadFallbackCounter.incrementAndGet() % 9000L).toInt()}"
        val dynReq = buildJsonObject {
            put("content", buildJsonObject {
                put("contents", buildJsonArray {
                    if (request.text.isNotBlank()) {
                        add(buildJsonObject {
                            put("raw_text", request.text.take(2_000))
                            put("type", 1)
                            put("biz_id", "")
                        })
                    }
                    if (request.voteId != null) {
                        add(buildJsonObject {
                            put("raw_text", " ${request.voteTitle ?: "投票"} ")
                            put("type", 4)
                            put("biz_id", request.voteId.toString())
                        })
                        add(buildJsonObject {
                            put("raw_text", " ")
                            put("type", 1)
                            put("biz_id", "")
                        })
                    }
                })
                request.title?.takeIf { it.isNotBlank() }?.let { put("title", it.take(80)) }
            })
            if (request.privatePub || request.publishTimeSeconds != null || request.replyOption != DynamicReplyOption.Allow) {
                put("option", buildJsonObject {
                    if (request.privatePub) put("private_pub", 1)
                    request.publishTimeSeconds?.let { put("timer_pub_time", it) }
                    when (request.replyOption) {
                        DynamicReplyOption.Close -> put("close_comment", 1)
                        DynamicReplyOption.Choose -> put("up_choose_comment", 1)
                        DynamicReplyOption.Allow -> Unit
                    }
                })
            }
            put(
                "scene",
                when {
                    request.repostRid != null -> 5
                    request.repostDynamicId != null -> 4
                    request.images.isNotEmpty() -> 2
                    else -> 1
                },
            )
            if (request.images.isNotEmpty()) {
                put("pics", buildJsonArray {
                    request.images.forEach { image ->
                        add(buildJsonObject {
                            put("img_width", image.width ?: 0)
                            put("img_height", image.height ?: 0)
                            put("img_size", image.sizeKb ?: 0.0)
                            put("img_src", image.imageUrl)
                        })
                    }
                })
            }
            request.reserve?.let { reserve ->
                put("attach_card", buildJsonObject {
                    put("common_card", buildJsonObject {
                        put("type", 14)
                        put("biz_id", reserve.reserveId ?: 0L)
                        put("reserve_source", 0)
                        put("reserve_lottery", 0)
                    })
                })
            }
            put("upload_id", uploadId)
            put("meta", buildJsonObject {
                put("app_meta", buildJsonObject {
                    put("from", "create.dynamic.web")
                    put("mobi_app", "web")
                })
            })
            request.topic?.takeIf { it.id != null && it.name.isNotBlank() }?.let { topic ->
                put("topic", buildJsonObject {
                    put("id", topic.id)
                    put("name", topic.name)
                    put("from_source", "dyn.web.list")
                    put("from_topic_id", 0)
                })
            }
        }
        val body = buildJsonObject {
            put("dyn_req", dynReq)
            if (request.repostDynamicId != null || request.repostRid != null) {
                put("web_repost_src", buildJsonObject {
                    request.repostDynamicId?.takeIf { it.isNotBlank() }?.let { put("dyn_id_str", it) }
                    if (request.repostRid != null && request.repostDynType != null) {
                        put("revs_id", buildJsonObject {
                            put("dyn_type", request.repostDynType)
                            put("rid", request.repostRid)
                        })
                    }
                })
            }
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/create/dyn",
            query = mapOf(
                "platform" to "web",
                "csrf" to csrf,
                "x-bili-device-req-json" to "{\"platform\": \"web\", \"device\": \"pc\"}",
                "x-bili-web-req-json" to "{\"spm_id\": \"333.999\"}",
            ),
            jsonBody = body.toString(),
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val dynId = data?.str("dyn_id") ?: data?.str("dynamic_id") ?: data?.str("id_str")
                ApiResult.Success(DynamicPublishResult(dynId))
            },
        )
    }

    suspend fun edit(
        dynamicId: String,
        request: DynamicComposeRequest,
        existingVoteId: Long? = null,
    ): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (dynamicId.isBlank()) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("缺少要编辑的动态 ID", "missing-edit-id"),
                FailureLayer.Business,
            )
        }
        val voteId = request.voteId ?: existingVoteId
        if (request.text.isBlank() && request.images.isEmpty() && voteId == null) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("编辑后的动态不能为空", "empty-dynamic"),
                FailureLayer.Business,
            )
        }
        val mid = snapshot.accountId ?: return loginRequiredRejection()
        val nowSeconds = clock() / 1_000L
        val uploadId = "${mid}_${nowSeconds}_${1000 + (uploadFallbackCounter.incrementAndGet() % 9000L).toInt()}"
        val dynReq = buildDynRequestObject(request, uploadId, voteId)
        val body = buildJsonObject {
            put("dyn_req", dynReq)
            put("dyn_id_str", dynamicId.trim())
            request.topic?.takeIf { it.id != null && it.name.isNotBlank() }?.let { topic ->
                put("topic", buildJsonObject {
                    put("id", topic.id)
                    put("name", topic.name)
                    put("from_source", "dyn.web.list")
                    put("from_topic_id", 0)
                })
            }
            request.repostDynamicId?.takeIf { it.isNotBlank() }?.let { repostId ->
                put("web_repost_src", buildJsonObject { put("dyn_id_str", repostId) })
            }
        }
        val signedQuery = wbi.signOrOriginal(
            mapOf(
                "platform" to "web",
                "csrf" to csrf,
                "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1368\"}",
                "w_dyn_req.upload_id" to uploadId,
                "w_dyn_req.meta" to "{\"app_meta\":{\"from\":\"create.dynamic.web\",\"mobi_app\":\"web\"}}",
            ),
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/edit/dyn",
            query = signedQuery,
            jsonBody = body.toString(),
            parse = { ApiResult.Success(Unit) },
        )
    }

    private fun buildDynRequestObject(
        request: DynamicComposeRequest,
        uploadId: String,
        voteId: Long?,
    ): JsonObject = buildJsonObject {
        put("content", buildJsonObject {
            put("contents", buildJsonArray {
                if (request.text.isNotBlank()) {
                    add(buildJsonObject {
                        put("raw_text", request.text.take(2_000))
                        put("type", 1)
                        put("biz_id", "")
                    })
                }
                if (voteId != null) {
                    add(buildJsonObject {
                        put("raw_text", " ${request.voteTitle ?: "投票"} ")
                        put("type", 4)
                        put("biz_id", voteId.toString())
                    })
                }
            })
            request.title?.takeIf { it.isNotBlank() }?.let { put("title", it.take(80)) }
        })
        if (request.privatePub || request.publishTimeSeconds != null || request.replyOption != DynamicReplyOption.Allow) {
            put("option", buildJsonObject {
                if (request.privatePub) put("private_pub", 1)
                request.publishTimeSeconds?.let { put("timer_pub_time", it) }
                when (request.replyOption) {
                    DynamicReplyOption.Close -> put("close_comment", 1)
                    DynamicReplyOption.Choose -> put("up_choose_comment", 1)
                    DynamicReplyOption.Allow -> Unit
                }
            })
        }
        put(
            "scene",
            when {
                request.repostRid != null -> 5
                request.repostDynamicId != null -> 4
                request.images.isNotEmpty() -> 2
                else -> 1
            },
        )
        if (request.images.isNotEmpty()) {
            put("pics", buildJsonArray {
                request.images.forEach { image ->
                    add(buildJsonObject {
                        put("img_width", image.width ?: 0)
                        put("img_height", image.height ?: 0)
                        put("img_size", image.sizeKb ?: 0.0)
                        put("img_src", image.imageUrl)
                    })
                }
            })
        }
        request.reserve?.let { reserve ->
            put("attach_card", buildJsonObject {
                put("common_card", buildJsonObject {
                    put("type", 14)
                    put("biz_id", reserve.reserveId ?: 0L)
                    put("reserve_source", 0)
                    put("reserve_lottery", 0)
                })
            })
        }
        put("upload_id", uploadId)
        put("meta", buildJsonObject {
            put("app_meta", buildJsonObject {
                put("from", "create.dynamic.web")
                put("mobi_app", "web")
            })
        })
    }

    /** Forwards an existing dynamic (optionally with comment text) via the create endpoint. */
    suspend fun repost(
        dynamicId: String,
        dynType: Int = 1,
        rid: Long? = null,
        text: String = "",
    ): WriteOutcome<DynamicPublishResult> {
        if (isSyntheticRecommendId(dynamicId) && rid == null) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("推荐条目不支持直接作为动态转发", "synthetic-recommend-id"),
                FailureLayer.Business,
            )
        }
        if (dynamicId.isBlank() && rid == null) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("缺少要转发的动态或视频", "empty-repost"),
                FailureLayer.Business,
            )
        }
        return publish(
            DynamicComposeRequest(
                text = text.trim(),
                repostDynamicId = dynamicId.takeIf { it.isNotBlank() },
                repostDynType = dynType,
                repostRid = rid,
            ),
        )
    }

    suspend fun delete(dynamicId: String): WriteOutcome<Unit> {
        if (isSyntheticRecommendId(dynamicId)) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("推荐条目不可删除", "synthetic-recommend-id"),
                FailureLayer.Business,
            )
        }
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/operate/remove",
            query = mapOf("platform" to "web", "csrf" to csrf),
            form = mapOf("dyn_id_str" to dynamicId),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val detail = loadDetail(dynamicId)) {
                    is ApiResult.Success -> WriteOutcome.Uncertain(
                        DomainError.BusinessRejected("删除状态尚未同步", "delete-state-mismatch"),
                        "delete-state-mismatch",
                    )
                    is ApiResult.Failure -> if (detail.error is DomainError.Unavailable) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        throw IllegalStateException("status query failed")
                    }
                }
            },
        )
    }

    suspend fun setTop(dynamicId: String, top: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = if (top) "/x/dynamic/feed/space/set_top" else "/x/dynamic/feed/space/rm_top",
            query = mapOf("csrf" to csrf),
            form = mapOf("dyn_str" to dynamicId),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val detail = loadDetail(dynamicId)) {
                    is ApiResult.Success -> if ((detail.value.author?.isTop ?: false) == top) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("置顶状态尚未同步", "top-state-mismatch"),
                            "top-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun uploadImage(
        bytes: ByteArray,
        fileName: String,
        mimeType: String = "image/jpeg",
    ): WriteOutcome<UploadedDynamicImage> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (bytes.isEmpty()) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("图片内容为空", "empty-image"),
                FailureLayer.Business,
            )
        }
        return uploadMultipart(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.api("/x/dynamic/feed/draw/upload_bfs"),
            fields = mapOf(
                "category" to "daily",
                "biz" to "new_dyn",
                "csrf" to csrf,
            ),
            fileField = "file_up",
            fileName = fileName,
            mimeType = mimeType,
            bytes = bytes,
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val url = data?.str("image_url") ?: data?.str("url")
                    ?: throw IllegalArgumentException("missing image url")
                UploadedDynamicImage(
                    imageUrl = url,
                    width = data.int("image_width"),
                    height = data.int("image_height"),
                    sizeKb = data.double("img_size"),
                )
            },
        )
    }

    suspend fun loadComments(
        commentId: Long?,
        commentType: Int,
        page: Int = 1,
        pageSize: Int = 20,
    ): ApiResult<DynamicCommentPage> {
        if (commentId == null || commentId <= 0L || commentType <= 0) {
            return ApiResult.Success(DynamicCommentPage(emptyList(), page = page, hasMore = false))
        }
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/v2/reply",
            query = mapOf(
                "oid" to commentId.toString(),
                "type" to commentType.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 40).toString(),
                "sort" to "2",
            ),
            queryKey = "dynamic-comments:$commentId:$commentType:$page",
        ).mapData { data -> DynamicJsonParser.parseCommentPage(data, page) }
    }

    suspend fun postComment(
        commentId: Long,
        commentType: Int,
        message: String,
        root: Long? = null,
        parent: Long? = null,
    ): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val text = message.trim()
        if (text.isEmpty()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("评论内容不能为空", "empty-comment"),
            FailureLayer.Business,
        )
        val form = buildMap {
            put("type", commentType.toString())
            put("oid", commentId.toString())
            put("message", text.take(1_000))
            put("plat", "1")
            put("csrf", csrf)
            if (root != null && root > 0L) put("root", root.toString())
            if (parent != null && parent > 0L) put("parent", parent.toString())
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/add",
            form = form,
            parse = { envelope ->
                val rpid = (envelope.data as? JsonObject)?.obj("reply")?.long("rpid")
                    ?: (envelope.data as? JsonObject)?.long("rpid")
                ApiResult.Success(rpid ?: 0L)
            },
            statusQuery = {
                when (val result = loadComments(commentId, commentType, page = 1)) {
                    is ApiResult.Success -> if (result.value.items.any { it.message.contains(text.take(40)) }) {
                        WriteOutcome.Confirmed(0L)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("评论尚未同步到列表", "comment-state-mismatch"),
                            "comment-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun loadVote(voteId: Long): ApiResult<DynamicVoteInfo> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/vote/vote_info",
        query = mapOf("vote_id" to voteId.toString()),
        queryKey = "vote:$voteId",
    ).mapData { data ->
        val voteObj = data.obj("vote_info") ?: data
        val info = DynamicJsonParser.parseVoteInfo(voteObj)
            ?: throw IllegalArgumentException("missing vote")
        val myVotes = data.arr("my_votes")
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }
            .orEmpty()
        if (myVotes.isEmpty()) {
            info
        } else {
            info.copy(
                options = info.options.map { option ->
                    option.copy(selected = option.selected || option.index in myVotes)
                },
                voted = true,
            )
        }
    }

    suspend fun createVote(request: DynamicVoteCreateRequest): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val title = request.title.trim()
        val options = request.options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (title.isEmpty() || options.size < 2) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("投票至少需要标题和两个选项", "invalid-vote"),
                FailureLayer.Business,
            )
        }
        val voteType = request.type ?: if (request.imageUrls.any { !it.isNullOrBlank() }) 1 else 0
        val imageUrls = request.imageUrls.map { it?.trim().orEmpty() }
        if (voteType == 1 && (imageUrls.size < options.size || imageUrls.take(options.size).any { it.isBlank() })) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("图片投票的每个选项都需要图片地址", "invalid-vote-image"),
                FailureLayer.Business,
            )
        }
        val body = buildJsonObject {
            put("vote_info", buildJsonObject {
                put("title", title.take(80))
                put("desc", request.description.take(400))
                put("type", voteType)
                put("choice_cnt", (request.choiceCount ?: if (request.multiSelect) 2 else 1).coerceIn(1, 20))
                put("duration", request.durationSeconds.coerceIn(60, 30 * 24 * 3600))
                put("only_fans_level", 0)
                snapshot.accountId?.let { put("vote_publisher", it) }
                put("options", buildJsonArray {
                    options.take(20).forEachIndexed { index, option ->
                        add(buildJsonObject {
                            put("opt_desc", option.take(40))
                            if (voteType == 1) put("img_url", imageUrls.getOrNull(index).orEmpty())
                        })
                    }
                })
            })
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/vote/create",
            query = mapOf("csrf" to csrf),
            jsonBody = body.toString(),
            parse = { envelope ->
                val voteId = (envelope.data as? JsonObject)?.long("vote_id")
                if (voteId == null) ApiResult.Failure(
                    error = DomainError.ProtocolFailure("投票创建响应缺少 ID", "vote-id-missing"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "vote-id-missing",
                ) else ApiResult.Success(voteId)
            },
        )
    }

    suspend fun doVote(
        voteId: Long,
        votes: List<Int>,
        anonymous: Boolean = false,
        dynamicId: String? = null,
    ): WriteOutcome<DynamicVoteInfo> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val mid = snapshot.accountId ?: return loginRequiredRejection()
        val body = buildJsonObject {
            put("vote_id", voteId)
            put("votes", buildJsonArray { votes.forEach { add(it) } })
            put("voter_uid", mid)
            put("status", if (anonymous) 1 else 0)
            put("op_bit", 0)
            put("dynamic_id", dynamicId?.toLongOrNull() ?: 0L)
            put("csrf_token", csrf)
            put("csrf", csrf)
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/vote/do_vote",
            query = mapOf("csrf" to csrf),
            jsonBody = body.toString(),
            parse = { envelope ->
                val voteObj = (envelope.data as? JsonObject)?.obj("vote_info")
                val info = DynamicJsonParser.parseVoteInfo(voteObj)
                    ?: throw IllegalArgumentException("missing vote info")
                ApiResult.Success(info)
            },
            statusQuery = {
                when (val result = loadVote(voteId)) {
                    is ApiResult.Success -> {
                        val allSelected = votes.all { index -> result.value.options.any { it.index == index && it.selected } }
                        if (allSelected) {
                            WriteOutcome.Confirmed(result.value)
                        } else {
                            throw IllegalStateException("vote state not confirmed")
                        }
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun updateVote(voteId: Long, request: DynamicVoteCreateRequest): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val title = request.title.trim()
        val options = request.options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (voteId <= 0L || title.isEmpty() || options.size < 2) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("更新投票需要有效 ID、标题和至少两个选项", "invalid-vote"),
                FailureLayer.Business,
            )
        }
        val voteType = request.type ?: if (request.imageUrls.any { !it.isNullOrBlank() }) 1 else 0
        val imageUrls = request.imageUrls.map { it?.trim().orEmpty() }
        if (voteType == 1 && (imageUrls.size < options.size || imageUrls.take(options.size).any { it.isBlank() })) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("图片投票的每个选项都需要图片地址", "invalid-vote-image"),
                FailureLayer.Business,
            )
        }
        val body = buildJsonObject {
            put("vote_info", buildJsonObject {
                put("vote_id", voteId)
                put("title", title.take(80))
                put("desc", request.description.take(400))
                put("type", voteType)
                put("choice_cnt", (request.choiceCount ?: if (request.multiSelect) 2 else 1).coerceIn(1, 20))
                put("duration", request.durationSeconds.coerceIn(60, 30 * 24 * 3600))
                put("only_fans_level", 0)
                snapshot.accountId?.let { put("vote_publisher", it) }
                put("options", buildJsonArray {
                    options.take(20).forEachIndexed { index, option ->
                        add(buildJsonObject {
                            put("opt_desc", option.take(40))
                            if (voteType == 1) put("img_url", imageUrls.getOrNull(index).orEmpty())
                        })
                    }
                })
            })
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/vote/update",
            query = mapOf("csrf" to csrf),
            jsonBody = body.toString(),
            parse = { envelope ->
                val updatedId = (envelope.data as? JsonObject)?.long("vote_id") ?: voteId
                ApiResult.Success(updatedId)
            },
        )
    }

    suspend fun createReserve(title: String, livePlanStartTime: Long, subType: Int = 0): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (title.isBlank()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("预约标题不能为空", "empty-reserve"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/new-reserve/up/reserve/create",
            form = mapOf(
                "type" to "2",
                "sub_type" to subType.toString(),
                "from" to "1",
                "title" to title.trim().take(80),
                "live_plan_start_time" to livePlanStartTime.toString(),
                "csrf" to csrf,
            ),
            parse = { envelope ->
                val sid = (envelope.data as? JsonObject)?.long("sid")
                if (sid == null) ApiResult.Failure(
                    error = DomainError.ProtocolFailure("预约创建响应缺少 ID", "reserve-id-missing"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "reserve-id-missing",
                ) else ApiResult.Success(sid)
            },
        )
    }

    /** Clicks a reserve button on a dynamic; status is verified against the detail endpoint. */
    suspend fun clickReserve(
        dynamicId: String,
        reserve: DynamicReserveInfo,
        currentlyReserved: Boolean? = null,
    ): WriteOutcome<DynamicReserveInfo> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val reserveId = reserve.reserveId ?: return WriteOutcome.Rejected(
            DomainError.BusinessRejected("预约信息缺少 ID", "missing-reserve-id"),
            FailureLayer.Business,
        )
        val reserved = currentlyReserved ?: reserve.reserved
        val currentStatus = reserve.buttonStatus ?: if (reserved) 2 else 1
        val body = buildJsonObject {
            put("reserve_id", reserveId)
            put("cur_btn_status", currentStatus)
            put("dynamic_id_str", dynamicId)
            put("reserve_total", reserve.reserveTotal)
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/reserve/click",
            query = mapOf("csrf" to csrf),
            jsonBody = body.toString(),
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val total = data?.long("reserve_update") ?: reserve.reserveTotal
                val finalStatus = data?.int("final_btn_status")
                val btnType = reserve.buttonType
                val nowReserved = if (finalStatus != null && btnType != null) {
                    finalStatus == btnType
                } else {
                    when (finalStatus) {
                        2 -> false
                        1 -> true
                        else -> !reserved
                    }
                }
                ApiResult.Success(
                    reserve.copy(
                        reserveTotal = total,
                        reserved = nowReserved,
                        buttonStatus = finalStatus ?: currentStatus,
                        description = data?.str("desc_update") ?: reserve.description,
                    ),
                )
            },
            statusQuery = {
                when (val detail = loadDetail(dynamicId)) {
                    is ApiResult.Success -> {
                        val latest = detail.value.reserve
                        if (latest != null && latest.reserved == !reserved) {
                            WriteOutcome.Confirmed(latest)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.BusinessRejected("预约状态尚未同步", "reserve-state-mismatch"),
                                "reserve-state-mismatch",
                            )
                        }
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun updateReserve(
        sid: Long,
        title: String,
        livePlanStartTime: Long,
        subType: Int = 0,
    ): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/new-reserve/up/reserve/update",
            form = mapOf(
                "type" to "2",
                "sub_type" to subType.toString(),
                "from" to "1",
                "title" to title.trim().take(80),
                "live_plan_start_time" to livePlanStartTime.toString(),
                "id" to sid.toString(),
                "csrf" to csrf,
            ),
            parse = { envelope ->
                val newId = (envelope.data as? JsonObject)?.long("sid") ?: sid
                ApiResult.Success(newId)
            },
        )
    }

    suspend fun loadReserveInfo(sid: Long): ApiResult<DynamicReserveInfo> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/new-reserve/up/reserve/info",
        query = mapOf("from" to "1", "id" to sid.toString(), "web_location" to "333.1365"),
        queryKey = "reserve-info:$sid",
    ).mapData { data ->
        DynamicJsonParser.parseReserveInfo(data) ?: throw IllegalArgumentException("missing reserve")
    }

    private fun protocolFailure(message: String, diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message, diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )
}

internal fun <T, R> ApiResult<T>.mapData(transform: (JsonObject) -> R): ApiResult<R> = when (this) {
    is ApiResult.Failure -> this
    is ApiResult.Success -> {
        val data = when (val raw = value) {
            is ApiEnvelope -> raw.data as? JsonObject
            is JsonObject -> raw
            else -> null
        }
        if (data == null) {
            ApiResult.Failure(
                error = DomainError.ProtocolFailure("响应缺少数据对象", "missing-data-object"),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                businessCode = businessCode,
                diagnostic = "missing-data-object",
            )
        } else {
            try {
                ApiResult.Success(transform(data), httpStatus = httpStatus, businessCode = businessCode)
            } catch (_: Exception) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("响应数据解析失败", "data-parse"),
                    layer = FailureLayer.Protocol,
                    httpStatus = httpStatus,
                    businessCode = businessCode,
                    diagnostic = "data-parse",
                )
            }
        }
    }
}

internal fun formatRecommendPubTime(pubdateSec: Long?, nowSec: Long = System.currentTimeMillis() / 1000L): String {
    val ts = pubdateSec?.takeIf { it > 0L } ?: return ""
    val diff = (nowSec - ts).coerceAtLeast(0L)
    return when {
        diff < 60L -> "刚刚"
        diff < 3600L -> "${diff / 60L}分钟前"
        diff < 86_400L -> "${diff / 3600L}小时前"
        diff < 86_400L * 2L -> "昨天"
        else -> {
            val millis = ts * 1000L
            val nowCal = java.util.Calendar.getInstance().apply { timeInMillis = nowSec * 1000L }
            val itemCal = java.util.Calendar.getInstance().apply { timeInMillis = millis }
            val pattern = if (nowCal.get(java.util.Calendar.YEAR) == itemCal.get(java.util.Calendar.YEAR)) {
                "MM-dd"
            } else {
                "yyyy-MM-dd"
            }
            runCatching {
                java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(millis))
            }.getOrDefault("")
        }
    }
}

internal fun isSyntheticRecommendId(dynamicId: String?): Boolean =
    dynamicId?.trim()?.startsWith("recommend-", ignoreCase = true) == true
