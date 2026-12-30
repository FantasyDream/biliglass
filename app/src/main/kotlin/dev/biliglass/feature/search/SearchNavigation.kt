package dev.biliglass.feature.search

import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedKind
import dev.biliglass.data.search.SearchCardDto
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.navigation.BangumiDetail
import dev.biliglass.navigation.ArticleDetail
import dev.biliglass.navigation.Destination
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.Navigator
import dev.biliglass.navigation.VideoDetail

private val ExactAv = Regex("^av(\\d+)$", RegexOption.IGNORE_CASE)
private val ExactBv = Regex("^bv1[0-9a-zA-Z]{9}$", RegexOption.IGNORE_CASE)
private val ExactCv = Regex("^cv(?:id)?(\\d+)$", RegexOption.IGNORE_CASE)

/** Exact IDs open the concrete detail, matching PiliPlus `jump2Video` / `jump2Article`. */
internal fun exactSearchDestination(keyword: String, type: SearchContentType): Destination? {
    val trimmed = keyword.trim()
    if (trimmed.isEmpty()) return null
    return when (type) {
        SearchContentType.All, SearchContentType.Video -> {
            val av = ExactAv.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()
            val bv = ExactBv.matchEntire(trimmed)
            when {
                av != null && av > 0L -> VideoDetail(aid = av)
                bv != null -> VideoDetail(bvid = "BV" + trimmed.substring(2))
                else -> null
            }
        }
        SearchContentType.Article -> {
            val cvid = ExactCv.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()
            cvid?.takeIf { it > 0L }?.let(::ArticleDetail)
        }
        else -> null
    }
}

internal fun routeSearchCard(navigator: Navigator, card: SearchCardDto) {
    when (card.type) {
        SearchContentType.All, SearchContentType.Video -> {
            val bvid = card.bvid?.takeIf { it.isNotBlank() }
            val aid = card.aid?.takeIf { it > 0L }
            if (bvid != null || aid != null) {
                navigator.navigate(VideoDetail(bvid = bvid, aid = aid, cid = card.cid))
            }
        }
        SearchContentType.Bangumi, SearchContentType.Cinema -> {
            val epId = card.epId?.takeIf { it > 0L }
            val seasonId = card.seasonId?.takeIf { it > 0L }
            if (epId != null || seasonId != null) {
                navigator.navigate(BangumiDetail(epId = epId, seasonId = seasonId))
            }
        }
        SearchContentType.Live -> {
            val roomId = card.roomId
            if (roomId != null && roomId > 0L) {
                navigator.navigate(LiveRoom(roomId))
            } else {
                card.ownerMid?.takeIf { it > 0L }?.let { navigator.navigate(MemberSpace(it)) }
            }
        }
        SearchContentType.User -> card.ownerMid?.takeIf { it > 0L }?.let { navigator.navigate(MemberSpace(it)) }
        SearchContentType.Article -> card.cvid?.takeIf { it > 0L }?.let { navigator.navigate(ArticleDetail(it)) }
    }
}

internal fun routeFeedItem(navigator: Navigator, item: FeedItem) {
    item.cvid?.takeIf { it > 0L }?.let { cvid ->
        navigator.navigate(ArticleDetail(cvid))
        return
    }
    if (item.isUserResult) {
        item.ownerMid?.takeIf { it > 0L }?.let { navigator.navigate(MemberSpace(it)) }
        return
    }
    when (item.kind) {
        FeedKind.Video -> {
            val bvid = item.bvid?.takeIf { it.isNotBlank() }
            val aid = item.aid?.takeIf { it > 0L }
            if (bvid != null || aid != null) {
                navigator.navigate(VideoDetail(bvid = bvid, aid = aid, cid = item.cid))
            }
        }
        FeedKind.Bangumi -> {
            val epId = item.epId?.takeIf { it > 0L }
            val seasonId = (item.seasonId ?: item.aid)?.takeIf { it > 0L }
            if (epId != null || seasonId != null) {
                navigator.navigate(BangumiDetail(epId = epId, seasonId = seasonId))
            }
        }
        FeedKind.Live -> {
            val roomId = item.roomId
            if (roomId != null && roomId > 0L) {
                navigator.navigate(LiveRoom(roomId))
            } else {
                item.ownerMid?.takeIf { it > 0L }?.let { navigator.navigate(MemberSpace(it)) }
            }
        }
    }
}

private val GenericOwnerNames = setOf(
    "未知 UP 主",
    "未知UP主",
    "未知主播",
    "UP 主",
    "用户",
    "专栏",
    "番剧",
    "影视",
)

internal fun FeedItem.canPersistNotInterested(): Boolean =
    !bvid.isNullOrBlank() ||
        (aid ?: 0L) > 0L ||
        (cvid ?: 0L) > 0L ||
        (roomId ?: 0L) > 0L ||
        (seasonId ?: 0L) > 0L

internal fun FeedItem.canPersistBlockOwner(): Boolean {
    if (ownerMid != null && ownerMid > 0L) return true
    if (isUserResult) return false
    if (cvid != null || kind == FeedKind.Bangumi) return false
    val name = ownerName.trim()
    return name.isNotEmpty() && name !in GenericOwnerNames
}
