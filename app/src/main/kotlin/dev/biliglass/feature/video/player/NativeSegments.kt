package dev.biliglass.feature.video.player

import dev.biliglass.data.video.Chapter
import dev.biliglass.data.video.ViewPoint

internal data class NativeSegment(val start: Long, val end: Long, val label: String)

/**
 * Chapters exposed by the player: Bilibili view_points(type=2) when present, otherwise explicit
 * chapter metadata. Ranges are clipped to the following chapter and the video duration.
 */
internal fun nativeSegments(points: List<ViewPoint>, chapters: List<Chapter>, duration: Long): List<NativeSegment> {
    if (duration <= 0) return emptyList()
    val candidates = points.filter { (it.type == 0 || it.type == 2) && it.toMs > it.fromMs && it.content.isNotBlank() && it.fromMs in 0 until duration }
        .map { NativeSegment(it.fromMs, it.toMs, it.content.trim()) }
        .ifEmpty {
            chapters.filter { it.startMs in 0 until duration && it.title.isNotBlank() }
                .map { NativeSegment(it.startMs, it.endMs ?: duration, it.title.trim()) }
        }.sortedBy { it.start }.distinctBy { it.start }
    return candidates.mapIndexedNotNull { i, item ->
        val end = minOf(duration, item.end, candidates.getOrNull(i + 1)?.start ?: duration)
        if (end <= item.start) null else item.copy(end = end)
    }
}

/** Chapter marks used for labels, menus and chapter-aware progress taps. */
internal fun playerChapterMarks(
    chapters: List<Chapter>,
    points: List<ViewPoint>,
    duration: Long,
): List<TimelineMark> {
    if (duration > 0L) {
        return nativeSegments(points, chapters, duration).map { TimelineMark(it.start, it.label) }
    }
    return (chapters.map { TimelineMark(it.startMs, it.title.trim()) } +
        points.filter { it.type == 2 }.map { TimelineMark(it.fromMs, it.content.trim()) })
        .filter { mark -> mark.title.isNotEmpty() && mark.position >= 0L }
        .distinctBy { it.position }
        .sortedBy { it.position }
}

internal fun chapterSegmentAt(segments: List<NativeSegment>, fraction: Float, duration: Long): NativeSegment? {
    if (duration <= 0L || segments.isEmpty()) return null
    val target = fraction.coerceIn(0f, 1f)
    return segments.sortedBy { it.end }
        .firstOrNull { (it.end.toFloat() / duration).coerceIn(0f, 1f) >= target }
}
