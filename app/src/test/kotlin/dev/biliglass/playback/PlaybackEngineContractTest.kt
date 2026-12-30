package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackEngineContractTest {
    private data class PrepareCall(
        val playable: Playable,
        val video: MediaTrack?,
        val audio: MediaTrack?,
        val startPositionMs: Long,
    )

    private class FakeBackend : PlaybackBackend {
        private var currentListener: (BackendEvent) -> Unit = {}
        val capturedListeners = mutableListOf<(BackendEvent) -> Unit>()
        val prepareCalls = mutableListOf<PrepareCall>()
        val seekCalls = mutableListOf<Long>()
        val speedCalls = mutableListOf<Float>()
        val selectedTracks = mutableListOf<Pair<MediaTrack?, MediaTrack?>>()
        var prepareResult: MediaError? = null
        var prepareGate: CompletableDeferred<Unit>? = null
        val prepareStarted = CompletableDeferred<Unit>()
        var position = 0L
        var duration = 0L
        var buffered = 0L
        var playCalls = 0
        var pauseCalls = 0
        var releaseCalls = 0
        var released = false
        var trackSelectionError: MediaError? = null

        override fun setListener(listener: (BackendEvent) -> Unit) {
            currentListener = listener
            capturedListeners.add(listener)
        }

        override suspend fun prepare(
            playable: Playable,
            video: MediaTrack?,
            audio: MediaTrack?,
            startPositionMs: Long,
        ): MediaError? {
            prepareCalls.add(PrepareCall(playable, video, audio, startPositionMs))
            prepareStarted.complete(Unit)
            prepareGate?.await()
            return prepareResult
        }

        override fun play() {
            playCalls++
        }

        override fun pause() {
            pauseCalls++
        }

        override suspend fun seekTo(positionMs: Long) {
            seekCalls.add(positionMs)
            position = positionMs
        }

        override fun setSpeed(speed: Float) {
            speedCalls.add(speed)
        }

        override fun selectTracks(video: MediaTrack?, audio: MediaTrack?) {
            selectedTracks.add(video to audio)
        }

        override fun applyTrackSelection(video: MediaTrack?, audio: MediaTrack?): MediaError? {
            trackSelectionError?.let { return it }
            selectTracks(video, audio)
            return null
        }

        override fun release() {
            releaseCalls++
            released = true
            currentListener = {}
        }

        override fun positionMs(): Long = position

        override fun durationMs(): Long = duration

        override fun bufferedPositionMs(): Long = buffered

        fun emit(event: BackendEvent) {
            currentListener(event)
        }

        fun emitTo(index: Int, event: BackendEvent) {
            capturedListeners[index](event)
        }
    }

    private fun videoTrack(
        codec: MediaCodec = MediaCodec.Avc,
        mimeType: String = "video/mp4",
        url: String = "https://cdn.example.invalid/video.mp4?sign=REDACTED",
        qualityId: Int = 80,
    ): MediaTrack = MediaTrack(
        kind = TrackKind.Video,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mimeType,
        urls = listOf(url),
        qualityId = qualityId,
    )

    private fun audioTrack(
        codec: MediaCodec = MediaCodec.Aac,
        mimeType: String = "audio/mp4",
        url: String = "https://cdn.example.invalid/audio.mp4?sign=REDACTED",
        qualityId: Int = 30_280,
    ): MediaTrack = MediaTrack(
        kind = TrackKind.Audio,
        sourceKind = MediaSourceKind.Progressive,
        codec = codec,
        mimeType = mimeType,
        urls = listOf(url),
        qualityId = qualityId,
    )

    private fun playable(
        contentId: String = "BV1P02Engine",
        tracks: List<MediaTrack> = listOf(videoTrack(), audioTrack()),
        expiresAtMillis: Long? = null,
        timeBase: MediaTimeBase = MediaTimeBase(durationMs = 60_000L),
        role: AccountRole = AccountRole.Main,
    ): Playable = Playable(
        contentId = contentId,
        cid = 9_007_199_254_740_993L,
        accountRole = role,
        sourceKind = MediaSourceKind.Progressive,
        tracks = tracks,
        expiresAtMillis = expiresAtMillis,
        timeBase = timeBase,
    )

    private fun engine(
        backend: FakeBackend,
        capabilities: PlaybackCapabilities = PlaybackCapabilities.All,
        clock: () -> Long = { 1_000L },
    ): AbstractPlaybackEngine = object : AbstractPlaybackEngine(backend, clock, capabilities) {}

    @Test
    fun lifecycleTransitionsKeepSnapshotConsistentAndReleaseIsIdempotent() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)
        val content = playable(role = AccountRole.Video)
        val video = content.videoTracks.single()
        val audio = content.audioTracks.single()

        assertNull(engine.open(content, startPositionMs = 1_000L))
        val opening = engine.currentSnapshot()
        assertEquals(PlaybackState.Opening, opening.state)
        assertEquals("BV1P02Engine", opening.contentId)
        assertEquals(9_007_199_254_740_993L, opening.cid)
        assertEquals(AccountRole.Video, opening.accountRole)
        assertEquals(video.stableId, opening.videoTrackId)
        assertEquals(audio.stableId, opening.audioTrackId)
        assertEquals(1_000L, opening.positionMs)
        assertEquals(60_000L, opening.durationMs)
        assertEquals(1L, opening.sessionGeneration)
        assertEquals(1L, opening.mediaGeneration)
        assertFalse(opening.isPlaying)

        backend.duration = 60_000L
        backend.buffered = 15_000L
        assertNull(engine.prepare())
        val ready = engine.currentSnapshot()
        assertEquals(PlaybackState.Ready, ready.state)
        assertEquals(60_000L, ready.durationMs)
        assertEquals(15_000L, ready.bufferedPositionMs)
        assertNull(ready.error)
        val prepareCall = backend.prepareCalls.single()
        assertEquals(content, prepareCall.playable)
        assertEquals(video, prepareCall.video)
        assertEquals(audio, prepareCall.audio)
        assertEquals(1_000L, prepareCall.startPositionMs)

        assertNull(engine.play())
        assertEquals(PlaybackState.Playing, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().isPlaying)
        assertTrue(engine.currentSnapshot().playWhenReady)
        assertEquals(1, backend.playCalls)

        backend.position = 12_000L
        backend.buffered = 30_000L
        backend.emit(BackendEvent.Progress(12_000L, 30_000L))
        assertEquals(12_000L, engine.currentSnapshot().positionMs)
        assertEquals(30_000L, engine.currentSnapshot().bufferedPositionMs)

        engine.pause()
        assertEquals(PlaybackState.Paused, engine.currentSnapshot().state)
        assertFalse(engine.currentSnapshot().isPlaying)
        assertFalse(engine.currentSnapshot().playWhenReady)
        assertEquals(12_000L, engine.currentSnapshot().positionMs)
        assertEquals(1, backend.pauseCalls)

        assertNull(engine.seekTo(45_000L))
        assertEquals(45_000L, engine.currentSnapshot().positionMs)
        assertEquals(listOf(45_000L), backend.seekCalls)

        assertNull(engine.setSpeed(1.5f))
        assertEquals(1.5f, engine.currentSnapshot().speed)
        assertEquals(listOf(1.5f), backend.speedCalls)

        backend.position = 45_000L
        backend.emit(BackendEvent.Ended)
        assertEquals(PlaybackState.Ended, engine.currentSnapshot().state)
        assertFalse(engine.currentSnapshot().isPlaying)
        assertFalse(engine.currentSnapshot().playWhenReady)
        assertEquals(60_000L, engine.currentSnapshot().positionMs)

        assertNull(engine.seekTo(100L))
        assertEquals(PlaybackState.Ready, engine.currentSnapshot().state)
        assertEquals(100L, engine.currentSnapshot().positionMs)

        backend.emit(BackendEvent.Ready(61_000L))
        assertEquals(61_000L, engine.currentSnapshot().durationMs)
        backend.emit(BackendEvent.PlayingChanged(true))
        assertEquals(PlaybackState.Playing, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().playWhenReady)
        backend.position = 2_500L
        backend.emit(BackendEvent.PlayingChanged(false))
        assertEquals(PlaybackState.Paused, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().playWhenReady)
        assertEquals(2_500L, engine.currentSnapshot().positionMs)

        val expired = MediaError.Expired("地址过期", 403, "expired")
        backend.emit(BackendEvent.Error(expired))
        assertEquals(PlaybackState.Error, engine.currentSnapshot().state)
        assertFalse(engine.currentSnapshot().isPlaying)
        assertEquals(expired, engine.currentSnapshot().error)
        assertEquals(expired, engine.play())
        assertEquals(1, backend.playCalls)

        engine.release()
        val released = engine.currentSnapshot()
        assertEquals(PlaybackState.Released, released.state)
        assertFalse(released.isPlaying)
        assertNull(released.videoTrackId)
        assertNull(released.audioTrackId)
        assertNull(released.error)
        assertEquals(1, backend.releaseCalls)
        assertTrue(backend.released)

        engine.release()
        assertEquals(1, backend.releaseCalls)
        assertTrue(engine.play() is MediaError.Cancelled)
        assertTrue(engine.seekTo(1L) is MediaError.Cancelled)
        assertTrue(engine.setSpeed(2f) is MediaError.Cancelled)
        assertTrue(engine.selectTracks(video, audio) is MediaError.Cancelled)
        assertTrue(engine.open(content) is MediaError.Cancelled)

        backend.emitTo(0, BackendEvent.Ready(999_000L))
        backend.emitTo(0, BackendEvent.Error(MediaError.Network("offline")))
        backend.emitTo(0, BackendEvent.Progress(999_000L, 999_000L))
        assertEquals(released, engine.currentSnapshot())
        assertEquals(1, backend.pauseCalls)
    }

    @Test
    fun pausingDuringBufferingClearsPlayWhenReady() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)

        assertNull(engine.open(playable()))
        assertNull(engine.prepare())
        assertNull(engine.play())
        backend.emit(BackendEvent.PlayingChanged(false))
        assertEquals(PlaybackState.Paused, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().playWhenReady)

        engine.pause()
        assertFalse(engine.currentSnapshot().playWhenReady)
        assertFalse(engine.currentSnapshot().isPlaying)
        assertEquals(1, backend.pauseCalls)
    }

    @Test
    fun invalidOpenReturnsExplainableErrorAndNeverCallsPrepare() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)

        val expired = playable(expiresAtMillis = 500L)
        val expiredError = engine.open(expired)
        assertTrue(expiredError is MediaError.Expired)
        assertFalse(expiredError!!.retryable)
        assertEquals(PlaybackState.Error, engine.currentSnapshot().state)
        assertNull(engine.currentSnapshot().contentId)
        assertTrue(engine.currentSnapshot().error is MediaError.Expired)

        val unknownCodec = playable(
            tracks = listOf(
                videoTrack(codec = MediaCodec.Unknown("avc9")),
                audioTrack(),
            ),
        )
        val codecError = engine.open(unknownCodec)
        assertTrue(codecError is MediaError.Unsupported)
        assertFalse(codecError!!.retryable)
        assertTrue(engine.currentSnapshot().error is MediaError.Unsupported)

        val drift = playable(
            timeBase = MediaTimeBase(
                durationMs = 60_000L,
                videoDurationMs = 60_000L,
                audioDurationMs = 58_000L,
            ),
        )
        val driftError = engine.open(drift)
        assertTrue(driftError is MediaError.Unsupported)
        assertEquals("duration-drift", (driftError as MediaError.Unsupported).diagnosticId)
        assertTrue(backend.prepareCalls.isEmpty())
    }

    @Test
    fun videoSizeEventUpdatesObservedAspectAndResetsForNextContent() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)
        assertNull(engine.open(playable(contentId = "BV1Portrait")))
        assertNull(engine.currentSnapshot().videoAspect)

        backend.emit(BackendEvent.VideoSizeChanged(1080, 1920))
        assertEquals(0.5625f, engine.currentSnapshot().videoAspect ?: 0f, 0.0001f)
        backend.emit(BackendEvent.VideoSizeChanged(0, 0))
        assertEquals(0.5625f, engine.currentSnapshot().videoAspect ?: 0f, 0.0001f)

        assertNull(engine.open(playable(contentId = "BV1Next")))
        assertNull(engine.currentSnapshot().videoAspect)
    }

    @Test
    fun invalidOpenInvalidatesPreviousSessionAndIgnoresOldCallbacks() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)
        val first = playable(contentId = "BV1First")
        assertNull(engine.open(first))
        assertNull(engine.prepare())
        assertNull(engine.play())
        val firstListenerIndex = backend.capturedListeners.lastIndex
        backend.position = 2_000L

        val expired = playable(contentId = "BV1Expired", expiresAtMillis = 500L)
        val error = engine.open(expired)
        assertTrue(error is MediaError.Expired)
        assertEquals(2L, engine.currentSnapshot().sessionGeneration)
        assertEquals(2L, engine.currentSnapshot().mediaGeneration)
        assertEquals(1, backend.pauseCalls)

        backend.emitTo(firstListenerIndex, BackendEvent.Ready(10_000L))
        assertEquals(PlaybackState.Error, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().error is MediaError.Expired)

        val second = playable(contentId = "BV1Second")
        assertNull(engine.open(second))
        assertEquals(3L, engine.currentSnapshot().sessionGeneration)
        assertEquals("BV1Second", engine.currentSnapshot().contentId)
        backend.emitTo(firstListenerIndex, BackendEvent.Progress(99_000L, 99_000L))
        assertEquals(PlaybackState.Opening, engine.currentSnapshot().state)
        assertEquals(0L, engine.currentSnapshot().positionMs)
    }

    @Test
    fun stalePrepareResultIsCancelledAfterANewOpen() = runTest {
        val backend = FakeBackend().apply {
            prepareGate = CompletableDeferred()
        }
        val engine = engine(backend)
        val first = playable(contentId = "BV1Stale")
        val second = playable(contentId = "BV1New")
        assertNull(engine.open(first))

        var firstResult: MediaError? = null
        val job = launch {
            firstResult = engine.prepare()
        }
        runCurrent()
        assertTrue(backend.prepareStarted.isCompleted)
        assertNull(engine.open(second))
        backend.prepareGate!!.complete(Unit)
        job.join()

        assertTrue(firstResult is MediaError.Cancelled)
        assertEquals("stale-prepare", (firstResult as MediaError.Cancelled).diagnosticId)
        assertEquals(PlaybackState.Opening, engine.currentSnapshot().state)
        assertEquals("BV1New", engine.currentSnapshot().contentId)

        backend.prepareGate = null
        assertNull(engine.prepare())
        assertEquals(PlaybackState.Ready, engine.currentSnapshot().state)
        assertEquals("BV1New", engine.currentSnapshot().contentId)
    }

    @Test
    fun releaseCancelsInFlightPrepareAndLateCallbacksCannotMutateReleasedSnapshot() = runTest {
        val backend = FakeBackend().apply {
            prepareGate = CompletableDeferred()
        }
        val engine = engine(backend)
        assertNull(engine.open(playable()))
        val listenerIndex = backend.capturedListeners.lastIndex
        var result: MediaError? = null
        val job = launch {
            result = engine.prepare()
        }
        runCurrent()
        assertTrue(backend.prepareStarted.isCompleted)

        engine.release()
        backend.prepareGate!!.complete(Unit)
        job.join()

        assertTrue(result is MediaError.Cancelled)
        assertEquals("stale-prepare", (result as MediaError.Cancelled).diagnosticId)
        val released = engine.currentSnapshot()
        assertEquals(PlaybackState.Released, released.state)
        assertEquals(1, backend.releaseCalls)

        backend.emitTo(listenerIndex, BackendEvent.Ready(123_000L))
        backend.emitTo(listenerIndex, BackendEvent.PlayingChanged(true))
        backend.emitTo(listenerIndex, BackendEvent.Error(MediaError.Expired()))
        assertEquals(released, engine.currentSnapshot())
    }

    @Test
    fun selectTracksValidatesMembershipAndBumpsMediaGeneration() = runTest {
        val videoA = videoTrack(qualityId = 80)
        val videoB = videoTrack(
            codec = MediaCodec.Hevc,
            url = "https://cdn.example.invalid/video-hevc.mp4?sign=REDACTED",
            qualityId = 64,
        )
        val audioA = audioTrack(qualityId = 30_280)
        val audioB = audioTrack(
            codec = MediaCodec.Flac,
            mimeType = "audio/flac",
            url = "https://cdn.example.invalid/audio-flac.mp4?sign=REDACTED",
            qualityId = 30_251,
        )
        val unknown = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = MediaSourceKind.Progressive,
            codec = MediaCodec.Unknown("avc9"),
            mimeType = "video/mp4",
            urls = listOf("https://cdn.example.invalid/unknown.mp4?sign=REDACTED"),
            qualityId = 100,
        )
        val content = playable(tracks = listOf(videoA, videoB, audioA, audioB, unknown))
        val backend = FakeBackend()
        val engine = engine(backend)

        assertTrue(engine.selectTracks(videoA, audioA) is MediaError.Unsupported)
        assertNull(engine.open(content))
        assertNull(engine.prepare())
        val oldListenerIndex = backend.capturedListeners.lastIndex

        assertNull(engine.selectTracks(videoB, audioB))
        val selected = engine.currentSnapshot()
        assertEquals(2L, selected.mediaGeneration)
        assertEquals(videoB.stableId, selected.videoTrackId)
        assertEquals(audioB.stableId, selected.audioTrackId)
        assertEquals(listOf(videoB to audioB), backend.selectedTracks)

        backend.emitTo(oldListenerIndex, BackendEvent.Progress(88_888L, 88_888L))
        assertEquals(0L, engine.currentSnapshot().positionMs)
        assertEquals(videoB.stableId, engine.currentSnapshot().videoTrackId)

        val foreign = videoTrack(url = "https://cdn.example.invalid/foreign.mp4?sign=REDACTED")
        val foreignError = engine.selectTracks(foreign, audioB)
        assertTrue(foreignError is MediaError.Unsupported)
        assertEquals("invalid-track", (foreignError as MediaError.Unsupported).diagnosticId)

        val noneError = engine.selectTracks(null, null)
        assertTrue(noneError is MediaError.Unsupported)
        assertEquals("no-track-selected", (noneError as MediaError.Unsupported).diagnosticId)

        val unknownError = engine.selectTracks(unknown, null)
        assertTrue(unknownError is MediaError.Unsupported)
        assertEquals("unsupported-codec", (unknownError as MediaError.Unsupported).detail)
        assertEquals(videoB.stableId, engine.currentSnapshot().videoTrackId)
    }

    @Test
    fun failedBackendTrackSelectionRollsBackSnapshotAndSelection() = runTest {
        val videoA = videoTrack(qualityId = 80)
        val videoB = videoTrack(
            codec = MediaCodec.Hevc,
            url = "https://cdn.example.invalid/video-hevc.mp4?sign=REDACTED",
            qualityId = 64,
        )
        val audioA = audioTrack(qualityId = 30_280)
        val audioB = audioTrack(
            codec = MediaCodec.Flac,
            mimeType = "audio/flac",
            url = "https://cdn.example.invalid/audio-flac.mp4?sign=REDACTED",
            qualityId = 30_251,
        )
        val backend = FakeBackend()
        val engine = engine(backend)
        assertNull(engine.open(playable(tracks = listOf(videoA, videoB, audioA, audioB))))
        assertNull(engine.prepare())
        val before = engine.currentSnapshot()

        backend.trackSelectionError = MediaError.Unsupported(
            "切换轨道失败，已保留原轨道",
            "track-switch-failed",
            "track-switch-failed",
        )
        val error = engine.selectTracks(videoB, audioB)
        assertTrue(error is MediaError.Unsupported)
        assertEquals("track-switch-failed", (error as MediaError.Unsupported).diagnosticId)
        assertEquals(before, engine.currentSnapshot())
        assertTrue(backend.selectedTracks.isEmpty())

        backend.trackSelectionError = null
        assertNull(engine.selectTracks(videoB, audioB))
        assertEquals(videoB.stableId, engine.currentSnapshot().videoTrackId)
        assertEquals(listOf(videoB to audioB), backend.selectedTracks)
    }

    @Test
    fun seekSpeedPlayAndPrepareGuardsAreExplicit() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)
        val content = playable()

        assertTrue(engine.open(content) == null)
        val earlyPlay = engine.play()
        assertTrue(earlyPlay is MediaError.Unsupported)
        assertEquals("not-ready", (earlyPlay as MediaError.Unsupported).detail)
        val earlySeek = engine.seekTo(100L)
        assertTrue(earlySeek is MediaError.Unsupported)
        assertEquals("not-ready", (earlySeek as MediaError.Unsupported).detail)

        listOf(0f, Float.NaN, 4.01f).forEach { speed ->
            val error = engine.setSpeed(speed)
            assertTrue(error is MediaError.Unsupported)
            assertEquals("unsupported-speed", (error as MediaError.Unsupported).detail)
        }
        assertNull(engine.setSpeed(4.0f))
        assertNull(engine.prepare())

        val negativeSeek = engine.seekTo(-1L)
        assertTrue(negativeSeek is MediaError.Unsupported)
        assertEquals("invalid-seek", (negativeSeek as MediaError.Unsupported).detail)
        assertNull(engine.seekTo(999_999L))
        assertEquals(60_000L, engine.currentSnapshot().positionMs)
        assertEquals(listOf(60_000L), backend.seekCalls)

        val fresh = engine(FakeBackend())
        assertTrue(fresh.prepare() is MediaError.Unsupported)
        assertTrue(fresh.selectTracks(null, null) is MediaError.Unsupported)
    }

    @Test
    fun capabilitiesFilterTracksAtOpen() = runTest {
        val avc = videoTrack(qualityId = 80)
        val hevc = videoTrack(
            codec = MediaCodec.Hevc,
            url = "https://cdn.example.invalid/hevc.mp4?sign=REDACTED",
            qualityId = 64,
        )
        val aac = audioTrack(qualityId = 30_280)
        val flac = audioTrack(
            codec = MediaCodec.Flac,
            mimeType = "audio/flac",
            url = "https://cdn.example.invalid/flac.mp4?sign=REDACTED",
            qualityId = 30_251,
        )
        val backend = FakeBackend()
        val engine = engine(
            backend,
            capabilities = PlaybackCapabilities(
                videoCodecs = setOf(MediaCodec.Hevc),
                audioCodecs = setOf(MediaCodec.Flac),
            ),
        )
        assertNull(engine.open(playable(tracks = listOf(avc, hevc, aac, flac))))
        assertEquals(hevc.stableId, engine.currentSnapshot().videoTrackId)
        assertEquals(flac.stableId, engine.currentSnapshot().audioTrackId)
        assertNull(engine.prepare())
        val call = backend.prepareCalls.single()
        assertEquals(hevc, call.video)
        assertEquals(flac, call.audio)
    }

    @Test
    fun backendAcceptedStateEventsUpdateSnapshotWithoutAutoRetryingErrors() = runTest {
        val backend = FakeBackend()
        val engine = engine(backend)
        val content = playable()
        assertNull(engine.open(content))
        assertNull(engine.prepare())
        val ready = engine.currentSnapshot()

        backend.position = 3_000L
        backend.buffered = 5_000L
        backend.emit(BackendEvent.Ready(64_000L))
        assertEquals(64_000L, engine.currentSnapshot().durationMs)
        assertEquals(5_000L, engine.currentSnapshot().bufferedPositionMs)
        assertNotNull(engine.currentSnapshot().audioTrackId)
        assertFalse(ready.state == PlaybackState.Error)

        backend.emit(BackendEvent.PlayingChanged(true))
        assertEquals(PlaybackState.Playing, engine.currentSnapshot().state)
        assertTrue(engine.currentSnapshot().isPlaying)

        val network = MediaError.Network("暂时离线", timeout = true, diagnosticId = "offline")
        backend.emit(BackendEvent.Error(network))
        assertEquals(PlaybackState.Error, engine.currentSnapshot().state)
        assertEquals(network, engine.currentSnapshot().error)
        assertTrue(engine.currentSnapshot().error!!.retryable)
        assertEquals(network, engine.play())
        assertEquals(0, backend.playCalls)
    }
}
