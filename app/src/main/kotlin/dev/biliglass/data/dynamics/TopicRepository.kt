package dev.biliglass.data.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.BiliEndpoints
import dev.biliglass.data.settings.bool
import dev.biliglass.data.settings.csrfMissingRejection
import dev.biliglass.data.settings.csrfOrNull
import dev.biliglass.data.settings.loginRequiredRejection
import dev.biliglass.data.settings.long
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.objects
import dev.biliglass.data.settings.str
import kotlinx.serialization.json.JsonObject

class TopicRepository(
    private val api: ApiClient,
    private val httpClients: HttpClients,
    private val endpoints: BiliEndpoints = BiliEndpoints.Default,
) {
    suspend fun loadRecommended(size: Int = 25): ApiResult<List<TopicInfo>> {
        val primary = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/topic/web/dynamic/rcmd",
            query = mapOf(
                "source" to "Web",
                "page_size" to size.coerceIn(1, 50).toString(),
                "web_location" to "333.1365",
            ),
            queryKey = "topics-recommended:$size",
        ).mapData { data ->
            data.objects("topic_items").mapNotNull(::parseTopicInfo)
        }
        if (primary is ApiResult.Success && primary.value.isNotEmpty()) {
            return primary
        }
        val fallback = searchPublishTopics(keywords = "", pageNum = 1)
        return when (fallback) {
            is ApiResult.Success -> ApiResult.Success(fallback.value.take(size.coerceIn(1, 50)), httpStatus = fallback.httpStatus)
            is ApiResult.Failure -> if (primary is ApiResult.Success) primary else fallback
        }
    }

    suspend fun searchPublishTopics(
        keywords: String,
        pageNum: Int = 1,
        content: String = "",
    ): ApiResult<List<TopicInfo>> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.app("/x/topic/pub/search"),
        query = buildMap {
            put("keywords", keywords.trim())
            put("content", content)
            val safePage = pageNum.coerceAtLeast(1)
            if (safePage == 1) {
                put("page_size", "20")
                put("page_num", "1")
            } else {
                put("offset", (20 * (safePage - 1)).toString())
            }
            put("web_location", "333.1365")
        },
        queryKey = "topic-pub-search:${keywords.trim()}:$pageNum",
    ).mapData { data ->
        data.objects("topic_items").mapNotNull(::parseTopicInfo)
    }

    suspend fun loadTop(topicId: Long): ApiResult<TopicTop> = api.getEnvelope(
        role = AccountRole.Main,
        path = endpoints.app("/x/topic/web/details/top"),
        query = mapOf("topic_id" to topicId.toString(), "source" to "Web"),
        queryKey = "topic-top:$topicId",
    ).mapData { data ->
        val details = data.obj("top_details") ?: throw IllegalArgumentException("missing top details")
        val topic = details.obj("topic_item") ?: throw IllegalArgumentException("missing topic item")
        val creator = details.obj("topic_creator")
        val info = parseTopicInfo(topic) ?: throw IllegalArgumentException("missing topic info")
        TopicTop(
            info = info.copy(
                creatorName = creator?.str("name"),
                creatorMid = creator?.long("mid"),
            ),
            creatorName = creator?.str("name"),
            creatorMid = creator?.long("mid"),
        )
    }

    suspend fun loadFeed(
        topicId: Long,
        offset: String? = null,
        sortBy: Int = 0,
        pageSize: Int = 20,
    ): ApiResult<TopicFeedPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/polymer/web-dynamic/v1/feed/topic",
        query = buildMap {
            put("topic_id", topicId.toString())
            put("sort_by", sortBy.toString())
            if (!offset.isNullOrBlank()) put("offset", offset)
            put("page_size", pageSize.coerceIn(1, 40).toString())
            put("source", "Web")
            put("features", "itemOpusStyle,onlyfansVote,onlyfansAssetsV2,decorationCard,commentsNewVersion")
        },
        queryKey = "topic-feed:$topicId:$sortBy:$offset",
    ).mapData { data ->
        val list = data.obj("topic_card_list")
        val items = list?.objects("items")?.mapNotNull { item ->
            item.obj("dynamic_card_item")?.let(DynamicJsonParser::parseItem)
        }.orEmpty()
        TopicFeedPage(
            items = items,
            offset = list?.str("offset")?.takeIf { it.isNotBlank() },
            hasMore = list?.bool("has_more") ?: false,
        )
    }

    suspend fun loadFold(topicId: Long, sortBy: Int = 0): ApiResult<List<DynamicItem>> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/topic/web/details/fold",
        query = mapOf("topic_id" to topicId.toString(), "sort_by" to sortBy.toString()),
        queryKey = "topic-fold:$topicId:$sortBy",
    ).mapData { data ->
        data.obj("topic_card_list")?.objects("items")?.mapNotNull { item ->
            item.obj("dynamic_card_item")?.let(DynamicJsonParser::parseItem)
        }.orEmpty()
    }

    suspend fun like(topicId: Long, currentlyLiked: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val upMid = snapshot.accountId ?: return loginRequiredRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/topic/like",
            form = mapOf(
                "action" to if (currentlyLiked) "cancel_like" else "like",
                "up_mid" to upMid.toString(),
                "topic_id" to topicId.toString(),
                "csrf" to csrf,
                "business" to "topic",
            ),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val top = loadTop(topicId)) {
                    is ApiResult.Success -> if (top.value.info.isLiked == !currentlyLiked) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("话题点赞状态尚未同步", "topic-like-mismatch"),
                            "topic-like-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun favorite(topicId: Long, currentlyFavorite: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = if (currentlyFavorite) "/x/topic/fav/sub/cancel" else "/x/topic/fav/sub/add",
            form = mapOf("topic_id" to topicId.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val top = loadTop(topicId)) {
                    is ApiResult.Success -> if (top.value.info.isFavorite == !currentlyFavorite) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("话题收藏状态尚未同步", "topic-fav-mismatch"),
                            "topic-fav-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    fun parseTopicInfo(obj: JsonObject): TopicInfo? {
        val id = obj.long("id") ?: obj.long("topic_id") ?: return null
        val name = obj.str("name") ?: obj.str("title") ?: return null
        return TopicInfo(
            id = id,
            name = name,
            description = obj.str("description") ?: obj.str("desc").orEmpty(),
            viewCount = obj.long("view") ?: 0L,
            discussCount = obj.long("discuss") ?: 0L,
            favoriteCount = obj.long("fav") ?: 0L,
            likeCount = obj.long("like") ?: 0L,
            isFavorite = obj.bool("is_fav") ?: false,
            isLiked = obj.bool("is_like") ?: false,
            creatorName = obj.str("creator_name"),
            creatorMid = obj.long("creator_mid"),
        )
    }
}
