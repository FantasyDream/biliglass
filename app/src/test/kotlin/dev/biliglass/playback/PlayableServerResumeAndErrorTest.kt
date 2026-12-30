package dev.biliglass.playback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayableServerResumeAndErrorTest {
    private fun obj(raw: String): JsonObject = Json.parseToJsonElement(raw) as JsonObject

    private val progressiveDash =
        """"dash":{"duration":60,"video":[{"id":80,"baseUrl":"https://cdn.example/v.m4s","backupUrl":[],"bandwidth":1000,"codecid":7,"codecs":"avc1.640028","mimeType":"video/mp4","width":1920,"height":1080}],
           "audio":[{"id":30280,"baseUrl":"https://cdn.example/a.m4s","bandwidth":1000,"codecid":2,"codecs":"mp4a.40.2","mimeType":"audio/mp4"}]}""".trimIndent()

    @Test
    fun ugcLastPlayTimeIsParsedForResume() {
        val outcome = PlayableNormalizer.fromData(
            data = obj("""{"last_play_time":42000,$progressiveDash}"""),
            contentId = "BV1Resume",
            cid = 1L,
        )
        assertTrue(outcome is PlayableOutcome.Success)
        assertEquals(42_000L, (outcome as PlayableOutcome.Success).playable.lastPlayTimeMs)
    }

    @Test
    fun pgcWatchProgressIsParsedFromWrapper() {
        val outcome = PlayableNormalizer.fromData(
            data = obj("""{"result":{"watch_progress":{"current_watch_progress":61000},"video_info":{$progressiveDash}}}"""),
            contentId = "ep:1002",
            cid = 2002L,
        )
        assertTrue(outcome is PlayableOutcome.Success)
        assertEquals(61_000L, (outcome as PlayableOutcome.Success).playable.lastPlayTimeMs)
    }

    @Test
    fun drmAndNotPlayableReasonSurfaceAsPermissionErrors() {
        val drm = PlayableNormalizer.fromData(
            data = obj("""{"arc":{"is_drm":true}}"""),
            contentId = "ep:2001",
            cid = 3001L,
        )
        assertTrue(drm is PlayableOutcome.Failure)
        assertTrue((drm as PlayableOutcome.Failure).error is MediaError.Permission)
        assertEquals("drm-protected", drm.error.diagnosticId)

        val unavailable = PlayableNormalizer.fromData(
            data = obj("""{"not_playable_reason":{"code":87008,"message":"需要大会员"}}"""),
            contentId = "ep:2002",
            cid = 3002L,
        )
        assertTrue(unavailable is PlayableOutcome.Failure)
        assertEquals("需要大会员", (unavailable as PlayableOutcome.Failure).error.message)
    }
}
