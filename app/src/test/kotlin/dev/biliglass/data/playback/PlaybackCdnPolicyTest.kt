package dev.biliglass.data.playback

import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackCdnPolicyTest {
    private val upos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/3/1-1-30080.m4s?e=abc&sign=xyz"
    private val pcdnHost = "https://cn-gotcha01.mcdn.bilivideo.com/v1/resource/1-1.flv?e=abc&sign=keep"
    private val pcdnOs = "https://upos-sz-mirrorcoso1.bilivideo.com/upgcxcode/1/2/3.m4s?os=mcdn&e=abc&sign=keep"
    private val szbdyd = "https://xy1x2x3x4xy.szbdyd.com/upgcxcode/1/2/3.m4s?sign=keep"
    private val other = "https://cdn.example.com/upgcxcode/1/2/3.m4s?sign=keep"

    @Test
    fun autoKeepsApiOrder() {
        val urls = listOf(pcdnHost, upos, pcdnOs)
        assertEquals(urls, PlaybackCdnPolicy.reorder(urls, "auto", audio = false, disableAudioCdn = false))
        assertEquals(urls, PlaybackCdnPolicy.reorder(urls, "auto", audio = true, disableAudioCdn = false))
    }

    @Test
    fun pcdnPrefersPcdnHostsWithoutRewritingSignedUrls() {
        val urls = listOf(upos, other, szbdyd, pcdnHost, pcdnOs)
        val ordered = PlaybackCdnPolicy.reorder(urls, "pcdn", audio = false, disableAudioCdn = false)
        assertEquals(listOf(szbdyd, pcdnHost, pcdnOs, upos, other), ordered)
        assertEquals(szbdyd, ordered.first())
    }

    @Test
    fun bilibiliPrefersOriginHostsAndDeprioritizesPcdn() {
        val urls = listOf(pcdnHost, other, upos)
        val ordered = PlaybackCdnPolicy.reorder(urls, "bilibili", audio = false, disableAudioCdn = false)
        assertEquals(listOf(upos, other, pcdnHost), ordered)
    }

    @Test
    fun disableAudioCdnPrefersNonPcdnAudioButKeepsVideoOrder() {
        val urls = listOf(pcdnOs, pcdnHost, upos, other)
        val audioOrdered = PlaybackCdnPolicy.reorder(urls, "pcdn", audio = true, disableAudioCdn = true)
        assertEquals(listOf(upos, other, pcdnOs, pcdnHost), audioOrdered)
        val videoOrdered = PlaybackCdnPolicy.reorder(urls, "pcdn", audio = false, disableAudioCdn = true)
        assertEquals(listOf(pcdnOs, pcdnHost, upos, other), videoOrdered)
    }

    @Test
    fun applyToPlayableReordersOnlyTrackUrls() {
        val audio = MediaTrack(
            kind = TrackKind.Audio,
            sourceKind = MediaSourceKind.Dash,
            codec = MediaCodec.Aac,
            mimeType = "audio/mp4",
            urls = listOf(pcdnOs, upos),
            qualityId = 30280,
        )
        val video = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.Dash,
            codec = MediaCodec.Avc,
            mimeType = "video/mp4",
            urls = listOf(pcdnHost, upos),
            qualityId = 80,
        )
        val playable = Playable(
            contentId = "BV1cdn",
            cid = 1L,
            sourceKind = MediaSourceKind.Dash,
            tracks = listOf(video, audio),
            timeBase = MediaTimeBase(durationMs = 1_000L),
        )
        val applied = PlaybackCdnPolicy.applyToPlayable(
            playable,
            PlaybackSettings(cdnService = "auto", disableAudioCdn = true),
        )
        assertEquals(listOf(pcdnHost, upos), applied.videoTracks.single().urls)
        assertEquals(listOf(upos, pcdnOs), applied.audioTracks.single().urls)
        assertEquals(playable.contentId, applied.contentId)
        assertEquals(playable.tracks.last().urls.first(), pcdnOs)
    }
}
