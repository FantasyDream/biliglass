package dev.biliglass.data.download

import dev.biliglass.data.offline.OfflineTrackSource
import dev.biliglass.data.session.AccountRole
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableSubtitle
import dev.biliglass.playback.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAssetPlannerTest {
    private fun videoTrack(
        qualityId: Int,
        codec: MediaCodec = MediaCodec.Avc,
        sourceKind: MediaSourceKind = MediaSourceKind.Dash,
        url: String = "https://cdn.example/v-$qualityId.m4s",
        mimeType: String = "video/mp4",
    ) = MediaTrack(
        kind = TrackKind.Video,
        sourceKind = sourceKind,
        codec = codec,
        mimeType = mimeType,
        urls = listOf(url),
        qualityId = qualityId,
        muxedAudio = false,
    )

    private fun audioTrack(qualityId: Int, url: String = "https://cdn.example/a-$qualityId.m4s") = MediaTrack(
        kind = TrackKind.Audio,
        sourceKind = MediaSourceKind.Dash,
        codec = MediaCodec.Aac,
        mimeType = "audio/mp4",
        urls = listOf(url),
        qualityId = qualityId,
    )

    private fun playable(
        contentId: String = "BV1TEST",
        cid: Long = 100L,
        durationMs: Long = 720_000L,
        tracks: List<MediaTrack>,
        subtitles: List<PlayableSubtitle> = emptyList(),
    ) = Playable(
        contentId = contentId,
        cid = cid,
        accountRole = AccountRole.Video,
        sourceKind = MediaSourceKind.Dash,
        tracks = tracks,
        timeBase = MediaTimeBase(durationMs = durationMs),
        subtitles = subtitles,
    )

    @Test
    fun danmakuSegmentsUseRealEndpointAndOnlyForUgcVideos() {
        val segments = OfflineAssetPlanner.danmakuTracks(
            cid = 12345L,
            contentId = "BV1xx411c7mD",
            durationMs = 720_001L,
        )
        assertEquals(3, segments.size)
        assertEquals("danmaku-1", segments.first().trackId)
        assertEquals(
            "https://api.bilibili.com/x/v2/dm/web/seg.so?type=1&oid=12345&segment_index=1",
            segments[0].url,
        )
        assertEquals(
            "https://api.bilibili.com/x/v2/dm/web/seg.so?type=1&oid=12345&segment_index=3",
            segments[2].url,
        )
        assertTrue(segments.all { it.kind == DownloadTrackKind.Danmaku.stableKey })
        assertTrue(segments.all { it.mimeType == "application/octet-stream" })

        assertTrue(OfflineAssetPlanner.danmakuTracks(12345L, "ep123", 720_000L).isEmpty())
        assertTrue(OfflineAssetPlanner.danmakuTracks(0L, "BV1xx", 720_000L).isEmpty())
        assertEquals(1, OfflineAssetPlanner.danmakuTracks(12345L, "BV1xx", 0L).size)
        assertEquals(100, OfflineAssetPlanner.danmakuTracks(12345L, "BV1xx", 1L, segmentCount = 500).size)
    }

    @Test
    fun choicesExcludeHlsAndSubtitlesOnlyUseRealUrls() {
        val hls = videoTrack(
            qualityId = 10000,
            sourceKind = MediaSourceKind.Hls,
            url = "https://cdn.example/master.m3u8",
            mimeType = "application/vnd.apple.mpegurl",
        )
        val progressive = videoTrack(qualityId = 80)
        val audio = audioTrack(qualityId = 30280)
        val playable = playable(
            tracks = listOf(hls, progressive, audio),
            subtitles = listOf(
                PlayableSubtitle(lan = "zh", url = "https://cdn.example/sub.vtt"),
                PlayableSubtitle(lan = "en", url = "//cdn.example/sub.json"),
                PlayableSubtitle(lan = "ja", url = null),
                PlayableSubtitle(lan = "zh", url = "https://cdn.example/sub.vtt"),
            ),
        )

        val choices = OfflineAssetPlanner.choices(playable)
        assertEquals(listOf(80), choices.videoChoices.map { it.qualityId })
        assertEquals(listOf(30280), choices.audioChoices.map { it.qualityId })
        assertEquals(3, choices.subtitleCount)

        val subtitles = OfflineAssetPlanner.subtitleTracks(playable)
        assertEquals(2, subtitles.size)
        assertEquals("https://cdn.example/sub.vtt", subtitles[0].url)
        assertEquals("text/vtt", subtitles[0].mimeType)
        assertEquals("subtitle-zh-1.vtt", subtitles[0].fileName)
        assertEquals("https://cdn.example/sub.json", subtitles[1].url)
        assertEquals("application/json", subtitles[1].mimeType)
        assertEquals("subtitle-en-2.json", subtitles[1].fileName)
        assertTrue(OfflineAssetPlanner.subtitleTracks(playable, maxTracks = 1).size == 1)
    }

    @Test
    fun requestFactoryBuildsDownloadableTracksWithPreferredSelection() {
        val playable = playable(
            durationMs = 720_001L,
            tracks = listOf(
                videoTrack(qualityId = 80, codec = MediaCodec.Avc),
                videoTrack(qualityId = 64, codec = MediaCodec.Hevc),
                audioTrack(qualityId = 30280),
                audioTrack(qualityId = 30216),
            ),
            subtitles = listOf(PlayableSubtitle(lan = "zh", url = "https://cdn.example/sub.vtt")),
        )

        val request = OfflineDownloadRequestFactory.fromPlayable(
            playable = playable,
            owner = "user:1",
            title = "测试视频",
            partTitle = "P1",
            page = 2,
            coverUrl = "https://cdn.example/cover.jpg",
            preferredVideoQualityId = 64,
            preferredVideoCodec = "hevc",
            preferredAudioQualityId = 30216,
            includeSubtitles = true,
            includeDanmaku = true,
            durationMsOverride = 720_001L,
        )
        assertNotNull(request)
        val built = request!!
        assertEquals("user:1", built.owner)
        assertEquals(2, built.page)
        assertEquals(64, built.selectedVideoQuality)
        assertEquals(30216, built.selectedAudioQuality)
        assertEquals("hevc", built.videoCodec)
        assertEquals(3, built.tracks.count { it.kind == DownloadTrackKind.Danmaku.stableKey })
        assertEquals(1, built.tracks.count { it.kind == DownloadTrackKind.Subtitle.stableKey })
        assertEquals(1, built.tracks.count { it.kind == DownloadTrackKind.Cover.stableKey })
        val video = built.tracks.first { it.kind == DownloadTrackKind.Video.stableKey }
        assertEquals("https://cdn.example/v-64.m4s", video.url)
        val audio = built.tracks.first { it.kind == DownloadTrackKind.Audio.stableKey }
        assertEquals("https://cdn.example/a-30216.m4s", audio.url)

        val minimal = OfflineDownloadRequestFactory.fromPlayable(
            playable = playable.copy(contentId = "ep123"),
            owner = "user:1",
            title = "番剧",
            includeSubtitles = false,
            includeDanmaku = true,
            coverUrl = null,
        )
        assertNotNull(minimal)
        assertEquals(2, minimal!!.tracks.size)
        assertTrue(minimal.tracks.none { it.kind == DownloadTrackKind.Danmaku.stableKey })

        val hlsOnly = playable.copy(
            tracks = listOf(
                videoTrack(
                    qualityId = 80,
                    sourceKind = MediaSourceKind.Hls,
                    url = "https://cdn.example/live.m3u8",
                    mimeType = "application/vnd.apple.mpegurl",
                ),
            ),
        )
        assertNull(
            OfflineDownloadRequestFactory.fromPlayable(
                playable = hlsOnly,
                owner = "user:1",
                title = "HLS",
            ),
        )
    }

    @Test
    fun requestTrackSourcesNormalizeAndKeepValidUrls() {
        val source = OfflineTrackSource(
            trackId = "video-80",
            kind = DownloadTrackKind.Video.stableKey,
            url = "https://cdn.example/v.m4s",
            fallbackUrls = listOf("http://cdn2.example/v.m4s", "file:///local"),
        )
        assertEquals(
            listOf("https://cdn.example/v.m4s", "http://cdn2.example/v.m4s"),
            source.allUrls,
        )
        assertFalse(source.allUrls.any { it.startsWith("file:") })
    }
}
