package dev.biliglass.feature.video

internal const val DETAIL_BRAND_ACCENT_ARGB: Long = 0xFFF43970
internal const val DETAIL_MIN_TOUCH_DP: Int = 48

internal enum class DetailTab {
    Overview,
    Comments,
}

internal data class DetailTabSpec(
    val tab: DetailTab,
    val label: String,
)

internal data class DetailTimeRange(
    val startMs: Long,
    val endMs: Long? = null,
)

internal sealed interface DetailDescriptionToken {
    data class Plain(val text: String) : DetailDescriptionToken
    data class Link(val text: String, val url: String) : DetailDescriptionToken
    data class Mention(val text: String) : DetailDescriptionToken
    data class VideoRef(val text: String, val bvid: String? = null, val aid: Long? = null) : DetailDescriptionToken
    data class TimeCode(val text: String, val timeMs: Long) : DetailDescriptionToken
}

private val DETAIL_URL_PATTERN = Regex(
    "https?://[^\\s]+|(?:www\\.)?b23\\.tv/[A-Za-z0-9]+",
    RegexOption.IGNORE_CASE,
)
private val DETAIL_VIDEO_REF_PATTERN = Regex(
    "BV[0-9A-Za-z]{10}|av\\d{1,19}",
    RegexOption.IGNORE_CASE,
)
private val DETAIL_TIMECODE_PATTERN = Regex("(?<!\\d)(\\d{1,2}:\\d{2}(?::\\d{2})?)(?!\\d)")
private val DETAIL_MENTION_PATTERN = Regex("@[^\\s:：,，。!！?？]{1,24}")

internal fun detailTabSpecs(commentCountLabel: String?): List<DetailTabSpec> {
    val count = commentCountLabel?.trim().orEmpty()
    return listOf(
        DetailTabSpec(DetailTab.Overview, "简介"),
        DetailTabSpec(DetailTab.Comments, if (count.isEmpty()) "评论" else "评论 $count"),
    )
}

internal fun tokenizeDetailDescription(
    text: String,
    maxDurationMs: Long,
): List<DetailDescriptionToken> {
    if (text.isEmpty()) return emptyList()
    val tokens = mutableListOf<DetailDescriptionToken>()
    val plain = StringBuilder()
    fun flushPlain() {
        if (plain.isNotEmpty()) {
            tokens += DetailDescriptionToken.Plain(plain.toString())
            plain.clear()
        }
    }

    var index = 0
    while (index < text.length) {
        val remainder = text.substring(index)
        val url = DETAIL_URL_PATTERN.matchAt(remainder, 0)
            ?.takeIf { it.range.first == 0 }
            ?.value
        if (url != null) {
            flushPlain()
            val normalized = if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                url
            } else {
                "https://$url"
            }
            tokens += DetailDescriptionToken.Link(url, normalized)
            index += url.length
            continue
        }

        val videoRef = DETAIL_VIDEO_REF_PATTERN.matchAt(remainder, 0)
            ?.takeIf { it.range.first == 0 }
            ?.value
        if (videoRef != null) {
            flushPlain()
            tokens += if (videoRef.startsWith("av", ignoreCase = true)) {
                DetailDescriptionToken.VideoRef(videoRef, aid = videoRef.drop(2).toLongOrNull())
            } else {
                DetailDescriptionToken.VideoRef(videoRef, bvid = videoRef)
            }
            index += videoRef.length
            continue
        }

        val timeCode = DETAIL_TIMECODE_PATTERN.matchAt(remainder, 0)
            ?.takeIf { it.range.first == 0 }
            ?.value
        if (timeCode != null) {
            val timeMs = parseDetailTimeCodeMs(timeCode)
            if (timeMs != null && (maxDurationMs <= 0L || timeMs in 0L..maxDurationMs)) {
                flushPlain()
                tokens += DetailDescriptionToken.TimeCode(timeCode, timeMs)
                index += timeCode.length
                continue
            }
        }

        val mention = DETAIL_MENTION_PATTERN.matchAt(remainder, 0)
            ?.takeIf { it.range.first == 0 }
            ?.value
        if (mention != null) {
            flushPlain()
            tokens += DetailDescriptionToken.Mention(mention)
            index += mention.length
            continue
        }

        plain.append(text[index])
        index++
    }
    flushPlain()
    return tokens
}

internal fun parseDetailTimeCodeMs(raw: String): Long? {
    val parts = raw.split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> (parts[0] * 60L + parts[1]) * 1000L
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
        else -> null
    }
}

internal fun activeDetailTimeRangeIndex(
    ranges: List<DetailTimeRange>,
    positionMs: Long,
): Int {
    if (ranges.isEmpty() || positionMs < 0L) return -1
    for (index in ranges.indices) {
        val range = ranges[index]
        val end = range.endMs?.takeIf { it > range.startMs }
            ?: ranges.getOrNull(index + 1)?.startMs
            ?: Long.MAX_VALUE
        if (positionMs >= range.startMs && positionMs < end) return index
    }
    return -1
}

internal fun detailProgressFraction(current: Int, total: Int): Float {
    if (total <= 0) return 0f
    return ((current + 1).toFloat() / total.toFloat()).coerceIn(0f, 1f)
}

internal fun detailRelatedSummary(
    filteredCount: Int,
    filterApplied: Boolean,
): String? = when {
    filteredCount > 0 -> "已过滤 $filteredCount 条"
    filterApplied -> "已按设置过滤"
    else -> null
}

internal fun detailPlaybackTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
