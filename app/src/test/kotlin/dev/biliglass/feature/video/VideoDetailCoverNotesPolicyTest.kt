package dev.biliglass.feature.video

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDetailCoverNotesPolicyTest {
    @Test
    fun coverUrlNormalizesOnlyHttpImages() {
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/cover.jpg@100w_100h.webp",
            normalizeVideoDetailImageUrl("//i0.hdslb.com/bfs/archive/cover.jpg@100w_100h.webp"),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/cover.jpg",
            normalizeVideoDetailImageUrl("http://i0.hdslb.com/bfs/archive/cover.jpg"),
        )
        assertNull(normalizeVideoDetailImageUrl(""))
        assertNull(normalizeVideoDetailImageUrl("javascript:alert(1)"))
        assertNull(normalizeVideoDetailImageUrl("data:image/png;base64,AAAA"))
        assertNull(normalizeVideoDetailImageUrl("https:///missing-host.jpg"))
    }

    @Test
    fun coverMimeRequiresRecognizedImageBytes() {
        assertEquals(
            "image/jpeg",
            detectVideoCoverMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())),
        )
        assertEquals(
            "image/png",
            detectVideoCoverMime(
                byteArrayOf(
                    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                ),
            ),
        )
        assertEquals(
            "image/webp",
            detectVideoCoverMime("RIFF1234WEBP".encodeToByteArray()),
        )
        assertNull(detectVideoCoverMime("<html>blocked</html>".encodeToByteArray()))
        assertNull(detectVideoCoverMime("not an image".encodeToByteArray()))
    }

    @Test
    fun coverFilenameSanitizesVideoIdAndUsesDetectedExtension() {
        val name = buildVideoDetailCoverName(
            bvid = "BV1xx/411?c7mD",
            mime = "image/webp",
            nowMillis = 0L,
        )
        assertTrue(name.matches(Regex("BiliGlass_BV1xx411c7mD_\\d{8}_\\d{6}_\\d{3}\\.webp")))
        assertEquals("jpg", videoDetailCoverExtension("image/jpeg"))
        assertEquals("cover", sanitizeVideoCoverStem("   "))
    }

    @Test
    fun notesEntryIsAvailableOnlyForUgcVideos() {
        assertEquals("/x/note/publish/list/archive", VIDEO_DETAIL_NOTE_LIST_PATH)
        assertTrue(canOpenVideoDetailNotes(12345L, isPgc = false))
        assertFalse(canOpenVideoDetailNotes(12345L, isPgc = true))
        assertFalse(canOpenVideoDetailNotes(0L, isPgc = false))
        assertEquals(
            "https://www.bilibili.com/h5/note-app?oid=12345&pagefrom=ugcvideo&is_stein_gate=1",
            buildVideoDetailNoteCreateUrl(12345L, isSteinGate = true),
        )
        assertNull(buildVideoDetailNoteCreateUrl(0L, isSteinGate = false))
        assertEquals("https://www.bilibili.com/read/cv778899", buildVideoDetailNoteReadUrl(778899L))
        assertNull(buildVideoDetailNoteReadUrl(0L))
    }

    @Test
    fun notePageParsesItemsPaginationAndAuthorMetadata() {
        val payload = Json.parseToJsonElement(
            """
            {
              "list": [
                {
                  "cvid": 778899,
                  "summary": "整理了视频中的关键结论",
                  "pubtime": "2026-12-20 10:30",
                  "author": {
                    "mid": 42,
                    "name": "笔记作者",
                    "face": "//i0.hdslb.com/face.jpg"
                  }
                },
                {
                  "cvid": "0",
                  "summary": "ignored"
                }
              ],
              "page": { "total": 25 }
            }
            """.trimIndent(),
        )
        val page = parseVideoNotePage(payload, requestedPage = 2, pageSize = 10)
        assertEquals(1, page.items.size)
        assertEquals(778899L, page.items.single().cvid)
        assertEquals("笔记作者", page.items.single().authorName)
        assertEquals("https://i0.hdslb.com/face.jpg", page.items.single().authorFace)
        assertEquals(25L, page.total)
        assertTrue(page.hasMore)
    }

    @Test
    fun emptyAndMalformedNotePagesStaySafe() {
        val empty = parseVideoNotePage(null, requestedPage = 1)
        assertTrue(empty.items.isEmpty())
        assertEquals(0L, empty.total)
        assertFalse(empty.hasMore)

        val malformed = Json.parseToJsonElement("""{"list":[null,{"summary":"no id"}],"page":{"total":9}}""")
        val page = parseVideoNotePage(malformed, requestedPage = 1, pageSize = 10)
        assertTrue(page.items.isEmpty())
        assertEquals(9L, page.total)
        assertFalse(page.hasMore)
    }

    @Test
    fun notePublishedTimePreservesTextAndFormatsEpochSeconds() {
        assertEquals("2026-12-20 10:30", formatVideoNotePublishedTime("2026-12-20 10:30"))
        assertTrue(
            formatVideoNotePublishedTime("1700000000").matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}")),
        )
        assertEquals("", formatVideoNotePublishedTime(null))
    }
}
