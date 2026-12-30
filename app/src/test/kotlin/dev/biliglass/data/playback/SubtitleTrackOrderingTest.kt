package dev.biliglass.data.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTrackOrderingTest {
    @Test
    fun chineseBeforeOtherLanguagesAndNonAiBeforeAi() {
        val tracks = listOf(
            SubtitleTrack(lan = "en-US", isAi = false),
            SubtitleTrack(lan = "ai-ja", isAi = true),
            SubtitleTrack(lan = "zh-CN", isAi = true),
            SubtitleTrack(lan = "zh-CN", isAi = false),
            SubtitleTrack(lan = "ja-JP", isAi = false),
        )
        val ordered = SubtitleTrackOrdering.order(tracks)
        assertEquals(
            listOf(
                "zh-CN" to false,
                "zh-CN" to true,
                "en-US" to false,
                "ja-JP" to false,
                "ai-ja" to true,
            ),
            ordered.map { it.lan to it.isAi },
        )
    }

    @Test
    fun subtitleUrlValidatorRejectsPoisonedAiSubtitleFromAnotherVideo() {
        val realUrl =
            "https://aisubtitle.hdslb.com/bfs/ai_subtitle/prod/11633353451637537168678902dd45ada812acf7aad7b8572c6d3ce017?auth_key=abc"
        val poisonedUrl =
            "https://aisubtitle.hdslb.com/bfs/ai_subtitle/prod/113382992642983264984989589a0ea662ab6503305046c58341e7854d?auth_key=abc"
        val translatedAiUrl =
            "https://aisubtitle.hdslb.com/bfs/ai_subtitle/prod/1d3fa9bfc5fce09f0e86bd2d56b5141c?auth_key=abc"
        val humanSubtitleUrl =
            "https://i0.hdslb.com/bfs/subtitle/abcdef1234567890.json"

        assertTrue(SubtitleUrlValidator.matchesVideo(realUrl, aid = 116333534516375L, cid = 37168678902L))
        assertTrue(SubtitleUrlValidator.matchesVideo(realUrl, aid = null, cid = 37168678902L))
        assertFalse(SubtitleUrlValidator.matchesVideo(poisonedUrl, aid = 116333534516375L, cid = 37168678902L))
        assertFalse(SubtitleUrlValidator.matchesVideo(poisonedUrl, aid = null, cid = 37168678902L))
        assertTrue(SubtitleUrlValidator.matchesVideo(translatedAiUrl, aid = 116333534516375L, cid = 37168678902L))
        assertTrue(SubtitleUrlValidator.matchesVideo(humanSubtitleUrl, aid = 116333534516375L, cid = 37168678902L))
        assertFalse(SubtitleUrlValidator.matchesVideo(null, aid = 116333534516375L, cid = 37168678902L))
        assertFalse(SubtitleUrlValidator.matchesVideo("   ", aid = 116333534516375L, cid = 37168678902L))
    }
}
