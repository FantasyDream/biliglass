package dev.biliglass.data.member

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.DynamicJsonParser
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.dynamics.mapData
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.BiliAppSign
import dev.biliglass.data.settings.BiliEndpoints
import dev.biliglass.data.settings.arr
import dev.biliglass.data.settings.bool
import dev.biliglass.data.settings.csrfMissingRejection
import dev.biliglass.data.settings.csrfOrNull
import dev.biliglass.data.settings.double
import dev.biliglass.data.settings.int
import dev.biliglass.data.settings.loginRequiredRejection
import dev.biliglass.data.settings.long
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.objects
import dev.biliglass.data.settings.str
import dev.biliglass.data.settings.strings
import dev.biliglass.data.settings.uploadMultipart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private data class RelationState(
    val attribute: Int,
    val special: Boolean,
) {
    val followed: Boolean get() = attribute > 0 && attribute != 128 && attribute != -1
    val blocked: Boolean get() = attribute == 128 || attribute == -1
}

class MemberRepository(
    private val api: ApiClient,
    private val httpClients: HttpClients,
    private val endpoints: BiliEndpoints = BiliEndpoints.Default,
    private val wbi: WbiSigner = WbiSigner(httpClients, navUrl = endpoints.api("/x/web-interface/nav")),
) {
    suspend fun loadCard(mid: Long): ApiResult<MemberCard> {
        if (mid <= 0L) return protocolFailure("缺少用户 ID", "missing-mid")
        val cardResult = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/web-interface/card",
            query = mapOf("mid" to mid.toString(), "photo" to "false"),
            queryKey = "member-card:$mid",
        )
        if (cardResult is ApiResult.Failure) return cardResult
        val data = ((cardResult as ApiResult.Success).value.data as? JsonObject)
            ?: return protocolFailure("用户资料响应缺少数据", "member-card-data")
        val card = data.obj("card")
        val relation = card?.obj("relation") ?: data.obj("relation")
        val relationState = (loadRelationState(mid) as? ApiResult.Success<RelationState>)?.value
        val statResult = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation/stat",
            query = mapOf("vmid" to mid.toString()),
            queryKey = "member-stat:$mid",
        )
        val stat = when (statResult) {
            is ApiResult.Success -> statResult.value.data as? JsonObject
            is ApiResult.Failure -> null
        }
        val official = card?.obj("Official") ?: card?.obj("official_verify")
        val vipLabel = card?.obj("vip")?.obj("label")?.str("text")
        val attribute = relationState?.attribute ?: relation?.int("status") ?: 0
        return ApiResult.Success(
            MemberCard(
                mid = card?.str("mid")?.toLongOrNull() ?: mid,
                name = card?.str("name") ?: card?.str("uname") ?: "UID $mid",
                face = normalizeUrl(card?.str("face") ?: card?.str("avatar")),
                sign = card?.str("sign") ?: card?.str("signature").orEmpty(),
                fans = stat?.long("follower") ?: data.long("follower") ?: card?.long("fans") ?: 0L,
                following = stat?.long("following") ?: card?.long("attention") ?: 0L,
                archiveCount = data.long("archive_count") ?: card?.long("archive_count") ?: card?.long("archive") ?: 0L,
                level = card?.obj("level_info")?.int("current_level") ?: 0,
                officialText = official?.str("title") ?: official?.str("desc"),
                vipLabel = vipLabel,
                isFollowed = relation?.int("is_follow") == 1 || relationState?.followed == true ||
                    (relation?.int("is_follow") == null && attribute > 0 && attribute != 128 && attribute != -1),
                isFollowedBy = relation?.int("is_followed") == 1 || attribute == 6,
                isBlocked = relationState?.blocked == true || attribute == 128 || attribute == -1,
                isSpecialFollowed = relationState?.special == true || relation?.int("status") == -10 || attribute == -10,
                relationAttribute = attribute,
            ),
            httpStatus = cardResult.httpStatus,
        )
    }

    suspend fun loadSpace(mid: Long): ApiResult<MemberSpaceData> =
        when (val card = loadCard(mid)) {
            is ApiResult.Failure -> card
            is ApiResult.Success -> ApiResult.Success(MemberSpaceData(card.value), httpStatus = card.httpStatus)
        }

    suspend fun loadVideos(mid: Long, page: Int = 1, pageSize: Int = 30): ApiResult<MemberVideoPage> {
        val params = mapOf(
            "mid" to mid.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 50).toString(),
            "tid" to "0",
            "order" to "pubdate",
            "platform" to "web",
        )
        val signed = wbi.signOrOriginal(params)
        val primary = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/space/wbi/arc/search",
            query = signed,
            queryKey = "member-videos:$mid:$page",
        )
        val result = if (primary is ApiResult.Success) primary else api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/space/arc/search",
            query = params,
            queryKey = "member-videos-unsigned:$mid:$page",
        )
        return result.mapData { data ->
            val list = data.obj("list")
            val vlist = list?.objects("vlist").orEmpty()
            val total = data.obj("page")?.long("count") ?: list?.long("count") ?: 0L
            val items = vlist.map { item ->
                MemberVideoItem(
                    bvid = item.str("bvid"),
                    aid = item.long("aid") ?: item.long("id"),
                    cid = item.long("cid") ?: item.long("first_cid"),
                    title = item.str("title").orEmpty(),
                    cover = normalizeUrl(item.str("pic") ?: item.str("cover")),
                    durationText = item.str("length") ?: item.str("duration").orEmpty(),
                    author = item.str("author"),
                    playCount = item.long("play") ?: 0L,
                    danmuCount = item.long("danmaku") ?: item.long("video_review") ?: 0L,
                    publishedText = item.str("publish_time_text") ?: item.long("created")?.toString(),
                )
            }
            MemberVideoPage(items = items, page = page, hasMore = if (total > 0L) page * pageSize < total else vlist.size >= pageSize)
        }
    }

    suspend fun loadDynamics(mid: Long, offset: String? = null): ApiResult<MemberDynamicsPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/polymer/web-dynamic/v1/feed/space",
        query = buildMap {
            put("host_mid", mid.toString())
            if (!offset.isNullOrBlank()) put("offset", offset)
            put("timezone_offset", "-480")
            put("platform", "web")
            put("web_location", "333.1387")
            put("features", "itemOpusStyle,listOnlyfans,opusBigCover,onlyfansVote,onlyfansAssetsV2,decorationCard")
        },
        queryKey = "member-dynamics:$mid:$offset",
    ).mapData { data ->
        val page = DynamicJsonParser.parsePage(data)
        MemberDynamicsPage(page.items, page.nextOffset, page.hasMore)
    }

    suspend fun loadArticles(mid: Long, page: Int = 1, pageSize: Int = 10): ApiResult<MemberArticlePage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.app("/x/v2/space/article"),
        query = mapOf(
            "build" to "8430300",
            "channel" to "master",
            "version" to "8.43.0",
            "c_locale" to "zh_CN",
            "mobi_app" to "android",
            "platform" to "android",
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 30).toString(),
            "s_locale" to "zh_CN",
            "statistics" to APP_STATISTICS,
            "vmid" to mid.toString(),
        ),
        queryKey = "member-articles:$mid:$page",
    ).mapData { data ->
        val article = data.obj("article") ?: data
        val items = article?.objects("item").orEmpty().mapNotNull { item ->
            val uri = item.str("uri").orEmpty()
            val cvid = Regex("(?:read/cv|cv)(\\d+)").find(uri)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: item.long("id") ?: return@mapNotNull null
            MemberArticleItem(
                cvid = cvid,
                title = item.str("title").orEmpty(),
                cover = normalizeUrl(item.strings("origin_image_urls").firstOrNull()),
                summary = item.str("summary").orEmpty(),
                publishTimeText = item.str("publish_time_text"),
                readCount = item.obj("stats")?.long("view") ?: item.long("view") ?: 0L,
            )
        }
        val total = article?.long("count") ?: 0L
        MemberArticlePage(items, page, if (total > 0L) page * pageSize < total else items.size >= pageSize)
    }

    suspend fun loadFavorites(mid: Long, page: Int = 1, pageSize: Int = 20): ApiResult<MemberFavoritePage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/v3/fav/folder/created/list",
        query = mapOf("up_mid" to mid.toString(), "pn" to page.coerceAtLeast(1).toString(), "ps" to pageSize.coerceIn(1, 50).toString()),
        queryKey = "member-favorites:$mid:$page",
    ).mapData { data ->
        val total = data.long("count") ?: 0L
        val hasMoreField = data.bool("has_more")
        val items = data.objects("list").mapNotNull { folder ->
            parseFavoriteFolder(folder) ?: return@mapNotNull null
        }
        MemberFavoritePage(
            items,
            page,
            hasMoreField ?: if (total > 0L) page * pageSize < total else items.size >= pageSize,
        )
    }

    suspend fun loadBangumi(mid: Long, page: Int = 1, pageSize: Int = 20): ApiResult<MemberBangumiPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/space/bangumi/follow/list",
        query = mapOf(
            "type" to "1",
            "follow_status" to "0",
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 50).toString(),
            "vmid" to mid.toString(),
        ),
        queryKey = "member-bangumi:$mid:$page",
    ).mapData { data ->
        val total = data.long("total") ?: 0L
        val items = data.objects("list").mapNotNull { item ->
            val seasonId = item.long("season_id") ?: item.long("seasonId") ?: return@mapNotNull null
            MemberBangumiItem(
                seasonId = seasonId,
                title = item.str("title") ?: "番剧",
                cover = normalizeUrl(item.str("cover")),
                url = item.str("url"),
                statusText = item.obj("new_ep")?.str("index_show"),
                progressText = item.obj("progress")?.str("last_ep_index")?.let { "看到第 $it 话" },
            )
        }
        MemberBangumiPage(items, page, if (total > 0L) page * pageSize < total else items.size >= pageSize)
    }

    suspend fun loadFavoriteResources(
        mediaId: Long,
        page: Int = 1,
        pageSize: Int = 20,
    ): ApiResult<MemberFavoriteResourcePage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/v3/fav/resource/list",
        query = mapOf(
            "media_id" to mediaId.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 40).toString(),
            "keyword" to "",
            "order" to "mtime",
            "type" to "0",
            "tid" to "0",
            "platform" to "web",
        ),
        queryKey = "fav-resources:$mediaId:$page",
    ).mapData { data ->
        val medias = data.objects("medias")
        val items = medias.mapNotNull { item ->
            val id = item.long("id") ?: item.long("aid") ?: return@mapNotNull null
            val duration = item.long("duration") ?: 0L
            MemberFavoriteResource(
                id = id,
                type = item.int("type") ?: 0,
                title = item.str("title").orEmpty().ifBlank { "收藏内容" },
                cover = normalizeUrl(item.str("cover")),
                durationText = if (duration > 0L) "%d:%02d".format(duration / 60, duration % 60) else null,
                author = item.obj("upper")?.str("name"),
                bvid = item.str("bvid") ?: item.str("bv_id"),
                aid = item.long("aid") ?: item.long("id"),
                seasonId = item.obj("ogv")?.long("season_id"),
            )
        }
        val total = data.obj("info")?.long("media_count") ?: data.long("count")
        MemberFavoriteResourcePage(
            items = items,
            page = page,
            hasMore = data.bool("has_more") ?: (items.size >= pageSize),
            total = total,
            folder = data.obj("info")?.let(::parseFavoriteFolder),
        )
    }

    suspend fun loadFavoriteFolderInfo(
        mediaId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<MemberFavoriteFolder> {
        if (mediaId <= 0L) return protocolFailure("缺少收藏夹 ID", "fav-folder-missing-id")
        return api.getEnvelope(
            role = role,
            path = endpoints.api("/x/v3/fav/folder/info"),
            query = mapOf("media_id" to mediaId.toString(), "platform" to "web"),
            queryKey = "fav-folder-info:$mediaId",
        ).mapData { data ->
            val folder = parseFavoriteFolder(data.obj("info") ?: data)
                ?: throw IllegalStateException("missing favorite folder")
            folder
        }
    }

    /** Collects or uncollects a public favorite folder, then verifies fav_state after writes. */
    suspend fun setFavoriteFolderCollected(
        mediaId: Long,
        collect: Boolean,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<Unit> {
        if (mediaId <= 0L) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("收藏夹 ID 无效", "fav-folder-invalid-id"),
            FailureLayer.Business,
        )
        val snapshot = httpClients.router.snapshot(role)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val path = if (collect) "/x/v3/fav/folder/fav" else "/x/v3/fav/folder/unfav"
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = endpoints.api(path),
            form = mapOf("media_id" to mediaId.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val check = loadFavoriteFolderInfo(mediaId, role)) {
                    is ApiResult.Success -> if (check.value.favState == collect) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("收藏夹状态尚未确认", "fav-folder-toggle-unconfirmed"),
                            "fav-folder-toggle-unconfirmed",
                        )
                    }
                    is ApiResult.Failure -> WriteOutcome.Uncertain(
                        check.error,
                        check.diagnostic ?: "fav-folder-toggle-check-failed",
                    )
                }
            },
        )
    }

    private fun parseFavoriteFolder(folder: JsonObject): MemberFavoriteFolder? {
        val mediaId = folder.long("media_id") ?: folder.long("id") ?: return null
        if (mediaId <= 0L) return null
        val attr = folder.int("attr")
        val publicFlag = folder.int("is_public")
        val isPublic = when {
            attr != null -> (attr and 1) == 0
            publicFlag != null -> publicFlag == 1
            else -> true
        }
        val upper = folder.obj("upper")
        return MemberFavoriteFolder(
            mediaId = mediaId,
            fid = folder.long("fid"),
            title = folder.str("title")?.takeIf { it.isNotBlank() } ?: "收藏夹",
            cover = normalizeUrl(folder.str("cover")),
            count = folder.long("media_count") ?: folder.long("count") ?: 0L,
            isPublic = isPublic,
            intro = folder.str("intro").orEmpty(),
            ownerName = upper?.str("name"),
            ownerMid = upper?.long("mid") ?: folder.long("mid"),
            favState = folder.int("fav_state") == 1,
        )
    }

    suspend fun loadOpus(mid: Long, page: Int = 1, offset: String? = null): ApiResult<MemberContentPage> {
        val params = buildMap {
            put("host_mid", mid.toString())
            put("page", page.coerceAtLeast(1).toString())
            put("offset", offset.orEmpty())
            put("type", "all")
            put("web_location", "333.1387")
        }
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/polymer/web-dynamic/v1/opus/feed/space",
            query = wbi.signOrOriginal(params),
            queryKey = "member-opus:$mid:$page:$offset",
        ).mapData { data ->
            val items = data.objects("items").mapNotNull { item ->
                val id = item.str("opus_id") ?: item.str("id") ?: item.str("dynamic_id") ?: return@mapNotNull null
                val cover = item.obj("cover")?.let { it.str("url") ?: it.str("src") }
                    ?: item.str("cover")
                val content = (item.str("content") ?: item.str("summary") ?: "").trim()
                MemberContentItem(
                    id = id,
                    title = content.lineSequence().firstOrNull()?.take(80)?.ifBlank { "图文动态" } ?: "图文动态",
                    cover = normalizeUrl(cover),
                    subtitle = content.take(120).takeIf { it.isNotBlank() },
                    url = "https://www.bilibili.com/opus/$id",
                )
            }
            MemberContentPage(
                items = items,
                page = page,
                hasMore = data.bool("has_more") ?: false,
                nextOffset = data.str("offset")?.takeIf { it.isNotBlank() },
            )
        }
    }

    suspend fun loadAudio(mid: Long, page: Int = 1): ApiResult<MemberContentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.api("/audio/music-service/web/song/upper"),
        query = mapOf(
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to "20",
            "order" to "1",
            "uid" to mid.toString(),
            "web_location" to "333.1387",
        ),
        queryKey = "member-audio:$mid:$page",
    ).mapData { data ->
        val items = data.objects("data").mapNotNull { item ->
            val id = item.long("id") ?: return@mapNotNull null
            MemberContentItem(
                id = id.toString(),
                title = item.str("title") ?: "音频",
                cover = normalizeUrl(item.str("cover")),
                subtitle = item.obj("statistic")?.let { stat ->
                    val play = stat.long("play") ?: 0L
                    val collect = stat.long("collect") ?: 0L
                    "$play 播放 · $collect 收藏"
                },
                bvid = item.str("bvid"),
                aid = item.long("aid"),
                cid = item.long("cid"),
                url = item.long("aid")?.let { "https://www.bilibili.com/video/av$it" },
            )
        }
        val total = data.long("totalSize")
        MemberContentPage(
            items = items,
            page = page,
            hasMore = if (total != null) page * 20L < total else items.size >= 20,
        )
    }

    suspend fun loadCheese(mid: Long, page: Int = 1): ApiResult<MemberContentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.api("/pugv/app/web/season/page"),
        query = mapOf(
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to "30",
            "mid" to mid.toString(),
            "web_location" to "333.1387",
        ),
        queryKey = "member-cheese:$mid:$page",
    ).mapData { data ->
        val items = data.objects("items").mapNotNull { item ->
            val seasonId = item.long("season_id") ?: item.long("id") ?: return@mapNotNull null
            MemberContentItem(
                id = seasonId.toString(),
                title = item.str("title") ?: "课堂",
                cover = normalizeUrl(item.str("cover")),
                subtitle = item.str("status") ?: item.str("subtitle"),
                seasonId = seasonId,
                url = "https://www.bilibili.com/cheese/play/ss$seasonId",
            )
        }
        MemberContentPage(
            items = items,
            page = page,
            hasMore = data.obj("page")?.bool("next") ?: data.bool("has_more") ?: (items.size >= 30),
        )
    }

    suspend fun loadLikes(mid: Long, page: Int = 1): ApiResult<MemberContentPage> =
        loadCoinLikeArc(mid, page, coin = false)

    suspend fun loadCoins(mid: Long, page: Int = 1): ApiResult<MemberContentPage> =
        loadCoinLikeArc(mid, page, coin = true)

    private suspend fun loadCoinLikeArc(mid: Long, page: Int, coin: Boolean): ApiResult<MemberContentPage> =
        api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.app(if (coin) "/x/v2/space/coinarc" else "/x/v2/space/likearc"),
            query = mapOf("pn" to page.coerceAtLeast(1).toString(), "ps" to "20", "vmid" to mid.toString()),
            queryKey = "member-${if (coin) "coins" else "likes"}:$mid:$page",
        ).mapData { data ->
            val items = data.arr("item")?.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val uri = item.str("uri") ?: item.str("param").orEmpty()
                val bvid = Regex("BV[0-9A-Za-z]+").find(uri)?.value
                val aid = Regex("/video/(?:av)?(\\d+)").find(uri)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: Regex("aid=(\\d+)").find(uri)?.groupValues?.getOrNull(1)?.toLongOrNull()
                val duration = item.long("duration") ?: 0L
                MemberContentItem(
                    id = bvid ?: aid?.toString() ?: item.str("title") ?: return@mapNotNull null,
                    title = item.str("title") ?: "视频",
                    cover = normalizeUrl(item.str("cover")),
                    subtitle = listOfNotNull(
                        item.long("play")?.let { "${formatCompactCount(it)}播放" },
                        if (duration > 0) "%02d:%02d".format(duration / 60, duration % 60) else null,
                    ).joinToString(" · ").takeIf { it.isNotBlank() },
                    bvid = bvid,
                    aid = aid,
                    url = uri.takeIf { it.startsWith("http") || it.contains("bilibili.com") },
                )
            }.orEmpty()
            val count = data.long("count") ?: 0L
            MemberContentPage(
                items = items,
                page = page,
                hasMore = if (count > 0L) page * 20L < count else items.size >= 20,
            )
        }

    /** Comic list is an app-only endpoint; errors are surfaced verbatim by the page. */
    suspend fun loadComic(mid: Long, page: Int = 1): ApiResult<MemberContentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.app("/x/v2/space/comic"),
        query = mapOf(
            "vmid" to mid.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to "20",
            "build" to "8430300",
            "version" to "8.43.0",
            "c_locale" to "zh_CN",
            "channel" to "master",
            "mobi_app" to "android",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "statistics" to APP_STATISTICS,
        ),
        queryKey = "member-comic:$mid:$page",
    ).mapData { data ->
        val raw = data.arr("item") ?: data.arr("list") ?: data.arr("comic")
        val items = raw?.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val param = item.str("param")?.takeIf { it.isNotBlank() }
            val id = param ?: item.str("id") ?: item.str("comic_id") ?: item.str("title") ?: return@mapNotNull null
            val subtitle = listOfNotNull(
                item.str("styles")?.takeIf { it.isNotBlank() },
                item.str("label")?.takeIf { it.isNotBlank() },
                item.str("sub_title")?.takeIf { it.isNotBlank() },
                item.str("status")?.takeIf { it.isNotBlank() },
            ).distinct().joinToString(" · ").takeIf { it.isNotBlank() }
            MemberContentItem(
                id = id,
                title = item.str("title") ?: "漫画",
                cover = normalizeUrl(item.str("cover") ?: item.str("horizontal_cover")),
                subtitle = subtitle,
                url = param?.let { "https://manga.bilibili.com/detail/mc$it" },
            )
        }.orEmpty()
        val count = data.long("count")
        MemberContentPage(
            items = items,
            page = page,
            hasMore = if (count != null) page * 20L < count else items.size >= 20,
        )
    }

    suspend fun loadGuards(mid: Long, page: Int = 1): ApiResult<MemberContentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.live("/xlive/app-ucenter/v1/guard/MainGuardCardAll"),
        query = mapOf("page" to page.coerceAtLeast(1).toString(), "page_size" to "20", "ruid" to mid.toString()),
        queryKey = "member-guards:$mid:$page",
    ).mapData { data ->
        val items = data.objects("guard_top_list").mapNotNull { item ->
            val uid = item.long("uid") ?: return@mapNotNull null
            MemberContentItem(
                id = uid.toString(),
                title = item.str("username") ?: "UID $uid",
                cover = normalizeUrl(item.str("face")),
                subtitle = when (item.int("guard_level")) {
                    1 -> "总督"
                    2 -> "提督"
                    3 -> "舰长"
                    else -> "大航海"
                },
                mid = uid,
                url = "https://space.bilibili.com/$uid",
            )
        }
        MemberContentPage(
            items = items,
            page = page,
            hasMore = (data.int("has_more") ?: 0) == 1,
        )
    }

    suspend fun loadMedals(mid: Long, page: Int = 1): ApiResult<MemberContentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.live("/xlive/app-ucenter/v1/fansMedal/panel"),
        query = mapOf("page" to page.coerceAtLeast(1).toString(), "page_size" to "20", "target_id" to mid.toString()),
        queryKey = "member-medals:$mid:$page",
    ).mapData { data ->
        val entries = data.objects("special_list") + data.objects("list")
        val items = entries.mapIndexed { index, item ->
            val medal = item.obj("medal")
            val uinfo = item.obj("uinfo_medal")
            val anchor = item.obj("anchor_info")
            val name = uinfo?.str("name") ?: uinfo?.str("medal_name")
                ?: medal?.str("medal_name") ?: anchor?.str("nick_name") ?: "粉丝勋章"
            val anchorMid = anchor?.long("mid") ?: uinfo?.long("ruid")
            MemberContentItem(
                id = uinfo?.long("id")?.toString() ?: "$mid-medal-$page-$index",
                title = name,
                cover = normalizeUrl(
                    anchor?.str("face") ?: anchor?.str("avatar") ?: item.str("target_icon") ?: uinfo?.str("medal_color"),
                ),
                subtitle = listOfNotNull(
                    anchor?.str("nick_name")?.let { "主播：$it" },
                    uinfo?.int("level")?.let { "等级 $it" },
                    medal?.long("intimacy")?.let { "亲密度 $it" },
                ).joinToString(" · "),
                mid = anchorMid,
                url = item.str("link") ?: anchorMid?.let { "https://space.bilibili.com/$it" },
                medalId = uinfo?.long("id"),
                wearing = medal?.int("wearing_status") == 1,
            )
        }
        MemberContentPage(
            items = items,
            page = page,
            hasMore = data.obj("page_info")?.bool("has_more") ?: (items.size >= 20),
        )
    }

    suspend fun loadChargingRank(mid: Long, page: Int = 1): ApiResult<MemberContentPage> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        val csrf = snapshot.csrfOrNull().orEmpty()
        return api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.api("/x/upower/up/member/rank/v2"),
            query = buildMap {
                put("up_mid", mid.toString())
                put("pn", page.coerceAtLeast(1).toString())
                put("ps", "100")
                put("mobi_app", "web")
                put("web_location", "333.1196")
                if (csrf.isNotBlank()) put("csrf", csrf)
            },
            queryKey = "member-charging:$mid:$page",
        ).mapData { data ->
            val items = data.objects("rank_info").mapNotNull { item ->
                val uid = item.long("mid") ?: return@mapNotNull null
                MemberContentItem(
                    id = uid.toString(),
                    title = item.str("nickname") ?: "UID $uid",
                    cover = normalizeUrl(item.str("avatar")),
                    subtitle = item.long("day")?.let { "充电 $it 天" } ?: "充电用户",
                    mid = uid,
                )
            }
            MemberContentPage(items = items, page = page, hasMore = false)
        }
    }

    suspend fun wearFansMedal(medalId: Long): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (medalId <= 0L) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("勋章 ID 无效", "invalid-medal"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.live("/xlive/app-ucenter/v1/fansMedal/wear"),
            form = mapOf(
                "medal_id" to medalId.toString(),
                "target_id" to "0",
                "room_id" to "0",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun takeOffFansMedal(): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.live("/xlive/app-ucenter/v1/fansMedal/take_off"),
            form = mapOf(
                "target_id" to "0",
                "room_id" to "0",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    /** Marketplace listing requires app signing/access_key; keep an explicit reason instead of faking. */
    suspend fun loadShop(mid: Long): ApiResult<MemberContentPage> = ApiResult.Failure(
        error = DomainError.ProtocolFailure(
            "店铺列表需要 App 签名凭据，当前版本仅保留入口并明确提示",
            "shop-requires-app-auth",
        ),
        layer = FailureLayer.Business,
        diagnostic = "shop-requires-app-auth",
    )

    suspend fun loadFollowings(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        keyword: String? = null,
        orderType: String = "",
    ): ApiResult<RelationPage> {
        val baseParams = mapOf(
            "vmid" to mid.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 50).toString(),
            "order" to "desc",
            "order_type" to orderType,
        )
        val path: String
        val query: Map<String, String>
        if (keyword.isNullOrBlank()) {
            path = "/x/relation/followings"
            query = baseParams
        } else {
            path = "/x/relation/followings/search"
            query = wbi.signOrOriginal(
                baseParams + mapOf(
                    "gaia_source" to "main_web",
                    "name" to keyword.trim(),
                    "order_type" to "attention",
                    "web_location" to "333.999",
                ),
            )
        }
        return api.getEnvelope(
            role = AccountRole.Main,
            path = path,
            query = query,
            queryKey = "followings:$mid:$page:$keyword",
        ).mapData { data -> parseRelationPage(data, page, pageSize, following = true) }
    }

    suspend fun loadFans(mid: Long, page: Int = 1, pageSize: Int = 20): ApiResult<RelationPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/relation/fans",
        query = mapOf(
            "vmid" to mid.toString(),
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to pageSize.coerceIn(1, 50).toString(),
            "order" to "desc",
            "order_type" to "attention",
        ),
        queryKey = "fans:$mid:$page",
    ).mapData { data -> parseRelationPage(data, page, pageSize, fans = true) }

    suspend fun loadCommonFollowings(mid: Long, page: Int = 1, pageSize: Int = 20): ApiResult<RelationPage> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginFailure("登录后查看共同关注")
        val csrf = snapshot.csrfOrNull() ?: ""
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation/same/followings",
            query = mapOf(
                "vmid" to mid.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 50).toString(),
                "csrf" to csrf,
                "web_location" to "333.789",
                "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.789\"}",
            ),
            queryKey = "common-followings:$mid:$page",
        ).mapData { data -> parseRelationPage(data, page, pageSize, following = true) }
    }

    suspend fun loadBlacklist(page: Int = 1, pageSize: Int = 50): ApiResult<RelationPage> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginFailure("登录后查看黑名单")
        val csrf = snapshot.csrfOrNull().orEmpty()
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation/blacks",
            query = mapOf(
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 50).toString(),
                "re_version" to "0",
                "jsonp" to "jsonp",
                "csrf" to csrf,
            ),
            queryKey = "blacklist:$page",
        ).mapData { data ->
            val items = data.objects("list").map { item ->
                RelationUser(
                    mid = item.long("mid") ?: 0L,
                    name = item.str("uname") ?: "UID ${item.long("mid") ?: 0L}",
                    face = normalizeUrl(item.str("face")),
                    attribute = 128,
                    isFollowing = false,
                    isFollowedBy = false,
                )
            }.filter { it.mid > 0L }
            RelationPage(items, page, items.size >= pageSize, data.long("total"))
        }
    }

    suspend fun follow(mid: Long, follow: Boolean): WriteOutcome<Unit> {
        val desired = follow
        return relationModify(
            mid = mid,
            act = if (follow) 1 else 2,
            statusQuery = {
                when (val state = loadRelationState(mid)) {
                    is ApiResult.Success -> if (state.value.followed == desired) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("关注状态尚未同步", "follow-state-mismatch"),
                            "follow-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun block(mid: Long, blocked: Boolean): WriteOutcome<Unit> {
        val desired = blocked
        return relationModify(
            mid = mid,
            act = if (blocked) 5 else 6,
            statusQuery = {
                when (val state = loadRelationState(mid)) {
                    is ApiResult.Success -> if (state.value.blocked == desired) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("拉黑状态尚未同步", "block-state-mismatch"),
                            "block-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun removeFan(mid: Long): WriteOutcome<Unit> = relationModify(
        mid = mid,
        act = 7,
        statusQuery = {
            when (val card = loadCard(mid)) {
                is ApiResult.Success -> if (!card.value.isFollowedBy) {
                    WriteOutcome.Confirmed(Unit)
                } else {
                    WriteOutcome.Uncertain(
                        DomainError.BusinessRejected("移除粉丝状态尚未同步", "remove-fan-mismatch"),
                        "remove-fan-mismatch",
                    )
                }
                is ApiResult.Failure -> throw IllegalStateException("status query failed")
            }
        },
    )

    suspend fun setSpecialFollow(mid: Long, special: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = if (special) "/x/relation/tag/special/add" else "/x/relation/tag/special/del",
            form = mapOf("fid" to mid.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val state = loadRelationState(mid)) {
                    is ApiResult.Success -> if (state.value.special == special) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("特别关注状态尚未同步", "special-mismatch"),
                            "special-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun loadFollowGroups(): ApiResult<List<FollowGroup>> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginFailure("登录后管理关注分组")
        val result = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation/tags",
            queryKey = "follow-groups",
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val raw = result.value.data
                val array = raw as? JsonArray ?: (raw as? JsonObject)?.arr("list")
                val groups = array?.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val id = obj.long("tagid") ?: obj.long("id") ?: return@mapNotNull null
                    if (id == 0L) return@mapNotNull null
                    FollowGroup(
                        tagId = id,
                        name = obj.str("name") ?: obj.str("tag").orEmpty(),
                        count = obj.int("count") ?: 0,
                    )
                }.orEmpty()
                ApiResult.Success(groups, httpStatus = result.httpStatus)
            }
        }
    }

    suspend fun createFollowTag(name: String): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("分组名称不能为空", "empty-tag"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/tag/create",
            query = mapOf("x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}"),
            form = mapOf("tag" to trimmed.take(16), "csrf" to csrf),
            parse = { envelope ->
                val tagId = (envelope.data as? JsonObject)?.long("tagid")
                if (tagId == null) ApiResult.Failure(
                    DomainError.ProtocolFailure("分组创建响应缺少 ID", "tag-id-missing"),
                    FailureLayer.Protocol,
                    diagnostic = "tag-id-missing",
                ) else ApiResult.Success(tagId)
            },
        )
    }

    suspend fun updateFollowTag(tagId: Long, name: String): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (name.isBlank()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("分组名称不能为空", "empty-tag"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/tag/update",
            query = mapOf("x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}"),
            form = mapOf("tagid" to tagId.toString(), "name" to name.trim().take(16), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun deleteFollowTag(tagId: Long): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/tag/del",
            query = mapOf("x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}"),
            form = mapOf("tagid" to tagId.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val groups = loadFollowGroups()) {
                    is ApiResult.Success -> if (groups.value.none { it.tagId == tagId }) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("分组删除状态尚未同步", "tag-delete-mismatch"),
                            "tag-delete-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun setUserTags(mid: Long, tagIds: List<Long>): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val distinctTags = tagIds.filter { it > 0L }.distinct()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/tags/addUsers",
            query = mapOf("x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}"),
            form = mapOf(
                "fids" to mid.toString(),
                "tagids" to if (distinctTags.isEmpty()) "0" else distinctTags.joinToString(","),
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    /** Reads the follow-group tag IDs currently attached to a followed user. */
    suspend fun loadUserTagIds(mid: Long): ApiResult<List<Long>> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/relation",
        query = mapOf("fid" to mid.toString()),
        queryKey = "relation-tags:$mid",
    ).mapData { data ->
        data.arr("tag")?.mapNotNull { element ->
            (element as? JsonPrimitive)?.content?.toLongOrNull()
        }.orEmpty()
    }

    suspend fun sortFollowTags(tagIds: List<Long>): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/tags/update_sort",
            query = mapOf("x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}"),
            form = mapOf("tagids" to tagIds.joinToString(","), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun loadTagMembers(tagId: Long, page: Int = 1, pageSize: Int = 20): ApiResult<RelationPage> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        val vmid = snapshot.accountId ?: 0L
        val result = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation/tag",
            query = mapOf(
                "mid" to vmid.toString(),
                "tagid" to tagId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 50).toString(),
            ),
            queryKey = "tag-members:$tagId:$page",
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val raw = result.value.data
                val array = raw as? JsonArray ?: (raw as? JsonObject)?.arr("list")
                val items = parseRelationArray(array, following = true)
                ApiResult.Success(
                    RelationPage(items, page, items.size >= pageSize, null),
                    httpStatus = result.httpStatus,
                )
            }
        }
    }

    suspend fun loadMyProfile(): ApiResult<UserProfile> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginFailure("请先登录")
        val appResult = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.app("/x/v2/account/myinfo"),
            query = appInfoParams(),
            queryKey = "my-profile",
        ).mapData { data ->
            UserProfile(
                mid = data.long("mid") ?: snapshot.accountId ?: 0L,
                name = data.str("name") ?: data.str("uname").orEmpty(),
                sign = data.str("sign") ?: data.str("user_sign").orEmpty(),
                sex = data.int("sex") ?: 0,
                birthday = data.str("birthday").orEmpty(),
                face = normalizeUrl(data.str("face")),
                coins = (data.double("coins") ?: data.long("coins")?.toDouble() ?: 0.0).toInt(),
                level = data.int("level") ?: data.obj("level_info")?.int("current_level") ?: 0,
                officialText = data.obj("official")?.str("title") ?: data.obj("official")?.str("desc"),
            )
        }
        if (appResult is ApiResult.Success) return appResult
        val webResult = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/member/web/account",
            query = emptyMap(),
            queryKey = "my-profile-web",
        ).mapData { data ->
            val mid = data.long("mid") ?: snapshot.accountId ?: 0L
            val rawSex = data.str("sex").orEmpty()
            val sexInt = when (rawSex) {
                "男" -> 1
                "女" -> 2
                else -> data.int("sex") ?: 0
            }
            UserProfile(
                mid = mid,
                name = data.str("uname") ?: data.str("name").orEmpty(),
                sign = data.str("sign").orEmpty(),
                sex = sexInt,
                birthday = data.str("birthday").orEmpty(),
                face = normalizeUrl(data.str("face")),
                coins = 0,
                level = 0,
                officialText = null,
            )
        }
        if (webResult is ApiResult.Success) {
            val card = (loadCard(webResult.value.mid) as? ApiResult.Success)?.value
            val merged = if (card != null) {
                webResult.value.copy(
                    face = webResult.value.face ?: card.face,
                    level = if (webResult.value.level > 0) webResult.value.level else card.level,
                    officialText = webResult.value.officialText ?: card.officialText,
                )
            } else {
                webResult.value
            }
            return ApiResult.Success(merged, httpStatus = webResult.httpStatus)
        }
        return appResult
    }

    suspend fun updateProfileField(field: ProfileField, value: String): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val accessKey = snapshot.credentials?.accessKey?.takeIf { it.isNotBlank() }
            ?: return WriteOutcome.Rejected(
                DomainError.Permission(
                    message = "当前登录未包含 access_key，请重新登录后再修改资料",
                    diagnosticId = "missing-access-key",
                ),
                FailureLayer.Business,
            )
        val normalized = value.trim()
        val form = BiliAppSign.sign(
            buildMap {
                put("access_key", accessKey)
                appInfoParams().forEach { (key, paramValue) -> put(key, paramValue) }
                put(field.formKey, normalized)
            },
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.api("/x/member/app/${field.apiPath}/update"),
            form = form,
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val profile = loadMyProfile()) {
                    is ApiResult.Success -> {
                        val matches = when (field) {
                            ProfileField.Nickname -> profile.value.name == normalized
                            ProfileField.Sign -> profile.value.sign == normalized
                            ProfileField.Sex -> profile.value.sex == normalized.toIntOrNull()
                            ProfileField.Birthday -> profile.value.birthday == normalized
                        }
                        if (matches) {
                            WriteOutcome.Confirmed(Unit)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.BusinessRejected("资料变更尚未同步", "profile-state-mismatch"),
                                "profile-state-mismatch",
                            )
                        }
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun updateAvatar(bytes: ByteArray, fileName: String, mimeType: String = "image/jpeg"): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (isGif(bytes, fileName, mimeType)) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("头像不支持 GIF，请选择 JPG 或 PNG 图片", "gif-not-supported"),
                FailureLayer.Business,
            )
        }
        if (bytes.isEmpty()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("头像文件为空", "empty-avatar"),
            FailureLayer.Business,
        )
        val oldFace = when (val loaded = loadMyProfile()) {
            is ApiResult.Success -> loaded.value.face
            is ApiResult.Failure -> null
        }
        return uploadMultipart(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.api("/x/member/web/face/update"),
            query = mapOf("csrf" to csrf),
            fields = mapOf("dopost" to "save", "DisplayRank" to "10000", "csrf" to csrf),
            fileField = "face",
            fileName = fileName,
            mimeType = mimeType,
            bytes = bytes,
            parse = { Unit },
            statusQuery = {
                when (val profile = loadMyProfile()) {
                    is ApiResult.Success -> if (profile.value.face != null && profile.value.face != oldFace) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("头像更新尚未同步", "avatar-state-mismatch"),
                            "avatar-state-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun loadSpacePrivacy(): ApiResult<SpacePrivacySettings> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginFailure("请先登录")
        val mid = snapshot.accountId ?: return loginFailure("请先登录")
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/space/setting/app",
            query = mapOf("mid" to mid.toString()),
            queryKey = "space-privacy",
        ).mapData { data ->
            val privacy = data.obj("privacy") ?: throw IllegalArgumentException("missing privacy")
            val items = mutableListOf<PrivacySettingItem>()
            fun addGroup(group: Int, specs: List<Triple<String, String, Boolean>>) {
                specs.forEach { (key, name, reverse) ->
                    val value = privacy.int(key) ?: 0
                    items.add(PrivacySettingItem(key, name, value, reverse, group))
                }
            }
            addGroup(
                1,
                listOf(
                    Triple("fav_video", "公开我的收藏", false),
                    Triple("bangumi", "公开我的追番追剧", false),
                    Triple("comic", "公开我的追漫", false),
                    Triple("coins_video", "公开最近投币的视频", false),
                    Triple("likes_video", "公开最近点赞的视频", false),
                    Triple("played_game", "公开最近玩过的游戏", false),
                    Triple("dress_up", "公开拥有的粉丝装扮", false),
                    Triple("disable_following", "公开我的关注列表", true),
                    Triple("disable_show_fans", "公开我的粉丝列表", true),
                ),
            )
            addGroup(
                2,
                listOf(
                    Triple("close_space_medal", "公开佩戴的粉丝勋章", true),
                    Triple("only_show_wearing", "勋章墙公开显示所有粉丝勋章", true),
                    Triple("disable_show_school", "公开学校信息", true),
                ),
            )
            addGroup(
                3,
                listOf(
                    Triple("live_playback", "投稿视频列表中展现直播回放", false),
                    Triple("charge_video", "投稿视频列表中展现包月充电专属视频", false),
                    Triple("lesson_video", "投稿视频列表中展现课堂视频", false),
                ),
            )
            SpacePrivacySettings(items)
        }
    }

    private suspend fun loadRelationState(mid: Long): ApiResult<RelationState> =
        api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/relation",
            query = mapOf("fid" to mid.toString()),
            queryKey = "relation:$mid",
        ).mapData { data ->
            val attribute = data.int("attribute") ?: 0
            RelationState(
                attribute = attribute,
                special = data.int("special") == 1 || attribute == -10,
            )
        }

    /** Updates only the changed privacy switches; failure keeps the previous server values. */
    suspend fun updateSpacePrivacy(changes: Map<String, Int>): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val allowed = setOf(
            "fav_video", "bangumi", "comic", "coins_video", "likes_video", "played_game", "dress_up",
            "disable_following", "disable_show_fans", "close_space_medal", "only_show_wearing",
            "disable_show_school", "live_playback", "charge_video", "lesson_video",
        )
        val filtered = changes.filterKeys { it in allowed }.mapValues { it.value.coerceIn(0, 1) }
        if (filtered.isEmpty()) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("没有需要保存的隐私改动", "empty-privacy-change"),
                FailureLayer.Business,
            )
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/space/privacy/batch/modify",
            query = mapOf("csrf" to csrf),
            form = filtered.mapValues { it.value.toString() } + mapOf("csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val current = loadSpacePrivacy()) {
                    is ApiResult.Success -> {
                        val values = current.value.items.associate { it.key to it.value }
                        if (filtered.all { (key, value) -> values[key] == value }) {
                            WriteOutcome.Confirmed(Unit)
                        } else {
                            WriteOutcome.Uncertain(
                                DomainError.BusinessRejected("隐私设置尚未同步", "privacy-state-mismatch"),
                                "privacy-state-mismatch",
                            )
                        }
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    private suspend fun relationModify(
        mid: Long,
        act: Int,
        statusQuery: (suspend () -> WriteOutcome<Unit>)? = null,
    ): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/relation/modify",
            query = mapOf(
                "statistics" to "{\"appId\":100,\"platform\":5}",
                "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}",
            ),
            form = mapOf(
                "fid" to mid.toString(),
                "act" to act.toString(),
                "re_src" to "11",
                "gaia_source" to "web_main",
                "spmid" to "333.1387",
                "extend_content" to "{\"entity\":\"user\",\"entity_id\":$mid}",
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = statusQuery,
        )
    }

    private fun parseRelationPage(
        data: JsonObject?,
        page: Int,
        pageSize: Int,
        following: Boolean = false,
        fans: Boolean = false,
    ): RelationPage {
        val total = data?.long("total")
        val items = parseRelationArray(data?.arr("list"), following, fans)
        val hasMore = total?.let { page * pageSize < it } ?: (items.size >= pageSize)
        return RelationPage(items, page, hasMore, total)
    }

    private fun parseRelationArray(
        array: JsonArray?,
        following: Boolean = false,
        fans: Boolean = false,
    ): List<RelationUser> = array.orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val mid = item.long("mid") ?: return@mapNotNull null
            val attribute = item.int("attribute") ?: 0
            RelationUser(
                mid = mid,
                name = item.str("uname") ?: item.str("name") ?: "UID $mid",
                face = normalizeUrl(item.str("face") ?: item.str("avatar")),
                sign = item.str("sign").orEmpty(),
                attribute = attribute,
                isFollowing = following || attribute == 2 || attribute == 6 || attribute == -10 ||
                    (attribute > 0 && attribute != 128 && attribute != -1),
                isFollowedBy = fans || attribute == 6,
                isSpecialFollowed = attribute == -10 || item.int("special") == 1,
            )
        }

    private fun appInfoParams(): Map<String, String> = mapOf(
        "build" to "2001100",
        "c_locale" to "zh_CN",
        "channel" to "master",
        "mobi_app" to "android_hd",
        "platform" to "android",
        "s_locale" to "zh_CN",
        "statistics" to "{\"appId\":5,\"platform\":3,\"version\":\"2.0.1\",\"abtest\":\"\"}",
    )

    private companion object {
        const val APP_STATISTICS = "{\"appId\":1,\"platform\":3,\"version\":\"8.43.0\",\"abtest\":\"\"}"
    }

    private fun isGif(bytes: ByteArray, fileName: String, mimeType: String): Boolean {
        if (mimeType.contains("gif", ignoreCase = true) || fileName.endsWith(".gif", ignoreCase = true)) return true
        if (bytes.size >= 6) {
            val header = bytes.copyOfRange(0, 6).decodeToString()
            return header == "GIF87a" || header == "GIF89a"
        }
        return false
    }

    private fun normalizeUrl(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            text.startsWith("//") -> "https:$text"
            text.startsWith("http://", ignoreCase = true) -> "https://${text.substring(7)}"
            else -> text
        }
    }

    private fun formatCompactCount(value: Long): String = when {
        value >= 100_000_000L -> String.format(java.util.Locale.US, "%.1f亿", value / 100_000_000.0)
        value >= 10_000L -> String.format(java.util.Locale.US, "%.1f万", value / 10_000.0)
        else -> value.toString()
    }

    private fun loginFailure(message: String): ApiResult.Failure = ApiResult.Failure(
        DomainError.LoginExpired(message, "login-required"),
        FailureLayer.Business,
        diagnostic = "login-required",
    )

    private fun protocolFailure(message: String, diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        DomainError.ProtocolFailure(message, diagnostic),
        FailureLayer.Protocol,
        diagnostic = diagnostic,
    )
}
