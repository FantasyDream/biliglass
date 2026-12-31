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

internal const val EPISODE_PREVIEW_COUNT = 3

/** Positions in display order, keeping the playing episode between its neighbours when possible. */
internal fun episodePreview(size: Int, playingPosition: Int): IntRange {
    val count = minOf(size, EPISODE_PREVIEW_COUNT)
    val start = (playingPosition - count / 2).coerceIn(0, size - count)
    return start until start + count
}
