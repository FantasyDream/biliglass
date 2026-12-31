package dev.biliglass.data.search

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.SearchPageDto
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.discovery.asObjectOrNull
import dev.biliglass.data.discovery.optLong
import dev.biliglass.data.discovery.optStr
import dev.biliglass.data.discovery.listAt
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.session.AccountRole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

class SearchRepository(
    private val api: ApiClient,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val legacyHotUrl: String = "https://s.search.bilibili.com/main/hotword",
    private val wbiSigner: WbiSigner? = null,
    private val recommendUrl: String = "https://app.bilibili.com/x/v2/search/recommend",
) {
    suspend fun search(
        keyword: String,
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SearchPageDto> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            return dev.biliglass.data.contract.contractFailure("请输入搜索关键词", "empty-search")
        }
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val params = signedQuery(
            mapOf(
                "search_type" to "video",
                "keyword" to trimmed,
                "page" to safePage.toString(),
                "page_size" to safeSize.toString(),
                "platform" to "pc",
                "web_location" to "1430654",
            ),
        )
        val first = api.getEnvelope(
            role = role,
            path = TYPE_SEARCH_PATH,
            query = params,
            queryKey = "search:$trimmed:$safePage",
        )
        if (first is ApiResult.Success) {
            val voucher = first.value.data.asObjectOrNull()
                ?.optStr("v_voucher")
                ?.takeIf { it.isNotBlank() }
            if (voucher != null) {
                val retry = api.getEnvelope(
                    role = role,
                    path = TYPE_SEARCH_PATH,
                    query = signedQuery(
                        mapOf(
                            "search_type" to "video",
                            "keyword" to trimmed,
                            "page" to safePage.toString(),
                            "page_size" to safeSize.toString(),
                            "platform" to "pc",
                            "web_location" to "1430654",
                            "gaia_vtoken" to voucher,
                        ),
                    ),
                    queryKey = "search:$trimmed:$safePage:vtoken",
                )
                if (retry is ApiResult.Failure) return retry
                if (retry is ApiResult.Success) {
                    val stillVoucher = retry.value.data.asObjectOrNull()
                        ?.optStr("v_voucher")
                        ?.takeIf { it.isNotBlank() }
                    if (stillVoucher != null) return verificationFailure("search-v-voucher-retry")
                    return retry.mapContract(BiliContractMappers::parseSearchPage)
                }
            }
        }
        return first.mapContract(BiliContractMappers::parseSearchPage)
    }

    suspend fun suggest(
        term: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<String>> {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return ApiResult.Success(emptyList())
        val result = api.getEnvelope(
            role = role,
            path = "/x/web-interface/suggest",
            query = signedQuery(mapOf("term" to trimmed, "highlight" to "0")),
            queryKey = "suggest:$trimmed",
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                val resultObj = data?.get("result") as? JsonObject
                val tags = resultObj?.get("tag") as? JsonArray ?: JsonArray(emptyList())
                val terms = buildList {
                    tags.forEach { element ->
                        val tag = element as? JsonObject ?: return@forEach
                        val term = serverSearchTerm(tag["term"].asStringOrNull(), tag["value"].asStringOrNull())
                        if (!term.isNullOrBlank() && term !in this) add(term)
                    }
                }.take(10)
                ApiResult.Success(terms, httpStatus = result.httpStatus)
            }
        }
    }

    suspend fun searchCards(
        query: SearchQuery,
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SearchCardPage> {
        val trimmed = query.keyword.trim()
        if (trimmed.isEmpty()) {
            return dev.biliglass.data.contract.contractFailure("请输入搜索关键词", "empty-search")
        }
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val effectiveType = query.effectiveType
        val first = fetchCards(query, effectiveType, trimmed, safePage, safeSize, role)
        if (first is ApiResult.Success) {
            val voucher = first.value.data.asObjectOrNull()
                ?.optStr("v_voucher")
                ?.takeIf { it.isNotBlank() }
            if (voucher != null) {
                val retry = fetchCards(
                    query = query,
                    effectiveType = effectiveType,
                    trimmed = trimmed,
                    page = safePage,
                    pageSize = safeSize,
                    role = role,
                    extra = mapOf("gaia_vtoken" to voucher),
                )
                if (retry is ApiResult.Failure) return retry
                if (retry is ApiResult.Success) {
                    val stillVoucher = retry.value.data.asObjectOrNull()
                        ?.optStr("v_voucher")
                        ?.takeIf { it.isNotBlank() }
                    if (stillVoucher != null) {
                        return verificationFailure("search-v-voucher-retry")
                    }
                    return retry.mapContract { envelope -> parseSearchCards(envelope, effectiveType, safePage) }
                }
            }
        }
        return first.mapContract { envelope -> parseSearchCards(envelope, effectiveType, safePage) }
    }

    private suspend fun fetchCards(
        query: SearchQuery,
        effectiveType: SearchContentType,
        trimmed: String,
        page: Int,
        pageSize: Int,
        role: AccountRole,
        extra: Map<String, String> = emptyMap(),
    ): ApiResult<ApiEnvelope> {
        val params = LinkedHashMap<String, String>().apply {
            put("search_type", effectiveType.wire)
            put("keyword", trimmed)
            put("page", page.toString())
            put("page_size", pageSize.toString())
            put("platform", "pc")
            put("web_location", "1430654")
        }
        when (effectiveType) {
            SearchContentType.Video -> {
                params["order"] = query.order.wire
                query.duration.value?.let { params["duration"] = it.toString() }
                query.zone.tids?.let { params["tids"] = it.toString() }
                query.pubTime.days?.let { days ->
                    val nowSec = clock() / 1000L
                    params["pubtime_begin_s"] = (nowSec - days * 86_400L).coerceAtLeast(0L).toString()
                    params["pubtime_end_s"] = nowSec.toString()
                }
            }
            SearchContentType.User -> {
                if (query.userOrder.wire.isNotBlank()) params["order"] = query.userOrder.wire
                query.userOrder.sort?.let { params["order_sort"] = it }
                if (query.userType.value != 0) params["user_type"] = query.userType.value.toString()
            }
            SearchContentType.Article -> {
                params["order"] = query.order.wire
                if (query.articleZone.categoryId != 0) {
                    params["category_id"] = query.articleZone.categoryId.toString()
                }
            }
            SearchContentType.All, SearchContentType.Bangumi, SearchContentType.Cinema,
            SearchContentType.Live -> Unit
        }
        params.putAll(extra)
        val queryKey = buildString {
            append("search:${effectiveType.wire}:$trimmed:$page:${query.order.wire}:")
            append("${query.duration.value}:${query.zone.tids}:${query.pubTime.days}:")
            append("${query.userOrder.wire}:${query.userOrder.sort}:${query.userType.value}:")
            append("${query.articleZone.categoryId}")
            extra["gaia_vtoken"]?.let { append(":vtoken") }
        }
        val signed = signedQuery(params)
        val path = if (effectiveType == SearchContentType.All) ALL_SEARCH_PATH else TYPE_SEARCH_PATH
        return api.getEnvelope(
            role = role,
            path = path,
            query = signed,
            queryKey = queryKey,
        )
    }

    /** 搜索默认词, used as a safe placeholder / landing hint. */
    suspend fun defaultWord(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<String> = api.getEnvelope(
        role = role,
        path = "/x/web-interface/wbi/search/default",
        query = signedQuery(emptyMap()),
        queryKey = "search-default-word",
    ).mapContract { envelope ->
        val data = envelope.data.asObjectOrNull()
            ?: throw ContractParseException("缺少对象字段: data")
        serverSearchTerm(data.optStr("name"), data.optStr("keyword"), data.optStr("show_name"))
            ?: throw ContractParseException("缺少默认搜索词")
    }

    suspend fun hotWords(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<String>> {
        val trending = api.getEnvelope(
            role = role,
            path = "/x/v2/search/trending/ranking",
            query = mapOf("limit" to "20"),
            queryKey = "search-trending",
        )
        val trendingWords = when (trending) {
            is ApiResult.Failure -> trending
            is ApiResult.Success -> ApiResult.Success(
                parseHotList(trending.value.data.asObjectOrNull()?.listAt("list").orEmpty()),
                httpStatus = trending.httpStatus,
            )
        }
        if (trendingWords is ApiResult.Success && trendingWords.value.isNotEmpty()) {
            return trendingWords
        }
        val legacy = api.getEnvelope(
            role = role,
            path = legacyHotUrl,
            queryKey = "search-hot-words",
        )
        return when (legacy) {
            is ApiResult.Failure -> if (trendingWords is ApiResult.Failure) trendingWords else legacy
            is ApiResult.Success -> ApiResult.Success(
                parseHotList(legacy.value.raw?.listAt("list").orEmpty()),
                httpStatus = legacy.httpStatus,
            )
        }
    }

    private fun parseHotList(items: List<JsonObject>): List<String> = buildList {
        items.forEach { obj ->
            val word = serverSearchTerm(obj.optStr("keyword"), obj.optStr("show_name"))
            if (!word.isNullOrBlank() && word !in this) add(word)
        }
    }.take(20)

    /** 搜索发现词, matching PiliPlus `SearchHttp.searchRecommend`. */
    suspend fun searchRecommend(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<String>> = api.getEnvelope(
        role = role,
        path = recommendUrl,
        query = mapOf(
            "build" to "8430300",
            "channel" to "master",
            "version" to "8.43.0",
            "c_locale" to "zh_CN",
            "mobi_app" to "android",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "from" to "2",
        ),
        queryKey = "search-recommend",
    ).mapContract { envelope ->
        val data = envelope.data.asObjectOrNull()
            ?: throw ContractParseException("缺少对象字段: data")
        parseHotList(data.listAt("list"))
    }

    private fun verificationFailure(diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.Verification(message = "搜索触发风控，请稍后再试", diagnosticId = diagnostic),
        layer = FailureLayer.Business,
        diagnostic = diagnostic,
    )

    private suspend fun signedQuery(params: Map<String, String>): Map<String, String> =
        wbiSigner?.signOrOriginal(params) ?: params

    private companion object {
        const val TYPE_SEARCH_PATH = "/x/web-interface/wbi/search/type"
        const val ALL_SEARCH_PATH = "/x/web-interface/wbi/search/all/v2"
    }
}

// Only server-provided words carry freshness labels. Never rewrite text typed by the user.
private const val RelativeTime = """[0-9]+\s*(?:秒钟?|分钟|小时|天|周|个月|年)前"""
private const val TimeLabel = """[(（\[【]?\s*$RelativeTime\s*[)）\]】]?"""
private val freshnessLabel = Regex(
    """^$TimeLabel(?:\s*[·•|｜-]\s*|\s+)|\s*[·•|｜-]?\s*$TimeLabel$""",
)

private fun serverSearchTerm(vararg fields: String?): String? =
    fields.firstNotNullOfOrNull { field ->
        field?.trim()?.replace(freshnessLabel, "")?.trim()?.takeIf(String::isNotEmpty)
    }
