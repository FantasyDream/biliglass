package dev.biliglass.feature.video

import dev.biliglass.data.video.CollectionEpisode

internal fun CollectionEpisode.sameVideo(currentBvid: String?, currentAid: Long?): Boolean =
    (!bvid.isNullOrBlank() && bvid == currentBvid) || (aid != null && aid > 0 && aid == currentAid)

internal fun CollectionEpisode.isPlaying(
    currentBvid: String?, currentAid: Long?, currentCid: Long?, currentPage: Int,
): Boolean {
    if (cid != null && cid > 0 && currentCid != null && currentCid > 0) return cid == currentCid
    return sameVideo(currentBvid, currentAid) && page == currentPage
}

internal fun List<CollectionEpisode>.visibleEpisodes(
    currentIndex: Int, reversed: Boolean, expanded: Boolean,
): List<CollectionEpisode> {
    val ordered = if (reversed) asReversed() else this
    if (expanded || size <= 12) return ordered
    val selected = if (reversed && currentIndex >= 0) lastIndex - currentIndex else currentIndex
    val start = (selected - 5).coerceIn(0, size - 12)
    return ordered.subList(start, start + 12)
}
