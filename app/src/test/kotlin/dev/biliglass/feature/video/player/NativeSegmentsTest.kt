package dev.biliglass.feature.video.player

import dev.biliglass.data.video.Chapter
import dev.biliglass.data.video.ViewPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class NativeSegmentsTest {
    @Test fun nativeRangesWinAndClampToNextPointAndDuration() {
        val ranges = nativeSegments(
            listOf(
                ViewPoint(20_000, 90_000, " 二 ", 2),
                ViewPoint(0, 25_000, "一", 2),
                ViewPoint(5_000, 12_000, "标记", 1),
                ViewPoint(20_000, 30_000, "重复", 2),
            ),
            listOf(Chapter(0, null, "章节")), 60_000,
        )
        assertEquals(listOf(NativeSegment(0, 20_000, "一"), NativeSegment(20_000, 60_000, "二")), ranges)
    }

    @Test fun chapterFallbackPreservesGaps() {
        assertEquals(listOf(NativeSegment(1000, 4000, "第一节"), NativeSegment(7000, 9000, "第二节")),
            nativeSegments(emptyList(), listOf(Chapter(1000, 4000, "第一节"), Chapter(7000, null, "第二节")), 9000))
    }

    @Test fun noInventedSegments() {
        assertEquals(emptyList<NativeSegment>(), nativeSegments(listOf(ViewPoint(0, 123, "标记", 1)), emptyList(), 3000))
    }

    @Test fun chapterMarksMergeNativeTypeTwoAndFilterNonChapterPoints() {
        val marks = playerChapterMarks(
            chapters = listOf(
                Chapter(5_000, null, " 显式章节 "),
                Chapter(60_000, null, "越界章节"),
            ),
            points = listOf(
                ViewPoint(5_000, 10_000, "重复原生章节", 2),
                ViewPoint(10_000, 15_000, "高能标记", 1),
                ViewPoint(20_000, 30_000, " 原生章节 ", 2),
            ),
            duration = 50_000,
        )
        assertEquals(
            listOf(TimelineMark(5_000, "重复原生章节"), TimelineMark(20_000, "原生章节")),
            marks,
        )
    }

    @Test fun chapterMarksRemainAvailableBeforeDurationIsKnown() {
        val marks = playerChapterMarks(
            chapters = emptyList(),
            points = listOf(ViewPoint(12_000, 18_000, "原生章节", 2)),
            duration = 0,
        )
        assertEquals(listOf(TimelineMark(12_000, "原生章节")), marks)
    }

    @Test fun segmentBarTapFractionMapsToChapterStartLikePiliPlus() {
        val segments = listOf(
            NativeSegment(0, 48_000, "目录"),
            NativeSegment(48_000, 228_000, "开机"),
            NativeSegment(228_000, 400_000, "屏幕"),
        )
        assertEquals(0L, chapterSegmentAt(segments, 0f, 400_000)?.start)
        assertEquals(0L, chapterSegmentAt(segments, 48_000f / 400_000f, 400_000)?.start)
        assertEquals(48_000L, chapterSegmentAt(segments, .2f, 400_000)?.start)
        assertEquals(228_000L, chapterSegmentAt(segments, .6f, 400_000)?.start)
        assertEquals(228_000L, chapterSegmentAt(segments, 1.2f, 400_000)?.start)
        assertEquals(null, chapterSegmentAt(emptyList(), .5f, 400_000))
        assertEquals(null, chapterSegmentAt(segments, .5f, 0L))
    }
}
