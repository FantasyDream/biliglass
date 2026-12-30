package dev.biliglass.data.discovery

import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.contract.parseDurationSeconds
import dev.biliglass.data.contract.stripSearchHighlight
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedKind
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.search.SearchCardPage
import dev.biliglass.data.search.SearchQuery
import dev.biliglass.data.search.SearchRepository
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Public Bilibili discovery endpoints. Ranking v2, the legacy weekly ranking and PGC
 * index/condition are anonymously reachable; category feeds use the current regional
 * recommendation endpoint with WBI signing and a Web device identity.
 */
class DiscoveryRepository(
    private val api: ApiClient,
    private val wbiSigner: WbiSigner? = null,
    private val sessionKey: (AccountRole) -> String = { "" },
    private val buvidProvider: (AccountRole) -> String? = { null },
    private val runtime: () -> DiscoveryRuntimeSnapshot = { DiscoveryRuntime.snapshot() },
) {
    private val searchRepository = SearchRepository(api, wbiSigner = wbiSigner)

    private data class CachedRanking(val items: List<FeedItem>, val httpStatus: Int)

    private val rankingCache = ConcurrentHashMap<String, CachedRanking>()
    private val buvidMutex = Mutex()

    @Volatile
    private var webBuvid: String? = null

    /** Clears cached ranking pages so pull-to-refresh performs a real network request. */
    fun invalidateRankingCache() {
        rankingCache.clear()
    }

    suspend fun ranking(
        tab: RankingTab = RankingTab.All,
        category: RankingCategory = RankingCategories.first(),
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<FeedItem>> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        // The weekly/day3/rookie/origin dimensions are server-side full-site rankings; rid must
        // stay 0 or the API silently ignores the requested type.
        val rid = if (tab == RankingTab.All) category.rid else 0
        val cacheKey = "${role.key}:${sessionKey(role)}:${tab.key}:${category.key}:$rid:${category.seasonType ?: 0}"
        val cached = rankingCache[cacheKey]
        val items: List<FeedItem>
        val httpStatus: Int
        if (cached != null) {
            items = cached.items
            httpStatus = cached.httpStatus
        } else {
            when (val fetched = fetchRanking(tab, category, rid, role)) {
                is ApiResult.Failure -> return fetched
                is ApiResult.Success -> {
                    items = fetched.value
                    httpStatus = fetched.httpStatus
                    rankingCache[cacheKey] = CachedRanking(items, httpStatus)
                }
            }
        }
        val snapshot = runtime()
        val filtered = items.filter { keepContent(it, FilterContext.Rank, snapshot) }
        val start = (safePage - 1) * safeSize
        if (start >= filtered.size) {
            return ApiResult.Success(PageSlice(emptyList(), nextCursor = null, hasMore = false), httpStatus = httpStatus)
        }
        val end = minOf(start + safeSize, filtered.size)
        val slice = filtered.subList(start, end).toList()
        val hasMore = end < filtered.size
        return ApiResult.Success(
            PageSlice(slice, nextCursor = if (hasMore) (safePage + 1).toString() else null, hasMore = hasMore),
            httpStatus = httpStatus,
        )
    }

    private suspend fun fetchRanking(
        tab: RankingTab,
        category: RankingCategory,
        rid: Int,
        role: AccountRole,
    ): ApiResult<List<FeedItem>> {
        val seasonType = category.seasonType
        if (seasonType != null && tab == RankingTab.All) {
            val path = if (category.seasonRank) {
                "/pgc/season/rank/web/list"
            } else {
                "/pgc/web/rank/list"
            }
            val result = api.getEnvelope(
                role = role,
                path = path,
                query = signParams(
                    mapOf(
                        "day" to "3",
                        "season_type" to seasonType.toString(),
                    ),
                ),
                queryKey = "discovery:pgc-rank:${category.key}",
            )
            return result.mapContract { envelope -> parsePgcRankList(envelope, seasonRank = category.seasonRank) }
        }
        val result = if (tab == RankingTab.Weekly || tab == RankingTab.Day3) {
            api.getEnvelope(
                role = role,
                path = "/x/web-interface/ranking",
                query = mapOf(
                    "rid" to "0",
                    "day" to if (tab == RankingTab.Day3) "3" else "7",
                    "type" to "all",
                ),
                queryKey = "discovery:ranking:${tab.key}",
            )
        } else {
            api.getEnvelope(
                role = role,
                path = "/x/web-interface/ranking/v2",
                query = signParams(
                    mapOf(
                        "rid" to rid.toString(),
                        "type" to tab.key,
                    ),
                ),
                queryKey = "discovery:ranking:${tab.key}:$rid",
            )
        }
        return result.mapContract { envelope -> parseArchiveList(envelope) }
    }

    suspend fun category(
        category: DiscoveryCategory,
        page: Int = 1,
        pageSize: Int = 15,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<FeedItem>> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 20)
        val snapshot = runtime()
        val query = signParams(
            mapOf(
                "from_region" to category.rid.toString(),
                "display_id" to safePage.toString(),
                "request_cnt" to safeSize.toString(),
                "device" to "web",
                "plat" to "30",
            ),
        )
        val headers = ensureWebBuvid(role)?.let { mapOf("buvid" to it) }.orEmpty()
        val result = api.getEnvelope(
            role = role,
            path = "/x/web-interface/region/feed/rcmd",
            query = query,
            queryKey = "discovery:category:${category.key}:$safePage",
            headers = headers,
        )
        if (result is ApiResult.Failure && result.businessCode == 62013) {
            return ApiResult.Success(
                PageSlice(items = emptyList(), nextCursor = null, hasMore = false),
                httpStatus = result.httpStatus ?: 200,
                businessCode = 62013,
            )
        }
        return result.mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            val raw = data.listAt("archives")
            val items = raw.mapNotNull { element -> parseArchiveItem(element, fallbackTname = category.label) }
                .filter { keepContent(it, FilterContext.Category, snapshot) }
            val hasMore = raw.isNotEmpty()
            PageSlice(
                items = items,
                nextCursor = if (hasMore) (safePage + 1).toString() else null,
                hasMore = hasMore,
            )
        }
    }

    private suspend fun ensureWebBuvid(role: AccountRole): String? {
        buvidProvider(role)?.takeIf { it.isNotBlank() }?.let { return it }
        webBuvid?.let { return it }
        return buvidMutex.withLock {
            webBuvid?.let { return@withLock it }
            val result = api.getEnvelope(
                role = role,
                path = "/x/frontend/finger/spi",
                queryKey = "discovery:web-buvid",
                allowNullData = false,
            )
            val buvid = (result as? ApiResult.Success)?.value
                ?.data.asObjectOrNull()?.optStr("b_3")?.takeIf { it.isNotBlank() }
            if (buvid != null) webBuvid = buvid
            buvid
        }
    }

    /** 入站必刷 curated archives, anonymously available. */
    suspend fun precious(
        page: Int = 1,
        pageSize: Int = 100,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<FeedItem>> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 100)
        val snapshot = runtime()
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/popular/precious",
            query = signParams(
                mapOf(
                    "page_size" to "100",
                    "page" to safePage.toString(),
                    "web_location" to "333.934",
                ),
            ),
            queryKey = "discovery:precious:$safePage",
        ).mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            val raw = data.listAt("list")
            val items = raw.mapNotNull(::parseArchiveItem)
                .filter { keepContent(it, FilterContext.Hot, snapshot) }
            // The public precious endpoint ignores `page` and returns the whole curated list.
            // PiliPlus never paginates it, so treat this as a single complete page.
            PageSlice(
                items = items.take(safeSize),
                nextCursor = null,
                hasMore = false,
            )
        }
    }

    /** Alias matching the public endpoint name used by PiliPlus. */
    suspend fun popularPrecious(
        page: Int = 1,
        pageSize: Int = 100,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<FeedItem>> = precious(page = page, pageSize = pageSize, role = role)

    /** 每周必看 / 热门系列 list. Requires WBI signing; unsigned calls map -352 to Verification. */
    suspend fun popularSeriesList(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<PopularSeriesSummary>> {
        val query = signParams(mapOf("web_location" to "333.934"))
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/popular/series/list",
            query = query,
            queryKey = "discovery:series:list",
        ).mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            data.listAt("list").mapNotNull { item ->
                val number = item.optInt("number") ?: return@mapNotNull null
                val name = item.optStr("name")?.takeIf { it.isNotBlank() }
                    ?: "第${number}期"
                PopularSeriesSummary(
                    number = number,
                    name = name,
                    subject = item.optStr("subject")?.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    suspend fun popularSeriesOne(
        number: Int,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PopularSeriesDetail> {
        val snapshot = runtime()
        val query = signParams(
            mapOf(
                "number" to number.coerceAtLeast(1).toString(),
                "web_location" to "333.934",
            ),
        )
        return api.getEnvelope(
            role = role,
            path = "/x/web-interface/popular/series/one",
            query = query,
            queryKey = "discovery:series:one:$number",
        ).mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            val config = data.obj("config")
            val items = data.listAt("list")
                .mapNotNull(::parseArchiveItem)
                .filter { keepContent(it, FilterContext.Hot, snapshot) }
            PopularSeriesDetail(
                number = config?.optInt("number") ?: number,
                name = config?.optStr("name")?.takeIf { it.isNotBlank() } ?: "第${number}期",
                subject = config?.optStr("subject")?.takeIf { it.isNotBlank() },
                label = config?.optStr("label")?.takeIf { it.isNotBlank() },
                reminder = data.optStr("reminder")?.takeIf { it.isNotBlank() },
                items = items,
            )
        }
    }

    /** 番剧/影视时间表 covering seven days before and after today, anonymously available. */
    suspend fun pgcTimeline(
        kind: PgcKind = PgcKind.Bangumi,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<PgcTimelineDay>> = coroutineScope {
        val types = if (kind == PgcKind.Bangumi) listOf(1, 4) else listOf(2, 3, 5, 7)
        val results = types.map { type ->
            async { fetchTimelineType(type, role) }
        }.awaitAll()
        val successes = results.filterIsInstance<ApiResult.Success<List<PgcTimelineDay>>>()
        if (successes.isEmpty()) {
            val failure = results.firstOrNull { it is ApiResult.Failure } as? ApiResult.Failure
                ?: ApiResult.Failure(
                    error = dev.biliglass.data.common.DomainError.ProtocolFailure(
                        message = "时间表解析失败",
                        diagnosticId = "discovery-timeline",
                    ),
                    layer = dev.biliglass.data.network.FailureLayer.Protocol,
                )
            return@coroutineScope failure
        }
        ApiResult.Success(
            mergeTimelineDays(successes.flatMap { it.value }),
            httpStatus = successes.first().httpStatus,
        )
    }

    private suspend fun fetchTimelineType(type: Int, role: AccountRole): ApiResult<List<PgcTimelineDay>> =
        api.getEnvelope(
            role = role,
            path = "/pgc/web/timeline",
            query = mapOf(
                "types" to type.toString(),
                "before" to "6",
                "after" to "6",
            ),
            queryKey = "discovery:timeline:$type",
        ).mapContract(::parseTimeline)

    /** Bilibili esports match schedule, anonymously available. */
    suspend fun esports(
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<EsportsMatch>> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        return api.getEnvelope(
            role = role,
            path = "/x/esports/matchs/list",
            query = mapOf(
                "pn" to safePage.toString(),
                "ps" to safeSize.toString(),
            ),
            queryKey = "discovery:esports:$safePage",
        ).mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            val raw = data.listAt("list")
            val items = raw.mapNotNull(::parseEsportsMatch)
            val total = data.obj("page")?.optLong("total") ?: 0L
            val hasMore = if (total > 0L) safePage * safeSize < total else raw.size >= safeSize
            PageSlice(
                items = items,
                nextCursor = if (hasMore) (safePage + 1).toString() else null,
                hasMore = hasMore,
            )
        }
    }

    private suspend fun signParams(params: Map<String, String>): Map<String, String> =
        wbiSigner?.signOrOriginal(params) ?: params

    suspend fun pgcIndex(
        kind: PgcKind,
        query: PgcIndexQuery = PgcIndexQuery(),
        page: Int = 1,
        pageSize: Int = 21,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PageSlice<PgcItem>> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val params = LinkedHashMap<String, String>()
        params["season_version"] = "-1"
        params["spoken_language_type"] = "-1"
        params["area"] = "-1"
        params["is_finish"] = "-1"
        params["copyright"] = "-1"
        params["season_status"] = "-1"
        params["season_month"] = "-1"
        params["year"] = "-1"
        params["style_id"] = "-1"
        if (kind == PgcKind.Cinema) {
            params["index_type"] = "102"
            params["release_date"] = "-1"
        }
        params.putAll(query.params)
        if (kind != PgcKind.Cinema) params["season_type"] = kind.seasonType.toString()
        params["type"] = "0"
        params["order"] = query.orderField
        params["sort"] = query.sort
        params["page"] = safePage.toString()
        params["pagesize"] = safeSize.toString()
        val snapshot = runtime()
        return api.getEnvelope(
            role = role,
            path = "/pgc/season/index/result",
            query = params,
            queryKey = buildString {
                append("discovery:pgc:${kind.seasonType}:$safePage:")
                append(query.orderField).append(':').append(query.sort).append(':')
                append(query.params.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" })
            },
        ).mapContract { envelope ->
            val data = envelope.data.asObjectOrNull()
                ?: throw ContractParseException("缺少对象字段: data")
            val rawItems = data.listAt("list")
            val parsed = rawItems.mapNotNull(::parsePgcItem)
            val items = parsed.filter { keepPgc(it, snapshot) }
            val hasNext = data.optInt("has_next")?.let { it != 0 }
                ?: data.optBool("has_next")
                ?: (rawItems.size >= safeSize)
            PageSlice(
                items = items,
                nextCursor = if (hasNext) (safePage + 1).toString() else null,
                hasMore = hasNext,
            )
        }
    }

    suspend fun pgcCondition(
        kind: PgcKind,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<PgcCondition> =
        api.getEnvelope(
            role = role,
            path = "/pgc/season/index/condition",
            query = if (kind == PgcKind.Cinema) {
                mapOf("index_type" to "102", "type" to "0")
            } else {
                mapOf("season_type" to kind.seasonType.toString(), "type" to "0")
            },
            queryKey = "discovery:pgc-condition:${kind.seasonType}",
        ).mapContract(::parsePgcCondition)

    /** Convenience entry so discovery callers can run filtered search through the same repository. */
    suspend fun searchCards(
        query: SearchQuery,
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SearchCardPage> = searchRepository.searchCards(query, page, pageSize, role)
}

private fun parseArchiveList(envelope: ApiEnvelope): List<FeedItem> {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    return data.listAt("list").mapNotNull(::parseArchiveItem)
}

private fun parsePgcRankList(envelope: ApiEnvelope, seasonRank: Boolean): List<FeedItem> {
    val root = envelope.raw ?: throw ContractParseException("缺少响应对象")
    val container = if (seasonRank) {
        root.obj("data") ?: root
    } else {
        root.obj("result") ?: root.obj("data") ?: root
    }
    return container.listAt("list").mapNotNull { json ->
        val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val url = json.optStr("url")?.takeIf { it.isNotBlank() }
        val seasonId = json.optLong("season_id") ?: parsePgcSeasonId(url)
        val cover = normalizeMediaUrl(json.optStr("cover"))
        val indexShow = json.obj("new_ep")?.optStr("index_show")?.takeIf { it.isNotBlank() }
        val stat = json.obj("stat")
        val view = stat?.optLong("view")?.coerceAtLeast(0L) ?: 0L
        val follow = stat?.optLong("follow")?.coerceAtLeast(0L) ?: 0L
        val ownerName = indexShow ?: if (follow > 0L) "${follow} 人追番" else "番剧"
        FeedItem(
            id = seasonId?.toString() ?: url ?: "pgc-rank-${title.hashCode()}",
            occurrenceId = seasonId?.let { "ss:$it" } ?: url ?: "pgc-rank:$title",
            title = title,
            ownerName = ownerName,
            coverRes = 0,
            durationSec = 0,
            playCount = view,
            danmakuCount = 0,
            kind = FeedKind.Bangumi,
            hasAvatar = false,
            badCover = cover == null,
            coverUrl = cover,
            seasonId = seasonId,
            language = "zh",
        )
    }
}

private fun parsePgcSeasonId(url: String?): Long? =
    url?.let { Regex("(?:ss|season/)(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }

private fun parseArchiveItem(json: JsonObject, fallbackTname: String? = null): FeedItem? {
    val aid = json.optLong("aid") ?: json.optLong("id")
    val bvid = json.optStr("bvid")?.takeIf { it.isNotBlank() }
    if (aid == null && bvid == null) return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val owner = (json["owner"] as? JsonObject) ?: (json["author"] as? JsonObject)
    val ownerName = owner?.optStr("name")?.takeIf { it.isNotBlank() }
        ?: json.optStr("author")?.takeIf { it.isNotBlank() }
        ?: "未知 UP 主"
    val ownerMid = owner?.optLong("mid") ?: json.optLong("mid")
    val avatar = normalizeMediaUrl(owner?.optStr("face") ?: json.optStr("upic"))
    val cover = normalizeMediaUrl(json.optStr("pic") ?: json.optStr("cover"))
    val stat = json.obj("stat")
    val play = stat?.optLong("view") ?: json.optLong("play") ?: 0L
    val danmaku = stat?.optLong("danmaku") ?: json.optLong("video_review") ?: 0L
    val like = stat?.optLong("like") ?: json.optLong("like")
    val duration = (json.optLong("duration") ?: parseDurationSeconds(json.optStr("duration")))
        ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0
    val followed = json.optBool("is_followed") == true || json.optBool("followed") == true
    val tname = json.optStr("tname")?.takeIf { it.isNotBlank() }
        ?: json.obj("args")?.optStr("tname")?.takeIf { it.isNotBlank() }
        ?: fallbackTname?.takeIf { it.isNotBlank() }
    val publishedAt = json.optLong("pubdate") ?: json.optLong("ctime") ?: json.optLong("senddate")
    val contentId = aid?.toString() ?: bvid!!
    return FeedItem(
        id = contentId,
        occurrenceId = bvid ?: "av:$aid",
        title = title,
        ownerName = ownerName,
        coverRes = 0,
        durationSec = duration,
        playCount = play,
        danmakuCount = danmaku.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        kind = FeedKind.Video,
        hasAvatar = avatar != null,
        badCover = cover == null,
        bvid = bvid,
        aid = aid?.takeIf { it > 0L },
        language = "zh",
        coverUrl = cover,
        avatarUrl = avatar,
        ownerMid = ownerMid,
        cid = json.optLong("cid"),
        publishedAtSec = publishedAt,
        likeCount = like,
        followed = followed,
        tname = tname,
    )
}

private fun parsePgcItem(json: JsonObject): PgcItem? {
    val seasonId = json.optLong("season_id") ?: return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() } ?: return null
    val firstEp = json.obj("first_ep")
    return PgcItem(
        seasonId = seasonId,
        mediaId = json.optLong("media_id"),
        title = title,
        coverUrl = normalizeMediaUrl(json.optStr("cover")),
        indexShow = json.optStr("index_show")?.takeIf { it.isNotBlank() },
        badge = json.optStr("badge")?.takeIf { it.isNotBlank() },
        score = json.optStr("score")?.takeIf { it.isNotBlank() },
        subtitle = json.optStr("subTitle", json.optStr("subtitle"))?.takeIf { it.isNotBlank() },
        orderLabel = json.optStr("order")?.takeIf { it.isNotBlank() },
        seasonType = json.optInt("season_type"),
        epId = firstEp?.optLong("ep_id") ?: json.optLong("ep_id"),
    )
}

private fun parsePgcCondition(envelope: ApiEnvelope): PgcCondition {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val orders = data.listAt("order").mapNotNull { item ->
        val field = item.optStr("field")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        PgcConditionOption(
            field = field,
            label = item.optStr("name")?.takeIf { it.isNotBlank() } ?: field,
            keyword = field,
            sort = item.optStr("sort")?.takeIf { it.isNotBlank() } ?: "0",
        )
    }
    val groups = data.listAt("filter").mapNotNull { group ->
        val field = group.optStr("field")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val options = group.listAt("values").mapNotNull { value ->
            val keyword = value.optStr("keyword")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PgcConditionOption(
                field = keyword,
                label = value.optStr("name")?.takeIf { it.isNotBlank() } ?: keyword,
                keyword = keyword,
            )
        }
        if (options.isEmpty()) {
            null
        } else {
            PgcConditionGroup(
                field = field,
                label = group.optStr("name")?.takeIf { it.isNotBlank() } ?: field,
                options = options,
            )
        }
    }
    return PgcCondition(orders = orders, groups = groups)
}

private fun parseTimeline(envelope: ApiEnvelope): List<PgcTimelineDay> {
    val raw = envelope.raw
        ?: throw ContractParseException("缺少响应对象")
    val days = raw.listAt("result")
    return days.mapNotNull { day ->
        val date = day.optStr("date")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val dateTs = day.optLong("date_ts") ?: return@mapNotNull null
        val episodes = day.listAt("episodes").mapNotNull(::parseTimelineEpisode)
        PgcTimelineDay(
            date = date,
            dateTs = dateTs,
            dayOfWeek = day.optInt("day_of_week"),
            isToday = day.optInt("is_today") == 1,
            episodes = episodes,
        )
    }
}

private fun parseTimelineEpisode(json: JsonObject): PgcTimelineEpisode? {
    val episodeId = json.optLong("episode_id") ?: return null
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() }
        ?: return null
    val cover = normalizeMediaUrl(
        json.optStr("ep_cover")?.takeIf { it.isNotBlank() } ?: json.optStr("cover"),
    )
    val square = normalizeMediaUrl(json.optStr("square_cover"))
    val delayValue = json.optInt("delay") ?: 0
    return PgcTimelineEpisode(
        episodeId = episodeId,
        seasonId = json.optLong("season_id"),
        title = title,
        coverUrl = cover,
        squareCoverUrl = square,
        pubIndex = json.optStr("pub_index")?.takeIf { it.isNotBlank() },
        pubTime = json.optStr("pub_time")?.takeIf { it.isNotBlank() },
        pubTs = json.optLong("pub_ts"),
        published = json.optInt("published") == 1,
        delay = delayValue > 0,
        delayReason = json.optStr("delay_reason")?.takeIf { it.isNotBlank() },
    )
}

private fun mergeTimelineDays(days: List<PgcTimelineDay>): List<PgcTimelineDay> {
    val merged = LinkedHashMap<Long, PgcTimelineDay>()
    days.forEach { day ->
        val existing = merged[day.dateTs]
        if (existing == null) {
            merged[day.dateTs] = day.copy(episodes = day.episodes.distinctBy { it.episodeId })
        } else {
            val seen = existing.episodes.mapTo(HashSet()) { it.episodeId }
            val combined = existing.episodes + day.episodes.filter { seen.add(it.episodeId) }
            merged[day.dateTs] = existing.copy(
                isToday = existing.isToday || day.isToday,
                episodes = combined,
            )
        }
    }
    return merged.values.sortedBy { it.dateTs }
}

private fun parseEsportsMatch(json: JsonObject): EsportsMatch? {
    val id = json.optLong("id") ?: json.optLong("match_id") ?: return null
    val home = json.obj("home_team")?.optStr("title")?.takeIf { it.isNotBlank() }
        ?: json.obj("home")?.optStr("name")?.takeIf { it.isNotBlank() }
        ?: "主队"
    val away = json.obj("away_team")?.optStr("title")?.takeIf { it.isNotBlank() }
        ?: json.obj("away")?.optStr("name")?.takeIf { it.isNotBlank() }
        ?: "客队"
    val stage = json.optStr("game_stage")?.takeIf { it.isNotBlank() }
    val title = json.optStr("title")?.takeIf { it.isNotBlank() }
        ?: stage
        ?: json.obj("season")?.optStr("title")?.takeIf { it.isNotBlank() }
        ?: "$home vs $away"
    return EsportsMatch(
        id = id,
        title = title,
        stage = stage,
        gameTitle = json.optStr("game_name")?.takeIf { it.isNotBlank() },
        seasonTitle = json.obj("season")?.optStr("title")?.takeIf { it.isNotBlank() },
        homeName = home,
        awayName = away,
        homeScore = json.optInt("home_score"),
        awayScore = json.optInt("away_score"),
        startTimeSec = json.optLong("stime") ?: json.optLong("start_time"),
        endTimeSec = json.optLong("etime") ?: json.optLong("end_time"),
        status = json.optInt("status"),
        liveStatus = json.optInt("live_status"),
        liveTitle = json.optStr("live_title")?.takeIf { it.isNotBlank() },
        liveRoomId = (json.optLong("live_room") ?: json.optLong("live_room_id"))?.takeIf { it > 0L },
        aid = json.optLong("aid")?.takeIf { it > 0L },
        bvid = (json.optStr("bvid")?.takeIf { it.isNotBlank() }
            ?: json.optStr("collection_bvid")?.takeIf { it.isNotBlank() }),
        playBackUrl = (json.optStr("play_back")?.takeIf { it.isNotBlank() }
            ?: json.optStr("playback")?.takeIf { it.isNotBlank() }),
        collectionUrl = json.optStr("collection_url")?.takeIf { it.isNotBlank() },
    )
}
