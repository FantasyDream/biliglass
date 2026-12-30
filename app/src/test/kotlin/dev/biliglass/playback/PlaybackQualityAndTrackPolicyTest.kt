package dev.biliglass.playback

import dev.biliglass.data.playback.PlayUrlCodec
import dev.biliglass.data.playback.PlayUrlQuality
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.PlaybackQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQualityAndTrackPolicyTest {
    private val sampleJson = """
        {
          "code":0,
          "data":{
            "quality":80,
            "accept_quality":[80,64,32],
            "timelength":60000,
            "subtitle":{
              "subtitles":[
                {"id":1,"lan":"zh-CN","lan_doc":"中文","subtitle_url":"//i0.hdslb.com/sub.json","type":0},
                {"id":2,"lan":"ai-en","lan_doc":"English","subtitle_url":"https://i0.hdslb.com/ai.json","type":1}
              ]
            },
            "language":{"support":true,"items":[
              {"lang":"zh-CN","title":"中文","production_type":0},
              {"lang":"ai-ja","title":"日本語","production_type":2}
            ]},
            "cur_language":"zh-CN",
            "clip_info_list":[{"start":5,"end":20,"clipType":"CLIP_TYPE_OP"}],
            "dash":{
              "duration":60,
              "video":[
                {"id":80,"base_url":"https://cdn/v80-avc.m4s","backup_url":["https://backup/v80-avc.m4s"],"bandwidth":3000,"mime_type":"video/mp4","codecs":"avc1.640028","width":1920,"height":1080,"codecid":7},
                {"id":80,"base_url":"https://cdn/v80-hevc.m4s","bandwidth":2800,"mime_type":"video/mp4","codecs":"hvc1.1.6.L120.90","width":1920,"height":1080,"codecid":12},
                {"id":64,"base_url":"https://cdn/v64-av1.m4s","bandwidth":2000,"mime_type":"video/mp4","codecs":"av01.0.08M.08","width":1280,"height":720,"codecid":13}
              ],
              "audio":[
                {"id":30280,"base_url":"https://cdn/a-ac.m4s","bandwidth":192000,"mime_type":"audio/mp4","codecs":"mp4a.40.2","codecid":8,"channels":2},
                {"id":30251,"base_url":"https://cdn/a-flac.m4s","bandwidth":900000,"mime_type":"audio/flac","codecs":"flac","codecid":17,"channels":2}
              ]
            }
          }
        }
    """.trimIndent()

    @Test
    fun qualityPreferenceMapsToBilibiliQnAndCodecPreferenceMapsToTrackMime() {
        assertEquals(80, PlayUrlQuality.qn(PlaybackQuality.Auto))
        assertEquals(80, PlayUrlQuality.qn(PlaybackQuality.Q1080p))
        assertEquals(64, PlayUrlQuality.qn(PlaybackQuality.Q720p))
        assertEquals(32, PlayUrlQuality.qn(PlaybackQuality.Q480p))
        assertEquals(PlaybackQuality.Q720p, PlayUrlQuality.preference(64))
        assertEquals(PlaybackQuality.Auto, PlayUrlQuality.preference(999))
        assertEquals(null, PlayUrlCodec.mediaCodec(CodecPreference.Auto))
        assertEquals(MediaCodec.Avc, PlayUrlCodec.mediaCodec(CodecPreference.Avc))
        assertEquals(MediaCodec.Hevc, PlayUrlCodec.mediaCodec(CodecPreference.Hevc))
        assertEquals(MediaCodec.Av1, PlayUrlCodec.mediaCodec(CodecPreference.Av1))
    }

    @Test
    fun normalizerCarriesSubtitlesLanguagesClipsAndAllAudioTracks() {
        val outcome = PlayableNormalizer.fromPlayUrlResponse(sampleJson, contentId = "BV1Quality", cid = 99L)
        assertTrue(outcome is PlayableOutcome.Success)
        val playable = (outcome as PlayableOutcome.Success).playable
        assertEquals(80, playable.qualityId)
        assertEquals(listOf(80, 64, 32), playable.availableQualities)
        assertEquals(2, playable.audioTracks.size)
        assertEquals(2, playable.subtitles.size)
        assertEquals("https://i0.hdslb.com/sub.json", playable.subtitles.first().url)
        assertTrue(playable.subtitles.last().isAi)
        assertEquals("ai-ja", playable.languages.last().lang)
        assertTrue(playable.languages.last().isAi)
        assertEquals("zh-CN", playable.currentLanguage)
        assertEquals(listOf(PlayableClipSegment(5_000L, 20_000L, "intro")), playable.clipSegments)
    }

    @Test
    fun selectorHonorsQualityCodecAndAudioTrackPreferences() {
        val playable = (PlayableNormalizer.fromPlayUrlResponse(sampleJson, "BV1Select", 99L) as PlayableOutcome.Success).playable
        val outcome = PlayableSelector.select(
            playable,
            TrackSelectionRequest(
                preferredQualityId = 64,
                preferredCodec = MediaCodec.Av1,
                preferredAudioQualityId = 30251,
                preferredAudioCodec = MediaCodec.Flac,
            ),
            nowMillis = 1L,
        )
        assertTrue(outcome is SelectionOutcome.Success)
        val selected = (outcome as SelectionOutcome.Success).selection
        assertEquals(MediaCodec.Av1, selected.video?.codec)
        assertEquals(64, selected.video?.qualityId)
        assertEquals(MediaCodec.Flac, selected.audio?.codec)
        assertEquals(30251, selected.audio?.qualityId)
    }

    @Test
    fun cdnFailoverPreservesPrimaryThenBackupsAndSkipsDuplicates() {
        val track = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.Dash,
            codec = MediaCodec.Avc,
            mimeType = "video/mp4",
            urls = listOf("https://a/1", "https://b/1", "https://a/1", "https://c/1"),
            qualityId = 80,
        )
        val candidates = CdnFailoverPolicy.candidates(track, maxAttempts = 3)
        assertEquals(listOf("https://a/1", "https://b/1", "https://c/1"), candidates.ordered)
        assertEquals("https://b/1", CdnFailoverPolicy.nextUrl(track, "https://a/1"))
        assertEquals("https://c/1", CdnFailoverPolicy.nextUrl(track, "https://b/1"))
        assertEquals(null, CdnFailoverPolicy.nextUrl(track, "https://c/1"))
        assertEquals(CdnCandidates(emptyList(), 3).ordered, emptyList<String>())
    }

    @Test
    fun audioSelectionWarnsWhenPreferredCodecIsMissing() {
        val playable = (PlayableNormalizer.fromPlayUrlResponse(sampleJson, "BV1Warn", 99L) as PlayableOutcome.Success).playable
        val outcome = PlayableSelector.select(
            playable,
            TrackSelectionRequest(preferredAudioCodec = MediaCodec.Opus),
            nowMillis = 1L,
        )
        val selected = (outcome as SelectionOutcome.Success).selection
        assertNotNull(selected.audio)
        assertTrue(selected.warnings.any { it.contains("preferred-codec-unavailable:opus") })
        assertFalse(selected.audio?.codec == MediaCodec.Opus)
    }
}
