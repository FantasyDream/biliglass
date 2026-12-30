package dev.biliglass.data.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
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
import dev.biliglass.data.settings.int
import dev.biliglass.data.settings.loginRequiredRejection
import dev.biliglass.data.settings.long
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.objects
import dev.biliglass.data.settings.str
import dev.biliglass.data.settings.strings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

class ArticleRepository(
    private val api: ApiClient,
    private val httpClients: HttpClients,
    private val endpoints: BiliEndpoints = BiliEndpoints.Default,
    private val wbi: WbiSigner = WbiSigner(httpClients, navUrl = endpoints.api("/x/web-interface/nav")),
) {
    suspend fun load(cvid: Long): ApiResult<ArticleDetail> {
        if (cvid <= 0L) return ApiResult.Failure(
            error = DomainError.BusinessRejected("缺少专栏编号", "missing-cvid"),
            layer = FailureLayer.Business,
        )
        val viewParams = signOrOriginal(
            mapOf("id" to cvid.toString(), "gaia_source" to "main_web", "web_location" to "333.976"),
        )
        val viewResult = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/article/view",
            query = viewParams,
            queryKey = "article-view:$cvid",
        )
        val viewSuccess = when (viewResult) {
            is ApiResult.Failure -> return viewResult
            is ApiResult.Success -> viewResult
        }
        val viewData = (viewSuccess.value.data as? JsonObject)
            ?: return protocolFailure("专栏响应缺少数据", "article-view-data")
        val infoParams = signOrOriginal(
            mapOf(
                "id" to cvid.toString(),
                "mobi_app" to "pc",
                "from" to "web",
                "gaia_source" to "main_web",
            ),
        )
        val infoResult = api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/article/viewinfo",
            query = infoParams,
            queryKey = "article-info:$cvid",
        )
        val infoData = when (infoResult) {
            is ApiResult.Success -> infoResult.value.data as? JsonObject
            is ApiResult.Failure -> null
        }
        return ApiResult.Success(buildDetail(cvid, viewData, infoData), httpStatus = viewSuccess.httpStatus)
    }

    suspend fun loadList(listId: Long): ApiResult<ArticleListPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/article/list/web/articles",
        query = mapOf("id" to listId.toString(), "web_location" to "333.1400"),
        queryKey = "article-list:$listId",
    ).mapData { data ->
        val list = data.obj("list")
        val author = data.obj("author")
        val articles = data.objects("articles").mapNotNull { article ->
            val id = article.long("id") ?: return@mapNotNull null
            ArticleListItem(
                cvid = id,
                title = article.str("title").orEmpty(),
                cover = normalizeUrl(article.strings("image_urls").firstOrNull()),
                summary = article.str("summary").orEmpty(),
                authorName = author?.str("name"),
                publishTimeText = article.str("publish_time_text")?.takeIf { it.isNotBlank() }
                    ?: formatArticleDate(article.long("publish_time")),
                readText = formatArticleReadCount(article.obj("stats")?.long("view") ?: article.obj("stats")?.str("view")?.toLongOrNull())
                    ?: article.obj("stats")?.str("view"),
            )
        }
        ArticleListPage(
            articles = articles,
            listId = list?.long("id"),
            listName = list?.str("name"),
            listCover = normalizeUrl(list?.str("image_url")),
            authorName = author?.str("name"),
            authorMid = author?.long("mid"),
            total = list?.long("articles_count") ?: articles.size.toLong(),
        )
    }

    suspend fun like(cvid: Long, dynId: String?, up: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val dynamicId = dynId?.takeIf { it.isNotBlank() } ?: return WriteOutcome.Rejected(
            DomainError.BusinessRejected("该专栏暂不支持点赞", "article-like-unavailable"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dynamic/feed/dyn/thumb",
            query = mapOf("csrf" to csrf),
            form = mapOf("dyn_id_str" to dynamicId, "up" to if (up) "1" else "2", "spmid" to "333.1365.0.0"),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val loaded = load(cvid)) {
                    is ApiResult.Success -> if (loaded.value.stats.liked == up) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("点赞状态尚未同步", "article-like-mismatch"),
                            "article-like-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun favorite(cvid: Long, favorite: Boolean): WriteOutcome<Unit> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = if (favorite) "/x/article/favorites/add" else "/x/article/favorites/del",
            form = mapOf("id" to cvid.toString(), "csrf" to csrf),
            parse = { ApiResult.Success(Unit) },
            statusQuery = {
                when (val loaded = load(cvid)) {
                    is ApiResult.Success -> if (loaded.value.stats.favorited == favorite) {
                        WriteOutcome.Confirmed(Unit)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("收藏状态尚未同步", "article-fav-mismatch"),
                            "article-fav-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    suspend fun loadComments(cvid: Long, page: Int = 1): ApiResult<DynamicCommentPage> = api.getEnvelope(
        role = AccountRole.Main,
        path = "/x/v2/reply",
        query = mapOf(
            "oid" to cvid.toString(),
            "type" to "12",
            "pn" to page.coerceAtLeast(1).toString(),
            "ps" to "20",
            "sort" to "2",
        ),
        queryKey = "article-comments:$cvid:$page",
    ).mapData { data -> DynamicJsonParser.parseCommentPage(data, page) }

    suspend fun postComment(cvid: Long, message: String): WriteOutcome<Long> {
        val snapshot = httpClients.router.snapshot(AccountRole.Main)
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val text = message.trim()
        if (text.isEmpty()) return WriteOutcome.Rejected(
            DomainError.BusinessRejected("评论内容不能为空", "empty-comment"),
            FailureLayer.Business,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/v2/reply/add",
            form = mapOf(
                "type" to "12",
                "oid" to cvid.toString(),
                "message" to text.take(1_000),
                "plat" to "1",
                "csrf" to csrf,
            ),
            parse = { envelope ->
                val rpid = (envelope.data as? JsonObject)?.obj("reply")?.long("rpid")
                    ?: (envelope.data as? JsonObject)?.long("rpid")
                ApiResult.Success(rpid ?: 0L)
            },
            statusQuery = {
                when (val comments = loadComments(cvid, 1)) {
                    is ApiResult.Success -> if (comments.value.items.any { it.message.contains(text.take(40)) }) {
                        WriteOutcome.Confirmed(0L)
                    } else {
                        WriteOutcome.Uncertain(
                            DomainError.BusinessRejected("评论尚未同步到列表", "article-comment-mismatch"),
                            "article-comment-mismatch",
                        )
                    }
                    is ApiResult.Failure -> throw IllegalStateException("status query failed")
                }
            },
        )
    }

    private suspend fun signOrOriginal(params: Map<String, String>): Map<String, String> =
        (wbi.sign(params) as? ApiResult.Success<Map<String, String>>)?.value ?: params

    private fun buildDetail(cvid: Long, view: JsonObject, info: JsonObject?): ArticleDetail {
        val author = view.obj("author")
        val opus = view.obj("opus")
        val paragraphBlocks = parseOpusParagraphs(opus?.obj("content")?.arr("paragraphs"))
        val html = view.str("content").orEmpty()
        val htmlBlocks = if (paragraphBlocks.isEmpty() && html.isNotBlank()) HtmlContentParser.parse(html) else emptyList()
        val blocks = (paragraphBlocks + htmlBlocks).toMutableList()
        val images = buildList {
            view.strings("origin_image_urls").forEach { normalizeUrl(it)?.let(::add) }
            info?.strings("origin_image_urls")?.forEach { normalizeUrl(it)?.let(::add) }
        }.distinct()
        val existingImages = HtmlContentParser.imageUrls(blocks).toSet()
        images.filterNot { it in existingImages }.forEach { url -> blocks.add(ArticleBlock.Image(url)) }
        val statsObj = info?.obj("stats") ?: view.obj("stats")
        val liked = info?.bool("like") ?: view.bool("liked") ?: (statsObj?.int("like") == 1)
        val favorited = info?.bool("favorite") ?: view.bool("favorite") ?: false
        return ArticleDetail(
            cvid = view.long("id") ?: cvid,
            title = view.str("title")?.takeIf { it.isNotBlank() }
                ?: info?.str("title")?.takeIf { it.isNotBlank() }
                ?: opus?.str("title").orEmpty(),
            authorMid = author?.long("mid") ?: 0L,
            authorName = author?.str("name").orEmpty(),
            authorFace = normalizeUrl(author?.str("face")),
            publishTimeSeconds = view.long("publish_time"),
            cover = images.firstOrNull(),
            contentHtml = html,
            blocks = blocks,
            stats = ArticleStats(
                likeCount = statsObj?.long("like") ?: 0L,
                replyCount = statsObj?.long("reply") ?: 0L,
                shareCount = statsObj?.long("share") ?: 0L,
                favoriteCount = statsObj?.long("favorite") ?: 0L,
                liked = liked,
                favorited = favorited,
            ),
            dynId = view.str("dyn_id_str") ?: info?.str("dyn_id_str"),
            listId = view.obj("list")?.long("id") ?: view.long("list_id")
                ?: info?.obj("list")?.long("id") ?: info?.long("list_id"),
        )
    }

    private fun parseOpusParagraphs(paragraphs: JsonArray?): List<ArticleBlock> {
        paragraphs ?: return emptyList()
        val blocks = mutableListOf<ArticleBlock>()
        paragraphs.forEach { element ->
            val paragraph = element as? JsonObject ?: return@forEach
            val type = paragraph.int("para_type") ?: 1
            when (type) {
                1 -> parseTextNodes(paragraph.obj("text")?.arr("nodes")).takeIf { it.isNotEmpty() }?.let {
                    blocks.add(ArticleBlock.Paragraph(it))
                }
                2 -> paragraph.obj("pic")?.let { blocks.appendPic(it) }
                3 -> paragraph.obj("line")?.obj("pic")?.let { blocks.appendPic(it) }
                4 -> paragraph.obj("link_card")?.let { card ->
                    val text = card.str("title") ?: card.str("desc") ?: card.str("url") ?: ""
                    if (text.isNotBlank()) blocks.add(ArticleBlock.Paragraph(listOf(ArticleInlineSpan(text, link = card.str("url")))))
                }
                5 -> {
                    val code = paragraph.obj("code")?.str("content") ?: paragraph.str("content") ?: ""
                    if (code.isNotBlank()) blocks.add(ArticleBlock.Code(code))
                }
                6 -> {
                    val listObj = paragraph.obj("list")
                    listObj?.arr("items")?.forEach { item ->
                        val obj = item as? JsonObject ?: return@forEach
                        val spans = parseTextNodes(obj.arr("nodes") ?: obj.obj("text")?.arr("nodes"))
                        if (spans.isNotEmpty()) blocks.add(ArticleBlock.Paragraph(listOf(ArticleInlineSpan("• ")) + spans))
                    }
                }
                7 -> {
                    val nodes = paragraph.obj("heading")?.arr("nodes")
                    val text = parseTextNodes(nodes).joinToString("") { it.text }
                    if (text.isNotBlank()) blocks.add(ArticleBlock.Heading(text))
                }
                8 -> {
                    val children = parseOpusParagraphs(paragraph.obj("blockquote")?.arr("children"))
                    if (children.isNotEmpty()) blocks.add(ArticleBlock.Quote(children))
                }
                9 -> {
                    val children = paragraph.obj("list")?.let { listObj ->
                        listObj.arr("items")?.mapNotNull { item ->
                            val obj = item as? JsonObject ?: return@mapNotNull null
                            val spans = parseTextNodes(obj.arr("nodes") ?: obj.obj("text")?.arr("nodes"))
                            spans.takeIf { it.isNotEmpty() }?.let { ArticleBlock.Paragraph(it) }
                        }
                    }.orEmpty()
                    if (children.isNotEmpty()) blocks.add(ArticleBlock.Quote(children))
                }
                else -> {
                    val fallback = paragraph.str("text") ?: paragraph.obj("text")?.str("text")
                    if (!fallback.isNullOrBlank()) {
                        blocks.add(ArticleBlock.Paragraph(listOf(ArticleInlineSpan(fallback))))
                    }
                }
            }
        }
        return blocks
    }

    private fun MutableList<ArticleBlock>.appendPic(pic: JsonObject) {
        val nested = pic.objects("pics")
        if (nested.isNotEmpty()) {
            nested.forEach { appendPic(it) }
            return
        }
        val url = normalizeUrl(pic.str("url") ?: pic.str("src")) ?: return
        add(ArticleBlock.Image(url = url, alt = pic.str("comment").orEmpty(), caption = pic.str("comment")))
    }

    private fun parseTextNodes(nodes: JsonArray?): List<ArticleInlineSpan> {
        nodes ?: return emptyList()
        return nodes.mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            node.obj("word")?.let { word ->
                val style = word.obj("style")
                return@mapNotNull ArticleInlineSpan(
                    text = word.str("words").orEmpty(),
                    bold = style?.bool("bold") ?: false,
                    italic = style?.bool("italic") ?: false,
                    strikethrough = style?.bool("strikethrough") ?: false,
                )
            }
            node.obj("link")?.let { link ->
                val style = link.obj("style")
                return@mapNotNull ArticleInlineSpan(
                    text = link.str("show_text") ?: link.str("link").orEmpty(),
                    bold = style?.bool("bold") ?: false,
                    italic = style?.bool("italic") ?: false,
                    strikethrough = style?.bool("strikethrough") ?: false,
                    link = link.str("link"),
                )
            }
            node.obj("rich")?.let { rich ->
                val style = rich.obj("style")
                return@mapNotNull ArticleInlineSpan(
                    text = rich.str("text") ?: rich.str("orig_text").orEmpty(),
                    bold = style?.bool("bold") ?: false,
                    italic = style?.bool("italic") ?: false,
                    strikethrough = style?.bool("strikethrough") ?: false,
                    link = rich.str("jump_url"),
                )
            }
            node.obj("formula")?.let { formula ->
                return@mapNotNull ArticleInlineSpan(formula.str("latex_content").orEmpty())
            }
            null
        }.filter { it.text.isNotEmpty() }
    }

    private fun normalizeUrl(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            text.startsWith("//") -> "https:$text"
            text.startsWith("http://", ignoreCase = true) -> "https://${text.substring(7)}"
            else -> text
        }
    }

    private fun protocolFailure(message: String, diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message, diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    private fun formatArticleDate(seconds: Long?): String? {
        val ts = seconds?.takeIf { it > 0L } ?: return null
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                .format(java.util.Date(ts * 1000L))
        }.getOrNull()
    }

    private fun formatArticleReadCount(count: Long?): String? {
        val value = count?.takeIf { it >= 0L } ?: return null
        return when {
            value >= 100_000_000L -> String.format(java.util.Locale.US, "%.1f亿", value / 100_000_000.0)
            value >= 10_000L -> String.format(java.util.Locale.US, "%.1f万", value / 10_000.0)
            else -> value.toString()
        }
    }
}
