package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayableContractTest {
    private fun sample(name: String): String =
        checkNotNull(javaClass.getResource("/contracts/$name")) { "missing contract sample $name" }.readText()

    private fun normalized(
        name: String,
        cid: Long = 9_007_199_254_740_993L,
        role: AccountRole = AccountRole.Video,
        expiresAtMillis: Long? = null,
        timeBaseOverride: MediaTimeBase? = null,
    ): Playable {
        val outcome = PlayableNormalizer.fromPlayUrlResponse(
            rawJson = sample(name),
            contentId = "BV1P02Contract",
            cid = cid,
            accountRole = role,
            expiresAtMillis = expiresAtMillis,
            timeBaseOverride = timeBaseOverride,
        )
        assertTrue("expected normalization success for $name: $outcome", outcome is PlayableOutcome.Success)
        return (outcome as PlayableOutcome.Success).playable
    }

    private fun selection(
        playable: Playable,
        request: TrackSelectionRequest = TrackSelectionRequest(),
        nowMillis: Long = 1_000L,
    ): SelectedTracks {
        val outcome = PlayableSelector.select(playable, request, nowMillis)
        assertTrue("expected selection success: $outcome", outcome is SelectionOutcome.Success)
        return (outcome as SelectionOutcome.Success).selection
    }

    private fun selectionFailure(
        playable: Playable,
        request: TrackSelectionRequest = TrackSelectionRequest(),
        nowMillis: Long = 1_000L,
    ): MediaError {
        val outcome = PlayableSelector.select(playable, request, nowMillis)
        assertTrue("expected selection failure: $outcome", outcome is SelectionOutcome.Failure)
        return (outcome as SelectionOutcome.Failure).error
    }

    private fun videoTrack(
        codec: MediaCodec = MediaCodec.Avc,
        mimeType: String = "video/mp4",
        url: String = "https://cdn.example.invalid/video.mp4?sign=REDACTED",
        qualityId: Int = 80,
        muxedAudio: Boolean = false,
    ): MediaTrack = MediaTrack(
        kind = TrackKind.Video,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mimeType,
        urls = listOf(url),
        qualityId = qualityId,
        muxedAudio = muxedAudio,
    )

    private fun audioTrack(
        codec: MediaCodec = MediaCodec.Aac,
        mimeType: String = "audio/mp4",
        url: String = "https://cdn.example.invalid/audio.mp4?sign=REDACTED",
        qualityId: Int = 30280,
    ): MediaTrack = MediaTrack(
        kind = TrackKind.Audio,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mimeType,
        urls = listOf(url),
        qualityId = qualityId,
    )

    private fun playable(
        tracks: List<MediaTrack>,
        sourceKind: MediaSourceKind = MediaSourceKind.Progressive,
        expiresAtMillis: Long? = null,
        timeBase: MediaTimeBase = MediaTimeBase(durationMs = 60_000L),
    ): Playable = Playable(
        contentId = "BV1P02Synthetic",
        cid = 9_007_199_254_740_993L,
        sourceKind = sourceKind,
        tracks = tracks,
        expiresAtMillis = expiresAtMillis,
        timeBase = timeBase,
    )

    @Test
    fun dashSampleNormalizesEveryTrackAndPreservesLongValues() {
        val playable = normalized("playurl_dash_full.json")

        assertEquals("BV1P02Contract", playable.contentId)
        assertEquals(9_007_199_254_740_993L, playable.cid)
        assertEquals(AccountRole.Video, playable.accountRole)
        assertEquals(MediaSourceKind.Dash, playable.sourceKind)
        assertEquals(60_000L, playable.timeBase.durationMs)
        assertEquals(4, playable.videoTracks.size)
        assertEquals(4, playable.audioTracks.size)

        assertEquals(
            listOf(MediaCodec.Avc, MediaCodec.Hevc, MediaCodec.Av1, MediaCodec.Vp9),
            playable.videoTracks.map { it.codec },
        )
        val avc = playable.videoTracks[0]
        assertEquals(5_000_000_000L, avc.bandwidth)
        assertEquals(1920, avc.width)
        assertEquals(1080, avc.height)
        assertEquals(60f, avc.frameRate)
        assertEquals(2, avc.urls.size)
        assertTrue(avc.primaryUrl!!.contains("80-avc.m4s"))
        assertTrue(avc.fallbackUrls.single().contains("backup.example.invalid"))
        assertEquals(ByteRange(0L, 814L), avc.segmentBase!!.initialization)
        assertEquals(ByteRange(815L, 1200L), avc.segmentBase!!.index)
        assertEquals(815L, avc.segmentBase!!.initialization!!.length)

        val hevc = playable.videoTracks[1]
        assertEquals(MediaCodec.Hevc, hevc.codec)
        assertEquals(ByteRange(0L, 700L), hevc.segmentBase!!.initialization)
        assertEquals(ByteRange(701L, 1000L), hevc.segmentBase!!.index)

        val av1 = playable.videoTracks[2]
        assertEquals(MediaCodec.Av1, av1.codec)
        assertEquals(60f, av1.frameRate)
        val vp9 = playable.videoTracks[3]
        assertEquals(MediaCodec.Vp9, vp9.codec)
        assertEquals(30f, vp9.frameRate)

        val aacTracks = playable.audioTracks.filter { it.codec == MediaCodec.Aac }
        assertEquals(2, aacTracks.size)
        assertEquals(2, aacTracks[0].channels)
        assertEquals(48_000, aacTracks[0].sampleRate)
        assertEquals(2, aacTracks[0].urls.size)
        assertTrue(aacTracks[0].segmentBase!!.isValid)

        val flac = playable.audioTracks.first { it.codec == MediaCodec.Flac }
        assertEquals("audio/flac", flac.mimeType)
        assertEquals(48_000, flac.sampleRate)

        val dolby = playable.audioTracks.first { it.mimeType == "audio/eac3" }
        assertEquals(MediaCodec.Eac3, dolby.codec)
        assertTrue(dolby.codec.isKnown)
        val requested = TrackSelectionRequest(preferredAudioQualityId = 30255, preferredAudioCodec = MediaCodec.Eac3)
        assertEquals(MediaCodec.Eac3, selection(playable, requested).audio?.codec)
        val unsupported = requested.copy(allowedAudioCodecs = setOf(MediaCodec.Aac))
        assertEquals(MediaCodec.Aac, selection(playable, unsupported).audio?.codec)
        assertFalse(playable.isExpired(59_999_999_999L))
    }

    @Test
    fun dashSelectionHonorsQualityCodecMimeRangeAndCapabilities() {
        val playable = normalized("playurl_dash_full.json")

        val defaults = selection(playable)
        assertEquals(MediaCodec.Avc, defaults.video!!.codec)
        assertEquals(80, defaults.video!!.qualityId)
        assertEquals(MediaCodec.Aac, defaults.audio!!.codec)
        assertEquals(30_280, defaults.audio!!.qualityId)
        assertFalse(defaults.warnings.any { it.startsWith("unknown-codec:audio:30250") })

        val preferredQuality = selection(playable, TrackSelectionRequest(preferredQualityId = 64))
        assertEquals(MediaCodec.Av1, preferredQuality.video!!.codec)
        assertEquals(64, preferredQuality.video!!.qualityId)

        val preferredHevc = selection(
            playable,
            TrackSelectionRequest(preferredQualityId = 80, preferredCodec = MediaCodec.Hevc),
        )
        assertEquals(MediaCodec.Hevc, preferredHevc.video!!.codec)
        assertEquals(80, preferredHevc.video!!.qualityId)

        val codecFallback = selection(
            playable,
            TrackSelectionRequest(preferredQualityId = 64, preferredCodec = MediaCodec.Avc),
        )
        assertEquals(MediaCodec.Av1, codecFallback.video!!.codec)
        assertTrue(codecFallback.warnings.contains("preferred-codec-unavailable:avc"))

        val qualityDowngrade = selection(
            playable,
            TrackSelectionRequest(
                preferredQualityId = 80,
                allowedVideoCodecs = setOf(MediaCodec.Vp9),
            ),
        )
        assertEquals(MediaCodec.Vp9, qualityDowngrade.video!!.codec)
        assertEquals(32, qualityDowngrade.video!!.qualityId)

        val mimeRestricted = selection(
            playable,
            TrackSelectionRequest(
                allowedMimeTypes = setOf("video/webm", "audio/mp4", "audio/flac", "audio/eac3"),
            ),
        )
        assertEquals(MediaCodec.Vp9, mimeRestricted.video!!.codec)
        assertEquals("video/webm", mimeRestricted.video!!.mimeType)
        assertEquals(MediaCodec.Aac, mimeRestricted.audio!!.codec)

        val flac = selection(
            playable,
            TrackSelectionRequest(preferredCodec = MediaCodec.Flac),
        )
        assertEquals(MediaCodec.Flac, flac.audio!!.codec)

        val opusFallback = selection(
            playable,
            TrackSelectionRequest(preferredCodec = MediaCodec.Opus),
        )
        assertEquals(MediaCodec.Aac, opusFallback.audio!!.codec)
        assertTrue(opusFallback.warnings.contains("preferred-codec-unavailable:opus"))

        val capabilities = PlaybackCapabilities(
            videoCodecs = setOf(MediaCodec.Av1),
            audioCodecs = setOf(MediaCodec.Flac),
        )
        val capabilitySelection = selection(playable, capabilities.toSelectionRequest())
        assertEquals(MediaCodec.Av1, capabilitySelection.video!!.codec)
        assertEquals(MediaCodec.Flac, capabilitySelection.audio!!.codec)
    }

    @Test
    fun durlSampleUsesUrlBackupAndSegmentLengthsInsteadOfByteSize() {
        val playable = normalized("playurl_durl.json", cid = 9_007_199_254_740_997L)

        assertEquals(9_007_199_254_740_997L, playable.cid)
        assertEquals(MediaSourceKind.Progressive, playable.sourceKind)
        assertEquals(30_000L, playable.timeBase.durationMs)
        assertEquals(2, playable.tracks.size)
        assertTrue(playable.tracks.all { it.kind == TrackKind.Video && it.muxedAudio })
        assertTrue(playable.tracks.all { it.codec == MediaCodec.Avc })
        assertEquals(0L, playable.tracks[0].bandwidth)

        val first = playable.tracks[0]
        assertEquals(64, first.qualityId)
        assertEquals(2, first.urls.size)
        assertTrue(first.primaryUrl!!.contains("part1.mp4"))
        assertTrue(first.fallbackUrls.single().contains("part1.mp4"))
        assertTrue(playable.tracks[1].primaryUrl!!.contains("part2.mp4"))
        assertEquals(1, playable.tracks[1].urls.size)

        val selected = selection(playable)
        assertEquals(MediaCodec.Avc, selected.video!!.codec)
        assertNull(selected.audio)
    }

    @Test
    fun flvDurlSelectsLiveFlvAndKeepsMuxedAudio() {
        val raw = """
            {
              "code": 0,
              "data": {
                "quality": 80,
                "format": "flv",
                "timelength": 6000,
                "durl": [
                  {
                    "order": 1,
                    "length": 6000,
                    "size": 123456,
                    "url": "https://cdn.example.invalid/live.flv?sign=REDACTED"
                  }
                ]
              }
            }
        """.trimIndent()
        val outcome = PlayableNormalizer.fromPlayUrlResponse(raw, "live-1", 42L)
        assertTrue(outcome is PlayableOutcome.Success)
        val playable = (outcome as PlayableOutcome.Success).playable
        assertEquals(MediaSourceKind.LiveFlv, playable.sourceKind)
        assertEquals(6000L, playable.timeBase.durationMs)
        assertEquals("video/x-flv", playable.tracks.single().mimeType)
        assertTrue(playable.tracks.single().muxedAudio)
        val selected = selection(playable)
        assertEquals(MediaCodec.Avc, selected.video!!.codec)
        assertNull(selected.audio)
    }

    @Test
    fun expiredSampleFailsNonRetryablyAndRequiresUrlRefresh() {
        val playable = normalized("playurl_expired.json")
        assertEquals(1_700_000_000_000L, playable.expiresAtMillis)
        assertTrue(playable.isExpired(1_700_000_000_000L))
        assertFalse(playable.isExpired(1_699_999_999_999L))

        val beforeExpiry = selection(playable, nowMillis = 1_699_999_999_999L)
        assertNotNull(beforeExpiry.video)

        val error = selectionFailure(playable, nowMillis = 1_700_000_000_000L)
        assertTrue(error is MediaError.Expired)
        error as MediaError.Expired
        assertFalse(error.retryable)
        assertTrue(error.requiresUrlRefresh)
        assertNull(error.httpStatus)
        assertTrue(error.message.contains("1700000000000"))

        val override = normalized("playurl_expired.json", expiresAtMillis = 5_000L)
        assertEquals(5_000L, override.expiresAtMillis)
    }

    @Test
    fun missingMimeAndCodecFieldsReturnUnsupportedNotNetwork() {
        val playable = normalized("playurl_missing_fields.json")
        val video = playable.videoTracks.single()
        assertEquals(MediaCodec.Unknown("unknown"), video.codec)
        assertFalse(video.codec.isKnown)

        val missingFieldsError = selectionFailure(playable)
        assertTrue(missingFieldsError is MediaError.Unsupported)
        missingFieldsError as MediaError.Unsupported
        assertFalse(missingFieldsError.retryable)
        assertEquals("unsupported-video-codec", missingFieldsError.diagnosticId)
        assertTrue(missingFieldsError.detail!!.contains("unknown-codec"))
        assertFalse(missingFieldsError.message.contains("REDACTED"))

        val legacyOutcome = PlayableNormalizer.fromPlayUrlResponse(
            sample("playurl.json"),
            "BV1Legacy",
            1L,
        )
        assertTrue(legacyOutcome is PlayableOutcome.Success)
        val legacyError = selectionFailure((legacyOutcome as PlayableOutcome.Success).playable)
        assertTrue(legacyError is MediaError.Unsupported)
        assertFalse(legacyError.retryable)
    }

    @Test
    fun missingUrlAndInvalidRangeSamplesFailWithExplainableUnsupported() {
        val missingUrlOutcome = PlayableNormalizer.fromPlayUrlResponse(
            sample("playurl_missing_url.json"),
            "BV1MissingUrl",
            1L,
        )
        assertTrue(missingUrlOutcome is PlayableOutcome.Failure)
        val missingUrl = (missingUrlOutcome as PlayableOutcome.Failure).error
        assertTrue(missingUrl is MediaError.Unsupported)
        assertEquals("missing-url", (missingUrl as MediaError.Unsupported).detail)
        assertFalse(missingUrl.retryable)

        val invalidRange = normalized("playurl_invalid_range.json")
        assertFalse(invalidRange.videoTracks.single().hasValidRange)
        val rangeError = selectionFailure(invalidRange)
        assertTrue(rangeError is MediaError.Unsupported)
        rangeError as MediaError.Unsupported
        assertEquals("invalid-range", rangeError.detail)
        assertTrue(rangeError.message.contains("invalid-range"))
        assertFalse(rangeError.retryable)

        assertEquals(ByteRange(0L, 814L), ByteRange.parse(" 0-814 "))
        assertEquals(815L, ByteRange.parse("0-814")!!.length)
        assertNull(ByteRange.parse("900-100"))
        assertNull(ByteRange.parse("-1-10"))
        assertNull(ByteRange.parse("bad"))
        assertFalse(ByteRange.INVALID.isValid)
    }

    @Test
    fun durationDriftIsRejectedAsNonRetryableUnsupported() {
        val drifted = PlayableNormalizer.fromPlayUrlResponse(
            rawJson = sample("playurl_dash_full.json"),
            contentId = "BV1Drift",
            cid = 1L,
            timeBaseOverride = MediaTimeBase(
                durationMs = 60_000L,
                videoDurationMs = 60_000L,
                audioDurationMs = 58_000L,
            ),
        )
        assertTrue(drifted is PlayableOutcome.Failure)
        val error = (drifted as PlayableOutcome.Failure).error
        assertTrue(error is MediaError.Unsupported)
        assertEquals("duration-drift", (error as MediaError.Unsupported).diagnosticId)
        assertTrue(error.message.contains("2000ms"))
        assertFalse(error.retryable)

        val toleranceBoundary = PlayableNormalizer.fromPlayUrlResponse(
            rawJson = sample("playurl_dash_full.json"),
            contentId = "BV1DriftBoundary",
            cid = 1L,
            timeBaseOverride = MediaTimeBase(
                durationMs = 60_000L,
                videoDurationMs = 60_000L,
                audioDurationMs = 59_500L,
            ),
        )
        assertTrue(toleranceBoundary is PlayableOutcome.Success)
    }

    @Test
    fun invalidJsonAndBusinessCodesLayerIntoMediaErrors() {
        val invalidJson = PlayableNormalizer.fromPlayUrlResponse("{", "BV1", 1L)
        assertTrue(invalidJson is PlayableOutcome.Failure)
        val jsonError = (invalidJson as PlayableOutcome.Failure).error
        assertTrue(jsonError is MediaError.Unsupported)
        assertEquals("invalid-json", (jsonError as MediaError.Unsupported).detail)
        assertFalse(jsonError.retryable)

        val businessUnsupported = PlayableNormalizer.fromPlayUrlResponse(
            """{"code":-404,"message":"稿件不可见"}""",
            "BV1",
            1L,
        )
        assertTrue(businessUnsupported is PlayableOutcome.Failure)
        val businessError = (businessUnsupported as PlayableOutcome.Failure).error
        assertTrue(businessError is MediaError.Unsupported)
        assertFalse(businessError.retryable)
        assertEquals("bili:-404", businessError.diagnosticId)

        val businessRateLimit = PlayableNormalizer.fromPlayUrlResponse(
            """{"code":-509,"message":"请求过于频繁"}""",
            "BV1",
            1L,
        )
        assertTrue(businessRateLimit is PlayableOutcome.Failure)
        val limited = (businessRateLimit as PlayableOutcome.Failure).error
        assertTrue(limited is MediaError.Network)
        assertTrue(limited.retryable)
    }

    @Test
    fun videoOnlyAudioOnlyAndMuxedFallbackSelectionsAreExplicit() {
        val videoOnly = playable(tracks = listOf(videoTrack()))
        val videoSelected = selection(videoOnly)
        assertEquals(MediaCodec.Avc, videoSelected.video!!.codec)
        assertNull(videoSelected.audio)

        val audioOnly = playable(tracks = listOf(audioTrack()))
        val audioSelected = selection(audioOnly)
        assertNull(audioSelected.video)
        assertEquals(MediaCodec.Aac, audioSelected.audio!!.codec)

        val muxed = playable(
            tracks = listOf(
                videoTrack(muxedAudio = true),
                audioTrack(codec = MediaCodec.Unknown("ec-3"), mimeType = "audio/eac3"),
            ),
        )
        val muxedSelected = selection(muxed)
        assertEquals(MediaCodec.Avc, muxedSelected.video!!.codec)
        assertNull(muxedSelected.audio)
        assertTrue(muxedSelected.warnings.contains("audio-muxed-in-video"))
    }

    @Test
    fun validatorRejectsStructuralMissingFieldsWithoutNetworkClassification() {
        val base = normalized("playurl_durl.json")

        fun assertUnsupported(playable: Playable, diagnostic: String) {
            val error = PlayableValidator.validate(playable)
            assertTrue("expected validation error for $diagnostic", error is MediaError.Unsupported)
            assertEquals(diagnostic, (error as MediaError.Unsupported).diagnosticId)
            assertFalse(error.retryable)
        }

        assertUnsupported(base.copy(contentId = " "), "missing-content-id")
        assertUnsupported(base.copy(cid = -1L), "invalid-cid")
        assertUnsupported(base.copy(tracks = emptyList()), "no-tracks")
        assertUnsupported(
            base.copy(tracks = base.tracks.map { it.copy(urls = emptyList()) }),
            "missing-url",
        )
        assertUnsupported(
            base.copy(timeBase = MediaTimeBase(durationMs = -1L)),
            "invalid-timing",
        )
        assertNull(PlayableValidator.validate(base))
    }
}
