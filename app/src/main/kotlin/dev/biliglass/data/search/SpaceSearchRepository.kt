package dev.biliglass.data.search

import dev.biliglass.data.contract.ContractParseException
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.contract.normalizeMediaUrl
import dev.biliglass.data.contract.parseDurationSeconds
import dev.biliglass.data.contract.stripSearchHighlight
import dev.biliglass.data.discovery.asObjectOrNull
import dev.biliglass.data.discovery.listAt
import dev.biliglass.data.discovery.obj
import dev.biliglass.data.discovery.optInt
import dev.biliglass.data.discovery.optLong
import dev.biliglass.data.discovery.optStr
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole

/**
 * Searches uploads inside one member space. The public web endpoint works anonymously;
 * when risk control requires WBI signing we retry once with the signed variant.
 */
class SpaceSearchRepository(
    private val api: ApiClient,
    private val wbiSigner: WbiSigner? = null,
) {
    suspend fun search(
        mid: Long,
        keyword: String = "",
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SearchCardPage> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val trimmed = keyword.trim()
        val params = linkedMapOf(
            "mid" to mid.toString(),
            "keyword" to trimmed,
            "pn" to safePage.toString(),
            "ps" to safeSize.toString(),
            "order" to "pubdate",
            "platform" to "web",
            "web_location" to "333.1387",
        )
        val first = api.getEnvelope(
            role = role,
            path = "/x/space/arc/search",
            query = params,
            queryKey = "space-search:$mid:$safePage:$trimmed",
        ).mapContract { envelope -> parseSpaceCards(envelope, page = safePage, pageSize = safeSize) }
        if (first is ApiResult.Success) return first
        val signer = wbiSigner ?: return first
        val signed = signer.signOrOriginal(params)
        val retried = api.getEnvelope(
            role = role,
            path = "/x/space/wbi/arc/search",
            query = signed,
            queryKey = "space-search-wbi:$mid:$safePage:$trimmed",
        ).mapContract { envelope -> parseSpaceCards(envelope, page = safePage, pageSize = safeSize) }
        return if (retried is ApiResult.Success) retried else first
    }
}

internal fun parseSpaceCards(
    envelope: dev.biliglass.data.network.ApiEnvelope,
    page: Int,
    pageSize: Int,
): SearchCardPage {
    val data = envelope.data.asObjectOrNull()
        ?: throw ContractParseException("缺少对象字段: data")
    val list = data.obj("list") ?: throw ContractParseException("缺少对象字段: list")
    val rawItems = list.listAt("vlist")
    val cards = rawItems.mapNotNull { item -> parseSpaceCard(item) }
        .distinctBy { it.id }
    val pageInfo = data.obj("page")
    val total = pageInfo?.optInt("count")?.takeIf { it >= 0 } ?: cards.size
    val hasMore = page * pageSize < total
    return SearchCardPage(
        page = page,
        numPages = if (total <= 0) page else ((total + pageSize - 1) / pageSize).coerceAtLeast(page),
        numResults = total,
        items = cards,
        hasMore = hasMore,
    )
}

private fun parseSpaceCard(json: kotlinx.serialization.json.JsonObject): SearchCardDto? {
    val aid = json.optLong("aid") ?: json.optLong("id") ?: return null
    val bvid = json.optStr("bvid")?.takeIf { it.isNotBlank() }
    val title = json.optStr("title")?.let(::stripSearchHighlight)?.takeIf { it.isNotBlank() }
        ?: return null
    val cover = normalizeMediaUrl(json.optStr("pic") ?: json.optStr("cover"))
    val duration = (json.optLong("duration") ?: parseDurationSeconds(json.optStr("length")))
        ?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
    return SearchCardDto(
        type = SearchContentType.Video,
        id = bvid ?: aid.toString(),
        title = title,
        coverUrl = cover,
        ownerName = json.optStr("author")?.takeIf { it.isNotBlank() } ?: "UP 主",
        ownerMid = json.optLong("mid"),
        durationSec = duration,
        playCount = json.optLong("play") ?: 0L,
        danmakuCount = (json.optLong("video_review") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        pubdateSec = json.optLong("created") ?: json.optLong("pubdate"),
        bvid = bvid,
        aid = aid.takeIf { it > 0L },
        subtitle = json.optStr("description")?.takeIf { it.isNotBlank() },
        badge = "投稿",
    )
}
