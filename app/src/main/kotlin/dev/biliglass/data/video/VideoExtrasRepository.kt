package dev.biliglass.data.video

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.playback.PlayerInfoSource
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val NATIVE_VIEW_POINT_TYPE = 2

data class StaffMember(
    val mid: Long = 0L,
    val name: String,
    val role: String,
    val face: String? = null,
)

data class RelatedVideo(
    val bvid: String? = null,
    val aid: Long? = null,
    val title: String,
    val pic: String? = null,
    val ownerMid: Long? = null,
    val ownerName: String? = null,
    val durationSeconds: Long? = null,
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val pubdate: Long? = null,
    val reason: String? = null,
)

data class CollectionEpisode(
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val title: String,
    val page: Int = 1,
)

data class VideoCollection(
    val id: Long? = null,
    val title: String,
    val episodes: List<CollectionEpisode>,
)

@Serializable
data class ViewPoint(
    val fromMs: Long,
    val toMs: Long,
    val content: String,
    val type: Int = 0,
    val cover: String? = null,
)

@Serializable
data class Chapter(
    val startMs: Long,
    val endMs: Long? = null,
    val title: String,
    val cover: String? = null,
)

data class AiOutlineItem(
    val timestampMs: Long,
    val content: String,
)

data class AiConclusion(
    val summary: String? = null,
    val outline: List<AiOutlineItem> = emptyList(),
)

data class PgcEpisode(
    val epId: Long,
    val aid: Long? = null,
    val cid: Long? = null,
    val title: String,
    val longTitle: String? = null,
    val cover: String? = null,
    val durationMs: Long = 0L,
    val bad: Boolean = false,
    val badge: String? = null,
)

data class PgcExtras(
    val seasonId: Long? = null,
    val mediaId: Long? = null,
    val title: String,
    val episodes: List<PgcEpisode> = emptyList(),
    val ratingScore: Float? = null,
    val reviewCount: Long = 0L,
    val followCount: Long = 0L,
    val safeEmptyReason: String? = null,
)

data class PgcReview(
    val reviewId: Long? = null,
    val title: String = "",
    val content: String = "",
    val score: Float? = null,
    val authorName: String = "",
    val authorMid: Long? = null,
    val authorFace: String? = null,
    val pushTime: String? = null,
    val likes: Long = 0L,
    val liked: Boolean = false,
    val disliked: Boolean = false,
)

data class PgcReviewPage(
    val items: List<PgcReview> = emptyList(),
    val nextCursor: String? = null,
    val total: Long = 0L,
)

data class VideoExtras(
    val tags: List<String> = emptyList(),
    val staff: List<StaffMember> = emptyList(),
    val related: List<RelatedVideo> = emptyList(),
    val collections: List<VideoCollection> = emptyList(),
    val aiSummary: String? = null,
    val aiOutline: List<AiOutlineItem> = emptyList(),
    val viewPoints: List<ViewPoint> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val chapterRequestFailed: Boolean = false,
    val interactionAvailable: Boolean = false,
    val interactionReason: String? = null,
    val interactionGraphVersion: Long? = null,
    val safeEmptyReason: String? = null,
)

/**
 * Independent auxiliary metadata repository. It intentionally treats missing public fields as
 * safe empty state instead of throwing away the main VideoDetail response.
 */
class VideoExtrasRepository(
    private val api: ApiClient,
    wbiSigner: WbiSigner? = null,
    private val playerInfo: PlayerInfoSource = PlayerInfoSource(api, wbiSigner),
    private val csrfProvider: (AccountRole) -> String? = { null },
) {
    suspend fun load(
        bvid: String? = null,
        aid: Long? = null,
        role: AccountRole = AccountRole.Main,
        cid: Long? = null,
        onPlayerInfo: (VideoExtras) -> Unit = {},
    ): ApiResult<VideoExtras> {
        val normalizedBvid = bvid?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedAid = aid?.takeIf { it > 0L }
        if (normalizedBvid == null && normalizedAid == null) {
            return failure("缺少视频扩展参数", "missing-extras-params")
        }
        val query = buildMap {
            if (normalizedBvid != null) put("bvid", normalizedBvid)
            if (normalizedBvid == null && normalizedAid != null) put("aid", normalizedAid.toString())
        }
        val playerResult = if (cid != null && cid > 0L) {
            loadPlayerInfo(
                role = role,
                query = query,
                bvid = normalizedBvid,
                aid = normalizedAid,
                cid = cid,
            )
        } else null
        val playerSuccess = playerResult as? ApiResult.Success<ApiEnvelope>
        val playerExtras = playerSuccess?.let { parsePlayerExtras(it.value) }
        playerExtras?.let { onPlayerInfo(it.toVideoExtras()) }
        val primary = api.getEnvelope(
            role = role,
            path = "/x/web-interface/view/detail",
            query = query,
            queryKey = "video-extras",
        )
        if (primary is ApiResult.Success) {
            val root = primary.value.data as? JsonObject
            val view = root?.objectOrNull("View") ?: root?.objectOrNull("view") ?: root
            val detailCid = view?.longOrNull("cid")?.takeIf { it > 0L }
                ?: view?.arrayOrNull("pages")?.firstOrNull()?.let { page ->
                    (page as? JsonObject)?.longOrNull("cid")?.takeIf { it > 0L }
                }
            val samePart = cid == null || (detailCid != null && cid == detailCid)
            val knownPartMismatch = cid != null && detailCid != null && cid != detailCid
            var extras = parseExtras(primary.value).copy(chapterRequestFailed = playerResult is ApiResult.Failure)
            if (!samePart) {
                extras = extras.copy(viewPoints = emptyList())
            }
            if (knownPartMismatch) {
                extras = extras.copy(chapters = emptyList())
            }
            if (playerExtras != null) {
                extras = extras.withPlayerExtras(playerExtras, samePart)
            }
            if (extras.related.isEmpty()) {
                val related = api.getEnvelope(
                    role = role,
                    path = "/x/web-interface/archive/related",
                    query = query,
                    queryKey = "video-related",
                )
                if (related is ApiResult.Success) {
                    extras = extras.copy(related = parseRelated(related.value.data))
                }
            }
            return ApiResult.Success(extras, httpStatus = primary.httpStatus)
        }
        val primaryFailure = primary as? ApiResult.Failure
            ?: return failure("视频扩展接口请求失败", "video-extras")
        // Related videos and player extras remain available when view/detail is unavailable.
        val related = api.getEnvelope(
            role = role,
            path = "/x/web-interface/archive/related",
            query = query,
            queryKey = "video-related",
        )
        val relatedVideos = (related as? ApiResult.Success<ApiEnvelope>)?.let {
            parseRelated(it.value.data)
        }
        if (playerExtras != null) {
            return ApiResult.Success(
                playerExtras.toVideoExtras(
                    related = relatedVideos.orEmpty(),
                    safeEmptyReason = if (related is ApiResult.Success) {
                        "详情扩展接口暂不可用，已加载播放器扩展与相关推荐"
                    } else {
                        "详情扩展接口暂不可用，已加载播放器扩展"
                    },
                ),
                httpStatus = when {
                    related is ApiResult.Success -> related.httpStatus
                    else -> playerSuccess.httpStatus
                },
            )
        }
        return when (related) {
            is ApiResult.Success -> ApiResult.Success(
                VideoExtras(
                    related = relatedVideos.orEmpty(),
                    chapterRequestFailed = playerResult is ApiResult.Failure,
                    safeEmptyReason = "详情扩展接口暂不可用，仅加载相关推荐",
                ),
                httpStatus = related.httpStatus,
            )
            is ApiResult.Failure -> primaryFailure
        }
    }

    suspend fun loadAiSummary(
        bvid: String? = null,
        cid: Long? = null,
        upMid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<String?> {
        return when (val result = loadAiConclusion(bvid, cid, upMid, role)) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(result.value.summary, result.httpStatus)
        }
    }

    suspend fun loadAiConclusion(
        bvid: String? = null,
        cid: Long? = null,
        upMid: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<AiConclusion> {
        val query = buildMap {
            if (!bvid.isNullOrBlank()) put("bvid", bvid.trim())
            cid?.takeIf { it > 0L }?.let { put("cid", it.toString()) }
            upMid?.takeIf { it > 0L }?.let { put("up_mid", it.toString()) }
        }
        if (query.isEmpty()) return failure("缺少 AI 总结参数", "missing-ai-summary-params")
        return when (val result = api.getEnvelope(
            role = role,
            path = "/x/web-interface/view/conclusion/get",
            query = query,
            queryKey = "video-ai-summary",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parseAiConclusion(result.value), result.httpStatus)
        }
    }

    suspend fun loadPgc(
        seasonId: Long? = null,
        epId: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PgcExtras> {
        if ((seasonId == null || seasonId <= 0L) && (epId == null || epId <= 0L)) {
            return failure("缺少番剧参数", "missing-pgc-extras-params")
        }
        val query = buildMap {
            seasonId?.takeIf { it > 0L }?.let { put("season_id", it.toString()) }
            epId?.takeIf { it > 0L }?.let { put("ep_id", it.toString()) }
        }
        return when (val result = api.getEnvelope(
            role = role,
            path = "/pgc/view/web/season",
            query = query,
            queryKey = "pgc-extras",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parsePgc(result.value, seasonId), result.httpStatus)
        }
    }

    suspend fun loadPgcReviews(
        mediaId: Long,
        longForm: Boolean = false,
        sort: Int = 0,
        cursor: String? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PgcReviewPage> {
        if (mediaId <= 0L) return failure("缺少番剧媒体 ID", "missing-pgc-review-media")
        val query = buildMap {
            put("media_id", mediaId.toString())
            put("ps", "20")
            put("sort", sort.toString())
            put("web_location", "666.19")
            cursor?.takeIf { it.isNotBlank() }?.let { put("cursor", it) }
        }
        val path = if (longForm) "/pgc/review/long/list" else "/pgc/review/short/list"
        return when (val result = api.getEnvelope(
            role = role,
            path = path,
            query = query,
            queryKey = "pgc-review:$mediaId:$sort:$cursor",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parsePgcReviews(result.value), result.httpStatus)
        }
    }

    suspend fun likePgcReview(
        mediaId: Long,
        reviewId: Long,
        longForm: Boolean = false,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        if (mediaId <= 0L || reviewId <= 0L) return failure("缺少番剧点评参数", "missing-pgc-review-like")
        val csrf = csrfProvider(role)?.takeIf { it.isNotBlank() }
            ?: return failure("请先登录后再操作", "pgc-review-csrf-missing")
        return when (
            val result = api.postForm(
                role = role,
                path = "/pgc/review/action/like",
                form = mapOf(
                    "media_id" to mediaId.toString(),
                    "review_type" to if (longForm) "1" else "2",
                    "review_id" to reviewId.toString(),
                    "csrf" to csrf,
                ),
                queryKey = "pgc-review-like:$mediaId:$reviewId",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    suspend fun dislikePgcReview(
        mediaId: Long,
        reviewId: Long,
        longForm: Boolean = false,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        if (mediaId <= 0L || reviewId <= 0L) return failure("缺少番剧点评参数", "missing-pgc-review-dislike")
        val csrf = csrfProvider(role)?.takeIf { it.isNotBlank() }
            ?: return failure("请先登录后再操作", "pgc-review-csrf-missing")
        return when (
            val result = api.postForm(
                role = role,
                path = "/pgc/review/action/dislike",
                form = mapOf(
                    "media_id" to mediaId.toString(),
                    "review_type" to if (longForm) "1" else "2",
                    "review_id" to reviewId.toString(),
                    "csrf" to csrf,
                ),
                queryKey = "pgc-review-dislike:$mediaId:$reviewId",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    suspend fun postPgcShortReview(
        mediaId: Long,
        score: Int,
        content: String,
        shareFeed: Boolean = false,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        val trimmed = content.trim()
        if (mediaId <= 0L) return failure("缺少番剧媒体 ID", "missing-pgc-review-media")
        if (trimmed.isEmpty()) return failure("请输入点评内容", "empty-pgc-review-content")
        val csrf = csrfProvider(role)?.takeIf { it.isNotBlank() }
            ?: return failure("请先登录后再发表点评", "pgc-review-csrf-missing")
        val normalizedScore = score.coerceIn(2, 10)
        val form = buildMap {
            put("media_id", mediaId.toString())
            put("score", normalizedScore.toString())
            put("content", trimmed)
            if (shareFeed) put("share_feed", "1")
            put("csrf", csrf)
        }
        return when (
            val result = api.postForm(
                role = role,
                path = "/pgc/review/short/post",
                form = form,
                queryKey = "pgc-review-post:$mediaId",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    suspend fun modifyPgcShortReview(
        mediaId: Long,
        reviewId: Long,
        score: Int,
        content: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        val trimmed = content.trim()
        if (mediaId <= 0L || reviewId <= 0L) return failure("缺少番剧点评参数", "missing-pgc-review-mod")
        if (trimmed.isEmpty()) return failure("请输入点评内容", "empty-pgc-review-content")
        val csrf = csrfProvider(role)?.takeIf { it.isNotBlank() }
            ?: return failure("请先登录后再修改点评", "pgc-review-csrf-missing")
        return when (
            val result = api.postForm(
                role = role,
                path = "/pgc/review/short/modify",
                form = mapOf(
                    "media_id" to mediaId.toString(),
                    "review_id" to reviewId.toString(),
                    "score" to score.coerceIn(2, 10).toString(),
                    "content" to trimmed,
                    "csrf" to csrf,
                ),
                queryKey = "pgc-review-mod:$mediaId:$reviewId",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    suspend fun deletePgcShortReview(
        mediaId: Long,
        reviewId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        if (mediaId <= 0L || reviewId <= 0L) return failure("缺少番剧点评参数", "missing-pgc-review-del")
        val csrf = csrfProvider(role)?.takeIf { it.isNotBlank() }
            ?: return failure("请先登录后再删除点评", "pgc-review-csrf-missing")
        return when (
            val result = api.postForm(
                role = role,
                path = "/pgc/review/short/del",
                form = mapOf(
                    "media_id" to mediaId.toString(),
                    "review_id" to reviewId.toString(),
                    "csrf" to csrf,
                ),
                queryKey = "pgc-review-del:$mediaId:$reviewId",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    private fun parseExtras(envelope: ApiEnvelope): VideoExtras {
        val root = envelope.data as? JsonObject ?: return VideoExtras(safeEmptyReason = "扩展信息为空")
        val view = root.objectOrNull("View") ?: root.objectOrNull("view") ?: root
        val tags = (root.arrayOrNull("Tags") ?: root.arrayOrNull("tags"))?.mapNotNull { element ->
            val obj = element as? JsonObject
            obj?.stringOrNull("tag_name") ?: obj?.stringOrNull("name") ?: (element as? JsonPrimitive)?.content
        }?.map(String::trim)?.filter(String::isNotEmpty)?.distinct().orEmpty()
        val staff = (view.arrayOrNull("staff") ?: root.arrayOrNull("staff"))?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            StaffMember(
                mid = obj.longOrNull("mid") ?: 0L,
                name = obj.stringOrNull("name")?.trim().orEmpty(),
                role = obj.stringOrNull("role")?.trim().orEmpty(),
                face = normalizeUrl(obj.stringOrNull("face")),
            ).takeIf { it.name.isNotEmpty() }
        }.orEmpty()
        val related = parseRelated(
            root["Related"] ?: root["related"] ?: (root["data"] as? JsonObject)?.get("Related"),
        )
        val collections = parseCollections(view, root)
        val viewPoints = parseViewPoints(view["view_points"] ?: root["view_points"])
        val interaction = root.objectOrNull("interaction") ?: view.objectOrNull("interaction")
        val graphVersion = interaction?.longOrNull("graph_version")
        val aiSummary = parseAiSummary(envelope)
        val aiOutline = parseAiOutline(envelope)
        val chapters = parseChapters(view, root)
        return VideoExtras(
            tags = tags,
            staff = staff,
            related = related,
            collections = collections,
            aiSummary = aiSummary,
            aiOutline = aiOutline,
            viewPoints = viewPoints,
            chapters = chapters,
            interactionAvailable = graphVersion != null && graphVersion > 0L,
            interactionReason = if (graphVersion == null) "互动分支公开接口不可用或该视频无互动分支" else null,
            interactionGraphVersion = graphVersion?.takeIf { it > 0L },
            safeEmptyReason = null,
        )
    }

    private fun parseRelated(element: JsonElement?): List<RelatedVideo> {
        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> (
                element["data"] as? JsonArray
                    ?: element["list"] as? JsonArray
                    ?: element["items"] as? JsonArray
                    ?: (element["data"] as? JsonObject)?.let { data ->
                        data["list"] as? JsonArray ?: data["data"] as? JsonArray
                    }
                )
            else -> null
        } ?: return emptyList()
        return array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val title = obj.stringOrNull("title")?.trim().orEmpty()
            if (title.isEmpty()) return@mapNotNull null
            RelatedVideo(
                bvid = obj.stringOrNull("bvid")?.takeIf { it.isNotBlank() },
                aid = obj.longOrNull("aid")?.takeIf { it > 0L },
                title = title,
                pic = normalizeUrl(obj.stringOrNull("pic")),
                ownerMid = obj.objectOrNull("owner")?.longOrNull("mid"),
                ownerName = obj.objectOrNull("owner")?.stringOrNull("name"),
                durationSeconds = obj.longOrNull("duration"),
                viewCount = obj.objectOrNull("stat")?.longOrNull("view") ?: obj.longOrNull("play") ?: 0L,
                danmakuCount = obj.objectOrNull("stat")?.let { stat ->
                    stat.longOrNull("danmaku") ?: stat.longOrNull("danmu") ?: stat.longOrNull("danm")
                } ?: obj.longOrNull("danmaku") ?: obj.longOrNull("danmu")
                    ?: obj.longOrNull("video_review") ?: 0L,
                pubdate = obj.longOrNull("pubdate")?.takeIf { it > 0L }
                    ?: obj.longOrNull("ctime")?.takeIf { it > 0L },
                reason = obj.stringOrNull("rcmd_reason")?.takeIf { it.isNotBlank() },
            )
        }.distinctBy { it.bvid ?: it.aid ?: it.title }.take(20)
    }

    private fun parseCollections(view: JsonObject, root: JsonObject): List<VideoCollection> {
        val season = view.objectOrNull("ugc_season") ?: root.objectOrNull("ugc_season") ?: return emptyList()
        val title = season.stringOrNull("title")?.trim().orEmpty()
        val sections = season.arrayOrNull("sections").orEmpty()
        val episodes = sections.flatMap { section ->
            (section as? JsonObject)?.arrayOrNull("episodes").orEmpty()
        }.ifEmpty { season.arrayOrNull("episodes").orEmpty() }.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val page = obj.objectOrNull("page")
            val arc = obj.objectOrNull("arc")
            val bvid = obj.stringOrNull("bvid")?.trim()?.takeIf { it.isNotEmpty() }
                ?: arc?.stringOrNull("bvid")?.trim()?.takeIf { it.isNotEmpty() }
            val aid = obj.longOrNull("aid")?.takeIf { it > 0 }
                ?: arc?.longOrNull("aid")?.takeIf { it > 0 }
            if (bvid == null && aid == null) return@mapNotNull null
            CollectionEpisode(
                bvid = bvid,
                aid = aid,
                cid = obj.longOrNull("cid")?.takeIf { it > 0 }
                    ?: page?.longOrNull("cid")?.takeIf { it > 0 },
                title = obj.stringOrNull("title")?.trim().orEmpty()
                    .ifEmpty { page?.stringOrNull("part")?.trim().orEmpty() }
                    .ifEmpty { arc?.stringOrNull("title")?.trim().orEmpty() },
                page = (page?.longOrNull("page") ?: obj.longOrNull("page"))?.toInt()?.coerceAtLeast(1) ?: 1,
            ).takeIf { it.title.isNotEmpty() }
        }
        if (episodes.isEmpty()) return emptyList()
        return listOf(VideoCollection(season.longOrNull("id"), title.ifEmpty { "合集" }, episodes))
    }

    private fun parseAiSummary(envelope: ApiEnvelope): String? {
        val root = envelope.data as? JsonObject ?: return null
        val nested = root.objectOrNull("model_result")
        return nested?.stringOrNull("summary")?.takeIf { it.isNotBlank() }
            ?: root.stringOrNull("summary")?.takeIf { it.isNotBlank() }
            ?: root.stringOrNull("ai_summary")?.takeIf { it.isNotBlank() }
    }

    private fun parseAiConclusion(envelope: ApiEnvelope): AiConclusion = AiConclusion(
        summary = parseAiSummary(envelope),
        outline = parseAiOutline(envelope),
    )

    private fun parseAiOutline(envelope: ApiEnvelope): List<AiOutlineItem> {
        val root = envelope.data as? JsonObject ?: return emptyList()
        val model = root.objectOrNull("model_result") ?: root
        val outline = model.arrayOrNull("outline") ?: root.arrayOrNull("outline") ?: return emptyList()
        val result = mutableListOf<AiOutlineItem>()
        fun addPart(element: JsonElement) {
            val obj = element as? JsonObject ?: return
            val content = obj.stringOrNull("content")?.trim().orEmpty()
            val raw = obj.longOrNull("timestamp") ?: obj.longOrNull("from") ?: return
            if (content.isNotEmpty()) result.add(AiOutlineItem(normalizeTimeMs(raw), content))
        }
        outline.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            obj.arrayOrNull("part_outline")?.forEach(::addPart)
            addPart(obj)
        }
        return result.distinctBy { it.timestampMs to it.content }.sortedBy { it.timestampMs }
    }

    private fun parseChapters(vararg objects: JsonObject): List<Chapter> {
        val raw = objects.firstNotNullOfOrNull { obj ->
            listOf("chapters", "chapter", "video_chapters", "video_chapter")
                .firstNotNullOfOrNull { key -> obj.arrayOrWrappedOrNull(key) }
        } ?: return emptyList()
        return raw.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val startMs = obj.nonNegativeMillisOrNull("start_ms") ?: obj.nonNegativeMillisOrNull("from_ms")
                ?: (obj.longOrNull("start") ?: obj.longOrNull("from") ?: obj.longOrNull("start_time"))
                    ?.takeIf { it >= 0L }?.let(::normalizeTimeMs) ?: return@mapNotNull null
            val endMs = obj.nonNegativeMillisOrNull("end_ms") ?: obj.nonNegativeMillisOrNull("to_ms")
                ?: (obj.longOrNull("end") ?: obj.longOrNull("to") ?: obj.longOrNull("end_time"))
                    ?.let(::normalizeTimeMs)
            val title = obj.stringOrNull("title")?.trim().orEmpty().ifEmpty {
                obj.stringOrNull("content")?.trim().orEmpty()
            }.ifEmpty { obj.stringOrNull("name")?.trim().orEmpty() }
            if (title.isEmpty()) return@mapNotNull null
            Chapter(
                startMs = startMs,
                endMs = endMs?.takeIf { it > startMs },
                title = title,
                cover = normalizeUrl(
                    obj.stringOrNull("cover") ?: obj.stringOrNull("pic") ?: obj.stringOrNull("imgUrl") ?: obj.stringOrNull("img_url"),
                ),
            )
        }.distinctBy { it.startMs to it.title }.sortedBy { it.startMs }
    }

    private fun normalizeTimeMs(raw: Long): Long =
        if (raw in 0L..100_000L) raw * 1000L else raw

    private fun parseViewPoints(element: JsonElement?): List<ViewPoint> {
        val raw = when (element) {
            is JsonArray -> element
            is JsonObject -> element.arrayOrWrappedOrNull("list") ?: element.arrayOrWrappedOrNull("items")
                ?: element.arrayOrWrappedOrNull("view_points")
            else -> null
        } ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        val first = raw.firstOrNull() as? JsonObject ?: return emptyList()
        // Bilibili's native interval payload is identified by its first raw item. Keep untyped
        // legacy payloads compatible, but do not reinterpret a type-1 native list as intervals.
        if (first.containsKey("type") && !first.isSupportedViewPointType()) return emptyList()
        return raw.mapNotNull(::parseViewPoint)
    }

    private fun parseViewPoint(element: JsonElement): ViewPoint? {
        val obj = element as? JsonObject ?: return null
        if (obj.containsKey("type") && !obj.isSupportedViewPointType()) return null
        val fromMs = obj.viewPointFromMs() ?: return null
        val toMs = obj.viewPointToMs() ?: return null
        val content = obj.stringOrNull("content")?.trim().orEmpty().ifEmpty {
            obj.stringOrNull("title")?.trim().orEmpty()
        }
        if (toMs <= fromMs || content.isEmpty()) return null
        val type = obj.longOrNull("type")
            ?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }
            ?.toInt()
            ?: 0
        return ViewPoint(fromMs, toMs, content, type, normalizeUrl(obj.stringOrNull("imgUrl") ?: obj.stringOrNull("img_url")))
    }

    private fun JsonObject.isSupportedViewPointType(): Boolean =
        longOrNull("type") == NATIVE_VIEW_POINT_TYPE.toLong()

    private fun JsonObject.viewPointFromMs(): Long? =
        secondsToMillisOrNull("from")
            ?: nonNegativeMillisOrNull("from_ms")
            ?: secondsToMillisOrNull("start")
            ?: nonNegativeMillisOrNull("start_ms")

    private fun JsonObject.viewPointToMs(): Long? =
        secondsToMillisOrNull("to")
            ?: nonNegativeMillisOrNull("to_ms")
            ?: secondsToMillisOrNull("end")
            ?: nonNegativeMillisOrNull("end_ms")

    private fun JsonObject.secondsToMillisOrNull(key: String): Long? {
        val seconds = longOrNull(key)?.takeIf { it >= 0L } ?: return null
        return if (seconds <= Long.MAX_VALUE / 1_000L) seconds * 1_000L else null
    }

    private fun JsonObject.nonNegativeMillisOrNull(key: String): Long? =
        longOrNull(key)?.takeIf { it >= 0L }

    private data class PlayerExtrasData(
        val viewPoints: List<ViewPoint>,
        val chapters: List<Chapter>,
        val interactionAvailable: Boolean,
        val interactionReason: String?,
        val graphVersion: Long? = null,
    )

    private fun VideoExtras.withPlayerExtras(player: PlayerExtrasData, samePart: Boolean): VideoExtras = copy(
        viewPoints = player.viewPoints.ifEmpty { if (samePart) this.viewPoints else emptyList() },
        chapters = (this.chapters + player.chapters)
            .distinctBy { it.startMs to it.title }
            .sortedBy { it.startMs },
        interactionAvailable = this.interactionAvailable || player.interactionAvailable,
        interactionReason = when {
            this.interactionAvailable || player.interactionAvailable -> null
            this.interactionReason != null -> this.interactionReason
            else -> player.interactionReason
        },
        interactionGraphVersion = this.interactionGraphVersion ?: player.graphVersion,
    )

    private fun PlayerExtrasData.toVideoExtras(
        related: List<RelatedVideo> = emptyList(),
        safeEmptyReason: String? = null,
    ): VideoExtras = VideoExtras(
        related = related,
        viewPoints = this.viewPoints,
        chapters = this.chapters,
        interactionAvailable = this.interactionAvailable,
        interactionReason = this.interactionReason,
        interactionGraphVersion = this.graphVersion,
        safeEmptyReason = safeEmptyReason,
    )

    /**
     * Chapter data is in the player-info endpoint rather than view/detail. The signed endpoint is
     * preferred so it can be shared with subtitles, then the unsigned endpoint is retried with
     * both available video identifiers. This preserves chapters for the exact selected [cid]
     * when the signed path or one identifier fails transiently on a mobile network.
     */
    private suspend fun loadPlayerInfo(
        role: AccountRole,
        query: Map<String, String>,
        bvid: String?,
        aid: Long?,
        cid: Long,
    ): ApiResult<ApiEnvelope> {
        val playerQuery = query + ("cid" to cid.toString())
        val primary = playerInfo.load(role, playerQuery, PlayerInfoSource.Consumer.Chapters)
        if (primary is ApiResult.Success && (primary.value.data as? JsonObject)?.isNotEmpty() == true) return primary

        var lastFailure = primary as? ApiResult.Failure
        val alternateQuery = buildMap {
            if (aid != null) {
                put("aid", aid.toString())
            } else if (bvid != null) {
                put("bvid", bvid)
            }
            put("cid", cid.toString())
        }
        // Try each identifier once. Repeating slow requests also delays the detail panel.
        val fallbackQueries = listOf(playerQuery, alternateQuery).distinct()
        fallbackQueries.forEachIndexed { index, candidateQuery ->
            if (index > 0) delay(250L)
            val fallback = api.getEnvelope(
                role = role,
                path = "/x/player/v2",
                query = candidateQuery,
                queryKey = "player-info-v2:$cid",
                headers = PlayerInfoSource.webHeaders,
            )
            when (fallback) {
                is ApiResult.Success -> {
                    if ((fallback.value.data as? JsonObject)?.isNotEmpty() == true) return fallback
                }
                is ApiResult.Failure -> lastFailure = fallback
            }
        }
        return lastFailure ?: failure("播放器章节接口返回空数据", "player-info-empty")
    }

    internal fun playerMetadata(envelope: ApiEnvelope): VideoExtras = parsePlayerExtras(envelope).toVideoExtras()

    private fun parsePlayerExtras(envelope: ApiEnvelope): PlayerExtrasData {
        val root = envelope.data as? JsonObject ?: return PlayerExtrasData(
            viewPoints = emptyList(),
            chapters = emptyList(),
            interactionAvailable = false,
            interactionReason = "互动分支公开接口暂不可用",
        )
        val points = parseViewPoints(root["view_points"])
        val interaction = root.objectOrNull("interaction")
        val graphVersion = interaction?.longOrNull("graph_version")
        val available = graphVersion != null && graphVersion > 0L
        return PlayerExtrasData(
            viewPoints = points,
            chapters = parseChapters(root),
            interactionAvailable = available,
            interactionReason = if (available) null else "互动分支公开接口不可用或该视频无互动分支",
            graphVersion = graphVersion?.takeIf { it > 0L },
        )
    }

    private fun parsePgc(envelope: ApiEnvelope, requestedSeasonId: Long?): PgcExtras {
        val root = envelope.data as? JsonObject
        val result = root?.objectOrNull("result") ?: root ?: return PgcExtras(title = "", safeEmptyReason = "番剧信息为空")
        val rating = result.objectOrNull("rating")
        val directEpisodes = result.arrayOrNull("episodes")?.toList().orEmpty()
        val mainSection = result.objectOrNull("main_section")
        val mainSectionEpisodes = mainSection?.let { section ->
            section.arrayOrNull("episodes")?.toList().orEmpty().ifEmpty {
                listOfNotNull(section.arrayOrNull("sections"), section.arrayOrNull("section"))
                    .flatMap { it.toList() }
                    .flatMap { nested ->
                        (nested as? JsonObject)?.arrayOrNull("episodes")?.toList().orEmpty()
                    }
            }
        }.orEmpty()
        val sectionEpisodes = listOfNotNull(result.arrayOrNull("section"), result.arrayOrNull("sections"))
            .flatMap { it.toList() }
            .flatMap { section ->
                (section as? JsonObject)?.arrayOrNull("episodes")?.toList().orEmpty()
            }
        val episodesArray = directEpisodes
            .ifEmpty { mainSectionEpisodes }
            .ifEmpty { sectionEpisodes }
        val episodes = episodesArray.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val epId = obj.longOrNull("ep_id") ?: obj.longOrNull("id") ?: 0L
            if (epId <= 0L) return@mapNotNull null
            PgcEpisode(
                epId = epId,
                aid = obj.longOrNull("aid"),
                cid = obj.longOrNull("cid"),
                title = obj.stringOrNull("title")?.trim().orEmpty(),
                longTitle = obj.stringOrNull("long_title")?.trim(),
                cover = normalizeUrl(obj.stringOrNull("cover")),
                durationMs = obj.longOrNull("duration")?.takeIf { it > 0L } ?: 0L,
                bad = obj.longOrNull("bad") == 1L,
                badge = obj.stringOrNull("badge")?.trim(),
            )
        }
        val title = result.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: result.stringOrNull("season_title")?.trim().orEmpty()
        val reviewCount = rating?.longOrNull("count")
            ?: result.longOrNull("review_count")
            ?: result.objectOrNull("review")?.longOrNull("count")
            ?: 0L
        return PgcExtras(
            seasonId = result.longOrNull("season_id") ?: requestedSeasonId,
            mediaId = result.longOrNull("media_id") ?: root?.longOrNull("media_id"),
            title = title,
            episodes = episodes,
            ratingScore = rating?.stringOrNull("score")?.toFloatOrNull()
                ?: rating?.get("score")?.let { (it as? JsonPrimitive)?.content?.toFloatOrNull() },
            reviewCount = reviewCount,
            followCount = result.objectOrNull("stat")?.let { stat ->
                stat.longOrNull("follow")
                    ?: stat.longOrNull("favorites")
                    ?: stat.longOrNull("favorite")
            } ?: 0L,
            safeEmptyReason = if (episodes.isEmpty()) "暂无可播放分集" else null,
        )
    }

    private fun parsePgcReviews(envelope: ApiEnvelope): PgcReviewPage {
        val root = envelope.data as? JsonObject ?: return PgcReviewPage()
        val list = root.arrayOrNull("list") ?: root.arrayOrNull("reviews") ?: return PgcReviewPage()
        val items = list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val author = obj.objectOrNull("author")
            val stat = obj.objectOrNull("stat")
            val rawScore = obj.stringOrNull("score")?.toFloatOrNull()
                ?: obj.stringOrNull("rating")?.toFloatOrNull()
            PgcReview(
                reviewId = obj.longOrNull("review_id"),
                title = obj.stringOrNull("title")?.trim().orEmpty(),
                content = obj.stringOrNull("content")?.trim().orEmpty(),
                score = rawScore?.let { it / 2f },
                authorName = author?.stringOrNull("uname")?.trim().orEmpty(),
                authorMid = author?.longOrNull("mid"),
                authorFace = normalizeUrl(author?.stringOrNull("avatar")),
                pushTime = obj.stringOrNull("push_time_str")?.takeIf { it.isNotBlank() },
                likes = stat?.longOrNull("likes") ?: stat?.longOrNull("like") ?: 0L,
                liked = stat?.longOrNull("liked") == 1L,
                disliked = stat?.longOrNull("disliked") == 1L,
            )
        }
        return PgcReviewPage(
            items = items,
            nextCursor = root.stringOrNull("next")?.takeIf { it.isNotBlank() },
            total = root.longOrNull("count") ?: root.longOrNull("total") ?: items.size.toLong(),
        )
    }

    private fun normalizeUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://${value.removePrefix("http://")}"
            else -> value
        }
    }

    private fun <T> failure(message: String, diagnostic: String): ApiResult<T> = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.arrayOrWrappedOrNull(key: String): JsonArray? = when (val value = this[key]) {
        is JsonArray -> value
        is JsonObject -> value.arrayOrNull("list") ?: value.arrayOrNull("items")
            ?: value.arrayOrNull("data") ?: value.arrayOrNull("chapters") ?: value.arrayOrNull("view_points")
        else -> null
    }
    private fun JsonObject.stringOrNull(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        return if (value is JsonNull) null else value.content
    }
    private fun JsonObject.longOrNull(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
}
