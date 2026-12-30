package dev.biliglass.playback

import dev.biliglass.playback.media3.PlaybackSourcePlanner
import dev.biliglass.playback.media3.SourcePlan
import dev.biliglass.playback.media3.TransportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourcePlanTest {
    private fun track(
        kind: TrackKind,
        url: String,
        codec: MediaCodec = if (kind == TrackKind.Video) MediaCodec.Avc else MediaCodec.Aac,
        mime: String = if (kind == TrackKind.Video) "video/mp4" else "audio/mp4",
        qualityId: Int = if (kind == TrackKind.Video) 80 else 30_280,
        muxedAudio: Boolean = false,
        segmentBase: SegmentBaseRange? = null,
    ): MediaTrack = MediaTrack(
        kind = kind,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mime,
        urls = listOf(url),
        qualityId = qualityId,
        muxedAudio = muxedAudio,
        segmentBase = segmentBase,
    )

    private fun playable(
        sourceKind: MediaSourceKind,
        tracks: List<MediaTrack>,
        manifestUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        startOffsetMs: Long = 0L,
    ): Playable = Playable(
        contentId = "BV1SourcePlan",
        cid = 42L,
        sourceKind = sourceKind,
        tracks = tracks,
        headers = headers,
        manifestUrl = manifestUrl,
        timeBase = MediaTimeBase(
            durationMs = 60_000L,
            startOffsetMs = startOffsetMs,
        ),
    )

    @Test
    fun dashPlansGeneratedMpdWithSegmentBaseAndEscapedBaseUrls() {
        val video = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/video.m4s?sign=REDACTED&token=REDACTED",
            codec = MediaCodec.Avc,
            segmentBase = SegmentBaseRange(
                initialization = ByteRange(0L, 814L),
                index = ByteRange(815L, 1200L),
            ),
        )
        val audio = track(
            kind = TrackKind.Audio,
            url = "https://cdn.example.invalid/audio.m4s?sign=REDACTED",
            mime = "audio/mp4",
        )
        val plan = PlaybackSourcePlanner.plan(
            playable(
                MediaSourceKind.Dash,
                listOf(video, audio),
                headers = mapOf("Referer" to "https://www.bilibili.com"),
                startOffsetMs = 5_000L,
            ),
            video,
            audio,
        )
        assertTrue(plan is SourcePlan.GeneratedDash)
        plan as SourcePlan.GeneratedDash
        assertTrue(plan.manifestXml.contains("mediaPresentationDuration=\"PT60.000S\""))
        assertTrue(plan.manifestXml.contains("contentType=\"video\""))
        assertTrue(plan.manifestXml.contains("contentType=\"audio\""))
        assertTrue(plan.manifestXml.contains("AdaptationSet id=\"1\""))
        assertTrue(plan.manifestXml.contains("AdaptationSet id=\"2\""))
        assertTrue(plan.manifestXml.contains("indexRange=\"815-1200\""))
        assertTrue(plan.manifestXml.contains("Initialization range=\"0-814\""))
        assertTrue(plan.manifestXml.contains("video.m4s?sign=REDACTED&amp;token=REDACTED"))
        assertTrue(plan.manifestXml.contains("codecs=\"avc1.640028\""))
        assertEquals(5_000L, plan.startOffsetMs)
        assertEquals(60_000L, plan.expectedDurationMs)
        assertEquals("https://www.bilibili.com", plan.headers["Referer"])
    }

    @Test
    fun progressiveMuxedDurlPlansSingleProgressiveSource() {
        val video = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/video.mp4?sign=REDACTED",
            muxedAudio = true,
        )
        val plan = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Progressive, listOf(video)),
            video,
            null,
        )
        assertTrue(plan is SourcePlan.Single)
        plan as SourcePlan.Single
        assertEquals(TransportKind.Progressive, plan.transport)
        assertEquals("video/mp4", plan.unit.mimeType)
        assertTrue(plan.unit.url.contains("video.mp4"))
    }

    @Test
    fun generatedDashKeepsOrderedFailoverForSelectedTrackPrimaries() {
        val primary = "https://cdn.example.invalid/video.m4s?sign=REDACTED"
        val backup = "https://backup.example.invalid/video.m4s?sign=REDACTED"
        val video = track(TrackKind.Video, primary, segmentBase = SegmentBaseRange(
            initialization = ByteRange(0L, 100L),
            index = ByteRange(101L, 200L),
        )).copy(urls = listOf(primary, backup, primary))
        val audio = track(TrackKind.Audio, "https://cdn.example.invalid/audio.m4s")
        val plan = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Dash, listOf(video, audio)),
            video,
            audio,
        ) as SourcePlan.GeneratedDash

        assertEquals(listOf(primary, backup), plan.failoverUrls[primary])
        assertFalse(plan.manifestXml.contains(backup))
    }

    @Test
    fun localDualTrackAndSeparateAudioPlanMergedSources() {
        val video = track(
            kind = TrackKind.Video,
            url = "file:///data/user/0/dev.biliglass/files/video.mp4",
        )
        val audio = track(
            kind = TrackKind.Audio,
            url = "file:///data/user/0/dev.biliglass/files/audio.m4a",
        )
        val plan = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.LocalFile, listOf(video, audio)),
            video,
            audio,
        )
        assertTrue(plan is SourcePlan.Merged)
        plan as SourcePlan.Merged
        assertEquals(TransportKind.LocalFile, plan.transport)
        assertEquals("video/mp4", plan.video!!.mimeType)
        assertEquals("audio/mp4", plan.audio!!.mimeType)
    }

    @Test
    fun hlsFlvAndManifestPlansKeepTheirTransport() {
        val hlsTrack = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/index.m3u8",
            mime = "application/x-mpegURL",
            muxedAudio = true,
        )
        val hls = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Hls, listOf(hlsTrack)),
            hlsTrack,
            null,
        )
        assertTrue(hls is SourcePlan.Single)
        assertEquals(TransportKind.Hls, (hls as SourcePlan.Single).transport)
        assertEquals("application/x-mpegURL", hls.unit.mimeType)

        val flvTrack = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/live.flv",
            mime = "video/x-flv",
            muxedAudio = true,
        )
        val flv = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.LiveFlv, listOf(flvTrack)),
            flvTrack,
            null,
        )
        assertTrue(flv is SourcePlan.Single)
        assertEquals(TransportKind.LiveFlv, (flv as SourcePlan.Single).transport)
        assertEquals("video/x-flv", flv.unit.mimeType)

        val manifest = PlaybackSourcePlanner.plan(
            playable(
                MediaSourceKind.Dash,
                listOf(hlsTrack),
                manifestUrl = "asset:///playback/dash/manifest.mpd",
            ),
            hlsTrack,
            null,
        )
        assertTrue(manifest is SourcePlan.Manifest)
        manifest as SourcePlan.Manifest
        assertEquals(TransportKind.DashManifest, manifest.transport)
        assertEquals("asset:///playback/dash/manifest.mpd", manifest.url)
    }

    @Test
    fun plannerRejectsMissingUrlUnsupportedSchemeAndInvalidRange() {
        val badScheme = track(
            kind = TrackKind.Video,
            url = "rtmp://cdn.example.invalid/live",
            muxedAudio = true,
        )
        val schemePlan = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Progressive, listOf(badScheme)),
            badScheme,
            null,
        )
        assertTrue(schemePlan is SourcePlan.Failure)
        assertEquals(
            "unsupported-scheme",
            (schemePlan as SourcePlan.Failure).error.diagnosticId,
        )

        val invalidRange = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/bad.m4s",
            muxedAudio = true,
            segmentBase = SegmentBaseRange(initialization = ByteRange.INVALID),
        )
        val rangePlan = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Dash, listOf(invalidRange)),
            invalidRange,
            null,
        )
        assertTrue(rangePlan is SourcePlan.Failure)
        assertEquals("invalid-range", (rangePlan as SourcePlan.Failure).error.diagnosticId)

        val empty = PlaybackSourcePlanner.plan(
            playable(MediaSourceKind.Progressive, emptyList()),
            null,
            null,
        )
        assertTrue(empty is SourcePlan.Failure)
        assertFalse((empty as SourcePlan.Failure).error.retryable)
    }

    @Test
    fun cacheKeyDistinguishesVideosWithSameQualityAndCodec() {
        val videoA = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/videoA.mp4?e=111&token=aaa",
            codec = MediaCodec.Avc,
            qualityId = 64,
            muxedAudio = true,
        )
        val videoB = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/videoB.mp4?e=222&token=bbb",
            codec = MediaCodec.Avc,
            qualityId = 64,
            muxedAudio = true,
        )
        val videoARefreshed = videoA.copy(
            urls = listOf("https://cdn.example.invalid/videoA.mp4?e=999&token=zzz"),
        )
        val playableA = playable(MediaSourceKind.Progressive, listOf(videoA)).copy(contentId = "BV1AAA", cid = 1001L)
        val playableB = playable(MediaSourceKind.Progressive, listOf(videoB)).copy(contentId = "BV1BBB", cid = 2002L)
        val playableARefreshed = playableA.copy(tracks = listOf(videoARefreshed))

        val planA = PlaybackSourcePlanner.plan(playableA, videoA, null) as SourcePlan.Single
        val planB = PlaybackSourcePlanner.plan(playableB, videoB, null) as SourcePlan.Single
        val planARefreshed = PlaybackSourcePlanner.plan(playableARefreshed, videoARefreshed, null) as SourcePlan.Single

        assertEquals(videoA.stableId, videoB.stableId)
        assertTrue(planA.unit.cacheKey != planB.unit.cacheKey)
        assertTrue(planA.unit.cacheKey.contains("BV1AAA:1001"))
        assertTrue(planB.unit.cacheKey.contains("BV1BBB:2002"))
        assertEquals(planA.unit.cacheKey, planARefreshed.unit.cacheKey)
    }

    @Test
    fun generatedDashMediaIdIncludesContentAndCid() {
        val video = track(
            kind = TrackKind.Video,
            url = "https://cdn.example.invalid/a.m4s",
            segmentBase = SegmentBaseRange(ByteRange(0L, 10L), ByteRange(11L, 20L)),
        )
        val playableA = playable(MediaSourceKind.Dash, listOf(video)).copy(contentId = "BV1One", cid = 10L)
        val playableB = playable(MediaSourceKind.Dash, listOf(video)).copy(contentId = "BV1Two", cid = 20L)
        val planA = PlaybackSourcePlanner.plan(playableA, video, null) as SourcePlan.GeneratedDash
        val planB = PlaybackSourcePlanner.plan(playableB, video, null) as SourcePlan.GeneratedDash

        assertTrue(planA.mediaId != planB.mediaId)
        assertTrue(planA.mediaId.contains("BV1One:10"))
        assertTrue(planB.mediaId.contains("BV1Two:20"))
    }
}
