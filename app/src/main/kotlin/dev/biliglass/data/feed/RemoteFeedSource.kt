package dev.biliglass.data.feed

import dev.biliglass.data.common.DomainException
import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.contract.BiliContractMappers
import dev.biliglass.data.contract.FeedGoto
import dev.biliglass.data.contract.RcmdItemDto
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.contract.parseDurationSeconds
import dev.biliglass.data.discovery.DiscoveryRuntime
import dev.biliglass.data.discovery.DiscoveryRuntimeSnapshot
import dev.biliglass.data.discovery.FilterContext
import dev.biliglass.data.discovery.asObjectOrNull
import dev.biliglass.data.discovery.keepContent
import dev.biliglass.data.discovery.listAt
import dev.biliglass.data.discovery.obj
import dev.biliglass.data.discovery.optBool
import dev.biliglass.data.discovery.optInt
import dev.biliglass.data.discovery.optLong
import dev.biliglass.data.discovery.optStr
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionRouter

/**
 * Production feed source backed by the public Bilibili discovery endpoints. The legacy
 * recommendation endpoint is used for the recommendation tab and the popular list for hot.
 * Query keys isolate the two lists and session epochs isolate accounts.
 */
class RemoteFeedSource(
    private val api: ApiClient,
    private val router: SessionRouter,
    private val appFeedUrl: String = "https://app.bilibili.com/x/v2/feed/index",
    private val personalizedRecommend: () -> Boolean = { true },
    private val wbiSigner: WbiSigner? = null,
    private val runtime: () -> DiscoveryRuntimeSnapshot = { DiscoveryRuntime.snapshot() },
) : FeedSource {
    private data class RawFeedMeta(val tname: String?, val followed: Boolean)

    private var recommendationScope: RequestScope? = null
    private var refreshIndex = 0

    // A pull asks for another batch. Keep the pagination cursor independent of this counter.
    @Synchronized
    private fun recommendationIndex(scope: RequestScope, offset: Int): Int {
        if (scope != recommendationScope) {
            recommendationScope = scope
            refreshIndex = 0
        } else if (offset == 0) {
            refreshIndex++
        }
        return offset + refreshIndex
    }

    override suspend fun load(cursor: String?, limit: Int): FeedPage =
        load(RequestScope(), cursor, limit)

    override suspend fun load(scope: RequestScope, cursor: String?, limit: Int): FeedPage {
        val role = AccountRole.fromKey(scope.role) ?: AccountRole.Main
        val offset = cursor?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val safeLimit = limit.coerceIn(1, 50)
        return if (scope.queryKey.startsWith("hot")) {
            loadPopular(role, offset, safeLimit, FilterContext.Hot)
        } else {
            loadRecommend(scope, role, offset, safeLimit, resolveRecommendSource(scope.queryKey))
        }
    }

    private fun resolveRecommendSource(queryKey: String): RecommendSource = when {
        queryKey.contains(":desktop") -> RecommendSource.Desktop
        queryKey.contains(":app") -> RecommendSource.App
        else -> RecommendSource.Web
    }

    private suspend fun loadRecommend(
        scope: RequestScope,
        role: AccountRole,
        offset: Int,
        limit: Int,
        source: RecommendSource,
    ): FeedPage {
        if (!personalizedRecommend()) {
            return loadPopular(role, offset, limit, FilterContext.Recommend)
        }
        if (source == RecommendSource.App) {
            val appPage = loadAppRecommend(role, offset, limit)
            if (appPage != null) return appPage
        }
        val freshIndex = recommendationIndex(scope, offset)
        val freshType = when {
            offset > 0 -> "4"
            freshIndex > 0 -> "3"
            else -> "0"
        }
        val desktop = source == RecommendSource.Desktop
        val query = if (desktop) {
            mapOf(
                "plat" to "1",
                "feed_version" to "V1",
                "ps" to limit.toString(),
                "fresh_idx" to freshIndex.toString(),
                "fresh_type" to freshType,
                "x_num" to "3",
                "y_num" to "4",
                "pc_wx_install" to "0",
                "pc_wx_gm_install" to "0",
            )
        } else {
            mapOf(
                "version" to "1",
                "feed_version" to "V8",
                "homepage_ver" to "1",
                "ps" to limit.toString(),
                "fresh_idx" to freshIndex.toString(),
                "brush" to freshIndex.toString(),
                "fresh_type" to freshType,
            )
        }
        val result = api.getEnvelope(
            role = role,
            path = "/x/web-interface/wbi/index/top/feed/rcmd",
            query = wbiSigner?.signOrOriginal(query) ?: query,
            queryKey = if (desktop) "feed:recommend:desktop" else "feed:recommend:web",
        )
        return when (result) {
            is ApiResult.Failure -> {
                if (result.layer == FailureLayer.Transport) throw DomainException(result.error)
                loadPopular(role, offset, limit, FilterContext.Recommend)
            }
            is ApiResult.Success -> {
                val page = runCatching { BiliContractMappers.parseRcmdPage(result.value) }.getOrNull()
                if (page != null) {
                    val meta = rawMeta(result.value, "item")
                    toPage(page.items, offset, FilterContext.Recommend, meta)
                } else {
                    loadPopular(role, offset, limit, FilterContext.Recommend)
                }
            }
        }
    }

    private suspend fun loadAppRecommend(role: AccountRole, offset: Int, limit: Int): FeedPage? {
        val result = api.getEnvelope(
            role = role,
            path = appFeedUrl,
            query = mapOf(
                "build" to "8430300",
                "c_locale" to "zh_CN",
                "channel" to "master",
                "column" to "2",
                "device" to "phone",
                "device_name" to "android",
                "device_type" to "0",
                "disable_rcmd" to "0",
                "flush" to "8",
                "fnval" to "976",
                "fnver" to "0",
                "force_host" to "2",
                "fourk" to "1",
                "guidance" to "1",
                "https_url_req" to "1",
                "idx" to offset.toString(),
                "mobi_app" to "android_i",
                "network" to "wifi",
                "platform" to "android",
                "player_net" to "1",
                "pull" to if (offset == 0) "true" else "false",
                "qn" to "32",
                "recsys_mode" to "0",
                "s_locale" to "zh_CN",
                "voice_balance" to "0",
            ),
            queryKey = "feed:recommend:app",
        )
        if (result !is ApiResult.Success) return null
        val items = runCatching { parseAppFeed(result.value) }.getOrNull() ?: return null
        if (items.isEmpty()) return null
        val snapshot = runtime()
        val visible = items.filter { keepContent(it, FilterContext.Recommend, snapshot) }
        return PageSlice(
            items = visible,
            nextCursor = (offset + items.size).toString(),
            hasMore = items.isNotEmpty(),
        )
    }

    private fun parseAppFeed(envelope: ApiEnvelope): List<FeedItem> {
        val data = envelope.raw?.obj("data") ?: return emptyList()
        return data.listAt("items").mapNotNull { item ->
            val cardGoto = item.optStr("card_goto") ?: item.optStr("goto").orEmpty()
            if (cardGoto.contains("ad", ignoreCase = true)) return@mapNotNull null
            if (item.obj("ad_info") != null) return@mapNotNull null
            if (item.optInt("can_play") != 1) return@mapNotNull null
            if (cardGoto !in setOf("av", "bangumi")) return@mapNotNull null
            val args = item.obj("args")
            val player = item.obj("player_args")
            val aid = player?.optLong("aid") ?: args?.optLong("aid") ?: item.optLong("param")
                ?: return@mapNotNull null
            if (aid <= 0L) return@mapNotNull null
            val title = item.optStr("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val descButton = item.obj("desc_button")
            val ownerName = args?.optStr("up_name")?.takeIf { it.isNotBlank() }
                ?: descButton?.optStr("text")?.takeIf { it.isNotBlank() }
                ?: "未知 UP 主"
            val ownerMid = parseSpaceMid(descButton?.optStr("uri"))
                ?: args?.optLong("up_id")?.takeIf { it > 0L }
            val duration = player?.optLong("duration")?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
                ?: parseDurationSeconds(item.optStr("cover_right_text"))?.toInt()
                ?: 0
            val cover = normalizeMediaUrl(item.optStr("cover") ?: item.optStr("pic"))
            val playText = item.optStr("cover_left_text_1")
            val danmakuText = item.optStr("cover_left_text_2")
            val reason = item.optStr("rcmd_reason")?.trim()
            FeedItem(
                id = aid.toString(),
                occurrenceId = "av:$aid",
                title = title,
                ownerName = ownerName,
                coverRes = 0,
                durationSec = duration.coerceAtLeast(0),
                playCount = parseAppCount(playText),
                danmakuCount = parseAppCount(danmakuText).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                kind = if (cardGoto == "bangumi") FeedKind.Bangumi else FeedKind.Video,
                hasAvatar = false,
                badCover = cover == null,
                bvid = null,
                aid = aid,
                cid = player?.optLong("cid") ?: args?.optLong("cid"),
                coverUrl = cover,
                ownerMid = ownerMid,
                tname = args?.optStr("tname")?.takeIf { it.isNotBlank() },
                followed = reason == "已关注" || reason == "新关注",
            )
        }
    }

    private fun parseSpaceMid(uri: String?): Long? =
        uri?.substringAfterLast('/')?.substringBefore('?')?.toLongOrNull()?.takeIf { it > 0L }

    private fun parseAppCount(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        val multiplier = when {
            text.endsWith("亿") -> 100_000_000.0
            text.endsWith("万") -> 10_000.0
            else -> 1.0
        }
        val number = text.dropLastWhile { !it.isDigit() && it != '.' }
            .ifEmpty { return 0L }
            .toDoubleOrNull() ?: return 0L
        return (number * multiplier).toLong().coerceAtLeast(0L)
    }

    private suspend fun loadPopular(
        role: AccountRole,
        offset: Int,
        limit: Int,
        context: FilterContext,
    ): FeedPage {
        val pageNumber = offset / limit + 1
        val result = api.getEnvelope(
            role = role,
            path = "/x/web-interface/popular",
            query = mapOf(
                "pn" to pageNumber.toString(),
                "ps" to limit.toString(),
            ),
        )
        val envelope = result.requireEnvelope()
        val page = runCatching { BiliContractMappers.parsePopularPage(envelope) }
            .getOrElse {
                throw DomainException(
                    dev.biliglass.data.common.DomainError.ProtocolFailure(
                        message = "内容列表解析失败",
                        diagnosticId = "feed-parse",
                    ),
                )
            }
        return toPage(
            items = page.items,
            offset = offset,
            context = context,
            meta = rawMeta(envelope, "list"),
            pageBased = true,
            limit = limit,
        )
    }

    private fun rawMeta(envelope: ApiEnvelope, listKey: String): Map<String, RawFeedMeta> {
        val data = envelope.raw?.obj("data") ?: return emptyMap()
        val entries = runCatching { data.listAt(listKey) }.getOrDefault(emptyList())
        val result = HashMap<String, RawFeedMeta>()
        entries.forEach { entry ->
            runCatching {
                val tname = entry.optStr("tname")?.takeIf { it.isNotBlank() }
                    ?: entry.obj("args")?.optStr("tname")?.takeIf { it.isNotBlank() }
                val followed = entry.optBool("is_followed") == true ||
                    entry.optBool("is_follow") == true ||
                    entry.optBool("followed") == true
                val meta = RawFeedMeta(tname = tname, followed = followed)
                entry.optStr("bvid")?.takeIf { it.isNotBlank() }?.let { result["bvid:$it"] = meta }
                entry.optLong("aid")?.let { result["id:$it"] = meta }
                entry.optLong("id")?.let { result["id:$it"] = meta }
            }
        }
        return result
    }

    private fun toPage(
        items: List<RcmdItemDto>,
        offset: Int,
        context: FilterContext,
        meta: Map<String, RawFeedMeta>,
        pageBased: Boolean = false,
        limit: Int = 20,
    ): FeedPage {
        val openable = items.filter { it.goto == FeedGoto.Av && !it.bvid.isNullOrBlank() }
        val feedItems = openable.map { item ->
            val rawMeta = item.bvid?.let { meta["bvid:$it"] } ?: meta["id:${item.id}"]
            FeedItem(
                id = item.id.toString(),
                occurrenceId = item.bvid ?: item.id.toString(),
                title = item.title,
                ownerName = item.owner?.name ?: "未知 UP 主",
                coverRes = 0,
                durationSec = (item.durationSeconds ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                playCount = item.stat?.view ?: 0L,
                danmakuCount = (item.stat?.danmaku ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                kind = when (item.goto) {
                    FeedGoto.Live -> FeedKind.Live
                    FeedGoto.Pgc -> FeedKind.Bangumi
                    else -> FeedKind.Video
                },
                hasAvatar = item.owner?.face != null,
                badCover = item.pic == null,
                bvid = item.bvid,
                aid = item.id.takeIf { it > 0L },
                cid = item.cid,
                coverUrl = item.pic,
                avatarUrl = item.owner?.face,
                ownerMid = item.owner?.mid,
                publishedAtSec = item.pubdate,
                likeCount = item.stat?.like,
                followed = rawMeta?.followed ?: false,
                tname = rawMeta?.tname,
            )
        }
        val snapshot = runtime()
        val visible = feedItems.filter { keepContent(it, context, snapshot) }
        val safeLimit = limit.coerceAtLeast(1)
        val nextCursor = if (pageBased) {
            ((offset / safeLimit) + 1) * safeLimit
        } else {
            offset + items.size
        }
        return PageSlice(
            items = visible,
            nextCursor = nextCursor.toString(),
            hasMore = items.isNotEmpty(),
        )
    }

    private fun ApiResult<dev.biliglass.data.network.ApiEnvelope>.requireEnvelope() =
        when (this) {
            is ApiResult.Success -> value
            is ApiResult.Failure -> throw DomainException(error)
        }
}
