package dev.biliglass.data.discovery

import dev.biliglass.data.feed.FeedItem
import kotlinx.serialization.Serializable

enum class FilterContext {
    Recommend,
    Related,
    Hot,
    Rank,
    Category,
    Pgc,
}

/** Persisted content filter settings. Thresholds of zero and empty word lists are disabled. */
@Serializable
data class DiscoveryFilter(
    val enabled: Boolean = true,
    val minDurationSec: Int = 0,
    val minPlayCount: Long = 0,
    val minLikeRatioPercent: Int = 0,
    val banWords: List<String> = emptyList(),
    val banRegex: String = "",
    val exemptFollowed: Boolean = true,
    val applyToRelated: Boolean = false,
) {
    fun sanitized(): DiscoveryFilter = copy(
        minDurationSec = minDurationSec.coerceIn(0, 24 * 3600),
        minPlayCount = minPlayCount.coerceAtLeast(0),
        minLikeRatioPercent = minLikeRatioPercent.coerceIn(0, 100),
        banWords = banWords.map(String::trim).filter(String::isNotEmpty).distinct().take(200),
        banRegex = banRegex.trim().take(500),
    )

    val regexValid: Boolean
        get() = banRegex.isBlank() || runCatching { Regex(banRegex) }.isSuccess

    val compiledRegex: Regex?
        get() = banRegex.takeIf(String::isNotBlank)?.let { pattern ->
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
        }

    val activeWordFilter: Boolean
        get() = banWords.isNotEmpty() || banRegex.isNotBlank()
}

@Serializable
data class NegativeFeedbackState(
    val hiddenBvids: Set<String> = emptySet(),
    val hiddenAids: Set<Long> = emptySet(),
    val hiddenCvids: Set<Long> = emptySet(),
    val hiddenRoomIds: Set<Long> = emptySet(),
    val hiddenSeasonIds: Set<Long> = emptySet(),
    val blockedOwnerMids: Set<Long> = emptySet(),
    val blockedOwnerNames: Set<String> = emptySet(),
) {
    fun sanitized(): NegativeFeedbackState = copy(
        hiddenBvids = hiddenBvids.map(String::trim).filter(String::isNotEmpty).toSet(),
        blockedOwnerNames = blockedOwnerNames.map(String::trim).filter(String::isNotEmpty).toSet(),
    )

    val isEmpty: Boolean
        get() = hiddenBvids.isEmpty() && hiddenAids.isEmpty() &&
            hiddenCvids.isEmpty() && hiddenRoomIds.isEmpty() && hiddenSeasonIds.isEmpty() &&
            blockedOwnerMids.isEmpty() && blockedOwnerNames.isEmpty()
}

data class DiscoveryRuntimeSnapshot(
    val filter: DiscoveryFilter = DiscoveryFilter(),
    val feedback: NegativeFeedbackState = NegativeFeedbackState(),
)

/** Shared in-process view of persisted filters so remote feed sources can filter before mapping. */
object DiscoveryRuntime {
    @Volatile
    private var current = DiscoveryRuntimeSnapshot()

    fun snapshot(): DiscoveryRuntimeSnapshot = current

    fun filter(): DiscoveryFilter = current.filter

    fun feedback(): NegativeFeedbackState = current.feedback

    @Synchronized
    fun updateFilter(filter: DiscoveryFilter) {
        current = current.copy(filter = filter.sanitized())
    }

    @Synchronized
    fun updateFeedback(feedback: NegativeFeedbackState) {
        current = current.copy(feedback = feedback.sanitized())
    }

    @Synchronized
    fun reset() {
        current = DiscoveryRuntimeSnapshot()
    }
}

fun keepContent(
    item: FeedItem,
    context: FilterContext,
    snapshot: DiscoveryRuntimeSnapshot = DiscoveryRuntime.snapshot(),
): Boolean {
    val feedback = snapshot.feedback
    if (!item.isVisibleUnder(feedback)) return false

    val filter = snapshot.filter
    val applyContentFilter = filter.enabled &&
        (context != FilterContext.Related || filter.applyToRelated)
    if (!applyContentFilter) return true
    if (context == FilterContext.Recommend && item.followed && filter.exemptFollowed) return true

    // PiliPlus scopes the minimum-duration rule to feed and related recommendations; hot,
    // rank and partition lists only apply play/like/word filters.
    val applyDuration = context == FilterContext.Recommend || context == FilterContext.Related
    if (
        applyDuration && filter.minDurationSec > 0 && item.durationSec > 0 &&
        item.durationSec < filter.minDurationSec
    ) {
        return false
    }
    if (filter.minPlayCount > 0 && item.playCount >= 0 && item.playCount < filter.minPlayCount) {
        return false
    }
    val like = item.likeCount
    if (
        filter.minLikeRatioPercent > 0 && like != null && like >= 0 && item.playCount > 0 &&
        like * 100L < filter.minLikeRatioPercent.toLong() * item.playCount
    ) {
        return false
    }
    return !matchesBanWords(item, filter)
}

fun keepPgc(
    item: PgcItem,
    snapshot: DiscoveryRuntimeSnapshot = DiscoveryRuntime.snapshot(),
): Boolean {
    if (item.seasonId > 0L && item.seasonId in snapshot.feedback.hiddenSeasonIds) return false
    val filter = snapshot.filter
    if (!filter.enabled) return true
    val text = buildString {
        append(item.title)
        item.subtitle?.let { append('\n').append(it) }
        item.indexShow?.let { append('\n').append(it) }
    }
    if (filter.banWords.any { text.contains(it, ignoreCase = true) }) return false
    if (filter.compiledRegex?.containsMatchIn(text) == true) return false
    return true
}

fun filterRelated(items: List<FeedItem>, snapshot: DiscoveryRuntimeSnapshot = DiscoveryRuntime.snapshot()): List<FeedItem> =
    items.filter { keepContent(it, FilterContext.Related, snapshot) }

private fun FeedItem.isVisibleUnder(feedback: NegativeFeedbackState): Boolean {
    val videoId = bvid
    if (videoId != null && videoId.isNotBlank() && videoId in feedback.hiddenBvids) return false
    if (aid != null && aid in feedback.hiddenAids) return false
    if (cvid != null && cvid in feedback.hiddenCvids) return false
    if (roomId != null && roomId in feedback.hiddenRoomIds) return false
    if (seasonId != null && seasonId in feedback.hiddenSeasonIds) return false
    if (ownerMid != null && ownerMid in feedback.blockedOwnerMids) return false
    val normalizedOwner = ownerName.trim()
    if (
        normalizedOwner.isNotEmpty() &&
        feedback.blockedOwnerNames.any { it.equals(normalizedOwner, ignoreCase = true) }
    ) {
        return false
    }
    return true
}

private fun matchesBanWords(item: FeedItem, filter: DiscoveryFilter): Boolean {
    if (!filter.activeWordFilter) return false
    val text = buildString {
        append(item.title)
        append('\n').append(item.ownerName)
        item.tname?.let { append('\n').append(it) }
    }
    if (filter.banWords.any { text.contains(it, ignoreCase = true) }) return true
    return filter.compiledRegex?.containsMatchIn(text) == true
}
